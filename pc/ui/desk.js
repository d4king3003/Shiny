// Desktop mode, as Shiny for PC's: the clock, what's next, the covers and the words over the song's video.
(() => {
  const { invoke, clock, put } = window.shiny;
  const { icon, setIcon } = window.ShinyIcons;
  const Words = window.ShinyWords;
  const $ = (id) => document.getElementById(id);
  const MEDIA = "http://media.localhost";
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const setSrc = (img, url) => { if (url) { if (img.getAttribute("src") !== url) img.src = url; } else img.removeAttribute("src"); };
  const kept = (key, fallback) => localStorage.getItem(`shiny.${key}`) ?? fallback;
  const keep = (key, value) => localStorage.setItem(`shiny.${key}`, String(value));

  const desk = $("desk"), list = $("list"), stage = $("d-stage");
  const videos = [$("d-video-a"), $("d-video-b")];

  let song = null, queue = [], at = -1;
  let base = { pos: 0, at: 0, playing: false, dur: 0 };
  let running = false;

  // What was chosen last time.
  let wordsOn, look, covers, side, film, clear, screen;
  function recall() {
    wordsOn = kept("deskWords", "1") !== "0";
    look = kept("deskLook", "Stage");
    covers = Number(kept("covers", 1));
    side = covers === 0 ? 1 : covers;
    film = kept("deskVideo", "1") !== "0";
    clear = kept("deskClear", "0") === "1";
    screen = localStorage.getItem("shiny.deskScreen") == null ? null : Number(kept("deskScreen"));
  }
  recall();

  // --- Opening and closing -------------------------------------------------------------------

  function fit() {
    const k = Math.min(innerWidth / 1920, innerHeight / 1080);
    stage.style.transform = `translate(-50%, -50%) scale(${k})`;
  }

  function open() {
    if (!desk.hidden) return;
    window.shiny.closeNow?.();
    list.hidden = true;
    desk.hidden = false;
    invoke("fullscreen", { on: true, screen });
    window.shiny.every = 500;
    song = undefined;
    queueKey = "";
    recall();
    fit();
    lightSet = ShinyLight.settings();
    layout(false);
    running = true;
    lastDraw = 0;
    if (window.shiny.last) apply(window.shiny.last);
    lightChanged();
    if (lightSet.on) light.paint();
    slow();
    requestAnimationFrame(draw);
  }

  function close() {
    if (desk.hidden) return;
    desk.hidden = true;
    list.hidden = false;
    invoke("fullscreen", { on: false });
    window.shiny.every = 1000;
    running = false;
    // The videos let go of what they hold: nothing plays or stays in memory behind the list.
    for (const v of videos) { v.oncanplay = null; v.pause(); v.removeAttribute("src"); v.load(); v.classList.remove("on"); }
    song = undefined;
    shut();
    $("d-queue-list").replaceChildren();
    for (const c of cards.values()) c.remove();
    cards.clear();
    if (window.shiny.last) window.shiny.render(window.shiny.last);
  }
  /** Puts away whatever is open over the covers. */
  function shut() {
    pop(null);
    $("d-search").hidden = true;
    artist(null);
    window.shiny.voice(false);
  }

  $("open-desk").addEventListener("click", open);
  addEventListener("resize", () => { if (!desk.hidden) fit(); });
  document.addEventListener("keydown", (e) => {
    if (desk.hidden) return;
    const typing = e.target.tagName === "INPUT";
    if (e.code === "Escape") {
      if (popped) pop(null);
      else if (!$("d-search").hidden) $("d-search").hidden = true;
      else if (who) artist(null);
      else if (mine) lists(null);
      else if (window.shiny.voice()) window.shiny.voice(false);
      else close();
      return;
    }
    if (typing) return;
    if (e.code === "ArrowRight" && !e.ctrlKey) seek(now() + 5000);
    if (e.code === "ArrowLeft" && !e.ctrlKey) seek(now() - 5000);
  });

  function seek(ms) {
    ms = Math.max(0, Math.min(base.dur, Math.round(ms)));
    base = { ...base, pos: ms, at: performance.now() };
    invoke("seek", { ms });
  }

  /** The song's place now, carried on between the player's answers. */
  function now() {
    const p = base.pos + (base.playing ? performance.now() - base.at : 0);
    return base.dur ? Math.min(p, base.dur) : p;
  }

  // --- The light and the cover's colours ----------------------------------------------------

  const light = ShinyLight.create($("d-light"));
  let lightSet = ShinyLight.settings();
  light.set(lightSet);
  const rgb = (c) => `rgb(${c[0] | 0} ${c[1] | 0} ${c[2] | 0})`;
  function tone() {
    light.colours().slice(0, 3).forEach((c, i) => desk.style.setProperty(i ? `--tone-${i + 1}` : "--tone", rgb(c)));
  }
  function lightChanged() {
    ShinyLight.save(lightSet);
    light.set(lightSet);
    tone();
    $("d-light").classList.toggle("off", !lightSet.on);
    if (popped === "light" || popped === "more") draws[popped]();
  }

  // --- Pieces ------------------------------------------------------------------------------------

  /** The artists' names of a song's line, each to be pressed. */
  const namesOf = (line) => (line || "").split(/, (?!The )| y /).map((s) => s.trim()).filter(Boolean);
  function names(box, s) {
    const all = namesOf(s?.artists);
    box.replaceChildren(...all.flatMap((name, i) => {
      const b = el("button", null, name);
      b.addEventListener("click", (e) => { e.stopPropagation(); artist(name, i === 0 ? s.artist_id : null, all); });
      return i ? [document.createTextNode(", "), b] : [b];
    }));
  }

  /** A thin track that can be pressed or dragged. */
  function track(box, move, done) {
    const fill = el("i");
    box.append(fill);
    let held = false, last = 0;
    const set = (f) => { fill.style.transform = `scaleX(${Math.max(0, Math.min(1, f)).toFixed(4)})`; };
    const from = (e) => { const r = box.getBoundingClientRect(); last = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)); set(last); move?.(last); };
    box.addEventListener("pointerdown", (e) => { held = true; box.setPointerCapture(e.pointerId); from(e); });
    box.addEventListener("pointermove", (e) => { if (held) from(e); });
    box.addEventListener("pointerup", () => { if (held) { held = false; done?.(last); } });
    box.addEventListener("pointercancel", () => { held = false; });
    return { set: (f) => { if (!held) set(f); }, at: () => (held ? last : null) };
  }

  /** A row with a cover, a title and a line under it. */
  function row({ art, title, line, explicit, round }, act) {
    const r = el("div", `d-row${round ? " round" : ""}`);
    r.tabIndex = 0;
    r.setAttribute("role", "button");
    const words = el("div", "row-words"), under = el("span", null, line || "");
    if (explicit) under.prepend(el("b", "explicit", "E"));
    words.append(el("strong", null, title), under);
    if (art) { const i = el("img"); i.loading = "lazy"; i.alt = ""; i.src = art; r.append(i); }
    else { const b = el("div", "blank-art"); b.innerHTML = icon("lists"); r.append(b); }
    r.append(words);
    r.addEventListener("click", act);
    r.addEventListener("keydown", (e) => { if (e.key === "Enter" && e.target === r) act(); });
    return r;
  }
  function key(mark, title, act, cls = "key") {
    const b = el("button", cls);
    b.title = title;
    b.setAttribute("aria-label", title);
    b.innerHTML = icon(mark);
    b.addEventListener("click", (e) => { e.stopPropagation(); act(e); });
    return b;
  }
  const replay = (e, cls) => { e.classList.remove(cls); void e.offsetWidth; e.classList.add(cls); };
  const play = (songs, i = 0) => invoke("play", { queue: songs, index: i });

  /** Lifts and leans after the pointer while it's over. */
  function leaning(zone, moved, rest) {
    const s = { over: false, x: 0, y: 0, lift: 0, lx: 0, ly: 0 };
    zone.addEventListener("pointerenter", () => { s.over = true; });
    zone.addEventListener("pointerleave", () => { s.over = false; });
    zone.addEventListener("pointermove", (e) => {
      const b = zone.getBoundingClientRect();
      s.x = Math.max(-1, Math.min(1, ((e.clientX - b.left) / b.width) * 2 - 1));
      s.y = Math.max(-1, Math.min(1, ((e.clientY - b.top) / b.height) * 2 - 1));
    });
    const paint = () => { moved.style.transform = `perspective(1000px) rotateY(${(rest + s.lx * 18).toFixed(2)}deg) rotateX(${(-s.ly * 12).toFixed(2)}deg) scale(${(1 + 0.07 * s.lift).toFixed(4)})`; };
    paint();
    return (dt) => {
      const e = Math.min(1, dt / 0.1), [l, x, y] = s.over ? [1, s.x, s.y] : [0, 0, 0];
      if (Math.abs(l - s.lift) + Math.abs(x - s.lx) + Math.abs(y - s.ly) < 0.002) return;
      s.lift += (l - s.lift) * e; s.lx += (x - s.lx) * e; s.ly += (y - s.ly) * e;
      paint();
    };
  }
  const leans = [leaning($("d-clock"), $("d-clock"), 0), leaning($("d-cc"), $("d-cc"), 13)];

  // --- The clock ---------------------------------------------------------------------------------

  /** One figure, its line 12 wide inside a box of 54 by 270. */
  function figure(c) {
    const l = 6, r = 48, t = 6, b = 264, mid = 21, top = t + mid, low = b - mid;
    let d = "";
    const move = (x, y) => { d += `M${x} ${y}`; }, to = (x, y) => { d += `L${x} ${y}`; };
    const arc = (y, from, sweep, start) => {
      const p = (a) => [(27 + mid * Math.cos((a * Math.PI) / 180)).toFixed(2), (y + mid * Math.sin((a * Math.PI) / 180)).toFixed(2)];
      const [x0, y0] = p(from), [x1, y1] = p(from + sweep);
      d += `${start ? "M" : "L"}${x0} ${y0}A${mid} ${mid} 0 0 ${sweep > 0 ? 1 : 0} ${x1} ${y1}`;
    };
    switch (c) {
      case ":": return `<svg viewBox="0 0 14 270" width="14"><circle cx="7" cy="95" r="7"/><circle cx="7" cy="185" r="7"/></svg>`;
      case "0": arc(top, 180, 180, true); arc(low, 0, 180); d += "z"; break;
      case "1": move(12, 32); to(33, t); to(33, b); break;
      case "2": arc(top, 180, 180, true); to(r, top + 28); to(l, b); to(r, b); break;
      case "3": arc(top, 190, 170, true); to(r, 105); d += "Q48 132 21 132Q48 132 48 162"; arc(low, 0, 170); break;
      case "4": move(40, b); to(40, t); to(l, 190); to(r, 190); break;
      case "5": move(r, t); to(l, t); to(l, 125); arc(125 + mid, 200, 160); arc(low, 0, 170); break;
      case "6": arc(top, 350, -170, true); to(l, low); arc(low, 180, -180); to(r, 150); arc(150, 0, -180); break;
      case "7": move(l, t); to(r, t); to(16, b); break;
      case "8": d = `M27 ${t}a19 19 0 0 1 19 19v86a19 19 0 0 1 -38 0v-86a19 19 0 0 1 19 -19zM27 130a21 21 0 0 1 21 21v92a21 21 0 0 1 -42 0v-92a21 21 0 0 1 21 -21z`; break;
      case "9": arc(low, 170, -170, true); to(r, top); arc(top, 0, -180); to(l, 120); arc(120, 180, -180); break;
    }
    return `<svg viewBox="0 0 54 270" width="54"><path class="edge" d="${d}"/><path class="deep" d="${d}"/></svg>`;
  }
  let hour = "";
  function tell() {
    const d = new Date();
    const time = `${d.getHours() % 12 || 12}:${String(d.getMinutes()).padStart(2, "0")}`;
    if (time === hour) return;
    const day = d.toLocaleDateString("es", { weekday: "short", day: "numeric", month: "short" }).replace(/[.,]/g, "");
    put($("d-date"), day[0].toUpperCase() + day.slice(1));
    const box = $("d-time");
    box.setAttribute("aria-label", time);
    // Only the figures that change come in anew.
    if (time.length !== hour.length) box.innerHTML = [...time].map(figure).join("");
    else [...time].forEach((c, i) => { if (c !== hour[i]) { box.children[i].outerHTML = figure(c); box.children[i].classList.add("tick"); } });
    hour = time;
  }

  // --- A new song ------------------------------------------------------------------------------

  const words = Words.create($("d-lyrics"));
  let blurred = 0;

  function arrive(s, passage) {
    const before = song;
    song = s;
    const art = s?.art ?? null;
    if (before && s && covers === 1 && wordsOn) burn(before, passage || 1800);
    setSrc($("d-card-art"), art);
    setSrc($("d-bar-art"), art);
    // The wall crosses to the new song's cover.
    const blurs = [$("d-blur-a"), $("d-blur-b")];
    blurs[blurred].classList.remove("on");
    blurred = 1 - blurred;
    if (art) { blurs[blurred].style.backgroundImage = `url("${art}")`; blurs[blurred].classList.add("on"); }
    for (const id of ["d-card-title", "d-named-title"]) put($(id), s?.title ?? "");
    put($("d-bar-title"), s?.title ?? "Nada suena");
    for (const id of ["d-card-artist", "d-named-artist", "d-bar-artist"]) names($(id), s);
    put($("d-bar-album"), s?.album ? ` — ${s.album}` : "");
    if (before) for (const id of ["d-bar-title", "d-bar-artist"]) replay($(id), "swap");
    cardArt(s);
    light.cover(art).then(() => { if (song === s) tone(); });
    clips = [];
    clipAt = 0;
    dots();
    showClip();
    sing();
    layout(false);
    const said = document.querySelector("#d-artist .a-now");
    if (said) put(said, s ? `Sonando “${s.title}”` : "");
    if (!s) { suggest(); return; }
    if (film) findClips();
  }

  /** The song's words: the ones chosen for it, or those that come by themselves. */
  async function sing() {
    const s = song;
    put($("d-versions").lastElementChild, s ? Words.versions.label(s.id) : "");
    if (!s) { words.set(null); return; }
    const own = Words.versions.chosen(s.id);
    if (own) { words.set(own); return; }
    words.set(null, "Buscando la letra…");
    try {
      const { lines } = await Words.of(s);
      if (song === s && !Words.versions.chosen(s.id)) words.set(lines, "Sin letra sincronizada para esta canción");
    } catch {
      if (song === s) words.set(null, "No se pudo buscar la letra");
    }
  }
  $("d-versions").addEventListener("click", async () => {
    const s = song;
    if (!s) return;
    const asking = Words.versions.next(s);
    put($("d-versions").lastElementChild, Words.versions.label(s.id));
    try { await asking; } catch { put($("d-versions").lastElementChild, "No se pudo buscar"); return; }
    if (song === s) sing();
  });

  // --- The cover that burns away -------------------------------------------------------------------

  const CARD = { w: 292, h: 0 };
  let picture = null;
  /** The song's cover, readied to be painted when it leaves. */
  function cardArt(s) {
    picture = null;
    if (!s?.art) return;
    const i = new Image();
    i.crossOrigin = "anonymous";
    i.onload = () => { if (song === s) picture = i; };
    i.src = `${MEDIA}/img?u=${encodeURIComponent(s.art)}`;
  }

  /** The whole card as a picture: its glass, cover, title and artists. */
  function paintCard(s) {
    CARD.h = $("d-cc").offsetHeight || 358;
    const c = el("canvas"), k = 2, g = c.getContext("2d");
    c.width = CARD.w * k; c.height = CARD.h * k;
    g.scale(k, k);
    const back = g.createLinearGradient(0, 0, 0, CARD.h);
    back.addColorStop(0, "rgb(38 43 46)"); back.addColorStop(1, "rgb(58 64 64)");
    g.fillStyle = back;
    g.beginPath(); g.roundRect(0, 0, CARD.w, CARD.h, 26); g.fill();
    g.save();
    g.beginPath(); g.roundRect(12, 12, 268, 268, 17); g.clip();
    if (picture) {
      const m = Math.min(picture.width, picture.height);
      g.drawImage(picture, (picture.width - m) / 2, (picture.height - m) / 2, m, m, 12, 12, 268, 268);
    }
    g.restore();
    g.textAlign = "center";
    const write = (text, y, font, ink) => {
      g.font = font; g.fillStyle = ink;
      if (g.measureText(text).width > 268) { while (text && g.measureText(`${text}…`).width > 268) text = text.slice(0, -1); text += "…"; }
      g.fillText(text, CARD.w / 2, y);
    };
    write(s.title, 313, '600 20px "Segoe UI"', "#fff");
    write(s.artists, 336, '400 16px "Segoe UI"', "rgba(255,255,255,0.75)");
    return c;
  }

  // The cover chars and burns from the bottom up, an ember line eating it.
  const FIRE = `precision highp float; varying vec2 uv; uniform sampler2D image; uniform float t;
    float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
    float noise(vec2 p) { vec2 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
      return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), f.x), f.y); }
    float fbm(vec2 p) { return 0.5 * noise(p) + 0.25 * noise(p * 2.0) + 0.125 * noise(p * 4.0) + 0.0625 * noise(p * 8.0); }
    void main() {
      vec4 c = texture2D(image, uv);
      float d = 0.7 * fbm(uv * 5.0) / 0.9375 + 0.3 * (1.0 - uv.y) - (t * 1.3 - 0.3);
      if (d < 0.0) { gl_FragColor = vec4(0.0); return; }
      vec3 rgb = c.rgb * mix(0.12, 1.0, clamp((d - 0.07) / 0.16, 0.0, 1.0));
      float glow = 1.0 - clamp(d / 0.07, 0.0, 1.0);
      vec3 fire = mix(vec3(1.0, 0.25, 0.02), vec3(1.0, 0.9, 0.45), glow * glow);
      float ember = 1.0 - clamp((d - 0.03) / 0.22, 0.0, 1.0);
      rgb = mix(rgb, fire * c.a, clamp(glow * 1.2 + ember * 0.35, 0.0, 1.0));
      gl_FragColor = vec4(rgb, c.a);
    }`;
  let gl = null, fireAt = null, burning = null;
  function furnace() {
    gl = $("d-burn").getContext("webgl", { premultipliedAlpha: true, antialias: false });
    if (!gl) return;
    const prog = gl.createProgram();
    for (const [kind, src] of [[gl.VERTEX_SHADER, "attribute vec2 p; varying vec2 uv; void main() { uv = vec2(p.x * 0.5 + 0.5, 0.5 - p.y * 0.5); gl_Position = vec4(p, 0.0, 1.0); }"], [gl.FRAGMENT_SHADER, FIRE]]) {
      const sh = gl.createShader(kind);
      gl.shaderSource(sh, src);
      gl.compileShader(sh);
      gl.attachShader(prog, sh);
    }
    gl.linkProgram(prog);
    gl.useProgram(prog);
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.bindAttribLocation(prog, 0, "p");
    gl.vertexAttribPointer(gl.getAttribLocation(prog, "p"), 2, gl.FLOAT, false, 0, 0);
    gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
    for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v);
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
    fireAt = gl.getUniformLocation(prog, "t");
  }
  /** The card of [s] burns away over the new one, in [ms]: with Automix, as long as the two songs are together. */
  function burn(s, ms) {
    if (!gl) furnace();
    if (!gl) return;
    const card = paintCard(s), c = $("d-burn");
    c.width = card.width; c.height = card.height;
    gl.viewport(0, 0, c.width, c.height);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, card);
    c.hidden = false;
    burning = { from: performance.now(), ms: Math.min(ms, 20000) };
    burnFrame();
  }
  function burnFrame() {
    if (!burning) return;
    const t = Math.min(1, (performance.now() - burning.from) / burning.ms);
    gl.uniform1f(fireAt, t);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    if (t >= 1) { burning = null; $("d-burn").hidden = true; }
  }

  // --- The wallpaper video -------------------------------------------------------------------

  let clips = [], clipAt = 0, front = 0;

  function findClips() {
    const s = song;
    if (!s) return;
    const take = (c) => {
      if (song !== s || !c.length) return;
      const first = !clips.length;
      clips = c;
      dots();
      if (first && clipAt === 0) showClip();
    };
    const channel = new window.__TAURI__.core.Channel();
    channel.onmessage = take;
    invoke("clips", { song: s, foundSoFar: channel }).then(take).catch(() => {});
  }

  /** A dot for each video, the last for the cover alone. */
  function dots() {
    $("d-dots").replaceChildren(...[...clips.keys(), -1].map((i) => {
      const b = el("button", film && (clipAt === i || (i < 0 && !clips[clipAt])) ? "on" : "");
      b.title = i < 0 ? "Solo la portada" : clips[i].title;
      b.addEventListener("click", () => {
        clipAt = i;
        if (!film) { film = true; keep("deskVideo", 1); if (!clips.length) findClips(); }
        dots();
        showClip();
      });
      return b;
    }));
  }

  function showClip() {
    const clip = film ? clips[clipAt] : null, old = videos[front];
    if (!clip) {
      for (const v of videos) { v.oncanplay = null; v.classList.remove("on"); v.pause(); }
      $("d-shade").classList.remove("film");
      setTimeout(() => { for (const v of videos) if (!v.classList.contains("on") && !v.oncanplay) { v.removeAttribute("src"); v.load(); } }, 1700);
      return;
    }
    const next = videos[1 - front];
    front = 1 - front;
    next.classList.remove("on");
    next.loop = !clip.own;
    next.dataset.own = clip.own ? "1" : "";
    next.src = `${MEDIA}/video/${clip.id}`;
    next.oncanplay = () => {
      next.oncanplay = null;
      if (clip.own) next.currentTime = Math.min(now() / 1000, (next.duration || 1e9) - 1);
      if (base.playing) next.play().catch(() => {});
      next.classList.add("on");
      old.classList.remove("on");
      $("d-shade").classList.add("film");
      // The one before thins away under it, then lets go.
      setTimeout(() => { if (!old.classList.contains("on") && !old.oncanplay) { old.pause(); old.removeAttribute("src"); old.load(); } }, 1700);
    };
  }

  function keepVideo() {
    const v = videos[front];
    if (!v.getAttribute("src") || !v.classList.contains("on")) return;
    if (base.playing && v.paused && !v.ended) v.play().catch(() => {});
    if (!base.playing && !v.paused) v.pause();
    // The song's own video keeps the song's place.
    if (v.dataset.own && v.duration) {
      const t = now() / 1000;
      if (t < v.duration - 1 && Math.abs(v.currentTime - t) > 1.5) v.currentTime = t;
    }
  }

  // --- What's next, and the listener's lists ----------------------------------------------------------

  let queueKey = "", mine = null, waves = [];

  function queueRow(s) {
    const r = row({ art: s.art, title: s.title, line: s.artists }, () => {
      const i = place();
      if (i === at) invoke("toggle"); else if (i >= 0) invoke("jump", { index: i, id: s.id });
    });
    const place = () => [...r.parentElement.children].indexOf(r);
    const moves = el("div", "moves");
    const up = key("up", "Subir", () => { const i = place(); if (i > at + 1) invoke("move_in_queue", { from: i, to: i - 1 }).then(hurry); }, "");
    const down = key("down", "Bajar", () => { const i = place(); if (i > at && i < queue.length - 1) invoke("move_in_queue", { from: i, to: i + 1 }).then(hurry); }, "");
    moves.append(up, down, key("close", "Quitar de la fila", () => invoke("unqueue", { index: place() }).then(hurry), ""));
    r.addEventListener("pointerenter", () => { const i = place(); up.hidden = i <= at + 1; down.hidden = i <= at || i >= queue.length - 1; });
    const w = el("div", "waves");
    w.append(el("i"), el("i"), el("i"), el("i"));
    r.append(moves, w);
    return r;
  }
  /** Asks the player how it is now, without waiting for its turn. */
  const hurry = () => invoke("status").then((st) => { window.shiny.last = st; apply(st); });

  function drawQueue(fresh) {
    const ol = $("d-queue-list");
    if (fresh) ol.replaceChildren(...queue.map(queueRow));
    [...ol.children].forEach((r, i) => r.classList.toggle("on", i === at));
    if (fresh) [...ol.children].slice(Math.max(0, at), at + 9).forEach((r, i) => { r.classList.add("enter"); r.style.animationDelay = `${i * 45}ms`; r.addEventListener("animationend", () => r.classList.remove("enter"), { once: true }); });
    const cur = ol.children[at];
    waves = cur ? [...cur.querySelectorAll(".waves i")] : [];
    if (cur) ol.scrollTo({ top: Math.max(0, cur.offsetTop - 10), behavior: fresh ? "auto" : "smooth" });
    $("d-four").replaceChildren(...queue.slice(Math.max(0, at), at + 4).map((s) => { const i = el("img"); i.alt = ""; if (s.art) i.src = s.art; return i; }));
    put($("d-queue-after"), song ? `Después de ${song.title}` : "");
    $("d-queue").classList.toggle("empty", !song);
  }

  /** [which]: null puts the lists away, "all" shows them, an id opens one ("likes" for Me gusta). */
  function lists(which) {
    // With nothing playing the lists are always there: a way to begin.
    mine = which ?? (song ? null : "all");
    const box = $("d-mine");
    box.hidden = !mine;
    $("d-queue-list").hidden = !!mine;
    $("d-lists").classList.toggle("lit", !!mine && !!song);
    $("d-lists").hidden = !song && mine === "all";
    if (!mine) return;
    // Your albums right after your likes, as in the library; shown again once their quality is read.
    const albums = window.shiny.albums?.(() => { if (mine === "all") lists("all"); }) ?? [];
    const all = [{ id: "likes", title: "Me gusta", songs: window.shiny.likes() }, ...albums, ...window.shiny.lists()];
    const many = (n) => (n === 1 ? "1 canción" : `${n} canciones`);
    const one = mine !== "all" && all.find((l) => l.id === mine);
    if (one) box.replaceChildren(el("h3", null, one.title), ...(one.songs.length ? one.songs.map((s, i) => row({ art: s.art, title: s.title, line: s.artists }, () => { play(one.songs, i).then(hurry); lists(null); })) : [el("p", null, "Esta lista está vacía.")]));
    else box.replaceChildren(el("h3", null, "Tus listas"), ...all.map((l) => row({ art: l.songs.find((s) => s.art)?.art, title: l.title, line: l.tier ? `${l.tier} · ${many(l.songs.length)}` : many(l.songs.length) }, () => lists(l.id))));
    box.scrollTop = 0;
  }
  $("d-lists").addEventListener("click", () => lists(!mine ? "all" : mine !== "all" ? "all" : null));
  // A change to the library (an album added, a list made, a like) shows at once in the lists open here.
  window.addEventListener("shiny-library", () => { if (mine && !$("d-mine").hidden) lists(mine); });

  /** Other songs to follow this one: from its radio, those not already in the list first. */
  $("d-refresh").addEventListener("click", async () => {
    const s = song, b = $("d-refresh");
    if (!s || b.classList.contains("busy")) return;
    b.classList.add("busy");
    put($("d-queue-after"), "Buscando otras…");
    try {
      const found = (await invoke("radio", { id: s.id })).map((i) => i.song).filter((x) => x && x.id !== s.id);
      const had = new Set(queue.map((x) => x.id));
      const mix = (a) => a.map((x) => [Math.random(), x]).sort((x, y) => x[0] - y[0]).map((x) => x[1]);
      const songs = [...mix(found.filter((x) => !had.has(x.id))), ...mix(found.filter((x) => had.has(x.id)))];
      if (songs.length) { await invoke("replace_upcoming", { id: s.id, songs }); lists(null); await hurry(); }
    } catch { window.shiny.say("No se pudieron traer otras canciones"); }
    b.classList.remove("busy");
    put($("d-queue-after"), song ? `Después de ${song.title}` : "");
  });

  // --- The covers' wheel ---------------------------------------------------------------------------

  const wheel = $("d-wheel"), cards = new Map();
  let wheelQueue = [], wheelIndex = -1, wheelFront = 0, turn = 0, speed = 0, turned = 0, touched = 0, drifting = false;
  const mod = (a, n) => ((a % n) + n) % n;

  /** [auto]: with nothing chosen yet it turns by itself, and leaves the wheel alone a while after it's moved. */
  function wheelSet(songs, index, auto = false) {
    const same = songs.length === wheelQueue.length && songs.every((q, k) => q.id === wheelQueue[k].id);
    if (!same) { for (const c of cards.values()) c.remove(); cards.clear(); }
    const n = songs.length;
    if (!same && (n < 5 || auto)) turn = wheelFront = Math.max(0, index);
    wheelQueue = songs;
    wheelIndex = index;
    drifting = auto;
    // The shorter way round to the new song.
    if (index >= 0) wheelFront = n >= 5 ? wheelFront + mod(index - wheelFront + Math.floor(n / 2), n) - Math.floor(n / 2) : index;
  }

  function card(i) {
    const n = wheelQueue.length, k = n >= 5 ? mod(i, n) : i, q = wheelQueue[k];
    if (!q) return null;
    const c = el("div", "w-card"), img = el("img");
    img.alt = "";
    if (q.art) img.src = q.art;
    c.append(img, el("strong", null, q.title), el("span", null, q.artists));
    Object.assign(c, { lift: 0, leanX: 0, leanY: 0, over: false, lx: 0, ly: 0 });
    c.addEventListener("pointerenter", () => { c.over = true; });
    c.addEventListener("pointerleave", () => { c.over = false; });
    c.addEventListener("pointermove", (e) => {
      touched = performance.now();
      const b = c.getBoundingClientRect();
      c.lx = Math.max(-1, Math.min(1, ((e.clientX - b.left) / b.width) * 2 - 1));
      c.ly = Math.max(-1, Math.min(1, ((e.clientY - b.top) / b.height) * 2 - 1));
    });
    c.addEventListener("click", () => {
      if (drifting) play(wheelQueue, k).then(hurry);
      else if (k !== wheelIndex) invoke("jump", { index: k, id: q.id }).then(hurry);
      else invoke("toggle");
    });
    wheel.append(c);
    return c;
  }

  wheel.addEventListener("wheel", (e) => {
    e.preventDefault();
    touched = performance.now();
    // A notch of a wheel is one card; a touchpad's small steps add up to one.
    turned += (e.deltaY + e.deltaX) / (e.deltaMode === 1 ? 3 : 100);
    const steps = Math.trunc(turned);
    if (!steps) return;
    turned -= steps;
    const n = wheelQueue.length;
    wheelFront = n >= 5 ? Math.round(wheelFront) + steps : Math.max(0, Math.min(n - 1, wheelFront + steps));
  }, { passive: false });

  function wheelFrame(dt) {
    if (wheel.classList.contains("away") || !wheelQueue.length) return;
    if (drifting && wheelQueue.length >= 5 && performance.now() - touched > 3000) {
      wheelFront = turn += dt / 2.6;
      speed = 0;
    } else {
      // A spring to the card in front, a little lively.
      const k = (2 * Math.PI / 0.55) ** 2, c = 2 * 0.82 * Math.sqrt(k);
      speed += (k * (wheelFront - turn) - c * speed) * dt;
      turn += speed * dt;
      if (Math.abs(wheelFront - turn) < 0.001 && Math.abs(speed) < 0.001) { turn = wheelFront; speed = 0; }
    }
    const n = wheelQueue.length, from = Math.floor(turn) - 3, to = Math.ceil(turn) + 3;
    for (const [i, c] of cards) if (i < from || i > to) { c.remove(); cards.delete(i); }
    for (let i = from; i <= to; i++) {
      if (n < 5 && (i < 0 || i >= n)) continue;
      let c = cards.get(i);
      if (!c) { c = card(i); if (!c) continue; cards.set(i, c); }
      const e = Math.min(1, dt / 0.12);
      c.lift += ((c.over ? 1 : 0) - c.lift) * e;
      c.leanX += ((c.over ? c.lx : 0) - c.leanX) * e;
      c.leanY += ((c.over ? c.ly : 0) - c.leanY) * e;
      const d = i - turn, far = Math.abs(d), step = Math.max(-1, Math.min(1, d));
      const size = (1 - 0.17 * Math.min(far, 1) - 0.08 * Math.max(0, Math.min(1, far - 1))) * (1 + 0.07 * c.lift);
      c.style.transform = `translate(${(step * 228 + (d - step) * 138).toFixed(1)}px, ${(-10 * c.lift).toFixed(1)}px) rotateY(${(-step * 24 + c.leanX * 14).toFixed(2)}deg) rotateX(${(-c.leanY * 10).toFixed(2)}deg) scale(${size.toFixed(4)})`;
      c.style.opacity = Math.max(0, Math.min(1, 1 - Math.max(0, far - 2))).toFixed(3);
      c.style.zIndex = String(100 - Math.round(far * 10));
    }
  }

  /** Before anything is chosen: songs for the listener, turning by themselves; a press plays one. */
  async function suggest() {
    const hello = $("d-hello"), all = { plays: [], likes: window.shiny.likes(), lists: window.shiny.lists() };
    lists(null);
    const made = window.shiny.forYou.get();
    let songs = [], said = "Para ti, según lo que escuchas · pulsa una para ponerla";
    if (made) {
      const again = window.shiny.forYou.again({ ...all, plays: window.shiny.plays() });
      made.songs.slice(0, 10).forEach((s, i) => { songs.push(s); if (i % 2 && again[(i - 1) / 2]) songs.push(again[(i - 1) / 2]); });
    }
    if (songs.length < 5) {
      said = "Lo que suena ahora · pulsa una para ponerla";
      try { songs = (await invoke("feed", {})).shelves.flatMap((s) => s.items).map((i) => i.song).filter(Boolean).slice(0, 14); } catch { songs = []; }
    }
    if (song || desk.hidden) return;
    songs = [...new Map(songs.map((s) => [s.id, s])).values()];
    hello.hidden = false;
    hello.textContent = songs.length >= 5 ? said : "Nada suena todavía. Pulsa la lupa y elige una canción.";
    if (songs.length >= 5) wheelSet(songs, -1, true);
    layout(false);
  }

  // --- How the covers and words are laid out --------------------------------------------------

  let laid = "";
  function layout(moved = true) {
    keep("covers", covers);
    const wheeled = !who && (!song || covers === 0 || !wordsOn);
    $("d-card").classList.toggle("away", !song || !!who || covers !== 1 || !wordsOn);
    wheel.classList.toggle("away", !wheeled);
    if (!wheeled) { turn = wheelFront; }
    const box = $("d-lyrics");
    box.classList.toggle("beside", covers === 1);
    box.classList.toggle("under", covers === 0);
    box.classList.toggle("behind", !!who && covers !== 0);
    box.hidden = !song || !wordsOn;
    if (song) $("d-hello").hidden = true;
    stage.classList.toggle("clear", clear);
    if (moved && laid !== `${covers}`) replay(box, "settle");
    laid = `${covers}`;
    words.again();
    setIcon($("d-eye"), covers === 2 ? "eyeOff" : "eye");
    $("d-cards").classList.toggle("lit", covers === 0);
    $("d-words").classList.toggle("lit", wordsOn || popped === "words");
  }
  function showWords(on) { wordsOn = on; keep("deskWords", on ? 1 : 0); }
  $("d-eye").addEventListener("click", () => { covers = side = covers === 1 ? 2 : 1; showWords(true); artist(null); layout(); });
  $("d-cards").addEventListener("click", () => {
    if (covers === 0) covers = side; else { side = covers; covers = 0; }
    showWords(true);
    artist(null);
    layout();
  });
  function nextCovers() {
    covers = (covers + 1) % 3;
    if (covers) { side = covers; showWords(true); }
    layout();
  }

  // --- The panes over the bar's ends ----------------------------------------------------------------

  let popped = null, monitors = [];
  invoke("screens").then((s) => { monitors = s ?? []; }).catch(() => {});

  function choice(label, on, act, stay = true) {
    const b = el("button", `choice${on ? " on" : ""}`, label);
    b.addEventListener("click", () => { act(); if (stay && popped) draws[popped](); });
    return b;
  }
  function pairs(items) {
    const out = [];
    for (let i = 0; i < items.length; i += 2) { const d = el("div", "pair"); d.append(...items.slice(i, i + 2)); out.push(d); }
    return out;
  }
  const label = (text) => el("div", "label", text);
  const fill = (...parts) => $("d-pop").replaceChildren(...parts.flat(Infinity).filter(Boolean));
  const coverSaid = () => `Portadas: ${["carrusel", "una al lado", "ocultas"][covers]}`;
  const setLight = (change) => { Object.assign(lightSet, change); lightChanged(); };

  const draws = {
    light() {
      const sw = el("div", "swatches");
      ShinyLight.STYLES.forEach((set, i) => {
        const b = el("button", i === lightSet.style ? "on" : "");
        b.title = i ? `Colores ${i}` : "Los de la portada";
        b.style.background = `linear-gradient(135deg, ${(set ?? ["#FF5A5A", "#5AFF8C", "#5A8CFF"]).join(", ")})`;
        b.addEventListener("click", () => setLight({ style: i, on: true }));
        sw.append(b);
      });
      fill(
        choice("Luz encendida", lightSet.on, () => setLight({ on: !lightSet.on })),
        pairs(ShinyLight.KINDS.map(([k, name]) => choice(name, lightSet.kind === k, () => setLight({ kind: k, on: true })))),
        label("Dónde"),
        pairs(ShinyLight.PLACES.map(([k, name]) => choice(name, lightSet.place === k, () => setLight({ place: k, on: true })))),
        sw,
      );
    },
    more() {
      fill(
        choice(coverSaid(), false, nextCovers),
        choice("Reproductor transparente", clear, () => { clear = !clear; keep("deskClear", clear ? 1 : 0); layout(false); }),
        choice("Video de fondo", film, () => { film = !film; keep("deskVideo", film ? 1 : 0); if (film && !clips.length) findClips(); if (clipAt < 0) clipAt = 0; dots(); showClip(); }),
        choice("Luz en los bordes", lightSet.on, () => setLight({ on: !lightSet.on })),
        monitors.length > 1 && [label("Pantalla"), ...monitors.map(([w, h], i) => choice(`Monitor ${i + 1} · ${w}×${h}`, screen === i, () => { screen = i; keep("deskScreen", i); invoke("fullscreen", { on: true, screen }); }))],
        choice("Salir del modo escritorio", false, close, false),
      );
    },
    words() {
      const by = song ? Words.shift.of(song.id) : 0;
      const said = by ? `${(Math.abs(by) / 1000).toFixed(2).replace(".", ",")} s ${by > 0 ? "antes" : "después"}` : "sin ajuste";
      fill(
        pairs(Words.LOOKS.map(([k, name]) => choice(name, wordsOn && look === k, () => { look = k; keep("deskLook", k); showWords(true); layout(false); }))),
        choice("Sin letra", !wordsOn, () => { showWords(false); layout(false); }),
        choice(coverSaid(), false, nextCovers),
        song && [
          label(`Tiempo de la letra: ${said}`),
          pairs([choice("Antes", false, () => Words.shift.move(song.id, 250)), choice("Después", false, () => Words.shift.move(song.id, -250))]),
          by && choice("Quitar ajuste", false, () => Words.shift.move(song.id, -by)),
        ],
      );
    },
    sound() {
      const s = window.shiny.sound, eq = s.eq();
      fill(
        choice("Sin ecualizador", !eq.on, () => s.choose(null)),
        ["Graves potentes", "Pop", "Rock", "Hip-hop", "Latina", "Electrónica", "Voces", "Más agudos"].map((name) => choice(name, eq.on && eq.preset === name, () => s.choose(name))),
        eq.on && eq.preset === "Personalizado" && choice("Personalizado", true, () => {}),
      );
    },
    volume() {
      const box = el("div", "vol"), t = el("div", "d-line");
      box.innerHTML = icon("speaker");
      box.append(t);
      fill(box);
      track(t, (f) => window.shiny.volume(f)).set(window.shiny.last?.volume ?? 0.8);
    },
    // Where the sound goes out: the same pane as the window's.
    outputs() {
      const box = $("d-pop");
      const again = () => { if (popped === "outputs") window.ShinyOutputs.draw(box, again); };
      window.ShinyOutputs.draw(box, again);
    },
  };
  const keysOf = { light: "d-light-open", more: "d-more", words: "d-words", sound: "d-sound", outputs: "d-outputs", volume: "d-volume" };
  function pop(which) {
    popped = popped === which ? null : which;
    const box = $("d-pop");
    for (const [k, id] of Object.entries(keysOf)) $(id).classList.toggle("lit", popped === k || (k === "words" && wordsOn));
    if (!popped) {
      // It sinks back into its key before it goes.
      if (!box.hidden) { box.classList.add("away"); setTimeout(() => { if (!popped) { box.hidden = true; box.classList.remove("away"); } }, 220); }
      return;
    }
    box.classList.remove("away");
    box.hidden = false;
    box.classList.toggle("outs", popped === "outputs");
    $("d-search").hidden = true;
    draws[popped]();
    replay(box, "in");
  }
  for (const [k, id] of Object.entries(keysOf)) $(id).addEventListener("click", () => pop(k));
  // A press anywhere else puts them away.
  desk.addEventListener("pointerdown", (e) => {
    if (popped && !$("d-pop").contains(e.target) && !e.target.closest(Object.values(keysOf).map((id) => `#${id}`).join(","))) pop(null);
    if (!$("d-search").hidden && !$("d-search").contains(e.target) && !e.target.closest("#d-search-open")) $("d-search").hidden = true;
  });

  $("d-leave").addEventListener("click", close);

  // --- An artist, opened from their name ---------------------------------------------------------------

  const pages = new Map();
  let who = null;
  const page = async (id) => { if (!pages.has(id)) pages.set(id, await invoke("open_page", { id })); return pages.get(id); };
  const plain = (s) => s.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();

  /** [others]: the song's artists, each a press away. No name puts it away. */
  async function artist(name, id, others = []) {
    if (!name) { if (who) { who = null; $("d-artist").classList.add("away"); layout(false); } return; }
    const asked = who = { name };
    pop(null);
    $("d-search").hidden = true;
    const box = $("d-artist");
    box.classList.remove("away");
    layout(false);
    let p = null, opened = null, typed = "", loading = true;

    const head = el("div", "a-head"), say = el("div", "a-words"), pills = el("div", "a-pills");
    const title = el("strong", null, name), under = el("span", "a-now", song ? `Sonando “${song.title}”` : "");
    pills.append(...(others.length > 1 ? others.map((n) => { const b = el("button", n === name ? "on" : "", n); b.addEventListener("click", () => artist(n, others.indexOf(n) === 0 ? song?.artist_id : null, others)); return b; }) : [el("span", "on", "Artista")]));
    say.append(pills, title, under);
    head.append(say, key("close", "Cerrar", () => artist(null), "disc small"));
    const tools = el("div", "a-tools"), input = el("input"), gap = el("div", "gap"), body = el("div", "a-body");
    input.placeholder = "Buscar en sus canciones y álbumes";
    input.hidden = true;
    input.addEventListener("input", () => { typed = plain(input.value.trim()); fillIn(); });
    tools.append(key("play", "Reproducir lo más escuchado", () => { const s = top(); if (s.length) play(s).then(hurry); }, "disc small"), gap, input, key("search", "Buscar", () => { input.hidden = !input.hidden; gap.hidden = !input.hidden; if (input.hidden) { input.value = typed = ""; fillIn(); } else input.focus(); }));
    box.replaceChildren(head, tools, body);

    const top = () => p?.shelves.find((s) => s.list)?.items.map((i) => i.song).filter(Boolean) ?? [];
    function fillIn() {
      if (loading || !p) { body.replaceChildren(el("p", null, loading ? "Cargando…" : "No se encontró la página de este artista.")); return; }
      const fits = (t) => plain(t).includes(typed);
      const songs = (opened ? opened.songs ?? [] : top()).filter((s) => fits(s.title));
      const albums = [...new Map(p.shelves.flatMap((s) => s.items).filter((i) => i.kind === "album").map((a) => [a.id, a])).values()].filter((a) => fits(a.title));
      const left = el("div"), right = el("div"), h = el("h4", null, opened?.title ?? "Populares");
      if (opened) h.prepend(key("left", "Volver a lo más escuchado", () => { opened = null; fillIn(); }));
      const a = el("div", "a-list"), b = el("div", "a-list");
      if (opened && !opened.songs) a.append(el("p", null, "Cargando el álbum…"));
      a.append(...songs.map((s, i) => {
        const r = row({ art: s.art, title: s.title, line: s.artists, explicit: s.explicit }, () => play(songs, i).then(hurry));
        r.prepend(el("span", "n", String(i + 1)));
        const heart = key(window.shiny.liked(s.id) ? "heartFull" : "heart", "Me gusta", () => { window.shiny.like(s); setIcon(heart, window.shiny.liked(s.id) ? "heartFull" : "heart"); });
        r.append(el("span", null, s.duration_ms ? clock(s.duration_ms) : ""), heart);
        return r;
      }));
      b.append(...albums.map((x) => row({ art: x.art, title: x.title, line: x.subtitle }, async () => {
        opened = { id: x.id, title: x.title, songs: null };
        fillIn();
        const found = await page(x.id).catch(() => null);
        if (opened?.id === x.id && who === asked) { opened.songs = found?.songs ?? []; fillIn(); }
      })));
      left.append(h, a);
      right.append(el("h4", null, "Álbumes"), b);
      body.replaceChildren(left, right);
    }
    fillIn();
    try {
      id ??= (await invoke("find", { query: name, kind: "artist" }))[0]?.id;
      if (id) p = await page(id);
    } catch { /* said below */ }
    if (who !== asked) return;
    loading = false;
    if (p) {
      put(title, p.title);
      if (!song) put(under, p.subtitle);
      if (p.art) { const i = el("img"); i.alt = ""; i.src = p.art; head.prepend(i); }
    }
    fillIn();
  }
  $("d-bar-art").addEventListener("click", () => { const all = namesOf(song?.artists); if (all.length) artist(all[0], song.artist_id, all); });

  // --- The search ------------------------------------------------------------------------------------

  const TABS = [["all", "Todo"], ["song", "Canciones"], ["video", "Videos"], ["album", "Álbumes"], ["artist", "Artistas"], ["playlist", "Playlists"]];
  let tab = "all", askTimer = 0, asked = 0;
  function searching(on) {
    $("d-search").hidden = !on;
    if (on) { pop(null); artist(null); $("d-query").focus(); $("d-query").select(); }
  }
  $("d-search-open").addEventListener("click", () => searching($("d-search").hidden));
  $("d-tabs").append(...TABS.map(([k, name]) => { const b = el("button", k === tab ? "on" : "", name); b.addEventListener("click", () => { tab = k; [...$("d-tabs").children].forEach((x, i) => x.classList.toggle("on", TABS[i][0] === k)); find(); }); return b; }));
  $("d-query").addEventListener("input", () => { clearTimeout(askTimer); askTimer = setTimeout(find, 380); });
  $("d-query").addEventListener("keydown", (e) => { if (e.key === "Enter") { clearTimeout(askTimer); find(); } });

  async function find() {
    const query = $("d-query").value.trim(), box = $("d-found"), my = ++asked;
    box.hidden = $("d-tabs").hidden = !query;
    if (!query) return;
    box.replaceChildren(el("p", null, "Buscando…"));
    const done = () => { $("d-search").hidden = true; hurry(); };
    const songRows = (songs) => songs.map((s, i) => row({ art: s.art, title: s.title, line: s.artists, explicit: s.explicit }, () => play(songs, i).then(done)));
    const singer = (a, line) => row({ art: a.art, title: a.title, line, round: true }, () => { $("d-search").hidden = true; artist(a.title, a.id); });
    try {
      let rows;
      if (tab === "all") {
        const [songs, people] = await Promise.all([invoke("search", { query }), invoke("find", { query, kind: "artist" }).catch(() => [])]);
        rows = [...(people.length ? [el("h4", null, "Artista"), ...people.slice(0, 2).map((a) => singer(a, "Ver canciones y álbumes"))] : []), ...(songs.length ? [el("h4", null, "Canciones"), ...songRows(songs)] : [])];
      } else if (tab === "song" || tab === "video") rows = songRows(await invoke(tab === "song" ? "search" : "search_videos", { query }));
      else {
        rows = (await invoke("find", { query, kind: tab })).map((x) => tab === "artist" ? singer(x, x.subtitle || "Artista") : row({ art: x.art, title: x.title, line: x.subtitle }, async () => {
          try { const p = await page(x.id); if (p.songs.length) play(p.songs).then(done); } catch (err) { window.shiny.say(String(err)); }
        }));
      }
      if (my !== asked) return;
      box.replaceChildren(...(rows.length ? rows : [el("p", null, "Nada con ese nombre.")]));
      box.scrollTop = 0;
    } catch (err) {
      if (my === asked) box.replaceChildren(el("p", null, String(err)));
    }
  }

  // --- The bar ---------------------------------------------------------------------------------------

  $("d-toggle").addEventListener("click", () => invoke("toggle").then(hurry));
  $("d-prev").addEventListener("click", () => invoke("previous").then(hurry));
  $("d-next").addEventListener("click", () => invoke("next").then(hurry));
  $("d-repeat").addEventListener("click", () => invoke("toggle_repeat").then(hurry));
  $("d-heart").addEventListener("click", () => { if (song) { window.shiny.like(song); heart(); } });
  $("d-automix").addEventListener("click", () => { window.shiny.sound.setAutomix(!window.shiny.sound.automix()); mixed(); });
  const heart = () => setIcon($("d-heart"), song && window.shiny.liked(song.id) ? "heartFull" : "heart");
  const mixed = () => $("d-automix").classList.toggle("lit", window.shiny.sound.automix());
  const progress = track($("d-progress"), null, (f) => { if (base.dur) seek(f * base.dur); });

  /** Ten times a second: the hour, the song's place, the video. */
  function slow() {
    tell();
    const held = progress.at(), pos = held != null ? held * base.dur : now();
    progress.set(base.dur ? pos / base.dur : 0);
    if (clear) { put($("d-at"), clock(pos)); put($("d-long"), clock(base.dur)); }
  }

  // --- Every frame ------------------------------------------------------------------------------------

  let level = 0, asking = false, lastDraw = 0, lastSlow = 0;
  function draw(t) {
    if (!running) return;
    requestAnimationFrame(draw);
    // Thirty times a second is enough for light this soft, and half the work.
    if (lastDraw && t - lastDraw < 30) return;
    const dt = lastDraw ? Math.max(0.001, Math.min(0.1, (t - lastDraw) / 1000)) : 0.016;
    lastDraw = t;
    if (!asking) {
      asking = true;
      invoke("level").then((v) => { level = v; asking = false; }).catch(() => { asking = false; });
    }
    light.step(dt, base.playing, level);
    const p = light.pulse;
    // Paused, it eases to a stop and then nothing is redrawn.
    if (!light.still(base.playing)) {
      if (lightSet.on) light.paint();
      $("d-wall").style.transform = `scale(${(1.08 + 0.025 * Math.sin(p.seconds * 0.25) + 0.012 * p.beat).toFixed(4)})`;
      const loud = 0.55 + 0.45 * Math.min(1, Math.max(p.beat, p.body));
      waves.forEach((w, n) => { w.style.transform = `scaleY(${(base.playing ? 0.2 + 0.8 * Math.abs(Math.sin(p.seconds * (5.2 + n * 1.7) + n * 1.9)) * loud : 0.15).toFixed(3)})`; });
    }
    wheelFrame(dt);
    for (const lean of leans) lean(dt);
    burnFrame();
    if (song && wordsOn) words.step(now() + Words.shift.of(song.id), { look, big: covers !== 0, beat: p.beat });
    if (t - lastSlow > 100) { lastSlow = t; slow(); }
  }

  // --- Each status from the player -----------------------------------------------------------

  function apply(st) {
    if (desk.hidden) return;
    window.ShinyQuality?.desk?.(st);
    base = { pos: st.position_ms, at: performance.now(), playing: st.playing && !st.loading, dur: st.duration_ms };
    queue = st.queue;
    at = st.index ?? -1;
    const s = queue[at] ?? null;
    if (song === undefined || (s?.id ?? null) !== (song?.id ?? null)) arrive(s, st.passage_ms);
    keepVideo();
    setIcon($("d-toggle"), st.playing ? "pause" : "play");
    $("d-toggle").title = st.playing ? "Pausar" : "Reproducir";
    $("d-toggle").classList.toggle("busy", st.loading);
    $("d-repeat").classList.toggle("lit", !!st.repeat);
    heart();
    mixed();
    // What went wrong, where the artists' names are.
    const by = document.querySelector("#d-bar .d-by");
    if (st.error) { by.classList.add("wrong"); put(by.lastElementChild, ` — ${st.error}`); }
    else if (by.classList.contains("wrong")) { by.classList.remove("wrong"); put(by.lastElementChild, s?.album ? ` — ${s.album}` : ""); }

    const ids = queue.map((q) => q.id).join(","), now_ = `${at}|${ids}`;
    if (now_ !== queueKey) {
      const fresh = queueKey.slice(queueKey.indexOf("|") + 1) !== ids || !queueKey;
      queueKey = now_;
      drawQueue(fresh);
      if (s) wheelSet(queue, at);
      if (s && mine === "all" && $("d-lists").hidden) lists(null);
    }
  }
  window.shiny.listeners.push(apply);
})();
