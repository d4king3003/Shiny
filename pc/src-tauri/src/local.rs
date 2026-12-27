//! Your own music files (FLAC, WAV, AIFF, ALAC, MP3, Ogg), from the folders you choose. Each is labelled by
//! what the file itself holds: lossless when its codec keeps every bit, Hi-Res when it also goes past CD's
//! 16 bits or 48 kHz. Nothing is guessed from its name.

use crate::yt::Song;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use symphonia::core::codecs::CODEC_TYPE_NULL;
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::{MetadataOptions, StandardTagKey, Value};
use symphonia::core::probe::{Hint, ProbeResult};

const SONGS: &[&str] = &["flac", "wav", "aif", "aiff", "m4a", "alac", "mp3", "ogg"];
/// Folders that only ever hold programs, never music.
const SKIP: &[&str] = &["node_modules", "target", ".git", "build", "$recycle.bin"];
const ID: &str = "file:";

#[derive(Default, Serialize, Deserialize)]
struct Kept {
    dirs: Vec<PathBuf>,
    songs: Vec<Song>,
}

pub struct Local {
    file: PathBuf,
    kept: Mutex<Kept>,
}

impl Local {
    pub fn new(dir: &Path) -> Local {
        let file = dir.join("local.json");
        let kept = std::fs::read(&file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        Local { file, kept: Mutex::new(kept) }
    }

    fn keep(&self, k: &Kept) {
        if let Ok(b) = serde_json::to_vec(k) {
            let _ = std::fs::write(&self.file, b);
        }
    }

    pub fn dirs(&self) -> Vec<PathBuf> {
        self.kept.lock().unwrap().dirs.clone()
    }

    pub fn songs(&self) -> Vec<Song> {
        self.kept.lock().unwrap().songs.clone()
    }

    pub fn add(&self, dir: PathBuf) {
        let mut k = self.kept.lock().unwrap();
        if !k.dirs.contains(&dir) {
            k.dirs.push(dir);
            self.keep(&k);
        }
    }

    pub fn remove(&self, dir: &Path) {
        let mut k = self.kept.lock().unwrap();
        k.dirs.retain(|d| d != dir);
        let id = |s: &Song| s.id.strip_prefix(ID).map(PathBuf::from);
        k.songs.retain(|s| id(s).is_none_or(|p| !p.starts_with(dir)));
        self.keep(&k);
    }

    /// Reads every folder again; slow with many files, so run it off the main thread.
    pub fn rescan(&self) -> Vec<Song> {
        let dirs = self.dirs();
        let mut files = Vec::new();
        for d in &dirs {
            walk(d, 0, &mut files);
        }
        files.sort();
        files.dedup();
        let songs: Vec<Song> = files.iter().filter_map(|p| song(p)).collect();
        let mut k = self.kept.lock().unwrap();
        k.songs = songs.clone();
        self.keep(&k);
        songs
    }

    /// Whether [path] is inside one of the chosen folders: only those are ever read.
    pub fn allowed(&self, path: &Path) -> bool {
        self.kept.lock().unwrap().dirs.iter().any(|d| path.starts_with(d))
    }
}

fn walk(dir: &Path, depth: u32, out: &mut Vec<PathBuf>) {
    if depth > 12 {
        return;
    }
    let Ok(entries) = std::fs::read_dir(dir) else { return };
    for e in entries.flatten() {
        let path = e.path();
        let name = e.file_name().to_string_lossy().to_lowercase();
        let Ok(kind) = e.file_type() else { continue };
        if kind.is_dir() {
            if !name.starts_with('.') && !SKIP.contains(&name.as_str()) {
                walk(&path, depth + 1, out);
            }
        } else if kind.is_file() && is_song(&path) {
            out.push(path);
        }
    }
}

fn is_song(path: &Path) -> bool {
    path.extension().map(|x| x.to_string_lossy().to_lowercase()).is_some_and(|x| SONGS.contains(&x.as_str()))
}

fn probe(path: &Path) -> Option<ProbeResult> {
    let file = std::fs::File::open(path).ok()?;
    let stream = MediaSourceStream::new(Box::new(file), Default::default());
    let mut hint = Hint::new();
    if let Some(x) = path.extension() {
        hint.with_extension(&x.to_string_lossy());
    }
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(move || {
        symphonia::default::get_probe().format(&hint, stream, &FormatOptions::default(), &MetadataOptions::default()).ok()
    }))
    .ok()
    .flatten()
}

