// The installer carries Shiny inside it: SHINY_PAYLOAD names the built Shiny.exe.
fn main() {
    println!("cargo:rerun-if-env-changed=SHINY_PAYLOAD");
    if let Ok(p) = std::env::var("SHINY_PAYLOAD") {
        println!("cargo:rerun-if-changed={p}");
    }
    tauri_build::build()
}
