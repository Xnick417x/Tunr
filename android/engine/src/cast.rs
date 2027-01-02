// Tunr's sound on a TV or speaker on the Wi-Fi, and what of it has been heard there.
use std::collections::VecDeque;
use std::io::Write;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};

use serde_json::{Value, json};

use crate::chromecast::{self, BURST, CHUNK, LATENCY, RATE, lock};
use crate::dlna;

// How much is taken from the player ahead of what's sent.
const AHEAD: u64 = 12 * RATE as u64;
// This much is here before the TV is told to start. The rest of its first seconds goes out as it comes.
const START: u64 = RATE as u64;
// From when a stream's first music goes out to when it's heard, on a TV that doesn't say.
const SETTLES: Duration = Duration::from_millis(LATENCY.as_millis() as u64 - BURST.as_millis() as u64);
// A live stream may never have that much.
const PATIENCE: Duration = Duration::from_secs(4);
const BLOCK: usize = 441;
// Of what was heard, as much stays to go back to.
const KEPT: u64 = RATE as u64;

pub const NAMELESS: &str = "<dc:title>Tunr</dc:title>";

#[derive(Clone, Default, serde::Deserialize)]
#[serde(default)]
pub struct Song {
    id: String,
    title: String,
    artist: String,
    album: String,
    cover: String,
}

// What plays, and the song the TV was last told of.
static SONG: Mutex<Option<Song>> = Mutex::new(None);
static TOLD: Mutex<String> = Mutex::new(String::new());

fn telling() -> Option<Song> {
    let song = lock(&SONG).clone().filter(|s| !s.title.is_empty());
    *lock(&TOLD) = song.as_ref().map(|s| s.id.clone()).unwrap_or_default();
    song
}

pub fn for_cast() -> Value {
    cast_song(telling())
}

fn cast_song(song: Option<Song>) -> Value {
    let Some(s) = song else { return json!({ "metadataType": 0, "title": "Tunr" }) };
    let mut v = json!({ "metadataType": 3, "title": s.title });
    for (key, value) in [("artist", s.artist), ("albumName", s.album)] {
        if !value.is_empty() {
            v[key] = value.into();
        }
    }
    if !s.cover.is_empty() {
        v["images"] = json!([{ "url": s.cover }]);
    }
    v
}

// For the stream at `url`, which the cover is next to: an LG loads none from the internet.
pub fn for_dlna(url: &str) -> String {
    let song = telling().map(|s| Song { cover: if s.cover.is_empty() { String::new() } else { url.replace(".wav", ".jpg") }, ..s });
    dlna_song(song)
}

// The last cover loaded, and where from.
static COVER: Mutex<Option<(String, std::sync::Arc<[u8]>)>> = Mutex::new(None);
const COVER_WAIT: Duration = Duration::from_secs(6);

pub async fn load_cover() {
    let Some(url) = lock(&SONG).as_ref().map(|s| s.cover.clone()).filter(|u| !u.is_empty()) else { return };
    if lock(&COVER).as_ref().is_some_and(|(u, _)| *u == url) {
        return;
    }
    let got = async { crate::proxy::http().get(&url).send().await?.error_for_status()?.bytes().await };
    match got.await {
        Ok(bytes) => *lock(&COVER) = Some((url, bytes.as_ref().into())),
        Err(e) => log::info!("cast: the cover wasn't loaded: {}", e.without_url()),
    }
}

// Aside, as the sound goes on meanwhile.
pub fn give_cover(mut to: std::net::TcpStream) {
    let _ = std::thread::Builder::new().name("cover".into()).spawn(move || {
        let until = Instant::now() + COVER_WAIT;
        let found = loop {
            let wanted = lock(&SONG).as_ref().map(|s| s.cover.clone());
            let found = lock(&COVER).as_ref().filter(|(u, _)| Some(u) == wanted.as_ref()).map(|(_, bytes)| bytes.clone());
            if found.is_some() || Instant::now() > until {
                break found;
            }
            std::thread::sleep(Duration::from_millis(50));
        };
        let _ = to.write_all(&cover_answer(found.as_deref()));
    });
}

