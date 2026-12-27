//! YouTube Music's pages: the home page's shelves, an artist, an album or a playlist, and searches for
//! artists, albums and playlists. Read from the same answers its web page gets.

use crate::yt::{song_of, text, Song, YouTube};
use regex::Regex;
use serde::Serialize;
use serde_json::{json, Value};
use std::sync::OnceLock;

/// Something on a shelf: a song or video to play, or a page to open.
#[derive(Serialize, Clone)]
pub struct Item {
    /// song, video, album, playlist or artist.
    pub kind: String,
    /// The video's id, or the page's browse id.
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub art: Option<String>,
    pub song: Option<Song>,
}

#[derive(Serialize)]
pub struct Shelf {
    pub title: String,
    /// Shown as a list of songs rather than a row of covers.
    pub list: bool,
    pub items: Vec<Item>,
    /// The page with all of it: its id and what goes with it.
    pub more: Option<Door>,
}

/// A page of shelves to ask for: its browse id and parameters.
#[derive(Serialize, serde::Deserialize, Clone)]
pub struct Door {
    pub id: String,
    pub params: Option<String>,
}

/// The front page, or part of it: its filters (only with the first), some shelves, and what asks for the next.
#[derive(Serialize)]
pub struct Feed {
    pub title: String,
    pub filters: Vec<(String, Door)>,
    pub shelves: Vec<Shelf>,
    pub next: Option<String>,
}

/// An artist, album or playlist page.
#[derive(Serialize)]
pub struct Page {
    pub kind: String,
    pub title: String,
    pub subtitle: String,
    pub detail: String,
    pub art: Option<String>,
    /// The artist of an album, to open their page.
    pub by: Option<String>,
    /// An album's or playlist's songs.
    pub songs: Vec<Song>,
    /// What asks for the songs after these.
    pub next: Option<String>,
    pub shelves: Vec<Shelf>,
}

/// Search filters, as YouTube Music's own chips send them.
const ARTISTS: &str = "EgWKAQIgAWoSEAUQCRADEAQQEBAKEA4QFRAR";
const ALBUMS: &str = "EgWKAQIYAWoSEAUQCRADEAQQEBAKEA4QFRAR";
const PLAYLISTS: &str = "EgeKAQQoADgBahIQBRAJEAMQBBAQEAoQDhAVEBE%3D";

fn sized(url: &str, size: u32) -> String {
    static SIZE: OnceLock<Regex> = OnceLock::new();
    SIZE.get_or_init(|| Regex::new(r"=w\d+-h\d+[^/]*$").unwrap()).replace(url, format!("=w{size}-h{size}-l90-rj").as_str()).into_owned()
}

fn picture(thumb: &Value, size: u32) -> Option<String> {
    let list = thumb["musicThumbnailRenderer"]["thumbnail"]["thumbnails"]
        .as_array()
        .or_else(|| thumb["croppedSquareThumbnailRenderer"]["thumbnail"]["thumbnails"].as_array())?;
    let url = list.last()?["url"].as_str()?;
    Some(if size > 0 { sized(url, size) } else { url.to_string() })
}

/// The page a press opens: its browse id and kind.
fn browse_of(nav: &Value) -> Option<(String, String)> {
    let b = &nav["browseEndpoint"];
    let id = b["browseId"].as_str()?.to_string();
    let kind = match b["browseEndpointContextSupportedConfigs"]["browseEndpointContextMusicConfig"]["pageType"].as_str().unwrap_or("") {
        "MUSIC_PAGE_TYPE_ARTIST" | "MUSIC_PAGE_TYPE_USER_CHANNEL" => "artist",
        "MUSIC_PAGE_TYPE_ALBUM" | "MUSIC_PAGE_TYPE_AUDIOBOOK" => "album",
        "MUSIC_PAGE_TYPE_PLAYLIST" => "playlist",
        _ => return None,
    };
    Some((id, kind.into()))
}

fn split(line: &str) -> Vec<String> {
    line.split(" • ").map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect()
}

