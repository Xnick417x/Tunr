use std::collections::{HashMap, HashSet};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde_json::{Value, json};

use crate::innertube::{self, MadeFor, Stream, VideoStream, Want};
use crate::jsc::{Player, Script, Solver};
use crate::proxy::Over;
use crate::tv;
use crate::webmusic::{self, Session};
use crate::ytmapi::Api;

// How long a source that refused a song is passed over for it.
const PASS_OVER: Duration = Duration::from_secs(30 * 60);
// How long every song is asked for in parts after a file was refused.
const PARTS_FIRST: Duration = Duration::from_secs(10 * 60);
// Its player script is prepared within this too, a few seconds for each new version.
const TV_LIMIT: Duration = Duration::from_secs(30);
// YouTube cuts files off for about one visitor ID in three, so this many new ones are tried in a row.
const NEW_VISITORS: u32 = 4;
// The longest a song is waited for that YouTube holds back.
const MAX_HOLD: f64 = 45.0;

#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
pub enum Source {
    Premium,
    Hls,
    File,
    Kids,
    // YouTube's TV app, signed in.
    Tv,
    // A client the app's fixes added.
    Added,
}

impl Source {
    fn key(self) -> &'static str {
        match self {
            Source::Premium => "premium",
            Source::Hls => "hls",
            Source::File => "file",
            Source::Kids => "kids",
            Source::Tv => "tv",
            Source::Added => "added",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        [Source::Premium, Source::Hls, Source::File, Source::Kids, Source::Tv, Source::Added].into_iter().find(|s| s.key() == key)
    }
}

pub struct Streams {
    pub solver: Solver,
    refused: Mutex<HashMap<(String, Source), Instant>>,
    // Whether this visitor ID's files play past their first MiB, and when that was checked.
    files: tokio::sync::Mutex<Option<(String, bool, Instant)>>,
    // What each song's file was made for, and the songs whose file was asked for anew after a refusal.
    made: Mutex<HashMap<String, MadeFor>>,
    anew: Mutex<HashSet<String>>,
    // Until then songs are asked for in parts first, which have no Opus.
    parts_until: Mutex<Option<Instant>>,
    // The account asked about, and whether it has Premium.
    premium: tokio::sync::Mutex<Option<(u64, bool, Instant)>>,
    tv: Mutex<tv::Record>,
}

impl Streams {
    pub fn new(dir: &std::path::Path) -> Self {
        Self { solver: Solver::new(dir), refused: Default::default(), files: Default::default(), made: Default::default(), anew: Default::default(), parts_until: Default::default(), premium: Default::default(), tv: Default::default() }
    }

    // The player told us googlevideo turned this source down for the song.
    pub async fn refused(&self, api: &Api, id: &str, source: &str) {
        let made = self.made.lock().unwrap().remove(id);
        if Source::from_key(source) == Some(Source::File)
            && let Some(made) = made
            && self.other_file(api, id, made).await
        {
            return;
        }
        self.note_refusal(id, source);
    }

    // Whether the song's file is worth asking for once more: as another visitor, or because its address had run out.
    async fn other_file(&self, api: &Api, id: &str, made: MadeFor) -> bool {
        let first = self.anew.lock().unwrap().insert(id.to_owned());
        if !made.visitor_refused(crate::unix_secs(), crate::proxy::exit()) {
            return first;
        }
        if api.other_visitor(&made.visitor).await == made.visitor {
            return false;
        }
        log::info!("{id}: its file was refused partway, going on as another visitor");
        first
    }

    pub fn note_refusal(&self, id: &str, source: &str) {
        let Some(source) = Source::from_key(source) else { return };
        log::warn!("{id}: {source:?} refused its stream");
        if source == Source::File {
            self.parts_first(Some(PARTS_FIRST));
        }
        self.refused.lock().unwrap().insert((id.to_owned(), source), Instant::now());
    }

    fn parts_first(&self, long: Option<Duration>) {
        *self.parts_until.lock().unwrap() = long.map(|d| Instant::now() + d);
    }

    fn in_parts(&self) -> bool {
        self.parts_until.lock().unwrap().is_some_and(|t| Instant::now() < t)
    }

