//! A song's words, asked at once of the free lyrics libraries Shiny also asks: LyricsPlus, BetterLyrics and
//! Unison time each word; LRCLIB (lrclib.net) times lines, or has them plain.

use serde::Serialize;
use serde_json::Value;
use std::collections::HashMap;
use tokio::sync::Mutex;

const UA: &str = "Shiny-Tauri/0.1 (desktop music player)";

#[derive(Clone, Serialize)]
pub struct Line {
    /// When it's sung, in ms; None for words without times.
    pub at: Option<u64>,
    pub text: String,
    /// Each word with its own time, when the library has them; and the answering voice's.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub words: Vec<Word>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub back: Vec<Word>,
}

#[derive(Clone, Serialize)]
pub struct Word {
    pub text: String,
    pub start: u64,
    pub end: u64,
}

#[derive(Clone, Serialize)]
pub struct Lyrics {
    pub synced: bool,
    pub lines: Vec<Line>,
    /// The library they came from.
    pub from: String,
    /// Words timed one by one as Apple's TTML, which the page reads.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ttml: Option<String>,
}

pub struct LyricsStore {
    http: reqwest::Client,
    kept: Mutex<HashMap<String, Option<Lyrics>>>,
}

impl LyricsStore {
    pub fn new() -> Self {
        let http = reqwest::Client::builder()
            .gzip(true)
            .timeout(std::time::Duration::from_secs(15))
            .build()
            .expect("cliente http");
        LyricsStore { http, kept: Mutex::new(HashMap::new()) }
    }

    pub async fn find(&self, id: &str, title: &str, artist: &str, album: Option<&str>, seconds: Option<u64>) -> Option<Lyrics> {
        if let Some(k) = self.kept.lock().await.get(id) {
            return k.clone();
        }
        let (title, artist) = (clean(title), first_artist(artist).to_string());
        let (http, t, a) = (self.http.clone(), title.clone(), artist.clone());
        let plus = tauri::async_runtime::spawn(async move { lyrics_plus(&http, &t, &a, seconds).await });
        let (http, t, a) = (self.http.clone(), title.clone(), artist.clone());
        let better = tauri::async_runtime::spawn(async move { ttml_of(&http, "BetterLyrics", &t, &a, seconds).await });
        let (http, t, a) = (self.http.clone(), title.clone(), artist.clone());
        let unison = tauri::async_runtime::spawn(async move { ttml_of(&http, "Unison", &t, &a, seconds).await });
        let lines = self.ask(&title, &artist, album, seconds).await;
        // Words timed one by one first; the lines stay under a TTML in case the page can't read it.
        let timed = plus.await.ok().flatten().or(match better.await.ok().flatten() {
            Some(b) => Some(b),
            None => unison.await.ok().flatten(),
        });
        let found = match timed {
            Some(mut l) => {
                if l.ttml.is_some() {
                    if let Some(Some(k)) = lines {
                        l.synced = k.synced;
                        l.lines = k.lines;
                    }
                }
                Some(Some(l))
            }
            None => lines,
        };
        // An answer that couldn't be had (no connection) is asked again next time; "none" is kept.
        if let Some(f) = &found {
            self.kept.lock().await.insert(id.to_string(), f.clone());
        }
        found.flatten()
    }

    /// Some(None) when LRCLIB has nothing; None when it couldn't be reached.
    async fn ask(&self, title: &str, artist: &str, album: Option<&str>, seconds: Option<u64>) -> Option<Option<Lyrics>> {
        let mut exact: Vec<(&str, String)> = vec![("track_name", title.into()), ("artist_name", artist.into())];
        if let Some(a) = album {
            exact.push(("album_name", a.into()));
        }
        if let Some(s) = seconds {
            exact.push(("duration", s.to_string()));
        }
        let r = self.http.get("https://lrclib.net/api/get").header("User-Agent", UA).query(&exact).send().await.ok()?;
        if r.status().is_success() {
            if let Ok(v) = r.json::<Value>().await {
                if let Some(l) = of(&v) {
                    return Some(Some(l));
                }
            }
        }
        let r = self
            .http
            .get("https://lrclib.net/api/search")
            .header("User-Agent", UA)
            .query(&[("track_name", title), ("artist_name", artist)])
            .send()
            .await
            .ok()?;
        let all: Vec<Value> = r.json().await.unwrap_or_default();
        // Synced first, and the length within a few seconds of the song's.
        let near = |v: &&Value| match (seconds, v["duration"].as_f64()) {
            (Some(s), Some(d)) => (s as f64 - d).abs() <= 4.0,
            _ => true,
        };
        let pick = all
            .iter()
            .filter(near)
            .find(|v| v["syncedLyrics"].is_string())
            .or_else(|| all.iter().filter(near).find(|v| v["plainLyrics"].is_string()));
        Some(pick.and_then(of))
    }
}

