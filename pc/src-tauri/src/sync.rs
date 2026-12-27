//! The computer's side of the link with Shiny on the phone, speaking the same protocol as Shiny for PC
//! (core/sync in its repository): one request and one answer per connection on the home network, each sealed
//! with AES-GCM under a key that travels only in the QR code. The phone works out what changed; this side says
//! what it has and writes what it's told.
//!
//! What the phone writes that Shiny Tauri doesn't use (a transition's hand-drawn curves, a list's note) is kept
//! as it came and given back the same, so passing through here never loses anything.

use crate::player::Custom;
use crate::yt::Song;
use aes_gcm::aead::{rand_core::RngCore, Aead, KeyInit, OsRng};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::Engine;
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

/// Not Shiny for PC's 47823, so both can be open; the QR code carries it.
pub const PORT: u16 = 47824;
const MAX: usize = 64 * 1024 * 1024;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct List {
    pub id: String,
    pub title: String,
    pub songs: Vec<Song>,
    #[serde(default)]
    pub made: Option<u64>,
    #[serde(default)]
    pub from: Option<String>,
    /// Only on this computer: the phone isn't told of it.
    #[serde(default)]
    pub local: bool,
}

/// What a list carries for the phone that isn't shown here.
#[derive(Clone, Default, Serialize, Deserialize)]
struct Extra {
    note: Option<String>,
    /// Off only when the phone said so.
    unmixed: bool,
    transitions: Map<String, Value>,
}

#[derive(Clone, Default, Serialize, Deserialize)]
struct Library {
    /// Goes up with every change, so the window and this side know who is behind.
    rev: u64,
    lists: Vec<List>,
    likes: Vec<Song>,
    customs: Vec<Custom>,
    extras: BTreeMap<String, Extra>,
    /// Songs as the phone (or Shiny for PC) wrote them, by id.
    tracks: BTreeMap<String, Value>,
    /// The pairing key, sealed by Windows for this user.
    key: Option<String>,
    last_sync: Option<u64>,
    /// Just linked: the phone's library comes first. It's told this side is empty, so it hands over all it
    /// has and changes nothing of its own.
    #[serde(default)]
    first: bool,
}

/// The library as the window holds it.
#[derive(Clone, Serialize)]
pub struct Shelf {
    pub rev: u64,
    pub lists: Vec<List>,
    pub likes: Vec<Song>,
    pub transitions: Vec<Custom>,
}

#[derive(Clone, Serialize)]
pub struct Link {
    pub rev: u64,
    pub paired: bool,
    pub listening: bool,
    pub last_sync: Option<u64>,
    pub trouble: Option<String>,
}

struct Inner {
    lib: Library,
    /// The window has said what it has: before that nobody is answered, lest the phone take an empty
    /// library for lists deleted.
    ready: bool,
    listening: bool,
    trouble: Option<String>,
    /// The version given with the last whole state: what the phone's next writes are worked out from.
    told: Option<i32>,
}

#[derive(Clone)]
pub struct Sync {
    inner: Arc<Mutex<Inner>>,
    file: PathBuf,
    port: u16,
    speed: Arc<dyn Fn(&str, &str) -> Option<f64> + Send + std::marker::Sync>,
}

fn now_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

/// Song ids are YouTube's own here; the phone writes where they're from in front.
fn bare(id: &str) -> String {
    id.strip_prefix("ytm:").unwrap_or(id).to_string()
}
fn full(id: &str) -> String {
    if id.contains(':') { id.to_string() } else { format!("ytm:{id}") }
}

/// A song as the phone or Shiny for PC writes it.
pub fn song_of(t: &Value) -> Option<Song> {
    let id = |v: &Value| v.as_str().map(bare);
    Some(Song {
        id: id(&t["id"])?,
        title: t["title"].as_str()?.to_string(),
        artists: t["artists"].as_array().map(|a| a.iter().filter_map(|x| x["name"].as_str()).collect::<Vec<_>>().join(", ")).unwrap_or_default(),
        album: t["album"]["title"].as_str().map(String::from),
        duration_ms: t["duration"].as_u64(),
        art: t["art"].as_array().and_then(|a| a.iter().max_by_key(|x| x["w"].as_u64().unwrap_or(0))).and_then(|x| x["url"].as_str()).map(String::from),
        artist_id: t["artists"].get(0).and_then(|a| id(&a["id"])),
        album_id: id(&t["album"]["id"]),
        explicit: false,
        quality: None,
        album_artist: None,
    })
}

