// Reproduciendo: the song's cover and name at the left, and at the right its words, as a night sky of
// constellations, written by hand in one line or as a page that's sung, or the queue. It stands over the page; the player stays below.
(() => {
  const { invoke, row, put } = window.shiny;
  const Words = window.ShinyWords;
  const $ = (id) => document.getElementById(id);
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const box = $("now"), right = $("now-right"), list = $("list");

  let song = null, side = "words", style = localStorage.getItem("shiny.nowStyle") || "sky";
  let base = { pos: 0, at: 0, playing: false, dur: 0 };
  let scene = null, running = false, drawn = "";

  function now() {
    const p = base.pos + (base.playing ? performance.now() - base.at : 0);
    return (base.dur ? Math.min(p, base.dur) : p) + (song ? Words.shift.of(song.id) : 0);
  }

  // --- Springs, by their response and damping, solved exactly at each moment ------------------------

  function solve([response, damping], x, v, s) {
    const w = (2 * Math.PI) / response;
    if (damping >= 1) { const b = v + w * x, e = Math.exp(-w * s); return [(x + b * s) * e, (b - w * (x + b * s)) * e]; }
    const d = w * Math.sqrt(1 - damping * damping), k = damping * w, b = (v + k * x) / d, e = Math.exp(-k * s), c = Math.cos(d * s), n = Math.sin(d * s);
    return [e * (x * c + b * n), e * ((b * d - k * x) * c - (x * d + k * b) * n)];
  }
  const along = (spring, ms) => (ms <= 0 ? 0 : 1 + solve(spring, -1, 0, ms / 1000)[0]);
  const CAMERA = [1.15, 0.78], ZOOM = [0.7, 0.82], POP = [0.52, 0.62], BLOOM = [0.38, 0.82], FADE = [0.34, 1], DRAW = [0.5, 1], DIM = [0.95, 1];
  /** Always the same numbers for the same seed: the same song always makes the same sky. */
  const dice = (a) => () => { a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };

  // --- The sky: every sung line a figure of stars, a word to each -----------------------------------

  function picture(px, paint) { const c = el("canvas"); c.width = c.height = px; paint(c.getContext("2d"), px); return c; }
  const glow = picture(128, (g, s) => {
    const r = g.createRadialGradient(s / 2, s / 2, 0, s / 2, s / 2, s / 2);
    r.addColorStop(0, "#fff"); r.addColorStop(0.35, "rgba(255,255,255,0.36)"); r.addColorStop(1, "rgba(255,255,255,0)");
    g.fillStyle = r; g.fillRect(0, 0, s, s);
  });
  /** The cross of light: a long upright beam, a shorter one across, a bright core in a soft halo. */
  const cross = picture(176, (g, s) => {
    g.globalCompositeOperation = "lighter";
    g.translate(s / 2, s / 2);
    const disc = (r, stops) => { const f = g.createRadialGradient(0, 0, 0, 0, 0, r); stops.forEach((a, i) => f.addColorStop(i / (stops.length - 1), `rgba(255,255,255,${a})`)); g.fillStyle = f; g.fillRect(-r, -r, 2 * r, 2 * r); };
    const beam = (half, thick, a, upright) => {
      half *= s; thick *= s;
      const f = upright ? g.createLinearGradient(0, -half, 0, half) : g.createLinearGradient(-half, 0, half, 0);
      f.addColorStop(0, "rgba(255,255,255,0)"); f.addColorStop(0.5, `rgba(255,255,255,${a})`); f.addColorStop(1, "rgba(255,255,255,0)");
      g.fillStyle = f;
      if (upright) g.fillRect(-thick / 2, -half, thick, half * 2); else g.fillRect(-half, -thick / 2, half * 2, thick);
    };
    disc(s * 0.3, [0.42, 0.08, 0]);
    beam(0.5, 0.012, 0.95, true); beam(0.5, 0.05, 0.18, true); beam(0.3, 0.011, 0.9, false); beam(0.3, 0.045, 0.15, false);
    g.save(); g.rotate(Math.PI / 4); beam(0.11, 0.008, 0.5, true); beam(0.11, 0.008, 0.5, false); g.restore();
    disc(s * 0.04, [1, 0]);
  });

  function sky(lines) {
    const c = el("canvas", "sky"), g = c.getContext("2d");
    c.setAttribute("aria-label", "La letra, como constelaciones");
    const random = dice(2026), free = Math.random;
    const dust = Array.from({ length: 150 }, () => [random(), random(), 0.6 + random() * 1.2, 0.08 + random() * 0.32, random() * 6.28]);
    let w = 0, h = 0, k = 1, figures = [], comets = [], seconds = 0, nextComet = 2 + free() * 4;
    let cam = [0, 0], vel = [0, 0], zoom = 1, zv = 0;

    function chart() {
      figures = [];
      let cx = 0, cy = 0, heading = 0;
      lines.forEach((l, i) => {
        const words = Words.timed(l, lines[i + 1]?.start ?? l.start + 5000);
        if (!words.length) return;
        const rnd = dice(i * 7919 + 17);
        if (figures.length) {
          heading = Math.max(-1.25, Math.min(1.25, heading + (rnd() - 0.5) * 2.1));
          cx += Math.cos(heading) * w * 0.95; cy += Math.sin(heading) * 0.85 * w * 0.95;
        }
        const n = words.length, spread = Math.min(w * 0.74, n * w * 0.15);
        let y = 0;
        figures.push({ x: cx, y: cy, start: l.start, end: words.at(-1).end, stars: words.map((s, j) => {
          const x = n === 1 ? 0 : -spread / 2 + (spread * j) / (n - 1) + (rnd() - 0.5) * w * 0.05;
          y = Math.max(-h * 0.17, Math.min(h * 0.17, y + (rnd() - 0.5) * h * 0.16));
          return { x: cx + x, y: cy + y, word: s.text, start: s.start };
        }) });
      });
    }
    const at = (t) => { let i = -1; while (i + 1 < figures.length && figures[i + 1].start <= t) i++; return i; };
    function stamp(img, x, y, size, a, stretch = 1) {
      if (a <= 0.004 || size <= 0.5) return;
      g.globalCompositeOperation = "lighter";
      g.globalAlpha = Math.min(1, a);
      g.drawImage(img, x - (size * stretch) / 2, y - size / 2, size * stretch, size);
      g.globalCompositeOperation = "source-over";
    }
    function big(word, x, y, size, a, rise) {
      g.font = "italic 400 36px Georgia, serif";
      g.save();
      g.translate(x, y);
      g.scale(size, size);
      if (rise != null) { const wide = g.measureText(word).width; stamp(glow, 0, -33 + rise, 84, 0.3 * a, Math.max(1, (wide / 38) * 0.62)); }
      g.globalAlpha = a;
      g.fillStyle = "#fff";
      g.textAlign = "center";
      g.fillText(word, 0, -22 + (rise || 0));
      g.restore();
    }
    function figure(f, live, t, a, ox, oy) {
      const shown = live ? f.stars.filter((s) => s.start <= t).length : f.stars.length;
      for (let j = 1; j < shown; j++) {
        const p = f.stars[j - 1], q = f.stars[j], reach = live ? along(DRAW, t - q.start) : 1;
        g.beginPath();
        g.moveTo(ox + p.x, oy + p.y);
        g.lineTo(ox + p.x + (q.x - p.x) * reach, oy + p.y + (q.y - p.y) * reach);
        g.strokeStyle = "#fff";
        for (const [wide, light] of [[6, 0.07], [1, 0.5]]) { g.globalAlpha = light * a; g.lineWidth = wide; g.stroke(); }
      }
      for (let j = 0; j < shown; j++) {
        const s = f.stars[j], x = ox + s.x, y = oy + s.y;
        const over = j + 1 < shown ? f.stars[j + 1].start : live && t >= f.end ? f.end : Infinity;
        if (live && t < over) {
          const since = t - s.start, seen = along(FADE, since), pop = along(POP, since);
          stamp(glow, x, y, 190, 0.075 * seen);
          stamp(cross, x, y, 42 * (1.6 - 0.6 * along(BLOOM, since)), 1);
          big(s.word, x, y, 0.72 + 0.28 * pop, Math.max(0, Math.min(1, seen)), (1 - pop) * 10);
        } else {
          const settled = over === Infinity ? 1 : along(FADE, t - over);
          stamp(cross, x, y, 17 + 20 * (1 - settled), 0.68 * a);
          if (settled < 0.999 && live) big(s.word, x, y, 1 - 0.45 * settled, (1 - settled) * a);
          g.globalAlpha = 0.9 * a * settled;
          g.fillStyle = "#a59d95";
          g.font = '500 11px "Segoe UI", sans-serif';
          g.textAlign = "left";
          g.fillText(s.word, x + 5, y + 14);
        }
      }
    }
    return {
      node: c,
      step(t, dt) {
        if (c.clientWidth !== w || c.clientHeight !== h || devicePixelRatio !== k) {
          const first = !w;
          w = c.clientWidth; h = c.clientHeight; k = devicePixelRatio;
          c.width = w * k; c.height = h * k;
          chart();
          const f = figures[Math.max(0, at(t))];
          if (f) cam = [f.x, f.y];
          if (first) vel = [0, 0];
        }
        if (!w) return;
        seconds += dt;
        const current = at(t), to = figures[Math.max(0, current)] ?? { x: 0, y: 0 };
        for (const i of [0, 1]) { const goal = i ? to.y : to.x; const [x, v] = solve(CAMERA, cam[i] - goal, vel[i], dt); cam[i] = goal + x; vel[i] = v; }
        // Travelling, the view draws back a little; arriving, it settles in.
        const goal = 1 - Math.min(0.14, Math.hypot(...vel) / (w * 3.2));
        const [z, v] = solve(ZOOM, zoom - goal, zv, dt);
        zoom = goal + z; zv = v;

        g.setTransform(k, 0, 0, k, 0, 0);
        g.clearRect(0, 0, w, h);
        g.fillStyle = "#fff";
        for (const [x, y, r, a, phase] of dust) {
          const wrap = (p, n) => ((p % n) + n) % n;
          g.globalAlpha = a * (0.62 + 0.38 * Math.sin(seconds * 0.9 + phase));
          g.beginPath();
          g.arc(wrap(x * w - cam[0] * 0.25, w), wrap(y * h - cam[1] * 0.25, h), r, 0, 7);
          g.fill();
        }
        // Now and then, at no set moment, a comet goes by.
        if (seconds >= nextComet) {
          const left = free() < 0.5, turn = ((0.18 + free() * 0.45) * Math.PI) / 2, speed = 0.9 + free() * 0.8;
          comets.push({ x: left ? 0.45 + free() * 0.6 : -0.05 + free() * 0.6, y: -0.05 + free() * 0.45, vx: Math.cos(turn) * speed * (left ? -1 : 1), vy: Math.sin(turn) * speed, born: seconds, life: 0.55 + free() * 0.5, light: 0.55 + free() * 0.45 });
          nextComet = seconds + 3 + free() * 11;
        }
        comets = comets.filter((m) => seconds - m.born <= m.life);
        for (const m of comets) {
          const age = seconds - m.born, a = Math.sin((age / m.life) * Math.PI) * m.light;
          const x = (m.x + m.vx * age) * w, y = (m.y + m.vy * age) * h, x0 = x - m.vx * 0.16 * w, y0 = y - m.vy * 0.16 * h;
          const f = g.createLinearGradient(x0, y0, x, y);
          f.addColorStop(0, "rgba(255,255,255,0)"); f.addColorStop(1, `rgba(255,255,255,${0.75 * a})`);
          g.globalAlpha = 1; g.strokeStyle = f; g.lineWidth = 1.7; g.lineCap = "round";
          g.beginPath(); g.moveTo(x0, y0); g.lineTo(x, y); g.stroke();
          stamp(glow, x, y, 12, a);
        }
        if (!figures.length) return;
        const fx = w / 2, fy = h * 0.47;
        g.translate(fx, fy); g.scale(zoom, zoom); g.translate(-fx, -fy);
        for (let i = Math.max(0, current - 3); i <= Math.max(0, current); i++) {
          const a = i === current ? 1 : i === current - 1 ? 1 - 0.72 * along(DIM, t - figures[current].start) : i < current ? 0.28 / (current - i) : 0;
          if (a > 0.01) figure(figures[i], i === current, t, a, fx - cam[0], fy - cam[1]);
        }
      },
      still: () => Math.hypot(...vel) < 1 && Math.abs(zv) < 0.001 && !comets.length,
    };
  }

  // --- The page that's sung -----------------------------------------------------------------------------

  const DIMMED = [1, 0.74, 0.6, 0.48, 0.4, 0.34], SOFT = [0, 1, 1, 1.7, 2.4];

  /** [s] is the song it's for; [soft] how much more the lines away from the sung one blur. */
  function verse(lines, s = song, soft = 1) {
    const node = el("div", "verse"), sheet = el("div", "sheet");
    node.append(sheet);
    const rows = [];
    const add = (r) => { rows.push(r); sheet.append(r.node); r.node.addEventListener("click", () => { invoke("seek", { ms: Math.max(0, Math.round(r.start - Words.shift.of(s.id))) }); base = { ...base, pos: r.start, at: performance.now() }; hand = 0; }); };
    let hand = 0, lift = 0, heading = null, lit = null;
    const pause = (from, until) => {
      if (until - from < 5000) return;
      const p = el("p", "gap");
      p.append(el("i"), el("i"), el("i"));
      add({ node: p, start: from, end: until, gap: true });
    };
    pause(0, lines[0]?.start ?? 0);
    lines.forEach((l, i) => {
      const [sung, answer] = Words.voices(lines, i);
      if (!sung.length) return;
      const p = el("p"), words = sung.flatMap((w, j) => { const s = el("span", "vw", w.text); p.append(...(j ? [" ", s] : [s])); return [[w, s]]; });
      let under = null, last = sung.at(-1).end;
      if (answer.length) { under = el("em", "answer", answer.map((w) => w.text).join(" ")); p.append(under); last = Math.max(last, answer.at(-1).end); }
      add({ node: p, start: Math.min(l.start, sung[0].start), end: last, words, under, answer });
      if (lines[i + 1]) pause(last + 300, lines[i + 1].start);
    });
    node.addEventListener("wheel", (e) => {
      e.preventDefault();
      hand = performance.now();
      lift = Math.max(node.clientHeight * 0.4 - sheet.scrollHeight, Math.min(node.clientHeight * 0.3, lift - e.deltaY));
      sheet.style.transform = `translateY(${lift}px)`;
      node.classList.add("by-hand");
      lit = null;
    }, { passive: false });
    const index = (t) => { let i = -1; while (i + 1 < rows.length && rows[i + 1].start <= t) i++; return i; };
    return {
      node,
      step(t) {
        const i = index(t), next = rows[i + 1];
        // The page moves a beat ahead of the singing.
        const to = Math.max(0, next && next.start - t < 420 ? i + 1 : i);
        if (hand && base.playing && performance.now() - hand > 5000) hand = 0;
        if (!hand && (heading !== to || node.classList.contains("by-hand"))) {
          heading = to;
          node.classList.remove("by-hand");
          lift = node.clientHeight * 0.3 - (rows[to]?.node.offsetTop ?? 0);
          sheet.style.transform = `translateY(${lift}px)`;
          lit = null;
        }
        if (lit !== i) {
          lit = i;
          rows.forEach((r, j) => {
            const off = i < 0 ? 0 : Math.abs(j - i), on = j === i;
            r.node.style.opacity = on ? 1 : hand ? 0.8 : DIMMED[Math.min(5, off)];
            r.node.style.filter = on || hand || !off ? "none" : `blur(${SOFT[Math.min(4, off)] * soft}px)`;
            r.node.classList.toggle("on", on);
            if (!on) r.words?.forEach(([, s]) => { s.style.removeProperty("--p"); s.classList.remove("up"); });
          });
        }
        const r = rows[i];
        if (!r) return;
        if (r.gap) [...r.node.children].forEach((d, n) => { const f = Math.max(0, Math.min(1, ((t - r.start) / (r.end - r.start)) * 3 - n)); d.style.opacity = 0.25 + 0.75 * f; d.style.scale = 0.76 + 0.24 * f; });
        else for (const [w, s] of r.words) {
          const d = Math.max(0, Math.min(1, (t - w.start) / Math.max(1, w.end - w.start)));
          s.style.setProperty("--p", d);
          s.classList.toggle("up", d > 0);
        }
        r.under?.classList.toggle("open", t >= r.answer[0].start - 250 && t < r.answer.at(-1).end + 450);
      },
      still: () => true,
    };
  }

  // --- The right side ---------------------------------------------------------------------------------------

  function quiet(title, body) { const q = el("div", "quiet"); q.append(el("h2", null, title), el("p", "aside", body)); return q; }
  const pill = (label, on, act) => { const b = el("button", `pill${on ? " lit" : ""}`, label); b.addEventListener("click", act); return b; };

  async function drawRight() {
    const s = song;
    scene = null;
    const looks = $("now-looks");
    looks.replaceChildren();
    $("now-sides").replaceChildren(pill("Letra", side === "words", () => { side = "words"; drawRight(); }), pill("A continuación", side === "queue", () => { side = "queue"; drawRight(); }));
    if (!s) { right.replaceChildren(quiet("Nada suena todavía", "Elige una canción y su letra aparecerá aquí.")); return; }
    if (side === "queue") { drawn = ""; queue(); return; }
    right.replaceChildren(quiet("Buscando la letra", "Se consultan varias bibliotecas a la vez."));
    let found;
    try {
      const own = Words.versions.chosen(s.id);
      found = own ? { lines: own } : await Words.of(s);
    } catch { found = null; }
    if (song !== s || side !== "words" || box.hidden) return;
    if (!found) { right.replaceChildren(quiet("Sin conexión", "Las letras necesitan conexión la primera vez.")); return; }
    const lines = found.lines ?? [];
    const written = () => window.ShinyLine.create(lines.map((l, i) => ({ words: Words.timed(l, lines[i + 1]?.start ?? l.start + 5000) })), { length: base.dur || s.duration_ms, seedText: s.id, dice });
    // A song without words is still drawn, as one line from end to end.
    if (!lines.length && (found.plain || style !== "line")) {
      if (!found.plain) { right.replaceChildren(quiet("Esta no tiene letra", "Ninguna de las bibliotecas de letras tiene esta canción.")); looks.append(pill("Dibujarla en una línea", false, () => { style = "line"; localStorage.setItem("shiny.nowStyle", style); drawRight(); })); return; }
      const p = el("div", "plain-words");
      p.append(...found.plain.map((l) => el("p", null, l || "\u00a0")));
      right.replaceChildren(p);
    } else {
      scene = { sky: () => sky(lines), line: written, verse: () => verse(lines) }[style]();
      right.replaceChildren(scene.node);
      looks.append(...[["sky", "Constelaciones"], ["line", "Línea"], ["verse", "Página"]].map(([k, name]) => pill(name, style === k, () => { style = k; localStorage.setItem("shiny.nowStyle", k); drawRight(); })));
    }
    const alone = list.classList.contains("words-alone");
    looks.append(pill(alone ? "Salir" : "Solo letra", false, () => only(!alone)));
  }

  function songRows(songs, act) {
    const ol = el("ol", "songs");
    ol.append(...songs.map((s, i) => row(s, () => act(i))));
    return ol;
  }
  /** The whole queue, the one that's on marked. */
  function queue() {
    const st = window.shiny.last, ids = `${st.index}|${st.queue.map((s) => s.id).join()}`;
    if (ids === drawn) return;
    drawn = ids;
    const b = el("div", "now-queue");
    b.append(el("h1", null, "A continuación"), songRows(st.queue, (i) => invoke("jump", { index: i, id: st.queue[i].id })));
    right.replaceChildren(b);
    b.querySelectorAll("li")[st.index]?.scrollIntoView({ block: "center" });
    window.shiny.mark();
  }

  /** The words alone: the rooms, the cover and the player put away. */
  function only(on) {
    list.classList.toggle("words-alone", on);
    if (on) drawer();
    drawRight();
  }

  // The drawer at the right edge while the words are alone: what's next, and a search.
  let finding = false, timer = 0, drawerIds = "";
  function drawer() {
    const d = $("now-drawer"), st = window.shiny.last;
    const tabs = el("div", "chips");
    tabs.append(pill("A continuación", !finding, () => { finding = false; drawer(); }), pill("Buscar", finding, () => { finding = true; drawer(); }));
    if (!finding) {
      drawerIds = st.queue.map((s) => s.id).join();
      d.replaceChildren(tabs, st.queue.length > 1 ? songRows(st.queue, (i) => invoke("jump", { index: i, id: st.queue[i].id })) : el("p", "aside", "No hay más canciones en la fila. Búscalas aquí al lado."));
      window.shiny.mark();
      return;
    }
    const input = el("input", "drawer-find"), out = el("div", "drawer-out");
    input.placeholder = "Canciones";
    input.spellcheck = false;
    input.addEventListener("input", () => {
      clearTimeout(timer);
      timer = setTimeout(async () => {
        const query = input.value.trim();
        if (!query) { out.replaceChildren(); return; }
        try {
          const songs = await invoke("search", { query });
          if (input.value.trim() === query) out.replaceChildren(songs.length ? songRows(songs, (i) => invoke("play", { queue: songs, index: i })) : el("p", "aside", "Nada con ese nombre."));
        } catch (err) { out.replaceChildren(el("p", "aside", String(err))); }
      }, 380);
    });
    d.replaceChildren(tabs, input, out);
    input.focus();
  }

  // --- The left side: the cover, with the song's own film over it --------------------------------------------

  const film = $("now-film");
  function dropFilm() { film.oncanplay = null; film.classList.remove("on"); film.pause(); film.removeAttribute("src"); film.load(); }
  function drawLeft() {
    const s = song;
    dropFilm();
    if (s?.art) $("now-art").src = s.art; else $("now-art").removeAttribute("src");
    put($("now-title"), s?.title ?? "");
    put($("now-artist"), s?.artists ?? "");
    put($("now-album"), s?.album ?? "");
    $("now-left").hidden = !s;
    if (!s) return;
    // The cover itself in motion, when the album has one; else the song's own video.
    const asked = window.ShinyArt.on("shiny.movingCovers") ? invoke("song_film", { song: s }).catch(() => null) : Promise.resolve(null);
    asked.then((url) => {
      if (song !== s || box.hidden) return;
      if (!url) { ownVideo(s); return; }
      film.loop = true;
      film.src = window.ShinyArt.filmUrl(url, 1080);
      film.oncanplay = () => { film.oncanplay = null; film.classList.add("on"); if (base.playing) film.play().catch(() => {}); };
    });
  }
  function ownVideo(s) {
    if (localStorage.getItem("shiny.deskVideo") === "0") return;
    film.loop = false;
    const take = (clips) => {
      const own = clips.find((c) => c.own);
      if (!own || song !== s || box.hidden || film.getAttribute("src")) return;
      film.src = `http://media.localhost/video/${own.id}`;
      film.oncanplay = () => { film.oncanplay = null; film.currentTime = now() / 1000; film.classList.add("on"); if (base.playing) film.play().catch(() => {}); };
    };
    const channel = new window.__TAURI__.core.Channel();
    channel.onmessage = take;
    invoke("clips", { song: s, foundSoFar: channel }).then(take).catch(() => {});
  }
  $("now-artist").addEventListener("click", async () => { const id = song && await window.shiny.artistOf(song); if (id) { close(); window.shiny.openArtist(id); } });

  // --- Opening, closing, and each frame ----------------------------------------------------------------------

  function open(which) {
    if (which) side = which;
    if (box.hidden) {
      box.hidden = false;
      song = undefined;
      if (window.shiny.last) apply(window.shiny.last);
      running = true;
      last = 0;
      requestAnimationFrame(frame);
    } else drawRight();
  }
  function close() {
    if (box.hidden) return;
    box.hidden = true;
    running = false;
    scene = null;
    right.replaceChildren();
    list.classList.remove("words-alone");
    dropFilm();
  }
  window.shiny.closeNow = close;
  // The bar's key for the words: in the panel at the right, as on the phone.
  $("lyrics-key").addEventListener("click", () => { close(); window.shiny.showNext("words"); });
  $("open-now").addEventListener("click", () => (box.hidden ? open() : close()));
  $("now-down").addEventListener("click", close);
  document.querySelector(".side").addEventListener("click", close);
  document.addEventListener("keydown", (e) => {
    if (e.key !== "Escape" || box.hidden || !$("desk").hidden || !$("modal").hidden) return;
    if (list.classList.contains("words-alone")) only(false); else close();
  });

  let last = 0, rest = 0;
  function frame(t) {
    if (!running) return;
    requestAnimationFrame(frame);
    const dt = last ? Math.min(0.1, (t - last) / 1000) : 0.016;
    last = t;
    // Paused, once everything has come to rest nothing is drawn, but a look now and then for a seek.
    if (!scene || (!base.playing && scene.still() && t - rest < 250)) return;
    rest = t;
    scene.step(now(), dt);
  }

  function apply(st) {
    base = { pos: st.position_ms, at: performance.now(), playing: st.playing && !st.loading, dur: st.duration_ms };
    if (sideOn && (st.index != null ? st.queue[st.index] : null)?.id !== sideSong?.id) drawSide();
    if (box.hidden) return;
    const s = st.index != null ? st.queue[st.index] : null;
    if (song === undefined || s?.id !== song?.id) { song = s ?? null; drawLeft(); drawRight(); }
    else if (side === "queue") queue();
    if (list.classList.contains("words-alone") && !finding && drawerIds !== st.queue.map((x) => x.id).join()) drawer();
    if (film.classList.contains("on")) {
      if (base.playing && film.paused && !film.ended) film.play().catch(() => {});
      if (!base.playing && !film.paused) film.pause();
      const at = base.pos / 1000;
      if (!film.loop && film.duration && at < film.duration - 1 && Math.abs(film.currentTime - at) > 1.5) film.currentTime = at;
    }
  }
  window.shiny.listeners.push(apply);

  // --- The words in the panel at the window's right: the page that's sung, as on the phone ---------------------

  const sideBox = $("side-words"), fromKey = $("next-from");
  let sideOn = false, sideSong, sideScene = null, sideRest = 0;
  const sideNow = () => {
    const p = base.pos + (base.playing ? performance.now() - base.at : 0);
    return (base.dur ? Math.min(p, base.dur) : p) + (sideSong ? Words.shift.of(sideSong.id) : 0);
  };
  function sideFrame(t) {
    if (!sideOn) return;
    requestAnimationFrame(sideFrame);
    if (!sideScene || (!base.playing && t - sideRest < 250)) return;
    sideRest = t;
    sideScene.step(sideNow(), 0.016);
  }
  async function drawSide() {
    const st = window.shiny.last, s = st?.index != null ? st.queue[st.index] : null;
    sideSong = s ?? null;
    sideScene = null;
    fromKey.hidden = true;
    if (!s) { sideBox.replaceChildren(quiet("Nada suena", "Elige una canción y su letra saldrá aquí.")); return; }
    sideBox.replaceChildren(quiet("Buscando la letra", "Se consultan varias bibliotecas a la vez."));
    let found;
    try {
      const own = Words.versions.chosen(s.id);
      found = own ? { lines: own, own: true } : await Words.of(s);
    } catch { found = null; }
    if (!sideOn || sideSong !== s) return;
    if (!found) { sideBox.replaceChildren(quiet("Sin conexión", "Las letras necesitan conexión la primera vez.")); return; }
    // Where the words came from; a press goes to the other versions there are.
    fromKey.hidden = false;
    fromKey.textContent = found.own ? Words.versions.label(s.id) : `Auto${found.from ? ` · ${found.from}` : ""}`;
    const lines = found.lines ?? [];
    if (lines.length) {
      sideScene = verse(lines, s, 2.2);
      sideBox.replaceChildren(sideScene.node);
      sideScene.step(sideNow(), 0.016);
    } else if (found.plain) {
      const p = el("div", "plain-words");
      p.append(...found.plain.map((l) => el("p", null, l || "\u00a0")));
      sideBox.replaceChildren(p);
    } else sideBox.replaceChildren(quiet("Esta no tiene letra", "Ninguna de las bibliotecas de letras tiene esta canción."));
  }
  fromKey.addEventListener("click", async () => {
    const s = sideSong;
    if (!s || Words.versions.asking(s.id)) return;
    const asking = Words.versions.next(s);
    fromKey.textContent = Words.versions.label(s.id);
    await asking;
    if (sideSong === s) drawSide();
  });
  window.shiny.sideWords = (on) => {
    if (on === sideOn) return;
    sideOn = on;
    if (!on) { sideScene = null; sideBox.replaceChildren(); return; }
    drawSide();
    requestAnimationFrame(sideFrame);
  };
  window.shiny.layQueue?.();
  /** How the words are drawn, chosen from the welcome too: sky, line or verse. */
  window.shiny.nowStyle = (k) => { if (k) { style = k; localStorage.setItem("shiny.nowStyle", k); } return style; };
})();