/// A square card: an album, playlist, artist, or a song or video to play.
fn card(r: &Value) -> Option<Item> {
    let title = text(&r["title"]);
    let subtitle = text(&r["subtitle"]);
    let art = picture(&r["thumbnailRenderer"], 544);
    let nav = &r["navigationEndpoint"];
    if let Some(id) = nav["watchEndpoint"]["videoId"].as_str() {
        let video = nav["watchEndpoint"]["watchEndpointMusicSupportedConfigs"]["watchEndpointMusicConfig"]["musicVideoType"].as_str() != Some("MUSIC_VIDEO_TYPE_ATV");
        let mut parts = split(&subtitle);
        if parts.first().is_some_and(|p| ["Canción", "Video", "Vídeo", "Song"].contains(&p.as_str())) {
            parts.remove(0);
        }
        let artist_id = r["subtitle"]["runs"].as_array().and_then(|runs| runs.iter().find_map(|run| browse_of(&run["navigationEndpoint"]).filter(|(_, k)| k == "artist").map(|(id, _)| id)));
        let song = Song { id: id.into(), title: title.clone(), artists: parts.first().cloned().unwrap_or_default(), album: None, duration_ms: None, art: art.clone(), artist_id, album_id: None, explicit: crate::yt::explicit(r), quality: None, album_artist: None };
        return Some(Item { kind: if video { "video" } else { "song" }.into(), id: id.into(), title, subtitle, art, song: Some(song) });
    }
    let (id, kind) = browse_of(nav)?;
    Some(Item { kind, id, title, subtitle, art, song: None })
}

/// A row of a list: a song, or a page (as search results for artists and albums are).
fn line(r: &Value) -> Option<Item> {
    if let Some((id, kind)) = browse_of(&r["navigationEndpoint"]) {
        let cols = r["flexColumns"].as_array()?;
        let col = |i: usize| cols.get(i).map(|c| text(&c["musicResponsiveListItemFlexColumnRenderer"]["text"])).unwrap_or_default();
        let mut parts = split(&col(1));
        if parts.first().is_some_and(|p| ["Artista", "Álbum", "Sencillo", "EP", "Lista de reproducción", "Perfil"].contains(&p.as_str())) && parts.len() > 1 && kind != "album" {
            parts.remove(0);
        }
        return Some(Item { kind, id, title: col(0), subtitle: parts.join(" • "), art: picture(&r["thumbnail"], 544), song: None });
    }
    let song = song_of(r)?;
    Some(Item { kind: "song".into(), id: song.id.clone(), title: song.title.clone(), subtitle: song.artists.clone(), art: song.art.clone(), song: Some(song) })
}

