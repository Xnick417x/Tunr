// Updates are the app's own; the lyrics only ask what this build is.
pub fn build_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}

pub fn is_nightly(version: &str) -> bool {
    version.contains("-nightly.")
}

pub fn release_build() -> bool {
    false
}