fn cover_answer(cover: Option<&[u8]>) -> Vec<u8> {
    let Some(bytes) = cover else { return b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_vec() };
    let kind = if bytes.starts_with(b"\x89PNG") { "png" } else { "jpeg" };
    let mut out = format!("HTTP/1.1 200 OK\r\nContent-Type: image/{kind}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", bytes.len()).into_bytes();
    out.extend_from_slice(bytes);
    out
}

fn dlna_song(song: Option<Song>) -> String {
    let Some(s) = song else { return NAMELESS.to_owned() };
    [("dc:title", s.title), ("dc:creator", s.artist.clone()), ("upnp:artist", s.artist), ("upnp:album", s.album), ("upnp:albumArtURI", s.cover)]
        .into_iter()
        .filter(|(_, value)| !value.is_empty())
        .map(|(tag, value)| format!("<{tag}>{}</{tag}>", crate::notify::xml_escape(&value)))
        .collect()
}

enum Stream {
    Dlna(dlna::Stream),
    Cast(chromecast::Stream),
}

impl Stream {
    fn pauses(&self) -> bool {
        matches!(self, Self::Dlna(s) if s.pauses())
    }

    fn silence(&self) {
        match self {
            Self::Dlna(s) => s.wait_for_track(),
            Self::Cast(s) => s.wait_for_track(),
        }
    }

    fn start(&self) {
        match self {
            Self::Dlna(s) => s.track_ready(),
            Self::Cast(s) => s.track_ready(),
        }
    }
}

// How long after the first music went out the TV plays it, from where it says it is.
struct Delay {
    // It's between these two by what it said so far, this many times since then.
    from: f64,
    to: f64,
    times: u32,
    since: Option<Instant>,
    found: Option<f64>,
}

impl Delay {
    const fn new() -> Self {
        Self { from: 0.0, to: 0.0, times: 0, since: None, found: None }
    }

    // `at` is cut off to whole `step`s, and `head` is how long it could have played by then.
    fn hear(&mut self, at: f64, step: f64, head: f64, now: Instant) {
        let (from, to) = (head - at - step - SLACK, head - at + SLACK);
        // One that doesn't count says 0, and one still at the stream before is ahead of this.
        if !at.is_finite() || at <= 0.0 || to < 0.0 || from > MOST {
            return;
        }
        let both = (self.from.max(from), self.to.min(to));
        // It stopped to load, or this is the first.
        if self.times == 0 || both.0 > both.1 {
            (self.from, self.to, self.times, self.since) = (from, to, 1, Some(now));
            return;
        }
        (self.from, self.to) = both;
        self.times += 1;
        if self.times >= 4 && self.since.is_some_and(|s| now.saturating_duration_since(s) >= Duration::from_millis(900)) {
            let found = ((self.from + self.to) / 2.0).max(0.0);
            if self.found.is_none_or(|f| (f - found).abs() > 0.1) {
                log::info!("cast: the TV starts {found:.2} s after the music goes out");
            }
            self.found = Some(found);
        }
    }

    fn sure(&self) -> bool {
        self.times >= 4 && self.to - self.from < 0.35
    }
}

// How long asking takes, either way.
const SLACK: f64 = 0.06;
const MOST: f64 = 30.0;
static DELAY: Mutex<Delay> = Mutex::new(Delay::new());
static SAID: Mutex<Option<(f64, f64)>> = Mutex::new(None);

// Another stream: about as late as the one before, until it's known.
pub fn began() {
    let mut d = lock(&DELAY);
    *d = Delay { found: d.found, ..Delay::new() };
    *lock(&SAID) = None;
}

pub fn plays_at(at: f64, step: f64, started: Instant) {
    lock(&DELAY).hear(at, step, started.elapsed().as_secs_f64(), Instant::now());
}