fn wire_song(s: &Song) -> Value {
    let mut artist = json!({ "name": s.artists });
    if let Some(id) = &s.artist_id {
        artist["id"] = json!(full(id));
    }
    let mut o = json!({ "id": full(&s.id), "title": s.title, "artists": [artist] });
    if let Some(title) = &s.album {
        o["album"] = json!({ "title": title });
        if let Some(id) = &s.album_id {
            o["album"]["id"] = json!(full(id));
        }
    }
    if let Some(ms) = s.duration_ms {
        o["duration"] = json!(ms);
    }
    o["art"] = match &s.art {
        Some(url) => json!([{ "url": url, "w": 544, "h": 544 }]),
        None => json!([]),
    };
    o["kind"] = json!("SONG");
    o["explicit"] = json!(false);
    o
}

fn pair_key(a: &str, b: &str) -> String {
    format!("{}>{}", full(a), full(b))
}

/// Shiny's transition as the editor here holds it; none for those Shiny made by itself (Automix makes its own).
pub fn custom_of(pair: &str, t: &Value) -> Option<Custom> {
    if t["automatic"].as_bool() == Some(true) {
        return None;
    }
    let (a, b) = pair.split_once('>')?;
    let (mut start, mut from) = (t["out"].as_f64()?, t["in"].as_f64()?);
    let len = t["length"].as_f64()?;
    let kind = t["volume"].as_str().unwrap_or("");
    let volume = match kind {
        "Overlap" => "early",
        "FadeInQuickOut" => "overlap",
        "LateCut" => "late",
        "CutMiddle" | "BrakeCut" => "cut",
        "Custom" => "early",
        _ => "even",
    };
    // A cut here is at the start of the transition; Shiny's fall halfway through it, or at its end.
    let cut_at = match kind {
        "CutMiddle" => len / 2.0,
        "BrakeCut" => len,
        _ => 0.0,
    };
    start += cut_at;
    from += cut_at;
    let eq = match t["eq"].as_str().unwrap_or("") {
        "None" | "BassFadeOut" => "none",
        "BassSwapStart" => "start",
        "BassSwapEnd" | "QuickBassCut" => "end",
        _ => "mid",
    };
    let filter = match t["filter"].as_str().unwrap_or("") {
        "HighPassOut" | "NoiseOut" | "LowPassInHighPassOut" | "HighPassInHighPassOut" | "HighPassMidOut" => "out_high",
        "LowPassOut" | "HighPassInLowPassOut" => "out_low",
        "LowPassIn" | "LowPassInLowPassOut" => "in_low",
        _ => "none",
    };
    Some(Custom {
        a: bare(a),
        b: bare(b),
        volume: volume.into(),
        eq: eq.into(),
        filter: filter.into(),
        start_ms: start,
        len_ms: len.max(500.0),
        b_from_ms: from,
        match_tempo: true,
    })
}

/// The editor's transition as Shiny writes it, its fields in Shiny's order.
fn wire_transition(c: &Custom, speed: Option<f64>) -> Value {
    let cut = c.volume == "cut";
    let (mut out, mut from, mut len) = (c.start_ms, c.b_from_ms, c.len_ms);
    if cut {
        // Shiny cuts halfway: two seconds around the same point, or as much as there is before it.
        let half = 1_000f64.min(out).min(from).max(0.0);
        out -= half;
        from -= half;
        len = half * 2.0;
    }
    let volume = match c.volume.as_str() {
        "early" => "Overlap",
        "overlap" => "FadeInQuickOut",
        "late" => "LateCut",
        "cut" => "CutMiddle",
        _ => "Smooth",
    };
    let eq = match c.eq.as_str() {
        "start" => "BassSwapStart",
        "mid" => "BassSwapMiddle",
        "end" => "BassSwapEnd",
        _ => "None",
    };
    let filter = match c.filter.as_str() {
        "out_high" => "HighPassOut",
        "out_low" => "LowPassOut",
        "in_low" => "LowPassIn",
        _ => "None",
    };
    let mut o = json!({
        "out": out.round() as i64, "in": from.round() as i64, "length": len.round() as i64,
        "volume": volume, "eq": eq, "filter": filter, "echo": false, "style": "Auto", "speed": 1.0,
    });
    if let Some(s) = speed.filter(|s| c.match_tempo && !cut && (s - 1.0).abs() > 1e-4 && (0.5..=2.0).contains(s)) {
        // As short as Shiny itself would write it (it keeps this in single precision).
        o["inSpeed"] = json!((s as f32).to_string().parse::<f64>().unwrap_or(s));
    }
    o
}

