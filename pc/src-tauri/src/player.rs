//! The player: a queue of songs, played one after another. The sound card is held by a thread of its
//! own (its output can't move between threads); everything else talks to it through [Cmd]s.

use crate::yt::{Song, YouTube};
use serde::{Deserialize, Serialize};
use std::sync::mpsc::{self, RecvTimeoutError};
use crate::analysis::{self, Analysis};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

#[derive(Clone, Serialize)]
pub struct Status {
    pub queue: Vec<Song>,
    pub index: Option<usize>,
    pub playing: bool,
    pub loading: bool,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub volume: f32,
    pub error: Option<String>,
    /// The song starts again when it ends.
    pub repeat: bool,
    /// How long this song and the one before sound together; 0 when it began on its own.
    pub passage_ms: u64,
    /// What the playing song's file holds (codec, bits, rate), once it's open.
    pub quality: Option<crate::audio::Quality>,
    /// Your own lossless file that plays in the song's place, when one is its very recording: its name.
    pub from_file: Option<String>,
    /// How much wider the stereo is made, 0 (off: the sound as it came) to 1.
    pub width: f32,
}

/// A transition chosen by hand in the editor, between two songs.
#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct Custom {
    pub a: String,
    pub b: String,
    /// How the loudness moves ("even", "early", "overlap", "late", "cut"), where the basses change hands
    /// ("none", "start", "mid", "end"), and which filter sweeps ("none", "out_high", "out_low", "in_low").
    pub volume: String,
    pub eq: String,
    pub filter: String,
    /// Where in the first song it starts, how long it lasts, and where the second comes in.
    pub start_ms: f64,
    pub len_ms: f64,
    pub b_from_ms: f64,
    /// The second song's speed brought to the first's tempo while they're together.
    pub match_tempo: bool,
}

enum Cmd {
    /// A song's audio, for the play numbered so: (play, its id, bytes).
    Load(u64, String, Vec<u8>),
    /// The next song's audio, ready before the one playing ends: (play it follows, its place, bytes, length, fade allowed).
    Ready(u64, usize, String, Vec<u8>, u64, bool),
    Pause(bool),
    Seek(u64),
    Volume(f32),
    Stop,
    /// Sound goes out by this device from now on; none, whichever the computer uses.
    Output(Option<String>),
}

struct Shared {
    status: Status,
    /// Counts the songs started: an answer for an older one is dropped.
    play: u64,
    /// The sound card has the current song.
    loaded: bool,
    /// Songs that failed one after another: after a few, it stops trying.
    failed: u32,
    /// The play whose next song is being fetched ahead.
    fetching: u64,
    /// Where the next song loaded starts, for hearing a transition from just before it.
    start_at: Option<u64>,
}

#[derive(Clone)]
pub struct Player {
    shared: Arc<Mutex<Shared>>,
    tx: mpsc::Sender<Cmd>,
    yt: Arc<YouTube>,
    level: Arc<AtomicU32>,
    kicks: Arc<AtomicU32>,
    pub mix: Arc<Mutex<crate::mix::Mix>>,
    /// Seconds of crossfade between songs, as a float's bits; 0 plays them back to back.
    fade: Arc<AtomicU32>,
    /// Songs run into each other as a DJ would, beat on beat.
    automix: Arc<AtomicBool>,
    /// What was heard in each song (tempo, beats, start and end), by its id.
    analyses: Arc<Mutex<HashMap<String, Arc<Analysis>>>>,
    /// Transitions made in the editor, by the pair of songs.
    customs: Arc<Mutex<HashMap<(String, String), Custom>>>,
    /// What each song opened holds, by its id.
    qualities: Arc<Mutex<HashMap<String, crate::audio::Quality>>>,
    /// The device chosen to play on (none: the computer's own), and the one sound goes out by now.
    output: Arc<Mutex<(Option<String>, String)>>,
    /// Your own files: one that is a song's very recording, in lossless, plays in its place.
    local: Arc<crate::local::Local>,
    /// The file each song plays from instead, by the song's id.
    copies: Arc<Mutex<HashMap<String, String>>>,
    /// The most a song may play at from your files: 0 the song as it is, 1 Lossless, 2 Hi-Res.
    cap: Arc<std::sync::atomic::AtomicU8>,
}

/// Where sound can go out: the devices, the one chosen (none: the computer's own) and the one in use.
#[derive(Clone, Serialize)]
pub struct Outputs {
    pub devices: Vec<String>,
    pub chosen: Option<String>,
    pub current: String,
}

