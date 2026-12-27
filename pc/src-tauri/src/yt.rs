//! YouTube Music, the way Shiny asks it: the music web client (`WEB_REMIX`) for the catalogue, and the
//! visionOS app for a song's audio (the one measured to serve without a PoToken). Nothing about the
//! listener goes with these requests: guest visitors, no cookies.

use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::sync::OnceLock;
use tokio::sync::Mutex;

const MUSIC: &str = "https://music.youtube.com";
const DESKTOP_UA: &str =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36";
/// Used only until the page says otherwise.
const FALLBACK_VERSION: &str = "1.20261031.09.00";
/// The "Songs" and "Videos" filters of the search page.
const SONGS: &str = "EgWKAQIIAWoKEAkQBRAKEAMQBA==";
const VIDEOS: &str = "EgWKAQIQAWoKEAkQChAFEAMQBA==";

const PLAYER_API: &str = "https://www.youtube.com/youtubei/v1";
const VISION_NAME: &str = "VISIONOS";
const VISION_ID: &str = "101";
const VISION_VERSION: &str = "1.02";
const VISION_UA: &str =
    "com.google.visionos.youtube/1.02(RealityDevice14,1; U; CPU visionOS 25_6_0 like Mac OS X; US)";

/// Bytes asked for at a time: googlevideo slows down open-ended downloads.
const CHUNK: u64 = 2 * 1024 * 1024;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Song {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub album: Option<String>,
    pub duration_ms: Option<u64>,
    pub art: Option<String>,
    /// The artist's and album's pages, when the listing names them.
    #[serde(default)]
    pub artist_id: Option<String>,
    #[serde(default)]
    pub album_id: Option<String>,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub explicit: bool,
    /// "Hi-Res" or "Lossless", for your own files whose codec keeps every bit.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quality: Option<String>,
    /// Your own file's album artist, when its tags name one: a file may credit only its guest
    /// ("JHAYCO") and the album to the star ("Bad Bunny"). Used to recognise it, never shown.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub album_artist: Option<String>,
}

#[derive(Clone)]
pub struct Video {
    pub url: String,
    pub length: u64,
    pub mime: String,
    pub width: u64,
    pub height: u64,
}

struct Page {
    version: String,
    visitor: Option<String>,
    region: String,
}

pub struct YouTube {
    http: reqwest::Client,
    page: Mutex<Option<Page>>,
    vision_visitor: Mutex<Option<String>>,
}

impl YouTube {
    pub fn new() -> Self {
        let http = reqwest::Client::builder()
            .gzip(true)
            .connect_timeout(std::time::Duration::from_secs(10))
            .timeout(std::time::Duration::from_secs(60))
            .build()
            .expect("cliente http");
        YouTube { http, page: Mutex::new(None), vision_visitor: Mutex::new(None) }
    }