// Whether the TV waits for more of the music, rather than get silence: it has enough for now.
pub fn holds(started: Instant, sent: u64) -> bool {
    let pipe = lock(&PIPE);
    let ahead = sent as f64 / f64::from(RATE) - started.elapsed().as_secs_f64();
    ahead > 1.0 && pipe.playing && pipe.waiting.is_none() && !pipe.ended && pipe.end() - pipe.next < CHUNK
}

// Whether it counts at all. What it says is told once a stream.
pub fn says(time: &str) -> bool {
    let at = seconds(time);
    if lock(&DELAY).times == 0 {
        log::info!("cast: the TV says it's at {time:?}");
    }
    *lock(&SAID) = at;
    at.is_some_and(|(at, _)| at > 0.0)
}

pub fn said() -> Option<(f64, f64)> {
    lock(&SAID).take()
}

pub fn sure() -> bool {
    lock(&DELAY).sure()
}

// From "0:01:02" or "0:01:02.5", and how exact that is.
fn seconds(time: &str) -> Option<(f64, f64)> {
    let parts: Vec<f64> = time.trim().split(':').map(|p| p.parse().ok()).collect::<Option<_>>()?;
    let [h, m, s] = parts[..] else { return None };
    Some((h * 3600.0 + m * 60.0 + s, if time.contains('.') { 0.0 } else { 1.0 }))
}

// Frames handed out one after another: where in all that was sent, and where in the music.
struct Run {
    at: u64,
    frame: u64,
    len: u64,
}

struct Pipe {
    // The music not heard yet, from `first` on. What was sent of it stays, to go back to.
    frames: VecDeque<[i16; 2]>,
    first: u64,
    next: u64,
    sent: u64,
    // Where in what was sent the music began.
    start: Option<u64>,
    runs: VecDeque<Run>,
    // When the first music of this stream went out. The TV takes it in gulps but plays on evenly,
    // so this tells where it is, and not how much it has taken.
    began: Option<Instant>,
    paused: Option<Instant>,
    heard: u64,
    playing: bool,
    ended: bool,
    // The TV has nothing of this yet, since this time.
    waiting: Option<Instant>,
    // How long after that it's heard, once the TV has told.
    late: Option<f64>,
}

impl Pipe {
    fn new() -> Self {
        Self { frames: VecDeque::new(), first: 0, next: 0, sent: 0, start: None, runs: VecDeque::new(), began: None, paused: None, heard: 0, playing: false, ended: false, waiting: Some(Instant::now()), late: None }
    }

    fn end(&self) -> u64 {
        self.first + self.frames.len() as u64
    }

    fn write(&mut self, pcm: &[u8]) -> usize {
        let room = AHEAD.saturating_sub(self.end() - self.next) as usize;
        let taken = room.min(pcm.len() / 4);
        self.frames.extend(pcm[..taken * 4].as_chunks::<4>().0.iter().map(|f| [i16::from_le_bytes([f[0], f[1]]), i16::from_le_bytes([f[2], f[3]])]));
        taken * 4
    }

    // Silence when there's nothing to play.
    fn read(&mut self, out: &mut Vec<[i16; 2]>, now: Instant) {
        out.clear();
        if self.playing && self.waiting.is_none() {
            let from = (self.next - self.first) as usize;
            out.extend(self.frames.range(from..(from + BLOCK).min(self.frames.len())));
        }
        let len = out.len() as u64;
        if len > 0 {
            self.began.get_or_insert(now);
            self.start.get_or_insert(self.sent);
            match self.runs.back_mut() {
                Some(r) if r.at + r.len == self.sent && r.frame + r.len == self.next => r.len += len,
                _ => self.runs.push_back(Run { at: self.sent, frame: self.next, len }),
            }
        }
        self.next += len;
        out.resize(BLOCK, [0; 2]);
        self.sent += BLOCK as u64;
    }

