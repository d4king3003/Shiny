//! The voice channel of the Discord open on this computer: who's in it and who speaks, and mute, deafen, share and
//! leave. Over Discord's local pipe, with the listener's own application, whose ID, secret and permission are kept
//! sealed by Windows. One thread owns the pipe, and only while the panel is open.

use crate::sync::dpapi;
use base64::Engine;
use serde::Serialize;
use serde_json::{json, Value};
use std::collections::{BTreeSet, HashMap, VecDeque};
use std::fs::File;
use std::io::{Read, Write};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

const REDIRECT: &str = "http://127.0.0.1:8898/callback";
const PIPE: &str = r"\\.\pipe\discord-ipc-";
const IN_CHANNEL: [&str; 5] = ["VOICE_STATE_CREATE", "VOICE_STATE_UPDATE", "VOICE_STATE_DELETE", "SPEAKING_START", "SPEAKING_STOP"];

#[derive(Clone, Serialize, PartialEq, Debug)]
pub struct Member {
    id: String,
    name: String,
    avatar: String,
    muted: bool,
    deafened: bool,
}

#[derive(Clone, Serialize, Default, Debug)]
pub struct View {
    linked: bool,
    busy: bool,
    said: Option<String>,
    /// The application's ID kept from last time; the secret never leaves here.
    client: Option<String>,
    channel: Option<String>,
    members: Vec<Member>,
    speaking: BTreeSet<String>,
    muted: bool,
    deafened: bool,
    /// Whether Discord let Shiny mute and leave, and not only look.
    can_control: bool,
    can_share: bool,
}

/// The application's ID, secret and permission, each sealed for this user of this computer.
struct Secrets {
    path: PathBuf,
    values: HashMap<String, String>,
}

impl Secrets {
    fn open(path: PathBuf) -> Secrets {
        let b64 = base64::engine::general_purpose::STANDARD;
        let kept: HashMap<String, String> = std::fs::read_to_string(&path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default();
        let values = kept
            .into_iter()
            .filter_map(|(k, v)| Some((k, String::from_utf8(dpapi(&b64.decode(v).ok()?, false)?).ok()?)))
            .collect();
        Secrets { path, values }
    }
    fn get(&self, name: &str) -> Option<String> {
        self.values.get(name).cloned()
    }
    fn set(&mut self, name: &str, value: Option<&str>) {
        match value {
            Some(v) => self.values.insert(name.into(), v.into()),
            None => self.values.remove(name),
        };
        let b64 = base64::engine::general_purpose::STANDARD;
        let sealed: HashMap<&String, String> = self.values.iter().filter_map(|(k, v)| Some((k, b64.encode(dpapi(v.as_bytes(), true)?)))).collect();
        let part = self.path.with_extension("part");
        if std::fs::write(&part, json!(sealed).to_string()).is_ok() {
            let _ = std::fs::rename(&part, &self.path);
        }
    }
}

type Tell = Arc<dyn Fn(&View) + Send + Sync>;
/// Asks Discord for a permission with these fields; its status and answer.
type Token = Arc<dyn Fn(&[(&str, String)]) -> Result<(u16, Value), String> + Send + Sync>;

struct Shared {
    secrets: Mutex<Secrets>,
    view: Mutex<View>,
    tell: Mutex<Option<Tell>>,
    token: Token,
    pipe: String,
}

struct Running {
    stop: Arc<AtomicBool>,
    asked: Arc<Mutex<VecDeque<(String, Value)>>>,
}

pub struct Voice {
    shared: Arc<Shared>,
    running: Mutex<Option<Running>>,
}

impl Voice {
    pub fn new(dir: PathBuf) -> Voice {
        Voice::with(dir, PIPE, Arc::new(ask_token))
    }

    fn with(dir: PathBuf, pipe: &str, token: Token) -> Voice {
        let secrets = Secrets::open(dir.join("discord.json"));
        let view = View { client: secrets.get("client"), ..View::default() };
        Voice {
            shared: Arc::new(Shared { secrets: Mutex::new(secrets), view: Mutex::new(view), tell: Mutex::new(None), token, pipe: pipe.into() }),
            running: Mutex::new(None),
        }
    }