fn same_custom(a: &Custom, b: &Custom) -> bool {
    serde_json::to_value(a).ok() == serde_json::to_value(b).ok()
}

impl Library {
    /// Everything as the phone reads it.
    fn state(&self) -> (Value, Value) {
        if self.first {
            return (json!([]), json!([]));
        }
        let track = |s: &Song| self.tracks.get(&full(&s.id)).cloned().unwrap_or_else(|| wire_song(s));
        let lists: Vec<Value> = self
            .lists
            .iter()
            .filter(|l| !l.local)
            .map(|l| {
                let none = Extra::default();
                let x = self.extras.get(&l.id).unwrap_or(&none);
                let mut o = json!({ "id": l.id.parse::<u64>().unwrap_or(0), "title": l.title });
                if let Some(n) = &x.note {
                    o["note"] = json!(n);
                }
                o["mixing"] = json!(!x.unmixed);
                o["tracks"] = l.songs.iter().map(track).collect();
                o["transitions"] = Value::Object(x.transitions.clone());
                o
            })
            .collect();
        (Value::Array(lists), self.likes.iter().map(track).collect())
    }

    /// A number that changes when the lists or the liked songs do, and only then.
    fn version(&self) -> i32 {
        let mut h: u32 = 0x811c9dc5;
        let mut eat = |s: &str| {
            for b in s.bytes().chain([0]) {
                h = (h ^ b as u32).wrapping_mul(0x01000193);
            }
        };
        for l in self.lists.iter().filter(|l| !l.local) {
            eat(&l.id);
            eat(&l.title);
            l.songs.iter().for_each(|s| eat(&s.id));
            if let Some(x) = self.extras.get(&l.id) {
                eat(x.note.as_deref().unwrap_or(""));
                eat(if x.unmixed { "-" } else { "+" });
                x.transitions.iter().for_each(|(k, v)| {
                    eat(k);
                    eat(&v.to_string());
                });
            }
        }
        eat("liked");
        self.likes.iter().for_each(|s| eat(&s.id));
        h as i32
    }

    /// Transitions changed in the editor go into every list where the two songs follow one another.
    fn take_customs(&mut self, new: Vec<Custom>, speed: &dyn Fn(&str, &str) -> Option<f64>) {
        let by_pair = |v: &[Custom]| v.iter().map(|c| (pair_key(&c.a, &c.b), c.clone())).collect::<HashMap<_, _>>();
        let (old, new_by) = (by_pair(&self.customs), by_pair(&new));
        for l in &self.lists {
            let x = self.extras.entry(l.id.clone()).or_default();
            for w in l.songs.windows(2) {
                let k = pair_key(&w[0].id, &w[1].id);
                match (old.get(&k), new_by.get(&k)) {
                    (Some(o), Some(n)) if same_custom(o, n) => {}
                    (_, Some(n)) => {
                        x.transitions.insert(k, wire_transition(n, speed(&n.a, &n.b)));
                    }
                    (Some(_), None) => {
                        x.transitions.shift_remove(&k);
                    }
                    (None, None) => {}
                }
            }
        }
        self.customs = new;
    }

