// The song and artist in the title of an upload whose channel isn't the artist's.
use crate::words::OTHERS;

// At the end of a title these say what kind of upload it is, not what song.
const NOISE: [&str; 11] = ["lyrics", "lyric", "letra", "paroles", "audio", "video", "hd", "hq", "4k", "sing-along", "singalong"];
// These only before one of those, as songs end with them too.
const WITH: [&str; 5] = ["official", "music", "full", "with", "original"];
const GUESTS: [&str; 4] = [" feat. ", " feat ", " ft. ", " ft "];
const JOINS: [&str; 7] = [", ", " & ", " x ", " X ", " and ", " vs. ", " vs "];

// Without brackets, but for those that make it another recording, and without guests and noise.
fn clean(s: &str) -> String {
    let mut out = String::new();
    let mut rest = s;
    while let Some(open) = rest.find(['(', '[']) {
        let close = if rest[open..].starts_with('(') { ')' } else { ']' };
        let Some(end) = rest[open..].find(close).map(|n| open + n + 1) else { break };
        let inner = rest[open..end].to_lowercase();
        out.push_str(&rest[..open]);
        if inner.split(|c: char| !c.is_alphanumeric()).any(|w| OTHERS.contains(&w)) {
            out.push_str(&rest[open..end]);
        }
        rest = &rest[end..];
    }
    out.push_str(rest);
    // Of the same length as the title, so a place found in one is right in the other.
    let lower = out.to_ascii_lowercase();
    if let Some(at) = GUESTS.iter().filter_map(|g| lower.find(g)).min() {
        out.truncate(at);
    }
    let mut words: Vec<&str> = out.split_whitespace().collect();
    let all = words.len();
    while words.len() > 1 {
        let last = words[words.len() - 1].to_lowercase();
        if !NOISE.contains(&last.as_str()) && (words.len() == all || !WITH.contains(&last.as_str())) {
            break;
        }
        words.pop();
    }
    words.join(" ").trim_matches(['"', '“', '”', '\'', '-', '|', ':', ' ']).to_owned()
}

fn first_name(artist: &str) -> &str {
    let end = JOINS.iter().filter_map(|j| artist.find(j)).min().unwrap_or(artist.len());
    artist[..end].trim()
}

// Song and artist, likeliest first. None for a title that names no artist.
pub fn guesses(title: &str) -> Vec<(String, String)> {
    let title = title.replace(" – ", " - ").replace(" — ", " - ").replace(" ― ", " - ").replace(['“', '”'], "\"");
    let quoted = || {
        let (lead, rest) = title.split_once('"')?;
        Some((lead, rest.split_once('"')?.0))
    };
    let Some((lead, rest)) = title.split_once(" - ").or_else(quoted) else { return Vec::new() };
    let (lead, rest) = (clean(lead), clean(rest));
    if lead.is_empty() || rest.is_empty() {
        return Vec::new();
    }
    let mut all: Vec<(String, String)> = Vec::new();
    // Some write the song first.
    for (song, artist) in [(&rest, lead.as_str()), (&rest, first_name(&lead)), (&lead, first_name(&rest))] {
        let pair = (song.clone(), artist.to_owned());
        if !artist.is_empty() && !all.contains(&pair) {
            all.push(pair);
        }
    }
    all
}

#[cfg(test)]
mod tests {
    use super::guesses;

    #[test]
    fn a_title_tells_who_sings_what() {
        let of = |title: &str| guesses(title).into_iter().map(|(s, a)| format!("{s} / {a}")).collect::<Vec<_>>();
        assert_eq!(of("Lady Gaga, Bradley Cooper – Shallow (Lyrics)"), ["Shallow / Lady Gaga, Bradley Cooper", "Shallow / Lady Gaga", "Lady Gaga, Bradley Cooper / Shallow"]);
        assert_eq!(of("Bradley Cooper, Lady Gaga - Shallow (A Star Is Born Film Version)")[1], "Shallow / Bradley Cooper");
        assert_eq!(of("Kevin Gates - Funny How [Official Audio]"), ["Funny How / Kevin Gates", "Kevin Gates / Funny How"]);
        assert_eq!(of("Simon & Garfunkel - The Boxer")[0], "The Boxer / Simon & Garfunkel");
        assert_eq!(of("Lady Gaga - Shallow (Live) HD")[0], "Shallow (Live) / Lady Gaga");
        assert_eq!(of("Oliver Tree - Miss You lyrics")[0], "Miss You / Oliver Tree");
        assert_eq!(of("Dua Lipa ft. DaBaby - Levitating feat. Someone")[0], "Levitating / Dua Lipa");
        assert_eq!(of("Someone - House Music official music video")[0], "House / Someone");
        assert_eq!(of("Someone - House Music")[0], "House Music / Someone");
        assert_eq!(of("Adele \"Hello\" official video")[0], "Hello / Adele");
        assert_eq!(of("İ ft. Ş - Şarkı ft. Ğ")[0], "Şarkı / İ");
        // The word is the song here, and there is nobody to ask for.
        assert_eq!(of("Someone - Audio")[0], "Audio / Someone");
        for none in ["Shallow", "Artist - ", "- Song", "", "Jay-Z"] {
            assert!(guesses(none).is_empty(), "{none}");
        }
    }
}