    /// The panel has opened: back in without asking, when it was linked before.
    pub fn open(&self, tell: Tell) {
        *self.shared.tell.lock().unwrap() = Some(tell);
        if self.shared.secrets.lock().unwrap().get("refresh").is_some() {
            self.start(false);
        } else {
            self.shared.show(|_| {});
        }
    }

    pub fn close(&self) {
        *self.shared.tell.lock().unwrap() = None;
        self.halt();
    }

    fn halt(&self) {
        if let Some(r) = self.running.lock().unwrap().take() {
            r.stop.store(true, Ordering::SeqCst);
        }
    }

    /// Links the listener's application. An empty secret is the one kept; an empty ID, the same.
    pub fn connect(&self, client: &str, secret: &str) {
        let problem = {
            let mut s = self.shared.secrets.lock().unwrap();
            let id = Some(client.trim().to_string()).filter(|c| !c.is_empty()).or(s.get("client")).unwrap_or_default();
            let key = Some(secret.trim().to_string()).filter(|c| !c.is_empty()).or(s.get("secret")).unwrap_or_default();
            if !(15..=22).contains(&id.len()) || !id.bytes().all(|b| b.is_ascii_digit()) {
                Some("El Client ID son solo números.")
            } else if key.len() < 20 {
                Some("Falta el Client Secret.")
            } else {
                // Another application's permission is no use with this one.
                if s.get("client").as_deref() != Some(&id) {
                    s.set("refresh", None);
                }
                s.set("client", Some(&id));
                s.set("secret", Some(&key));
                None
            }
        };
        match problem {
            Some(p) => self.shared.show(|v| *v = View { said: Some(p.into()), ..View::default() }),
            None => self.start(true),
        }
    }

    pub fn forget(&self) {
        self.halt();
        {
            let mut s = self.shared.secrets.lock().unwrap();
            for name in ["client", "secret", "refresh"] {
                s.set(name, None);
            }
        }
        self.shared.show(|v| *v = View { said: Some("Desconectado.".into()), ..View::default() });
    }

    /// mute, deafen, leave or share.
    pub fn act(&self, what: &str) {
        let v = self.shared.view.lock().unwrap().clone();
        let (cmd, args) = match what {
            "mute" => ("SET_VOICE_SETTINGS", json!({ "mute": !v.muted })),
            "deafen" => ("SET_VOICE_SETTINGS", json!({ "deaf": !v.deafened })),
            "leave" => ("SELECT_VOICE_CHANNEL", json!({ "channel_id": null })),
            // Discord's own window asks what to show.
            "share" => ("TOGGLE_SCREENSHARE", json!({})),
            _ => return,
        };
        if let Some(r) = self.running.lock().unwrap().as_ref() {
            r.asked.lock().unwrap().push_back((cmd.into(), args));
        }
    }

    fn start(&self, authorize: bool) {
        self.halt();
        let r = Running { stop: Arc::new(AtomicBool::new(false)), asked: Arc::default() };
        self.shared.show(|v| *v = View { busy: true, said: Some("Conectando con Discord…".into()), ..View::default() });
        let mut session = Session { shared: self.shared.clone(), stop: r.stop.clone(), asked: r.asked.clone(), pipe: None, channel: None, nonce: 0 };
        *self.running.lock().unwrap() = Some(r);
        let _ = std::thread::Builder::new().name("shiny-voice".into()).spawn(move || {
            if let Err(e) = session.run(authorize) {
                session.show(|v| *v = View { said: Some(e), ..View::default() });
            }
        });
    }
}

impl Shared {
    fn show(&self, change: impl FnOnce(&mut View)) {
        let client = self.secrets.lock().unwrap().get("client");
        let now = {
            let mut v = self.view.lock().unwrap();
            change(&mut v);
            v.client = client;
            v.clone()
        };
        let tell = self.tell.lock().unwrap().clone();
        if let Some(t) = tell {
            t(&now);
        }
    }
}

/// Discord's own answer to a permission asked for or renewed.
fn ask_token(fields: &[(&str, String)]) -> Result<(u16, Value), String> {
    let fields: Vec<(String, String)> = fields.iter().map(|(k, v)| (k.to_string(), v.clone())).collect();
    tauri::async_runtime::block_on(async move {
        let r = reqwest::Client::new()
            .post("https://discord.com/api/oauth2/token")
            .timeout(Duration::from_secs(20))
            .form(&fields)
            .send()
            .await
            .map_err(|_| "Sin conexión con Discord.".to_string())?;
        let status = r.status().as_u16();
        Ok((status, r.json().await.unwrap_or(Value::Null)))
    })
}

struct Session {
    shared: Arc<Shared>,
    stop: Arc<AtomicBool>,
    asked: Arc<Mutex<VecDeque<(String, Value)>>>,
    pipe: Option<File>,
    channel: Option<String>,
    nonce: u64,
}

const GONE: &str = "Discord se cerró.";

impl Session {
    fn stopped(&self) -> bool {
        self.stop.load(Ordering::SeqCst)
    }
    fn show(&self, change: impl FnOnce(&mut View)) {
        if !self.stopped() {
            self.shared.show(change);
        }
    }