impl Player {
    pub fn new(yt: Arc<YouTube>, local: Arc<crate::local::Local>) -> Self {
        let (tx, rx) = mpsc::channel();
        let player = Player {
            shared: Arc::new(Mutex::new(Shared {
                status: Status {
                    queue: Vec::new(),
                    index: None,
                    playing: false,
                    loading: false,
                    position_ms: 0,
                    duration_ms: 0,
                    volume: 0.8,
                    error: None,
                    repeat: false,
                    passage_ms: 0,
                    quality: None,
                    from_file: None,
                    width: 0.0,
                },
                play: 0,
                loaded: false,
                failed: 0,
                fetching: 0,
                start_at: None,
            })),
            tx,
            yt,
            level: Arc::new(AtomicU32::new(0)),
            kicks: Arc::new(AtomicU32::new(0)),
            mix: Arc::new(Mutex::new(crate::mix::Mix::new())),
            fade: Arc::new(AtomicU32::new(0)),
            automix: Arc::new(AtomicBool::new(false)),
            analyses: Arc::new(Mutex::new(HashMap::new())),
            customs: Arc::new(Mutex::new(HashMap::new())),
            qualities: Arc::new(Mutex::new(HashMap::new())),
            output: Arc::new(Mutex::new((None, String::new()))),
            local,
            copies: Arc::new(Mutex::new(HashMap::new())),
            cap: Arc::new(std::sync::atomic::AtomicU8::new(2)),
        };
        let me = player.clone();
        std::thread::Builder::new().name("shiny-audio".into()).spawn(move || sound(rx, me)).expect("hilo de audio");
        player
    }

    /// How loud the music is now; nothing while it's paused or loading.
    pub fn level(&self) -> f32 {
        let st = &self.shared.lock().unwrap().status;
        if st.playing && !st.loading { f32::from_bits(self.level.load(Ordering::Relaxed)) } else { 0.0 }
    }

    /// How many blows of the bass have been played, and how strong the last was, from 0 to 1.
    pub fn kicks(&self) -> (u32, f32) {
        let k = self.kicks.load(Ordering::Relaxed);
        (k >> 8, (k & 255) as f32 / 255.0)
    }

    pub fn set_eq(&self, on: bool, gains: [f32; 6]) {
        self.mix.lock().unwrap().eq.set(on, gains);
    }

    pub fn set_crossfade(&self, seconds: f32) {
        self.fade.store(seconds.clamp(0.0, 12.0).to_bits(), Ordering::Relaxed);
    }

    pub fn set_automix(&self, on: bool) {
        self.automix.store(on, Ordering::Relaxed);
    }

    fn automix(&self) -> bool {
        self.automix.load(Ordering::Relaxed)
    }

    pub fn set_transitions(&self, list: Vec<Custom>) {
        *self.customs.lock().unwrap() = list.into_iter().map(|c| ((c.a.clone(), c.b.clone()), c)).collect();
        self.refetch();
    }

    fn custom(&self, a: &str, b: &str) -> Option<Custom> {
        self.customs.lock().unwrap().get(&(a.to_string(), b.to_string())).cloned()
    }

    /// Songs are listened to when Automix or a hand-made transition may need them.
    fn wants_analysis(&self) -> bool {
        self.automix() || !self.customs.lock().unwrap().is_empty()
    }

    /// The id of the song after the one playing.
    fn next_id(&self) -> Option<String> {
        let sh = self.shared.lock().unwrap();
        sh.status.index.and_then(|i| sh.status.queue.get(i + 1)).map(|s| s.id.clone())
    }

    pub fn analysis(&self, id: &str) -> Option<Arc<Analysis>> {
        self.analyses.lock().unwrap().get(id).cloned()
    }

    /// How fast [b] plays to keep [a]'s beat, when both have been heard and their tempos meet.
    pub fn matched_speed(&self, a: &str, b: &str) -> Option<f64> {
        let plan = analysis::plan(&*self.analysis(a)?, &*self.analysis(b)?);
        plan.matched.then_some(plan.speed)
    }

    pub fn keep_analysis(&self, id: String, a: Arc<Analysis>) {
        let mut s = self.analyses.lock().unwrap();
        if s.len() > 60 {
            s.clear();
        }
        s.insert(id, a);
    }

    /// Two songs from just before their transition, to hear it.
    pub fn preview(&self, a: Song, b: Song, from_ms: u64) {
        let mut sh = self.shared.lock().unwrap();
        sh.status.queue = vec![a, b];
        sh.failed = 0;
        sh.start_at = Some(from_ms);
        drop(sh);
        self.start(0);
    }