    fn heard(&mut self, now: Instant) -> u64 {
        if self.playing && self.waiting.is_none() {
            let late = self.late.unwrap_or(SETTLES.as_secs_f64());
            let gone = self.began.map_or(-1.0, |at| now.saturating_duration_since(at).as_secs_f64() - late);
            if let Some(first) = self.start.filter(|_| gone >= 0.0) {
                let at = (first + (gone * f64::from(RATE)).round() as u64).min(self.sent);
                while self.runs.len() > 1 && self.runs[1].at <= at {
                    self.runs.pop_front();
                }
                if let Some(r) = self.runs.front().filter(|r| r.at <= at) {
                    self.heard = self.heard.max(r.frame + (at - r.at).min(r.len));
                }
            }
            let gone = self.heard.saturating_sub(KEPT).saturating_sub(self.first);
            self.frames.drain(..gone as usize);
            self.first += gone;
        }
        self.heard
    }

    // What was sent but not heard is sent again, and the last `back` frames that were.
    fn rewind(&mut self, now: Instant, back: u64) {
        self.next = self.heard.saturating_sub(back).max(self.first);
        self.sent = 0;
        (self.start, self.began, self.paused) = (None, None, None);
        self.runs.clear();
        self.waiting = Some(now);
    }

    fn ready(&self, now: Instant) -> bool {
        let here = self.end() - self.next;
        self.playing && here > 0 && self.waiting.is_some_and(|at| self.ended || here >= START || now.saturating_duration_since(at) > PATIENCE)
    }
}

static PIPE: LazyLock<Mutex<Pipe>> = LazyLock::new(|| Mutex::new(Pipe::new()));
static STREAM: Mutex<Option<Stream>> = Mutex::new(None);
// Which stream it is: one let go of has nothing to say any more.
static TURN: AtomicU64 = AtomicU64::new(0);
static LOST: AtomicU64 = AtomicU64::new(0);

struct Tap {
    turn: u64,
    block: Vec<[i16; 2]>,
    at: usize,
}

impl rodio::Source for Tap {}

impl Iterator for Tap {
    type Item = f32;

    fn next(&mut self) -> Option<f32> {
        if self.at == 2 * self.block.len() {
            if self.turn == TURN.load(Ordering::SeqCst) {
                lock(&PIPE).read(&mut self.block, Instant::now());
            } else {
                self.block = vec![[0; 2]; BLOCK];
            }
            self.at = 0;
        }
        let s = self.block[self.at / 2][self.at % 2];
        self.at += 1;
        // A little above, as the whole number is cut off on the way out.
        Some((f32::from(s) + 0.25 * f32::from(s.signum())) / f32::from(i16::MAX))
    }
}

pub fn look(on: bool) -> Value {
    dlna::set_allowed(on);
    chromecast::set_allowed(on);
    if on {
        dlna::discover();
        chromecast::discover();
    }
    found()
}

pub fn found() -> Value {
    let cast = chromecast::speakers();
    // A TV that takes both is there once.
    let others = dlna::speakers().into_iter().filter(|d| !cast.iter().any(|c| c.ip() == d.ip()));
    let others: Vec<Value> = others.map(|s| json!({ "id": s.id, "name": s.name, "kind": "dlna" })).collect();
    cast.iter().map(|s| json!({ "id": s.id, "name": s.name, "kind": "cast" })).chain(others).collect()
}

// Takes as long as the TV does to come for the sound.
pub fn connect(id: &str) -> anyhow::Result<Value> {
    leave();
    *lock(&DELAY) = Delay::new();
    let turn = TURN.fetch_add(1, Ordering::SeqCst) + 1;
    let tap = || Tap { turn, block: Vec::new(), at: 0 };
    let lost = move || {
        LOST.fetch_max(turn, Ordering::SeqCst);
    };
    let (stream, volume) = if let Some(s) = dlna::speakers().into_iter().find(|s| s.id == id) {
        let session = dlna::Session::connect(&s)?;
        let volume = session.volume();
        (Stream::Dlna(session.play(tap(), false, lost)?), volume)
    } else if let Some(s) = chromecast::speakers().into_iter().find(|s| s.id == id) {
        let session = chromecast::Session::connect(&s)?;
        let volume = session.volume();
        (Stream::Cast(session.play(tap(), false, lost)?), volume)
    } else {
        anyhow::bail!("the TV isn't there any more");
    };
    // Told to stop or to play elsewhere meanwhile.
    anyhow::ensure!(turn == TURN.load(Ordering::SeqCst), "given up on");
    *lock(&PIPE) = Pipe::new();
    *lock(&STREAM) = Some(stream);
    Ok(json!({ "volume": volume }))
}

