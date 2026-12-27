const { invoke } = window.__TAURI__.core;

const $ = (id) => document.getElementById(id);
let shown = { id: null, queueKey: "", index: null };
// Where the progress line is held, while it's dragged.
let held = null;

// Only what changed is touched: every write to the page can make it draw again.
const put = (el, text) => { if (el.textContent !== text) el.textContent = text; };

const clock = (ms) => {
  const s = Math.max(0, Math.floor((ms || 0) / 1000));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
};

/** Shiny's own lossless mark: one bold wave, crossed by a fine one (Lossless) or two (Hi-Res). In the text's colour. */
const WAVE = {
  bold: "M1.5 10C3.25 6.33 5 3 6.75 3C8.5 3 10.25 6.33 12 10C13.75 13.67 15.5 17 17.25 17C19 17 20.75 13.67 22.5 10",
  fine: "M1.5 10C2.38 7.91 3.25 6 4.12 6C5 6 5.88 7.91 6.75 10C7.62 12.09 8.5 14 9.38 14C10.25 14 11.12 12.09 12 10C12.88 7.91 13.75 6 14.62 6C15.5 6 16.38 7.91 17.25 10C18.12 12.09 19 14 19.88 14C20.75 14 21.62 12.09 22.5 10",
  finer: "M1.5 10C2.08 8.74 2.67 7.6 3.25 7.6C3.83 7.6 4.42 8.74 5 10C5.58 11.26 6.17 12.4 6.75 12.4C7.33 12.4 7.92 11.26 8.5 10C9.08 8.74 9.67 7.6 10.25 7.6C10.83 7.6 11.42 8.74 12 10C12.58 11.26 13.17 12.4 13.75 12.4C14.33 12.4 14.92 11.26 15.5 10C16.08 8.74 16.67 7.6 17.25 7.6C17.83 7.6 18.42 8.74 19 10C19.58 11.26 20.17 12.4 20.75 12.4C21.33 12.4 21.92 11.26 22.5 10",
};
function waveSvg(hi) {
  return `<svg class="wave" viewBox="0 0 24 20" fill="none" stroke="currentColor" stroke-linecap="round" aria-hidden="true"><path d="${WAVE.fine}" stroke-width="1.1" opacity=".8"/>${hi ? `<path d="${WAVE.finer}" stroke-width=".8" opacity=".6"/>` : ""}<path d="${WAVE.bold}" stroke-width="2.4"/></svg>`;
}
/** The mark and its words: "Lossless", or "Hi-Res Lossless" past CD's 16 bits and 48 kHz. [short] says only "Hi-Res" for rows. */
function hqBadge(tier, short) {
  const hi = tier === "Hi-Res";
  const b = document.createElement("b");
  b.className = hi ? "hq hi" : "hq";
  b.innerHTML = waveSvg(hi);
  b.append(hi ? (short === false ? "Hi-Res Lossless" : "Hi-Res") : "Lossless");
  b.title = hi ? "Hi-Res Lossless" : "Lossless";
  return b;
}
/** What the playing file holds, in words: what the label says and what's under it. Never more than the file says. */
function qualityWords(q, ms) {
  if (!q) return null;
  const khz = `${(q.rate / 1000).toFixed(1).replace(/\.0$/, "")} kHz`;
  const kbps = !q.lossless && ms > 1000 ? `${Math.round((q.bytes * 8) / ms)} kbps` : null;
  const parts = [q.codec, q.bits && q.lossless ? `${q.bits} bits` : null, kbps, khz].filter(Boolean);
  // The mixer runs at CD rate: said so, rather than let a Hi-Res mark promise more than reaches the ears.
  const out = q.rate !== 44100 ? " · sale a 44.1 kHz" : "";
  return { tier: q.tier, line: parts.join(" · "), tip: parts.join(" · ") + out };
}
window.ShinyQuality = { badge: hqBadge, words: qualityWords, wave: waveSvg };

// Windows' own spatial sound (Windows Sonic, Dolby Atmos for Headphones…): on, off or not known, read every few seconds.
let spatialOn = null, spatialFormat = null;
async function readSpatial() {
  try { const s = await invoke("spatial_state"); spatialOn = s.on; spatialFormat = s.format || null; } catch { spatialOn = null; spatialFormat = null; }
}
readSpatial();
setInterval(readSpatial, 4000);