impl LyricsStore {
    /// "Otras letras": the other timed words LRCLIB has for a song, the recordings closest in length first.
    pub async fn versions(&self, title: &str, artist: &str, seconds: Option<u64>) -> Result<Vec<Vec<Line>>, String> {
        let title = title.split(" (").next().unwrap_or(title).trim();
        let r = self
            .http
            .get("https://lrclib.net/api/search")
            .header("User-Agent", UA)
            .query(&[("track_name", title), ("artist_name", first_artist(artist))])
            .send()
            .await
            .map_err(|_| "Sin conexión".to_string())?;
        let mut all: Vec<Value> = r.error_for_status().map_err(|e| e.to_string())?.json().await.map_err(|_| "Respuesta ilegible".to_string())?;
        let far = |v: &Value| v["duration"].as_f64().map(|d| (d - seconds.unwrap_or(0) as f64).abs()).unwrap_or(1e9);
        all.sort_by(|a, b| far(a).total_cmp(&far(b)));
        let mut seen = std::collections::HashSet::new();
        Ok(all
            .iter()
            .filter_map(|v| v["syncedLyrics"].as_str())
            .filter(|raw| seen.insert(raw.to_string()))
            .map(parse_lrc)
            .filter(|l| !l.is_empty())
            .take(8)
            .collect())
    }
}

/// How long the libraries of timed words are waited for.
const WAIT: std::time::Duration = std::time::Duration::from_secs(7);

/// Whether words ending at [last] ms can be of a song this long: another cut's times are no use.
fn fits(last: u64, seconds: Option<u64>) -> bool {
    seconds.map_or(true, |s| last <= (s + 8) * 1000)
}

async fn lyrics_plus(http: &reqwest::Client, title: &str, artist: &str, seconds: Option<u64>) -> Option<Lyrics> {
    let mut q = vec![("title", title.to_string()), ("artist", artist.to_string())];
    if let Some(s) = seconds {
        q.push(("duration", s.to_string()));
    }
    let r = http.get("https://lyricsplus.binimum.org/v2/lyrics/get").timeout(WAIT).query(&q).send().await.ok()?;
    let v: Value = r.error_for_status().ok()?.json().await.ok()?;
    let mut lines: Vec<Line> = v["lyrics"].as_array()?.iter().filter_map(plus_line).collect();
    lines.sort_by_key(|l| l.at);
    let last = lines.last().and_then(|l| l.words.last().map(|w| w.end).or(l.at))?;
    // Lines without timed words are no better than LRCLIB's.
    if !lines.iter().any(|l| !l.words.is_empty()) || !fits(last, seconds) {
        return None;
    }
    Some(Lyrics { synced: true, lines, from: "LyricsPlus".into(), ttml: None })
}

