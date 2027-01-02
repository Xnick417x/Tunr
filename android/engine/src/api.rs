use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::Ordering::Relaxed;
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

use serde_json::{Value, json};

use crate::backend::{ArtistReleaseLoad, ArtistReleaseSource, Collection};
use crate::innertube::{Client, Want};
use crate::link::Link;
use crate::model::Track;
use crate::streams::Streams;
use crate::ytm::{self, Duplicates, Filter, Scope, SongRating, Watchtime};
use crate::ytmapi::Api;
use crate::{cast, heatmap, innertube, lyrics, names, proxy, sponsorblock, words};

struct Engine {
    rt: tokio::runtime::Runtime,
    api: Api,
    streams: Streams,
    lyrics: lyrics::Client,
    translate: crate::translate::Client,
    // What the backup had, by song, and whether only its word times are of use.
    backup: Mutex<HashMap<String, Vec<(lyrics::Lyrics, bool)>>>,
    dir: PathBuf,
    // Whether songs, videos and the top result come in the order YouTube Music picks for the account.
    personal: std::sync::atomic::AtomicBool,
    // The play being reported, by song.
    watch: Mutex<Option<(String, std::sync::Arc<Watchtime>)>>,
}

static ENGINE: OnceLock<Engine> = OnceLock::new();

pub fn start(args: &Value) -> anyhow::Result<Value> {
    let dir = PathBuf::from(need(args, "dir")?);
    if ENGINE.get().is_none() {
        std::fs::create_dir_all(&dir)?;
        crate::i18n::init(Some("en-US"));
        proxy::init(&dir);
        let rt = tokio::runtime::Builder::new_multi_thread().worker_threads(3).enable_all().build()?;
        let engine = {
            let _in = rt.enter();
            Engine { api: Api::new(&dir), streams: Streams::new(&dir), lyrics: lyrics::Client::new(proxy::http(), &dir), translate: crate::translate::Client::new(proxy::http(), &dir), backup: Default::default(), personal: Default::default(), watch: Default::default(), dir, rt }
        };
        let _ = ENGINE.set(engine);
    }
    let e = engine()?;
    e.settings(args);
    Ok(json!({ "signed_in": e.api.account().is_some() }))
}

fn engine() -> anyhow::Result<&'static Engine> {
    ENGINE.get().ok_or_else(|| anyhow::anyhow!("the engine isn't started"))
}

pub fn call(method: &str, args: &Value) -> anyhow::Result<Value> {
    let e = engine()?;
    e.rt.block_on(e.answer(method, args))
}

pub fn kind(e: &anyhow::Error) -> &'static str {
    let msg = format!("{e:#}");
    if msg.contains("sign in first") || msg.contains("Sign in to play") {
        "sign_in"
    } else if msg.contains("Live streams can't be downloaded") {
        "live"
    } else if msg.contains("is checking this connection") {
        "checking"
    } else if msg.contains("refused this song's stream") {
        "refused"
    } else if ["didn't take", "rejected the change", "didn't confirm", "did not confirm", "didn't remove"].iter().any(|s| msg.contains(s)) {
        "unchanged"
    } else if e.downcast_ref::<crate::innertube::Refused>().is_some() {
        "said"
    } else if e.chain().any(|c| c.downcast_ref::<reqwest::Error>().is_some_and(|r| r.is_connect() || r.is_timeout())) {
        "offline"
    } else {
        "other"
    }
}

pub fn told(e: &anyhow::Error) -> String {
    match kind(e) {
        "offline" => "Can't reach YouTube Music. Check your connection.".into(),
        _ => match e.downcast_ref::<crate::innertube::Refused>() {
            Some(r) => r.reason.clone(),
            None => e.to_string(),
        },
    }
}

fn opt<'a>(v: &'a Value, key: &str) -> Option<&'a str> {
    v[key].as_str().filter(|s| !s.is_empty())
}

fn need<'a>(v: &'a Value, key: &str) -> anyhow::Result<&'a str> {
    opt(v, key).ok_or_else(|| anyhow::anyhow!("missing {key}"))
}

fn on(v: &Value, key: &str) -> bool {
    v[key].as_bool().unwrap_or(false)
}

fn list(v: &Value, key: &str) -> Vec<String> {
    v[key].as_array().into_iter().flatten().filter_map(|s| s.as_str().map(str::to_owned)).collect()
}

fn filter(key: &str) -> anyhow::Result<Filter> {
    Ok(match key {
        "songs" => Filter::Songs,
        "videos" => Filter::Videos,
        "albums" => Filter::Albums,
        "artists" => Filter::Artists,
        "playlists" => Filter::Playlists,
        "community" => Filter::Community,
        "podcasts" => Filter::Podcasts,
        "episodes" => Filter::Episodes,
        _ => anyhow::bail!("no such filter: {key}"),
    })
}

fn collection(c: &Collection, next: Option<String>) -> Value {
    json!({
        "id": c.id, "is_album": c.is_album, "save_id": c.save_id, "mix": c.mix, "title": c.title, "subtitle": c.subtitle, "artists": c.artists,
        "description": c.description, "thumbs": c.thumbs, "album_explicit": c.album_explicit, "other_versions": c.other_versions, "tracks": c.tracks, "set_ids": c.set_ids, "count": c.count, "owned": c.owned,
        "continuation": next, "suggestions_token": c.suggestions_token,
        "sorts": c.sorts.iter().map(|s| json!({ "name": s.name, "on": s.on, "manual": s.manual, "actions": s.actions })).collect::<Vec<_>>(),
    })
}

