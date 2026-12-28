// The desktop reads Japanese with a dictionary of its own, which is too big for the phone.
use std::path::Path;
use std::sync::Arc;

pub struct Reader;

pub async fn reader(_: &reqwest::Client, _: &Path, _: bool) -> Option<Arc<Reader>> {
    None
}

impl Reader {
    pub fn romanize(&self, _: &str) -> Option<String> {
        None
    }
}

pub fn japanese_lines(_: Option<&str>, lines: &[&str]) -> Vec<bool> {
    vec![false; lines.len()]
}
