//! The mixer: two decks (the song playing and the one coming in), the crossfade between them, and the
//! equaliser, all on one stream to the sound card. Everything is written here for Shiny: the filters are
//! the textbook ones (RBJ's audio EQ cookbook), the fade an equal-power curve.

use crate::audio::Track;
use rodio::Source;
use std::f32::consts::{FRAC_PI_2, PI};
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// The mixer runs at CD rate in stereo; songs at other rates are resampled on the way in.
pub const RATE: u32 = 44_100;

/// A song as stereo frames at [RATE], however it was encoded, at any speed.
pub struct Deck {
    track: Track,
    channels: usize,
    src_rate: f64,
    /// Source frames per output frame at normal speed.
    base: f64,
    /// Played faster or slower, so its beats keep with another song's; eased back to 1 after a mix.
    pub speed: f64,
    pub gain: f32,
    ease: bool,
    phase: f64,
    last: (f32, f32),
    next: (f32, f32),
    /// The source frame to be read next.
    read: u64,
    done: bool,
}

/// Speed and loudness drift back to normal with this time constant (about 4 s).
const EASE: f64 = 1.0 / (4.0 * RATE as f64);

impl Deck {
    pub fn new(track: Track) -> Deck {
        let channels = track.channels().max(1) as usize;
        let src_rate = track.sample_rate() as f64;
        let mut d = Deck {
            track,
            channels,
            src_rate,
            base: src_rate / RATE as f64,
            speed: 1.0,
            gain: 1.0,
            ease: false,
            phase: 0.0,
            last: (0.0, 0.0),
            next: (0.0, 0.0),
            read: 0,
            done: false,
        };
        d.prime();
        d
    }

    fn prime(&mut self) {
        self.phase = 0.0;
        self.last = self.source_frame().unwrap_or((0.0, 0.0));
        self.next = self.source_frame().unwrap_or((0.0, 0.0));
    }

    fn source_frame(&mut self) -> Option<(f32, f32)> {
        let l = self.track.next()?;
        self.read += 1;
        if self.channels == 1 {
            return Some((l, l));
        }
        let r = self.track.next().unwrap_or(l);
        // Anything past two channels is left out.
        for _ in 2..self.channels {
            self.track.next();
        }
        Some((l, r))
    }

    pub fn frame(&mut self) -> Option<(f32, f32)> {
        if self.done {
            return None;
        }
        if self.ease {
            self.speed += (1.0 - self.speed) * EASE;
            self.gain += (1.0 - self.gain) * EASE as f32;
            if (self.speed - 1.0).abs() < 1e-5 && (self.gain - 1.0).abs() < 1e-4 {
                self.speed = 1.0;
                self.gain = 1.0;
                self.ease = false;
            }
        }
        // Straight-line resampling: at normal speed and 44.1 kHz it gives the samples as they are.
        let t = self.phase as f32;
        let out = (self.last.0 + (self.next.0 - self.last.0) * t, self.last.1 + (self.next.1 - self.last.1) * t);
        self.phase += self.base * self.speed;
        while self.phase >= 1.0 {
            self.phase -= 1.0;
            self.last = self.next;
            match self.source_frame() {
                Some(n) => self.next = n,
                None => {
                    self.done = true;
                    break;
                }
            }
        }
        Some((out.0 * self.gain, out.1 * self.gain))
    }

    /// Where in the song it is, to the frame.
    pub fn pos_ms(&self) -> f64 {
        (self.read as f64 - 2.0 + self.phase).max(0.0) * 1000.0 / self.src_rate
    }

    pub fn ms(&self) -> u64 {
        self.pos_ms() as u64
    }

    /// Speed and loudness go back to normal, gently.
    pub fn settle(&mut self) {
        if self.speed != 1.0 || self.gain != 1.0 {
            self.ease = true;
        }
    }

    pub fn seek(&mut self, ms: u64) {
        if self.track.try_seek(Duration::from_millis(ms)).is_ok() {
            self.read = (ms as f64 * self.src_rate / 1000.0).round() as u64;
            self.done = false;
            self.prime();
        }
    }
}