    /// Listens to a song on a thread of its own, once, for Automix.
    fn analyse(&self, id: String, bytes: Vec<u8>) {
        if self.analyses.lock().unwrap().contains_key(&id) {
            return;
        }
        let store = self.analyses.clone();
        let _ = std::thread::Builder::new().name("shiny-analysis".into()).spawn(move || {
            let begun = std::time::Instant::now();
            match analysis::analyse(bytes) {
                Ok(a) => {
                    note(&format!(
                        "analysed {id}: {:.1} bpm (sure {:.2}), first beat {:.0} ms, music {:.0}-{:.0} of {:.0} ms, in {} ms",
                        a.bpm, a.confidence, a.first_beat_ms, a.start_ms, a.end_ms, a.duration_ms, begun.elapsed().as_millis()
                    ));
                    let mut s = store.lock().unwrap();
                    if s.len() > 60 {
                        s.clear();
                    }
                    s.insert(id, Arc::new(a));
                }
                Err(e) => note(&format!("analysis error {id}: {e}")),
            }
        });
    }

    /// The id of the song playing.
    fn current_id(&self) -> Option<String> {
        let sh = self.shared.lock().unwrap();
        sh.status.index.and_then(|i| sh.status.queue.get(i)).map(|s| s.id.clone())
    }

    fn crossfade_ms(&self) -> u64 {
        (f32::from_bits(self.fade.load(Ordering::Relaxed)) * 1000.0) as u64
    }

    /// Fetches the song after the one of play [play], so it can follow without a gap or fade in.
    fn fetch_next(&self, play: u64) {
        let (index, song, mut fade_ok) = {
            let mut sh = self.shared.lock().unwrap();
            if sh.play != play || sh.fetching == play || sh.status.repeat {
                return;
            }
            sh.fetching = play;
            let Some(i) = sh.status.index else { return };
            let Some(next) = sh.status.queue.get(i + 1).cloned() else { return };
            // Songs of one album that run into each other are never faded.
            let now = &sh.status.queue[i];
            let same_album = now.album_id.is_some() && now.album_id == next.album_id;
            (i + 1, next, !same_album)
        };
        // A transition made by hand is always made.
        if let Some(cur) = self.current_id() {
            fade_ok |= self.custom(&cur, &song.id).is_some();
        }
        let me = self.clone();
        let from = self.source_of(&song);
        tauri::async_runtime::spawn(async move {
            match crate::local::audio(&me.yt, &from).await {
                Ok((bytes, length)) => {
                    note(&format!("ready {play} -> #{index} {} ({} bytes)", song.title, bytes.len()));
                    let _ = me.tx.send(Cmd::Ready(play, index, song.id.clone(), bytes, length, fade_ok));
                }
                Err(e) => note(&format!("ready error {play}: {e}")),
            }
        });
    }

    /// Whether [id] is still the song at [index] (the queue may have moved since it was fetched).
    fn still_at(&self, index: usize, id: &str) -> bool {
        let sh = self.shared.lock().unwrap();
        // A song on repeat has none after it; and only the one right after the song playing is next.
        !sh.status.repeat && sh.status.index.map(|i| i + 1) == Some(index) && sh.status.queue.get(index).is_some_and(|s| s.id == id)
    }

    /// The queue changed: what was fetched ahead may not be next any more.
    fn refetch(&self) {
        self.shared.lock().unwrap().fetching = 0;
    }

    /// The song at [index] took over from the one before, in the mixer: a new play, already loaded.
    fn crossed(&self, index: usize, length: u64, passage_ms: u64) -> u64 {
        let mut sh = self.shared.lock().unwrap();
        sh.play += 1;
        sh.loaded = true;
        sh.failed = 0;
        let st = &mut sh.status;
        st.index = Some(index);
        st.loading = false;
        st.position_ms = 0;
        st.passage_ms = passage_ms;
        st.error = None;
        st.duration_ms = if length > 0 { length } else { st.queue.get(index).and_then(|s| s.duration_ms).unwrap_or(0) };
        note(&format!("crossed into #{index}"));
        sh.play
    }

    pub fn status(&self) -> Status {
        let mut st = self.shared.lock().unwrap().status.clone();
        if let Some(song) = st.index.and_then(|i| st.queue.get(i)) {
            st.quality = self.qualities.lock().unwrap().get(&song.id).cloned();
            st.from_file = self.copies.lock().unwrap().get(&song.id).map(|f| {
                std::path::Path::new(f.strip_prefix("file:").unwrap_or(f)).file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default()
            });
        }
        st.width = self.mix.lock().unwrap().width;
        st
    }

    /// The most a song may play at from your files: 0 the song as it is, 1 Lossless, 2 Hi-Res.
    pub fn set_cap(&self, cap: u8) {
        self.cap.store(cap.min(2), Ordering::Relaxed);
    }

