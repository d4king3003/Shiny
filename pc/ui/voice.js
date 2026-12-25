// Desktop mode's Discord: who's in your voice channel, and mute, deafen, share and leave.
// Connected only while it's open.
(() => {
  const { invoke } = window.shiny;
  const { icon } = window.ShinyIcons;
  const box = document.getElementById("d-voice"), opener = document.getElementById("d-voice-open");
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };

  let shown = false, view = null, showing = false, drawn = "", rows = new Map();

  function key(mark, title, what, red) {
    const b = el("button", `key${red ? " red" : ""}`);
    b.title = title;
    b.setAttribute("aria-label", title);
    b.innerHTML = icon(mark);
    b.addEventListener("click", () => invoke("voice_act", { what }));
    return b;
  }
  function link(text, act, cls = "") { const b = el("button", `v-link ${cls}`, text); b.addEventListener("click", act); return b; }

  function person(m) {
    const r = el("div", "v-who"), img = el("img");
    img.alt = "";
    img.src = `http://media.localhost/img?u=${encodeURIComponent(m.avatar)}`;
    r.append(img, el("span", null, m.name));
    if (m.muted) r.insertAdjacentHTML("beforeend", icon("micOff"));
    if (m.deafened) r.insertAdjacentHTML("beforeend", icon("headOff"));
    rows.set(m.id, r);
    return r;
  }

  function linked(v) {
    const parts = [el("h3", null, v.channel ?? "Discord"), el("p", v.channel == null ? "" : "good", v.channel == null ? "No estás en un canal de voz" : "Voz conectada")];
    if (v.members.length) { const list = el("div", "v-people"); list.append(...v.members.map(person)); parts.push(list); }
    if (v.said) parts.push(el("p", "bad", v.said));
    if (v.can_control) {
      const keys = el("div", "v-keys");
      keys.append(key(v.muted ? "micOff" : "mic", v.muted ? "Activar el micrófono" : "Silenciar el micrófono", "mute", v.muted), key(v.deafened ? "headOff" : "head", v.deafened ? "Volver a oír" : "Ensordecer", "deafen", v.deafened));
      if (v.channel != null && v.can_share) keys.append(key("share", "Compartir pantalla", "share"));
      if (v.channel != null) keys.append(key("leave", "Salir del canal", "leave", true));
      parts.push(keys);
    } else parts.push(el("p", null, "Discord solo dejó mirar."));
    if (!v.can_share) parts.push(link("Permitir compartir pantalla", () => invoke("voice_connect", { client: "", secret: "" }), "share"));
    const mine = link("Mostrar lo que escucho", async () => { showing = (await window.shiny.discordShow({ on: !showing })).on; paint(true); });
    mine.append(el("i", showing ? "on" : ""));
    parts.push(mine, link("Desconectar Discord", () => invoke("voice_forget")));
    return parts;
  }

  function signIn(v) {
    const field = (name, type, value) => { const l = el("label", null, name), i = el("input"); i.type = type; i.value = value; i.spellcheck = false; i.autocomplete = "off"; l.append(i); return [l, i]; };
    let known = v.client;
    if (!known) try { known = JSON.parse(localStorage.getItem("shiny.discord") || "null")?.client; } catch { /* none kept */ }
    // A kept ID is never shown: an empty field keeps it.
    const [idBox, id] = field("Client ID", "text", "");
    if (known) id.placeholder = "Client ID guardado";
    const [secretBox, secret] = field(v.client ? "Client Secret (vacío: el guardado)" : "Client Secret", "password", "");
    const go = el("button", "v-go", "Conectar");
    const send = () => { invoke("voice_connect", { client: id.value.trim() || (v.client ? "" : known ?? ""), secret: secret.value.trim() }); secret.value = ""; };
    go.addEventListener("click", send);
    for (const i of [id, secret]) i.addEventListener("keydown", (e) => { if (e.key === "Enter") send(); });
    const parts = [el("h3", null, "Conectar Discord"), el("p", null, "De tu aplicación en el portal de Discord, en OAuth2. Ahí, en Redirects, debe estar http://127.0.0.1:8898/callback"), idBox, secretBox, go];
    if (v.said) parts.push(el("p", "bad", v.said));
    return parts;
  }

  function paint(again) {
    const v = view;
    if (!v) return;
    // Who speaks changes many times a minute: only their ring is touched.
    const now = JSON.stringify({ ...v, speaking: null });
    if (again || now !== drawn) {
      drawn = now;
      rows = new Map();
      box.replaceChildren(...(v.linked ? linked(v) : v.busy ? [el("p", null, v.said ?? "Conectando…")] : signIn(v)));
    }
    for (const [id, r] of rows) r.classList.toggle("talking", v.speaking.includes(id));
  }

  /** Opens or puts away the panel; with nothing said, whether it's open. */
  window.shiny.voice = (on) => {
    if (on == null || on === shown) return shown;
    shown = on;
    box.classList.toggle("away", !on);
    opener.classList.toggle("lit", on);
    if (!on) { invoke("voice_close"); return shown; }
    window.shiny.discordShow().then((s) => { showing = s.on; paint(true); }).catch(() => {});
    const channel = new window.__TAURI__.core.Channel();
    channel.onmessage = (v) => { view = v; if (shown) paint(); };
    invoke("voice_open", { onChange: channel });
    return shown;
  };
  opener.addEventListener("click", () => window.shiny.voice(!shown));
})();
