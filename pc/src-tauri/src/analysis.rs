//! Listens to a whole song once, before it's needed: its tempo, where its beats fall, where the music
//! starts and where it winds down. Automix plans each transition from this.

use crate::audio::Track;
use rodio::Source;
use serde::Serialize;

/// The envelope's step: 128 samples at 11 025 Hz, about 11.6 ms.
const RATE: f64 = 11_025.0;
const HOP: usize = 128;
const HOP_MS: f64 = HOP as f64 * 1000.0 / RATE;
/// Loudness is judged half a second at a time.
const WINDOW_MS: f64 = 500.0;

#[derive(Clone, Debug, Serialize)]
pub struct Analysis {
    pub bpm: f64,
    /// Milliseconds between beats, and where the first one falls.
    pub beat_ms: f64,
    pub first_beat_ms: f64,
    /// How far the tempo found stands above the others, 0 to 1: below about 0.6 it is guesswork.
    pub confidence: f64,
    /// Its key on the Camelot wheel ("8B"), when one fits clearly.
    pub key: Option<String>,
    /// Where the music is properly going, and where it has wound down.
    pub start_ms: f64,
    pub end_ms: f64,
    pub duration_ms: f64,
    /// The loudness of the song's body (RMS, 0 to 1).
    pub loudness: f64,
    /// Loudness every half second.
    pub energy: Vec<f32>,
    /// Loudness every tenth of a second, for drawing the song's wave.
    pub wave: Vec<f32>,
}

impl Analysis {
    /// The beat at or after [ms].
    pub fn beat_after(&self, ms: f64) -> f64 {
        let k = ((ms - self.first_beat_ms) / self.beat_ms).ceil().max(0.0);
        self.first_beat_ms + k * self.beat_ms
    }

    /// The beat at or before [ms], on a bar line (every fourth beat) if one is within two beats.
    pub fn bar_before(&self, ms: f64) -> f64 {
        let k = ((ms - self.first_beat_ms) / self.beat_ms).floor().max(0.0);
        let bar = (k / 4.0).floor() * 4.0;
        let k = if k - bar <= 2.0 { bar } else { k };
        self.first_beat_ms + k * self.beat_ms
    }

    fn loud_at(&self, ms: f64) -> f32 {
        self.energy.get((ms / WINDOW_MS) as usize).copied().unwrap_or(0.0)
    }

    /// The first beat where the music is going: past any silence at the start.
    pub fn entry(&self) -> f64 {
        let mut at = self.beat_after(self.start_ms);
        while at < self.duration_ms * 0.3 && self.loud_at(at) < (self.loudness * 0.25) as f32 {
            at += self.beat_ms;
        }
        at
    }
}