// --- The equaliser ------------------------------------------------------------------------------

/// The bands, as Spotify's equaliser shows them.
pub const BANDS: [f32; 6] = [60.0, 150.0, 400.0, 1000.0, 2400.0, 15000.0];

#[derive(Clone, Copy, Default)]
struct Biquad {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
    // State, left and right.
    z: [[f32; 2]; 2],
}

impl Biquad {
    /// One band: a shelf at the ends, a bell between.
    fn band(i: usize, db: f32) -> Biquad {
        let f = BANDS[i];
        let a = 10f32.powf(db / 40.0);
        let w = 2.0 * PI * f / RATE as f32;
        let (sin, cos) = w.sin_cos();
        let (b0, b1, b2, a0, a1, a2);
        if i == 0 || i == BANDS.len() - 1 {
            // Shelves with slope 1.
            let alpha = sin / 2.0 * (2.0f32).sqrt();
            let k = 2.0 * a.sqrt() * alpha;
            if i == 0 {
                b0 = a * ((a + 1.0) - (a - 1.0) * cos + k);
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cos);
                b2 = a * ((a + 1.0) - (a - 1.0) * cos - k);
                a0 = (a + 1.0) + (a - 1.0) * cos + k;
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cos);
                a2 = (a + 1.0) + (a - 1.0) * cos - k;
            } else {
                b0 = a * ((a + 1.0) + (a - 1.0) * cos + k);
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cos);
                b2 = a * ((a + 1.0) + (a - 1.0) * cos - k);
                a0 = (a + 1.0) - (a - 1.0) * cos + k;
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cos);
                a2 = (a + 1.0) - (a - 1.0) * cos - k;
            }
        } else {
            let alpha = sin / (2.0 * 1.1);
            b0 = 1.0 + alpha * a;
            b1 = -2.0 * cos;
            b2 = 1.0 - alpha * a;
            a0 = 1.0 + alpha / a;
            a1 = -2.0 * cos;
            a2 = 1.0 - alpha / a;
        }
        Biquad { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0, z: [[0.0; 2]; 2] }
    }

    /// A low cut, for taking the bass out of a song as it leaves.
    fn low_cut(f: f32) -> Biquad {
        let w = 2.0 * PI * f / RATE as f32;
        let (sin, cos) = w.sin_cos();
        let alpha = sin / (2.0 * 0.707);
        let a0 = 1.0 + alpha;
        Biquad {
            b0: (1.0 + cos) / 2.0 / a0,
            b1: -(1.0 + cos) / a0,
            b2: (1.0 + cos) / 2.0 / a0,
            a1: -2.0 * cos / a0,
            a2: (1.0 - alpha) / a0,
            z: [[0.0; 2]; 2],
        }
    }

    /// A high cut, for closing a song's top.
    fn high_cut(f: f32) -> Biquad {
        let w = 2.0 * PI * f.min(RATE as f32 * 0.45) / RATE as f32;
        let (sin, cos) = w.sin_cos();
        let alpha = sin / (2.0 * 0.707);
        let a0 = 1.0 + alpha;
        Biquad {
            b0: (1.0 - cos) / 2.0 / a0,
            b1: (1.0 - cos) / a0,
            b2: (1.0 - cos) / 2.0 / a0,
            a1: -2.0 * cos / a0,
            a2: (1.0 - alpha) / a0,
            z: [[0.0; 2]; 2],
        }
    }

    fn take(&mut self, other: &Biquad) {
        let z = self.z;
        *self = *other;
        self.z = z;
    }

    #[inline]
    fn run(&mut self, ch: usize, x: f32) -> f32 {
        // Transposed direct form II.
        let z = &mut self.z[ch];
        let y = self.b0 * x + z[0];
        z[0] = self.b1 * x - self.a1 * y + z[1];
        z[1] = self.b2 * x - self.a2 * y;
        y
    }
}