pub fn why(e: &anyhow::Error) -> &'static str {
    match (e.downcast_ref::<dlna::Failure>(), e.downcast_ref::<chromecast::Failure>()) {
        (Some(dlna::Failure::Unreachable | dlna::Failure::Refused(716)), _) | (_, Some(chromecast::Failure::Unreachable)) => "unreachable",
        (Some(dlna::Failure::Refused(_)), _) | (_, Some(chromecast::Failure::Refused)) => "refused",
        _ => "failed",
    }
}

pub fn leave() {
    TURN.fetch_add(1, Ordering::SeqCst);
    lock(&STREAM).take();
}

pub fn lost() -> bool {
    LOST.load(Ordering::SeqCst) == TURN.load(Ordering::SeqCst)
}

pub fn volume(v: f32) {
    match &*lock(&STREAM) {
        Some(Stream::Dlna(s)) => s.set_volume(v),
        Some(Stream::Cast(s)) => s.set_volume(v),
        None => {}
    }
}

pub fn write(pcm: &[u8]) -> usize {
    let taken = lock(&PIPE).write(pcm);
    begin();
    taken
}

pub fn heard() -> u64 {
    begin();
    let late = lock(&DELAY).found;
    let mut pipe = lock(&PIPE);
    pipe.late = late;
    pipe.heard(Instant::now())
}

fn begin() {
    let stream = lock(&STREAM);
    let mut pipe = lock(&PIPE);
    if let Some(s) = &*stream
        && pipe.ready(Instant::now())
    {
        pipe.waiting = None;
        // The stream it has is another song's, by its name there.
        if lock(&SONG).as_ref().is_some_and(|s| s.id != *lock(&TOLD)) {
            s.silence();
        }
        s.start();
    }
}

// `back` is how far into it the music is. A TV takes a new name and cover only with a new
// stream, which a skip brings along; a song that just goes on into the next gets one here.
pub fn song(song: Song, back: Duration) {
    let other = song.id != *lock(&TOLD);
    *lock(&SONG) = Some(song);
    let stream = lock(&STREAM);
    let mut pipe = lock(&PIPE);
    if let Some(s) = stream.as_ref().filter(|_| other && pipe.playing && pipe.waiting.is_none()) {
        let now = Instant::now();
        pipe.heard(now);
        s.silence();
        pipe.rewind(now, (back.as_secs_f64() * f64::from(RATE)) as u64);
        drop((stream, pipe));
        begin();
    }
}

pub fn play(on: bool) {
    let stream = lock(&STREAM);
    let mut pipe = lock(&PIPE);
    if pipe.playing == on {
        return;
    }
    let now = Instant::now();
    if !on {
        pipe.heard(now);
    }
    pipe.playing = on;
    let Some(s) = &*stream else { return };
    if pipe.waiting.is_some() {
        return;
    }
    match (on, s) {
        (false, Stream::Dlna(d)) if d.pauses() => {
            pipe.paused = Some(now);
            d.pause();
        }
        (false, _) => {
            s.silence();
            pipe.rewind(now, 0);
        }
        (true, Stream::Dlna(d)) if s.pauses() => {
            let paused = pipe.paused.take().map_or(Duration::ZERO, |at| now.saturating_duration_since(at));
            pipe.began = pipe.began.map(|at| at + paused);
            d.resume();
        }
        // It wouldn't pause after all, and lost what it had.
        (true, _) => {
            s.silence();
            pipe.rewind(now, 0);
        }
    }
}