    fn passed_over(&self, id: &str, source: Source) -> bool {
        self.refused.lock().unwrap().get(&(id.to_owned(), source)).is_some_and(|at| at.elapsed() < PASS_OVER)
    }

    pub async fn is_premium(&self, api: &Api, session: &Session) -> bool {
        let epoch = api.epoch();
        let mut slot = self.premium.lock().await;
        if let Some((e, yes, at)) = *slot
            && e == epoch
            && (yes || at.elapsed() < Duration::from_secs(300))
        {
            return yes;
        }
        let yes = match session.premium(&crate::proxy::http()).await {
            Ok(from) => from.is_some(),
            Err(e) => {
                log::warn!("Premium check failed: {e:#}");
                false
            }
        };
        log::info!("account has Premium: {yes}");
        *slot = Some((epoch, yes, Instant::now()));
        yes
    }

    // Prepares the solver ahead of the first song, when the account can use it.
    pub async fn warm(&self, api: &Api) {
        let Some(session) = api.account() else { return };
        let script = if self.is_premium(api, &session).await { Script::Web } else { Script::Tv };
        if !self.solver.ready(script)
            && let Err(e) = self.solver.warm(&crate::proxy::http(), script).await
        {
            log::warn!("solver warm-up failed: {e:#}");
        }
    }

    pub async fn resolve(&self, api: &Api, id: &str, want: Want, high: bool) -> anyhow::Result<Value> {
        let found = match self.usual(api, id, want, high).await {
            Err(e) if crate::api::kind(&e) != "offline" && !only_live(&e) => self.rescue(api, id, want, e).await,
            done => done,
        }?;
        anyhow::ensure!(want != Want::Opus || found["live"] != true, "Live streams can't be downloaded");
        Ok(found)
    }

    // What is left to ask when the usual ways fail, such as after a change at YouTube.
    async fn rescue(&self, api: &Api, id: &str, want: Want, e: anyhow::Error) -> anyhow::Result<Value> {
        let http = crate::proxy::http();
        let vd = api.visitor_data(false).await?;
        // Both were asked already for a song that isn't available or needs an account.
        if !needs_account(&e) && !not_available(&e) && crate::api::kind(&e) != "sign_in" {
            if !self.passed_over(id, Source::Hls)
                && let Ok(v) = self.hls(api, id).await
            {
                return Ok(v);
            }
            if !self.passed_over(id, Source::Kids)
                && let Ok(s) = innertube::ios_producer_audio_stream(&http, id, &vd).await
            {
                return Ok(file(s, innertube::ios_producer_ua(), Source::Kids));
            }
        }
        if !self.passed_over(id, Source::Added) {
            for client in innertube::added() {
                match innertube::audio_stream_as(&http, id, &vd, want, &client).await {
                    Ok(s) => return Ok(file(s, client.ua, Source::Added)),
                    Err(e) => log::warn!("{id}: {} failed ({e:#})", client.name),
                }
            }
        }
        Err(e)
    }