    /// Stereo widening, 0 (off) to 1.
    pub fn set_width(&self, width: f32) {
        self.mix.lock().unwrap().width = width.clamp(0.0, 1.0);
    }

    /// What [song] plays from: your own lossless file when one is its very recording (found at once, on
    /// this computer, so the song starts from it), else the song itself.
    fn source_of(&self, song: &Song) -> String {
        let cap = self.cap.load(Ordering::Relaxed);
        let files = if cap == 0 { Vec::new() } else { self.local.songs() };
        match crate::matcher::best_copy(song, &files, cap >= 2) {
            Some(file) => {
                note(&format!("copy {} -> {}", song.id, file.id));
                self.copies.lock().unwrap().insert(song.id.clone(), file.id.clone());
                file.id.clone()
            }
            None => {
                self.copies.lock().unwrap().remove(&song.id);
                song.id.clone()
            }
        }
    }

    fn keep_quality(&self, id: &str, q: crate::audio::Quality) {
        let mut all = self.qualities.lock().unwrap();
        if all.len() > 200 {
            all.clear();
        }
        all.insert(id.to_string(), q);
    }

    fn update(&self, play: u64, f: impl FnOnce(&mut Shared)) {
        let mut sh = self.shared.lock().unwrap();
        if sh.play == play {
            f(&mut sh);
        }
    }

    pub fn play(&self, queue: Vec<Song>, index: usize) {
        let mut sh = self.shared.lock().unwrap();
        sh.status.queue = queue;
        sh.failed = 0;
        sh.start_at = None;
        drop(sh);
        self.start(index);
    }

    fn start(&self, index: usize) {
        let (play, song) = {
            let mut sh = self.shared.lock().unwrap();
            let Some(song) = sh.status.queue.get(index).cloned() else { return };
            sh.play += 1;
            sh.loaded = false;
            let st = &mut sh.status;
            st.index = Some(index);
            st.loading = true;
            st.playing = true;
            st.position_ms = 0;
            st.passage_ms = 0;
            st.duration_ms = song.duration_ms.unwrap_or(0);
            st.error = None;
            (sh.play, song)
        };
        let _ = self.tx.send(Cmd::Stop);
        note(&format!("start {play} #{index} {} ({})", song.title, song.id));
        let me = self.clone();
        let from = self.source_of(&song);
        tauri::async_runtime::spawn(async move {
            match crate::local::audio(&me.yt, &from).await {
                Ok((bytes, length)) => {
                    if me.shared.lock().unwrap().play != play {
                        return;
                    }
                    if length > 0 {
                        me.update(play, |sh| sh.status.duration_ms = length);
                    }
                    note(&format!("audio {play} {} bytes, {length} ms", bytes.len()));
                    let _ = me.tx.send(Cmd::Load(play, song.id.clone(), bytes));
                }
                Err(e) => {
                    note(&format!("audio error {play}: {e}"));
                    me.update(play, |sh| {
                        sh.status.loading = false;
                        sh.status.playing = false;
                        sh.status.error = Some(e);
                    });
                    me.skip_failed(play).await;
                }
            }
        });
    }

    /// A song that couldn't be played gives way to the next after a moment, as Shiny does.
    async fn skip_failed(&self, play: u64) {
        tokio::time::sleep(Duration::from_millis(1500)).await;
        let next = {
            let mut sh = self.shared.lock().unwrap();
            if sh.play != play || sh.status.error.is_none() {
                return;
            }
            sh.failed += 1;
            if sh.failed >= 3 {
                sh.status.error = Some("Varias canciones seguidas no se pudieron reproducir".into());
                return;
            }
            sh.status.index.map(|i| i + 1).filter(|n| *n < sh.status.queue.len())
        };
        if let Some(n) = next {
            self.start(n);
        }
    }

    /// [song] right after the one playing.
    pub fn play_next(&self, song: Song) {
        let mut sh = self.shared.lock().unwrap();
        let at = sh.status.index.map(|i| i + 1).unwrap_or(0).min(sh.status.queue.len());
        sh.status.queue.insert(at, song);
        sh.fetching = 0;
        let nothing = sh.status.index.is_none();
        drop(sh);
        if nothing {
            self.start(0);
        }
    }

    /// [songs] at the end of the queue.
    pub fn enqueue(&self, songs: Vec<Song>) {
        let mut sh = self.shared.lock().unwrap();
        let nothing = sh.status.index.is_none();
        let from = sh.status.queue.len();
        sh.status.queue.extend(songs);
        drop(sh);
        if nothing {
            self.start(from);
        }
    }