// One of the app's fixes: how to introduce ourselves to YouTube's player.
fn client(v: &Value) -> Option<Client> {
    let s = |key: &str| opt(v, key).filter(|s| s.len() <= 300 && !s.contains(['\r', '\n']));
    // These live as long as the app; a handful of short words, once in a while.
    let keep = |s: &str| -> &'static str { Box::leak(s.to_owned().into_boxed_str()) };
    Some(Client {
        name: keep(s("name")?), id: keep(s("id")?), version: keep(s("version")?), ua: keep(s("ua")?), make: keep(s("make")?),
        model: keep(s("model")?), os: keep(s("os")?), os_version: keep(s("os_version")?), sdk: v["sdk"].as_u64(),
    })
}

fn target(t: Option<crate::model::Target>) -> Value {
    t.map_or(Value::Null, |t| json!({ "target": t }))
}

// The longest a signed-in search waits for what it asks signed out.
const SIGNED_OUT_WAIT: Duration = Duration::from_secs(4);

async fn in_time<T>(request: impl Future<Output = anyhow::Result<T>>) -> anyhow::Result<T> {
    tokio::time::timeout(SIGNED_OUT_WAIT, request).await?
}

// Everyone's songs in their order, then those only the account finds. The flag: the next page is the account's.
fn merge_songs(everyones: anyhow::Result<ytm::SearchPage>, own: anyhow::Result<ytm::SearchPage>) -> anyhow::Result<(ytm::SearchPage, bool)> {
    let mut page = match everyones {
        Ok(p) if !p.tracks.is_empty() || !own.as_ref().is_ok_and(|o| !o.tracks.is_empty()) => p,
        other => {
            log::warn!("the signed-out search found no songs{}", other.err().map(|e| format!(": {e:#}")).unwrap_or_default());
            return own.map(|p| (p, true));
        }
    };
    let mut seen: std::collections::HashSet<String> = page.tracks.iter().map(|t| t.id.clone()).collect();
    page.tracks.extend(own.unwrap_or_default().tracks.into_iter().filter(|t| seen.insert(t.id.clone())));
    Ok((page, false))
}

fn told_lyrics(l: &lyrics::Lyrics, rhythm: bool) -> Value {
    json!({
        "rhythm": rhythm, "provider": l.provider.name(), "sync": l.sync, "language": l.language, "songwriters": l.songwriters, "lines": l.lines,
        "syllables": l.sync == lyrics::Sync::Word && l.provider.sync() == lyrics::SyncKind::Syllable,
        "credit": l.unison.as_ref().map(|u| u.song_url()),
    })
}

// A file of the listener's own: LRC, TTML or just words.
fn read_lyrics(text: &str, ms: i32) -> Option<lyrics::Lyrics> {
    let text = text.trim_start_matches('\u{feff}').trim();
    if !text.contains("<tt") {
        return lyrics::from_local_file(text, ms);
    }
    let t = lyrics::parse_ttml(text, ms);
    let sync = if t.word_synced { lyrics::Sync::Word } else { lyrics::Sync::Line };
    let read = lyrics::Lyrics { lines: t.lines, sync, provider: lyrics::Provider::LocalSynced, language: t.language, songwriters: t.songwriters, unison: None };
    lyrics::usable(&read).then_some(read)
}

impl Engine {
    fn settings(&self, args: &Value) {
        if let Some(on) = args["restricted"].as_bool() {
            self.api.set_restricted(on);
        }
        if let Some(given) = args["clients"].as_array() {
            crate::innertube::swap(given.iter().filter_map(client).collect());
        }
        if let Some(on) = args["podcasts"].as_bool() {
            ytm::set_podcasts(on);
        }
        if let Some(on) = args["personal_search"].as_bool() {
            self.personal.store(on, Relaxed);
        }
        if args["hl"].is_string() || args["gl"].is_string() {
            self.api.set_locale(crate::locale::Locale::from_codes(opt(args, "hl"), opt(args, "gl")));
        }
    }