    /// What the phone says this side should now have; the ids of the lists it had made.
    fn apply(&mut self, request: &Value) -> Map<String, Value> {
        let mut made = Map::new();
        let mut fresh = now_ms();
        if std::mem::take(&mut self.first) {
            // The phone's lists take the place of those here by the same names; the rest stay here only.
            let name = |t: &str| t.trim().to_lowercase();
            let theirs: HashSet<String> = request["writes"].as_array().into_iter().flatten().filter_map(|w| w["playlist"]["title"].as_str()).map(name).collect();
            self.lists.retain(|l| !theirs.contains(&name(&l.title)));
            self.lists.iter_mut().for_each(|l| l.local = true);
            let pairs: HashSet<String> = self.lists.iter().flat_map(|l| l.songs.windows(2)).map(|w| pair_key(&w[0].id, &w[1].id)).collect();
            self.customs.retain(|c| pairs.contains(&pair_key(&c.a, &c.b)));
        }
        for w in request["writes"].as_array().into_iter().flatten() {
            let p = &w["playlist"];
            let Some(title) = p["title"].as_str() else { continue };
            let songs: Vec<Song> = p["tracks"].as_array().into_iter().flatten().filter_map(song_of).collect();
            self.remember(p["tracks"].as_array());
            let at = w["id"].as_u64().map(|i| i.to_string()).and_then(|id| self.lists.iter().position(|l| l.id == id));
            let id = match at {
                Some(i) => {
                    self.lists[i].title = title.to_string();
                    self.lists[i].songs = songs;
                    self.lists[i].id.clone()
                }
                None => {
                    while self.lists.iter().any(|l| l.id == fresh.to_string()) {
                        fresh += 1;
                    }
                    let id = fresh.to_string();
                    self.lists.push(List { id: id.clone(), title: title.to_string(), songs, made: Some(now_ms()), from: Some("phone".into()), local: false });
                    id
                }
            };
            let transitions = p["transitions"].as_object().cloned().unwrap_or_default();
            let before = std::mem::take(&mut self.extras.entry(id.clone()).or_default().transitions);
            // Only what the phone changed is read anew into the editor's own.
            let changed: HashSet<&String> = before.keys().chain(transitions.keys()).filter(|k| before.get(*k) != transitions.get(*k)).collect();
            for k in changed {
                self.customs.retain(|c| pair_key(&c.a, &c.b) != *k);
                if let Some(c) = transitions.get(k).and_then(|t| custom_of(k, t)) {
                    self.customs.push(c);
                }
            }
            self.extras.insert(id.clone(), Extra { note: p["note"].as_str().map(String::from), unmixed: p["mixing"].as_bool() == Some(false), transitions });
            if let Some(key) = w["key"].as_str() {
                made.insert(key.to_string(), json!(id.parse::<u64>().unwrap_or(0)));
            }
        }
        for id in request["deletes"].as_array().into_iter().flatten().filter_map(|v| v.as_u64()) {
            self.lists.retain(|l| l.id != id.to_string());
        }
        if let Some(liked) = request["liked"].as_array() {
            self.remember(Some(liked));
            self.likes = liked.iter().filter_map(song_of).collect();
        }
        made
    }

    fn remember(&mut self, tracks: Option<&Vec<Value>>) {
        for t in tracks.into_iter().flatten() {
            if let Some(id) = t["id"].as_str() {
                self.tracks.insert(id.to_string(), t.clone());
            }
        }
    }

    /// Lets go of what belongs to no list any more.
    fn tidy(&mut self) {
        let lists: HashSet<&String> = self.lists.iter().map(|l| &l.id).collect();
        self.extras.retain(|k, _| lists.contains(k));
        let songs: HashSet<String> = self.lists.iter().flat_map(|l| &l.songs).chain(&self.likes).map(|s| full(&s.id)).collect();
        self.tracks.retain(|k, _| songs.contains(k));
    }

    fn shelf(&self) -> Shelf {
        Shelf { rev: self.rev, lists: self.lists.clone(), likes: self.likes.clone(), transitions: self.customs.clone() }
    }
}

