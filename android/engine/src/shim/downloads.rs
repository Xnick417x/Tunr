use crate::lyrics::{LyricsSet, Provider, usable};

// The app shows the first source that has lyrics, unless another is picked while listening.
pub fn chosen_source(_video_id: &str, set: &LyricsSet) -> Option<Provider> {
    set.sources.iter().find(|l| usable(l)).map(|l| l.provider)
}

// The desktop holds back cleaning up kept playlists then. Tunr's downloads only go when they're removed.
pub fn hold_cleanup() {}
