//! A playlist brought in from a link: YouTube's is read as it is; Spotify's is read from its public page, and each
//! song looked for by its name. Ported from Shiny for PC (Importer and ImportMatch).

use crate::browse;
use crate::yt::{Song, YouTube};
use regex::Regex;
use serde::Serialize;
use serde_json::Value;
use std::sync::OnceLock;
use unicode_normalization::UnicodeNormalization;

#[derive(Serialize)]
pub struct Imported {
    pub title: String,
    pub songs: Vec<Song>,
    /// Songs the catalogue doesn't seem to have, by name.
    pub missing: Vec<String>,
}

/// How far it is: the playlist's name, songs done, and how many there are.
pub type Progress = (String, usize, usize);

#[derive(Debug, PartialEq)]
enum Link {
    YouTube(String),
    Spotify(String, String),
}

struct Wanted {
    title: String,
    artist: String,
    ms: Option<u64>,
}

macro_rules! re {
    ($pattern:literal) => {{
        static R: OnceLock<Regex> = OnceLock::new();
        R.get_or_init(|| Regex::new($pattern).unwrap())
    }};
}

fn link(pasted: &str) -> Option<Link> {
    let spotify = re!(r"(?i)open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]+)").captures(pasted).or_else(|| re!(r"(?i)spotify:(playlist|album):([A-Za-z0-9]+)").captures(pasted));
    if let Some(c) = spotify {
        return Some(Link::Spotify(c[1].to_lowercase(), c[2].into()));
    }
    if !re!(r"(?i)youtube\.com|youtu\.be").is_match(pasted) {
        return None;
    }
    re!(r"[?&]list=([A-Za-z0-9_-]{10,})").captures(pasted).or_else(|| re!(r"/browse/VL([A-Za-z0-9_-]{10,})").captures(pasted)).map(|c| Link::YouTube(c[1].into()))
}

/// A name as it's compared: small letters, no accents, no brackets, no "feat." and what follows.
fn plain(name: &str, edition: bool) -> String {
    let s: String = name.to_lowercase().nfd().filter(|c| !unicode_normalization::char::is_combining_mark(*c)).collect();
    let s = re!(r"\([^)]*\)|\[[^\]]*]").replace_all(&s, " ");
    let s = if edition { s } else { re!(r"\s+-\s+.*$").replace(&s, " ").into_owned().into() };
    let s = re!(r"\b(feat|ft|featuring)\b\.?.*$").replace(&s, " ").into_owned();
    re!(r"[^\p{L}\p{N}]+").replace_all(&s, " ").trim().to_string()
}

/// How well [found] answers [wanted]; below 1 it isn't the song.
fn score(wanted: &Wanted, found: &Song) -> i32 {
    let (want, have) = (plain(&wanted.title, false), plain(&found.title, false));
    if want.is_empty() || have.is_empty() {
        return 0;
    }
    let title = if want == have { 3 } else if have.contains(&want) || want.contains(&have) { 2 } else { return 0 };
    let by = format!("{} {}", plain(&found.artists, true), plain(&found.title, true));
    let artist = if wanted.artist.split([',', '&']).map(|a| plain(a, true)).any(|a| !a.is_empty() && by.contains(&a)) { 2 } else { 0 };
    let length = match (wanted.ms, found.duration_ms) {
        (Some(a), Some(b)) => match a.abs_diff(b) {
            0..=3_000 => 2,
            3_001..=10_000 => 1,
            10_001..=30_000 => 0,
            _ => -2,
        },
        _ => 0,
    };
    // The name alone isn't enough: a thousand songs are called "Home".
    if artist == 0 && length < 1 {
        return 0;
    }
    // Never a live take or a cover that wasn't asked for.
    let variant = re!(r"(?i)\b(live|en vivo|en directo|cover|karaoke|remix|instrumental|sped up|slowed|acoustic|acústic[oa])\b");
    let other = if variant.is_match(&found.title) && !variant.is_match(&wanted.title) { -3 } else { 0 };
    (title + artist + length + other).max(1)
}

fn best(wanted: &Wanted, found: Vec<Song>) -> Option<Song> {
    // The first of the best: the catalogue's own order settles a tie.
    found.into_iter().map(|s| (score(wanted, &s), s)).filter(|x| x.0 > 0).fold(None, |b: Option<(i32, Song)>, x| if b.as_ref().is_some_and(|b| b.0 >= x.0) { b } else { Some(x) }).map(|x| x.1)
}

async fn look_for(yt: &YouTube, w: &Wanted) -> Option<Song> {
    let title = re!(r"\([^)]*\)|\[[^\]]*]|\s+-\s+.*$").replace_all(&w.title, " ");
    let query = format!("{} {}", title.trim(), w.artist.split(',').next().unwrap_or("").trim());
    // The recording itself before its video.
    match best(w, yt.search(&query).await.unwrap_or_default()) {
        Some(s) => Some(s),
        None => best(w, yt.search_videos(&query).await.unwrap_or_default()),
    }
}