/** What really plays, in a capital line: "HI-RES LOSSLESS", "LOSSLESS" or "AAC 128 KBPS". */
function chainLabel(q, ms) {
  if (q.lossless) return q.tier === "Hi-Res" ? "HI-RES LOSSLESS" : "LOSSLESS";
  const kbps = ms > 1000 ? Math.round((q.bytes * 8) / ms) : null;
  return [q.codec.toUpperCase(), kbps ? `${kbps} KBPS` : null].filter(Boolean).join(" ");
}

/** The chain from the file to the speakers, told section by section; nothing beyond what's measured. */
async function chainDetail(st) {
  const q = st.quality;
  if (!q || !window.shiny.modal) return;
  let out = null;
  try { out = await invoke("outputs"); } catch {}
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const khz = (hz) => `${(hz / 1000).toFixed(1).replace(/\.0$/, "")} kHz`;
  const kbps = !q.lossless && st.duration_ms > 1000 ? `${Math.round((q.bytes * 8) / st.duration_ms)} kbps` : null;
  const width = ["No", "Poco", "Medio", "Mucho"][Math.round((st.width || 0) * 3)];
  const eq = window.shiny.sound?.eq?.();
  const sections = [
    ["Lo que suena", [
      ["Origen", st.from_file ? `Tu archivo: ${st.from_file}` : (st.queue[st.index]?.id?.startsWith("file:") ? "Tu archivo" : "YouTube Music")],
      ["Formato", q.codec],
      ["Profundidad", q.bits ? `${q.bits} bits` : null],
      ["Frecuencia", khz(q.rate)],
      ["Tasa", kbps],
      ["Calidad", q.tier ? (q.tier === "Hi-Res" ? "Hi-Res Lossless" : "Lossless") : "Con pérdida"],
    ]],
    ["Decodificación", [
      ["Decodificador", "Symphonia, dentro de Shiny"],
      ["Muestras", "32 bits de coma flotante"],
    ]],
    ["Salida", [
      ["Mezclador", `${khz(44100)} estéreo${q.rate !== 44100 ? ` (el archivo viene a ${khz(q.rate)})` : ""}`],
      ["Dispositivo", out?.current || null],
      ["Ecualizador", eq?.on ? eq.preset : "Apagado"],
      ["Estéreo amplio", width],
    ]],
    ["Audio espacial", [
      ["Windows", spatialOn == null ? "No se pudo saber" : spatialOn ? (spatialFormat ? `${spatialFormat}, activado para esta salida` : "Activado para esta salida") : "Apagado"],
      ["La canción", spatialOn ? "Estéreo: Windows la convierte en sonido espacial" : null],
    ]],
  ];
  window.shiny.modal(chainLabel(q, st.duration_ms), (box) => {
    box.classList.add("chain-box");
    for (const [title, rows] of sections) {
      box.append(el("h3", "chain-head", title));
      const dl = el("dl", "chain-rows");
      for (const [k, v] of rows) if (v) dl.append(el("dt", null, k), el("dd", null, v));
      box.append(dl);
    }
    const open = el("button", "pill", "Ajustes de sonido de Windows");
    open.addEventListener("click", () => invoke("open_sound_settings").catch(() => {}));
    const keys = el("div", "keys-row");
    keys.append(open);
    box.append(keys);
  });
}

/** Windows spatial sound on: SPATIAL AUDIO, lit; off: STEREO, dim, unless that mark is turned off. */
function spatialBadge() {
  if (spatialOn !== true && window.shiny.sound?.stereoBadge?.() === false) return null;
  const b = document.createElement("button");
  b.className = spatialOn ? "chain lit spatial-pill" : "chain dim";
  // The format's name as Windows gives it ("Dolby Atmos", "Windows Sonic"), on glass; Shiny's own mark beside it.
  const name = !spatialOn ? "STEREO" : /Dolby Atmos/.test(spatialFormat || "") ? "Dolby Atmos" : spatialFormat === "Windows Sonic" ? "Windows Sonic" : spatialFormat ? spatialFormat : "SPATIAL AUDIO";
  if (spatialOn) b.innerHTML = '<svg class="spatial-mark" viewBox="0 0 24 20" fill="none" stroke="currentColor" stroke-linecap="round"><circle cx="12" cy="10" r="2.2" fill="currentColor" stroke="none"/><path d="M7.6 5.6a6.2 6.2 0 0 0 0 8.8M16.4 5.6a6.2 6.2 0 0 1 0 8.8" stroke-width="1.6"/><path d="M4.4 2.6a10.6 10.6 0 0 0 0 14.8M19.6 2.6a10.6 10.6 0 0 1 0 14.8" stroke-width="1.1" opacity=".7"/></svg>';
  b.append(name);
  b.title = spatialOn
    ? `Windows está aplicando ${spatialFormat || "audio espacial"} a esta salida: convierte la canción estéreo en sonido espacial. Es Windows quien lo hace, no la canción.`
    : "Sonido estéreo. El audio espacial se activa en los ajustes de sonido de Windows.";
  b.addEventListener("click", () => invoke("open_sound_settings").catch(() => {}));
  return b;
}

