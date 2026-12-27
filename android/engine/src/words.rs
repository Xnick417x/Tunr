// Word times from any release of a song, for lyrics that only have a time for each line.
use std::time::Duration;

use serde_json::Value;
use unicode_normalization::UnicodeNormalization;

use crate::lyrics::{self, Lyrics, Sync};

const SITE: &str = "https://music.163.com";
// Sung otherwise, so their word times don't fit.
const OTHERS: [&str; 16] = ["remix", "live", "instrumental", "karaoke", "cover", "slowed", "sped", "speed", "nightcore", "acoustic", "demo", "bootleg", "mashup", "piano", "tribute", "伴奏"];

// Letters and digits alone, without accents.
fn plain(s: &str) -> String {
    s.nfkd().filter(|c| c.is_alphanumeric()).flat_map(char::to_lowercase).collect()
}

fn bare(name: &str) -> String {
    let mut depth = 0;
    let open: String = name
        .chars()
        .filter(|c| {
            match c {
                '(' | '[' | '（' | '【' => depth += 1,
                ')' | ']' | '）' | '】' => {
                    depth -= 1;
                    return false;
                }
                _ => {}
            }
            depth <= 0
        })
        .collect();
    plain(open.split(" - ").next().unwrap_or_default())
}

// The song's own releases among a search's hits, and how far their length is off, nearest first.
fn releases(hits: &Value, song: &str, artist: &str, ms: u64) -> Vec<(u64, u64)> {
    let (title, by) = (bare(song), plain(artist));
    if title.is_empty() || by.is_empty() {
        return Vec::new();
    }
    let wanted = song.to_lowercase();
    let mut found: Vec<(u64, u64)> = hits
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|h| {
            let (id, name, off) = (h["id"].as_u64()?, h["name"].as_str()?, h["dt"].as_u64()?.abs_diff(ms));
            let other = name.to_lowercase();
            let same = bare(name) == title && !OTHERS.iter().any(|w| other.contains(w) && !wanted.contains(w));
            let sung = h["ar"].as_array().into_iter().flatten().any(|a| a["name"].as_str().is_some_and(|n| plain(n) == by));
            (same && sung && off <= 30_000).then_some((off, id))
        })
        .collect();
    found.sort_unstable();
    found.into_iter().map(|(off, id)| (id, off)).collect()
}

// The first release with word times, and how far its length is off.
pub async fn find(http: &reqwest::Client, song: &str, artist: &str, seconds: u32) -> anyhow::Result<Option<(Lyrics, u64)>> {
    let ms = u64::from(seconds) * 1000;
    let ask = async |path: &str, query: &[(&str, &str)]| -> anyhow::Result<Value> {
        let sent = http.get(format!("{SITE}{path}")).header(reqwest::header::REFERER, SITE).header(reqwest::header::USER_AGENT, "Mozilla/5.0");
        Ok(sent.timeout(Duration::from_secs(4)).query(query).send().await?.error_for_status()?.json().await?)
    };
    let names = format!("{song} {artist}");
    let hits = ask("/api/cloudsearch/pc", &[("s", names.as_str()), ("type", "1"), ("limit", "20")]).await?;
    for (id, off) in releases(&hits["result"]["songs"], song, artist, ms).into_iter().take(5) {
        let id = id.to_string();
        let got = ask("/api/song/lyric/v1", &[("id", id.as_str()), ("lv", "-1"), ("tv", "-1"), ("rv", "-1"), ("yv", "-1")]).await?;
        if let Some(l) = lyrics::netease_lyrics(&got, (ms + off).min(i32::MAX as u64) as i32).into_iter().find(|l| l.sync == Sync::Word) {
            return Ok(Some((l, off)));
        }
    }
    Ok(None)
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::releases;

    #[test]
    fn a_songs_own_releases_are_found_and_other_versions_are_not() {
        let hit = |id: u64, name: &str, by: &str, dt: u64| json!({ "id": id, "name": name, "ar": [{ "name": by }], "dt": dt });
        let hits = json!([
            hit(1, "03' Bonnie & Clyde (Instrumental)", "JAŸ-Z", 206_000),
            hit(2, "'03 Bonnie & Clyde (Explicit)", "JAŸ-Z", 204_933),
            hit(3, "'03 Bonnie & Clyde", "JAŸ-Z", 206_100),
            hit(4, "'03 Bonnie & Clyde", "Somebody Else", 206_000),
            hit(5, "Bonnie & Clyde '03", "JAŸ-Z", 517_000),
            hit(6, "Another Song", "JAŸ-Z", 206_000),
        ]);
        assert_eq!(releases(&hits, "'03 Bonnie & Clyde", "JAY-Z", 206_000), [(3, 100), (2, 1067)]);
        let live = json!([hit(7, "Numb (Live)", "Linkin Park", 187_000)]);
        assert!(releases(&live, "Numb", "Linkin Park", 187_000).is_empty());
        assert_eq!(releases(&live, "Numb (Live)", "Linkin Park", 187_000), [(7, 0)]);
    }
}
