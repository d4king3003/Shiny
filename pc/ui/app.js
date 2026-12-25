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

/** The mark of a file whose codec keeps every bit: "Lossless", or "Hi-Res" past CD's 16 bits and 48 kHz. */
function hqBadge(tier) {
  const b = document.createElement("b");
  b.className = tier === "Hi-Res" ? "hq hi" : "hq";
  b.innerHTML = '<svg viewBox="0 0 16 8" aria-hidden="true"><path d="M0.5 4h2l1.5-3 2 6 2-6 2 6 1.5-3h4"/></svg>';
  b.append(tier === "Hi-Res" ? "Hi-Res" : "Lossless");
  b.title = tier === "Hi-Res" ? "Hi-Res Lossless" : "Lossless";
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
window.ShinyQuality = { badge: hqBadge, words: qualityWords };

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
  const q = qualityWords(st.quality, st.duration_ms), qKey = q ? q.tip : "";
  if (qKey !== shown.quality) {
    shown.quality = qKey;
    const mark = $("hq");
    mark.replaceChildren(...(q?.tier ? [hqBadge(q.tier)] : []));
    mark.hidden = !q?.tier;
    mark.title = q?.tip ?? "";
    const line = $("now-hq");
    line.replaceChildren(...(q ? [...(q.tier ? [hqBadge(q.tier)] : []), q.line] : []));
    line.title = q?.tip ?? "";
    line.hidden = !q;
  }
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