    /// The song playing over and over, or the queue going on.
    pub fn toggle_repeat(&self) {
        let mut sh = self.shared.lock().unwrap();
        sh.status.repeat = !sh.status.repeat;
        sh.fetching = 0;
    }

    /// Goes to the song at [index] of the queue as it is now, if it's still [id].
    pub fn jump(&self, index: usize, id: &str) {
        if self.shared.lock().unwrap().status.queue.get(index).is_some_and(|s| s.id == id) {
            self.start(index);
        }
    }

    /// Moves a song to come from one place to another.
    pub fn move_in_queue(&self, from: usize, to: usize) {
        let mut sh = self.shared.lock().unwrap();
        let Some(now) = sh.status.index else { return };
        if from <= now || to <= now || from >= sh.status.queue.len() || to >= sh.status.queue.len() {
            return;
        }
        let s = sh.status.queue.remove(from);
        sh.status.queue.insert(to, s);
        sh.fetching = 0;
    }

    /// Other songs to come after the one playing, if it's still [id].
    pub fn replace_upcoming(&self, id: &str, songs: Vec<Song>) {
        let mut sh = self.shared.lock().unwrap();
        let Some(now) = sh.status.index else { return };
        if sh.status.queue.get(now).is_some_and(|s| s.id == id) {
            sh.status.queue.truncate(now + 1);
            sh.status.queue.extend(songs);
            sh.fetching = 0;
        }
    }

    /// Takes the song at [index] out of the queue (not the one playing).
    pub fn unqueue(&self, index: usize) {
        let mut sh = self.shared.lock().unwrap();
        let Some(now) = sh.status.index else { return };
        if index == now || index >= sh.status.queue.len() {
            return;
        }
        sh.status.queue.remove(index);
        sh.fetching = 0;
        if index < now {
            sh.status.index = Some(now - 1);
        }
    }

    pub fn toggle(&self) {
        let (index, error, loaded, playing) = {
            let sh = self.shared.lock().unwrap();
            (sh.status.index, sh.status.error.is_some(), sh.loaded, sh.status.playing)
        };
        let Some(index) = index else { return };
        if error {
            return self.start(index);
        }
        let now = !playing;
        self.shared.lock().unwrap().status.playing = now;
        if loaded {
            let _ = self.tx.send(Cmd::Pause(!now));
        }
    }

    pub fn next(&self) {
        let (index, len) = {
            let sh = self.shared.lock().unwrap();
            (sh.status.index, sh.status.queue.len())
        };
        if let Some(i) = index {
            if i + 1 < len {
                self.start(i + 1);
            }
        }
    }

    pub fn previous(&self) {
        let (index, position) = {
            let sh = self.shared.lock().unwrap();
            (sh.status.index, sh.status.position_ms)
        };
        match index {
            // Well into the song, back to its start; at its start, the one before.
            Some(i) if position > 3_000 || i == 0 => self.start(i),
            Some(i) => self.start(i - 1),
            None => {}
        }
    }

    pub fn seek(&self, ms: u64) {
        let ms = {
            let mut sh = self.shared.lock().unwrap();
            if !sh.loaded {
                return;
            }
            let ms = ms.min(sh.status.duration_ms.saturating_sub(500));
            sh.status.position_ms = ms;
            ms
        };
        let _ = self.tx.send(Cmd::Seek(ms));
    }

    /// The devices sound can go out by, and which is in use.
    pub fn outputs(&self) -> Outputs {
        use rodio::cpal::traits::{DeviceTrait, HostTrait};
        let mut devices: Vec<String> = Vec::new();
        if let Ok(all) = rodio::cpal::default_host().output_devices() {
            for d in all {
                if let Ok(n) = d.name() {
                    if !devices.contains(&n) {
                        devices.push(n);
                    }
                }
            }
        }
        let (chosen, current) = self.output.lock().unwrap().clone();
        Outputs { devices, chosen, current }
    }

    /// Plays on [name] from now on; none follows whatever the computer uses.
    pub fn set_output(&self, name: Option<String>) {
        let name = name.filter(|n| !n.trim().is_empty());
        self.output.lock().unwrap().0 = name.clone();
        let _ = self.tx.send(Cmd::Output(name));
    }

    pub fn set_volume(&self, volume: f32) {
        let v = volume.clamp(0.0, 1.0);
        self.shared.lock().unwrap().status.volume = v;
        let _ = self.tx.send(Cmd::Volume(v));
    }