/// The key: how much of each of the twelve notes sounds through the song (65 Hz to 2 kHz), compared with how major
/// and minor keys weigh their notes (Temperley's profiles). None when no key fits clearly.
fn key_of(x: &[f32], rate: f64) -> Option<String> {
    const SIZE: usize = 4096;
    let note_of: Vec<Option<usize>> = (0..SIZE / 2)
        .map(|b| {
            let f = b as f64 * rate / SIZE as f64;
            (65.0..=2000.0).contains(&f).then(|| ((12.0 * (f / 440.0).log2()).round() as i64 + 9).rem_euclid(12) as usize)
        })
        .collect();
    let window: Vec<f32> = (0..SIZE).map(|i| 0.5 - 0.5 * (2.0 * std::f32::consts::PI * i as f32 / SIZE as f32).cos()).collect();
    let mut chroma = [0.0f64; 12];
    let mut frames = 0;
    for part in x.chunks_exact(SIZE) {
        let mut re: Vec<f32> = part.iter().zip(&window).map(|(a, w)| a * w).collect();
        let mut im = vec![0.0f32; SIZE];
        fft(&mut re, &mut im);
        for (b, note) in note_of.iter().enumerate() {
            if let Some(n) = note {
                chroma[*n] += re[b].hypot(im[b]) as f64;
            }
        }
        frames += 1;
    }
    if frames < 20 || chroma.iter().sum::<f64>() <= 0.0 {
        return None;
    }
    const MAJOR: [f64; 12] = [5.0, 2.0, 3.5, 2.0, 4.5, 4.0, 2.0, 4.5, 2.0, 3.5, 1.5, 4.0];
    const MINOR: [f64; 12] = [5.0, 2.0, 3.5, 4.5, 2.0, 4.0, 2.0, 4.5, 3.5, 2.0, 1.5, 4.0];
    let mean = |a: &[f64; 12]| a.iter().sum::<f64>() / 12.0;
    let mut best = (0.45, None);
    for tonic in 0..12 {
        for (profile, major) in [(&MAJOR, true), (&MINOR, false)] {
            let (mc, mp) = (mean(&chroma), mean(profile));
            let (mut num, mut dc, mut dp) = (0.0, 0.0, 0.0);
            for i in 0..12 {
                let (c, p) = (chroma[i] - mc, profile[(i + 12 - tonic) % 12] - mp);
                num += c * p;
                dc += c * c;
                dp += p * p;
            }
            let fit = if dc > 0.0 { num / (dc * dp).sqrt() } else { 0.0 };
            if fit > best.0 {
                // The Camelot wheel: C major is 8B, A minor 8A; a fifth up is one step round.
                let root = if major { tonic } else { (tonic + 3) % 12 };
                best = (fit, Some(format!("{}{}", (root * 7 + 7) % 12 + 1, if major { "B" } else { "A" })));
            }
        }
    }
    best.1
}