impl Sync {
    pub fn start(dir: PathBuf, port: u16, speed: impl Fn(&str, &str) -> Option<f64> + Send + std::marker::Sync + 'static) -> Sync {
        let file = dir.join("library.json");
        let mut trouble = None;
        let lib = match std::fs::read_to_string(&file) {
            Ok(text) => serde_json::from_str(&text).unwrap_or_else(|_| {
                // Unreadable: set aside, not written over, and the phone has to be linked again.
                let _ = std::fs::rename(&file, dir.join("library-damaged.json"));
                trouble = Some("El archivo de la biblioteca estaba dañado y se apartó. Vuelve a vincular el teléfono.".to_string());
                Library::default()
            }),
            Err(_) => Library::default(),
        };
        let s = Sync {
            inner: Arc::new(Mutex::new(Inner { lib, ready: false, listening: false, trouble, told: None })),
            file,
            port,
            speed: Arc::new(speed),
        };
        let me = s.clone();
        let _ = std::thread::Builder::new().name("shiny-phone".into()).spawn(move || me.listen());
        s
    }

    fn save(&self, lib: &Library) -> Result<(), String> {
        let new = self.file.with_extension("json.new");
        let text = serde_json::to_string(lib).map_err(|e| e.to_string())?;
        std::fs::write(&new, text).and_then(|_| std::fs::rename(&new, &self.file)).map_err(|e| format!("No se pudo guardar la biblioteca: {e}"))
    }

