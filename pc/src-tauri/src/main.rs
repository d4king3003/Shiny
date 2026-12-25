#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod art;
mod audio;
mod browse;
mod discord;
mod import;
mod local;
mod lyrics;
mod mix;
mod analysis;
mod player;
mod sync;
mod voice;
mod yt;

use lyrics::{Lyrics, LyricsStore};
use player::{Player, Status};
use serde::Serialize;
use std::collections::HashMap;
use std::sync::Arc;
use tauri::http::{Request, Response};
use tauri::{Manager, State};
use tokio::sync::Mutex;
use yt::{Song, Video, YouTube};

struct App {
    yt: Arc<YouTube>,
    player: Player,
    lyrics: LyricsStore,
    /// Each video's stream, once found.
    videos: Mutex<HashMap<String, Video>>,
    /// Each song's wallpaper videos, once found.
    clips: Mutex<HashMap<String, Vec<Clip>>>,
    discord: discord::Discord,
    sync: sync::Sync,
    voice: voice::Voice,
    art: art::Art,
    /// Tempo and key of each song heard whole: [bpm, how sure, key, length].
    measures: std::sync::Mutex<HashMap<String, Measure>>,
    dir: std::path::PathBuf,
    /// Your own music files and the folders they come from.
    local: Arc<local::Local>,
}

/// Your own music files, as last read; with [again], every folder is read once more first.
#[tauri::command]
async fn local_songs(app: State<'_, App>, again: bool) -> Result<serde_json::Value, String> {
    let local = app.local.clone();
    let songs = if again { tauri::async_runtime::spawn_blocking(move || local.rescan()).await.map_err(|_| "No se pudieron leer las carpetas".to_string())? } else { local.songs() };
    Ok(serde_json::json!({ "dirs": app.local.dirs(), "songs": songs }))
}

/// Asks which folder to add, and reads it; nothing changes when the window is closed.
#[tauri::command]
async fn local_add_folder(window: tauri::Window, app: State<'_, App>) -> Result<bool, String> {
    use tauri_plugin_dialog::DialogExt;
    let picked = tauri::async_runtime::spawn_blocking(move || window.dialog().file().set_title("Elige una carpeta con tu música").blocking_pick_folder())
        .await
        .map_err(|_| "No se pudo abrir la ventana".to_string())?;
    let Some(dir) = picked.and_then(|p| p.into_path().ok()) else { return Ok(false) };
    app.local.add(dir);
    let local = app.local.clone();
    tauri::async_runtime::spawn_blocking(move || local.rescan()).await.map_err(|_| "No se pudo leer la carpeta".to_string())?;
    Ok(true)
}

#[tauri::command]
fn local_remove_folder(app: State<'_, App>, dir: String) {
    app.local.remove(std::path::Path::new(&dir));
}

#[derive(Clone, Serialize, serde::Deserialize)]
struct Measure {
    bpm: Option<u32>,
    key: Option<String>,
    ms: u64,
}

#[derive(Clone, Serialize)]
struct Clip {
    id: String,
    title: String,
    /// The song's own video: it keeps the song's place.
    own: bool,
}

/// Bytes of video handed over per request: the player asks again for the next part.
const VIDEO_CHUNK: u64 = 1024 * 1024;

#[tauri::command]
async fn search(app: State<'_, App>, query: String) -> Result<Vec<Song>, String> {
    app.yt.search(&query).await
}

#[tauri::command]
fn play(app: State<'_, App>, queue: Vec<Song>, index: usize) {
    app.player.play(queue, index)
}

#[tauri::command]
fn play_next(app: State<'_, App>, song: Song) {
    app.player.play_next(song);
}

#[tauri::command]
fn enqueue(app: State<'_, App>, songs: Vec<Song>) {
    app.player.enqueue(songs);
}

#[tauri::command]
fn unqueue(app: State<'_, App>, index: usize) {
    app.player.unqueue(index);
}

#[tauri::command]
fn set_eq(app: State<'_, App>, on: bool, gains: Vec<f32>) {
    let mut g = [0.0f32; 6];
    for (i, v) in gains.into_iter().take(6).enumerate() {
        g[i] = v;
    }
    app.player.set_eq(on, g);
}

