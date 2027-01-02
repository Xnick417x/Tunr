use std::path::{Path, PathBuf};

pub const DIR: &str = "audio_cache";

pub fn dir(data_dir: &Path) -> PathBuf {
    data_dir.join(DIR)
}

pub fn bump_epoch(_data_dir: &Path) {}

// Songs are kept by the player here, so there's only this one.
pub fn folders(data_dir: &Path) -> (PathBuf, Option<PathBuf>) {
    (dir(data_dir), None)
}

pub fn checked_size(dir: &Path) -> std::io::Result<u64> {
    Ok(crate::cache::dir_size(dir))
}

pub fn clear_all(data_dir: &Path) -> u64 {
    let dir = dir(data_dir);
    let all = crate::cache::dir_size(&dir);
    let _ = std::fs::remove_dir_all(&dir);
    all - crate::cache::dir_size(&dir)
}

#[cfg(test)]
mod tests {
    #[test]
    fn clearing_takes_what_it_measured() {
        let data = std::env::temp_dir().join("tunr-cache-test");
        let _ = std::fs::remove_dir_all(&data);
        for (file, len) in [("thumbs/a", 100), ("audio_cache/song.cache", 40), ("app.ron", 3)] {
            let path = data.join(file);
            std::fs::create_dir_all(path.parent().unwrap()).unwrap();
            std::fs::write(path, vec![0u8; len]).unwrap();
        }
        assert_eq!(crate::cache::size(&data), 140);
        assert_eq!(crate::cache::clear(&data, true), 140);
        assert_eq!(crate::cache::size(&data), 0);
        assert!(data.join("app.ron").exists());
        let _ = std::fs::remove_dir_all(&data);
    }
}
