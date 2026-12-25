use std::path::{Path, PathBuf};

pub const DIR: &str = "audio";

pub fn dir(data_dir: &Path) -> PathBuf {
    data_dir.join(DIR)
}

pub fn bump_epoch(_data_dir: &Path) {}