    async fn answer(&self, method: &str, a: &Value) -> anyhow::Result<Value> {
        let api = &self.api;
        // Everything is asked for as the account once there is one.
        let auth = api.account().is_some();
        Ok(match method {
            "settings" => {
                self.settings(a);
                Value::Null
            }
            "home" => {
                let videos = on(a, "videos");
                let p = match opt(a, "continuation") {
                    Some(token) => ytm::home_more(api, token, auth, videos).await?,
                    None => ytm::home(api, opt(a, "params"), auth, videos).await?,
                };
                json!({ "chips": p.chips, "shelves": p.shelves, "continuation": p.continuation, "unwanted": ytm::unwanted_keys() })
            }
            "listen_again" => {
                let p = match opt(a, "continuation") {
                    Some(token) => ytm::listen_again_more(api, token, auth).await?,
                    None => ytm::listen_again(api, opt(a, "params"), auth).await?,
                };
                json!({ "cards": p.cards, "continuation": p.continuation })
            }
            "moods" => json!(ytm::moods(api, auth).await?.iter().map(|g| json!({
                "title": g.title,
                "moods": g.moods.iter().map(|m| json!({ "title": m.title, "params": m.params, "color": m.color })).collect::<Vec<_>>(),
            })).collect::<Vec<_>>()),
            "mood" => {
                let p = ytm::mood(api, need(a, "params")?, auth).await?;
                json!({ "title": p.title, "shelves": p.shelves })
            }
            "charts" => {
                let c = ytm::charts(api, opt(a, "country")).await?;
                json!({ "top": c.top, "playlists": c.playlists, "countries": c.countries })
            }
            "new_albums" => json!(ytm::new_albums(api, auth).await?),
            "suggest" => {
                let (terms, cards) = ytm::suggestions(api, a["input"].as_str().unwrap_or(""), auth).await?;
                json!({ "terms": terms.iter().map(|t| json!({ "text": t.text, "forget": t.forget })).collect::<Vec<_>>(), "cards": cards })
            }
            "forget_search" => {
                ytm::forget_search(api, need(a, "token")?).await?;
                Value::Null
            }
            "search_lead" => {
                let l = self.search_lead(need(a, "query")?, auth).await?;
                let (kind, words) = match l.spelling {
                    Some(ytm::Spelling::ShowingFor(s)) => ("showing", Some(s)),
                    Some(ytm::Spelling::DidYouMean(s)) => ("maybe", Some(s)),
                    None => ("", None),
                };
                json!({ "top": l.top, "spelling": kind, "words": words, "artists": l.artists, "albums": l.albums, "playlists": l.playlists })
            }
            "search_tracks" => {
                // One the listener didn't ask for stays out of their search history.
                let auth = auth && !on(a, "quiet");
                // The next page is asked for the way the first one was.
                let (p, mine) = match opt(a, "continuation") {
                    Some(token) => {
                        let mine = auth && a["signed_in"] != false;
                        (ytm::search_more(api, token, mine).await?, mine)
                    }
                    None => self.search_tracks(need(a, "query")?, on(a, "videos"), auth).await?,
                };
                json!({ "tracks": p.tracks, "continuation": p.continuation, "signed_in": mine })
            }
            "search_cards" => json!(ytm::search_cards(api, need(a, "query")?, filter(need(a, "filter")?)?, auth).await?),
            "search_episodes" => json!(ytm::search_episodes(api, need(a, "query")?, auth).await?),
            "search_library" => {
                let scope = if on(a, "uploads") { Scope::Uploads } else { Scope::Library };
                let r = ytm::search_in(api, need(a, "query")?, scope).await?;
                json!({ "tracks": r.tracks, "cards": r.cards })
            }
            "album" => collection(&ytm::album(api, need(a, "id")?).await?, None),
            "playlist" => {
                let (c, next, _) = ytm::playlist_start(api, need(a, "id")?, auth, None).await?;
                collection(&c, next)
            }
            "playlist_more" => {
                let (tracks, set_ids, next) = ytm::playlist_more(api, need(a, "continuation")?, auth, None).await?;
                json!({ "tracks": tracks, "set_ids": set_ids, "continuation": next })
            }
            "sort_playlist" => {
                ytm::sort_playlist(api, need(a, "id")?, a["actions"].clone()).await?;
                Value::Null
            }
            "suggested_songs" => {
                let s = ytm::playlist_suggestions(api, need(a, "token")?, on(a, "refresh")).await?;
                json!({ "tracks": s.tracks, "next": s.next })
            }
            "artist" => self.artist(need(a, "id")?, auth).await?,
            "artist_releases" => {
                let s = &a["source"];
                let source = ArtistReleaseSource {
                    browse_id: need(s, "browse_id")?.into(),
                    params: s["params"].as_str().unwrap_or("").into(),
                    continuation: opt(s, "continuation").map(str::to_owned),
                    single: on(s, "single"),
                };
                let (cards, next) = ytm::artist_releases(api, &source, auth).await?;
                json!({ "cards": cards, "continuation": next })
            }
            "song" => json!(ytm::song(api, need(a, "id")?, auth).await?),
            "song_version" => json!(ytm::paired_song(api, need(a, "id")?).await?),
            "video_version" => {
                let song: Track = serde_json::from_value(a["track"].clone())?;
                let paired = if auth { ytm::paired_video(api, &song.id).await.ok().flatten() } else { None };
                match paired {
                    Some(m) => json!({ "track": m.video, "offset": m.offset_ms }),
                    None => json!({ "track": ytm::searched_video(api, &song).await? }),
                }
            }
            "radio" => {
                let r = ytm::radio(api, a["id"].as_str().unwrap_or(""), opt(a, "mix"), auth, a["limit"].as_u64().unwrap_or(50) as usize).await?;
                let chips: Vec<_> = r.chips.iter().map(|c| json!({ "title": c.title, "mix": c.mix, "selected": c.selected })).collect();
                json!({ "tracks": r.tracks, "chips": chips })
            }
            "related_songs" => json!(ytm::related_songs(ytm::related(api, need(a, "id")?, auth).await?)),
            "related" => json!(ytm::related(api, need(a, "id")?, auth).await?),
            "credits" => json!(ytm::credits(api, need(a, "id")?).await?.iter().map(|c| json!({ "role": c.role, "names": c.names })).collect::<Vec<_>>()),
            "likes" => json!(heatmap::fetch(&proxy::http(), need(a, "id")?).await?.likes),
            "plays" => json!(ytm::song_plays(api, &serde_json::from_value(a["track"].clone())?).await?),
            // In days since 1970.
            "upload_date" => json!(innertube::upload_date(&proxy::http(), need(a, "id")?).await?),
            "lyrics" => self.lyrics(a).await?,
            "find_lyrics" => self.find_lyrics(a).await?,
            "read_lyrics" => read_lyrics(need(a, "text")?, a["ms"].as_i64().unwrap_or(0) as i32).map_or(Value::Null, |l| told_lyrics(&l, false)),
            "translate_lyrics" => {
                let had = self.translate.extras(need(a, "key")?, &list(a, "lines"), opt(a, "lang"), need(a, "to")?, opt(a, "back"), false, true, on(a, "detect")).await;
                json!(had.map(|(_, e)| json!({ "lines": e.trans, "language": e.detected_lang })))
            }
            "intro" => {
                let t: Track = serde_json::from_value(a["track"].clone())?;
                let (song, artist) = ytm::lyrics_names(&t);
                json!(words::intro(&proxy::http(), &song, &artist, t.duration.unwrap_or(0)).await?)
            }
            "sponsor" => {
                let long = a["duration"].as_f64().unwrap_or(0.0);
                let found = sponsorblock::segments(&proxy::http(), need(a, "id")?).await?;
                json!(found.iter().filter(|s| long <= 0.0 || s.fits(long)).map(|s| json!([s.start, s.end])).collect::<Vec<_>>())
            }
            "resolve" => {
                let want = if on(a, "download") { Want::Opus } else if on(a, "small") { Want::Small } else { Want::Play };
                self.streams.resolve(api, need(a, "id")?, want, on(a, "high")).await?
            }
            // Only the picture: the song's own stream keeps playing the sound.
            "video" => self.streams.video(api, need(a, "id")?, a["height"].as_u64().unwrap_or(720), on(a, "segments")).await?,
            "stream_refused" => {
                let (id, source) = (need(a, "id")?, need(a, "source")?);
                if on(a, "for_good") { self.streams.note_refusal(id, source) } else { self.streams.refused(api, id, source).await }
                Value::Null
            }
            "cast_look" => cast::look(on(a, "on")),
            "cast_found" => json!({ "found": cast::found(), "lost": cast::lost() }),
            "cast_to" => {
                let id = need(a, "id")?.to_owned();
                match tokio::task::spawn_blocking(move || cast::connect(&id)).await? {
                    Ok(v) => v,
                    Err(e) => {
                        log::warn!("cast: {e:#}");
                        json!({ "why": cast::why(&e) })
                    }
                }
            }
            "cast_song" => {
                let back = std::time::Duration::from_millis(a["back"].as_u64().unwrap_or(0));
                cast::song(serde_json::from_value(a.clone())?, back);
                tokio::spawn(cast::load_cover());
                Value::Null
            }
            "cast_leave" => {
                cast::leave();
                Value::Null
            }
            "cast_volume" => {
                cast::volume(a["v"].as_f64().unwrap_or(0.0) as f32);
                Value::Null
            }
            "ipv6_lost" => json!(proxy::ways().ipv6_lost().await),
            "warm" => {
                self.streams.warm(api).await;
                Value::Null
            }
            "link" => self.link(need(a, "url")?).await?,
            "sign_in" => {
                let session = api.session_from_cookie(need(a, "cookie")?).await?;
                anyhow::ensure!(api.sign_in(session), "Couldn't save the sign-in on this phone");
                ytm::forget_library_toggles();
                Value::Null
            }
            "sign_out" => {
                api.sign_out();
                ytm::forget_library_toggles();
                let _ = std::fs::remove_file(self.dir.join("ytmapi.json"));
                Value::Null
            }
            "account" => {
                let (name, photo) = ytm::account(api).await?;
                let session = api.account();
                let premium = match &session {
                    Some(s) => self.streams.is_premium(api, s).await,
                    None => false,
                };
                json!({ "name": name, "photo": photo, "premium": premium, "channel": session.as_ref().and_then(|s| s.channel()) })
            }
            "channels" => json!(ytm::channels(api).await?.iter().map(|c| json!({
                "name": c.name, "handle": c.handle, "has_channel": c.has_channel, "page_id": c.page_id,
            })).collect::<Vec<_>>()),
            "use_channel" => {
                let session = api.account().ok_or_else(|| anyhow::anyhow!("sign in first"))?;
                anyhow::ensure!(api.sign_in(session.on_channel(opt(a, "page_id").map(str::to_owned))), "Couldn't switch the channel");
                ytm::forget_library_toggles();
                Value::Null
            }
            // Google signs a session out when its cookies are never renewed.
            "keep_session" => {
                if auth {
                    if let Err(e) = api.rotate().await {
                        if e.is::<crate::webmusic::Revoked>() {
                            api.sign_out();
                            return Ok(json!({ "signed_in": false }));
                        }
                        log::info!("session not renewed: {e:#}");
                    }
                    api.ensure_visitor().await;
                }
                json!({ "signed_in": api.account().is_some() })
            }
            "saved_playlists" => json!(ytm::saved_playlists(api).await?.0),
            "saved_albums" => json!(ytm::saved_albums(api).await?.0),
            "saved_artists" => json!(ytm::subscribed_artists(api).await?),
            "saved_podcasts" => json!(ytm::saved_podcasts(api).await?),
            "history" => {
                let p = match opt(a, "continuation") {
                    Some(token) => ytm::history_more(api, token).await?,
                    None => ytm::history(api).await?,
                };
                json!({ "tracks": p.tracks, "continuation": p.continuation })
            }
            "unwanted" => {
                ytm::set_unwanted(api, need(a, "key")?, on(a, "undo")).await?;
                Value::Null
            }
            "uploads" => json!(ytm::uploads(api).await?),
            // The app reads these answers itself. Nothing: comments are turned off.
            "comments" => match opt(a, "continuation") {
                Some(token) => api.call("next", json!({ "continuation": token }), auth).await?,
                None => ytm::comments(api, need(a, "id")?, auth).await?.unwrap_or(Value::Null),
            },
            "comment_action" => {
                let (what, body) = match need(a, "what")? {
                    "comment" => ("create_comment", json!({ "createCommentParams": need(a, "params")?, "commentText": need(a, "text")? })),
                    "reply" => ("create_comment_reply", json!({ "createReplyParams": need(a, "params")?, "commentText": need(a, "text")? })),
                    _ => ("perform_comment_action", json!({ "actions": [need(a, "params")?] })),
                };
                api.call_signed_in(&format!("comment/{what}"), body).await?
            }
            "rating" => json!(match ytm::song_rating(api, need(a, "id")?).await? {
                Some(SongRating::Like) => "like",
                Some(SongRating::Dislike) => "dislike",
                _ => "none",
            }),
            "rate" => {
                let id = need(a, "id")?;
                match need(a, "rating")? {
                    "like" => ytm::set_like(api, id, true).await?,
                    "dislike" => ytm::dislike(api, id).await?,
                    _ => ytm::set_like(api, id, false).await?,
                }
                Value::Null
            }
            "create_playlist" => json!(ytm::create_playlist_with(api, need(a, "title")?, &list(a, "ids")).await?),
            "add_to_playlist" => {
                let how = match a["duplicates"].as_str() {
                    Some("add") => Duplicates::Add,
                    Some("skip") => Duplicates::Skip,
                    _ => Duplicates::Ask,
                };
                json!(ytm::add_videos(api, need(a, "playlist")?, &list(a, "ids"), how).await?)
            }
            "playlists_with" => json!(ytm::playlists_with(api, need(a, "id")?).await?),
            "remove_from_playlist" => {
                let items: Vec<(String, String)> = serde_json::from_value(a["items"].clone())?;
                ytm::remove_videos(api, need(a, "playlist")?, &items).await?;
                Value::Null
            }
            "move_in_playlist" => {
                ytm::move_video(api, need(a, "playlist")?, need(a, "set_id")?, opt(a, "before")).await?;
                Value::Null
            }
            "edit_playlist" => {
                ytm::edit_playlist(api, need(a, "id")?, need(a, "title")?, a["description"].as_str().unwrap_or(""), opt(a, "privacy")).await?;
                Value::Null
            }
            "delete_playlist" => {
                ytm::delete_playlist(api, need(a, "id")?).await?;
                Value::Null
            }
            "subscribe" => {
                ytm::set_subscribed(api, need(a, "id")?, on(a, "on")).await?;
                Value::Null
            }
            "save_collection" => {
                ytm::save_collection(api, need(a, "id")?, on(a, "on")).await?;
                Value::Null
            }
            "save_song" => {
                ytm::save_song(api, need(a, "id")?, on(a, "on")).await?;
                Value::Null
            }
            "report_play" => {
                let id = need(a, "id")?;
                // Without the player's timestamp YouTube takes no play report, whatever the account.
                let sts = self.streams.solver.player(&crate::proxy::http(), crate::jsc::Script::Web).await.ok().map(|p| p.sts);
                let w = std::sync::Arc::new(ytm::report_play(api, id, sts).await?);
                let every = w.flush_every;
                let first = w.flush_at.clone();
                *self.watch.lock().unwrap() = Some((id.to_owned(), w));
                json!({ "first": first, "every": every })
            }
            "report_time" => {
                let id = need(a, "id")?;
                let w = self.watch.lock().unwrap().as_ref().filter(|(i, _)| i == id).map(|(_, w)| w.clone());
                if let Some(w) = w {
                    let n = |k: &str| a[k].as_f64().unwrap_or(0.0);
                    ytm::report_watchtime(api, &w, n("from"), n("to"), n("elapsed"), on(a, "last")).await?;
                }
                Value::Null
            }
            "cache_size" => json!(crate::cache::size(&self.dir)),
            "clear_cache" => json!(crate::cache::clear(&self.dir, true)),
            _ => anyhow::bail!("no such method: {method}"),
        })
    }

