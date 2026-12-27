//! Windows' own spatial sound (Windows Sonic, Dolby Atmos for Headphones, DTS Headphone:X): whether it is
//! on for the computer's output. Read from Windows itself: its spatial audio client offers objects only
//! when a spatial format is turned on for that output. Only read, never changed.

use serde::Serialize;
use std::sync::atomic::{AtomicU8, Ordering};
use std::time::Duration;

/// 0 not known yet, 1 off, 2 on.
static STATE: AtomicU8 = AtomicU8::new(0);
/// Which format is on: 0 not known, 1 Windows Sonic, 2 Dolby Atmos for Headphones, 3 Dolby Atmos (speakers), 4 DTS, 5 another.
static FORMAT: AtomicU8 = AtomicU8::new(0);

#[derive(Clone, Serialize)]
pub struct Spatial {
    /// Windows' spatial sound is on for the output in use; none when Windows can't say.
    pub on: Option<bool>,
    /// The format Windows says is on: "Dolby Atmos", "Dolby Atmos for Headphones", "Windows Sonic", "DTS Headphone:X".
    pub format: Option<&'static str>,
}

pub fn state() -> Spatial {
    let on = match STATE.load(Ordering::Relaxed) { 1 => Some(false), 2 => Some(true), _ => None };
    let format = match (on, FORMAT.load(Ordering::Relaxed)) {
        (Some(true), 1) => Some("Windows Sonic"),
        (Some(true), 2) => Some("Dolby Atmos for Headphones"),
        (Some(true), 3) => Some("Dolby Atmos"),
        (Some(true), 4) => Some("DTS Headphone:X"),
        _ => None,
    };
    Spatial { on, format }
}

/// Looks again every few seconds (headphones come and go, the setting changes), on a thread of its own.
pub fn watch() {
    let _ = std::thread::Builder::new().name("shiny-spatial".into()).spawn(|| loop {
        STATE.store(match read() { Some(true) => 2, Some(false) => 1, None => 0 }, Ordering::Relaxed);
        FORMAT.store(format().unwrap_or(0), Ordering::Relaxed);
        std::thread::sleep(Duration::from_secs(3));
    });
}

#[cfg(windows)]
fn read() -> Option<bool> {
    use windows::Win32::Media::Audio::{eConsole, eRender, IMMDeviceEnumerator, ISpatialAudioClient, MMDeviceEnumerator};
    use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_ALL, CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED};
    unsafe {
        // Already set up on this thread (or set up otherwise) is fine: the next calls work either way.
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let devices: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL).ok()?;
        let device = devices.GetDefaultAudioEndpoint(eRender, eConsole).ok()?;
        // Without a spatial format, Windows has no spatial client for the output, or one with no objects.
        let client: ISpatialAudioClient = match device.Activate(CLSCTX_INPROC_SERVER, None) {
            Ok(c) => c,
            Err(_) => return Some(false),
        };
        Some(client.GetMaxDynamicObjectCount().map(|n| n > 0).unwrap_or(false))
    }
}

#[cfg(not(windows))]
fn read() -> Option<bool> {
    None
}

/// Which spatial format Windows has on for the default output, as Windows' own device setting says.
#[cfg(windows)]
fn format() -> Option<u8> {
    use windows::Media::Audio::{SpatialAudioDeviceConfiguration, SpatialAudioFormatSubtype};
    use windows::Media::Devices::{AudioDeviceRole, MediaDevice};
    let id = MediaDevice::GetDefaultAudioRenderId(AudioDeviceRole::Default).ok()?;
    let config = SpatialAudioDeviceConfiguration::GetForDeviceId(&id).ok()?;
    let active = config.ActiveSpatialAudioFormat().ok()?.to_string().to_lowercase();
    if active.is_empty() {
        return None;
    }
    let is = |f: windows::core::Result<windows::core::HSTRING>| f.map(|s| s.to_string().to_lowercase() == active).unwrap_or(false);
    Some(if is(SpatialAudioFormatSubtype::DolbyAtmosForHeadphones()) {
        2
    } else if is(SpatialAudioFormatSubtype::DolbyAtmosForHomeTheater()) || is(SpatialAudioFormatSubtype::DolbyAtmosForSpeakers()) {
        3
    } else if is(SpatialAudioFormatSubtype::WindowsSonic()) {
        1
    } else if is(SpatialAudioFormatSubtype::DTSHeadphoneX()) || is(SpatialAudioFormatSubtype::DTSXUltra()) {
        4
    } else {
        5
    })
}

#[cfg(not(windows))]
fn format() -> Option<u8> {
    None
}

/// Opens Windows' sound settings, where spatial sound is turned on for each output.
pub fn open_settings() {
    #[cfg(windows)]
    let _ = std::process::Command::new("explorer.exe").arg("ms-settings:sound").spawn();
}

#[cfg(test)]
mod tests {
    /// Reads this computer's setting; run by hand with --ignored.
    #[test]
    #[ignore]
    fn reads_windows() {
        println!("spatial: {:?} format: {:?}", super::read(), super::format());
    }
}