    fn run(&mut self, authorize: bool) -> Result<(), String> {
        let found = (0..10).find_map(|i| std::fs::OpenOptions::new().read(true).write(true).open(format!("{}{i}", self.shared.pipe)).ok());
        self.pipe = Some(found.ok_or("Abre Discord de escritorio.")?);
        let client = self.shared.secrets.lock().unwrap().get("client").unwrap_or_default();
        self.write(0, &json!({ "v": 1, "client_id": client }))?;
        self.next(15, |f| f["evt"] == "READY")?;
        let scopes = self.sign_in(authorize, &client)?;
        let has = |s: &str| scopes.split(' ').any(|x| x == s);
        let (control, share) = (has("rpc.voice.write"), has("rpc.screenshare.write"));
        self.show(|v| *v = View { linked: true, can_control: control, can_share: share, ..View::default() });
        self.command("SUBSCRIBE", json!({}), Some("VOICE_CHANNEL_SELECT"))?;
        self.command("SUBSCRIBE", json!({}), Some("VOICE_SETTINGS_UPDATE"))?;
        self.command("GET_VOICE_SETTINGS", json!({}), None)?;
        self.command("GET_SELECTED_VOICE_CHANNEL", json!({}), None)?;
        while !self.stopped() {
            loop {
                let Some((cmd, args)) = self.asked.lock().unwrap().pop_front() else { break };
                self.command(&cmd, args, None)?;
            }
            match self.read()? {
                Some(f) => self.take(&f)?,
                None => std::thread::sleep(Duration::from_millis(40)),
            }
        }
        Ok(())
    }

    /// The scopes that the permission that came back holds.
    fn sign_in(&mut self, authorize: bool, client: &str) -> Result<String, String> {
        let token = if authorize {
            self.show(|v| v.said = Some("Mira Discord y pulsa Autorizar.".into()));
            // Refused for a scope: less is asked for. Looking alone is still worth having.
            let wants: [&[&str]; 3] = [
                &["rpc", "rpc.voice.read", "rpc.voice.write", "rpc.screenshare.write"],
                &["rpc", "rpc.voice.read", "rpc.voice.write"],
                &["rpc", "rpc.voice.read"],
            ];
            let mut code = Err(String::new());
            for scopes in wants {
                self.command("AUTHORIZE", json!({ "client_id": client, "scopes": scopes }), None)?;
                code = self.next(180, |f| f["cmd"] == "AUTHORIZE");
                match &code {
                    Err(e) if e.to_lowercase().contains("scope") => continue,
                    _ => break,
                }
            }
            let code = code?["data"]["code"].as_str().ok_or("Discord no dio permiso.")?.to_string();
            self.token(client, vec![("grant_type", "authorization_code".into()), ("code", code), ("redirect_uri", REDIRECT.into())])?
        } else {
            let refresh = self.shared.secrets.lock().unwrap().get("refresh").ok_or("Conecta Discord primero.")?;
            self.token(client, vec![("grant_type", "refresh_token".into()), ("refresh_token", refresh)])?
        };
        self.command("AUTHENTICATE", json!({ "access_token": token["access_token"] }), None)?;
        self.next(15, |f| f["cmd"] == "AUTHENTICATE")?;
        Ok(token["scope"].as_str().unwrap_or_default().to_string())
    }