/**
 * Under the timeline, as on the phone: "Mejorando la calidad" while the song opens, kept a little after,
 * then its mark and word when lossless, else what the file is, dim. A touch opens where it comes from.
 */
let underKey = "", underHeld = 0;
function underBar(st, q) {
  const box = $("under-bar");
  const opening = !!st.loading && (st.position_ms ?? 0) < 2000;
  if (opening) underHeld = performance.now() + 2600;
  const state = !st.queue?.length || st.index == null ? "none" : opening || performance.now() < underHeld ? "up" : q?.tier ? (q.tier === "Hi-Res" ? "hi" : "lo") : q ? "plain" : "none";
  const key = `${state}|${st.index}|${q?.tip}`;
  if (key === underKey) return;
  underKey = key;
  box.className = "under-bar" + (state === "up" ? " up dim" : state === "plain" ? " dim" : "");
  box.hidden = state === "none";
  if (state === "up") { box.innerHTML = waveSvg(q?.tier === "Hi-Res"); box.append("Mejorando la calidad"); }
  else if (state === "hi" || state === "lo") { box.innerHTML = waveSvg(state === "hi"); box.append(state === "hi" ? "Hi-Res Lossless" : "Lossless"); }
  else if (state === "plain") box.textContent = chainLabel(st.quality, st.duration_ms);
  box.title = "Ver de dónde sale y cómo llega a tus oídos";
  box.onclick = () => chainDetail(window.shiny.last || st);
}

/** The quality and spatial pills of [st]'s song in the box [id]; with [withFrom], "desde tu archivo" after them. */
function fillHq(id, st, withFrom) {
  const line = $(id);
  if (!line) return;
  const q = qualityWords(st.quality, st.duration_ms);
  const chain = document.createElement("button");
  chain.className = q?.tier ? "chain lit" : "chain";
  // Lossless: the mark and its words on glass; otherwise what the file is, in plain capitals.
  if (q?.tier) { chain.innerHTML = waveSvg(q.tier === "Hi-Res"); chain.append(q.tier === "Hi-Res" ? "Hi-Res Lossless" : "Lossless"); }
  else if (q) chain.textContent = chainLabel(st.quality, st.duration_ms);
  chain.title = "Ver de dónde sale y cómo llega a tus oídos";
  chain.addEventListener("click", () => chainDetail(window.shiny.last || st));
  const room = spatialBadge();
  const from = withFrom && st.from_file ? Object.assign(document.createElement("span"), { className: "chain-from", textContent: "desde tu archivo" }) : null;
  // Windows' Dolby Atmos stays whatever the song: it's the computer's, not the file's.
  const parts = (q ? [chain, room, from] : [spatialOn ? room : null]).filter(Boolean);
  line.replaceChildren(...parts);
  line.title = q?.tip ?? "";
  line.hidden = !parts.length;
}

/** Desktop mode's pills under the card's artist: called with each status there too, since the main view rests while it's open. */
function deskHq(st) {
  const q = qualityWords(st.quality, st.duration_ms);
  const key = `${st.index}|${q?.tip}|${spatialOn}|${spatialFormat}|${window.shiny.sound?.stereoBadge?.()}`;
  if (key === deskHq.key) return;
  deskHq.key = key;
  fillHq("d-hq", st, false);
}
window.ShinyQuality.desk = deskHq;