    // YouTube Music's order for an account can put an exact title far down, so these are asked for signed out too.
    async fn search_lead(&self, query: &str, auth: bool) -> anyhow::Result<ytm::SearchLead> {
        let own = ytm::search_lead(&self.api, query, auth);
        if !auth || self.personal.load(Relaxed) {
            return own.await;
        }
        let (everyones, own) = tokio::join!(in_time(ytm::search_lead(&self.api, query, false)), own);
        let mut lead = own?;
        match everyones {
            Ok(l) => {
                lead.top = l.top.or(lead.top);
                lead.spelling = l.spelling;
            }
            Err(e) => log::warn!("the signed-out search's top result didn't load: {e:#}"),
        }
        Ok(lead)
    }

    async fn search_tracks(&self, query: &str, videos: bool, auth: bool) -> anyhow::Result<(ytm::SearchPage, bool)> {
        let api = &self.api;
        let split = auth && !self.personal.load(Relaxed);
        if videos {
            if split {
                match in_time(ytm::search_videos_page(api, query, false)).await {
                    Ok(p) if !p.tracks.is_empty() => return Ok((p, false)),
                    Ok(_) => {}
                    Err(e) => log::warn!("the signed-out search's videos didn't load: {e:#}"),
                }
            }
            return Ok((ytm::search_videos_page(api, query, auth).await?, auth));
        }
        let own = ytm::search_songs_page(api, query, auth);
        if !split {
            return Ok((own.await?, auth));
        }
        let (everyones, own) = tokio::join!(in_time(ytm::search_songs_page(api, query, false)), own);
        merge_songs(everyones, own)
    }