    fn token(&self, client: &str, mut fields: Vec<(&str, String)>) -> Result<Value, String> {
        fields.push(("client_id", client.into()));
        fields.push(("client_secret", self.shared.secrets.lock().unwrap().get("secret").unwrap_or_default()));
        let (status, answer) = (self.shared.token)(&fields)?;
        let mut s = self.shared.secrets.lock().unwrap();
        if status != 200 {
            // A permission that Discord no longer takes is let go, so the listener is asked again.
            if answer["error"] == "invalid_grant" {
                s.set("refresh", None);
            }
            return Err(if status == 401 { "El Client Secret no es de esta aplicación.".into() } else { format!("Discord no aceptó la conexión ({status}).") });
        }
        if let Some(r) = answer["refresh_token"].as_str() {
            s.set("refresh", Some(r));
        }
        Ok(answer)
    }

    fn take(&mut self, f: &Value) -> Result<(), String> {
        let data = &f["data"];
        if f["evt"] == "ERROR" {
            let why = data["message"].as_str().unwrap_or_default().to_string();
            self.show(|v| v.said = Some(format!("Discord no dejó hacerlo: {why}")));
            return Ok(());
        }
        let settings = |v: &mut View| {
            let deaf = data["deaf"] == true;
            v.muted = deaf || data["mute"] == true;
            v.deafened = deaf;
        };
        let user = data["user_id"].as_str().map(String::from);
        match (f["cmd"].as_str().unwrap_or_default(), f["evt"].as_str().unwrap_or_default()) {
            ("GET_SELECTED_VOICE_CHANNEL", _) => self.arrived(data)?,
            ("GET_VOICE_SETTINGS" | "SET_VOICE_SETTINGS", _) | ("DISPATCH", "VOICE_SETTINGS_UPDATE") => self.show(settings),
            ("DISPATCH", "VOICE_CHANNEL_SELECT") => self.command("GET_SELECTED_VOICE_CHANNEL", json!({}), None)?,
            ("DISPATCH", "VOICE_STATE_CREATE" | "VOICE_STATE_UPDATE") => {
                if let Some(who) = member(data) {
                    self.show(|v| match v.members.iter_mut().find(|m| m.id == who.id) {
                        Some(m) => *m = who,
                        None => v.members.push(who),
                    });
                }
            }
            ("DISPATCH", "VOICE_STATE_DELETE") => {
                if let Some(who) = member(data) {
                    self.show(|v| {
                        v.members.retain(|m| m.id != who.id);
                        v.speaking.remove(&who.id);
                    });
                }
            }
            ("DISPATCH", "SPEAKING_START") => self.show(|v| v.speaking.extend(user)),
            ("DISPATCH", "SPEAKING_STOP") => self.show(|v| v.speaking.retain(|u| Some(u) != user.as_ref())),
            _ => {}
        }
        Ok(())
    }

    fn arrived(&mut self, data: &Value) -> Result<(), String> {
        let id = data["id"].as_str().map(String::from);
        if id != self.channel {
            for (which, on) in [(self.channel.take(), false), (id.clone(), true)] {
                let Some(c) = which else { continue };
                for e in IN_CHANNEL {
                    self.command(if on { "SUBSCRIBE" } else { "UNSUBSCRIBE" }, json!({ "channel_id": c }), Some(e))?;
                }
            }
            self.channel = id.clone();
        }
        let people = data["voice_states"].as_array().map(|a| a.iter().filter_map(member).collect()).unwrap_or_default();
        let name = id.map(|_| data["name"].as_str().filter(|n| !n.trim().is_empty()).unwrap_or("Llamada").to_string());
        self.show(|v| {
            v.said = None;
            v.channel = name;
            v.members = people;
            v.speaking.clear();
        });
        Ok(())
    }

    // --- The wire: eight bytes (what kind, how long), then JSON ---------------------------------------

    fn command(&mut self, cmd: &str, args: Value, event: Option<&str>) -> Result<(), String> {
        self.nonce += 1;
        let mut o = json!({ "cmd": cmd, "args": args, "nonce": self.nonce.to_string() });
        if let Some(e) = event {
            o["evt"] = json!(e);
        }
        self.write(1, &o)
    }

    /// The first frame that [wanted] takes, within [seconds].
    fn next(&mut self, seconds: u64, wanted: impl Fn(&Value) -> bool) -> Result<Value, String> {
        let end = Instant::now() + Duration::from_secs(seconds);
        while !self.stopped() && Instant::now() < end {
            match self.read()? {
                None => std::thread::sleep(Duration::from_millis(40)),
                Some(f) if f["evt"] == "ERROR" => return Err(format!("Discord: {}", f["data"]["message"].as_str().unwrap_or_default())),
                Some(f) if wanted(&f) => return Ok(f),
                Some(_) => {}
            }
        }
        Err("Discord no contestó.".into())
    }

