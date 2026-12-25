pub struct Playlist {
    pub segments: Vec<(f64, String)>,
}

// A music video's parts, each with where it starts.
pub fn media_playlist(base: &reqwest::Url, text: &str) -> anyhow::Result<Playlist> {
    let (mut segments, mut at, mut long) = (Vec::new(), 0.0, None);
    for line in text.lines().map(str::trim).filter(|l| !l.is_empty()) {
        if let Some(v) = line.strip_prefix("#EXTINF:") {
            let secs: f64 = v.split(',').next().unwrap_or_default().trim().parse()?;
            anyhow::ensure!(secs.is_finite() && secs >= 0.0, "a video part has no length");
            long = Some(secs);
        } else if !line.starts_with('#') {
            let secs = long.take().ok_or_else(|| anyhow::anyhow!("a video part has no length"))?;
            segments.push((at, base.join(line)?.into()));
            at += secs;
        }
    }
    anyhow::ensure!(!segments.is_empty(), "the video has no parts");
    Ok(Playlist { segments })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parts_start_where_the_last_one_ends() {
        let base = reqwest::Url::parse("https://a.test/v/list.m3u8").unwrap();
        let p = media_playlist(&base, "#EXTM3U\n#EXTINF:5.0,\n1.ts\n#EXTINF:4.5,\n/2.ts\n#EXT-X-ENDLIST\n").unwrap();
        assert_eq!(p.segments, [(0.0, "https://a.test/v/1.ts".to_owned()), (5.0, "https://a.test/2.ts".to_owned())]);
        assert!(media_playlist(&base, "#EXTM3U\n1.ts\n").is_err());
        assert!(media_playlist(&base, "#EXTM3U\n").is_err());
    }
}
