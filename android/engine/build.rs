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

const FIRST: (&str, &str) = ("let until = Instant::now() + TIMEOUT;", "let mut until = Instant::now() + TIMEOUT;");
const ASKING: (&str, &str) = (
    "if let Some((ns, p)) = self.poll()?\n                && want(&ns, &p)\n            {\n                return Ok(p);\n            }",
    "let Some((ns, p)) = self.poll()? else { continue };\n            if want(&ns, &p) {\n                return Ok(p);\n            }\n            if p[\"status\"] == \"USER_PENDING_AUTHORIZATION\" {\n                until = Instant::now() + Duration::from_secs(60);\n            }",
);
const FETCH: (&str, &str) = ("const FETCH_WAIT: Duration = Duration::from_secs(12);", "const FETCH_WAIT: Duration = Duration::from_secs(45);");

// The song goes to the TV too, with its cover.
const CAST_SONG: (&str, &str) = ("\"metadata\": { \"metadataType\": 0, \"title\": \"Aeri\" },", "\"metadata\": crate::cast::for_cast(),");
const DLNA_SONG: (&str, &str) = ("<dc:title>Aeri</dc:title>", "{song}");
const DLNA_LOAD: (&str, &str) = (
    "fn load(&mut self, stop: &AtomicBool) -> anyhow::Result<()> {",
    "fn load(&mut self, stop: &AtomicBool) -> anyhow::Result<()> {\n        let began = Instant::now();\n        loop {\n            let Err(e) = self.load_as(&crate::cast::for_dlna(&self.fetch.server.url(self.fetch.n + 1)), stop) else { return Ok(()) };\n            log::info!(\"dlna: it didn't take the song: {e:#}\");\n            // It asks on its screen whether this phone may play (606), or is still at what it did before.\n            let asking = matches!(e.downcast_ref(), Some(Failure::Refused(606)));\n            if stop.load(Ordering::Relaxed) || !matches!(e.downcast_ref(), Some(Failure::Refused(_))) {\n                return Err(e);\n            }\n            if !asking && !busy(&e) {\n                // Some turn a song down for what's said about it.\n                return self.load_as(crate::cast::NAMELESS, stop);\n            }\n            if began.elapsed() > Duration::from_secs(if asking { 40 } else { 15 }) {\n                return Err(e);\n            }\n            std::thread::sleep(Duration::from_millis(if asking { 1_500 } else { 400 }));\n        }\n    }\n\n    fn load_as(&mut self, song: &str, stop: &AtomicBool) -> anyhow::Result<()> {",
);

// An LG gets its music at once after a skip or scrub, and not when Tunr is done waiting for its answer.
const DLNA_START: [(&str, &str); 3] = [
    ("        let mut played = self.tell_to_play(stop);\n", "        let mut played = self.tell_to_start(stop);\n"),
    ("                played = self.tell_to_play(stop);\n                asked = ", "                played = self.tell_to_start(stop);\n                asked = "),
    ("    fn tell_to_play(", "    // Tells it to play, until it says so or comes for the stream: an LG answers only once it has\n    // some seconds of the music, which goes out after this.\n    fn tell_to_start(&mut self, stop: &AtomicBool) -> anyhow::Result<()> {\n        let before = std::mem::take(&mut self.fetch.came);\n        let (tell, told) = unbounded();\n        let transport = self.speaker.transport.clone();\n        std::thread::Builder::new().name(\"dlna-play\".into()).spawn(move || {\n            let _ = tell.send(transport.call(\"Play\", &[(\"Speed\", \"1\")], FETCH_WAIT, &mut || true).map(drop));\n        })?;\n        let until = Instant::now() + TIMEOUT;\n        loop {\n            self.fetch.serve()?;\n            if self.fetch.came {\n                return Ok(());\n            }\n            let said = told.try_recv().ok();\n            if said.is_some() || Instant::now() > until {\n                self.fetch.came = before;\n                return said.unwrap_or_else(|| bail!(\"no answer\"));\n            }\n            if stop.load(Ordering::Relaxed) {\n                bail!(\"stopped\");\n            }\n            std::thread::sleep(Duration::from_millis(5));\n        }\n    }\n\n    fn tell_to_play("),
];