pub struct Eq {
    on: bool,
    gains: [f32; 6],
    filters: [Biquad; 6],
    /// Taken off before the bands, so raised bands don't clip.
    pre: f32,
}

impl Eq {
    fn new() -> Eq {
        Eq { on: false, gains: [0.0; 6], filters: std::array::from_fn(|i| Biquad::band(i, 0.0)), pre: 1.0 }
    }

    pub fn set(&mut self, on: bool, gains: [f32; 6]) {
        self.on = on;
        self.gains = gains.map(|g| g.clamp(-12.0, 12.0));
        for i in 0..6 {
            let fresh = Biquad::band(i, self.gains[i]);
            self.filters[i].take(&fresh);
        }
        let most = self.gains.iter().cloned().fold(0.0f32, f32::max);
        self.pre = 10f32.powf(-most * 0.6 / 20.0);
    }

    #[inline]
    fn run(&mut self, l: f32, r: f32) -> (f32, f32) {
        if !self.on {
            return (l, r);
        }
        let (mut l, mut r) = (l * self.pre, r * self.pre);
        for f in &mut self.filters {
            l = f.run(0, l);
            r = f.run(1, r);
        }
        (l, r)
    }
}

// --- The mix ------------------------------------------------------------------------------------

/// How the two songs' loudness moves.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Volume {
    /// One down while the other comes up, at even loudness.
    Even,
    /// The next is in fully by halfway; the first leaves after.
    Early,
    /// Both at full until near the end, then the first drops away.
    Overlap,
    /// The first stays; the next rises late and takes over at the end.
    Late,
    /// Straight from one to the other.
    Cut,
}

/// Where a filter sweeps across the transition.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Filter {
    None,
    /// The first song thins out from the bottom up.
    OutHigh,
    /// The first song's top closes, as if behind a wall.
    OutLow,
    /// The next song opens up from muffled.
    InLow,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Shape {
    pub volume: Volume,
    /// Where the basses change hands (0 to 1 through the transition); none keeps both whole.
    pub swap: Option<f32>,
    pub filter: Filter,
}

impl Shape {
    pub const PLAIN: Shape = Shape { volume: Volume::Even, swap: None, filter: Filter::None };
    pub const DJ: Shape = Shape { volume: Volume::Early, swap: Some(0.5), filter: Filter::None };

    pub fn from_names(volume: &str, eq: &str, filter: &str) -> Shape {
        Shape {
            volume: match volume {
                "early" => Volume::Early,
                "overlap" => Volume::Overlap,
                "late" => Volume::Late,
                "cut" => Volume::Cut,
                _ => Volume::Even,
            },
            swap: match eq {
                "start" => Some(0.15),
                "mid" => Some(0.5),
                "end" => Some(0.85),
                _ => None,
            },
            filter: match filter {
                "out_high" => Filter::OutHigh,
                "out_low" => Filter::OutLow,
                "in_low" => Filter::InLow,
                _ => Filter::None,
            },
        }
    }
}

/// The way from one song into the next.
pub struct Fade {
    pub done: u64,
    pub len: u64,
    pub shape: Shape,
    out_eq: Biquad,
    out_f: Biquad,
    in_eq: Biquad,
    in_f: Biquad,
}

/// The low cut's corner when a song's bass is out.
const BASS: f32 = 220.0;

/// Moved on a log scale, as the ear hears pitch.
fn between(a: f32, b: f32, s: f32) -> f32 {
    a * (b / a).powf(s.clamp(0.0, 1.0))
}

impl Fade {
    pub fn new(ms: u64, shape: Shape) -> Fade {
        let ms = if shape.volume == Volume::Cut { 30 } else { ms };
        let mut f = Fade {
            done: 0,
            len: (ms * RATE as u64 / 1000).max(64),
            shape,
            out_eq: Biquad::low_cut(20.0),
            out_f: Biquad::low_cut(20.0),
            in_eq: Biquad::low_cut(20.0),
            in_f: Biquad::high_cut(20_000.0),
        };
        f.tune(0.0);
        f
    }

