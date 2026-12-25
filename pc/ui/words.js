// A song's words: read into lines and words with their times, and drawn in Shiny's nine looks.
(() => {
  const invoke = (...a) => window.shiny.invoke(...a);
  const tidy = (s) => (s || "").replace(/\s+/g, " ").trim();
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const read = (key) => { try { return JSON.parse(localStorage.getItem(key) || "{}"); } catch { return {}; } };

  const LOOKS = [["Stage", "Escenario"], ["Karaoke", "Karaoke"], ["Neon", "Neón"], ["Cascade", "Cascada"], ["Headline", "Titular"], ["Mural", "Mural"], ["Fisheye", "Ojo de pez"], ["Typewriter", "Máquina"], ["Wave", "Ola"]];

  // --- Reading ---------------------------------------------------------------------------------

  /** TTML's clock: 27.395, 1:05.20, 12.5s, 250ms. In ms, or null. */
  function clock(v) {
    v = (v || "").trim();
    if (!v) return null;
    if (v.endsWith("ms")) return Number(v.slice(0, -2));
    const n = v.replace(/s$/, "").split(":").map(Number);
    return n.some(Number.isNaN) ? null : Math.round(n.reduce((a, b) => a * 60 + b, 0) * 1000);
  }

  /** Apple's word-timed lyrics: a <p> a line, a <span> a syllable; the space between them divides words. */
  function ttml(doc) {
    const xml = new DOMParser().parseFromString(doc, "application/xml");
    if (xml.getElementsByTagName("parsererror").length) return [];
    const lines = [];
    for (const p of xml.getElementsByTagName("p")) {
      const main = [], back = [];
      const open = new Map([[main, false], [back, false]]);
      const walk = (node, into) => {
        for (const c of node.childNodes) {
          if (c.nodeType === 3) {
            if (/^\s*$/.test(c.data)) { if (c.data) open.set(into, false); }
            else if (into.length && open.get(into)) { into[into.length - 1].text += c.data.trim(); if (/\s$/.test(c.data)) open.set(into, false); }
            continue;
          }
          if (c.nodeType !== 1) continue;
          const role = c.getAttribute("ttm:role");
          if (role === "x-translation" || role === "x-roman") continue;
          const list = role === "x-bg" ? back : into;
          const start = clock(c.getAttribute("begin")), end = clock(c.getAttribute("end"));
          if (start == null || end == null || c.getElementsByTagName("span").length) { walk(c, list); continue; }
          const text = c.textContent;
          if (!text.trim()) { open.set(list, false); continue; }
          if (open.get(list) && !/^\s/.test(text)) { const w = list[list.length - 1]; w.text += text.trim(); w.end = end; }
          else list.push({ text: text.trim(), start, end });
          open.set(list, !/\s$/.test(text));
        }
      };
      walk(p, main);
      const start = clock(p.getAttribute("begin")) ?? main[0]?.start;
      const text = main.length ? main.map((w) => w.text).join(" ") : tidy(p.textContent);
      if (start == null || !text) continue;
      lines.push({ start: Math.min(start, main[0]?.start ?? start), end: main.at(-1)?.end ?? clock(p.getAttribute("end")), text, words: main, back });
    }
    return lines.sort((a, b) => a.start - b.start);
  }

  const line = (l) => ({ start: l.at, end: null, text: tidy(l.text), words: l.words ?? [], back: l.back ?? [] });

  /** What the player's side found, as {lines, plain}: lines in time, or the words alone. */
  function normal(found, song) {
    if (!found) return { lines: null, plain: null };
    const from = found.from || "";
    if (found.ttml) {
      const lines = ttml(found.ttml);
      const last = lines.at(-1);
      // Another cut's times are no use.
      if (lines.length && (!song.duration_ms || (last.end ?? last.start) <= song.duration_ms + 8000)) return { lines, plain: null, from };
    }
    if (found.synced && found.lines.length) return { lines: found.lines.map(line), plain: null, from };
    return { lines: null, plain: found.lines.length ? found.lines.map((l) => tidy(l.text)) : null, from };
  }

  // The last few songs' words, so desktop mode and Reproduciendo ask once between them.
  const asked = new Map();
  function of(song) {
    if (!asked.has(song.id)) {
      const p = invoke("lyrics", { song }).then((l) => normal(l, song));
      p.catch(() => asked.delete(song.id));
      asked.set(song.id, p);
      if (asked.size > 8) asked.delete(asked.keys().next().value);
    }
    return asked.get(song.id);
  }

  // --- Each song's own adjustments ---------------------------------------------------------------

  const shifts = read("shiny.shift");
  const shift = {
    of: (id) => shifts[id] || 0,
    move(id, by) {
      const to = Math.max(-10000, Math.min(10000, shift.of(id) + by));
      if (to) shifts[id] = to; else delete shifts[id];
      localStorage.setItem("shiny.shift", JSON.stringify(shifts));
    },
  };

  /** "Otras letras": the other timed words LRCLIB has, gone through one press at a time. The one chosen is kept. */
  const kept = read("shiny.versions");
  const found = new Map(), at = new Map(), asking = new Set();
  const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  const versions = {
    chosen: (id) => kept[id]?.map(line) ?? null,
    label(id) {
      if (asking.has(id)) return "Buscando…";
      if (found.get(id)?.length === 0) return "No hay otras";
      if (at.get(id) > 0) return `Letra ${at.get(id)} de ${found.get(id).length}`;
      return kept[id] ? "Letra guardada" : "Otras letras";
    },
    async next(song) {
      const id = song.id;
      if (asking.has(id)) return;
      if (!found.has(id)) {
        asking.add(id);
        try { found.set(id, await invoke("lyrics_versions", { song })); } finally { asking.delete(id); }
      }
      const all = found.get(id);
      if (!all.length) return;
      const from = at.get(id) ?? (kept[id] ? all.findIndex((v) => same(v, kept[id])) + 1 : 0);
      const to = (from + 1) % (all.length + 1);
      at.set(id, to);
      delete kept[id];
      if (to) kept[id] = all[to - 1];
      const ids = Object.keys(kept);
      if (ids.length > 60) delete kept[ids[0]];
      localStorage.setItem("shiny.versions", JSON.stringify(kept));
    },
    asking: (id) => asking.has(id),
  };

  // --- Words and voices --------------------------------------------------------------------------

  /** A line's words with their times: the library's, or the line's time shared out by their length. */
  function timed(l, until) {
    if (l.words.length) return l.words;
    const parts = l.text.split(" ").filter(Boolean);
    const letters = parts.reduce((n, p) => n + p.length + 2, 0);
    const span = Math.max(300, Math.min(letters * 110, (l.end ?? until) - l.start));
    let from = l.start;
    return parts.map((text) => { const w = { text, start: from, end: from + (span * (text.length + 2)) / letters }; from = w.end; return w; });
  }

  const lead = (text) => tidy(text.replace(/\([^()]*\)/g, " ")) || text;

  /** What the lead sings, and the answering voice: what's in brackets, and what the library kept apart. */
  function voices(lines, i) {
    const l = lines[i];
    if (!l) return [[], []];
    const inside = [], outside = [];
    let depth = 0;
    for (const w of timed(l, lines[i + 1]?.start ?? l.start + 5000)) {
      (depth > 0 || w.text.includes("(") ? inside : outside).push(w);
      for (const c of w.text) { if (c === "(") depth++; else if (c === ")") depth = Math.max(0, depth - 1); }
    }
    return outside.length ? [outside, [...inside, ...l.back].sort((a, b) => a.start - b.start)] : [inside, l.back];
  }

  const silent = (l) => !/[\p{L}\p{N}]/u.test(l.text);
  /** The stretch with nothing to sing after line [i] (-1: the opening), of seven seconds or more. */
  function pauseAfter(lines, i) {
    const until = lines.slice(i + 1).find((l) => !silent(l))?.start;
    if (until == null) return null;
    const l = lines[i];
    // A held last word is given its time before the count begins.
    const from = !l ? 0 : silent(l) ? l.start : (timed(l, lines[i + 1]?.start ?? until).at(-1)?.end ?? l.start) + 2000;
    return until - from >= 7000 ? { from, until } : null;
  }

  // --- The looks: each builds its piece, and steps it to the song's time ---------------------------

  const flip = (e, name, on) => { if (!!e[`_${name}`] !== on) { e[`_${name}`] = on; e.classList.toggle(name, on); } };
  const done = (w, t) => Math.max(0, Math.min(1, (t - w.start) / Math.max(1, w.end - w.start)));
  function rowsOf(words, letters, most = 99) {
    const out = [];
    for (const w of words) {
      const r = out.at(-1);
      if (!r || r.length >= most || r.reduce((n, x) => n + x.text.length + 1, 0) + w.text.length > letters) out.push([w]); else r.push(w);
    }
    return out;
  }

  /** One to three words to a row, arriving as they're sung, the rows leaning like a poster's. */
  function stage(words) {
    const rows = rowsOf(words, 13, 3), body = el("div", "wb stage-w");
    const all = rows.map((r) => {
      const box = el("div", "st-row");
      const ws = r.map((w) => { const s = el("span", "st", w.text); box.append(s); return [w, s]; });
      body.append(box);
      return { box, ws, from: r[0].start };
    });
    return {
      body, size: rows.length > 2 ? 96 : 120, next: false,
      step(t) {
        let at = 0;
        all.forEach((r, i) => { if (r.from <= t) at = i; });
        const first = Math.max(0, at - 2);
        all.forEach((r, i) => {
          flip(r.box, "gone", i < first || i > first + 2);
          for (const [w, s] of r.ws) { flip(s, "came", t >= w.start - 60); flip(s, "now", t >= w.start - 60 && t < w.end + 120); }
        });
      },
    };
  }

  /** The whole line, filled from left to right as it's sung. */
  function swept(words, size, poster) {
    const body = el("div", `wb flow${poster ? " poster" : ""}`);
    const ws = words.map((w) => {
      const s = el("span", "sw"), full = el("span", "full", w.text);
      s.append(el("span", "base", w.text), full);
      body.append(s);
      return [w, s, full];
    });
    return {
      body, size, next: true,
      step(t) {
        for (const [w, s, full] of ws) {
          const d = done(w, t);
          flip(s, "up", d > 0 && d < 1);
          if (s._d !== d) { s._d = d; full.style.clipPath = d >= 1 ? "none" : `inset(-0.4em ${((1 - d) * 100).toFixed(1)}% -0.4em ${d > 0 ? "-0.4em" : "0"})`; }
        }
      },
    };
  }

  /** Tubes of light: unlit until sung, breathing with the beat. */
  function neon(words, size) {
    const body = el("div", "wb flow neon");
    const ws = words.map((w) => { const s = el("span", "nw", w.text); body.append(s); return [w, s]; });
    return { body, size, next: true, step(t, beat) { for (const [w, s] of ws) flip(s, "lit", t >= w.start - 40); body.style.scale = (1 + 0.035 * beat).toFixed(3); } };
  }

  /** Narrow heavy capitals, a word or two at a time, thrown in sideways. */
  function headline(words, size) {
    const parts = rowsOf(words, 10, 2), body = el("div", "wb head-w");
    let shown = -1;
    return {
      body, size, next: false,
      step(t) {
        let at = 0;
        parts.forEach((p, i) => { if (p[0].start <= t + 60) at = i; });
        if (at === shown) return;
        shown = at;
        for (const o of body.children) { if (!o.classList.contains("off")) { o.classList.add("off"); setTimeout(() => o.remove(), 220); } }
        const s = el("div", "hw", parts[at].map((w) => w.text).join(" "));
        body.append(s);
        // Wide words are set smaller, not cut.
        const room = body.clientWidth;
        if (room && s.scrollWidth > room) s.style.fontSize = `${Math.max(0.3, room / s.scrollWidth).toFixed(3)}em`;
      },
    };
  }

  const SPOTS = [[-270, -140, -8], [260, -115, 6], [-260, 118, 5], [270, 150, -6], [20, -175, 3], [-20, 178, -4]];
  /** The words being sung large in the middle, the lines before left about them in a hurried hand. */
  function mural(words, lines, i) {
    const h = headline(words, 128), box = el("div", "mural");
    for (let j = Math.max(0, i - SPOTS.length); j < i; j++) {
      const text = lead(lines[j].text).split(" ").slice(0, 3).join(" ");
      if (!text) continue;
      const [x, y, lean] = SPOTS[j % SPOTS.length], s = el("span", "mw", text);
      s.style.cssText = `transform: translate(-50%, -50%) translate(${x}px, ${y}px) rotate(${lean}deg); opacity: ${Math.max(0.1, 0.42 - 0.05 * (i - j))}`;
      box.append(s);
    }
    return { ...h, behind: box };
  }

  /** Seen through a round lens: the middle of each row swells. */
  function fisheye(words, size) {
    const body = el("div", "wb fish"), ws = [];
    for (const r of rowsOf(words, 18)) {
      const row = el("div", "fr"), many = r.reduce((n, w) => n + w.text.length + 1, -1);
      let k = 0;
      r.forEach((w, n) => {
        const s = el("span", "fw");
        for (const c of (n ? " " : "") + w.text) {
          const across = many < 2 ? 0 : (k++ / (many - 1)) * 2 - 1, swell = 1.38 - 0.62 * across * across;
          const letter = el("span", "fl", c === " " ? "\u00a0" : c);
          letter.style.transform = `perspective(900px) scale(${(0.8 + 0.2 * swell).toFixed(3)}, ${swell.toFixed(3)}) rotateY(${(across * 40).toFixed(1)}deg)`;
          s.append(letter);
        }
        row.append(s);
        ws.push([w, s]);
      });
      body.append(row);
    }
    return { body, size, next: true, step(t) { for (const [w, s] of ws) { flip(s, "came", t >= w.start); flip(s, "now", t >= w.start && t < w.end); } } };
  }

  /** Typed as it's sung, with the cursor at the end; the whole line holds its place unseen. */
  function typed(words, size) {
    const body = el("div", "wb typed"), on = el("span"), cursor = el("i", null, "▌"), rest = el("span", "rest");
    body.append(on, cursor, rest);
    const whole = words.map((w) => w.text).join(" ");
    rest.textContent = whole;
    let shown = "";
    return {
      body, size, next: true,
      step(t) {
        const now = words.map((w) => w.text.slice(0, Math.min(w.text.length, Math.floor(done(w, t) * w.text.length * 1.4)))).join(" ").trimEnd();
        if (now !== shown) { shown = now; on.textContent = now; rest.textContent = whole.slice(now.length); }
        flip(cursor, "dark", Math.floor(t / 400) % 2 !== 0);
      },
    };
  }

  /** The letters ride a wave; those already sung are filled with the colour. */
  function wave(words, size) {
    const body = el("div", "wb flow wavy"), ws = [];
    let before = 0;
    for (const w of words) {
      const s = el("span", "wv");
      const letters = [...w.text].map((c, i) => { const x = el("span", null, c); s.append(x); return [x, before + i]; });
      before += w.text.length + 1;
      body.append(s);
      ws.push([w, letters]);
    }
    return {
      body, size, next: true,
      step(t) {
        for (const [w, letters] of ws) {
          const sung = done(w, t) * letters.length, high = t >= w.start && t < w.end + 150 ? 0.14 : 0.05;
          letters.forEach(([x, k], i) => { flip(x, "came", i < sung); x.style.transform = `translateY(${(Math.sin(t / 230 - k * 0.55) * high).toFixed(3)}em)`; });
        }
      },
    };
  }

  /** Three dots that fill as the wait goes by, and the seconds left. */
  function countdown(wait, big) {
    const body = el("div", "wb wait-w"), dots = el("div", "cd"), said = el("span");
    dots.append(...[0, 1, 2].map(() => { const d = el("i"); d.append(el("b")); return d; }));
    body.append(dots, said);
    return {
      body, size: big ? 30 : 16, next: false,
      step(t) {
        const part = Math.max(0, Math.min(1, (t - wait.from) / (wait.until - wait.from)));
        [...dots.children].forEach((d, i) => { const f = Math.max(0, Math.min(1, part * 3 - i)); d.firstChild.style.cssText = `opacity:${f.toFixed(2)};transform:scale(${(0.6 + 0.55 * f).toFixed(2)})`; });
        window.shiny.put(said, `La letra vuelve en ${Math.max(0, Math.ceil((wait.until - t) / 1000))} s`);
      },
    };
  }

  /** The song as a column: the line being sung large and sharp, those about it smaller and softer. */
  function cascade(lines) {
    const body = el("div", "wb casc"), rows = new Map();
    let shown = null;
    const place = (e, d) => {
      const far = Math.abs(d);
      e.style.transform = `translateY(calc(-50% + ${d * 92 + Math.max(-1, Math.min(1, d)) * 16}px)) scale(${(1 - 0.32 * Math.min(1, far)).toFixed(3)})`;
      e.style.opacity = far > 2 ? 0 : Math.max(0, 1 - 0.3 * far);
      e.style.filter = far ? `blur(${Math.min(3, far) * 2.2}px)` : "none";
      e.classList.toggle("now", d === 0);
    };
    return {
      body, size: 54, next: false,
      step(_t, _beat, index) {
        if (index === shown) return;
        const way = shown == null || index > shown ? 1 : -1;
        shown = index;
        for (const [i, e] of rows) if (i < index - 2 || i > index + 1) { place(e, i - index); rows.delete(i); setTimeout(() => e.remove(), 600); }
        for (let i = index - 2; i <= index + 1; i++) {
          if (!lines[i]) continue;
          let e = rows.get(i);
          if (!e) {
            e = el("p", null, lead(lines[i].text) || "♪");
            e.style.fontSize = `${Math.max(34, (54 * 30) / Math.max(30, lines[i].text.length))}px`;
            place(e, i - index + way);
            body.append(e);
            rows.set(i, e);
            void e.offsetWidth;
          }
          place(e, i - index);
        }
      },
    };
  }

  // --- Drawing in a box ----------------------------------------------------------------------------

  /** Draws in [host]: give it a song's lines, then step it with the song's time as often as it should move. */
  function create(host) {
    let lines = null, text = "", key = null, leaf = null, back = null, backKey = null;
    let index = -2, wait = null;

    function piece(p, k, o) {
      const box = el("div", `wl ${o.big ? "big" : "small"} look-${o.look}`);
      if (p.behind) box.append(p.behind);
      box.append(p.body);
      if (p.next && o.next) box.append(el("p", "nx", o.next));
      const old = leaf?.box;
      if (old) { old.classList.add("out"); setTimeout(() => old.remove(), 460); }
      host.append(box);
      // As large as its look asks for, or what fits.
      let size = p.size;
      p.body.style.fontSize = `${size}px`;
      if (!p.body.classList.contains("head-w") && !p.body.classList.contains("casc")) {
        const wide = () => Math.max(p.body.scrollWidth, ...[...p.body.children].map((c) => c.offsetWidth));
        while (size > p.size * 0.36 && (box.scrollHeight > host.clientHeight + 2 || wide() > host.clientWidth + 1)) { size *= 0.93; p.body.style.fontSize = `${size.toFixed(1)}px`; }
      }
      leaf = { ...p, box };
      key = k;
    }

    function answering(said, k, o) {
      if (k === backKey) return;
      backKey = k;
      back?.box.remove();
      back = null;
      if (!said) return;
      const box = el("div", `bk ${o.big ? "big" : "small"}${o.look === "Cascade" || !o.big ? " under" : ""}`);
      const ws = said.map((w) => { const s = el("span", null, w.text); box.append(s); return [w, s]; });
      host.append(box);
      back = { box, step(t) { for (const [w, s] of ws) flip(s, "came", t >= w.start - 60); } };
    }

    function pick(o) {
      const [sung] = voices(lines, index), big = o.big;
      if (!sung.length) return { body: el("div", "wb lone", "♪"), size: big ? 90 : 28, next: false, step() {} };
      switch (o.look) {
        case "Stage": return big ? stage(sung) : swept(sung, 32, true);
        case "Neon": return neon(sung, big ? 84 : 32);
        case "Headline": return { ...headline(sung, big ? 150 : 40), next: !big };
        case "Mural": return big ? mural(sung, lines, index) : { ...headline(sung, 40), next: true };
        case "Fisheye": return fisheye(sung, big ? 68 : 28);
        case "Typewriter": return typed(sung, big ? 58 : 28);
        case "Wave": return wave(sung, big ? 78 : 32);
        default: return swept(sung, big ? 70 : 32, false);
      }
    }

    return {
      /** The lines to draw, or what to say when there are none. */
      set(l, said = "") { lines = l; text = said; key = null; index = -2; answering(null, null, {}); },
      again() { key = null; },
      step(t, o) {
        if (!lines) {
          if (key !== `said|${text}|${o.big}`) piece({ body: el("div", "wb said", text), size: o.big ? 28 : 17, next: false, step() {} }, `said|${text}|${o.big}`, o);
          return;
        }
        let i = -1;
        for (let k = 0; k < lines.length && lines[k].start <= t + 150; k++) i = k;
        if (i !== index) { index = i; wait = pauseAfter(lines, i); }
        if (wait && t >= wait.from && t < wait.until - 400) {
          const k = `wait|${wait.from}|${o.big}`;
          if (key !== k) piece(countdown(wait, o.big), k, o);
          answering(null, null, o);
        } else {
          const flow = o.look === "Cascade" && o.big, k = flow ? "cascade" : `${index}|${o.look}|${o.big}`;
          if (key !== k) piece(flow ? cascade(lines) : pick(o), k, { ...o, next: lines[index + 1] ? lead(lines[index + 1].text) : "" });
          // The answering voice may still be going when the next line begins.
          const now = voices(lines, index)[1], last = voices(lines, index - 1)[1];
          if (now.length && t >= now[0].start - 60) answering(now, `b${index}|${o.big}`, o);
          else if (last.length && t < last.at(-1).end + 600) answering(last, `b${index - 1}|${o.big}`, o);
          else answering(null, null, o);
        }
        leaf.step(t, o.beat || 0, index);
        back?.step(t);
      },
    };
  }

  window.ShinyWords = { LOOKS, of, create, shift, versions, timed, voices, lead };
})();
