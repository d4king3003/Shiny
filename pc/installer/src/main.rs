// Shiny's own installer: a square of the sea at night, one key, a bar that fills. It puts Shiny.exe in the
// user's own Programs folder (no administrator), makes its shortcuts, lists it in Windows' apps so it can be
// removed from Settings, and opens it. Shiny itself carries the way out (`Shiny.exe --uninstall`).
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use std::os::windows::process::CommandExt;
use std::path::PathBuf;
use tauri::{Emitter, Manager};

/// Shiny, built beforehand and carried whole.
static PAYLOAD: &[u8] = include_bytes!(env!("SHINY_PAYLOAD"));
const NO_WINDOW: u32 = 0x0800_0000;
const UNINSTALL_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\Shiny";

fn home() -> Result<PathBuf, String> {
    std::env::var("LOCALAPPDATA").map(|d| PathBuf::from(d).join("Programs").join("Shiny")).map_err(|_| "No se encontró la carpeta de programas".into())
}

fn quiet(program: &str, args: &[&str]) -> bool {
    std::process::Command::new(program).args(args).creation_flags(NO_WINDOW)
        .stdout(std::process::Stdio::null()).stderr(std::process::Stdio::null())
        .status().map(|s| s.success()).unwrap_or(false)
}

#[derive(Clone, serde::Serialize)]
struct Step { at: f64, said: &'static str }

#[tauri::command]
async fn install(app: tauri::AppHandle) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || put(&app)).await.map_err(|e| e.to_string())?
}

fn put(app: &tauri::AppHandle) -> Result<(), String> {
    let tell = |at: f64, said: &'static str| { let _ = app.emit("step", Step { at, said }); };
    let dir = home()?;
    std::fs::create_dir_all(&dir).map_err(|e| format!("No se pudo crear la carpeta: {e}"))?;
    let exe = dir.join("Shiny.exe");

    // Written beside and then put in its place, a little at a time so the bar can follow.
    tell(0.02, "Copiando Shiny…");
    let part = dir.join("Shiny.exe.part");
    {
        use std::io::Write;
        let mut f = std::fs::File::create(&part).map_err(|e| format!("No se pudo escribir: {e}"))?;
        let chunk = 1 << 19;
        for (i, piece) in PAYLOAD.chunks(chunk).enumerate() {
            f.write_all(piece).map_err(|e| format!("No se pudo escribir: {e}"))?;
            tell(0.02 + 0.78 * ((i + 1) * chunk).min(PAYLOAD.len()) as f64 / PAYLOAD.len() as f64, "Copiando Shiny…");
            std::thread::sleep(std::time::Duration::from_millis(12));
        }
        f.sync_all().ok();
    }
    if exe.exists() && std::fs::remove_file(&exe).is_err() {
        let _ = std::fs::remove_file(&part);
        return Err("Shiny está abierto. Ciérralo y vuelve a intentarlo.".into());
    }
    std::fs::rename(&part, &exe).map_err(|e| format!("No se pudo terminar de copiar: {e}"))?;

    tell(0.84, "Creando accesos directos…");
    let target = exe.display().to_string().replace('\'', "''");
    let script = format!(
        "$w = New-Object -ComObject WScript.Shell; foreach ($p in @([Environment]::GetFolderPath('Programs'), [Environment]::GetFolderPath('Desktop'))) {{ $s = $w.CreateShortcut((Join-Path $p 'Shiny.lnk')); $s.TargetPath = '{target}'; $s.WorkingDirectory = '{}'; $s.IconLocation = '{target},0'; $s.Description = 'Shiny'; $s.Save() }}",
        dir.display().to_string().replace('\'', "''"),
    );
    if !quiet("powershell", &["-NoProfile", "-NonInteractive", "-Command", &script]) {
        return Err("No se pudieron crear los accesos directos.".into());
    }

    tell(0.93, "Registrando en Windows…");
    let size = (PAYLOAD.len() / 1024).to_string();
    let uninstall = format!("\"{}\" --uninstall", exe.display());
    let version = env!("CARGO_PKG_VERSION");
    let icon = exe.display().to_string();
    let place = dir.display().to_string();
    for (name, kind, value) in [
        ("DisplayName", "REG_SZ", "Shiny"), ("DisplayVersion", "REG_SZ", version), ("Publisher", "REG_SZ", "d4king3003"),
        ("DisplayIcon", "REG_SZ", icon.as_str()), ("InstallLocation", "REG_SZ", place.as_str()), ("UninstallString", "REG_SZ", uninstall.as_str()),
        ("EstimatedSize", "REG_DWORD", size.as_str()), ("NoModify", "REG_DWORD", "1"), ("NoRepair", "REG_DWORD", "1"),
    ] {
        quiet("reg", &["add", UNINSTALL_KEY, "/v", name, "/t", kind, "/d", value, "/f"]);
    }
    tell(1.0, "Listo");
    Ok(())
}

/// Opens the Shiny just put in, and closes the installer.
#[tauri::command]
fn open(app: tauri::AppHandle) -> Result<(), String> {
    let exe = home()?.join("Shiny.exe");
    std::process::Command::new(&exe).current_dir(home()?).spawn().map_err(|e| format!("No se pudo abrir Shiny: {e}"))?;
    app.exit(0);
    Ok(())
}

fn main() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![install, open])
        .setup(|app| { if let Some(w) = app.get_webview_window("main") { let _ = w.set_focus(); } Ok(()) })
        .run(tauri::generate_context!())
        .expect("El instalador de Shiny no pudo abrir");
}