function row(song, onClick) {
  const li = document.createElement("li");
  const img = document.createElement("img");
  img.loading = "lazy";
  if (song.art) img.src = song.art;
  const words = document.createElement("div");
  const name = document.createElement("div");
  name.className = "name";
  name.textContent = song.title;
  const by = document.createElement("div");
  by.className = "by";
  by.textContent = [song.artists, song.album].filter(Boolean).join(" · ");
  if (song.explicit) { const e = document.createElement("b"); e.className = "explicit"; e.textContent = "E"; e.title = "Explícita"; by.prepend(e); }
  if (song.quality) by.prepend(hqBadge(song.quality));
  words.append(name, by);
  const dur = document.createElement("div");
  dur.className = "dur";
  dur.textContent = song.duration_ms ? clock(song.duration_ms) : "";
  const more = document.createElement("button");
  more.className = "more";
  more.textContent = "⋯";
  more.title = "Más opciones";
  more.addEventListener("click", (e) => { e.stopPropagation(); window.shiny.menu?.(song, e, li.menuExtra); });
  li.addEventListener("contextmenu", (e) => { e.preventDefault(); window.shiny.menu?.(song, e, li.menuExtra); });
  li.append(img, words, dur, more);
  li.dataset.id = song.id;
  li.tabIndex = 0;
  li.setAttribute("role", "button");
  li.setAttribute("aria-label", `${song.title}, ${song.artists}`);
  li.addEventListener("click", onClick);
  li.addEventListener("keydown", (e) => {
    if (e.key === "Enter") { e.preventDefault(); onClick(); }
  });
  return li;
}

// The window's own line: moved by it, and its three keys.
{
  const win = window.__TAURI__.window?.getCurrentWindow();
  if (win) {
    $("win-min").addEventListener("click", () => win.minimize());
    $("win-max").addEventListener("click", () => win.toggleMaximize());
    $("win-close").addEventListener("click", () => win.close());
    const look = async () => { const big = await win.isMaximized(); $("caption").classList.toggle("big", big); $("win-max").title = big ? "Restaurar" : "Maximizar"; };
    let soon = 0;
    addEventListener("resize", () => { clearTimeout(soon); soon = setTimeout(look, 120); });
    look();
  }
}
$("toggle").addEventListener("click", () => invoke("toggle"));
$("next").addEventListener("click", () => invoke("next"));
$("prev").addEventListener("click", () => invoke("previous"));
const paintVolume = () => $("volume").style.setProperty("--at", `${$("volume").value * 100}%`);
const setVolume = (volume) => { $("volume").value = volume; paintVolume(); invoke("set_volume", { volume: Number(volume) }); if (window.shiny.last) window.shiny.last.volume = Number(volume); };
$("volume").addEventListener("input", (e) => setVolume(e.target.value));

document.addEventListener("keydown", (e) => {
  if (e.target.tagName === "INPUT" && e.target.type !== "range") return;
  if (e.code === "Space") { e.preventDefault(); invoke("toggle"); }
  if (e.code === "ArrowRight" && e.ctrlKey) invoke("next");
  if (e.code === "ArrowLeft" && e.ctrlKey) invoke("previous");
});

function render(st) {
  const song = st.index != null ? st.queue[st.index] : null;

  if ((song?.id ?? null) !== shown.id) {
    shown.id = song?.id ?? null;
    $("title").textContent = song ? song.title : "Elige algo que escuchar";
    $("artist").textContent = song ? song.artists : "";
    if (song?.art) {
      $("art").src = song.art;
      $("backdrop").style.backgroundImage = `url("${song.art}")`;
      $("backdrop").classList.add("on");
    } else {
      $("art").removeAttribute("src");
      $("backdrop").classList.remove("on");
    }
  }
  // The file's own quality, once it's open: a mark in the bar for lossless ones, the numbers on Now Playing.
  const q = qualityWords(st.quality, st.duration_ms), qKey = `${q?.tip}|${spatialOn}|${spatialFormat}|${st.from_file}|${window.shiny.sound?.stereoBadge?.()}`;
  if (qKey !== shown.quality) {
    shown.quality = qKey;
    const mark = $("hq");
    mark.replaceChildren(...(q?.tier ? [hqBadge(q.tier)] : []));
    mark.hidden = !q?.tier;
    mark.title = q?.tip ?? "";
    fillHq("now-hq", st, true);
    deskHq.key = null;
    deskHq(st);
  }
  underBar(st, q);
  if (st.error) put($("artist"), st.error);
  else if (song) put($("artist"), song.artists);

  const toggle = $("toggle");
  toggle.classList.toggle("playing", st.playing);
  toggle.title = st.playing ? "Pausar" : "Reproducir";
  toggle.classList.toggle("busy", st.loading);

  if (held == null) put($("at"), clock(st.position_ms));
  put($("length"), clock(st.duration_ms));
  // Moved once a second, on the graphics card alone.
  const part = st.duration_ms ? Math.min(1, st.position_ms / st.duration_ms) : 0;
  const scale = `scaleX(${part.toFixed(3)})`;
  if (held == null && $("fill").style.transform !== scale) $("fill").style.transform = scale;

  // What comes after the song, redrawn only when it changes.
  const queueKey = st.queue.map((s) => s.id).join(",");
  if (queueKey !== shown.queueKey || st.index !== shown.index) {
    shown.queueKey = queueKey;
    shown.index = st.index;
    const after = st.index != null ? st.queue.slice(st.index + 1) : [];
    $("queue").replaceChildren(...after.map((s, i) => {
      const li = row(s, () => invoke("jump", { index: st.index + 1 + i, id: s.id }));
      li.menuExtra = [{ label: "Quitar de la fila", act: () => invoke("unqueue", { index: st.index + 1 + i }) }];
      return li;
    }));
  }
  mark(song?.id ?? null);
}