    async fn usual(&self, api: &Api, id: &str, want: Want, high: bool) -> anyhow::Result<Value> {
        let session = api.account();
        let http = crate::proxy::http();
        let mut signed_in_error = None;
        if high
            && let Some(s) = &session
            && !self.passed_over(id, Source::Premium)
            && (self.solver.ready(Script::Web) || want == Want::Opus)
            && self.is_premium(api, s).await
        {
            match s.audio_stream(&http, &self.solver, id, want).await {
                Ok(audio) => return Ok(signed_in(audio)),
                Err(e) => {
                    log::warn!("{id}: high quality failed ({e:#})");
                    signed_in_error = Some(e);
                }
            }
        }
        if self.in_parts() && !self.passed_over(id, Source::Hls) {
            match self.hls(api, id).await {
                Ok(v) => return Ok(v),
                Err(e) => log::warn!("{id}: HLS failed ({e:#})"),
            }
        }
        if !self.passed_over(id, Source::File) {
            match self.uncut(api, |http, vd| async move { innertube::audio_stream(&http, id, &vd, want).await }, |s| (s.url.clone(), s.size)).await {
                Ok((s, Some(visitor))) => {
                    self.made.lock().unwrap().insert(id.to_owned(), MadeFor::new(visitor, &s.url));
                    return Ok(file(s, innertube::ua(), Source::File));
                }
                Ok(_) if !self.passed_over(id, Source::Hls) => return self.hls(api, id).await,
                // Cut off as a file and refused in parts: what's left is asked below.
                Ok(_) => {}
                Err(e) if only_live(&e) => return self.hls(api, id).await,
                Err(e) if needs_account(&e) => {
                    let Some(s) = &session else {
                        anyhow::ensure!(!bot_check(&e), "YouTube is checking this connection. Sign in, or try another network.");
                        anyhow::bail!("Sign in to play this song");
                    };
                    return self.account(api, s, id, want, signed_in_error).await;
                }
                Err(e) if !not_available(&e) => return Err(e),
                Err(e) => {
                    if let Some(s) = &session
                        && let Ok(v) = self.account(api, s, id, want, signed_in_error).await
                    {
                        return Ok(v);
                    }
                    let vd = api.visitor_data(false).await?;
                    return match innertube::ios_producer_audio_stream(&http, id, &vd).await {
                        Ok(s) => Ok(file(s, innertube::ios_producer_ua(), Source::Kids)),
                        Err(_) => Err(e),
                    };
                }
            }
        }
        if !self.passed_over(id, Source::Hls) {
            return self.hls(api, id).await;
        }
        let failed = if self.passed_over(id, Source::Kids) {
            anyhow::anyhow!("YouTube refused this song's stream. Try again later.")
        } else {
            let vd = api.visitor_data(false).await?;
            match innertube::ios_producer_audio_stream(&http, id, &vd).await {
                Ok(s) => return Ok(file(s, innertube::ios_producer_ua(), Source::Kids)),
                Err(e) => e,
            }
        };
        // Streams cut off for someone signed out can still be whole for the account.
        if let Some(s) = &session
            && let Ok(v) = self.account(api, s, id, want, signed_in_error).await
        {
            return Ok(v);
        }
        Err(failed)
    }

    // A song only an account gets. The web player's streams need Premium, the TV app's don't.
    async fn account(&self, api: &Api, s: &Session, id: &str, want: Want, web_error: Option<anyhow::Error>) -> anyhow::Result<Value> {
        let web_first = web_error.is_none() && self.is_premium(api, s).await;
        let web_failed = web_error.is_some();
        let mut last = web_error;
        for source in if web_first { [Source::Premium, Source::Tv] } else { [Source::Tv, Source::Premium] } {
            if self.passed_over(id, source) || (source == Source::Premium && web_failed) {
                continue;
            }
            let got = match source {
                Source::Tv => self.tv(api, s, id, want).await,
                _ => s.audio_stream(&crate::proxy::http(), &self.solver, id, want).await.map(signed_in),
            };
            match got {
                Ok(v) => return Ok(v),
                Err(e) => {
                    log::warn!("{id}: {source:?} failed ({e:#})");
                    last = Some(e);
                }
            }
        }
        Err(last.unwrap_or_else(|| anyhow::anyhow!("YouTube refused this song's stream. Try again later.")))
    }

    async fn tv_player(&self, api: &Api, s: &Session) -> anyhow::Result<(reqwest::Client, Player, String)> {
        let http = crate::proxy::http();
        let player = self.solver.player(&http, Script::Tv).await?;
        let visitor = match &s.visitor_data {
            Some(v) => v.clone(),
            None => api.visitor_data(false).await?,
        };
        Ok((http, player, visitor))
    }

    async fn tv_video(&self, api: &Api, s: &Session, id: &str, height: u64) -> anyhow::Result<Value> {
        let ask = async {
            let (http, player, visitor) = self.tv_player(api, s).await?;
            tv::video_stream(&http, s, &visitor, &self.solver, &player, id, height).await
        };
        let (v, available_at) = tokio::time::timeout(TV_LIMIT, ask).await.unwrap_or_else(|_| Err(tv::TimedOut(TV_LIMIT).into()))?;
        let mut found = picture(&v);
        found["wait_ms"] = json!(hold(available_at, crate::unix_ms() as f64 / 1000.0)?);
        Ok(found)
    }