    /// Loudness of the song going and the one coming, [t] of the way through.
    pub fn gains(&self, t: f32) -> (f32, f32) {
        let up = |from: f32, to: f32| (((t - from) / (to - from)).clamp(0.0, 1.0) * FRAC_PI_2).sin();
        let down = |from: f32, to: f32| (((t - from) / (to - from)).clamp(0.0, 1.0) * FRAC_PI_2).cos();
        match self.shape.volume {
            Volume::Even => (down(0.0, 1.0), up(0.0, 1.0)),
            Volume::Early => {
                let together = 1.0 - 0.2 * (t * PI).sin();
                (down(0.5, 1.0) * together, up(0.0, 0.5) * together)
            }
            Volume::Overlap => {
                let together = 1.0 - 0.25 * (t * PI).sin();
                (down(0.8, 1.0) * together, up(0.0, 0.2) * together)
            }
            Volume::Late => (down(0.85, 1.0), up(0.5, 0.9)),
            Volume::Cut => (if t < 0.5 { 1.0 } else { 0.0 }, if t < 0.5 { 0.0 } else { 1.0 }),
        }
    }

    /// The filters for [t] of the way through.
    fn tune(&mut self, t: f32) {
        let (oe, ie) = match self.shape.swap {
            // The next song comes without its bass; it changes hands over a sixteenth of the transition.
            Some(at) => {
                let s = (t - at) / 0.0625;
                (between(20.0, BASS, s), between(BASS, 20.0, s))
            }
            None => (20.0, 20.0),
        };
        self.out_eq.take(&Biquad::low_cut(oe));
        self.in_eq.take(&Biquad::low_cut(ie));
        match self.shape.filter {
            Filter::OutHigh => self.out_f.take(&Biquad::low_cut(between(20.0, 3_000.0, t))),
            Filter::OutLow => self.out_f.take(&Biquad::high_cut(between(20_000.0, 400.0, t))),
            Filter::InLow => self.in_f.take(&Biquad::high_cut(between(400.0, 20_000.0, t / 0.6))),
            Filter::None => {}
        }
    }

    fn run(&mut self, out: (f32, f32), inn: (f32, f32)) -> (f32, f32) {
        let t = self.done as f32 / self.len as f32;
        self.done += 1;
        if self.done % 256 == 1 {
            self.tune(t);
        }
        let (mut ol, mut or) = out;
        let (mut il, mut ir) = inn;
        if self.shape.swap.is_some() {
            ol = self.out_eq.run(0, ol);
            or = self.out_eq.run(1, or);
            il = self.in_eq.run(0, il);
            ir = self.in_eq.run(1, ir);
        }
        match self.shape.filter {
            Filter::OutHigh | Filter::OutLow => {
                ol = self.out_f.run(0, ol);
                or = self.out_f.run(1, or);
            }
            Filter::InLow => {
                il = self.in_f.run(0, il);
                ir = self.in_f.run(1, ir);
            }
            Filter::None => {}
        }
        let (go, gi) = self.gains(t);
        (ol * go + il * gi, or * go + ir * gi)
    }
}

/// A transition set up ahead, to start at an exact place in the song playing.
pub struct Armed {
    pub deck: Deck,
    pub fade: Fade,
    pub at_ms: f64,
}

pub struct Mix {
    /// The song playing, and the one coming in during a fade.
    pub a: Option<Deck>,
    pub b: Option<Deck>,
    pub fade: Option<Fade>,
    pub armed: Option<Armed>,
    pub eq: Eq,
    /// The song playing ran out with nothing to follow it.
    pub ended: bool,
    /// An armed transition began: the song coming in is now the one shown.
    pub started: bool,
    /// Stereo widening, 0 (off: every sample as it came) to 1 (the sides doubled).
    pub width: f32,
}

impl Mix {
    pub fn new() -> Mix {
        Mix { a: None, b: None, fade: None, armed: None, eq: Eq::new(), ended: false, started: false, width: 0.0 }
    }

    /// Clears everything for a new song.
    pub fn clear(&mut self) {
        self.a = None;
        self.b = None;
        self.fade = None;
        self.armed = None;
        self.ended = false;
        self.started = false;
    }