/// What Shiny hears in a song (tempo, beats, its wave), for the transition editor.
#[tauri::command]
async fn analyse_song(app: State<'_, App>, id: String) -> Result<Arc<analysis::Analysis>, String> {
    if let Some(a) = app.player.analysis(&id) {
        return Ok(a);
    }
    let (bytes, _) = local::audio(&app.yt, &id).await?;
    let a = tauri::async_runtime::spawn_blocking(move || analysis::analyse(bytes)).await.map_err(|_| "No se pudo escuchar la canción".to_string())??;
    let a = Arc::new(a);
    app.player.keep_analysis(id, a.clone());
    Ok(a)
}

/// The tempo and key of [ids] already measured.
#[tauri::command]
fn measured(app: State<'_, App>, ids: Vec<String>) -> HashMap<String, Measure> {
    let m = app.measures.lock().unwrap();
    ids.into_iter().filter_map(|id| m.get(&id).cloned().map(|x| (id, x))).collect()
}

/// Listens to a song to learn its tempo and key; kept for good.
#[tauri::command]
async fn measure(app: State<'_, App>, id: String) -> Result<Measure, String> {
    if let Some(m) = app.measures.lock().unwrap().get(&id) {
        return Ok(m.clone());
    }
    let a = match app.player.analysis(&id) {
        Some(a) => a,
        None => {
            let (bytes, _) = local::audio(&app.yt, &id).await?;
            Arc::new(tauri::async_runtime::spawn_blocking(move || analysis::analyse(bytes)).await.map_err(|_| "No se pudo escuchar la canción".to_string())??)
        }
    };
    // A tempo the sound doesn't show clearly is left out, never guessed.
    let m = Measure { bpm: (a.confidence >= 0.6).then(|| a.bpm.round() as u32), key: a.key.clone(), ms: a.duration_ms as u64 };
    let mut all = app.measures.lock().unwrap();
    all.insert(id, m.clone());
    let part = app.dir.join("measures.part");
    if serde_json::to_vec(&*all).is_ok_and(|b| std::fs::write(&part, b).is_ok()) {
        let _ = std::fs::rename(part, app.dir.join("measures.json"));
    }
    Ok(m)
}

#[tauri::command]
async fn artist_art(app: State<'_, App>, id: String, name: String, titles: Vec<String>) -> Result<Option<art::ArtistArt>, String> {
    Ok(app.art.artist(&id, &name, &titles).await)
}

#[tauri::command]
async fn artist_genre(app: State<'_, App>, name: String) -> Result<Option<String>, String> {
    Ok(app.art.genre(&name).await)
}

#[tauri::command]
async fn album_film(app: State<'_, App>, id: String, title: String, artist: String) -> Result<Option<String>, String> {
    Ok(app.art.album(&id, &title, &artist).await)
}

#[tauri::command]
async fn song_film(app: State<'_, App>, song: Song) -> Result<Option<String>, String> {
    Ok(app.art.song(&song.id, &song.title, &song.artists, song.album.as_deref()).await)
}

#[tauri::command]
async fn more_songs(app: State<'_, App>, next: String) -> Result<(Vec<Song>, Option<String>), String> {
    browse::more_songs(&app.yt, &next).await
}

/// A playlist read from a pasted link.
#[tauri::command]
async fn import_link(app: State<'_, App>, link: String, said: tauri::ipc::Channel<import::Progress>) -> Result<import::Imported, String> {
    import::import(&app.yt, &link, |p| { let _ = said.send(p); }).await
}

/// A list's own photo, as a JPEG in base64; none takes it away.
#[tauri::command]
fn list_photo(app: State<'_, App>, id: String, jpeg: Option<String>) -> Result<(), String> {
    use base64::Engine;
    let path = photo_of(&app.dir, &id).ok_or("Lista desconocida")?;
    match jpeg {
        Some(j) => {
            let bytes = base64::engine::general_purpose::STANDARD.decode(j).map_err(|_| "Esa foto no se pudo leer")?;
            if !bytes.starts_with(&[0xff, 0xd8]) {
                return Err("Esa foto no se pudo leer".into());
            }
            std::fs::create_dir_all(app.dir.join("photos")).and_then(|_| std::fs::write(path, bytes)).map_err(|e| e.to_string())
        }
        None => std::fs::remove_file(path).map_err(|e| e.to_string()),
    }
}

