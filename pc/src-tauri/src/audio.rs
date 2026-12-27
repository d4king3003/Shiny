//! A song's audio read straight with symphonia, packet by packet as it plays: YouTube serves its AAC
//! as fragmented MP4 (DASH), which rodio's own decoder refuses.

use std::time::Duration;
use symphonia::core::audio::SampleBuffer;
use serde::Serialize;
use symphonia::core::codecs::{CodecType, Decoder, DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::errors::Error;
use symphonia::core::formats::{FormatOptions, FormatReader, SeekMode, SeekTo};
use symphonia::core::units::Time;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;

pub struct Track {
    format: Box<dyn FormatReader>,
    decoder: Box<dyn Decoder>,
    track: u32,
    buf: Vec<f32>,
    at: usize,
    rate: u32,
    channels: u16,
    /// Samples still to drop after a seek, to land exactly where asked.
    skip: usize,
    pub quality: Quality,
}

/// What a song's file holds, as its own container says: shown so, never guessed.
#[derive(Clone, Debug, Serialize)]
pub struct Quality {
    pub codec: String,
    pub lossless: bool,
    pub bits: Option<u32>,
    pub rate: u32,
    pub bytes: u64,
    /// "Hi-Res" or "Lossless"; none for a lossy file.
    pub tier: Option<String>,
}

/// "Hi-Res" or "Lossless" from a codec and its numbers; nothing for a lossy one.
pub fn tier(lossless: bool, bits: Option<u32>, rate: u32) -> Option<String> {
    lossless.then(|| if bits.unwrap_or(16) > 16 || rate > 48_000 { "Hi-Res" } else { "Lossless" }.to_string())
}

/// The codec's own short name, as symphonia knows it: "flac", "pcm_s24le", "aac"…
fn short(c: CodecType) -> &'static str {
    symphonia::default::get_codecs().get_codec(c).map(|d| d.short_name).unwrap_or("")
}

/// Codecs that keep every bit of the master; A-law and µ-law, squeezed to 8 bits, do not.
pub fn lossless(c: CodecType) -> bool {
    let n = short(c);
    n == "flac" || n == "alac" || (n.starts_with("pcm_") && n != "pcm_alaw" && n != "pcm_mulaw")
}

pub fn codec_name(c: CodecType) -> &'static str {
    match short(c) {
        "aac" => "AAC",
        "flac" => "FLAC",
        "alac" => "ALAC",
        "mp3" => "MP3",
        "vorbis" => "Vorbis",
        "opus" => "Opus",
        n if n.starts_with("pcm_") => "PCM",
        _ => "Audio",
    }
}

impl Track {
    pub fn open(bytes: Vec<u8>) -> Result<Track, String> {
        // A library that panics on a file it doesn't expect must not take the sound thread with it.
        std::panic::catch_unwind(move || Track::try_open(bytes)).unwrap_or_else(|_| Err("El audio de esta canción vino dañado".into()))
    }

    fn try_open(bytes: Vec<u8>) -> Result<Track, String> {
        let size = bytes.len() as u64;
        let stream = MediaSourceStream::new(Box::new(std::io::Cursor::new(bytes)), Default::default());
        let mut hint = Hint::new();
        hint.with_extension("m4a");
        let probed = symphonia::default::get_probe()
            .format(&hint, stream, &FormatOptions::default(), &MetadataOptions::default())
            .map_err(|_| "No se reconoce el formato del audio".to_string())?;
        let format = probed.format;
        let track = format
            .tracks()
            .iter()
            .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
            .ok_or("La canción no trae audio")?;
        let decoder = symphonia::default::get_codecs()
            .make(&track.codec_params, &DecoderOptions::default())
            .map_err(|_| "No se puede decodificar este audio".to_string())?;
        let p = &track.codec_params;
        let quality = Quality {
            codec: codec_name(p.codec).into(),
            lossless: lossless(p.codec),
            bits: p.bits_per_sample,
            rate: p.sample_rate.unwrap_or(44_100),
            bytes: size,
            tier: tier(lossless(p.codec), p.bits_per_sample, p.sample_rate.unwrap_or(44_100)),
        };
        let mut t = Track {
            quality,
            track: track.id,
            rate: track.codec_params.sample_rate.unwrap_or(44_100),
            channels: track.codec_params.channels.map(|c| c.count() as u16).unwrap_or(2),
            format,
            decoder,
            buf: Vec::new(),
            at: 0,
            skip: 0,
        };
        if !t.refill() {
            return Err("El audio de esta canción está vacío".into());
        }
        Ok(t)
    }

    /// The next packet's samples into [buf]; false at the end.
    fn refill(&mut self) -> bool {
        loop {
            let packet = match self.format.next_packet() {
                Ok(p) => p,
                Err(_) => return false,
            };
            if packet.track_id() != self.track {
                continue;
            }
            match self.decoder.decode(&packet) {
                Ok(audio) => {
                    let spec = *audio.spec();
                    let mut samples = SampleBuffer::<f32>::new(audio.capacity() as u64, spec);
                    samples.copy_interleaved_ref(audio);
                    self.buf.clear();
                    self.buf.extend_from_slice(samples.samples());
                    self.at = 0;
                    if !self.buf.is_empty() {
                        self.rate = spec.rate;
                        self.channels = spec.channels.count() as u16;
                        return true;
                    }
                }
                // One bad packet is skipped, not the song.
                Err(Error::DecodeError(_)) => continue,
                Err(_) => return false,
            }
        }
    }
}

impl Iterator for Track {
    type Item = f32;

    fn next(&mut self) -> Option<f32> {
        loop {
            if self.at >= self.buf.len() && !self.refill() {
                return None;
            }
            let s = self.buf[self.at];
            self.at += 1;
            if self.skip > 0 {
                self.skip -= 1;
                continue;
            }
            return Some(s);
        }
    }
}

impl rodio::Source for Track {
    fn current_frame_len(&self) -> Option<usize> {
        None
    }
    fn channels(&self) -> u16 {
        self.channels
    }
    fn sample_rate(&self) -> u32 {
        self.rate
    }
    fn total_duration(&self) -> Option<Duration> {
        None
    }

    fn try_seek(&mut self, pos: Duration) -> Result<(), rodio::source::SeekError> {
        let time = Time::new(pos.as_secs(), pos.subsec_nanos() as f64 / 1e9);
        let seeked = self
            .format
            .seek(SeekMode::Accurate, SeekTo::Time { time, track_id: Some(self.track) })
            .map_err(|e| rodio::source::SeekError::Other(Box::new(e)))?;
        self.decoder.reset();
        self.buf.clear();
        self.at = 0;
        // The reader lands on the packet holding the time; the samples before it are dropped.
        let gap = seeked.required_ts.saturating_sub(seeked.actual_ts);
        let base = self.format.tracks().iter().find(|t| t.id == self.track).and_then(|t| t.codec_params.time_base);
        let frames = match base {
            Some(tb) => {
                let t = tb.calc_time(gap);
                ((t.seconds as f64 + t.frac) * self.rate as f64).round() as usize
            }
            None => gap as usize,
        };
        self.skip = frames * self.channels.max(1) as usize;
        Ok(())
    }
}