    async fn artist(&self, id: &str, auth: bool) -> anyhow::Result<Value> {
        let p = ytm::artist(&self.api, id, auth).await?;
        let releases: Vec<Value> = p.releases.iter().map(|r| {
            let more = match &r.load {
                ArtistReleaseLoad::Ready(s) => json!({ "browse_id": s.browse_id, "params": s.params, "continuation": s.continuation, "single": s.single }),
                _ => Value::Null,
            };
            json!({ "title": r.title, "cards": r.cards, "more": more })
        }).collect();
        Ok(json!({
            "id": p.id, "name": p.name, "banner": p.banner, "subscribers": p.subscribers, "monthly": p.monthly_audience, "subscribed": p.subscribed,
            "channel_id": p.channel_id, "mix": p.mix, "description": p.description, "top": p.top, "top_playlist": p.top_playlist, "releases": releases,
            "videos": p.videos, "library": p.library, "library_list": p.library_list, "playlists": p.playlists, "similar": p.similar,
        }))
    }

    async fn lyrics(&self, a: &Value) -> anyhow::Result<Value> {
        let t: Track = serde_json::from_value(a["track"].clone())?;
        let artist = t.artists.iter().map(|l| l.name.as_str()).collect::<Vec<_>>().join(", ");
        let (bare_song, main_artist) = ytm::lyrics_names(&t);
        let q = lyrics::Query {
            video_id: &t.id, song: &t.title, artist: &artist, album: t.album.as_ref().map(|l| l.name.as_str()), duration: t.duration,
            bare_song: &bare_song, main_artist: &main_artist,
        };
        // Whether QQ Music's copy lost its accented letters.
        let mut garbled = false;
        // The backup is asked for by itself, so what the others have shows without waiting for it.
        let sources = if a["backup"] == true {
            self.backup(&q, a["netease"] != false).await
        } else {
            let set = self.lyrics.fetch(&q, ytm::lyrics(&self.api, &t.id, t.duration.unwrap_or(0) as i32 * 1000)).await?;
            garbled = set.garbled;
            set.sources.into_iter().map(|l| (l, false)).collect()
        };
        Ok(json!(sources.iter().filter(|(l, _)| lyrics::usable(l)).map(|(l, rhythm)| {
            let mut told = told_lyrics(l, *rhythm);
            if garbled && l.provider == lyrics::Provider::PortatoRich {
                told["garbled"] = json!(true);
            }
            told
        }).collect::<Vec<_>>()))
    }

