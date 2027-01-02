// The desktop app's own sources, compiled for Android without its interface.
#![allow(dead_code, clippy::all)]

#[macro_use]
#[path = "../../../src/i18n.rs"]
mod i18n;
#[path = "shim/audio_cache.rs"]
mod audio_cache;
#[path = "shim/backend.rs"]
mod backend;
mod cache {
    include!(concat!(env!("OUT_DIR"), "/cache.rs"));
}
mod chromecast {
    include!(concat!(env!("OUT_DIR"), "/chromecast.rs"));
}
#[path = "../../../src/covers.rs"]
mod covers;
mod dash {
    include!(concat!(env!("OUT_DIR"), "/DEPTH.rs"));
    include!(concat!(env!("OUT_DIR"), "/ATTRIBUTES.rs"));
    include!(concat!(env!("OUT_DIR"), "/NAMESPACES.rs"));
    include!(concat!(env!("OUT_DIR"), "/plain.rs"));
}
#[path = "shim/deeplink.rs"]
mod deeplink;
mod dlna {
    include!(concat!(env!("OUT_DIR"), "/dlna.rs"));
}
#[path = "../../../src/dns.rs"]
mod dns;
#[path = "shim/downloads.rs"]
mod downloads;
#[path = "shim/elsewhere.rs"]
mod elsewhere;
#[path = "../../../src/heatmap.rs"]
mod heatmap;
#[path = "shim/hls.rs"]
mod hls;
#[path = "../../../src/innertube.rs"]
mod innertube;
#[path = "shim/japanese.rs"]
mod japanese;
#[path = "../../../src/jsc.rs"]
mod jsc;
#[path = "shim/lastfm.rs"]
mod lastfm;
#[path = "../../../src/link.rs"]
mod link;
#[path = "../../../src/locale.rs"]
mod locale;
#[path = "../../../src/lyrics.rs"]
mod lyrics;
#[path = "../../../src/lyrics_cache.rs"]
mod lyrics_cache;
#[path = "../../../src/model.rs"]
mod model;
mod notify {
    include!(concat!(env!("OUT_DIR"), "/xml_escape.rs"));
}
#[path = "../../../src/proxy.rs"]
mod proxy;
#[path = "shim/recap.rs"]
mod recap;
#[path = "../../../src/sponsorblock.rs"]
mod sponsorblock;
#[path = "shim/themes_site.rs"]
mod themes_site;
#[path = "shim/turnstile.rs"]
mod turnstile;
#[path = "../../../src/translate.rs"]
mod translate;
#[path = "../../../src/trim.rs"]
mod trim;
#[path = "../../../src/tv.rs"]
mod tv;
#[path = "shim/update.rs"]
mod update;
#[path = "../../../src/vault.rs"]
mod plain_vault;
#[path = "shim/vault.rs"]
mod vault;
#[path = "../../../src/webmusic.rs"]
mod webmusic;
#[path = "shim/ytdlp.rs"]
mod ytdlp;
#[path = "../../../src/ytm.rs"]
mod ytm;
#[path = "../../../src/ytmapi.rs"]
mod ytmapi;

#[warn(clippy::all)]
mod api;
#[warn(clippy::all)]
mod bridge;
#[warn(clippy::all)]
mod cast;
#[warn(clippy::all)]
mod names;
#[warn(clippy::all)]
mod streams;
#[warn(clippy::all)]
mod words;

pub fn unix_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

pub fn unix_secs() -> u64 {
    unix_ms() / 1000
}