// The cover is asked for at the stream's own address, and some come for it only here.
const COVER: (&str, &str) = ("        if asked != path {", "        if how != \"POST\" && asked.strip_suffix(\".jpg\").is_some_and(|a| path.strip_suffix(\".wav\") == Some(a)) {\n            crate::cast::give_cover(s);\n            return Ok(None);\n        }\n        if asked != path {");

// Where in the stream the TV says it is, for how far behind what it's sent it plays.
const PLACE: [(&str, &str); 9] = [
    ("                while sent < due && ctls.is_empty() && !stop.load(Ordering::Relaxed) {\n                    chunk.clear();\n", "                while sent < due && !crate::cast::holds(started, sent) && ctls.is_empty() && !stop.load(Ordering::Relaxed) {\n                    chunk.clear();\n"),
    ("        let mut media_session = None;\n", "        let mut media_session = None;\n        let mut asked = Instant::now();\n"),
    ("                waiting_for_sound = true;\n                playback = Playback::Streaming;\n", "                waiting_for_sound = true;\n                playback = Playback::Streaming;\n                crate::cast::began();\n"),
    (
        "                        media_session = status[\"mediaSessionId\"].as_u64().filter(|_| status[\"playerState\"] != \"IDLE\");\n",
        "                        media_session = status[\"mediaSessionId\"].as_u64().filter(|_| status[\"playerState\"] != \"IDLE\");\n                        if status[\"playerState\"] == \"PLAYING\" && !waiting_for_sound && let Some(at) = status[\"currentTime\"].as_f64() {\n                            crate::cast::plays_at(at, 0.0, started);\n                        }\n",
    ),
    (
        "            // Drop silence at real-time pace before the burst so a seek that is\n",
        "            if let Some(id) = media_session && asked.elapsed() >= Duration::from_millis(900) {\n                asked = Instant::now();\n                let _ = self.ch.request_to(&self.transport, NS_MEDIA, &mut json!({ \"type\": \"GET_STATUS\", \"mediaSessionId\": id }));\n            }\n            // Drop silence at real-time pace before the burst so a seek that is\n",
    ),
    (
        "            for playing in states.try_iter() {\n",
        "            if let Some((at, step)) = crate::cast::said() && want.mode == Mode::Playing && !want.stale && feed.begun {\n                crate::cast::plays_at(at, step, feed.started);\n            }\n            for playing in states.try_iter() {\n",
    ),
    ("                    (silent, hung_up, plays, idle) = (None, None, false, 0);\n", "                    (silent, hung_up, plays, idle) = (None, None, false, 0);\n                    crate::cast::began();\n"),
    ("        self.tell(\"Pause\", &[], TIMEOUT, stop).inspect_err(|e| log::info!(\"dlna: it won't pause: {e:#}\")).is_ok()\n", "        // One that is still starting says no, and can a moment later.\n        let began = Instant::now();\n        loop {\n            match self.tell(\"Pause\", &[], TIMEOUT, stop) {\n                Ok(()) => return true,\n                Err(e) if busy(&e) && began.elapsed() < Duration::from_secs(4) && !stop.load(Ordering::Relaxed) => {\n                    let _ = self.fetch.serve();\n                    std::thread::sleep(ASK_AGAIN);\n                }\n                Err(e) => {\n                    log::info!(\"dlna: it won't pause: {e:#}\");\n                    return false;\n                }\n            }\n        }\n"),
    ("            if due < self.sent + CHUNK {\n", "            if due < self.sent + CHUNK || crate::cast::holds(self.started, self.sent) {\n"),
];
const PLACE_ASKED: (&str, &str) = (
    "                        let _ = tell.send(matches!(state.as_deref(), Some(\"PLAYING\" | \"TRANSITIONING\")));\n",
    "                        let _ = tell.send(matches!(state.as_deref(), Some(\"PLAYING\" | \"TRANSITIONING\" | \"LG_TRANSITIONING\")));\n                        // It says whole seconds, so it's asked a few times within one.\n                        for n in 0..if state.as_deref() != Some(\"PLAYING\") { 0 } else if crate::cast::sure() { 1 } else { 6 } {\n                            if n > 0 {\n                                std::thread::sleep(Duration::from_millis(190));\n                            }\n                            if !wanted.is_empty() {\n                                break;\n                            }\n                            let Ok(said) = speaker.transport.call(\"GetPositionInfo\", &[], TIMEOUT, &mut || true) else { break };\n                            if !crate::cast::says(value(&said, \"RelTime\").as_deref().unwrap_or_default()) {\n                                break;\n                            }\n                        }\n",
);

