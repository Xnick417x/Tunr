use std::path::Path;

use crate::plain_vault as file;

// Marks a secret the phone's keystore encrypted; older versions saved them as they are.
const SEALED: &[u8] = b"tunr-sealed-1\n";

pub fn get(name: &str, data_dir: &Path) -> Option<Vec<u8>> {
    let kept = file::get(name, data_dir)?;
    if let Some(sealed) = kept.strip_prefix(SEALED) {
        return crate::bridge::unseal(sealed).inspect_err(|e| log::warn!("couldn't open {name}: {e:#}")).ok();
    }
    if !cfg!(test)
        && let Err(e) = set(name, data_dir, &kept)
    {
        log::warn!("couldn't encrypt {name}: {e:#}");
    }
    Some(kept)
}

pub fn set(name: &str, data_dir: &Path, secret: &[u8]) -> anyhow::Result<()> {
    // Tests run without the app, whose keystore this needs.
    if cfg!(test) {
        return file::set(name, data_dir, secret);
    }
    file::set(name, data_dir, &[SEALED, &crate::bridge::seal(secret)?].concat())
}

pub fn delete(name: &str, data_dir: &Path) {
    file::delete(name, data_dir);
}