pub fn flush() {
    let stream = lock(&STREAM);
    let mut pipe = lock(&PIPE);
    if let Some(s) = stream.as_ref().filter(|_| pipe.waiting.is_none()) {
        s.silence();
    }
    *pipe = Pipe { playing: pipe.playing, late: pipe.late, ..Pipe::new() };
}

pub fn end() {
    lock(&PIPE).ended = true;
    begin();
}

#[cfg(test)]
mod tests {
    use super::*;

    fn music(frames: std::ops::Range<u64>) -> Vec<u8> {
        frames.flat_map(|n| [(n % 30_000) as i16 + 1; 2]).flat_map(i16::to_le_bytes).collect()
    }

    fn pipe(seconds: u64) -> Pipe {
        let mut p = Pipe { playing: true, ..Pipe::new() };
        p.write(&music(0..seconds * u64::from(RATE)));
        p
    }

    fn send(p: &mut Pipe, blocks: usize, now: Instant) -> Vec<[i16; 2]> {
        let (mut all, mut out) = (Vec::new(), Vec::new());
        for _ in 0..blocks {
            p.read(&mut out, now);
            all.extend(&out);
        }
        all
    }

    #[test]
    fn what_is_heard_comes_after_what_is_sent() {
        let now = Instant::now();
        let mut p = pipe(12);
        assert!(p.ready(now));
        p.waiting = None;
        send(&mut p, 1000, now);
        let after = |ms| now + Duration::from_millis(ms);
        assert_eq!(p.heard(after(300)), 0);
        assert_eq!(p.heard(after(1_400)), u64::from(RATE));
        assert_eq!(p.first, 0);
        // However the TV took the rest, it plays on evenly.
        send(&mut p, 100, after(1_450));
        assert_eq!(p.heard(after(1_500)), 48_510);
        assert_eq!(p.heard(after(2_400)), 2 * u64::from(RATE));
        assert_eq!(p.first, 2 * u64::from(RATE) - KEPT);
        // It can't have played what it never got.
        assert_eq!(p.heard(after(60_000)), 1_100 * BLOCK as u64);
    }

    #[test]
    fn what_is_heard_follows_the_tvs_own_delay() {
        let now = Instant::now();
        let mut p = pipe(12);
        p.waiting = None;
        send(&mut p, 900, now);
        p.late = Some(1.0);
        assert_eq!(p.heard(now + Duration::from_secs(5)), 4 * u64::from(RATE));
        // A longer one than thought holds it where it is.
        p.late = Some(3.0);
        assert_eq!(p.heard(now + Duration::from_secs(5)), 4 * u64::from(RATE));
    }

    #[test]
    fn a_tv_that_says_whole_seconds_tells_its_delay() {
        let (now, mut d) = (Instant::now(), Delay::new());
        // It plays 5.3 s after it's sent, and is asked every 190 ms.
        let ask = |d: &mut Delay, late: f64, n: std::ops::Range<u32>| {
            for i in n {
                let t = f64::from(i) * 0.19;
                d.hear((20.0 + t - late).floor(), 1.0, 20.0 + t, now + Duration::from_secs_f64(t));
            }
        };
        ask(&mut d, 5.3, 0..3);
        assert!(d.found.is_none() && !d.sure());
        ask(&mut d, 5.3, 3..12);
        assert!(d.sure() && (d.found.unwrap() - 5.3).abs() < 0.2, "{:?}", d.found);
        // It stopped to load for a while.
        ask(&mut d, 8.0, 12..24);
        assert!((d.found.unwrap() - 8.0).abs() < 0.2, "{:?}", d.found);
    }

    #[test]
    fn a_tv_that_does_not_count_says_nothing() {
        let (now, mut d) = (Instant::now(), Delay::new());
        for i in 0..20u32 {
            d.hear(0.0, 1.0, 8.0 + f64::from(i), now + Duration::from_secs(i.into()));
            d.hear(90.0, 0.0, 8.0 + f64::from(i), now + Duration::from_secs(i.into()));
        }
        assert!(d.found.is_none());
        assert_eq!(seconds("0:01:02"), Some((62.0, 1.0)));
        assert_eq!(seconds("1:00:02.5"), Some((3602.5, 0.0)));
        assert_eq!(seconds("NOT_IMPLEMENTED"), None);
    }

