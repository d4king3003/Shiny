// A newer Shiny on GitHub: told once a start, after the phone's UpdateSheet. The installed copy downloads its
// installer, checks it and starts it; the portable one opens the release page. "Omitir" keeps quiet about that version.
(() => {
  const { invoke } = window.shiny;
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const pill = (label, act, lit = false) => { const b = el("button", `pill${lit ? " lit" : ""}`, label); b.addEventListener("click", act); return b; };
  let about = { version: "", portable: false };
  const ready = invoke("about").then((a) => { about = a; return a; }).catch(() => about);

  /** The first four changes the notes give for the PC: under a "## PC" or "## Windows" heading and its "###" parts,
   * or, when no heading names either, those not under the phone's. Each one's bold name, else its first sentence. */
  function pcNotes(text) {
    const phone = /tel[eé]fono|android|phone|m[oó]vil/i, pc = /\bpc\b|windows|escritorio|desktop/i;
    const lines = (text || "").replace(/\r/g, "").split("\n");
    const named = lines.some((l) => /^#{1,2}\s/.test(l) && pc.test(l));
    let top = "", out = [];
    for (const l of lines) {
      const h = l.match(/^(#+)\s*(.*)$/);
      if (h) { if (h[1].length <= 2) top = h[2]; continue; }
      const b = l.trim().match(/^[-*]\s+(.*)$/);
      if (!b || (named ? !pc.test(top) : phone.test(top))) continue;
      const bold = b[1].match(/^\*\*(.+?)\*\*/);
      const said = (bold ? bold[1] : b[1].split(/(?<=\.)\s/)[0]).replace(/\*\*|`/g, "").replace(/\[([^\]]+)\]\([^)]*\)/g, "$1").replace(/[:.\s]+$/, "");
      if (said && !out.includes(said)) out.push(said);
    }
    return out.slice(0, 4).map((s) => `· ${s}`);
  }

  function sheet(u) {
    if (document.querySelector(".update")) return;
    const box = el("aside", "update");
    const notes = el("p", "aside", pcNotes(u.notes).join("\n"));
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
