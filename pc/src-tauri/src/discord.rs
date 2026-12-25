//! "Escuchando…" on the Discord profile: the song playing, sent to the Discord app open on this computer
//! through its local pipe. Nothing goes to Discord's servers from here, and nothing is posted anywhere.

use crate::player::Player;
use serde::Serialize;
use serde_json::{json, Value};
use std::fs::File;
use std::io::{Read, Write};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[derive(Clone, Serialize, Default)]
pub struct State {
    pub on: bool,
    /// The application's id in use, and whether it came from Shiny for PC.
    pub client: Option<String>,
    pub from_pc: bool,
    /// Discord is open and took the connection.
    pub connected: bool,
}

#[derive(Clone)]
pub struct Discord {
    state: Arc<Mutex<State>>,
}

/// The id Shiny for PC was set up with: only that field of its file is read.
fn pc_client() -> Option<String> {
    let path = std::path::PathBuf::from(std::env::var("APPDATA").ok()?).join("Shiny").join("discord.json");
    let v: Value = serde_json::from_str(&std::fs::read_to_string(path).ok()?).ok()?;
    v["client"].as_str().map(|s| s.trim().to_string()).filter(|s| s.len() >= 15 && s.chars().all(|c| c.is_ascii_digit()))
}

struct Pipe(File);

impl Pipe {
    fn open(client: &str) -> Option<Pipe> {
        for i in 0..10 {
            let Ok(f) = std::fs::OpenOptions::new().read(true).write(true).open(format!(r"\\.\pipe\discord-ipc-{i}")) else { continue };
            let mut p = Pipe(f);
            if p.send(0, &json!({ "v": 1, "client_id": client })).is_ok() {
                if let Some((_, ready)) = p.recv() {
                    if ready["evt"] == "READY" {
                        return Some(p);
                    }
                }
            }
        }
        None
    }

    fn send(&mut self, op: u32, body: &Value) -> std::io::Result<()> {
        let text = body.to_string();
        let mut frame = Vec::with_capacity(8 + text.len());
        frame.extend_from_slice(&op.to_le_bytes());
        frame.extend_from_slice(&(text.len() as u32).to_le_bytes());
        frame.extend_from_slice(text.as_bytes());
        self.0.write_all(&frame)?;
        self.0.flush()
    }

    fn recv(&mut self) -> Option<(u32, Value)> {
        let mut head = [0u8; 8];
        self.0.read_exact(&mut head).ok()?;
        let op = u32::from_le_bytes(head[..4].try_into().ok()?);
        let len = u32::from_le_bytes(head[4..].try_into().ok()?) as usize;
        if len > 1 << 20 {
            return None;
        }
        let mut body = vec![0u8; len];
        self.0.read_exact(&mut body).ok()?;
        Some((op, serde_json::from_slice(&body).unwrap_or(Value::Null)))
    }

    /// The activity shown, or none.
    fn activity(&mut self, activity: Option<Value>) -> bool {
        let nonce = format!("{}", SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0));
        let mut args = json!({ "pid": std::process::id() });
        if let Some(a) = activity {
            args["activity"] = a;
        }
        if self.send(1, &json!({ "cmd": "SET_ACTIVITY", "args": args, "nonce": nonce })).is_err() {
            return false;
        }
        // Its answer is read, so the pipe never fills.
        self.recv().is_some_and(|(op, _)| op == 1)
    }
}

impl Discord {
    pub fn start(player: Player) -> Discord {
        let client = pc_client();
        let d = Discord { state: Arc::new(Mutex::new(State { on: client.is_some(), from_pc: client.is_some(), client, connected: false })) };
        let me = d.clone();
        let _ = std::thread::Builder::new().name("shiny-discord".into()).spawn(move || me.run(player));
        d
    }

    pub fn state(&self) -> State {
        self.state.lock().unwrap().clone()
    }

    /// On or off, and the application's id typed in Ajustes (none goes back to Shiny for PC's).
    pub fn set(&self, on: bool, client: Option<String>) -> State {
        let mut s = self.state.lock().unwrap();
        s.on = on;
        let typed = client.map(|c| c.trim().to_string()).filter(|c| !c.is_empty());
        match typed {
            Some(c) => {
                s.client = Some(c);
                s.from_pc = false;
            }
            None => {
                s.client = pc_client();
                s.from_pc = s.client.is_some();
            }
        }
        s.clone()
    }

    fn run(&self, player: Player) {
        let mut pipe: Option<(String, Pipe)> = None;
        // What Discord shows now: (song id, playing, when it started), to send only on a change.
        let mut shown: Option<(String, bool, i64)> = None;
        let mut wait = 0u32;
        loop {
            std::thread::sleep(Duration::from_secs(2));
            let (on, client) = {
                let s = self.state.lock().unwrap();
                (s.on, s.client.clone())
            };
            // Off: the activity is taken away, and the pipe closed.
            let Some(client) = client.filter(|_| on) else {
                if let Some((_, mut p)) = pipe.take() {
                    p.activity(None);
                }
                shown = None;
                self.state.lock().unwrap().connected = false;
                continue;
            };
            if pipe.as_ref().is_some_and(|(c, _)| *c != client) {
                pipe = None;
                shown = None;
            }
            if pipe.is_none() {
                // Discord closed: tried again every 20 seconds, not every 2.
                if wait > 0 {
                    wait -= 1;
                    continue;
                }
                match Pipe::open(&client) {
                    Some(p) => pipe = Some((client.clone(), p)),
                    None => {
                        wait = 9;
                        self.state.lock().unwrap().connected = false;
                        continue;
                    }
                }
            }
            self.state.lock().unwrap().connected = true;

            let st = player.status();
            let song = st.index.and_then(|i| st.queue.get(i)).filter(|_| st.error.is_none());
            let now = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0);
            let started = now - st.position_ms as i64;
            let want = song.map(|s| (s.id.clone(), st.playing && !st.loading, started));
            // The same song still going at the same pace needs nothing new.
            let same = match (&shown, &want) {
                (Some(a), Some(b)) => a.0 == b.0 && a.1 == b.1 && (!b.1 || (a.2 - b.2).abs() < 3_000),
                (None, None) => true,
                _ => false,
            };
            if same {
                continue;
            }
            let activity = song.filter(|_| st.playing && !st.loading).map(|s| {
                let mut a = json!({
                    "type": 2,
                    "details": cut(&s.title),
                    "state": cut(&s.artists),
                    "status_display_type": 2,
                    "timestamps": { "start": started },
                    "assets": {},
                    "buttons": [{ "label": "Escuchar en YouTube Music", "url": format!("https://music.youtube.com/watch?v={}", s.id) }],
                });
                if st.duration_ms > 0 {
                    a["timestamps"]["end"] = json!(started + st.duration_ms as i64);
                }
                if let Some(art) = &s.art {
                    a["assets"]["large_image"] = json!(art);
                    a["assets"]["large_text"] = json!(cut(s.album.as_deref().unwrap_or(&s.title)));
                }
                a
            });
            let ok = pipe.as_mut().map(|(_, p)| p.activity(activity)).unwrap_or(false);
            if ok {
                shown = want;
            } else {
                pipe = None;
                shown = None;
            }
        }
    }
}

/// Discord takes 2 to 128 characters.
fn cut(s: &str) -> String {
    let mut t: String = s.chars().take(127).collect();
    while t.chars().count() < 2 {
        t.push(' ');
    }
    t
}