/// Lists are known by number: nothing else names a file.
fn photo_of(dir: &std::path::Path, id: &str) -> Option<std::path::PathBuf> {
    (!id.is_empty() && id.len() < 24 && id.bytes().all(|b| b.is_ascii_digit())).then(|| dir.join("photos").join(format!("{id}.jpg")))
}

/// The transition Automix would make between two songs already heard.
#[tauri::command]
fn auto_plan(app: State<'_, App>, a: String, b: String) -> Option<analysis::Plan> {
    Some(analysis::plan(&*app.player.analysis(&a)?, &*app.player.analysis(&b)?))
}

#[tauri::command]
fn set_transitions(app: State<'_, App>, list: Vec<player::Custom>) {
    app.player.set_transitions(list);
}

#[tauri::command]
fn preview_transition(app: State<'_, App>, a: Song, b: Song, from_ms: u64) {
    app.player.preview(a, b, from_ms);
}

fn shiny_pc_library() -> Result<serde_json::Value, String> {
    let path = std::env::var("APPDATA").map(|d| std::path::PathBuf::from(d).join("Shiny").join("library.json")).map_err(|_| "No se encontró la carpeta de Shiny")?;
    let text = std::fs::read_to_string(&path).map_err(|_| "No se encontró la biblioteca de Shiny para PC".to_string())?;
    serde_json::from_str(&text).map_err(|_| "La biblioteca de Shiny para PC no se pudo leer".to_string())
}

/// The lists saved by Shiny for PC (its library.json), as songs here, with the transitions made by hand in them.
#[tauri::command]
fn shiny_pc_lists() -> Result<serde_json::Value, String> {
    let lib = shiny_pc_library()?;
    let mut lists = Vec::new();
    let mut transitions = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for l in lib["playlists"].as_array().into_iter().flatten() {
        let songs: Vec<Song> = l["tracks"].as_array().into_iter().flatten().filter_map(sync::song_of).collect();
        let title = l["title"].as_str().unwrap_or("Lista").to_string();
        // The same list saved twice comes in once.
        if !seen.insert((title.clone(), songs.iter().map(|s| s.id.clone()).collect::<Vec<_>>())) {
            continue;
        }
        transitions.extend(l["transitions"].as_object().into_iter().flatten().filter_map(|(pair, t)| sync::custom_of(pair, t)));
        lists.push(serde_json::json!({ "title": title, "songs": songs }));
    }
    Ok(serde_json::json!({ "lists": lists, "transitions": transitions }))
}

/// The window's lists, liked songs and transitions, for the phone. Answers with the library to take
/// instead when the phone changed it meanwhile.
#[tauri::command]
fn library_put(app: State<'_, App>, rev: u64, lists: Vec<sync::List>, likes: Vec<Song>, transitions: Vec<player::Custom>) -> Result<(u64, Option<sync::Shelf>), String> {
    app.sync.put(rev, lists, likes, transitions, || {
        let lib = shiny_pc_library().unwrap_or_default();
        lib["playlists"].as_array().into_iter().flatten().filter_map(|l| l["tracks"].as_array()).flatten().cloned().collect()
    })
}

#[tauri::command]
fn phone_plays(app: State<'_, App>) -> Vec<serde_json::Value> {
    app.sync.phone_plays()
}

#[tauri::command]
fn phone_state(app: State<'_, App>) -> sync::Link {
    app.sync.link()
}

/// The QR code the phone scans to link; with [new], a new key, and the phone linked before is forgotten.
#[tauri::command]
fn phone_code(app: State<'_, App>, new: bool) -> Result<String, String> {
    let code = app.sync.code(new)?;
    let qr = qrcode::QrCode::new(code.as_bytes()).map_err(|_| "No se pudo dibujar el código".to_string())?;
    Ok(qr.render::<qrcode::render::svg::Color>().min_dimensions(320, 320).dark_color(qrcode::render::svg::Color("#000")).light_color(qrcode::render::svg::Color("#fff")).build())
}