fn song(path: &Path) -> Option<Song> {
    let mut probed = probe(path)?;
    let (lossless, bits, rate, ms) = {
        let t = probed.format.tracks().iter().find(|t| t.codec_params.codec != CODEC_TYPE_NULL)?;
        let p = &t.codec_params;
        let rate = p.sample_rate.unwrap_or(44_100);
        let ms = p.n_frames.map(|n| n * 1000 / rate as u64);
        (crate::audio::lossless(p.codec), p.bits_per_sample, rate, ms)
    };
    let mut t = Tags::default();
    if let Some(rev) = probed.format.metadata().current() {
        t.read(rev);
    }
    if let Some(m) = probed.metadata.get() {
        if let Some(rev) = m.current() {
            t.read(rev);
        }
    }
    let Tags { title, artist, album, album_artist, art } = t;
    let text = path.to_string_lossy().to_string();
    let art = (art || folder_art(path).is_some()).then(|| format!("http://media.localhost/local-art?p={}", encode(&text)));
    Some(Song {
        id: format!("{ID}{text}"),
        title: title.unwrap_or_else(|| path.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_default()),
        artists: artist.unwrap_or_else(|| "Archivo propio".into()),
        album,
        duration_ms: ms,
        art,
        artist_id: None,
        album_id: None,
        explicit: false,
        quality: crate::audio::tier(lossless, bits, rate),
        album_artist,
    })
}

/// A file's title, artist and album, and whether it holds a cover.
#[derive(Default)]
struct Tags {
    title: Option<String>,
    artist: Option<String>,
    album: Option<String>,
    album_artist: Option<String>,
    art: bool,
}

impl Tags {
    fn read(&mut self, rev: &symphonia::core::meta::MetadataRevision) {
        let Tags { title, artist, album, album_artist, art } = self;
        for tag in rev.tags() {
            let text = match &tag.value {
                Value::String(s) => s.trim().to_string(),
                v => v.to_string(),
            };
            if text.is_empty() {
                continue;
            }
            match tag.std_key {
                Some(StandardTagKey::TrackTitle) if title.is_none() => *title = Some(text),
                Some(StandardTagKey::Artist) => *artist = Some(text),
                Some(StandardTagKey::AlbumArtist) => {
                    if artist.is_none() {
                        *artist = Some(text.clone());
                    }
                    if album_artist.is_none() {
                        *album_artist = Some(text);
                    }
                }
                Some(StandardTagKey::Album) if album.is_none() => *album = Some(text),
                _ => {}
            }
        }
        *art |= !rev.visuals().is_empty();
    }
}

/// A picture beside the songs, as many albums keep it.
fn folder_art(path: &Path) -> Option<PathBuf> {
    let dir = path.parent()?;
    ["cover.jpg", "folder.jpg", "front.jpg", "cover.png", "folder.png", "front.png"].iter().map(|n| dir.join(n)).find(|p| p.is_file())
}

/// The cover inside the file, or the one in its folder: (bytes, kind).
pub fn art(path: &Path) -> Option<(Vec<u8>, String)> {
    if let Some(mut probed) = probe(path) {
        let mut found = probed.format.metadata().current().and_then(|r| r.visuals().first().map(|v| (v.data.to_vec(), v.media_type.clone())));
        if found.is_none() {
            if let Some(m) = probed.metadata.get() {
                found = m.current().and_then(|r| r.visuals().first().map(|v| (v.data.to_vec(), v.media_type.clone())));
            }
        }
        if found.is_some() {
            return found;
        }
    }
    let p = folder_art(path)?;
    let kind = if p.extension().is_some_and(|x| x == "png") { "image/png" } else { "image/jpeg" };
    Some((std::fs::read(p).ok()?, kind.into()))
}