    /// The phone's plays, as it last sent them.
    pub fn phone_plays(&self) -> Vec<Value> {
        std::fs::read_to_string(self.file.with_file_name("phone-plays.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
    }

    pub fn link(&self) -> Link {
        let i = self.inner.lock().unwrap();
        Link { rev: i.lib.rev, paired: i.lib.key.is_some(), listening: i.listening, last_sync: i.lib.last_sync, trouble: i.trouble.clone() }
    }

    /// The window's library. If the phone changed things since the window last looked, the window's is
    /// behind: nothing is taken, and it's given what there is now.
    pub fn put(&self, rev: u64, lists: Vec<List>, likes: Vec<Song>, customs: Vec<Custom>, seed: impl FnOnce() -> Vec<Value>) -> Result<(u64, Option<Shelf>), String> {
        let mut i = self.inner.lock().unwrap();
        if rev < i.lib.rev {
            i.ready = true;
            return Ok((i.lib.rev, Some(i.lib.shelf())));
        }
        let mut lib = i.lib.clone();
        // The first time, songs brought from Shiny for PC keep all it knew of them.
        if lib.rev == 0 {
            lib.remember(Some(&seed()));
        }
        lib.lists = lists;
        lib.likes = likes;
        lib.take_customs(customs, &*self.speed);
        lib.tidy();
        let changed = serde_json::to_value(&lib).ok() != serde_json::to_value(&i.lib).ok();
        if changed || rev > lib.rev || lib.rev == 0 {
            lib.rev = rev.max(lib.rev) + 1;
            self.save(&lib)?;
            i.lib = lib;
        }
        i.ready = true;
        Ok((i.lib.rev, None))
    }

    /// A new pairing (the phone linked before is forgotten), or the one there is; the code its QR carries.
    pub fn code(&self, new: bool) -> Result<String, String> {
        let mut i = self.inner.lock().unwrap();
        let key = match i.lib.key.as_deref().filter(|_| !new).and_then(unseal) {
            Some(k) => k,
            None => {
                let mut k = [0u8; 32];
                OsRng.fill_bytes(&mut k);
                let mut lib = i.lib.clone();
                lib.key = Some(seal(&k).ok_or("Windows no pudo guardar la clave")?);
                lib.last_sync = None;
                lib.first = true;
                self.save(&lib)?;
                i.lib = lib;
                k.to_vec()
            }
        };
        let b64 = base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(key);
        Ok(format!("shiny-link:{};{};{b64}", hosts().join(","), self.port))
    }

    pub fn unpair(&self) -> Result<(), String> {
        let mut i = self.inner.lock().unwrap();
        let mut lib = i.lib.clone();
        lib.key = None;
        lib.last_sync = None;
        self.save(&lib)?;
        i.lib = lib;
        Ok(())
    }

    /// Listens while a phone is linked.
    fn listen(&self) {
        let busy = Arc::new(AtomicU32::new(0));
        let mut server: Option<TcpListener> = None;
        loop {
            let wanted = {
                let i = self.inner.lock().unwrap();
                i.ready && i.lib.key.is_some()
            };
            if !wanted {
                if server.take().is_some() {
                    self.inner.lock().unwrap().listening = false;
                }
                std::thread::sleep(Duration::from_millis(500));
                continue;
            }
            let Some(s) = &server else {
                match TcpListener::bind(("0.0.0.0", self.port)).and_then(|s| s.set_nonblocking(true).map(|_| s)) {
                    Ok(s) => {
                        server = Some(s);
                        let mut i = self.inner.lock().unwrap();
                        i.listening = true;
                        i.trouble = None;
                    }
                    Err(e) => {
                        self.inner.lock().unwrap().trouble = Some(format!("No se pudo abrir el puerto {}: {e}", self.port));
                        std::thread::sleep(Duration::from_secs(10));
                    }
                }
                continue;
            };
            match s.accept() {
                Ok((c, _)) if busy.load(Ordering::Relaxed) < 4 => {
                    busy.fetch_add(1, Ordering::Relaxed);
                    let (me, busy) = (self.clone(), busy.clone());
                    std::thread::spawn(move || {
                        let _ = me.talk(c);
                        busy.fetch_sub(1, Ordering::Relaxed);
                    });
                }
                Ok(_) => {}
                Err(_) => std::thread::sleep(Duration::from_millis(150)),
            }
        }
    }

    /// One request, answered; anything not sealed with the pairing key is dropped without a word.
    fn talk(&self, mut c: TcpStream) -> Option<()> {
        c.set_nonblocking(false).ok()?;
        c.set_read_timeout(Some(Duration::from_secs(30))).ok()?;
        c.set_write_timeout(Some(Duration::from_secs(30))).ok()?;
        let key = self.inner.lock().unwrap().lib.key.as_deref().and_then(unseal)?;
        let cipher = Aes256Gcm::new_from_slice(&key).ok()?;
        let mut head = [0u8; 4];
        c.read_exact(&mut head).ok()?;
        let n = u32::from_be_bytes(head) as usize;
        if !(29..=MAX).contains(&n) {
            return None;
        }
        let mut sealed = Vec::new();
        (&mut c).take(n as u64).read_to_end(&mut sealed).ok()?;
        if sealed.len() != n {
            return None;
        }
        let plain = cipher.decrypt(Nonce::from_slice(&sealed[..12]), &sealed[12..]).ok()?;
        let answer = self.answer(&serde_json::from_slice(&plain).ok()?)?;
        let mut iv = [0u8; 12];
        OsRng.fill_bytes(&mut iv);
        let body = cipher.encrypt(Nonce::from_slice(&iv), answer.to_string().as_bytes()).ok()?;
        let mut out = ((body.len() + 12) as u32).to_be_bytes().to_vec();
        out.extend_from_slice(&iv);
        out.extend_from_slice(&body);
        c.write_all(&out).ok()?;
        c.flush().ok()
    }

    /// None hangs up: the phone takes it as the computer not answering, leaves itself as it was, and tries later.
    fn answer(&self, request: &Value) -> Option<Value> {
        let mut i = self.inner.lock().unwrap();
        if !i.ready {
            return None;
        }
        let version = i.lib.version();
        Some(match request["op"].as_str().unwrap_or("") {
            // Every play on the phone, as the Profile counts them: kept apart from this computer's own.
            "plays" => {
                let plays: Vec<Value> = request["plays"].as_array().into_iter().flatten().filter_map(|p| {
                    let s = song_of(&p["track"])?;
                    let names: Vec<&str> = p["track"]["artists"].as_array().into_iter().flatten().filter_map(|a| a["name"].as_str()).collect();
                    let explicit = p["track"]["explicit"].as_bool().unwrap_or(false);
                    Some(json!({ "id": s.id, "title": s.title, "artists": s.artists, "names": names, "explicit": explicit, "art": s.art, "artist_id": s.artist_id, "ms": s.duration_ms.unwrap_or(0), "at": p["at"].as_u64()?, "phone": true }))
                }).collect();
                let file = self.file.with_file_name("phone-plays.json");
                let new = file.with_extension("json.new");
                let text = serde_json::to_string(&plays).ok()?;
                if std::fs::write(&new, text).and_then(|_| std::fs::rename(&new, &file)).is_err() {
                    return None;
                }
                json!({ "ok": true, "count": plays.len() })
            }
            "hello" => json!({ "name": std::env::var("COMPUTERNAME").unwrap_or("PC".into()), "version": version }),
            "version" => json!({ "version": version }),
            "state" => {
                i.told = Some(version);
                let (lists, liked) = i.lib.state();
                json!({ "version": version, "playlists": lists, "liked": liked })
            }
            "apply" => {
                // Something changed here since the phone looked: its writes would undo it.
                if i.told != Some(version) {
                    return None;
                }
                let mut lib = i.lib.clone();
                if lib.first {
                    // Kept for good: how this computer was before the phone's library took over.
                    let _ = std::fs::copy(&self.file, self.file.with_file_name(format!("library-before-phone-{}.json", now_ms())));
                }
                let made = lib.apply(request);
                lib.tidy();
                lib.last_sync = Some(now_ms());
                let after = lib.version();
                if after != version || i.lib.first {
                    lib.rev += 1;
                    // As it was before the phone's changes, should they ever need undoing.
                    let _ = std::fs::copy(&self.file, self.file.with_file_name("library-before-sync.json"));
                }
                if let Err(e) = self.save(&lib) {
                    i.trouble = Some(e);
                    return None;
                }
                i.lib = lib;
                i.told = Some(after);
                i.trouble = None;
                json!({ "made": made, "version": after })
            }
            _ => json!({ "error": "unknown" }),
        })
    }
}

/// This computer's addresses on the home network, leaving out virtual adapters'.
fn hosts() -> Vec<String> {
    let virtual_one = |n: &str| ["virtual", "vmware", "vbox", "hyper-v", "vethernet", "wsl", "docker", "bluetooth"].iter().any(|w| n.to_lowercase().contains(w));
    let found: Vec<String> = if_addrs::get_if_addrs()
        .unwrap_or_default()
        .into_iter()
        .filter(|i| !i.is_loopback() && !virtual_one(&i.name))
        .filter_map(|i| match i.ip() {
            std::net::IpAddr::V4(ip) if ip.is_private() => Some(ip.to_string()),
            _ => None,
        })
        .collect();
    if found.is_empty() { vec!["127.0.0.1".into()] } else { found }
}

// --- The key at rest: sealed by Windows, readable only by this user on this computer ---------------

pub(crate) fn dpapi(data: &[u8], protect: bool) -> Option<Vec<u8>> {
    use windows_sys::Win32::Foundation::LocalFree;
    use windows_sys::Win32::Security::Cryptography::{CryptProtectData, CryptUnprotectData, CRYPT_INTEGER_BLOB};
    let input = CRYPT_INTEGER_BLOB { cbData: data.len() as u32, pbData: data.as_ptr() as *mut u8 };
    let mut out = CRYPT_INTEGER_BLOB { cbData: 0, pbData: std::ptr::null_mut() };
    // SAFETY: both blobs outlive the call; Windows allocates the output, copied and then freed here.
    unsafe {
        let ok = if protect {
            CryptProtectData(&input, std::ptr::null(), std::ptr::null(), std::ptr::null(), std::ptr::null(), 1, &mut out)
        } else {
            CryptUnprotectData(&input, std::ptr::null_mut(), std::ptr::null(), std::ptr::null(), std::ptr::null(), 1, &mut out)
        };
        if ok == 0 || out.pbData.is_null() {
            return None;
        }
        let v = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
        LocalFree(out.pbData as _);
        Some(v)
    }
}
fn seal(key: &[u8]) -> Option<String> {
    dpapi(key, true).map(|v| base64::engine::general_purpose::STANDARD.encode(v))
}
fn unseal(text: &str) -> Option<Vec<u8>> {
    let v = base64::engine::general_purpose::STANDARD.decode(text).ok()?;
    dpapi(&v, false).filter(|k| k.len() == 32)
}