#[tauri::command]
fn phone_forget(app: State<'_, App>) -> Result<(), String> {
    app.sync.unpair()
}

#[tauri::command]
fn discord_state(app: State<'_, App>) -> discord::State {
    app.discord.state()
}

#[tauri::command]
fn discord_set(app: State<'_, App>, on: bool, client: Option<String>) -> discord::State {
    app.discord.set(on, client)
}

#[tauri::command]
fn set_automix(app: State<'_, App>, on: bool) {
    app.player.set_automix(on);
}

#[tauri::command]
fn set_crossfade(app: State<'_, App>, seconds: f32) {
    app.player.set_crossfade(seconds);
}

#[tauri::command]
fn toggle(app: State<'_, App>) {
    app.player.toggle()
}

#[tauri::command]
fn next(app: State<'_, App>) {
    app.player.next()
}

#[tauri::command]
fn previous(app: State<'_, App>) {
    app.player.previous()
}

#[tauri::command]
fn seek(app: State<'_, App>, ms: u64) {
    app.player.seek(ms)
}

#[tauri::command]
fn set_volume(app: State<'_, App>, volume: f32) {
    app.player.set_volume(volume)
}

#[tauri::command]
async fn search_videos(app: State<'_, App>, query: String) -> Result<Vec<Song>, String> {
    app.yt.search_videos(&query).await
}

#[tauri::command]
async fn feed(app: State<'_, App>, door: Option<browse::Door>, next: Option<String>) -> Result<browse::Feed, String> {
    browse::feed(&app.yt, door, next).await
}

#[tauri::command]
fn toggle_repeat(app: State<'_, App>) {
    app.player.toggle_repeat();
}

#[tauri::command]
fn jump(app: State<'_, App>, index: usize, id: String) {
    app.player.jump(index, &id);
}

#[tauri::command]
fn move_in_queue(app: State<'_, App>, from: usize, to: usize) {
    app.player.move_in_queue(from, to);
}

#[tauri::command]
fn replace_upcoming(app: State<'_, App>, id: String, songs: Vec<Song>) {
    app.player.replace_upcoming(&id, songs);
}

#[tauri::command]
async fn lyrics_versions(app: State<'_, App>, song: Song) -> Result<Vec<Vec<lyrics::Line>>, String> {
    app.lyrics.versions(&song.title, &song.artists, song.duration_ms.map(|d| d / 1000)).await
}

#[tauri::command]
async fn open_page(app: State<'_, App>, id: String) -> Result<browse::Page, String> {
    browse::page(&app.yt, &id).await
}

#[tauri::command]
async fn radio(app: State<'_, App>, id: String) -> Result<Vec<browse::Item>, String> {
    browse::radio(&app.yt, &id).await
}

#[tauri::command]
async fn find(app: State<'_, App>, query: String, kind: String) -> Result<Vec<browse::Item>, String> {
    browse::find_kind(&app.yt, &query, &kind).await
}

#[tauri::command]
fn level(app: State<'_, App>) -> f32 {
    app.player.level()
}

#[tauri::command]
fn kicks(app: State<'_, App>) -> (u32, f32) {
    app.player.kicks()
}

#[tauri::command]
fn status(app: State<'_, App>) -> Status {
    app.player.status()
}

#[tauri::command]
async fn lyrics(app: State<'_, App>, song: Song) -> Result<Option<Lyrics>, String> {
    Ok(app.lyrics.find(&song.id, &song.title, &song.artists, song.album.as_deref(), song.duration_ms.map(|d| d / 1000)).await)
}

/// Where the window stood before desktop mode took it to another screen.
static BEFORE: std::sync::Mutex<Option<tauri::PhysicalPosition<i32>>> = std::sync::Mutex::new(None);