    /// Ends a fade at once: the incoming song is the one playing.
    pub fn finish_fade(&mut self) {
        if self.fade.take().is_some() {
            if let Some(mut b) = self.b.take() {
                b.settle();
                self.a = Some(b);
            }
        }
    }

    fn frame(&mut self) -> (f32, f32) {
        if self.fade.is_none() {
            let due = match (&self.armed, &self.a) {
                (Some(armed), Some(a)) => a.pos_ms() >= armed.at_ms,
                _ => false,
            };
            if due {
                let armed = self.armed.take().unwrap();
                self.b = Some(armed.deck);
                self.fade = Some(armed.fade);
                self.started = true;
            }
        }
        let Some(fade) = &mut self.fade else {
            let Some(a) = &mut self.a else { return (0.0, 0.0) };
            return match a.frame() {
                Some(f) => self.eq.run(f.0, f.1),
                None => {
                    self.a = None;
                    self.ended = true;
                    (0.0, 0.0)
                }
            };
        };
        let out = self.a.as_mut().and_then(|a| a.frame()).unwrap_or((0.0, 0.0));
        let inn = self.b.as_mut().and_then(|b| b.frame()).unwrap_or((0.0, 0.0));
        let (l, r) = fade.run(out, inn);
        if fade.done >= fade.len {
            self.fade = None;
            self.a = self.b.take();
            if let Some(a) = &mut self.a {
                a.settle();
            }
        }
        self.eq.run(l, r)
    }
}

/// Hears the blows of the bass as they're played: what one would nod to.
struct Kicks {
    low: [f32; 2],
    energy: f32,
    n: usize,
    /// The last few hops, to tell a blow from a bass that just goes on.
    past: [f32; 4],
    peak: f32,
    since: usize,
}

/// Some 6 ms.
const HOP: usize = 256;

impl Kicks {
    fn new() -> Kicks {
        Kicks { low: [0.0; 2], energy: 0.0, n: 0, past: [0.0; 4], peak: 0.02, since: 0 }
    }

    /// How strong a blow lands with this sample, from 0 to 1, if one does.
    fn hear(&mut self, x: f32) -> Option<f32> {
        // Two poles at about 120 Hz: the kick drum and the bass.
        const K: f32 = 0.017;
        self.low[0] += (x - self.low[0]) * K;
        self.low[1] += (self.low[0] - self.low[1]) * K;
        self.energy += self.low[1] * self.low[1];
        self.n += 1;
        if self.n < HOP {
            return None;
        }
        let now = (self.energy / HOP as f32).sqrt();
        self.energy = 0.0;
        self.n = 0;
        self.since += 1;
        let before = self.past.iter().cloned().fold(f32::MAX, f32::min);
        self.past.rotate_left(1);
        self.past[3] = now;
        let rise = (now - before).max(0.0);
        // Against the song's own strongest of late, forgotten over some seconds.
        self.peak = (self.peak * 0.9988).max(rise).max(0.004);
        let strength = rise / self.peak;
        // Two blows are never closer than a third of a second, and soon after one only another as strong counts.
        let needed = 0.45 + 0.4 * (1.0 - (self.since as f32 - 56.0) / 50.0).clamp(0.0, 1.0);
        if self.since >= 56 && strength > needed {
            self.since = 0;
            return Some(strength);
        }
        None
    }
}

/// What the sound card plays: the mix, a block at a time.
pub struct Mixer {
    mix: Arc<Mutex<Mix>>,
    level: Arc<AtomicU32>,
    /// How many blows of the bass so far, and in the low byte how strong the last was.
    kicks: Arc<AtomicU32>,
    ear: Kicks,
    block: Vec<f32>,
    at: usize,
    /// The width heard in the last block.
    width: f32,
}

const BLOCK: usize = 1024;