    #[test]
    fn silence_in_between_is_not_music_heard() {
        let now = Instant::now();
        let mut p = pipe(1);
        p.waiting = None;
        send(&mut p, 1000, now);
        let after = |ms| now + Duration::from_millis(ms);
        assert_eq!(p.heard(after(9_400)), u64::from(RATE));
        p.write(&music(0..u64::from(RATE)));
        send(&mut p, 100, after(9_400));
        assert_eq!(p.heard(after(10_400)), u64::from(RATE));
        assert_eq!(p.heard(after(10_900)), u64::from(RATE) + 22_050);
    }

    #[test]
    fn going_back_sends_again_what_was_not_heard() {
        let now = Instant::now();
        let mut p = pipe(12);
        p.waiting = None;
        send(&mut p, 900, now);
        let heard = p.heard(now + Duration::from_secs(3));
        assert!(heard > 0);
        p.rewind(now, 0);
        assert!(p.ready(now));
        p.waiting = None;
        assert_eq!(send(&mut p, 1, now)[0][0], (heard % 30_000) as i16 + 1);
        assert_eq!(p.heard(now), heard);
        // A song's first moment again, which doesn't count as heard twice.
        p.rewind(now, 4_410);
        p.waiting = None;
        assert_eq!(send(&mut p, 1, now)[0][0], ((heard - 4_410) % 30_000) as i16 + 1);
        send(&mut p, 839, now);
        assert_eq!(p.heard(now + Duration::from_millis(450)), heard);
        p.rewind(now, 1_000_000);
        assert_eq!(p.next, p.first);
    }

    #[test]
    fn the_tv_is_told_the_song_and_its_cover() {
        let song = Song { id: "a".into(), title: "Rock & <Roll>".into(), artist: "Someone".into(), cover: "https://example.com/c=w800?a&b".into(), ..Song::default() };
        let v = cast_song(Some(song.clone()));
        assert_eq!((v["title"].as_str(), v["images"][0]["url"].as_str(), v.get("albumName")), (Some("Rock & <Roll>"), Some("https://example.com/c=w800?a&b"), None));
        assert_eq!(
            dlna_song(Some(song)),
            "<dc:title>Rock &amp; &lt;Roll&gt;</dc:title><dc:creator>Someone</dc:creator><upnp:artist>Someone</upnp:artist><upnp:albumArtURI>https://example.com/c=w800?a&amp;b</upnp:albumArtURI>"
        );
        let answer = cover_answer(Some(b"\xff\xd8picture"));
        assert!(answer.starts_with(b"HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: 9\r\n") && answer.ends_with(b"\r\n\r\n\xff\xd8picture"));
        assert!(cover_answer(None).starts_with(b"HTTP/1.1 404"));
        assert_eq!((cast_song(None)["title"].as_str(), dlna_song(None).as_str()), (Some("Tunr"), NAMELESS));
    }

    #[test]
    fn it_takes_no_more_than_it_keeps() {
        let mut p = Pipe::new();
        assert_eq!(p.write(&music(0..20 * u64::from(RATE))), 4 * AHEAD as usize);
        assert_eq!(p.write(&music(0..10)), 0);
        assert!(!p.ready(Instant::now()));
    }

    #[test]
    fn samples_go_through_as_they_are() {
        for s in [i16::MIN + 1, -12_345, -1, 0, 1, 2, 777, 32_766, i16::MAX] {
            let x = (f32::from(s) + 0.25 * f32::from(s.signum())) / f32::from(i16::MAX);
            assert_eq!((x.clamp(-1.0, 1.0) * f32::from(i16::MAX)) as i16, s);
        }
    }
}