/// The whole screen for desktop mode; [screen] is the monitor's place in Windows' list, if one was chosen.
#[tauri::command]
fn fullscreen(window: tauri::WebviewWindow, on: bool, screen: Option<usize>) {
    if on {
        let chosen = screen.and_then(|n| window.available_monitors().ok()?.get(n).cloned());
        let here = window.current_monitor().ok().flatten();
        if let Some(m) = chosen.filter(|m| here.as_ref().map(|h| h.position()) != Some(m.position())) {
            let full = window.is_fullscreen().unwrap_or(false);
            let mut before = BEFORE.lock().unwrap();
            if full {
                let _ = window.set_fullscreen(false);
            } else if before.is_none() {
                *before = window.outer_position().ok();
            }
            let at = m.position();
            let _ = window.set_position(tauri::PhysicalPosition::new(at.x + 60, at.y + 60));
        }
        let _ = window.set_fullscreen(true);
    } else {
        let _ = window.set_fullscreen(false);
        if let Some(at) = BEFORE.lock().unwrap().take() {
            let _ = window.set_position(at);
        }
    }
}

/// The monitors, by their real size.
#[tauri::command]
fn screens(window: tauri::WebviewWindow) -> Vec<(u32, u32)> {
    window.available_monitors().unwrap_or_default().iter().map(|m| (m.size().width, m.size().height)).collect()
}

/// Desktop mode's Discord panel: [on_change] hears how things stand, each time they change, until it's closed.
#[tauri::command]
fn voice_open(app: State<'_, App>, on_change: tauri::ipc::Channel<voice::View>) {
    app.voice.open(Arc::new(move |v| {
        let _ = on_change.send(v.clone());
    }));
}
#[tauri::command]
fn voice_close(app: State<'_, App>) {
    app.voice.close();
}
#[tauri::command]
fn voice_connect(app: State<'_, App>, client: String, secret: String) {
    app.voice.connect(&client, &secret);
}
#[tauri::command]
fn voice_forget(app: State<'_, App>) {
    app.voice.forget();
}
/// mute, deafen, leave or share.
#[tauri::command]
fn voice_act(app: State<'_, App>, what: String) {
    app.voice.act(&what);
}

/// Up to six sharp videos for [song]'s wallpaper: its own videoclip first, then others by the artist.
#[tauri::command]
async fn clips(app: State<'_, App>, song: Song, found_so_far: tauri::ipc::Channel<Vec<Clip>>) -> Result<Vec<Clip>, String> {
    if let Some(c) = app.clips.lock().await.get(&song.id) {
        return Ok(c.clone());
    }
    let artist = song.artists.split([',', '&']).next().unwrap_or("").trim().to_string();
    let title = song.title.split(" (").next().unwrap_or(&song.title).trim().to_lowercase();
    let mut found: Vec<(Song, bool)> = Vec::new();
    if let Ok(own) = app.yt.search_videos(&format!("{artist} {} official video", song.title)).await {
        found.extend(own.into_iter().filter(|v| v.title.to_lowercase().contains(&title)).take(2).map(|v| (v, true)));
    }
    if let Ok(more) = app.yt.search_videos(&artist).await {
        let who = artist.to_lowercase();
        found.extend(
            more.into_iter()
                .filter(|v| who.is_empty() || v.artists.to_lowercase().contains(&who) || v.title.to_lowercase().contains(&who))
                .take(10)
                .map(|v| (v, false)),
        );
    }
    let mut sharp = Vec::new();
    for (v, own) in found {
        if sharp.len() >= 6 {
            break;
        }
        if sharp.iter().any(|c: &Clip| c.id == v.id) {
            continue;
        }
        // Uploads that are one still picture, or too small for the screen, are left out.
        let Ok(stream) = app.yt.video(&v.id).await else { continue };
        if stream.width < 1280 && stream.height < 720 {
            continue;
        }
        app.videos.lock().await.insert(v.id.clone(), stream);
        sharp.push(Clip { id: v.id, title: v.title, own });
        // Shown as soon as it's known to be sharp enough.
        let _ = found_so_far.send(sharp.clone());
    }
    app.clips.lock().await.insert(song.id.clone(), sharp.clone());
    Ok(sharp)
}

fn answer(status: u16, kind: &str, body: Vec<u8>) -> Response<Vec<u8>> {
    Response::builder()
        .status(status)
        .header("Content-Type", kind)
        .header("Access-Control-Allow-Origin", "*")
        .body(body)
        .unwrap()
}