pub async fn import(yt: &YouTube, pasted: &str, said: impl Fn(Progress)) -> Result<Imported, String> {
    match link(pasted).ok_or("Ese enlace no es una lista de YouTube ni de Spotify.")? {
        Link::YouTube(id) => {
            let p = browse::page(yt, &format!("VL{id}")).await.map_err(|_| "No se pudo abrir esa lista de YouTube. Comprueba que sea pública.")?;
            let (mut songs, mut next) = (p.songs, p.next);
            while let Some(n) = next.filter(|_| songs.len() < 2_000) {
                said((p.title.clone(), songs.len(), 0));
                let (more, after) = browse::more_songs(yt, &n).await?;
                if more.is_empty() {
                    break;
                }
                songs.extend(more);
                next = after;
            }
            if songs.is_empty() {
                return Err("Esa lista de YouTube está vacía o no se puede leer.".into());
            }
            Ok(Imported { title: p.title, songs, missing: Vec::new() })
        }
        Link::Spotify(kind, id) => {
            const CLOSED: &str = "No se pudo leer esa lista de Spotify. Comprueba que sea pública.";
            let http = reqwest::Client::builder().gzip(true).timeout(std::time::Duration::from_secs(30)).user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64)").build().map_err(|e| e.to_string())?;
            let html = http.get(format!("https://open.spotify.com/embed/{kind}/{id}")).send().await.and_then(|r| r.error_for_status()).map_err(|_| CLOSED)?.text().await.map_err(|_| CLOSED)?;
            let data = re!(r#"(?s)<script id="__NEXT_DATA__" type="application/json">(.*?)</script>"#).captures(&html).ok_or(CLOSED)?;
            let v: Value = serde_json::from_str(&data[1]).map_err(|_| CLOSED)?;
            let e = &v["props"]["pageProps"]["state"]["data"]["entity"];
            let title = e["name"].as_str().or(e["title"].as_str()).filter(|t| !t.is_empty()).unwrap_or("Lista de Spotify").to_string();
            let wanted: Vec<Wanted> = e["trackList"]
                .as_array()
                .into_iter()
                .flatten()
                .filter_map(|t| Some(Wanted { title: t["title"].as_str().filter(|t| !t.is_empty())?.into(), artist: t["subtitle"].as_str().unwrap_or("").replace('\u{a0}', " "), ms: t["duration"].as_u64().filter(|d| *d > 0) }))
                .collect();
            if wanted.is_empty() {
                return Err(CLOSED.into());
            }
            let (mut songs, mut missing) = (Vec::new(), Vec::new());
            // Four at a time, in the playlist's order.
            for (i, four) in wanted.chunks(4).enumerate() {
                said((title.clone(), i * 4, wanted.len()));
                let one = |k: usize| async move { match four.get(k) { Some(w) => look_for(yt, w).await, None => None } };
                let (a, b, c, d) = tokio::join!(one(0), one(1), one(2), one(3));
                for (w, found) in four.iter().zip([a, b, c, d]) {
                    match found {
                        Some(s) => songs.push(s),
                        None => missing.push(format!("{} · {}", w.title, w.artist)),
                    }
                }
            }
            Ok(Imported { title, songs, missing })
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn links() {
        assert_eq!(link("mira https://music.youtube.com/playlist?list=PLabcdefghijk&si=x"), Some(Link::YouTube("PLabcdefghijk".into())));
        assert_eq!(link("https://open.spotify.com/intl-es/playlist/37i9dQZF1?si=1"), Some(Link::Spotify("playlist".into(), "37i9dQZF1".into())));
        assert_eq!(link("https://example.com/?list=PLabcdefghijk"), None);
    }

    #[test]
    fn matches() {
        let song = |t: &str, a: &str, ms| Song { id: t.into(), title: t.into(), artists: a.into(), album: None, duration_ms: Some(ms), art: None, artist_id: None, album_id: None, explicit: false, quality: None, album_artist: None };
        let w = Wanted { title: "Tití Me Preguntó".into(), artist: "Bad Bunny".into(), ms: Some(243_000) };
        let got = best(&w, vec![song("Titi Me Pregunto (En Vivo)", "Bad Bunny", 243_000), song("Tití Me Preguntó", "Bad Bunny", 244_000), song("Otra", "Bad Bunny", 243_000)]).unwrap();
        assert_eq!(got.duration_ms, Some(244_000));
        assert!(best(&w, vec![song("Tití Me Preguntó", "Alguien", 100_000)]).is_none());
    }
}
