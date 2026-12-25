//! What Apple Music shows at the top of its pages: an artist's portrait, their own lettering and a short looping
//! film, and an album's or a song's cover in motion. Ported from Shiny (sources/apple/AppleArt.kt), which took the
//! two public requests and the proof from BitChord (kushagrasinghx/BitChord, GPL-3.0).
//!
//! None of it is an API Apple publishes, so every surprise is "no art", and YouTube Music's own picture is always
//! underneath. A name isn't an identity: an artist is believed only when their songs include one of the page's.

use serde::Serialize;
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::io::{Read, Seek, SeekFrom};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use unicode_normalization::UnicodeNormalization;

/// A found answer keeps for a month; "nothing" for a week, as a page can gain art.
const DAY: u64 = 24 * 60 * 60;
/// Films kept on disk, at most.
const FILMS: u64 = 400 * 1024 * 1024;
/// How many editions of an album are looked at for a film: each is a page of half a megabyte.
const EDITIONS: usize = 2;

#[derive(Serialize)]
pub struct ArtistArt {
    pub picture: Option<String>,
    pub logo: Option<String>,
    /// The lettering's width over its height.
    pub aspect: f64,
    pub film: Option<String>,
}

pub struct Art {
    http: reqwest::Client,
    dir: PathBuf,
    kept: Mutex<Map<String, Value>>,
    /// One film is fetched once, however many ask for it at the same time.
    fetching: Mutex<HashMap<String, Arc<tokio::sync::Mutex<()>>>>,
}

/// The network gave no answer: worth asking again, unlike "no art".
struct Silent;

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

/// Case, accents and punctuation aren't what makes two names different; a `$` is read as an S.
fn name_key(name: &str) -> String {
    name.to_lowercase().replace('$', "s").nfd().filter(|c| c.is_alphanumeric()).collect()
}

/// A release's title, whichever edition it is.
fn title_key(title: &str) -> String {
    let t = title.split(" (").next().unwrap_or(title);
    let t = t.split(" [").next().unwrap_or(t);
    let t = t.strip_suffix(" - Single").unwrap_or(t);
    name_key(t.strip_suffix(" - EP").unwrap_or(t))
}

fn first_credit(name: &str) -> &str {
    [", ", " & ", " feat", " Feat"].iter().filter_map(|s| name.find(s)).min().map_or(name, |i| &name[..i])
}

fn bare(url: &str) -> Option<String> {
    url.split('?').next().filter(|u| u.starts_with("https://music.apple.com/")).map(String::from)
}

/// The first object anywhere in [v] with the key [key]: on these pages, the page's header.
fn holding<'a>(v: &'a Value, key: &str) -> Option<&'a Value> {
    match v {
        Value::Object(m) if m.contains_key(key) => Some(v),
        Value::Object(m) => m.values().find_map(|c| holding(c, key)),
        Value::Array(a) => a.iter().find_map(|c| holding(c, key)),
        _ => None,
    }
}

/// The data Apple's public page is built from.
fn page_data(html: &str) -> Option<Value> {
    let at = html.find("id=\"serialized-server-data\"")?;
    let start = at + html[at..].find('>')? + 1;
    let end = start + html[start..].find("</script>")?;
    serde_json::from_str(&html[start..end]).ok()
}

fn picture(art: &Value, width: u64, format: &str) -> Option<(String, f64)> {
    let d = &art["dictionary"];
    let (w, h) = (d["width"].as_u64().filter(|w| *w > 0)?, d["height"].as_u64().filter(|h| *h > 0)?);
    let wide = width.min(w);
    let url = d["url"].as_str().filter(|u| u.starts_with("https://") && u.contains("{w}"))?;
    let url = url.replace("{w}", &wide.to_string()).replace("{h}", &(wide * h / w).to_string()).replace("{c}", "bb").replace("{f}", format);
    Some((url, w as f64 / h as f64))
}

fn motion(header: &Value, block: &str, name: &str) -> Option<String> {
    header[block]["dictionary"][name]["video"].as_str().filter(|u| allowed(u)).map(String::from)
}

/// Films come from Apple's own server and nowhere else.
pub fn allowed(url: &str) -> bool {
    url.starts_with("https://mvod.itunes.apple.com/") && url.ends_with(".m3u8")
}

fn artist_of(html: &str) -> Option<Value> {
    let data = page_data(html)?;
    let h = holding(&data, "artistLogo")?;
    let portrait = picture(&h["artwork"], 1600, "jpg").or_else(|| picture(&h["colorBackdropArtwork"], 1600, "jpg"))?;
    let logo = picture(&h["artistLogo"], 1000, "png");
    // The head is a wide band: the wide film first, then the square one, cropped.
    let film = motion(h, "wideVideoArtwork", "motionArtistWide16x9").or_else(|| motion(h, "videoArtwork", "motionArtistSquare1x1"));
    Some(json!({ "picture": portrait.0, "aspect": logo.as_ref().map_or(1.0, |l| l.1), "logo": logo.map(|l| l.0), "film": film }))
}