    // By the names someone typed, for a song nothing was found for or that got another's.
    async fn find_lyrics(&self, a: &Value) -> anyhow::Result<Value> {
        let (id, song, artist) = (need(a, "id")?, need(a, "song")?.trim(), opt(a, "artist").unwrap_or_default().trim());
        let duration = a["duration"].as_u64().map(|d| d as u32).filter(|d| *d > 0);
        let q = lyrics::Query { video_id: id, song, artist, album: None, duration, bare_song: song, main_artist: artist };
        let (others, netease) = tokio::join!(self.lyrics.search_manual(id, song, artist, None, duration), async {
            if a["netease"] == false { Ok(Vec::new()) } else { self.lyrics.fetch_netease(&q).await }
        });
        let mut found = Vec::new();
        let mut failed = None;
        for some in [others.map(|s| s.sources), netease] {
            match some {
                Ok(l) => found.extend(l),
                Err(e) => failed = Some(e),
            }
        }
        if let (true, Some(e)) = (found.is_empty(), failed) {
            return Err(e);
        }
        Ok(json!(found.iter().filter(|l| lyrics::usable(l)).map(|l| told_lyrics(l, false)).collect::<Vec<_>>()))
    }

    // Asked only when no other source has a time for each word, also with the names of an "Artist - Song" title.
    async fn backup(&self, q: &lyrics::Query<'_>, netease: bool) -> Vec<(lyrics::Lyrics, bool)> {
        let kept = format!("{}{}", q.video_id, if netease { "" } else { "-" });
        if let Some(had) = self.backup.lock().unwrap().get(&kept) {
            return had.clone();
        }
        // An upload by a fan or a film has the artist in its title, not in its channel's name.
        let guessed = names::guesses(q.bare_song);
        let mut had: Vec<(lyrics::Lyrics, bool)> = Vec::new();
        let mut answered = true;
        for (song, artist) in std::iter::once((q.bare_song, q.main_artist)).chain(guessed.iter().map(|(s, a)| (s.as_str(), a.as_str()))) {
            let named = lyrics::Query { bare_song: song, main_artist: artist, ..*q };
            // Those that were asked by the title as it is are asked again by what it says.
            let (others, more) = tokio::join!(
                async { if song == q.bare_song { Ok(Vec::new()) } else { self.lyrics.search_manual(q.video_id, song, artist, None, q.duration).await.map(|s| s.sources) } },
                async { if netease { self.lyrics.fetch_netease(&named).await } else { Ok(Vec::new()) } },
            );
            for found in [others, more] {
                match found {
                    Ok(l) => had.extend(l.into_iter().map(|l| (l, false))),
                    Err(e) => {
                        answered = false;
                        log::info!("backup lyrics: {e:#}");
                    }
                }
            }
            if had.iter().any(|(l, _)| l.sync == lyrics::Sync::Word) {
                break;
            }
            if !netease {
                continue;
            }
            // Another release can have what this one lacks. One of another length only lends its times.
            match words::find(&proxy::http(), song, artist, q.duration.unwrap_or(0)).await {
                Ok(Some((l, off))) => {
                    had.push((l, off > 1_500));
                    break;
                }
                Ok(None) => {}
                Err(e) => {
                    answered = false;
                    log::info!("word times: {e:#}");
                }
            }
            if song != q.bare_song && had.iter().any(|(l, _)| l.sync == lyrics::Sync::Line) {
                break;
            }
        }
        // Without a length nobody is asked, so that says nothing about the song.
        if answered && q.duration.is_some_and(|d| d > 0) {
            self.backup.lock().unwrap().insert(kept, had.clone());
        }
        had
    }