/// A song's whole audio: from the disk for your own files, else from YouTube.
pub async fn audio(yt: &crate::yt::YouTube, id: &str) -> Result<(Vec<u8>, u64), String> {
    if !id.starts_with(ID) {
        return yt.audio(id).await;
    }
    let id = id.to_string();
    tauri::async_runtime::spawn_blocking(move || read(&id).unwrap_or_else(|| Err("No es un archivo".into())))
        .await
        .map_err(|_| "No se pudo leer el archivo".to_string())?
        .map(|b| (b, 0))
}

/// A file's whole audio, for a song id that names one.
pub fn read(id: &str) -> Option<Result<Vec<u8>, String>> {
    let path = Path::new(id.strip_prefix(ID)?);
    if !is_song(path) {
        return Some(Err("Ese archivo no es una canción".into()));
    }
    Some(std::fs::read(path).map_err(|_| "No se encontró el archivo; puede que se haya movido".into()))
}

fn encode(s: &str) -> String {
    s.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

/// What one file holds, read from its own header: (lossless, bits, rate); none when it can't be read.
fn format_of(id: &str) -> Option<(bool, Option<u32>, u32, &'static str)> {
    let path = Path::new(id.strip_prefix(ID)?);
    let probed = probe(path)?;
    let t = probed.format.tracks().iter().find(|t| t.codec_params.codec != CODEC_TYPE_NULL)?;
    let p = &t.codec_params;
    Some((crate::audio::lossless(p.codec), p.bits_per_sample, p.sample_rate.unwrap_or(44_100), crate::audio::codec_name(p.codec)))
}

/// An album's line, from what every file of it holds: "Hi-Res Lossless   ·   24-bit  96 kHz   ·   FLAC".
/// Lossless only when all are; the numbers only when all share them; nothing when a file can't be read.
pub fn album_quality(ids: &[String]) -> Option<String> {
    let formats: Option<Vec<_>> = ids.iter().map(|id| format_of(id)).collect();
    quality_line(&formats?)
}

fn quality_line(formats: &[(bool, Option<u32>, u32, &str)]) -> Option<String> {
    let first = formats.first()?;
    let mut parts = Vec::new();
    if formats.iter().all(|f| f.0) {
        let hi = formats.iter().all(|f| crate::audio::tier(true, f.1, f.2).as_deref() == Some("Hi-Res"));
        parts.push(if hi { "Hi-Res Lossless" } else { "Lossless" }.to_string());
    }
    if let Some(bits) = first.1 {
        if formats.iter().all(|f| f.1 == Some(bits) && f.2 == first.2) {
            let khz = first.2 as f64 / 1000.0;
            let khz = if khz.fract() == 0.0 { format!("{khz:.0}") } else { format!("{khz:.1}") };
            parts.push(format!("{bits}-bit  {khz} kHz"));
        }
    }
    // The codec, when every file shares it, and only beside what's said above it.
    if !parts.is_empty() && formats.iter().all(|f| f.3 == first.3) && first.3 != "Audio" {
        parts.push(first.3.to_string());
    }
    (!parts.is_empty()).then(|| parts.join("   ·   "))
}

#[cfg(test)]
mod album_tests {
    use super::quality_line;

    #[test]
    fn all_hi_res_says_so_with_numbers() {
        assert_eq!(quality_line(&[(true, Some(24), 96_000, "FLAC"), (true, Some(24), 96_000, "FLAC")]).as_deref(), Some("Hi-Res Lossless   ·   24-bit  96 kHz   ·   FLAC"));
    }

    #[test]
    fn mixed_files_say_only_what_all_share() {
        assert_eq!(quality_line(&[(true, Some(16), 44_100, "FLAC"), (true, Some(24), 96_000, "ALAC")]).as_deref(), Some("Lossless"));
        assert_eq!(quality_line(&[(true, Some(16), 44_100, "FLAC"), (false, None, 44_100, "MP3")]), None);
        assert_eq!(quality_line(&[(true, Some(16), 44_100, "ALAC")]).as_deref(), Some("Lossless   ·   16-bit  44.1 kHz   ·   ALAC"));
        assert_eq!(quality_line(&[]), None);
    }
}