/// An in-place radix-2 FFT, of a power-of-two length.
fn fft(re: &mut [f32], im: &mut [f32]) {
    let n = re.len();
    let mut j = 0;
    for i in 1..n {
        let mut bit = n >> 1;
        while j & bit != 0 {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }
    let mut len = 2;
    while len <= n {
        let turn = -2.0 * std::f64::consts::PI / len as f64;
        let twist: Vec<(f32, f32)> = (0..len / 2).map(|k| ((turn * k as f64).cos() as f32, (turn * k as f64).sin() as f32)).collect();
        for start in (0..n).step_by(len) {
            for (k, (c, s)) in twist.iter().enumerate() {
                let (a, b) = (start + k, start + k + len / 2);
                let (r, i) = (re[b] * c - im[b] * s, re[b] * s + im[b] * c);
                re[b] = re[a] - r;
                im[b] = im[a] - i;
                re[a] += r;
                im[a] += i;
            }
        }
        len *= 2;
    }
}

pub fn analyse(bytes: Vec<u8>) -> Result<Analysis, String> {
    let mut track = Track::open(bytes)?;
    let (rate, channels) = (track.sample_rate() as f64, track.channels().max(1) as usize);

    // Mono at about 11 kHz: enough for kicks and snares, a quarter of the work.
    let every = (rate / RATE).round().max(1.0) as usize;
    let mut mono = Vec::with_capacity(11_025 * 300);
    let (mut sum, mut n) = (0.0f32, 0usize);
    loop {
        let mut frame = 0.0f32;
        let mut got = 0;
        for _ in 0..channels {
            match track.next() {
                Some(s) => {
                    frame += s;
                    got += 1;
                }
                None => break,
            }
        }
        if got == 0 {
            break;
        }
        sum += frame / got as f32;
        n += 1;
        if n == every {
            mono.push(sum / n as f32);
            sum = 0.0;
            n = 0;
        }
    }
    let real_rate = rate / every as f64;
    if mono.len() < real_rate as usize * 10 {
        return Err("Canción demasiado corta para analizarla".into());
    }
    let duration_ms = mono.len() as f64 * 1000.0 / real_rate;
    let key = key_of(&mono, real_rate);

    // The onset envelope: how sharply the low end and the whole sound rise, hop by hop.
    let hops = mono.len() / HOP;
    let mut onset = vec![0.0f64; hops];
    let (mut low, mut prev_low, mut prev_all) = (0.0f32, 0.0f64, 0.0f64);
    let k = 1.0 - (-2.0 * std::f32::consts::PI * 150.0 / real_rate as f32).exp();
    for h in 0..hops {
        let (mut el, mut ea) = (0.0f64, 0.0f64);
        for &x in &mono[h * HOP..(h + 1) * HOP] {
            low += k * (x - low);
            el += (low * low) as f64;
            ea += (x * x) as f64;
        }
        let (ll, la) = ((1.0 + 1000.0 * el).ln(), (1.0 + 1000.0 * ea).ln());
        onset[h] = (ll - prev_low).max(0.0) + 0.5 * (la - prev_all).max(0.0);
        prev_low = ll;
        prev_all = la;
    }
    let mean = onset.iter().sum::<f64>() / hops as f64;
    let env: Vec<f64> = onset.iter().map(|o| o - mean).collect();

    // Tempo: the envelope compared with itself shifted, over 70 to 180 beats a minute, leaning to ~120.
    let lag_of = |bpm: f64| 60_000.0 / bpm / HOP_MS;
    let (lo, hi) = (lag_of(180.0).floor() as usize, lag_of(70.0).ceil() as usize);
    let used = env.len().min((120_000.0 / HOP_MS) as usize * 2);
    // The middle of the song, where the beat is steadiest.
    let from = (env.len() - used) / 2;
    let part = &env[from..from + used];
    let zero: f64 = part.iter().map(|x| x * x).sum::<f64>().max(1e-9);
    let acf: Vec<f64> = (0..=4 * hi + 4)
        .map(|lag| if lag >= part.len() { 0.0 } else { part[..part.len() - lag].iter().zip(&part[lag..]).map(|(a, b)| a * b).sum::<f64>() })
        .collect();
    let weight = |lag: f64| {
        let bpm = 60_000.0 / (lag * HOP_MS);
        let octaves = (bpm / 120.0).log2();
        (-0.5 * (octaves / 0.9).powi(2)).exp()
    };
    // A true beat period repeats at two, three and four beats too: those count, less and less.
    let comb = |lag: usize| (1..=4).map(|k| acf[lag * k].max(0.0) / k as f64).sum::<f64>();
    let mut best = lo;
    for lag in lo..=hi {
        if comb(lag) * weight(lag as f64) > comb(best) * weight(best as f64) {
            best = lag;
        }
    }
    // Between hops, from the peak's neighbours.
    let (a, b, c) = (acf[best - 1], acf[best], acf[best + 1]);
    let shift = if a - 2.0 * b + c != 0.0 { 0.5 * (a - c) / (a - 2.0 * b + c) } else { 0.0 };
    let period = best as f64 + shift.clamp(-0.5, 0.5);
    // How far the chosen period stands above the others: a song with a clear beat has one tall peak.
    let mean = (lo..=hi).map(comb).sum::<f64>() / (hi - lo + 1) as f64;
    let _ = zero;
    let confidence = (1.0 - mean / comb(best).max(1e-9)).clamp(0.0, 1.0);
    let beat_ms = period * HOP_MS;

    // Where the beats fall: the grid that lands on the most onsets.
    let steps = period.round() as usize;
    let mut best_phase = 0;
    let mut best_score = f64::MIN;
    for phase in 0..steps {
        let mut score = 0.0;
        let mut t = phase as f64;
        while (t as usize) < onset.len() {
            score += onset[t as usize];
            t += period;
        }
        if score > best_score {
            best_score = score;
            best_phase = phase;
        }
    }
    let first_beat_ms = best_phase as f64 * HOP_MS;

    // Loudness every half second; the body's loudness is the middle of the loud windows.
    let win = (real_rate * WINDOW_MS / 1000.0) as usize;
    let energy: Vec<f32> = mono.chunks(win).map(|c| (c.iter().map(|x| x * x).sum::<f32>() / c.len() as f32).sqrt()).collect();
    let tenth = (real_rate / 10.0) as usize;
    let wave: Vec<f32> = mono.chunks(tenth).map(|c| (c.iter().map(|x| x * x).sum::<f32>() / c.len() as f32).sqrt()).collect();
    let top = energy.iter().cloned().fold(0.0f32, f32::max);
    let mut loud: Vec<f32> = energy.iter().cloned().filter(|e| *e > top * 0.05).collect();
    loud.sort_by(|a, b| a.partial_cmp(b).unwrap());
    let loudness = loud.get(loud.len() / 2).copied().unwrap_or(top) as f64;
    let start_ms = energy.iter().position(|e| (*e as f64) > loudness * 0.15).unwrap_or(0) as f64 * WINDOW_MS;
    let end_ms = (energy.iter().rposition(|e| (*e as f64) > loudness * 0.3).unwrap_or(energy.len()) + 1) as f64 * WINDOW_MS;

    Ok(Analysis { key,
        bpm: 60_000.0 / beat_ms,
        beat_ms,
        first_beat_ms,
        confidence,
        start_ms,
        end_ms: end_ms.min(duration_ms),
        duration_ms,
        loudness,
        energy,
        wave,
    })
}

/// How song [b] comes in over song [a].
#[derive(Clone, Debug, Serialize)]
pub struct Plan {
    /// Where in [a] the transition starts, and how long it lasts.
    pub start_ms: f64,
    pub len_ms: f64,
    /// Where [b] is when it comes in: on a beat, landing on [a]'s beat.
    pub b_from_ms: f64,
    /// [b]'s speed at first, so its beats keep with [a]'s; it eases back to its own.
    pub speed: f64,
    /// [b]'s loudness against [a]'s at first, eased away.
    pub gain: f32,
    pub matched: bool,
}

pub fn plan(a: &Analysis, b: &Analysis) -> Plan {
    let sure = a.confidence > 0.6 && b.confidence > 0.6;
    // B's tempo to A's, allowing for one counting in halves or doubles.
    let mut ratio = a.bpm / b.bpm;
    for _ in 0..2 {
        if ratio > 1.42 {
            ratio /= 2.0;
        } else if ratio < 0.71 {
            ratio *= 2.0;
        }
    }
    let matched = sure && (ratio.ln()).abs() < (1.08f64).ln();
    let speed = if matched { ratio } else { 1.0 };
    // Sixteen beats of A when the tempos meet; a shorter blend when they don't.
    let len_ms = if matched { (16.0 * a.beat_ms).clamp(6_000.0, 14_000.0) } else { 6_000.0 };
    // It finishes as A winds down, starting on a bar line.
    let ideal = (a.end_ms - len_ms).max(a.duration_ms * 0.5);
    let start_ms = if sure { a.bar_before(ideal) } else { ideal };
    let len_ms = len_ms.min(a.duration_ms - start_ms).max(2_000.0);
    let b_from_ms = if sure { b.entry() } else { b.start_ms };
    let gain = ((a.loudness / b.loudness.max(1e-4)) as f32).clamp(0.8, 1.25);
    Plan { start_ms, len_ms, b_from_ms, speed, gain, matched }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keys() {
        // Three chords of a key, over and over: C major, then A minor.
        let song = |chords: [[f64; 3]; 3]| -> Vec<f32> {
            (0..11_025 * 40)
                .map(|i| {
                    let t = i as f64 / 11_025.0;
                    chords[(t / 2.0) as usize % 3].iter().map(|f| (2.0 * std::f64::consts::PI * f * t).sin()).sum::<f64>() as f32 / 3.0
                })
                .collect()
        };
        let c = [[261.63, 329.63, 392.0], [349.23, 440.0, 523.25], [392.0, 493.88, 587.33]];
        let a = [[220.0, 261.63, 329.63], [293.66, 349.23, 440.0], [220.0, 329.63, 440.0]];
        assert_eq!(key_of(&song(c), 11_025.0).as_deref(), Some("8B"));
        assert_eq!(key_of(&song(a), 11_025.0).as_deref(), Some("8A"));
        assert_eq!(key_of(&[0.0; 200_000], 11_025.0), None);
    }
}