impl Mixer {
    pub fn new(mix: Arc<Mutex<Mix>>, level: Arc<AtomicU32>, kicks: Arc<AtomicU32>) -> Mixer {
        Mixer { mix, level, kicks, ear: Kicks::new(), block: Vec::with_capacity(BLOCK * 2), at: 0, width: 0.0 }
    }

    fn fill(&mut self) {
        self.block.clear();
        self.at = 0;
        let mut energy = 0.0f32;
        {
            let mut m = self.mix.lock().unwrap();
            // The width glides to where it's set over this block, so a change never clicks.
            let (from, to) = (self.width, m.width);
            for i in 0..BLOCK {
                let (l, r) = m.frame();
                let w = from + (to - from) * i as f32 / BLOCK as f32;
                let (l, r) = if w > 0.0 { widen(l, r, w) } else { (l, r) };
                // A soft knee instead of hard clipping, should the bands push past full scale.
                let (l, r) = (soft(l), soft(r));
                energy += l * l + r * r;
                if let Some(s) = self.ear.hear((l + r) * 0.5) {
                    let n = (self.kicks.load(Ordering::Relaxed) >> 8).wrapping_add(1);
                    self.kicks.store(n << 8 | (s * 255.0) as u32, Ordering::Relaxed);
                }
                self.block.push(l);
                self.block.push(r);
            }
        }
        self.level.store((energy / (BLOCK * 2) as f32).sqrt().to_bits(), Ordering::Relaxed);
        self.width = self.mix.lock().unwrap().width;
    }
}

/// The sides raised by [w] (mid and side apart), and all of it lowered as it widens so it can't clip.
#[inline]
fn widen(l: f32, r: f32, w: f32) -> (f32, f32) {
    let mid = (l + r) * 0.5;
    let side = (l - r) * 0.5 * (1.0 + w);
    let gain = 1.0 / (1.0 + w * 0.5);
    ((mid + side) * gain, (mid - side) * gain)
}

#[inline]
fn soft(x: f32) -> f32 {
    if x.abs() <= 0.9 {
        x
    } else {
        x.signum() * (0.9 + 0.1 * ((x.abs() - 0.9) / 0.1).tanh())
    }
}

impl Iterator for Mixer {
    type Item = f32;
    fn next(&mut self) -> Option<f32> {
        if self.at >= self.block.len() {
            self.fill();
        }
        let s = self.block[self.at];
        self.at += 1;
        Some(s)
    }
}

impl Source for Mixer {
    fn current_frame_len(&self) -> Option<usize> {
        None
    }
    fn channels(&self) -> u16 {
        2
    }
    fn sample_rate(&self) -> u32 {
        RATE
    }
    fn total_duration(&self) -> Option<Duration> {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// How much louder (in dB) the equaliser makes a pure tone of [hz].
    fn gain_db(eq: &mut Eq, hz: f32) -> f32 {
        let (mut ein, mut eout) = (0.0f64, 0.0f64);
        for n in 0..(RATE as usize * 2) {
            let x = (2.0 * PI * hz * n as f32 / RATE as f32).sin() * 0.25;
            let (y, _) = eq.run(x, x);
            if n > RATE as usize {
                ein += (x * x) as f64;
                eout += (y * y) as f64;
            }
        }
        (10.0 * (eout / ein).log10()) as f32
    }

    #[test]
    fn bands_land_where_asked() {
        for (i, &f) in BANDS.iter().enumerate() {
            let mut gains = [0.0; 6];
            gains[i] = 12.0;
            let mut eq = Eq::new();
            eq.set(true, gains);
            // The pre-gain takes 0.6 × 12 dB off everything.
            let g = gain_db(&mut eq, if i == 0 { 30.0 } else if i == 5 { 19_000.0 } else { f }) + 12.0 * 0.6;
            println!("{f} Hz: +{g:.1} dB");
            assert!((g - 12.0).abs() < 1.5, "band {f}: {g}");
        }
        let mut eq = Eq::new();
        eq.set(true, [0.0; 6]);
        let flat = gain_db(&mut eq, 1000.0);
        assert!(flat.abs() < 0.1, "flat {flat}");
    }
}