    fn write(&mut self, op: u32, body: &Value) -> Result<(), String> {
        let text = body.to_string();
        let mut frame = Vec::with_capacity(8 + text.len());
        frame.extend_from_slice(&op.to_le_bytes());
        frame.extend_from_slice(&(text.len() as u32).to_le_bytes());
        frame.extend_from_slice(text.as_bytes());
        self.pipe.as_mut().ok_or(GONE)?.write_all(&frame).map_err(|_| GONE.to_string())
    }

    /// A whole frame when one has begun to arrive; none when there's nothing, without waiting.
    fn read(&mut self) -> Result<Option<Value>, String> {
        use std::os::windows::io::AsRawHandle;
        use windows_sys::Win32::System::Pipes::PeekNamedPipe;
        let pipe = self.pipe.as_mut().ok_or(GONE)?;
        let mut ready = 0u32;
        // SAFETY: the handle is the open file's own, and the count outlives the call.
        let ok = unsafe { PeekNamedPipe(pipe.as_raw_handle() as _, std::ptr::null_mut(), 0, std::ptr::null_mut(), &mut ready, std::ptr::null_mut()) };
        if ok == 0 {
            return Err(GONE.into());
        }
        if ready < 8 {
            return Ok(None);
        }
        let mut head = [0u8; 8];
        pipe.read_exact(&mut head).map_err(|_| GONE.to_string())?;
        let op = u32::from_le_bytes(head[..4].try_into().unwrap());
        let len = u32::from_le_bytes(head[4..].try_into().unwrap()) as usize;
        if len > 4_000_000 {
            return Err("Discord mandó algo que no se entiende.".into());
        }
        let mut body = vec![0u8; len];
        pipe.read_exact(&mut body).map_err(|_| GONE.to_string())?;
        let o: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
        match op {
            2 => Err(format!("Discord cerró la conexión: {}", o["message"].as_str().unwrap_or_default())),
            3 => self.write(4, &o).map(|_| None),
            _ => Ok(Some(o)),
        }
    }
}

/// One of a voice channel's people, as the channel and the voice state events give them.
fn member(o: &Value) -> Option<Member> {
    let user = &o["user"];
    let id = user["id"].as_str().filter(|i| !i.is_empty() && i.bytes().all(|b| b.is_ascii_digit()))?;
    let avatar = match user["avatar"].as_str().filter(|h| !h.is_empty() && h.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')) {
        Some(hash) => format!("https://cdn.discordapp.com/avatars/{id}/{hash}.png?size=64"),
        None => format!("https://cdn.discordapp.com/embed/avatars/{}.png", (id.parse::<u64>().ok()? >> 22) % 6),
    };
    let is = |k: &str| o["voice_state"][k] == true;
    let deafened = is("deaf") || is("self_deaf");
    let muted = deafened || is("mute") || is("self_mute") || is("suppress");
    let name = o["nick"].as_str().or(user["username"].as_str()).unwrap_or_default();
    Some(Member { id: id.into(), name: name.into(), avatar, muted, deafened })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::windows::io::FromRawHandle;
    use windows_sys::Win32::System::Pipes::{ConnectNamedPipe, CreateNamedPipeW};

    /// A Discord of our own at the other end of a pipe: links, shows a channel, hears a mute, and closes.
    #[test]
    fn a_whole_visit() {
        let name = format!(r"\\.\pipe\shiny-test-{}-", std::process::id());
        let wide: Vec<u16> = format!("{name}0\0").encode_utf16().collect();
        // SAFETY: a plain duplex pipe, its name ended with a zero; the file owns the handle.
        let handle = unsafe { CreateNamedPipeW(wide.as_ptr(), 3, 0, 1, 65536, 65536, 0, std::ptr::null()) } as usize;
        let server = std::thread::spawn(move || {
            unsafe { ConnectNamedPipe(handle as _, std::ptr::null_mut()) };
            let mut f = unsafe { File::from_raw_handle(handle as _) };
            let mut heard = Vec::new();
            loop {
                let mut head = [0u8; 8];
                if f.read_exact(&mut head).is_err() {
                    return heard;
                }
                let mut body = vec![0u8; u32::from_le_bytes(head[4..].try_into().unwrap()) as usize];
                f.read_exact(&mut body).unwrap();
                let o: Value = serde_json::from_slice(&body).unwrap();
                let cmd = o["cmd"].as_str().unwrap_or("HELLO").to_string();
                let person = |id: &str, nick: &str, mute: bool| json!({ "nick": nick, "user": { "id": id, "username": "u", "avatar": null }, "voice_state": { "self_mute": mute } });
                let answers = match cmd.as_str() {
                    "HELLO" => vec![json!({ "cmd": "DISPATCH", "evt": "READY" })],
                    // The first asking is refused for its scope, and less is asked for.
                    "AUTHORIZE" if o["args"]["scopes"].as_array().unwrap().len() == 4 => vec![json!({ "cmd": "AUTHORIZE", "evt": "ERROR", "data": { "message": "Invalid scope" } })],
                    "AUTHORIZE" => vec![json!({ "cmd": "AUTHORIZE", "data": { "code": "abc" } })],
                    "AUTHENTICATE" => vec![json!({ "cmd": "AUTHENTICATE", "data": {} })],
                    "GET_SELECTED_VOICE_CHANNEL" => vec![
                        json!({ "cmd": cmd, "data": { "id": "9", "name": "Sala", "voice_states": [person("4194304", "Uno", false)] } }),
                        json!({ "cmd": "DISPATCH", "evt": "VOICE_STATE_CREATE", "data": person("8388608", "Dos", true) }),
                        json!({ "cmd": "DISPATCH", "evt": "SPEAKING_START", "data": { "user_id": "4194304" } }),
                    ],
                    "SET_VOICE_SETTINGS" => vec![json!({ "cmd": cmd, "data": { "mute": o["args"]["mute"], "deaf": false } })],
                    _ => vec![],
                };
                heard.push(cmd);
                for a in answers {
                    let t = a.to_string();
                    let mut frame = 1u32.to_le_bytes().to_vec();
                    frame.extend_from_slice(&(t.len() as u32).to_le_bytes());
                    frame.extend_from_slice(t.as_bytes());
                    f.write_all(&frame).unwrap();
                }
            }
        });
        let dir = std::env::temp_dir().join(format!("shiny-voice-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let token: Token = Arc::new(|f| {
            assert!(f.iter().any(|(k, v)| *k == "code" && v == "abc"));
            Ok((200, json!({ "access_token": "t", "refresh_token": "r-value", "scope": "rpc rpc.voice.read rpc.voice.write" })))
        });
        let voice = Voice::with(dir.clone(), &name, token);
        let last: Arc<Mutex<View>> = Arc::default();
        let kept = last.clone();
        voice.open(Arc::new(move |v| *kept.lock().unwrap() = v.clone()));
        voice.connect("12", "x");
        assert_eq!(last.lock().unwrap().said.as_deref(), Some("El Client ID son solo números."));
        voice.connect("123456789012345678", "a-secret-that-is-only-for-this-test");
        let until = |what: &str, ok: &dyn Fn(&View) -> bool| {
            for _ in 0..200 {
                if ok(&last.lock().unwrap()) {
                    return;
                }
                std::thread::sleep(Duration::from_millis(20));
            }
            panic!("{what}: {:?}", last.lock().unwrap());
        };
        until("the channel", &|v| v.linked && v.can_control && !v.can_share && v.channel.as_deref() == Some("Sala") && v.members.len() == 2 && v.speaking.contains("4194304"));
        assert!(last.lock().unwrap().members[1].muted);
        voice.act("mute");
        until("muted", &|v| v.muted);
        // What's kept is sealed: nothing of it can be read in the file, and it opens again here.
        let file = std::fs::read_to_string(dir.join("discord.json")).unwrap();
        assert!(!file.contains("r-value") && !file.contains("a-secret"));
        assert_eq!(Secrets::open(dir.join("discord.json")).get("refresh").as_deref(), Some("r-value"));
        voice.close();
        assert!(server.join().unwrap().contains(&"SUBSCRIBE".to_string()));
        voice.forget();
        assert!(Secrets::open(dir.join("discord.json")).values.is_empty());
        let _ = std::fs::remove_dir_all(dir);
    }
}