    async fn link(&self, url: &str) -> anyhow::Result<Value> {
        Ok(match crate::link::parse(url) {
            Some(Link::Song { id, list, start }) => json!({ "song": id, "list": list, "start": start }),
            Some(Link::Page(t)) => target(Some(t)),
            Some(Link::Resolve(address)) => target(ytm::resolve(&self.api, &address).await?),
            _ => Value::Null,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fixes_take_a_clients_place_or_add_one() {
        let one = |name: &str| json!({ "name": name, "id": "1", "version": "2", "ua": "Test/1", "make": "m", "model": "m", "os": "o", "os_version": "3" });
        let was = crate::innertube::ua();
        crate::innertube::swap([one("VISIONOS"), one("OTHER"), json!({ "name": "HALF" })].iter().filter_map(client).collect());
        assert_eq!(crate::innertube::ua(), "Test/1");
        assert_eq!(crate::innertube::added().iter().map(|c| c.name).collect::<Vec<_>>(), ["OTHER"]);
        crate::innertube::swap(Vec::new());
        assert_eq!((crate::innertube::ua(), crate::innertube::added().len()), (was, 0));
    }

    // TUNR_SONGS: what to search for, with ; between. Says which lyrics each first hit has.
    #[test]
    #[ignore = "asks YouTube Music"]
    fn lyrics_for_real() {
        let dir = std::env::temp_dir().join("tunr-lyrics-test");
        start(&json!({ "dir": dir.to_str().unwrap() })).unwrap();
        let mut found = 0;
        for song in std::env::var("TUNR_SONGS").expect("TUNR_SONGS").split(';') {
            // id:<video> is that upload.
            let track = match song.strip_prefix("id:") {
                Some(id) => call("song", &json!({ "id": id })).unwrap(),
                None => call("search_tracks", &json!({ "query": song })).unwrap()["tracks"][0].clone(),
            };
            let got = call("lyrics", &json!({ "track": track })).unwrap_or_default();
            let more = call("lyrics", &json!({ "track": track, "backup": true })).unwrap_or_default();
            let kinds = got.as_array().into_iter().chain(more.as_array()).flatten().map(|l| format!("{} {}", l["provider"], l["sync"])).collect::<Vec<_>>();
            found += usize::from(!kinds.is_empty());
            println!("lyrics of {song}: {}", kinds.join(", "));
        }
        assert!(found > 0);
    }

    #[test]
    fn everyones_songs_lead_and_the_accounts_follow() {
        let page = |ids: &[&str], token: &str| Ok(ytm::SearchPage { tracks: ids.iter().map(|id| Track { id: (*id).into(), ..Default::default() }).collect(), continuation: Some(token.into()) });
        let merged = |everyones, own| {
            let (p, mine) = merge_songs(everyones, own).unwrap();
            (p.tracks.iter().map(|t| t.id.clone()).collect::<String>(), p.continuation.unwrap(), mine)
        };
        let failed = || Err(anyhow::anyhow!("refused"));
        assert_eq!(merged(page(&["a", "b"], "all"), page(&["x", "b", "x"], "own")), ("abx".into(), "all".into(), false));
        assert_eq!(merged(page(&["a"], "all"), failed()), ("a".into(), "all".into(), false));
        assert_eq!(merged(failed(), page(&["x"], "own")), ("x".into(), "own".into(), true));
        assert_eq!(merged(page(&[], "all"), page(&["x"], "own")), ("x".into(), "own".into(), true));
        assert!(merge_songs(failed(), failed()).is_err());
    }

    #[test]
    fn a_file_of_lyrics_is_read() {
        let lrc = read_lyrics("\u{feff}[ti:Song]\n[00:10.00]First line\n[00:15.50]Second line\n", 30_000).unwrap();
        assert_eq!(lrc.lines.iter().filter(|l| !l.text.is_empty()).map(|l| l.start).collect::<Vec<_>>(), [10_000, 15_500]);
        let ttml = r#"<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="1.0" end="3.0"><span begin="1.0" end="2.0">Hello</span> <span begin="2.0" end="3.0">there</span></p></div></body></tt>"#;
        let read = read_lyrics(ttml, 5_000).unwrap();
        assert_eq!((read.sync, read.lines.iter().find(|l| !l.text.is_empty()).unwrap().start), (lyrics::Sync::Word, 1_000));
        assert_eq!(read_lyrics("just\nwords", 0).unwrap().sync, lyrics::Sync::None);
        assert!(read_lyrics("  ", 0).is_none());
    }

    #[test]
    fn errors_come_with_a_kind_the_app_has_words_for() {
        for (said, wanted) in [
            ("sign in first", "sign_in"),
            ("Sign in to play this song", "sign_in"),
            ("Live streams can't be downloaded", "live"),
            ("YouTube is checking this connection. Sign in, or try another network.", "checking"),
            ("YouTube refused this song's stream. Try again later.", "refused"),
            ("YouTube Music didn't take the change", "unchanged"),
            ("YouTube Music did not confirm playlist deletion", "unchanged"),
            ("missing id", "other"),
        ] {
            assert_eq!(kind(&anyhow::anyhow!(said)), wanted, "{said}");
        }
    }

    #[test]
    #[ignore = "asks YouTube Music"]
    fn answers_for_real() {
        let dir = std::env::temp_dir().join("tunr-engine-test");
        start(&json!({ "dir": dir.to_str().unwrap() })).unwrap();
        // A fix to try before it's signed, from android/clients.py.
        if let Ok(clients) = std::env::var("TUNR_CLIENTS") {
            call("settings", &json!({ "clients": serde_json::from_str::<Value>(&clients).unwrap() })).unwrap();
        }
        let ask = |m: &str, a: Value| call(m, &a).unwrap_or_else(|e| panic!("{m}: {e:#}"));
        let home = ask("home", json!({}));
        assert!(!home["shelves"].as_array().unwrap().is_empty());
        let found = ask("search_tracks", json!({ "query": "daft punk one more time" }));
        let track = found["tracks"][0].clone();
        let id = track["id"].as_str().unwrap().to_owned();
        println!("track {track}");
        for (m, a) in [
            ("search_lead", json!({ "query": "daft punk" })),
            ("search_cards", json!({ "query": "daft punk", "filter": "albums" })),
            ("search_cards", json!({ "query": "daft punk", "filter": "artists" })),
            ("suggest", json!({ "input": "daft" })),
            ("radio", json!({ "id": id })),
            ("related", json!({ "id": id })),
            ("search_episodes", json!({ "query": "radiolab" })),
            ("search_cards", json!({ "query": "radiolab", "filter": "podcasts" })),
            ("video_version", json!({ "track": track })),
            ("moods", json!({})),
            ("charts", json!({})),
            ("new_albums", json!({})),
            ("credits", json!({ "id": id })),
            ("likes", json!({ "id": id })),
            ("upload_date", json!({ "id": id })),
            ("plays", json!({ "track": track })),
            ("sponsor", json!({ "id": id })),
            ("link", json!({ "url": format!("https://music.youtube.com/watch?v={id}") })),
            ("lyrics", json!({ "track": track })),
        ] {
            let v = ask(m, a);
            println!("{m}: {}", v.to_string().chars().take(300).collect::<String>());
        }
        let artist = track["artists"][0]["id"].as_str().unwrap();
        println!("artist: {}", ask("artist", json!({ "id": artist }))["name"]);
        let album = track["album"]["id"].as_str().unwrap();
        println!("album: {}", ask("album", json!({ "id": album }))["title"]);
        let e = engine().unwrap();
        let get = |url: String, ua: &str| {
            let got = e.rt.block_on(async { proxy::http().get(url).header("User-Agent", ua).send().await.unwrap() });
            (got.status().as_u16(), e.rt.block_on(got.bytes()).unwrap())
        };
        for download in [false, true] {
            let s = ask("resolve", json!({ "id": id, "download": download }));
            let ua = s["user_agent"].as_str().unwrap();
            println!("stream: itag {} loudness {} source {}", s["itag"], s["loudness_db"], s["source"]);
            // From the start and near the end, where a cut-off stream would fail.
            if let Some(parts) = s["segments"].as_array() {
                for part in [&parts[0], &parts[parts.len() - 1]] {
                    let (status, body) = get(part[1].as_str().unwrap().into(), ua);
                    println!("segment: {status}, {} bytes, starts {:?}", body.len(), &body[..4]);
                    assert_eq!(status, 200);
                }
            } else {
                let size = s["size"].as_u64().unwrap();
                for at in [0, size - 10_000] {
                    let (status, body) = get(format!("{}&range={at}-{}", s["url"].as_str().unwrap(), at + 9_999), ua);
                    assert_eq!((status, body.len()), (200, 10_000));
                }
            }
        }
    }
}