/// Every shelf in [v], in the page's order.
fn shelves(v: &Value, out: &mut Vec<Shelf>) {
    match v {
        Value::Object(map) => {
            if let Some(s) = map.get("musicCarouselShelfRenderer") {
                let title = text(&s["header"]["musicCarouselShelfBasicHeaderRenderer"]["title"]);
                let mut list = false;
                let items: Vec<Item> = s["contents"]
                    .as_array()
                    .map(|a| {
                        a.iter()
                            .filter_map(|c| {
                                if let Some(r) = c.get("musicTwoRowItemRenderer") {
                                    card(r)
                                } else {
                                    list = true;
                                    c.get("musicResponsiveListItemRenderer").and_then(line)
                                }
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                if !items.is_empty() {
                    let more = door(&s["header"]["musicCarouselShelfBasicHeaderRenderer"]["moreContentButton"]["buttonRenderer"]["navigationEndpoint"]);
                    out.push(Shelf { title, list, items, more });
                }
                return;
            }
            for key in ["musicShelfRenderer", "musicPlaylistShelfRenderer"] {
                if let Some(s) = map.get(key) {
                    let items: Vec<Item> = s["contents"]
                        .as_array()
                        .map(|a| a.iter().filter_map(|c| c.get("musicResponsiveListItemRenderer").and_then(line)).collect())
                        .unwrap_or_default();
                    if !items.is_empty() {
                        out.push(Shelf { title: text(&s["title"]), list: true, items, more: None });
                    }
                    return;
                }
            }
            if let Some(s) = map.get("gridRenderer") {
                let items: Vec<Item> = s["items"].as_array().map(|a| a.iter().filter_map(|c| c.get("musicTwoRowItemRenderer").and_then(card)).collect()).unwrap_or_default();
                if !items.is_empty() {
                    out.push(Shelf { title: text(&s["header"]["gridHeaderRenderer"]["title"]), list: false, items, more: None });
                }
                return;
            }
            for child in map.values() {
                shelves(child, out);
            }
        }
        Value::Array(a) => a.iter().for_each(|c| shelves(c, out)),
        _ => {}
    }
}

fn door(nav: &Value) -> Option<Door> {
    let b = &nav["browseEndpoint"];
    Some(Door { id: b["browseId"].as_str()?.into(), params: b["params"].as_str().map(String::from) })
}

/// The first value found under [key] anywhere in [v].
fn find<'a>(v: &'a Value, key: &str) -> Option<&'a Value> {
    match v {
        Value::Object(map) => map.get(key).or_else(|| map.values().find_map(|c| find(c, key))),
        Value::Array(a) => a.iter().find_map(|c| find(c, key)),
        _ => None,
    }
}

fn next_page(v: &Value) -> Option<String> {
    find(v, "nextContinuationData").and_then(|n| n["continuation"].as_str()).map(String::from)
}

/// The front page; with [door], one of its filters or any page of shelves; with [next], what follows.
pub async fn feed(yt: &YouTube, door: Option<Door>, next: Option<String>) -> Result<Feed, String> {
    let ask = match (next, door) {
        (Some(t), _) => json!({ "continuation": t }),
        (_, Some(Door { id, params: Some(p) })) => json!({ "browseId": id, "params": p }),
        (_, Some(Door { id, .. })) => json!({ "browseId": id }),
        _ => json!({ "browseId": "FEmusic_home" }),
    };
    let v = yt.music("browse", ask).await?;
    let mut out = Vec::new();
    shelves(&v, &mut out);
    let filters = find(&v, "chipCloudRenderer")
        .and_then(|c| c["chips"].as_array())
        .into_iter()
        .flatten()
        .filter_map(|c| {
            let c = &c["chipCloudChipRenderer"];
            Some((text(&c["text"]), self::door(&c["navigationEndpoint"])?))
        })
        .collect();
    let title = v["header"].as_object().and_then(|h| h.values().next()).map(|h| text(&h["title"])).unwrap_or_default();
    Ok(Feed { title, filters, shelves: out, next: next_page(&v) })
}

pub async fn page(yt: &YouTube, id: &str) -> Result<Page, String> {
    let v = yt.music("browse", json!({ "browseId": id })).await?;
    let mut all = Vec::new();
    shelves(&v, &mut all);
    if let Some(h) = v["header"].get("musicImmersiveHeaderRenderer").or_else(|| v["header"].get("musicVisualHeaderRenderer")) {
        return Ok(Page {
            kind: "artist".into(),
            title: text(&h["title"]),
            subtitle: text(&h["monthlyListenerCount"]),
            detail: text(&h["description"]),
            art: picture(&h["thumbnail"], 0),
            by: None,
            songs: Vec::new(),
            next: None,
            shelves: all,
        });
    }
    let h = find(&v, "musicResponsiveHeaderRenderer").or_else(|| find(&v, "musicDetailHeaderRenderer")).ok_or("Página sin encabezado")?;
    let art = picture(&h["thumbnail"], 544);
    // The songs are the first list; what follows are other albums and suggestions.
    let mut songs = Vec::new();
    if let Some(i) = all.iter().position(|s| s.list) {
        let shelf = all.remove(i);
        songs = shelf
            .items
            .into_iter()
            .filter_map(|it| it.song)
            .map(|mut s| {
                if s.art.is_none() {
                    s.art = art.clone();
                }
                s
            })
            .collect();
    }
    let by_line = text(&h["straplineTextOne"]);
    let by = h["straplineTextOne"]["runs"].as_array().and_then(|r| r.iter().find_map(|run| browse_of(&run["navigationEndpoint"]).map(|(id, _)| id)));
    let album = id.starts_with("MPRE");
    if album {
        for s in &mut songs {
            if s.artists.is_empty() {
                s.artists = by_line.clone();
            }
            s.album = Some(text(&h["title"]));
            s.album_id = Some(id.to_string());
            if s.artist_id.is_none() {
                s.artist_id = by.clone();
            }
        }
    }
    let total: u64 = songs.iter().filter_map(|s| s.duration_ms).sum();
    let mut detail = text(&h["secondSubtitle"]);
    if detail.is_empty() && total > 0 {
        detail = format!("{} canciones · {} min", songs.len(), total / 60_000);
    }
    Ok(Page {
        kind: if album { "album" } else { "playlist" }.into(),
        title: text(&h["title"]),
        subtitle: [by_line, text(&h["subtitle"])].into_iter().filter(|s| !s.is_empty()).collect::<Vec<_>>().join(" · "),
        detail,
        art,
        by,
        songs,
        next: more_songs_key(&v),
        shelves: all,
    })
}

/// The key to a playlist's next songs, in the shelf that holds them.
fn more_songs_key(v: &Value) -> Option<String> {
    let shelf = find(v, "musicPlaylistShelfRenderer").or_else(|| find(v, "musicPlaylistShelfContinuation"));
    let rows = shelf.map(|s| &s["contents"]).or_else(|| find(v, "continuationItems"))?;
    let last = rows.as_array()?.last()?;
    find(last, "continuationCommand")
        .and_then(|c| c["token"].as_str())
        .map(String::from)
        .or_else(|| shelf.and_then(next_page))
}

/// The songs after those already seen, and the key to the next.
pub async fn more_songs(yt: &YouTube, next: &str) -> Result<(Vec<Song>, Option<String>), String> {
    let v = yt.music("browse", json!({ "continuation": next })).await?;
    let rows = find(&v, "continuationItems").or_else(|| find(&v, "musicPlaylistShelfContinuation").map(|s| &s["contents"]));
    let songs = rows
        .and_then(|r| r.as_array())
        .map(|a| a.iter().filter_map(|c| c.get("musicResponsiveListItemRenderer").and_then(song_of)).collect())
        .unwrap_or_default();
    Ok((songs, more_songs_key(&v)))
}

/// What YouTube Music plays after a song: its radio.
pub async fn radio(yt: &YouTube, id: &str) -> Result<Vec<Item>, String> {
    let v = yt.music("next", json!({ "videoId": id, "playlistId": format!("RDAMVM{id}"), "isAudioOnly": true })).await?;
    let rows = find(&v, "playlistPanelRenderer").and_then(|p| p["contents"].as_array()).ok_or("Sin canciones parecidas")?;
    Ok(rows.iter().filter_map(queued).collect())
}

fn queued(row: &Value) -> Option<Item> {
    // A song that also has a video comes wrapped with it.
    let r = row.get("playlistPanelVideoRenderer").or_else(|| row["playlistPanelVideoWrapperRenderer"]["primaryRenderer"].get("playlistPanelVideoRenderer"))?;
    let id = r["videoId"].as_str()?.to_string();
    let title = text(&r["title"]);
    let song = r["navigationEndpoint"]["watchEndpoint"]["watchEndpointMusicSupportedConfigs"]["watchEndpointMusicConfig"]["musicVideoType"].as_str() == Some("MUSIC_VIDEO_TYPE_ATV");
    let line = &r["longBylineText"];
    let page = |kind: &str| line["runs"].as_array()?.iter().find_map(|run| browse_of(&run["navigationEndpoint"]).filter(|(_, k)| k == kind).map(|(id, _)| id));
    let (artist_id, album_id) = (page("artist"), page("album"));
    let parts = split(&text(line));
    let art = r["thumbnail"]["thumbnails"].as_array().and_then(|t| t.last()).and_then(|t| t["url"].as_str()).map(|u| sized(u, 544));
    let s = Song {
        id: id.clone(),
        title: title.clone(),
        artists: parts.first().cloned()?,
        album: album_id.as_ref().and_then(|_| parts.get(1).cloned()),
        duration_ms: crate::yt::clock_ms(&text(&r["lengthText"])),
        art: art.clone(),
        artist_id,
        album_id,
        explicit: crate::yt::explicit(r),
        quality: None,
        album_artist: None,
    };
    Some(Item { kind: if song { "song" } else { "video" }.into(), id, title, subtitle: s.artists.clone(), art, song: Some(s) })
}

/// Artists, albums or playlists for [query].
pub async fn find_kind(yt: &YouTube, query: &str, kind: &str) -> Result<Vec<Item>, String> {
    let params = match kind {
        "artist" => ARTISTS,
        "album" => ALBUMS,
        _ => PLAYLISTS,
    };
    let v = yt.music("search", json!({ "query": query, "params": params })).await?;
    let mut all = Vec::new();
    shelves(&v, &mut all);
    let mut seen = std::collections::HashSet::new();
    Ok(all.into_iter().flat_map(|s| s.items).filter(|i| i.song.is_none() && seen.insert(i.id.clone())).collect())
}

