use std::path::Path;

// Embeds English only: the app's own text comes from Android's resources.
fn main() {
    pages();
    speakers();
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

// What plays on TVs and speakers, without the tests, which need the desktop's own player.
fn speakers() {
    let src = Path::new(&std::env::var("CARGO_MANIFEST_DIR").unwrap()).join("../../src");
    let cut = |file: &str, start: &str, end: &str, name: &str| {
        let at = src.join(file);
        println!("cargo:rerun-if-changed={}", at.display());
        let text = std::fs::read_to_string(&at).unwrap().replace("\r\n", "\n");
        let from = text.find(start).unwrap_or_else(|| panic!("{start} moved in src/{file}"));
        let to = from + text[from..].find(end).unwrap_or_else(|| panic!("{end} moved in src/{file}"));
        // Comments about a whole file can't be included.
        let end = if end == "\n}\n" { to + 2 } else { to };
        let text = text[from..end].replace("\n//!", "\n//").replacen("//!", "//", usize::from(from == 0));
        let named = text.replace("<dc:title>Aeri</dc:title>", "<dc:title>Tunr</dc:title>").replace("\"title\": \"Aeri\"", "\"title\": \"Tunr\"");
        std::fs::write(Path::new(&std::env::var("OUT_DIR").unwrap()).join(name), named).unwrap();
    };
    cut("dlna.rs", "", "\n#[cfg(test)]\nmod tests", "dlna.rs");
    cut("chromecast.rs", "", "\n#[cfg(test)]\nmod tests", "chromecast.rs");
    cut("dash.rs", "pub fn plain(", "\n}\n", "plain.rs");
    for name in ["DEPTH", "ATTRIBUTES", "NAMESPACES"] {
        cut("dash.rs", &format!("const {name}: "), "\n", &format!("{name}.rs"));
    }
    cut("notify.rs", "pub fn xml_escape(", "\n}\n", "xml_escape.rs");
}