    async fn tv(&self, api: &Api, s: &Session, id: &str, want: Want) -> anyhow::Result<Value> {
        anyhow::ensure!(!self.tv.lock().unwrap().resting(Instant::now()), "turned away too often, asked again later");
        let asked = Instant::now();
        let ask = async {
            let (http, player, visitor) = self.tv_player(api, s).await?;
            tv::audio_stream(&http, s, &visitor, &self.solver, &player, id, want).await
        };
        let found = tokio::time::timeout(TV_LIMIT, ask).await.unwrap_or_else(|_| Err(tv::TimedOut(TV_LIMIT).into()));
        match &found {
            Ok(_) => self.tv.lock().unwrap().worked(asked),
            Err(e) if tv::turned_away(e) => self.tv.lock().unwrap().refused(false, Instant::now()),
            Err(_) => {}
        }
        let found = found?;
        let hold = hold(found.available_at, crate::unix_ms() as f64 / 1000.0)?;
        let mut v = file(found.stream, found.user_agent, Source::Tv);
        v["wait_ms"] = json!(hold);
        Ok(v)
    }

    // A file that isn't cut off, with the visitor ID it was made for. None: each one tried was.
    async fn uncut<T, F: Future<Output = anyhow::Result<T>>>(&self, api: &Api, call: impl Fn(reqwest::Client, String) -> F, about: impl Fn(&T) -> (String, u64)) -> anyhow::Result<(T, Option<String>)> {
        let mut tries = 0;
        loop {
            let (found, visitor) = ask(api, |http, vd| {
                let answer = call(http, vd.clone());
                async move { Ok((answer.await?, vd)) }
            })
            .await?;
            let (url, size) = about(&found);
            if self.whole(&url, size, &visitor).await {
                return Ok((found, Some(visitor)));
            }
            tries += 1;
            if tries > NEW_VISITORS || api.other_visitor(&visitor).await == visitor {
                self.parts_first(Some(PASS_OVER));
                return Ok((found, None));
            }
            log::info!("files are cut off for this visitor ID, trying another ({tries})");
        }
    }

    // Some visitor IDs get no more than a file's first MiB, so what comes after it is asked for first.
    async fn whole(&self, url: &str, size: u64, visitor: &str) -> bool {
        const PAST: u64 = 1_200_000;
        if size <= PAST + 100 {
            return true;
        }
        let mut slot = self.files.lock().await;
        if let Some((of, ok, at)) = &*slot
            && of == visitor
            && at.elapsed() < Duration::from_secs(if *ok { 600 } else { 1800 })
        {
            return *ok;
        }
        let asked = crate::proxy::http().get(format!("{url}&range={PAST}-{}", PAST + 99)).header("User-Agent", innertube::ua()).timeout(Duration::from_secs(6)).send().await;
        let Ok(got) = asked else { return true };
        let ok = got.status() != reqwest::StatusCode::FORBIDDEN;
        log::info!("file streams play whole for this visitor ID: {ok}");
        *slot = Some((visitor.to_owned(), ok, Instant::now()));
        if ok {
            self.parts_first(None);
        }
        ok
    }

    // As a file, or in parts where files are cut off or the app found its file refused.
    pub async fn video(&self, api: &Api, id: &str, height: u64, segments: bool) -> anyhow::Result<Value> {
        let call = |http: reqwest::Client, vd: String| async move { innertube::video_stream(&http, id, &vd, height).await };
        let parts = segments || self.in_parts();
        // In parts it plays with any visitor ID.
        let v = if parts { ask(api, call).await.map(|v| (v, None)) } else { self.uncut(api, call, |v| (v.url.clone(), v.size.unwrap_or(0))).await };
        // Artists' stations and children's videos.
        if let Err(e) = &v
            && not_available(e)
        {
            let visitor = api.visitor_data(false).await?;
            if let Ok(v) = innertube::ios_producer_video_stream(&crate::proxy::http(), id, &visitor, height).await {
                return Ok(picture(&v));
            }
        }
        let (v, whole) = match (v, api.account()) {
            (Err(e), Some(s)) if needs_account(&e) || not_available(&e) => return self.tv_video(api, &s, id, height).await,
            (v, _) => v?,
        };
        let mut found = picture(&v);
        found["user_agent"] = json!(innertube::ua());
        if v.live {
            return Ok(found);
        }
        if (whole.is_none() || v.size.is_none())
            && let Some(master) = &v.hls
        {
            let parts = innertube::hls_video(&crate::proxy::http(), master, innertube::ua(), v.height).await?;
            found["segments"] = json!(parts);
        }
        Ok(found)
    }