/// The cover itself in motion; the tall film only if there's no square one and [tall] will do.
fn cover_of(html: &str, tall: bool) -> Option<String> {
    let data = page_data(html)?;
    let h = holding(&data, "videoArtwork")?;
    motion(h, "videoArtwork", "motionDetailSquare").or_else(|| motion(h, "tallVideoArtwork", "motionDetailTall").filter(|_| tall))
}

fn text(v: &Value, key: &str) -> String {
    v[key].as_str().unwrap_or("").to_string()
}

impl Art {
    pub fn new(dir: PathBuf) -> Self {
        let http = reqwest::Client::builder()
            .gzip(true)
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36")
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(60))
            .build()
            .expect("cliente http");
        let kept = std::fs::read(dir.join("art.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        Art { http, dir, kept: Mutex::new(kept), fetching: Mutex::default() }
    }

    fn known(&self, key: &str) -> Option<Value> {
        let kept = self.kept.lock().unwrap();
        let k = kept.get(key)?;
        let days = if k["found"].is_null() { 7 } else { 30 };
        (now().saturating_sub(k["at"].as_u64()?) < days * DAY).then(|| k["found"].clone())
    }

    fn keep(&self, key: &str, found: &Value) {
        let mut kept = self.kept.lock().unwrap();
        let old = now().saturating_sub(30 * DAY);
        kept.retain(|_, v| v["at"].as_u64().unwrap_or(0) > old);
        kept.insert(key.into(), json!({ "at": now(), "found": found }));
        // Written beside and then named, so a write cut short loses nothing.
        let part = self.dir.join("art.part");
        if serde_json::to_vec(&*kept).is_ok_and(|b| std::fs::write(&part, b).is_ok()) {
            let _ = std::fs::rename(part, self.dir.join("art.json"));
        }
    }

    async fn get(&self, url: &str) -> Result<String, Silent> {
        let r = self.http.get(url).send().await.and_then(|r| r.error_for_status()).map_err(|_| Silent)?;
        r.text().await.map_err(|_| Silent)
    }

    async fn rows(&self, path: &str, query: &[(&str, &str)]) -> Result<Vec<Value>, Silent> {
        let r = self.http.get(format!("https://itunes.apple.com/{path}")).query(query).send().await.and_then(|r| r.error_for_status()).map_err(|_| Silent)?;
        let v: Value = r.json().await.map_err(|_| Silent)?;
        Ok(v["results"].as_array().cloned().unwrap_or_default())
    }

    /// The kind of music [name] makes, as Apple Music files them (as the phone asks it); "Music" says nothing.
    pub async fn genre(&self, name: &str) -> Option<String> {
        let key = name_key(name);
        if key.is_empty() {
            return None;
        }
        let k = format!("genre:{key}");
        if let Some(found) = self.known(&k) {
            return found.as_str().map(String::from);
        }
        let rows = self.rows("search", &[("term", name), ("entity", "musicArtist"), ("limit", "5")]).await.ok()?;
        let found = rows.iter().find(|r| r["artistName"].as_str().map(name_key).as_deref() == Some(key.as_str()))
            .and_then(|r| r["primaryGenreName"].as_str()).filter(|g| !g.is_empty() && !g.eq_ignore_ascii_case("Music")).map(String::from);
        self.keep(&k, &found.clone().map(Value::from).unwrap_or(Value::Null));
        found
    }

    /// The art of the artist [id] called [name]; [titles] are their songs and releases, the proof it's them.
    pub async fn artist(&self, id: &str, name: &str, titles: &[String]) -> Option<ArtistArt> {
        let key = format!("artist:{id}");
        let found = match self.known(&key) {
            Some(v) => v,
            None => {
                let v = self.look_for_artist(name, titles).await.ok()?.unwrap_or(Value::Null);
                self.keep(&key, &v);
                v
            }
        };
        let own = |k: &str| found[k].as_str().map(String::from);
        (!found.is_null()).then(|| ArtistArt { picture: own("picture"), logo: own("logo"), aspect: found["aspect"].as_f64().unwrap_or(1.0), film: own("film") })
    }

    async fn look_for_artist(&self, name: &str, titles: &[String]) -> Result<Option<Value>, Silent> {
        let who = name_key(name);
        // Too short a title ("War", "Intro") proves nothing.
        let proof: HashSet<String> = titles.iter().map(|t| title_key(t)).filter(|t| t.chars().count() >= 4).collect();
        if who.is_empty() || proof.is_empty() {
            return Ok(None);
        }
        // Every one of that name is checked: the one ranked highest is often the wrong one of two.
        for r in self.rows("search", &[("term", name), ("entity", "musicArtist"), ("limit", "8")]).await? {
            let Some(id) = r["artistId"].as_u64().filter(|_| name_key(&text(&r, "artistName")) == who) else { continue };
            let songs = self.rows("lookup", &[("id", &id.to_string()), ("entity", "song"), ("limit", "200")]).await?;
            if songs.iter().any(|s| proof.contains(&title_key(&text(s, "trackName"))) || proof.contains(&title_key(&text(s, "collectionName")))) {
                let page = bare(&text(&r, "artistLinkUrl")).unwrap_or_else(|| format!("https://music.apple.com/us/artist/{id}"));
                return Ok(artist_of(&self.get(&page).await?));
            }
        }
        Ok(None)
    }

    /// The film of an album's cover.
    pub async fn album(&self, id: &str, title: &str, artist: &str) -> Option<String> {
        self.cover(format!("album:{id}"), "album", "collectionName", title, artist, Some(title)).await
    }

    /// The film of a song's cover: its album's.
    pub async fn song(&self, id: &str, title: &str, artist: &str, album: Option<&str>) -> Option<String> {
        self.cover(format!("song:{id}"), "song", "trackName", title, artist, album).await
    }

    async fn cover(&self, key: String, kind: &str, named: &str, title: &str, artist: &str, album: Option<&str>) -> Option<String> {
        if let Some(v) = self.known(&key) {
            return v.as_str().map(String::from);
        }
        let found = self.look_for_cover(kind, named, title, artist, album).await.ok()?;
        self.keep(&key, &json!(found));
        found
    }

    async fn look_for_cover(&self, kind: &str, named: &str, title: &str, artist: &str, album: Option<&str>) -> Result<Option<String>, Silent> {
        let artist = first_credit(artist);
        let (who, what) = (name_key(artist), title_key(title));
        if who.is_empty() || what.is_empty() {
            return Ok(None);
        }
        let mut same: Vec<Value> = self
            .rows("search", &[("term", &format!("{artist} {title}")), ("entity", kind), ("limit", "15")])
            .await?
            .into_iter()
            .filter(|r| {
                let credit = text(r, "artistName");
                (name_key(&credit) == who || name_key(first_credit(&credit)) == who) && title_key(&text(r, named)) == what
            })
            .collect();
        let wanted = album.map(title_key);
        same.sort_by_key(|r| Some(title_key(&text(r, "collectionName"))) != wanted);
        let mut seen = HashSet::new();
        same.retain(|r| seen.insert(r["collectionId"].as_u64()));
        for edition in same.iter().take(EDITIONS) {
            let Some(page) = bare(&text(edition, "collectionViewUrl")) else { continue };
            if let Some(film) = cover_of(&self.get(&page).await?, kind == "song") {
                return Ok(Some(film));
            }
        }
        Ok(None)
    }

    /// The film at [url] as one file on disk, fetched the first time.
    async fn film(&self, url: &str, widest: u32) -> Option<PathBuf> {
        let films = self.dir.join("films");
        let name = {
            use std::hash::{Hash, Hasher};
            let mut h = std::collections::hash_map::DefaultHasher::new();
            (url, widest).hash(&mut h);
            format!("{:016x}.mp4", h.finish())
        };
        let path = films.join(&name);
        let gate = self.fetching.lock().unwrap().entry(name.clone()).or_default().clone();
        let _alone = gate.lock().await;
        if path.is_file() {
            return Some(path);
        }
        let file = one_file(&self.get(url).await.ok()?, url, widest)?;
        let list = self.get(&file).await.ok()?;
        // Every piece of these films is a part of one file: its name is in the list.
        let mp4 = list.lines().find(|l| !l.starts_with('#') && l.trim().ends_with(".mp4"))?;
        let mp4 = reqwest::Url::parse(&file).ok()?.join(mp4.trim()).ok()?;
        if mp4.host_str() != Some("mvod.itunes.apple.com") {
            return None;
        }
        let bytes = self.http.get(mp4).send().await.ok()?.error_for_status().ok()?.bytes().await.ok()?;
        std::fs::create_dir_all(&films).ok()?;
        let part = films.join(format!("{name}.part"));
        std::fs::write(&part, &bytes).ok()?;
        std::fs::rename(&part, &path).ok()?;
        trim(&films, &path);
        Some(path)
    }

    /// Part of a film: the bytes from [from], at most [most] of them, and the whole length.
    pub async fn film_part(&self, url: &str, widest: u32, from: u64, to: Option<u64>, most: u64) -> Option<(Vec<u8>, u64)> {
        let path = self.film(url, widest).await?;
        let mut f = std::fs::File::open(path).ok()?;
        let length = f.metadata().ok()?.len();
        if from >= length {
            return Some((Vec::new(), length));
        }
        let end = to.unwrap_or(u64::MAX).min(from + most - 1).min(length - 1);
        f.seek(SeekFrom::Start(from)).ok()?;
        let mut out = Vec::with_capacity((end - from + 1) as usize);
        f.take(end - from + 1).read_to_end(&mut out).ok()?;
        Some((out, length))
    }
}

/// The sharpest H.264 version no wider than [widest], the lightest of those of its size.
fn one_file(master: &str, base: &str, widest: u32) -> Option<String> {
    let lines: Vec<&str> = master.lines().collect();
    let number = |l: &str, key: &str| l.split(key).nth(1)?.split(|c: char| !c.is_ascii_digit()).next()?.parse::<u32>().ok();
    let mut found: Vec<(u32, u32, &str)> = lines
        .windows(2)
        .filter(|w| w[0].starts_with("#EXT-X-STREAM-INF") && w[0].contains("avc1"))
        .filter_map(|w| Some((number(w[0], "RESOLUTION=")?, number(w[0], ":BANDWIDTH=").or_else(|| number(w[0], ",BANDWIDTH="))?, w[1])))
        .collect();
    found.sort_by_key(|(w, b, _)| (*w > widest, if *w > widest { *w } else { u32::MAX - *w }, *b));
    reqwest::Url::parse(base).ok()?.join(found.first()?.2.trim()).ok().map(String::from)
}

/// Lets the oldest films go once they take too much room, never [new].
fn trim(films: &std::path::Path, new: &std::path::Path) {
    let Ok(dir) = std::fs::read_dir(films) else { return };
    let mut all: Vec<_> = dir.flatten().filter_map(|e| { let m = e.metadata().ok()?; Some((m.modified().ok()?, m.len(), e.path())) }).collect();
    all.sort();
    let mut total: u64 = all.iter().map(|f| f.1).sum();
    for (_, size, path) in all {
        if total <= FILMS {
            break;
        }
        if path != new && std::fs::remove_file(&path).is_ok() {
            total -= size;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_and_titles() {
        assert_eq!(name_key("KR$NA"), "krsna");
        assert_eq!(name_key("Beyoncé "), "beyonce");
        assert_eq!(title_key("Un Verano Sin Ti (Deluxe) - EP"), "unveranosinti");
        assert_eq!(first_credit("Hades66 & Dei V, Omar"), "Hades66");
        assert!(!allowed("https://evil.example/mvod.itunes.apple.com/x.m3u8"));
    }

    #[test]
    fn the_version_chosen() {
        let m = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900,CODECS=\"avc1.64\",RESOLUTION=1920x1080\na.m3u8\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=1,BANDWIDTH=700,CODECS=\"avc1.64\",RESOLUTION=1280x720\nb.m3u8\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=1,BANDWIDTH=500,CODECS=\"avc1.64\",RESOLUTION=1280x720\nc.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=300,CODECS=\"hvc1.2\",RESOLUTION=1280x720\nd.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=300,CODECS=\"avc1.64\",RESOLUTION=640x360\ne.m3u8\n";
        assert_eq!(one_file(m, "https://x.com/1/m.m3u8", 1280).unwrap(), "https://x.com/1/c.m3u8");
        assert_eq!(one_file(m, "https://x.com/1/m.m3u8", 500).unwrap(), "https://x.com/1/e.m3u8");
    }

    /// Against Apple itself: `cargo test art -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn the_real_thing() {
        let dir = std::env::temp_dir().join(format!("shiny-art-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let a = Art::new(dir.clone());
        tauri::async_runtime::block_on(async {
            let h = a.artist("x", "Hades66", &["DARE U TO".into(), "Emociones".into(), "Mami Dime".into(), "Booker T".into()]).await;
            println!("artist {}", serde_json::to_string(&h).unwrap());
            println!("album {:?}", a.album("y", "Un Verano Sin Ti", "Bad Bunny").await);
            println!("song {:?}", a.song("z", "Tití Me Preguntó", "Bad Bunny", Some("Un Verano Sin Ti")).await);
            if let Some(f) = h.and_then(|h| h.film) {
                let (part, length) = a.film_part(&f, 1280, 0, None, 1000).await.unwrap();
                println!("film {} of {length} {:?}", part.len(), String::from_utf8_lossy(&part[4..8]));
                std::fs::copy(a.film(&f, 1280).await.unwrap(), std::env::temp_dir().join("shiny-film.mp4")).unwrap();
            }
        });
        std::fs::remove_dir_all(dir).unwrap();
    }
}