/// `media://` for the page: a video's bytes asked for by range (YouTube wants the app's own
/// user agent, which a page can't send), and pictures it may read the colours of.
async fn media(app: &tauri::AppHandle, request: Request<Vec<u8>>) -> Response<Vec<u8>> {
    let state = app.state::<App>();
    let path = request.uri().path().to_string();
    let range = request
        .headers()
        .get("range")
        .and_then(|v| v.to_str().ok())
        .and_then(|r| r.strip_prefix("bytes="))
        .and_then(|r| r.split_once('-'))
        .map(|(a, b)| (a.parse::<u64>().unwrap_or(0), b.parse::<u64>().ok()));
    let asked = |key: &str| request.uri().query().and_then(|q| q.split('&').find_map(|p| p.strip_prefix(key))).map(percent_decode).unwrap_or_default();
    if let Some(id) = path.strip_prefix("/photo/") {
        return match photo_of(&state.dir, id).and_then(|p| std::fs::read(p).ok()) {
            Some(b) => answer(200, "image/jpeg", b),
            None => answer(404, "text/plain", Vec::new()),
        };
    }
    if path == "/local-art" {
        let file = std::path::PathBuf::from(asked("p="));
        if !state.local.allowed(&file) {
            return answer(403, "text/plain", Vec::new());
        }
        return match tauri::async_runtime::spawn_blocking(move || local::art(&file)).await.ok().flatten() {
            Some((bytes, kind)) => answer(200, &kind, bytes),
            None => answer(404, "text/plain", Vec::new()),
        };
    }
    if path == "/film" {
        let (url, wide) = (asked("u="), asked("w=").parse().unwrap_or(1280));
        if !art::allowed(&url) {
            return answer(403, "text/plain", Vec::new());
        }
        let (from, to) = range.unwrap_or((0, None));
        return match state.art.film_part(&url, wide, from, to, VIDEO_CHUNK).await {
            Some((bytes, length)) if !bytes.is_empty() => Response::builder()
                .status(206)
                .header("Content-Type", "video/mp4")
                .header("Accept-Ranges", "bytes")
                .header("Content-Range", format!("bytes {from}-{}/{length}", from + bytes.len() as u64 - 1))
                .header("Access-Control-Allow-Origin", "*")
                .body(bytes)
                .unwrap(),
            Some(_) => answer(416, "text/plain", Vec::new()),
            None => answer(502, "text/plain", Vec::new()),
        };
    }
    if let Some(id) = path.strip_prefix("/video/") {
        for attempt in 0..2 {
            let known = state.videos.lock().await.get(id).cloned();
            let video = match known {
                Some(v) => v,
                None => match state.yt.video(id).await {
                    Ok(v) => {
                        state.videos.lock().await.insert(id.to_string(), v.clone());
                        v
                    }
                    Err(_) => return answer(404, "text/plain", Vec::new()),
                },
            };
            let (from, to) = range.unwrap_or((0, None));
            if video.length == 0 || from >= video.length {
                return answer(416, "text/plain", Vec::new());
            }
            let end = to.unwrap_or(u64::MAX).min(from + VIDEO_CHUNK - 1).min(video.length - 1);
            match state.yt.range(&video.url, &format!("{from}-{end}")).await {
                Ok(bytes) => {
                    let end = from + bytes.len() as u64 - 1;
                    return Response::builder()
                        .status(206)
                        .header("Content-Type", video.mime.as_str())
                        .header("Accept-Ranges", "bytes")
                        .header("Content-Range", format!("bytes {from}-{end}/{}", video.length))
                        .header("Access-Control-Allow-Origin", "*")
                        .body(bytes)
                        .unwrap();
                }
                // The address may have expired: found again, once.
                Err(e) if attempt == 0 => {
                    state.videos.lock().await.remove(id);
                    if e.contains("403") {
                        state.yt.fresh_visitor().await;
                    }
                }
                Err(_) => break,
            }
        }
        return answer(502, "text/plain", Vec::new());
    }
    if path == "/img" {
        let url = asked("u=");
        let allowed = url.starts_with("https://") && (url.contains(".googleusercontent.com/") || url.contains(".ytimg.com/") || url.contains(".ggpht.com/") || url.starts_with("https://cdn.discordapp.com/"));
        if !allowed {
            return answer(403, "text/plain", Vec::new());
        }
        if let Ok(r) = reqwest::get(&url).await {
            let kind = r.headers().get("content-type").and_then(|v| v.to_str().ok()).unwrap_or("image/jpeg").to_string();
            if let Ok(b) = r.bytes().await {
                return answer(200, &kind, b.to_vec());
            }
        }
        return answer(502, "text/plain", Vec::new());
    }
    answer(404, "text/plain", Vec::new())
}