    /// The song of play number [play] came to its end.
    fn ended(&self, play: u64, heard_ms: u64) {
        let (current, index, len, duration) = {
            let sh = self.shared.lock().unwrap();
            (sh.play, sh.status.index, sh.status.queue.len(), sh.status.duration_ms)
        };
        if current != play {
            return;
        }
        note(&format!("ended {play} after {heard_ms} of {duration} ms"));
        // Over long before its time: the sound stopped, the song didn't end.
        if duration > 20_000 && heard_ms + 15_000 < duration {
            self.update(play, |sh| {
                sh.loaded = false;
                sh.status.playing = false;
                sh.status.error = Some("La canción se cortó".into());
            });
            let me = self.clone();
            tauri::async_runtime::spawn(async move { me.skip_failed(play).await });
            return;
        }
        let repeat = {
            let mut sh = self.shared.lock().unwrap();
            sh.failed = 0;
            sh.status.repeat
        };
        match index {
            Some(i) if repeat => self.start(i),
            Some(i) if i + 1 < len => self.start(i + 1),
            _ => self.update(play, |sh| {
                sh.loaded = false;
                sh.status.playing = false;
                sh.status.position_ms = sh.status.duration_ms;
            }),
        }
    }
}

/// Notes what happened to a file in the temp folder, to see why a song didn't play.
pub fn note(what: &str) {
    use std::io::Write;
    let path = std::env::temp_dir().join("shiny-tauri.log");
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(path) {
        let t = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis()).unwrap_or(0);
        let _ = writeln!(f, "{t} {what}");
    }
}

/// Loudness as the ear hears it from a slider's straight line.
fn gain(v: f32) -> f32 {
    v * v
}

/// The computer's own output device, by name.
fn default_output() -> Option<String> {
    use rodio::cpal::traits::{DeviceTrait, HostTrait};
    rodio::cpal::default_host().default_output_device()?.name().ok()
}

/// Opens [want] (or, when it's gone or none is asked, the computer's own) with the one endless stream on it: the
/// mixer gives silence when there's nothing to play. Paused, until told.
fn open_output(want: Option<&str>, player: &Player) -> Option<(rodio::OutputStream, rodio::Sink, String)> {
    use rodio::cpal::traits::{DeviceTrait, HostTrait};
    let host = rodio::cpal::default_host();
    let device = want
        .and_then(|w| host.output_devices().ok()?.find(|d| d.name().ok().as_deref() == Some(w)))
        .or_else(|| host.default_output_device())?;
    let name = device.name().unwrap_or_default();
    let (stream, handle) = rodio::OutputStream::try_from_device(&device).ok()?;
    let sink = rodio::Sink::try_new(&handle).ok()?;
    sink.append(crate::mix::Mixer::new(player.mix.clone(), player.level.clone(), player.kicks.clone()));
    sink.pause();
    Some((stream, sink, name))
}