fn plus_line(l: &Value) -> Option<Line> {
    let at = l["time"].as_f64()? as u64;
    let (mut words, mut back): (Vec<Word>, Vec<Word>) = (Vec::new(), Vec::new());
    // A space at a syllable's end closes its word.
    let (mut open, mut open_back) = (false, false);
    for s in l["syllabus"].as_array().into_iter().flatten() {
        let (Some(text), Some(start)) = (s["text"].as_str(), s["time"].as_f64()) else { continue };
        let end = start as u64 + s["duration"].as_f64().unwrap_or(0.0) as u64;
        let behind = s["isBackground"].as_bool().unwrap_or(false);
        let (list, open) = if behind { (&mut back, &mut open_back) } else { (&mut words, &mut open) };
        let clean = text.trim();
        if !clean.is_empty() {
            match list.last_mut() {
                Some(w) if *open && !text.starts_with(' ') => {
                    w.text.push_str(clean);
                    w.end = end;
                }
                _ => list.push(Word { text: clean.into(), start: start as u64, end }),
            }
        }
        *open = !text.ends_with(' ');
    }
    let text = if words.is_empty() { l["text"].as_str().unwrap_or("").trim().to_string() } else { words.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ") };
    Some(Line { at: Some(words.first().map_or(at, |w| w.start.min(at))), text, words, back })
}

async fn ttml_of(http: &reqwest::Client, from: &str, title: &str, artist: &str, seconds: Option<u64>) -> Option<Lyrics> {
    let better = from == "BetterLyrics";
    let (url, keys) = if better { ("https://lyrics-api.boidu.dev/getLyrics", ("s", "a", "d")) } else { ("https://unison.boidu.dev/lyrics", ("song", "artist", "duration")) };
    let mut q = vec![(keys.0, title.to_string()), (keys.1, artist.to_string())];
    if let Some(s) = seconds {
        q.push((keys.2, s.to_string()));
    }
    let v: Value = http.get(url).timeout(WAIT).query(&q).send().await.ok()?.error_for_status().ok()?.json().await.ok()?;
    let doc = if better {
        v["ttml"].as_str()?
    } else {
        // It says what it matched: it must be the song.
        let same = |k: &str, want: &str| v["data"][k].as_str().map_or(true, |s| s.to_lowercase().contains(&want.to_lowercase()) || want.to_lowercase().contains(&s.to_lowercase()));
        if !same("song", title) || !same("artist", artist) {
            return None;
        }
        v["data"]["lyrics"].as_str().filter(|t| t.contains("<tt"))?
    };
    Some(Lyrics { synced: true, lines: Vec::new(), from: from.into(), ttml: Some(doc.into()) })
}

fn of(v: &Value) -> Option<Lyrics> {
    if let Some(lrc) = v["syncedLyrics"].as_str() {
        let lines = parse_lrc(lrc);
        if !lines.is_empty() {
            return Some(Lyrics { synced: true, lines, from: "LRCLIB".into(), ttml: None });
        }
    }
    let plain = v["plainLyrics"].as_str()?;
    let lines: Vec<Line> = plain.lines().map(|l| Line { at: None, text: l.trim().to_string(), words: Vec::new(), back: Vec::new() }).collect();
    (!lines.is_empty()).then_some(Lyrics { synced: false, lines, from: "LRCLIB".into(), ttml: None })
}

/// "[01:23.45] words" lines; a line may carry several times.
fn parse_lrc(lrc: &str) -> Vec<Line> {
    let mut out = Vec::new();
    for raw in lrc.lines() {
        let mut rest = raw.trim();
        let mut times = Vec::new();
        while let Some(stripped) = rest.strip_prefix('[') {
            let Some(end) = stripped.find(']') else { break };
            let tag = &stripped[..end];
            rest = stripped[end + 1..].trim_start();
            if let Some((m, s)) = tag.split_once(':') {
                if let (Ok(m), Ok(s)) = (m.parse::<u64>(), s.parse::<f64>()) {
                    times.push(m * 60_000 + (s * 1000.0) as u64);
                }
            }
        }
        for t in times {
            out.push(Line { at: Some(t), text: rest.to_string(), words: Vec::new(), back: Vec::new() });
        }
    }
    out.sort_by_key(|l| l.at);
    out
}

/// "Song (feat. X) [Remix]" asks as "Song".
fn clean(title: &str) -> String {
    let cut = title.find(" (feat").or_else(|| title.find(" (ft")).or_else(|| title.find(" [")).unwrap_or(title.len());
    title[..cut].trim().to_string()
}

fn first_artist(line: &str) -> &str {
    line.split([',', '&']).next().unwrap_or(line).split(" y ").next().unwrap_or(line).trim()
}