fn percent_decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' && i + 2 < b.len() {
            if let Ok(v) = u8::from_str_radix(&s[i + 1..i + 3], 16) {
                out.push(v);
                i += 3;
                continue;
            }
        }
        out.push(if b[i] == b'+' { b' ' } else { b[i] });
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Where everything is kept: a folder of the user's own. Under AppData, Windows gives an app started from
/// another packaged app a private copy that vanishes with that app. What was there comes along the first time.
fn data_dir() -> std::path::PathBuf {
    let home = std::env::var("USERPROFILE").map(std::path::PathBuf::from).unwrap_or_else(|_| std::env::temp_dir());
    let dir = home.join(".shiny-tauri");
    let web = dir.join("EBWebView");
    if !web.exists() {
        if let Ok(old) = std::env::var("LOCALAPPDATA").map(|d| std::path::PathBuf::from(d).join("app.shiny.tauri").join("EBWebView")) {
            // Copied beside and then named, so a copy cut short isn't taken for a whole one.
            let part = dir.join("EBWebView.part");
            let _ = std::fs::remove_dir_all(&part);
            if old.exists() && copy_dir(&old, &part).is_ok() {
                let _ = std::fs::rename(&part, &web);
            }
        }
    }
    let _ = std::fs::create_dir_all(&dir);
    dir
}

fn copy_dir(from: &std::path::Path, to: &std::path::Path) -> std::io::Result<()> {
    std::fs::create_dir_all(to)?;
    for e in std::fs::read_dir(from)? {
        let e = e?;
        let name = e.file_name();
        if e.file_type()?.is_dir() {
            // Caches are made again by themselves.
            if !name.to_string_lossy().contains("Cache") {
                copy_dir(&e.path(), &to.join(name))?;
            }
        } else if name != "lockfile" {
            std::fs::copy(e.path(), to.join(name))?;
        }
    }
    Ok(())
}

fn main() {
    let dir = data_dir();
    // The web view keeps its storage where this says.
    std::env::set_var("WEBVIEW2_USER_DATA_FOLDER", &dir);
    let yt = Arc::new(YouTube::new());
    let player = Player::new(yt.clone());
    let heard = player.clone();
    let voice = voice::Voice::new(dir.clone());
    let art = art::Art::new(dir.clone());
    let measures = std::fs::read(dir.join("measures.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
    let local = Arc::new(local::Local::new(&dir));
    let sync = sync::Sync::start(dir.clone(), sync::PORT, move |a, b| heard.matched_speed(a, b));
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .manage(App { local, yt, sync, voice, art, measures: std::sync::Mutex::new(measures), dir, discord: discord::Discord::start(player.clone()), player, lyrics: LyricsStore::new(), videos: Mutex::new(HashMap::new()), clips: Mutex::new(HashMap::new()) })
        .register_asynchronous_uri_scheme_protocol("media", |ctx, request, responder| {
            let app = ctx.app_handle().clone();
            tauri::async_runtime::spawn(async move { responder.respond(media(&app, request).await) });
        })
        .invoke_handler(tauri::generate_handler![search, play, toggle, next, previous, seek, set_volume, status, level, kicks, lyrics, clips, fullscreen, voice_open, voice_close, voice_connect, voice_forget, voice_act, play_next, enqueue, unqueue, set_eq, set_crossfade, set_automix, analyse_song, auto_plan, set_transitions, preview_transition, shiny_pc_lists, discord_state, discord_set, library_put, phone_plays, phone_state, phone_code, phone_forget, search_videos, feed, toggle_repeat, jump, move_in_queue, replace_upcoming, lyrics_versions, screens, open_page, find, radio, measured, measure, artist_art, artist_genre, album_film, song_film, more_songs, list_photo, import_link, local_songs, local_add_folder, local_remove_folder])
        .run(tauri::generate_context!())
        .expect("Shiny no pudo abrir");
}