    async fn hls(&self, api: &Api, id: &str) -> anyhow::Result<Value> {
        let s = ask(api, |http, vd| async move { innertube::hls_audio(&http, id, &vd).await }).await?;
        // The app follows a live stream's growing playlist by itself.
        if let Some(live) = s.live {
            return Ok(json!({ "source": Source::Hls.key(), "user_agent": innertube::ua(), "loudness_db": s.loudness_db, "live": true, "url": live.media_url }));
        }
        Ok(json!({
            "source": Source::Hls.key(), "user_agent": innertube::ua(), "duration_ms": s.duration_ms, "loudness_db": s.loudness_db,
            "itag": 234, "opus": false, "segments": s.segments.iter().map(|(at, url)| json!([at, url])).collect::<Vec<_>>(),
        }))
    }
}

fn picture(v: &VideoStream) -> Value {
    json!({ "source": "video", "url": v.url, "size": v.size, "itag": v.itag, "width": v.width, "height": v.height, "user_agent": v.user_agent, "live": v.live })
}

fn file(s: Stream, ua: &str, source: Source) -> Value {
    json!({
        "source": source.key(), "url": s.url, "size": s.size, "duration_ms": s.duration_ms, "loudness_db": s.loudness_db,
        "opus": s.opus, "itag": s.itag, "bitrate": s.bitrate, "user_agent": ua,
    })
}

// How long until a stream may be fetched (ms): the app waits, so a skipped song stops it.
fn hold(available_at: Option<f64>, now: f64) -> anyhow::Result<u64> {
    let secs = available_at.map_or(0.0, |at| (at - now).max(0.0));
    anyhow::ensure!(secs <= MAX_HOLD, "YouTube holds this song back for {secs:.0} s");
    Ok((secs * 1000.0) as u64)
}

fn signed_in(audio: webmusic::Audio) -> Value {
    match audio {
        webmusic::Audio::YouTube(s) => file(s, webmusic::UA, Source::Premium),
        webmusic::Audio::Feed(f) => json!({ "source": "feed", "url": f.url, "size": 0, "duration_ms": f.duration_ms, "user_agent": webmusic::UA }),
    }
}

// Asks the anonymous player: over IPv6 when IPv4 is refused, then as a new visitor.
async fn ask<T, F: Future<Output = anyhow::Result<T>>>(api: &Api, call: impl Fn(reqwest::Client, String) -> F) -> anyhow::Result<T> {
    let ways = crate::proxy::ways();
    let vd = api.visitor_data(false).await?;
    let mut e = match call(ways.http(), vd.clone()).await {
        Ok(found) => return Ok(found),
        Err(e) if only_live(&e) => return Err(e),
        Err(e) => e,
    };
    if no_answer(&e) && ways.left_ipv6().await {
        e = match call(ways.http(), vd.clone()).await {
            Ok(found) => return Ok(found),
            Err(e) => e,
        };
    }
    if ipv6_may_help(&e)
        && let Some(way) = ways.try_ipv6().await
        && let Ok(found) = call(way.client(), vd).await
    {
        return Ok(found);
    }
    if needs_account(&e) {
        return Err(e);
    }
    log::info!("player: {e:#}; retrying as a new visitor");
    call(ways.http(), api.visitor_data(true).await?).await
}

fn needs_account(e: &anyhow::Error) -> bool {
    let msg = e.to_string();
    msg.contains("LOGIN_REQUIRED") || msg.contains("Premium")
}

fn only_live(e: &anyhow::Error) -> bool {
    e.is::<innertube::OnlyLive>()
}

fn bot_check(e: &anyhow::Error) -> bool {
    e.downcast_ref::<innertube::Refused>().is_some_and(|r| r.status == "LOGIN_REQUIRED" && r.reason.to_ascii_lowercase().contains("not a bot"))
}

fn connection_refused(e: &anyhow::Error) -> bool {
    bot_check(e)
        || crate::proxy::hit_bot_check(e.as_ref())
        || e.chain().any(|c| c.downcast_ref::<reqwest::Error>().and_then(reqwest::Error::status) == Some(reqwest::StatusCode::FORBIDDEN))
}

