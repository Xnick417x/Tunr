use std::path::Path;

// Embeds English only: the app's own text comes from Android's resources.
fn main() {
    pages();
    // Aeri's lyrics server is for Aeri's own releases, so there is never a key for it here.
    std::fs::write(Path::new(&std::env::var("OUT_DIR").unwrap()).join("lyrics_key.rs"), "None").unwrap();
    let dir = Path::new(&std::env::var("CARGO_MANIFEST_DIR").unwrap()).join("../../locales/en-US");
    println!("cargo:rerun-if-changed={}", dir.display());
    let mut files: Vec<_> = std::fs::read_dir(&dir).unwrap().flatten().map(|e| e.path()).filter(|p| p.extension().is_some_and(|x| x == "ftl")).collect();
    files.sort();
    let mut out = String::from("&[(\"en-US\", 100, &[\n");
    for p in files {
        out += &format!("    include_str!({:?}),\n", p.canonicalize().unwrap().display().to_string());
    }
    out += "])]\n";
    std::fs::write(Path::new(&std::env::var("OUT_DIR").unwrap()).join("locales.rs"), out).unwrap();
}

// Cuts Collection to ArtistPage out of the desktop backend, so they stay the same.
fn pages() {
    let file = Path::new(&std::env::var("CARGO_MANIFEST_DIR").unwrap()).join("../../src/backend.rs");
    println!("cargo:rerun-if-changed={}", file.display());
    let src = std::fs::read_to_string(&file).unwrap().replace("\r\n", "\n");
    let start = src.find("#[derive(Default)]\npub struct Collection {").expect("Collection moved in src/backend.rs");
    let end = start + src[start..].find("\npub struct Library {").expect("Library moved in src/backend.rs");
    std::fs::write(Path::new(&std::env::var("OUT_DIR").unwrap()).join("pages.rs"), &src[start..end]).unwrap();
}
