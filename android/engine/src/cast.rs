// Tunr's sound on a TV or speaker on the Wi-Fi, and what of it has been heard there.
use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};

use serde_json::{Value, json};

use crate::chromecast::{self, BURST, CHUNK, LATENCY, RATE, lock};
use crate::dlna;

// How much is taken from the player ahead of what's sent.
const AHEAD: u64 = 12 * RATE as u64;
// The TV takes its first seconds at once, so they have to be here before it starts.
const START: u64 = (BURST.as_secs() + 1) * RATE as u64;
// A live stream may never have that much.
const PATIENCE: Duration = Duration::from_secs(4);
const BLOCK: usize = 441;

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
    runs: VecDeque<Run>,
    sent_at: Instant,
    heard: u64,
    playing: bool,
    ended: bool,
    // The TV has nothing of this yet, since this time.
    waiting: Option<Instant>,
}

impl Pipe {
    fn new() -> Self {
        Self { frames: VecDeque::new(), first: 0, next: 0, sent: 0, runs: VecDeque::new(), sent_at: Instant::now(), heard: 0, playing: false, ended: false, waiting: Some(Instant::now()) }
    }

    fn end(&self) -> u64 {
        self.first + self.frames.len() as u64
    }

    fn write(&mut self, pcm: &[u8]) -> usize {
        let room = AHEAD.saturating_sub(self.end() - self.next) as usize;
        let taken = room.min(pcm.len() / 4);
        self.frames.extend(pcm[..taken * 4].chunks_exact(4).map(|f| [i16::from_le_bytes([f[0], f[1]]), i16::from_le_bytes([f[2], f[3]])]));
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
            match self.runs.back_mut() {
                Some(r) if r.at + r.len == self.sent && r.frame + r.len == self.next => r.len += len,
                _ => self.runs.push_back(Run { at: self.sent, frame: self.next, len }),
            }
        }
        self.next += len;
        out.resize(BLOCK, [0; 2]);
        self.sent += BLOCK as u64;
        self.sent_at = now;
    }

    fn heard(&mut self, now: Instant) -> u64 {
        if self.playing && self.waiting.is_none() {
            let since = (now.saturating_duration_since(self.sent_at).as_secs_f64() * f64::from(RATE)) as u64;
            let late = (LATENCY.as_secs_f64() * f64::from(RATE)) as u64;
            if let Some(at) = (self.sent + since.min(CHUNK)).checked_sub(late) {
                while self.runs.len() > 1 && self.runs[1].at <= at {
                    self.runs.pop_front();
                }
                if let Some(r) = self.runs.front().filter(|r| r.at <= at) {
                    self.heard = self.heard.max(r.frame + (at - r.at).min(r.len));
                }
            }
            let gone = (self.heard - self.first) as usize;
            self.frames.drain(..gone);
            self.first = self.heard;
        }
        self.heard
    }

    // What was sent but not heard is sent again.
    fn rewind(&mut self, now: Instant) {
        self.next = self.heard;
        self.sent = 0;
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
    lock(&PIPE).heard(Instant::now())
}

fn begin() {
    let stream = lock(&STREAM);
    let mut pipe = lock(&PIPE);
    if let Some(s) = &*stream
        && pipe.ready(Instant::now())
    {
        pipe.waiting = None;
        s.start();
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
        (false, Stream::Dlna(d)) if d.pauses() => d.pause(),
        (false, _) => {
            s.silence();
            pipe.rewind(now);
        }
        (true, Stream::Dlna(d)) if s.pauses() => {
            pipe.sent_at = now;
            d.resume();
        }
        // It wouldn't pause after all, and lost what it had.
        (true, _) => {
            s.silence();
            pipe.rewind(now);
        }
    }
}

pub fn flush() {
    let stream = lock(&STREAM);
    let mut pipe = lock(&PIPE);
    if let Some(s) = stream.as_ref().filter(|_| pipe.waiting.is_none()) {
        s.silence();
    }
    *pipe = Pipe { playing: pipe.playing, ..Pipe::new() };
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
        send(&mut p, 800, now);
        assert_eq!(p.heard(now), 0);
        send(&mut p, 100, now);
        assert_eq!(p.heard(now), 26_460);
        assert_eq!(p.heard(now + Duration::from_millis(50)), 28_665);
        assert_eq!(p.first, 28_665);
    }

    #[test]
    fn silence_in_between_is_not_music_heard() {
        let now = Instant::now();
        let mut p = pipe(1);
        p.waiting = None;
        send(&mut p, 1000, now);
        assert_eq!(p.heard(now), u64::from(RATE));
        p.write(&music(0..u64::from(RATE)));
        send(&mut p, 100, now);
        assert_eq!(p.heard(now), u64::from(RATE));
        send(&mut p, 800, now);
        assert_eq!(p.heard(now), 2 * u64::from(RATE) - 17_640 + 17_640);
    }

    #[test]
    fn going_back_sends_again_what_was_not_heard() {
        let now = Instant::now();
        let mut p = pipe(12);
        p.waiting = None;
        send(&mut p, 900, now);
        let heard = p.heard(now);
        p.rewind(now);
        assert!(p.ready(now));
        p.waiting = None;
        assert_eq!(send(&mut p, 1, now)[0][0], (heard % 30_000) as i16 + 1);
        assert_eq!(p.heard(now), heard);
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