// The playing song stands out wherever it's listed.
let marked = undefined;
function mark(id, force) {
  if (id === marked && !force) return;
  marked = id;
  for (const li of document.querySelectorAll("#list li.current")) li.classList.remove("current");
  if (id) for (const li of document.querySelectorAll(`:is(#page, #now) li[data-id="${CSS.escape(id)}"]`)) li.classList.add("current");
}

// Shared with the desk: who else wants each status, and how often it's asked for.
window.shiny = { invoke, clock, row, put, listeners: [], every: 1000, last: null, mark: () => mark(marked, true), render, volume: setVolume };

// The colour of the app: the listener's own, lifted when it's too dark to be read on black.
{
  const parts = (hex) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
  const light = (rgb) => { const [r, g, b] = rgb.map((v) => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
  let rgb = [232, 162, 92];
  const colour = {
    first: "#e8a25c",
    get: () => { const c = localStorage.getItem("shiny.colour"); return /^#[0-9a-f]{6}$/i.test(c || "") ? c.toLowerCase() : colour.first; },
    set(hex) { localStorage.setItem("shiny.colour", hex); colour.apply(); colour.changed?.(); },
    apply() {
      rgb = parts(colour.get());
      while (light(rgb) < 0.13) rgb = rgb.map((v) => Math.round(v + (255 - v) * 0.12));
      document.documentElement.style.setProperty("--glow", `rgb(${rgb.join(", ")})`);
    },
    /** For what is drawn by hand. */
    rgba: (alpha) => `rgba(${rgb.join(", ")}, ${alpha})`,
  };
  window.shiny.colour = colour;
  colour.apply();
}

// How pictures are shown, as the phone's "Color": all in black and white, all in colour, or Shiny PC's own
// mix (covers in colour, artists in black and white). Kept on <html> for the style sheet.
{
  const LOOKS = ["mono", "mixed", "colour"];
  const look = {
    get: () => {
      const v = localStorage.getItem("shiny.look");
      return LOOKS.includes(v) ? v : localStorage.getItem("shiny.mastColour") === "1" ? "colour" : "mixed";
    },
    set(v) { if (LOOKS.includes(v)) { localStorage.setItem("shiny.look", v); look.apply(); } },
    apply() { document.documentElement.dataset.look = look.get(); },
  };
  window.shiny.look = look;
  look.apply();
}

// The song's place: pressed, or dragged and let go.
const place = (e) => {
  const box = $("track").getBoundingClientRect(), length = window.shiny.last.duration_ms;
  held = Math.max(0, Math.min(1, (e.clientX - box.left) / box.width));
  $("fill").style.transform = `scaleX(${held})`;
  put($("at"), clock(held * length));
};
$("track").addEventListener("pointerdown", (e) => { if (window.shiny.last?.duration_ms) { $("track").setPointerCapture(e.pointerId); place(e); } });
$("track").addEventListener("pointermove", (e) => { if (held != null) place(e); });
$("track").addEventListener("pointercancel", () => { held = null; });
$("track").addEventListener("pointerup", () => {
  if (held == null) return;
  const st = window.shiny.last, ms = Math.round(held * st.duration_ms);
  held = null;
  st.position_ms = ms;
  invoke("seek", { ms });
});

async function tick() {
  try {
    const st = await invoke("status");
    window.shiny.last = st;
    // The volume key shows the volume the sound really has, whoever changed it.
    if (!$("volume").matches(":active") && Math.abs($("volume").value - st.volume) > 0.005) { $("volume").value = st.volume; paintVolume(); }
    if (!document.getElementById("list").hidden) render(st);
    for (const fn of window.shiny.listeners) fn(st);
  } catch (_) {}
  setTimeout(tick, document.hidden ? 2000 : window.shiny.every);
}

(async () => {
  const st = await invoke("status");
  $("volume").value = st.volume;
  paintVolume();
  tick();
})();