    /// The music page's own client version, visitor and region, read once.
    async fn page(&self) -> (String, Option<String>, String) {
        let mut page = self.page.lock().await;
        if page.is_none() {
            let body = match self
                .http
                .get(format!("{MUSIC}/"))
                .header("User-Agent", DESKTOP_UA)
                .header("Accept-Language", "es")
                .send()
                .await
            {
                Ok(r) => r.text().await.unwrap_or_default(),
                Err(_) => String::new(),
            };
            static VERSION: OnceLock<Regex> = OnceLock::new();
            static VISITOR: OnceLock<Regex> = OnceLock::new();
            static REGION: OnceLock<Regex> = OnceLock::new();
            let version = VERSION
                .get_or_init(|| Regex::new(r#""INNERTUBE_CLIENT_VERSION"\s*:\s*"([0-9][0-9.]{4,40})""#).unwrap())
                .captures(&body)
                .map(|c| c[1].to_string());
            let visitor = VISITOR
                .get_or_init(|| Regex::new(r#""VISITOR_DATA"\s*:\s*"([A-Za-z0-9%_=\-]{8,2000})""#).unwrap())
                .captures(&body)
                .map(|c| c[1].to_string());
            let region = REGION
                .get_or_init(|| Regex::new(r#""GL"\s*:\s*"([A-Z]{2})""#).unwrap())
                .captures(&body)
                .map(|c| c[1].to_string());
            // A page that couldn't be read isn't kept: the next search asks again.
            if version.is_none() {
                return (FALLBACK_VERSION.into(), None, "US".into());
            }
            *page = Some(Page { version: version.unwrap(), visitor, region: region.unwrap_or_else(|| "US".into()) });
        }
        let p = page.as_ref().unwrap();
        (p.version.clone(), p.visitor.clone(), p.region.clone())
    }

    pub async fn search(&self, query: &str) -> Result<Vec<Song>, String> {
        self.search_with(query, SONGS).await
    }

    pub async fn search_videos(&self, query: &str) -> Result<Vec<Song>, String> {
        self.search_with(query, VIDEOS).await
    }

    async fn search_with(&self, query: &str, filter: &str) -> Result<Vec<Song>, String> {
        let json = self.music("search", json!({ "query": query, "params": filter })).await?;
        let mut songs = Vec::new();
        collect(&json, &mut songs);
        let mut seen = std::collections::HashSet::new();
        songs.retain(|s| seen.insert(s.id.clone()));
        Ok(songs)
    }

    /// One call to YouTube Music's own API (search, browse, next…), as its web page makes it.
    pub async fn music(&self, endpoint: &str, extra: Value) -> Result<Value, String> {
        let (version, visitor, region) = self.page().await;
        let mut client = json!({ "clientName": "WEB_REMIX", "clientVersion": version, "hl": "es", "gl": region });
        if let Some(v) = &visitor {
            client["visitorData"] = json!(v);
        }
        let mut body = json!({ "context": { "client": client, "user": {} } });
        if let Value::Object(more) = extra {
            for (k, v) in more {
                body[k] = v;
            }
        }
        let mut req = self
            .http
            .post(format!("{MUSIC}/youtubei/v1/{endpoint}?prettyPrint=false"))
            .header("Content-Type", "application/json")
            .header("User-Agent", DESKTOP_UA)
            .header("Origin", MUSIC)
            .header("X-Origin", MUSIC)
            .header("Referer", format!("{MUSIC}/"))
            .header("X-Youtube-Client-Name", "67")
            .header("X-Youtube-Client-Version", &version);
        if let Some(v) = &visitor {
            req = req.header("X-Goog-Visitor-Id", v);
        }
        let r = req.json(&body).send().await.map_err(|_| "Sin conexión".to_string())?;
        if !r.status().is_success() {
            if r.status().as_u16() == 400 {
                // The page may have moved to a newer version: read it again next time.
                *self.page.lock().await = None;
            }
            return Err(format!("YouTube Music respondió {}", r.status().as_u16()));
        }
        r.json().await.map_err(|_| "Respuesta ilegible".to_string())
    }

    async fn vision_visitor(&self) -> Option<String> {
        let mut v = self.vision_visitor.lock().await;
        if v.is_none() {
            let body = json!({ "context": { "client": vision_client(None) } });
            let r = self
                .http
                .post(format!("{PLAYER_API}/visitor_id?prettyPrint=false"))
                .header("Content-Type", "application/json")
                .header("User-Agent", VISION_UA)
                .header("X-Youtube-Client-Name", VISION_ID)
                .header("X-Youtube-Client-Version", VISION_VERSION)
                .json(&body)
                .send()
                .await
                .ok()?;
            let j: Value = r.json().await.ok()?;
            *v = j["responseContext"]["visitorData"].as_str().map(String::from);
        }
        v.clone()
    }

    /// A video's pictures alone: H.264 first (the graphics card decodes it), at most 1080 lines.
    /// Forgets the visitor, so the next request asks YouTube for a new one.
    pub async fn fresh_visitor(&self) {
        *self.vision_visitor.lock().await = None;
    }

    pub async fn video(&self, id: &str) -> Result<Video, String> {
        let j = self.player(id).await?;
        let mut formats: Vec<&Value> = j["streamingData"]["adaptiveFormats"].as_array().map(|a| a.iter().collect()).unwrap_or_default();
        formats.retain(|f| {
            let mime = f["mimeType"].as_str().unwrap_or("");
            f["url"].is_string()
                && f["contentLength"].is_string()
                && (mime.starts_with("video/mp4") && mime.contains("avc1") || mime.starts_with("video/webm") && mime.contains("vp9"))
                && f["height"].as_u64().is_some_and(|h| (1..=1080).contains(&h))
        });
        formats.sort_by_key(|f| {
            let mime = f["mimeType"].as_str().unwrap_or("");
            (
                std::cmp::Reverse(f["height"].as_u64().unwrap_or(0)),
                !mime.contains("avc1"),
                f["fps"].as_u64().unwrap_or(30) > 30,
            )
        });
        let f = formats.first().ok_or("Sin video")?;
        Ok(Video {
            url: f["url"].as_str().unwrap().to_string(),
            length: f["contentLength"].as_str().and_then(|s| s.parse().ok()).unwrap_or(0),
            mime: f["mimeType"].as_str().unwrap_or("video/mp4").split(';').next().unwrap_or("video/mp4").to_string(),
            width: f["width"].as_u64().unwrap_or(0),
            height: f["height"].as_u64().unwrap_or(0),
        })
    }

    /// The visionOS app's answer for [id], checked to be playable and to be that video.
    async fn player(&self, id: &str) -> Result<Value, String> {
        let visitor = self.vision_visitor().await;
        let body = json!({
            "context": { "client": vision_client(visitor.as_deref()), "user": { "lockedSafetyMode": false } },
            "videoId": id,
            "contentCheckOk": true,
            "racyCheckOk": true,
            "playbackContext": { "contentPlaybackContext": { "html5Preference": "HTML5_PREF_WANTS" } }
        });
        let mut req = self
            .http
            .post(format!("{PLAYER_API}/player?prettyPrint=false"))
            .header("Content-Type", "application/json")
            .header("User-Agent", VISION_UA)
            .header("X-Youtube-Client-Name", VISION_ID)
            .header("X-Youtube-Client-Version", VISION_VERSION);
        if let Some(v) = &visitor {
            req = req.header("X-Goog-Visitor-Id", v);
        }
        let r = req.json(&body).send().await.map_err(|_| "Sin conexión".to_string())?;
        if !r.status().is_success() {
            return Err(format!("YouTube respondió {}", r.status().as_u16()));
        }
        let j: Value = r.json().await.map_err(|_| "Respuesta ilegible".to_string())?;
        match j["playabilityStatus"]["status"].as_str() {
            Some("OK") => {}
            _ => {
                let why = j["playabilityStatus"]["reason"].as_str().unwrap_or("no disponible");
                return Err(format!("Esta canción no se puede reproducir ({why})"));
            }
        }
        if j["videoDetails"]["videoId"].as_str().is_some_and(|v| v != id) {
            return Err("YouTube dio otra canción".into());
        }
        Ok(j)
    }

    /// A song's whole audio (AAC in MP4) and its length in ms.
    pub async fn audio(&self, id: &str) -> Result<(Vec<u8>, u64), String> {
        match self.audio_once(id).await {
            // The visitor YouTube gave earlier has gone stale: a new one, and once more.
            Err(e) if e.contains("403") => {
                *self.vision_visitor.lock().await = None;
                self.audio_once(id).await
            }
            other => other,
        }
    }

    async fn audio_once(&self, id: &str) -> Result<(Vec<u8>, u64), String> {
        let j = self.player(id).await?;
        let length_ms = j["videoDetails"]["lengthSeconds"].as_str().and_then(|s| s.parse::<u64>().ok()).unwrap_or(0) * 1000;

        // AAC: the one the decoder here reads. Dynamic-range-compressed copies are left out.
        let mut formats: Vec<&Value> = j["streamingData"]["adaptiveFormats"]
            .as_array()
            .map(|a| a.iter().collect())
            .unwrap_or_default();
        formats.retain(|f| {
            f["mimeType"].as_str().is_some_and(|m| m.starts_with("audio/mp4"))
                && f["url"].is_string()
                && f["isDrc"].as_bool() != Some(true)
                && !f["xtags"].as_str().unwrap_or("").to_lowercase().contains("drc")
        });
        formats.sort_by_key(|f| std::cmp::Reverse(f["bitrate"].as_u64().unwrap_or(0)));
        let format = formats.first().ok_or("YouTube no dio audio para esta canción")?;
        let url = format["url"].as_str().unwrap();
        let length: Option<u64> = format["contentLength"].as_str().and_then(|s| s.parse().ok());

        let mut bytes = Vec::with_capacity(length.unwrap_or(0) as usize);
        match length {
            Some(total) => {
                let mut at = 0;
                while at < total {
                    let end = (at + CHUNK).min(total) - 1;
                    let part = self.range(url, &format!("{at}-{end}")).await?;
                    if part.is_empty() {
                        return Err("Se cortó la descarga".into());
                    }
                    at += part.len() as u64;
                    bytes.extend_from_slice(&part);
                }
            }
            None => bytes = self.range(url, "0-").await?,
        }
        Ok((bytes, length_ms))
    }

    pub async fn range(&self, url: &str, range: &str) -> Result<Vec<u8>, String> {
        let r = self
            .http
            .get(url)
            .header("User-Agent", VISION_UA)
            .header("Range", format!("bytes={range}"))
            .send()
            .await
            .map_err(|_| "Se perdió la conexión".to_string())?;
        if !r.status().is_success() {
            return Err(format!("El audio respondió {}", r.status().as_u16()));
        }
        r.bytes().await.map(|b| b.to_vec()).map_err(|_| "Se perdió la conexión".to_string())
    }
}

fn vision_client(visitor: Option<&str>) -> Value {
    let mut c = json!({
        "clientName": VISION_NAME,
        "clientVersion": VISION_VERSION,
        "deviceMake": "Apple",
        "deviceModel": "RealityDevice14,1",
        "osName": "visionOS",
        "osVersion": "25.6.0.23O471",
        "hl": "en",
        "gl": "US"
    });
    if let Some(v) = visitor {
        c["visitorData"] = json!(v);
    }
    c
}

/// Every song row in an answer, in the order shown.
fn collect(v: &Value, out: &mut Vec<Song>) {
    match v {
        Value::Object(map) => {
            if let Some(r) = map.get("musicResponsiveListItemRenderer") {
                if let Some(s) = song_of(r) {
                    out.push(s);
                }
            }
            for (k, child) in map {
                if k != "musicResponsiveListItemRenderer" {
                    collect(child, out);
                }
            }
        }
        Value::Array(a) => a.iter().for_each(|c| collect(c, out)),
        _ => {}
    }
}

pub fn text(v: &Value) -> String {
    v["runs"].as_array().map(|runs| runs.iter().filter_map(|r| r["text"].as_str()).collect()).unwrap_or_default()
}

pub fn clock_ms(s: &str) -> Option<u64> {
    let parts: Vec<&str> = s.trim().split(':').collect();
    if parts.len() < 2 || parts.len() > 3 || parts.iter().any(|p| p.is_empty() || !p.chars().all(|c| c.is_ascii_digit())) {
        return None;
    }
    Some(parts.iter().fold(0u64, |acc, p| acc * 60 + p.parse::<u64>().unwrap()) * 1000)
}

/// Whether a listing carries the "E" of explicit words.
pub fn explicit(r: &Value) -> bool {
    ["badges", "subtitleBadges"].iter().any(|k| {
        r[k].as_array().into_iter().flatten().any(|b| b["musicInlineBadgeRenderer"]["icon"]["iconType"] == "MUSIC_EXPLICIT_BADGE")
    })
}

pub fn song_of(r: &Value) -> Option<Song> {
    let id = r["playlistItemData"]["videoId"]
        .as_str()
        .or_else(|| {
            r["overlay"]["musicItemThumbnailOverlayRenderer"]["content"]["musicPlayButtonRenderer"]["playNavigationEndpoint"]
                ["watchEndpoint"]["videoId"]
                .as_str()
        })?
        .to_string();
    let cols = r["flexColumns"].as_array()?;
    let col = |i: usize| cols.get(i).map(|c| text(&c["musicResponsiveListItemFlexColumnRenderer"]["text"])).unwrap_or_default();
    let title = col(0);
    if title.is_empty() {
        return None;
    }
    let mut parts: Vec<String> = col(1).split(" • ").map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect();
    if parts.first().is_some_and(|p| ["Canción", "Song", "Video", "Vídeo", "Episodio", "Episode"].contains(&p.as_str())) {
        parts.remove(0);
    }
    let mut duration_ms = parts.last().and_then(|p| clock_ms(p));
    if duration_ms.is_some() {
        parts.pop();
    }
    if duration_ms.is_none() {
        duration_ms = clock_ms(&text(&r["fixedColumns"][0]["musicResponsiveListItemFixedColumnRenderer"]["text"]));
    }
    let art = r["thumbnail"]["musicThumbnailRenderer"]["thumbnail"]["thumbnails"]
        .as_array()
        .and_then(|t| t.last())
        .and_then(|t| t["url"].as_str())
        .map(|u| {
            static SIZE: OnceLock<Regex> = OnceLock::new();
            SIZE.get_or_init(|| Regex::new(r"=w\d+-h\d+").unwrap()).replace(u, "=w544-h544").into_owned()
        });
    // The pages linked from the song's line: its artist's and its album's.
    let (mut artist_id, mut album_id) = (None, None);
    for c in cols.iter().skip(1) {
        for run in c["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"].as_array().into_iter().flatten() {
            let b = &run["navigationEndpoint"]["browseEndpoint"];
            let Some(id) = b["browseId"].as_str() else { continue };
            match b["browseEndpointContextSupportedConfigs"]["browseEndpointContextMusicConfig"]["pageType"].as_str() {
                Some("MUSIC_PAGE_TYPE_ARTIST") if artist_id.is_none() => artist_id = Some(id.to_string()),
                Some("MUSIC_PAGE_TYPE_ALBUM") if album_id.is_none() => album_id = Some(id.to_string()),
                _ => {}
            }
        }
    }
    Some(Song {
        id,
        title,
        artists: parts.first().cloned().unwrap_or_default(),
        album: parts.get(1).cloned(),
        duration_ms,
        art,
        artist_id,
        album_id,
        explicit: explicit(r),
        quality: None,
        album_artist: None,
    })
}
