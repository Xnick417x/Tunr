pub struct Playlist {
    pub segments: Vec<(f64, String)>,
}

// Only music videos read this, and the app plays songs.
pub fn media_playlist(_base: &reqwest::Url, _text: &str) -> anyhow::Result<Playlist> {
    anyhow::bail!("music videos aren't played here")
}
