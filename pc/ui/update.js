// A newer Shiny on GitHub: told once a start, after the phone's UpdateSheet. The installed copy downloads its
// installer, checks it and starts it; the portable one opens the release page. "Omitir" keeps quiet about that version.
(() => {
  const { invoke } = window.shiny;
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const pill = (label, act, lit = false) => { const b = el("button", `pill${lit ? " lit" : ""}`, label); b.addEventListener("click", act); return b; };
  let about = { version: "", portable: false };
  const ready = invoke("about").then((a) => { about = a; return a; }).catch(() => about);

  function sheet(u) {
    if (document.querySelector(".update")) return;
    const box = el("aside", "update");
    const notes = el("p", "aside", (u.notes || "").replace(/\r/g, "").split("\n").filter((l) => l.trim().startsWith("-")).slice(0, 4).map((l) => l.trim().replace(/^-\s*/, "· ")).join("\n"));
    const keys = el("div", "keys-row"), said = el("p", "aside");
    const close = () => { box.classList.add("out"); setTimeout(() => box.remove(), 250); };
    const go = about.portable || !u.installer || !u.sha256
      ? pill("Descargar", () => { invoke("open_downloads", { page: u.page }); close(); }, true)
      : pill("Actualizar", async () => {
        go.disabled = true;
        go.textContent = "Descargando…";
        said.textContent = "Shiny se cerrará para instalar la versión nueva.";
        try { await invoke("update_install", { installer: u.installer, sha256: u.sha256 }); }
        catch (e) { go.disabled = false; go.textContent = "Reintentar"; said.textContent = String(e); }
      }, true);
    keys.append(go, pill("Después", close), pill("Omitir", () => { localStorage.setItem("shiny.skipVersion", u.version); close(); }));
    box.append(el("strong", null, `Shiny ${u.version} ya está aquí`), el("p", "aside", `Tienes la ${about.version}.`), notes, keys, said);
    document.body.append(box);
  }

  /** Asked from Ajustes too: there it also says when there's nothing new. */
  async function check(asked) {
    await ready;
    let u;
    try { u = await invoke("update_check"); } catch { if (asked) window.shiny.say?.("No se pudo consultar GitHub"); return; }
    if (!u) { if (asked) window.shiny.say?.(`Tienes la versión más nueva (${about.version})`); return; }
    if (!asked && localStorage.getItem("shiny.skipVersion") === u.version) return;
    sheet(u);
  }
  window.shiny.updates = { check: () => check(true), about: () => about };
  invoke("preview").then((p) => { if (!p) setTimeout(() => check(false), 8000); }).catch(() => {});
})();
