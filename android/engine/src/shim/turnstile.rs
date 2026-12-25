use std::path::PathBuf;

// The app runs the lyrics check page in a WebView and returns its token.
pub fn obtain(_profile_dir: PathBuf) -> anyhow::Result<String> {
    crate::bridge::turnstile()
}