fn sound(rx: mpsc::Receiver<Cmd>, player: Player) {
    use crate::mix::{Armed, Deck, Fade, Shape, Volume};
    let wanted = player.output.lock().unwrap().0.clone();
    let Some((mut _output, mut sink, name)) = open_output(wanted.as_deref(), &player).or_else(|| open_output(None, &player)) else {
        player.shared.lock().unwrap().status.error = Some("No se encontró salida de audio".into());
        return;
    };
    player.output.lock().unwrap().1 = name;
    sink.set_volume(gain(player.status().volume));
    // While it follows the computer's own device, it looks now and then whether that one changed.
    let mut looked = std::time::Instant::now();
    let mix = player.mix.clone();
    let mut playing_now = 0u64;
    // The next song, fetched ahead: (the play it follows, its place, its id, bytes, length, fade allowed).
    let mut ready: Option<(u64, usize, String, Vec<u8>, u64, bool)> = None;
    // An Automix transition set in the mixer: (the next song's place, its id, length).
    let mut armed: Option<(usize, String, u64)> = None;

    let open = |id: &str, bytes: Vec<u8>| crate::audio::Track::open(bytes).map(|t| {
        player.keep_quality(id, t.quality.clone());
        Deck::new(t)
    });

    loop {
        match rx.recv_timeout(Duration::from_millis(50)) {
            Ok(Cmd::Load(play, id, bytes)) => {
                if player.wants_analysis() {
                    player.analyse(id.clone(), bytes.clone());
                }
                match open(&id, bytes) {
                    Ok(mut deck) => {
                        if let Some(ms) = player.shared.lock().unwrap().start_at.take() {
                            deck.seek(ms);
                        }
                        {
                            let mut m = mix.lock().unwrap();
                            m.clear();
                            m.a = Some(deck);
                        }
                        playing_now = play;
                        ready = None;
                        armed = None;
                        // Paused while it was on its way: it waits.
                        if player.shared.lock().unwrap().status.playing {
                            sink.play();
                        } else {
                            sink.pause();
                        }
                        player.update(play, |sh| {
                            sh.loaded = true;
                            sh.status.loading = false;
                        });
                    }
                    Err(e) => {
                        note(&format!("decode error {play}: {e}"));
                        player.update(play, |sh| {
                            sh.status.loading = false;
                            sh.status.playing = false;
                            sh.status.error = Some(e);
                        });
                        let me = player.clone();
                        tauri::async_runtime::spawn(async move { me.skip_failed(play).await });
                    }
                }
            }
            Ok(Cmd::Ready(play, index, id, bytes, length, fade_ok)) => {
                if play == playing_now {
                    if player.wants_analysis() && fade_ok {
                        player.analyse(id.clone(), bytes.clone());
                    }
                    ready = Some((play, index, id, bytes, length, fade_ok));
                }
            }
            Ok(Cmd::Pause(pause)) => {
                if pause {
                    sink.pause()
                } else {
                    sink.play()
                }
            }
            Ok(Cmd::Seek(ms)) => {
                let mut m = mix.lock().unwrap();
                m.finish_fade();
                if let Some(a) = &mut m.a {
                    a.seek(ms);
                }
            }
            Ok(Cmd::Volume(v)) => sink.set_volume(gain(v)),
            Ok(Cmd::Stop) => {
                mix.lock().unwrap().clear();
                ready = None;
                armed = None;
            }
            Ok(Cmd::Output(want)) => {
                // The new stream comes in paused; the old one stops before the new one starts, so the song is
                // never pulled by both.
                if let Some((stream, fresh, name)) = open_output(want.as_deref(), &player) {
                    let going = !sink.is_paused();
                    let old = std::mem::replace(&mut sink, fresh);
                    old.stop();
                    drop(old);
                    _output = stream;
                    sink.set_volume(gain(player.status().volume));
                    if going {
                        sink.play();
                    }
                    player.output.lock().unwrap().1 = name;
                    looked = std::time::Instant::now();
                }
            }
            Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => return,
        }
        // Following the computer's own device: when it changes (headphones plugged in, another chosen in Windows),
        // the sound goes there too.
        if looked.elapsed() > Duration::from_secs(2) {
            looked = std::time::Instant::now();
            // The sound always as loud as the volume says, and going whenever the song is shown playing: a song shown
            // as playing must never be silent until the volume is touched.
            let (volume, going) = {
                let sh = player.shared.lock().unwrap();
                (sh.status.volume, sh.status.playing && !sh.status.loading && sh.loaded)
            };
            if (sink.volume() - gain(volume)).abs() > 0.0001 {
                note(&format!("volume out of step: {} for {}", sink.volume(), gain(volume)));
                sink.set_volume(gain(volume));
            }
            if going && sink.is_paused() {
                note("shown playing while paused: resumed");
                sink.play();
            }
            let (chosen, current) = player.output.lock().unwrap().clone();
            if chosen.is_none() {
                if let Some(now) = default_output().filter(|n| *n != current) {
                    let _ = player.tx.send(Cmd::Output(None));
                    player.output.lock().unwrap().1 = now;
                }
            }
        }

        // Where the song is, and whether it's time for the next.
        let (heard, ended, fading, started, passage) = {
            let mut m = mix.lock().unwrap();
            let fading = m.fade.is_some();
            // During a fade the song coming in is the one shown.
            let deck = if fading { m.b.as_ref() } else { m.a.as_ref() };
            let heard = deck.map(|d| d.ms());
            let ended = std::mem::take(&mut m.ended);
            let started = std::mem::take(&mut m.started);
            let passage = m.fade.as_ref().map_or(0, |f| f.len * 1000 / crate::mix::RATE as u64);
            (heard, ended, fading, started, passage)
        };
        if started {
            if let Some((index, _, length)) = armed.take() {
                playing_now = player.crossed(index, length, passage);
            }
        }
        // Fetched or set up for a queue that has since moved: thrown away, and fetched again.
        if ready.as_ref().is_some_and(|r| r.0 != playing_now || !player.still_at(r.1, &r.2)) {
            ready = None;
            player.refetch();
        }
        if armed.as_ref().is_some_and(|a| !player.still_at(a.0, &a.1)) {
            armed = None;
            mix.lock().unwrap().armed = None;
            player.refetch();
        }
        if ended {
            // An armed transition that never began (the song ran short): straight on into it.
            let set = mix.lock().unwrap().armed.take();
            if let (Some(next), Some((index, _, length))) = (set, armed.take()) {
                mix.lock().unwrap().a = Some(next.deck);
                playing_now = player.crossed(index, length, 0);
                continue;
            }
            let follows = ready.take();
            match follows.map(|(_, index, id, bytes, length, _)| (index, length, open(&id, bytes))) {
                // Straight on, with no gap.
                Some((index, length, Ok(deck))) => {
                    mix.lock().unwrap().a = Some(deck);
                    playing_now = player.crossed(index, length, 0);
                }
                _ => {
                    let last = player.status().position_ms;
                    player.ended(playing_now, last);
                }
            }
            continue;
        }
        let Some(heard) = heard else { continue };
        player.update(playing_now, |sh| sh.status.position_ms = heard);
        if fading || armed.is_some() {
            continue;
        }
        let duration = player.status().duration_ms;
        if duration == 0 {
            continue;
        }
        let automix = player.automix();
        // Without Automix's plan, a plain crossfade: the one chosen, or six seconds under Automix.
        let fade_ms = if automix { 6_000 } else { player.crossfade_ms() };
        // Fetched well ahead of the end, so a slow connection still has time; Automix may start the
        // transition well before the end, and has the song to listen to first.
        let hand_made = player.current_id().zip(player.next_id()).and_then(|(a, b)| player.custom(&a, &b));
        if heard + 45_000 + fade_ms >= duration || (automix && heard >= 15_000) || hand_made.is_some() {
            player.fetch_next(playing_now);
        }
        if let Some(c) = hand_made.filter(|c| c.start_ms > heard as f64 + 300.0) {
            if ready.as_ref().is_some_and(|r| r.2 == c.b) {
                let (_, index, id, bytes, length, _) = ready.take().unwrap();
                match open(&id, bytes) {
                    Ok(mut deck) => {
                        deck.seek(c.b_from_ms.max(0.0).round() as u64);
                        let shape = Shape::from_names(&c.volume, &c.eq, &c.filter);
                        let len = c.len_ms;
                        if let (Some(a), Some(b)) = (player.analysis(&c.a), player.analysis(&c.b)) {
                            let plan = analysis::plan(&a, &b);
                            if c.match_tempo && plan.matched && shape.volume != Volume::Cut {
                                deck.speed = plan.speed;
                            }
                            deck.gain = plan.gain;
                        }
                        note(&format!("hand-made {shape:?} at {:.0} ms for {len:.0} ms, next from {:.0} ms", c.start_ms, c.b_from_ms));
                        mix.lock().unwrap().armed = Some(Armed { deck, fade: Fade::new(len as u64, shape), at_ms: c.start_ms });
                        armed = Some((index, id, length));
                    }
                    Err(e) => note(&format!("hand-made open error: {e}")),
                }
                continue;
            }
        }
        if automix && ready.as_ref().is_some_and(|r| r.5) {
            let next_id = ready.as_ref().unwrap().2.clone();
            if let (Some(a), Some(b)) = (player.current_id().and_then(|id| player.analysis(&id)), player.analysis(&next_id)) {
                let plan = analysis::plan(&a, &b);
                // Only while there's still time to do it as planned.
                if plan.start_ms > heard as f64 + 300.0 {
                    let (_, index, id, bytes, length, _) = ready.take().unwrap();
                    match open(&id, bytes) {
                        Ok(mut deck) => {
                            deck.seek(plan.b_from_ms.round() as u64);
                            deck.speed = plan.speed;
                            deck.gain = plan.gain;
                            note(&format!(
                                "automix: at {:.0} ms for {:.0} ms, next from {:.0} ms at speed {:.3}, gain {:.2}, beats matched {}",
                                plan.start_ms, plan.len_ms, plan.b_from_ms, plan.speed, plan.gain, plan.matched
                            ));
                            mix.lock().unwrap().armed =
                                Some(Armed { deck, fade: Fade::new(plan.len_ms as u64, Shape::DJ), at_ms: plan.start_ms });
                            armed = Some((index, id, length));
                        }
                        Err(e) => note(&format!("automix open error: {e}")),
                    }
                    continue;
                }
            }
        }
        // The fade starts so it ends as the song does.
        if fade_ms > 0 && heard + fade_ms + 100 >= duration && heard + 1_000 < duration {
            if ready.as_ref().is_some_and(|r| r.5) {
                let (_, index, id, bytes, length, _) = ready.take().unwrap();
                match open(&id, bytes) {
                    Ok(deck) => {
                        let left = duration.saturating_sub(heard).max(1_000).min(fade_ms);
                        {
                            let mut m = mix.lock().unwrap();
                            m.b = Some(deck);
                            m.fade = Some(Fade::new(left, Shape::PLAIN));
                        }
                        playing_now = player.crossed(index, length, left);
                    }
                    Err(e) => note(&format!("fade open error: {e}")),
                }
            }
        }
    }
}