// Only Aeri's own tests ask for it, while Settings does here. Those tests need its songs on disk.
const MEASURED: &str = "#[cfg(test)]\npub fn size(";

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
        let named = text.replace(CAST_SONG.0, CAST_SONG.1).replace(DLNA_SONG.0, DLNA_SONG.1).replace(DLNA_LOAD.0, DLNA_LOAD.1).replace(COVER.0, COVER.1).replace(MEASURED, "pub fn size(");
        // A TV asks on its screen whether this phone may play, and that takes its owner a while.
        let named = named.replace(FIRST.0, FIRST.1).replace(ASKING.0, ASKING.1).replace(FETCH.0, FETCH.1);
        let named = PLACE.iter().chain([&PLACE_ASKED]).chain(&DLNA_START).fold(named, |text, (from, to)| text.replace(from, to));
        std::fs::write(Path::new(&std::env::var("OUT_DIR").unwrap()).join(name), named).unwrap();
    };
    cut("dlna.rs", "", "\n#[cfg(test)]\nmod tests", "dlna.rs");
    let made = Path::new(&std::env::var("OUT_DIR").unwrap()).join("dlna.rs");
    let text = std::fs::read_to_string(&made).unwrap();
    std::fs::write(&made, text + "\n#[cfg(test)]\nmod scrub {\n    include!(concat!(env!(\"CARGO_MANIFEST_DIR\"), \"/src/scrub.rs\"));\n}\n").unwrap();
    cut("chromecast.rs", "", "\n#[cfg(test)]\nmod tests", "chromecast.rs");
    let place = PLACE.iter().enumerate().map(|(i, (_, to))| (if i < 5 { "chromecast.rs" } else { "dlna.rs" }, *to)).chain([("dlna.rs", PLACE_ASKED.1)]).chain(DLNA_START.map(|(_, to)| ("dlna.rs", to)));
    for (file, with) in place.chain([("chromecast.rs", ASKING.1), ("chromecast.rs", FIRST.1), ("dlna.rs", FETCH.1), ("chromecast.rs", CAST_SONG.1), ("dlna.rs", DLNA_SONG.1), ("dlna.rs", DLNA_LOAD.1), ("chromecast.rs", COVER.1)]) {
        let made = std::fs::read_to_string(Path::new(&std::env::var("OUT_DIR").unwrap()).join(file)).unwrap();
        assert!(made.contains(with), "what Tunr changes moved in src/{file}: {with}");
    }
    cut("cache.rs", "", "\n#[cfg(test)]\nmod tests", "cache.rs");
    cut("dash.rs", "pub fn plain(", "\n}\n", "plain.rs");
    for name in ["DEPTH", "ATTRIBUTES", "NAMESPACES"] {
        cut("dash.rs", &format!("const {name}: "), "\n", &format!("{name}.rs"));
    }
    cut("notify.rs", "pub fn xml_escape(", "\n}\n", "xml_escape.rs");
}