fn no_answer(e: &anyhow::Error) -> bool {
    e.downcast_ref::<innertube::Failed>().is_some_and(|f| f.error.status().is_none())
}

fn not_available(e: &anyhow::Error) -> bool {
    e.downcast_ref::<innertube::Refused>().is_some_and(|r| matches!(r.status.as_str(), "ERROR" | "UNPLAYABLE"))
}

fn ipv6_may_help(e: &anyhow::Error) -> bool {
    let over = e.downcast_ref::<innertube::Refused>().map(|r| r.over).or_else(|| e.downcast_ref::<innertube::Failed>().map(|f| f.over));
    match over {
        Some(Over::V4) => connection_refused(e) || not_available(e),
        Some(Over::Unknown) => connection_refused(e),
        _ => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn clients_connect_anew_once_ipv6_is_down() {
        let server = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let ways = crate::proxy::Ways::to(vec![server.local_addr().unwrap()]);
        let _ = ways.http();
        assert!(ways.ipv6_lost().await);
        assert!(!ways.over_ipv6());
    }

    #[test]
    fn a_held_back_song_is_waited_for_but_not_forever() {
        assert_eq!(hold(None, 100.0).unwrap(), 0);
        assert_eq!(hold(Some(90.0), 100.0).unwrap(), 0);
        assert_eq!(hold(Some(105.5), 100.0).unwrap(), 5500);
        assert!(hold(Some(146.0), 100.0).is_err());
    }

    #[test]
    fn parts_come_first_only_for_a_while_after_a_refusal() {
        let s = Streams::new(&std::env::temp_dir().join("tunr-parts-first"));
        assert!(!s.in_parts());
        s.note_refusal("a", Source::Hls.key());
        assert!(!s.in_parts());
        s.note_refusal("a", Source::File.key());
        assert!(s.in_parts() && s.passed_over("a", Source::File));
        s.parts_first(Some(Duration::ZERO));
        assert!(!s.in_parts() && s.passed_over("a", Source::File));
    }

    #[tokio::test]
    async fn a_refused_file_is_asked_for_as_another_visitor_first() {
        let (api, page) = crate::ytmapi::TestPage::api().await;
        let s = Streams::new(&std::env::temp_dir().join("tunr-other-visitor"));
        let made = |visitor: &str, expires: u64| {
            s.made.lock().unwrap().insert("a".into(), MadeFor::new(visitor.into(), &format!("https://a.test/file?expire={expires}")));
        };
        let soon = crate::unix_secs() + 3600;
        assert_eq!(api.visitor_data(false).await.unwrap(), "id-1");
        made("id-1", soon);
        s.refused(&api, "a", "file").await;
        assert!(!s.passed_over("a", Source::File) && !s.in_parts());
        assert_eq!(api.visitor_data(false).await.unwrap(), "id-2");
        // Once more, and the song comes in parts. The next one still gets a new visitor ID.
        made("id-2", soon);
        s.refused(&api, "a", "file").await;
        assert!(s.passed_over("a", Source::File) && s.in_parts());
        assert_eq!((api.visitor_data(false).await.unwrap().as_str(), page.reads()), ("id-3", 3));
    }

    #[tokio::test]
    async fn an_address_that_ran_out_says_nothing_of_the_visitor() {
        let (api, page) = crate::ytmapi::TestPage::api().await;
        let s = Streams::new(&std::env::temp_dir().join("tunr-ran-out"));
        api.visitor_data(false).await.unwrap();
        s.made.lock().unwrap().insert("a".into(), MadeFor::new("id-1".into(), "https://a.test/file?expire=5"));
        s.refused(&api, "a", "file").await;
        assert!(!s.passed_over("a", Source::File) && !s.in_parts());
        assert_eq!((api.visitor_data(false).await.unwrap().as_str(), page.reads()), ("id-1", 1));
    }

    #[test]
    fn every_source_is_known_by_its_key() {
        for s in [Source::Premium, Source::Hls, Source::File, Source::Kids, Source::Tv, Source::Added] {
            assert_eq!(Source::from_key(s.key()), Some(s));
        }
    }
}
