// Escuchar's own pieces, as in Shiny for PC: the head printed in dots, and the shelves made from what's heard.
(() => {
  const { invoke } = window.shiny;

  // --- The head: a picture printed as white dots, which every so often fly to make the next one ---------

  const STATUES = ["statue", "god_zeus", "god_hera", "god_apollo", "god_nike", "god_smyrna", "god_artemis", "god_poseidon", "god_athena", "god_hermes", "god_aphrodite", "god_dionysus"].map((n) => ({ url: `statues/${n}.jpg` }));
  const HOLD = 9000, STILL = 3500, RESUME = 1200;   // ms a figure stays; how long the page must rest first
  const RESPONSE = 3.6;                             // seconds of the change's spring
  const DOT = 2.8, ANGLE = 0.6, CONTRAST = 1.45, SMALLEST = 0.3, SHARES = 24, CURVE = 1024;
  /** Whether the dots take the photograph's own colours, as "A color" on the phone. Off, they're white. */
  const inColour = () => window.shiny.look.get() === "colour";
  const WHITE = [1, 1, 1];

  /** The brightness of [figure] over a box of w by h, cropped to fill it. */
  async function print(figure, w, h) {
    const img = new Image();
    if (figure.photo) img.crossOrigin = "anonymous";
    img.src = figure.url;
    await img.decode();
    const c = document.createElement("canvas");
    c.width = w; c.height = h;
    const g = c.getContext("2d", { willReadFrequently: true });
    const k = Math.max(w / img.width, h / img.height);
    // Statues are portraits; an artist's photograph has the face lower.
    g.drawImage(img, (w - img.width * k) / 2, (h - img.height * k) * (figure.photo ? 0.4 : 0.2), img.width * k, img.height * k);
    const d = g.getImageData(0, 0, w, h).data;
    const tone = new Float32Array(w * h);
    for (let i = 0; i < tone.length; i++) tone[i] = (0.2126 * d[i * 4] + 0.7152 * d[i * 4 + 1] + 0.0722 * d[i * 4 + 2]) / 255;
    let low = 0, span = 1;
    if (figure.photo) {
      // Spread over the whole range: its darkest and lightest 3% are the ends.
      const hist = new Uint32Array(256);
      for (const t of tone) hist[Math.min(255, t * 255 | 0)]++;
      const cut = tone.length * 0.03;
      let lo = 0, hi = 255, n = 0;
      while (lo < 254 && n + hist[lo] < cut) n += hist[lo++];
      n = 0;
      while (hi > lo + 1 && n + hist[hi] < cut) n += hist[hi--];
      low = lo / 255; span = Math.max(24, hi - lo) / 255;
    }
    const at = (x, y) => Math.min(h - 1, Math.max(0, y | 0)) * w + Math.min(w - 1, Math.max(0, x | 0));
    const f = (x, y) => Math.min(1, Math.max(0, ((tone[at(x, y)] - low) / span - 0.5) * CONTRAST + 0.5));
    // Its colour at full strength, a little toward white: a dot's size already says how bright it is.
    f.hue = !figure.photo || !inColour() ? () => WHITE : (x, y) => {
      const i = at(x, y) * 4, r = d[i], g = d[i + 1], b = d[i + 2], top = Math.max(r, g, b, 1);
      return [r / top * 0.85 + 0.15, g / top * 0.85 + 0.15, b / top * 0.85 + 0.15];
    };
    return f;
  }

  /** Position along a Hilbert curve: cells near on the curve are near on the page. */
  function along(x, y) {
    let d = 0;
    for (let s = CURVE / 2; s >= 1; s /= 2) {
      const rx = x & s ? 1 : 0, ry = y & s ? 1 : 0;
      d += s * s * ((3 * rx) ^ ry);
      if (!ry) {
        if (rx) { x = CURVE - 1 - x; y = CURVE - 1 - y; }
        [x, y] = [y, x];
      }
    }
    return d;
  }

  /** The cells from darkest to brightest in equal shares, each share along the curve. */
  function ranked(tones, curve) {
    const n = tones.length, M = 2 ** 20;
    const by = Float64Array.from(tones, (t, i) => Math.floor(t * 65535) * M + i).sort();
    const out = new Uint32Array(n);
    let start = 0;
    for (let q = 1; q <= SHARES; q++) {
      const end = Math.floor(q * n / SHARES);
      const part = by.slice(start, end).map((v) => curve[v % M] * M + v % M).sort();
      for (let k = 0; k < part.length; k++) out[start + k] = part[k] % M;
      start = end;
    }
    return out;
  }

  /** Every dot of [a] with its place in [b]: from x, y; to x, y; both sizes; when it leaves; its own chance. */
  function pair(a, b, w, h) {
    const s = Math.sin(ANGLE), k = Math.cos(ANGLE);
    const xs = [0, w * k, -h * s, w * k - h * s], ys = [0, w * s, h * k, w * s + h * k];
    const X = [], Y = [], C = [], S = [];
    const cell = (v, size) => Math.min(CURVE - 1, (v + DOT) / (size + DOT * 2) * (CURVE - 1) | 0);
    for (let i = Math.floor(Math.min(...xs) / DOT); i <= Math.ceil(Math.max(...xs) / DOT); i++) {
      for (let j = Math.floor(Math.min(...ys) / DOT); j <= Math.ceil(Math.max(...ys) / DOT); j++) {
        const rx = (i + 0.5) * DOT, ry = (j + 0.5) * DOT;
        const x = k * rx + s * ry, y = -s * rx + k * ry;
        if (x < -DOT || x > w + DOT || y < -DOT || y > h + DOT) continue;
        X.push(x); Y.push(y); C.push(along(cell(x, w), cell(y, h)));
        const m = Math.imul(i, 73856093) ^ Math.imul(j, 19349663);
        S.push(((m ^ (m >>> 13)) & 255) / 255);
      }
    }
    const ta = X.map((x, i) => a(x, Y[i])), tb = X.map((x, i) => b(x, Y[i]));
    const oa = ranked(ta, C), ob = ranked(tb, C);
    const size = (t) => Math.sqrt(t) * DOT * 0.66;
    const out = new Float32Array(X.length * 14);
    let n = 0;
    for (let q = 0; q < X.length; q++) {
      const c = oa[q], g = ob[q], ra = size(ta[c]), rb = size(tb[g]);
      if (Math.max(ra, rb) < SMALLEST) continue;
      // From the foot of the picture up, a little unevenly: the face comes last.
      out.set([X[c], Y[c], X[g], Y[g], ra, rb, Math.min(1, Math.max(0, 0.72 * (1 - Y[c] / h) + 0.28 * S[c])), S[c], ...a.hue(X[c], Y[c]), ...b.hue(X[g], Y[g])], n++ * 14);
    }
    return { data: out.subarray(0, n * 14), n };
  }

  const VERTEX = `
    attribute vec4 way; attribute vec4 grain; attribute vec3 hueA; attribute vec3 hueB;
    uniform vec2 box; uniform float t; uniform float dpr; varying float radius; varying vec3 hue;
    void main() {
      float u = clamp((t / 0.94 - grain.z * 0.46) / 0.54, 0.0, 1.0);
      float e = u * u * (3.0 - 2.0 * u), lift = sin(3.14159265 * e), seed = grain.w;
      vec2 w = way.zw - way.xy;
      vec2 p = way.xy + w * e + vec2(-w.y, w.x) * lift * (seed - 0.5) * 0.4;
      p.x += sin(p.y / 62.0 + seed * 6.283 + t * 5.0) * lift * 11.0;
      p.y += cos(p.x / 54.0 + seed * 4.0 + t * 4.0) * lift * 11.0;
      float r = mix(grain.x, grain.y, e) * (1.0 - 0.38 * lift);
      radius = r * dpr;
      hue = mix(hueA, hueB, e);
      gl_PointSize = 2.0 * radius + 1.0;
      gl_Position = r < ${SMALLEST.toFixed(2)} ? vec4(2.0, 2.0, 0.0, 1.0) : vec4(p.x / box.x * 2.0 - 1.0, 1.0 - p.y / box.y * 2.0, 0.0, 1.0);
    }`;
  const FRAGMENT = `
    precision mediump float; varying float radius; varying vec3 hue;
    void main() {
      float a = clamp(radius + 0.5 - length(gl_PointCoord - 0.5) * (2.0 * radius + 1.0), 0.0, 1.0);
      gl_FragColor = vec4(hue * a, a);
    }`;

  function painter(canvas) {
    const gl = canvas.getContext("webgl", { alpha: true, antialias: false, depth: false, powerPreference: "low-power" });
    if (!gl) return null;
    const p = gl.createProgram();
    for (const [kind, code] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, FRAGMENT]]) {
      const s = gl.createShader(kind);
      gl.shaderSource(s, code); gl.compileShader(s); gl.attachShader(p, s);
    }
    gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) { console.error(gl.getProgramInfoLog(p)); return null; }
    gl.useProgram(p);
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    [["way", 4, 0], ["grain", 4, 16], ["hueA", 3, 32], ["hueB", 3, 44]].forEach(([name, size, from]) => {
      const at = gl.getAttribLocation(p, name);
      gl.enableVertexAttribArray(at);
      gl.vertexAttribPointer(at, size, gl.FLOAT, false, 56, from);
    });
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
    const uni = (n) => gl.getUniformLocation(p, n), time = uni("t");
    let n = 0;
    return {
      load(dots, w, h) {
        const dpr = devicePixelRatio || 1;
        canvas.width = Math.round(w * dpr); canvas.height = Math.round(h * dpr);
        gl.viewport(0, 0, canvas.width, canvas.height);
        gl.uniform2f(uni("box"), w, h);
        gl.uniform1f(uni("dpr"), dpr);
        gl.bufferData(gl.ARRAY_BUFFER, dots.data, gl.STATIC_DRAW);
        n = dots.n;
      },
      draw(t) { gl.uniform1f(time, t); gl.clear(gl.COLOR_BUFFER_BIT); gl.drawArrays(gl.POINTS, 0, n); },
      end() { gl.getExtension("WEBGL_lose_context")?.loseContext(); },
    };
  }

  /** The head of Escuchar. [artists] gives the listener's artists' pictures; the statues only while Shiny knows
   *  nobody. While [expected] says their artists are on the way, a light sweeps the place of the portrait. */
  function masthead(page, title, aside, artists, expected = () => false) {
    const box = document.createElement("header");
    box.className = "mast";
    const canvas = document.createElement("canvas");
    const h1 = document.createElement("h1");
    h1.textContent = title;
    const p = document.createElement("p");
    p.className = "aside";
    p.textContent = aside;
    // "Nº 318 · sáb 14 nov": the day of the year, as an issue of a magazine is numbered. On glass, as on the phone.
    const d = new Date(), n = Math.round((new Date(d.getFullYear(), d.getMonth(), d.getDate()) - new Date(d.getFullYear(), 0, 1)) / 864e5) + 1;
    const day = document.createElement("span");
    day.className = "day";
    day.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 0c.5 8.6 3.4 11.5 12 12-8.6.5-11.500 3.400-12 12-.5-8.600-3.400-11.500-12-12C8.600 11.500 11.500 8.600 12 0z"/></svg>';
    day.append(`Nº ${n}  ·  ${d.toLocaleDateString("es", { weekday: "short", day: "numeric", month: "short" }).replace(",", "")}`);
    // The page's name beside the day, as on the phone.
    const top = document.createElement("div");
    top.className = "day-row";
    const name = document.createElement("span");
    name.className = "mast-name";
    name.textContent = title;
    top.append(day, name);
    const ghost = document.createElement("div");
    ghost.className = "mast-ghost sk";
    // Its name only small, beside the day: the portrait has the head to itself.
    box.append(ghost, canvas, top);
    if (aside) box.append(p);

    let over = false, turn = 0, at = 0, moved = 0;
    const paint = painter(canvas);
    const wait = (ms) => new Promise((r) => setTimeout(r, ms));
    const seen = () => canvas.offsetParent !== null && !document.hidden && document.hasFocus() && page.scrollTop < box.offsetHeight * 0.8;
    const still = () => seen() && performance.now() - moved > 200;
    const onScroll = () => { moved = performance.now(); };
    page.addEventListener("scroll", onScroll, { passive: true });

    async function run() {
      const mine = ++turn;
      const gone = () => over || mine !== turn;
      const stillFor = async (ms) => { for (let n = 0; !gone() && n < ms;) { await wait(200); n = still() ? n + 200 : 0; } };
      const w = canvas.clientWidth, h = canvas.clientHeight;
      if (!w || !h || !paint) return;
      const skipped = new Set(), since = performance.now();
      while (!gone()) {
        const own = artists().filter((a) => !skipped.has(a.url));
        // Their artists as soon as there is one. While they're on the way, the light; the statues only while
        // Shiny knows nobody, or when twenty seconds have brought nothing.
        if (!own.length && expected() && performance.now() - since < 20000) {
          box.classList.add("loading");
          await wait(400);
          continue;
        }
        box.classList.remove("loading");
        const figures = own.length ? own : STATUES;
        const pick = [figures[at % figures.length], figures[(at + 1) % figures.length]];
        let prints;
        try {
          prints = await Promise.all(pick.map((f) => print(f, w, h).catch((e) => { skipped.add(f.url); throw e; })));
        } catch { if (figures === STATUES) return; continue; }
        if (gone()) return;
        // It begins where the last one ended, with the same dots: the change of one for the other can't be seen.
        paint.load(pair(prints[0], prints[1], w, h), w, h);
        paint.draw(0);
        canvas.classList.add("on");
        if (matchMedia("(prefers-reduced-motion: reduce)").matches) return;
        for (let held = 0; held < HOLD && !gone();) { await wait(250); if (seen()) held += 250; }
        await stillFor(STILL);
        let spent = 0, last = 0;
        while (!gone()) {
          if (!still()) { last = 0; await stillFor(RESUME); continue; }
          const now = await new Promise(requestAnimationFrame);
          if (last) spent += Math.min(1 / 30, (now - last) / 1000);
          last = now;
          const k = 2 * Math.PI / RESPONSE * spent, v = 1 - (1 + k) * Math.exp(-k);
          if (v > 0.9995) break;
          paint.draw(v);
        }
        if (gone()) return;
        paint.draw(1);
        at++;
      }
    }
    let timer = 0, width = 0;
    const size = new ResizeObserver(() => {
      if (!canvas.clientWidth || Math.abs(canvas.clientWidth - width) < 24) return;
      clearTimeout(timer);
      timer = setTimeout(() => { width = canvas.clientWidth; run(); }, width ? 250 : 0);
    });
    size.observe(canvas);
    return { box, end() { over = true; clearTimeout(timer); size.disconnect(); page.removeEventListener("scroll", onScroll); paint?.end(); } };
  }

  // --- For the listener: made from what they play, like and keep in lists, the same all day --------------

  const KEY = "shiny.foryou";
  /** The artists picked in the welcome: { id, name, art }. They start the recommendations; plays take over. */
  const chosen = () => { try { return JSON.parse(localStorage.getItem("shiny.startArtists") || "[]"); } catch { return []; } };
  const chosenSign = () => chosen().map((a) => a.id).join(",");
  const first = (s) => (s.artists || "").split(/,| y | & /)[0].trim();
  const key = (s) => s.artist_id || `name:${first(s).toLowerCase()}`;
  const same = (s) => `${s.title.toLowerCase().split(/ \(| \[/)[0].trim()}|${first(s).toLowerCase()}`;
  const today = () => { const d = new Date(); return `${d.getFullYear()}-${d.getMonth() + 1}-${d.getDate()}`; };
  /** Numbers from 0 to 1 that are the same all day for [salt]. */
  function dealer(salt) {
    let a = 0;
    for (const c of today() + salt) a = Math.imul(a ^ c.charCodeAt(0), 0x9e3779b1) >>> 0;
    return () => { a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  }
  function deal(list, salt) {
    const a = [...list], r = dealer(salt);
    for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(r() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; }
    return a;
  }

  /** Shuffled anew each time: for asking for other songs. */
  const shuffle = (list) => { const a = [...list]; for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } return a; };
  /** Without repeats, nor more than [each] by any one artist. */
  function spread(from, count, each) {
    const seen = new Set(), by = new Map(), out = [];
    for (const s of from) {
      if (out.length >= count) break;
      if (seen.has(s.id) || seen.has(same(s)) || (by.get(key(s)) ?? 0) >= each) continue;
      seen.add(s.id).add(same(s));
      by.set(key(s), (by.get(key(s)) ?? 0) + 1);
      out.push(s);
    }
    return out;
  }

  /** A play loses half its say every three weeks; a liked song or one kept in a list counts on. */
  function taste({ plays, likes, lists }) {
    const songs = new Map(), artists = new Map();
    const add = (s, w, played) => {
      const x = songs.get(s.id) ?? { song: s, weight: 0, plays: 0 };
      if (!x.song.album && s.album) x.song = s;
      x.weight += w; x.plays += played;
      songs.set(s.id, x);
      if (!first(s)) return;
      const a = artists.get(key(s)) ?? { key: key(s), id: s.artist_id, name: first(s), weight: 0, plays: 0 };
      a.weight += w; a.plays += played;
      artists.set(a.key, a);
    };
    for (const p of plays) add({ id: p.id, title: p.title, artists: p.artists, album: null, duration_ms: p.ms || null, art: p.art, artist_id: p.artist_id ?? null, album_id: null }, 0.5 ** ((Date.now() - p.at) / 864e5 / 21), 1);
    for (const s of likes) add(s, 3, 0);
    for (const l of lists) for (const s of l.songs) add(s, 0.5, 0);
    for (const c of chosen()) {
      const a = artists.get(c.id) ?? [...artists.values()].find((x) => x.name.toLowerCase() === c.name.toLowerCase()) ?? { key: c.id, id: c.id, name: c.name, weight: 0, plays: 0 };
      a.weight += 2;
      artists.set(a.key, a);
    }
    const top = (m) => [...m.values()].sort((a, b) => b.weight - a.weight);
    return { songs: top(songs), artists: top(artists), heard: new Set(songs.keys()) };
  }

  async function make(t) {
    const near = (id) => invoke("radio", { id }).then((r) => r.filter((i) => i.id !== id)).catch(() => []);
    const mine = new Set(t.artists.map((a) => a.key)), names = new Set(t.artists.map((a) => a.name.toLowerCase()));
    // Each mix starts from the listener's own favourite by that artist; the daily one from their favourite songs.
    const leads = t.artists.slice(0, 4).map((a) => t.songs.find((s) => key(s.song) === a.key)?.song).filter(Boolean);
    const favourites = t.songs.slice(0, 6).map((s) => s.song);
    const seeds = [...new Map([...leads, ...favourites].map((s) => [s.id, s])).values()];
    const people = t.artists.slice(0, 8);
    const [radios, pages, faces] = await Promise.all([
      Promise.all(seeds.map(async (s) => [s.id, await near(s.id)])).then((r) => new Map(r)),
      Promise.all(people.slice(0, 6).map((a) => a.id ? invoke("open_page", { id: a.id }).catch(() => null) : null)),
      Promise.all(people.map((a) => invoke("find", { query: a.name, kind: "artist" }).then((r) => r.find((i) => i.title.toLowerCase() === a.name.toLowerCase()) ?? null).catch(() => null))),
    ]);
    // A chosen artist with nothing played yet starts from the first song of their page.
    const started = people.slice(0, 6).map((a, i) => leads.some((s) => key(s) === a.key) ? null
      : (pages[i]?.shelves ?? []).flatMap((sh) => sh.items).find((it) => it.song)?.song ?? pages[i]?.songs?.[0] ?? null)
      .filter(Boolean).slice(0, Math.max(0, 5 - leads.length));
    await Promise.all(started.map(async (s) => radios.set(s.id, await near(s.id))));
    leads.push(...started);
    if (![...radios.values()].some((r) => r.length) && !pages.some(Boolean)) throw new Error("no answer");

    /** Without repeats, nor more than [each] by any one artist. */
    const pick = (from, count, each) => {
      const seen = new Set(), by = new Map(), out = [];
      for (const s of from) {
        if (out.length >= count) break;
        if (seen.has(s.id) || seen.has(same(s)) || (by.get(key(s)) ?? 0) >= each) continue;
        seen.add(s.id).add(same(s));
        by.set(key(s), (by.get(key(s)) ?? 0) + 1);
        out.push(s);
      }
      return out;
    };
    const songsOf = (id) => (radios.get(id) ?? []).map((i) => i.song);
    // How many of the listener's radios each song turns up in: the more, the surer it goes with their taste.
    const count = new Map(), copy = new Map();
    for (const r of radios.values()) for (const i of r) { count.set(i.id, (count.get(i.id) ?? 0) + 1); if (!copy.has(i.id)) copy.set(i.id, i); }
    const fresh = deal(copy.values(), "all").sort((a, b) => count.get(b.id) - count.get(a.id)).filter((i) => i.kind === "song" && !t.heard.has(i.id)).map((i) => i.song);

    const mixes = [];
    const own = deal(t.songs.slice(0, 30).map((s) => s.song), "daily-own"), around = deal((favourites.length ? favourites : started).flatMap((s) => songsOf(s.id).slice(0, 25)), "daily");
    const dealt = [];
    // One of theirs for every two that go with them.
    while (dealt.length < 60 && (own.length || around.length)) dealt.push((dealt.length % 3 === 0 && own.length) || !around.length ? own.shift() : around.shift());
    const daily = pick(dealt, 30, 4);
    if (daily.length >= 8) mixes.push({ id: "daily", title: "Tu mezcla diaria", note: "", songs: daily });
    for (const s of leads) {
      const r = songsOf(s.id);
      if (r.length < 8) continue;
      const songs = pick([s, ...r.slice(0, 6), ...deal(r.slice(6), s.id)], 25, 4), lead = first(s);
      const others = [...new Set(songs.map(first))].filter((n) => n && n.toLowerCase() !== lead.toLowerCase()).slice(0, 3);
      mixes.push({ id: `artist:${key(s)}`, title: `Mezcla de ${lead}`, note: others.length ? `Con ${others.join(", ")} y más.` : "", songs });
    }
    const discover = pick([...fresh.filter((s) => !mine.has(key(s)) && !names.has(first(s).toLowerCase())), ...fresh], 30, 2);
    if (discover.length >= 8) mixes.push({ id: "discover", title: "Descubrimientos", note: "", songs: discover });

    // Their artists' neighbours, the ones near several of them first; and the latest of their artists.
    const shelfItems = (kind) => pages.filter(Boolean).flatMap((p) => p.shelves.flatMap((s) => s.items.filter((i) => i.kind === kind)));
    const neighbours = new Map();
    for (const a of shelfItems("artist")) {
      if (mine.has(a.id) || names.has(a.title.toLowerCase())) continue;
      const n = neighbours.get(a.id) ?? { item: a, n: 0 };
      n.n++;
      neighbours.set(a.id, n);
    }
    const year = (i) => Number(i.subtitle.match(/\b(19|20)\d\d\b/)?.[0] ?? 0);
    const releases = new Map();
    for (const a of shelfItems("album").filter((i) => year(i) >= new Date().getFullYear() - 1).sort((a, b) => year(b) - year(a))) {
      const k = a.title.toLowerCase().split(/:| \(/)[0].trim();
      if (!releases.has(k)) releases.set(k, a);
    }
    const yours = people.map((a, i) => ({
      kind: "artist", id: a.id ?? faces[i]?.id, title: a.name, art: faces[i]?.art ?? pages[i]?.art,
      subtitle: a.plays ? `${a.plays} ${a.plays === 1 ? "reproducción" : "reproducciones"}` : "En tu biblioteca",
    })).filter((a) => a.id && a.art);
    return {
      day: today(), from: t.heard.size, chosen: chosenSign(), mixes, yours,
      songs: pick(fresh, 15, 2),
      // The rest, for when they ask for other recommendations.
      pool: pick(fresh, 220, 4).slice(15),
      similar: [...neighbours.values()].sort((a, b) => b.n - a.n).map((n) => n.item).slice(0, 14),
      releases: [...releases.values()].slice(0, 14),
    };
  }

  let made = null, making = null;
  try { made = JSON.parse(localStorage.getItem(KEY)); } catch { /* made again */ }

  window.shiny.forYou = {
    get: () => made,
    chosen,
    mix: (id) => made?.mixes.find((m) => m.id === id),
    /** The most played, to go back to: these change as they're played. */
    again: (all) => taste(all).songs.filter((s) => s.plays).slice(0, 12).map((s) => s.song),
    /** Other songs for "Recomendaciones": still of the listener's taste, none of those shown before. When the ones
        kept run short, new radios from songs of theirs picked at random, not only the favourites. */
    async other(all) {
      if (!made) return false;
      const t = taste(all);
      const shown = new Set([...(made.shown ?? []), ...made.songs.map((s) => s.id)]);
      const fits = (s) => s && !shown.has(s.id) && !t.heard.has(s.id);
      const pool = (made.pool ?? []).filter(fits), ids = new Set(pool.map((s) => s.id));
      if (pool.length < 30) {
        // From their own artists, as the first ones were: a song of theirs by each of a few of their top artists,
        // a different song and different artists each time.
        const byArtist = t.artists.slice(0, 10).map((a) => shuffle(t.songs.filter((x) => key(x.song) === a.key).slice(0, 6))[0]?.song).filter(Boolean);
        const seeds = shuffle(byArtist).slice(0, 5);
        const found = await Promise.all(seeds.map((s) => invoke("radio", { id: s.id }).catch(() => [])));
        // A song turning up in several of those radios goes surest with them: those first.
        const count = new Map(), got = new Map();
        for (const r of found) for (const i of r) if (i.kind === "song" && fits(i.song) && !ids.has(i.id)) { count.set(i.id, (count.get(i.id) ?? 0) + 1); got.set(i.id, i.song); }
        pool.push(...shuffle([...got.values()]).sort((a, b) => count.get(b.id) - count.get(a.id)));
      }
      // The surer ones are first in what's kept: drawn at random from the front, so they still go with them.
      let next = spread(shuffle(pool.slice(0, 50)), 15, 2);
      if (next.length < 15) next = [...next, ...spread(shuffle(pool.filter((s) => !next.includes(s))), 15 - next.length, 2)];
      if (next.length < 6) return false;
      made.songs = next;
      made.pool = pool.filter((s) => !next.includes(s)).slice(0, 220);
      made.shown = [...shown, ...next.map((s) => s.id)].slice(-400);
      try { localStorage.setItem(KEY, JSON.stringify(made)); } catch { /* kept for this time only */ }
      return true;
    },
    /** The listener's artists, large, for the head. */
    faces: () => {
      // The artists chosen in the welcome come first while little has been played, as on the phone.
      // A picture the listener chose for an artist takes the place of theirs.
      const big = (a) => window.shiny.faceOf?.(a.name) ?? a.art?.replace(/=[wsh]\d+.*$/, "=w1200-h1200-p-l90-rj");
      const yours = (made?.yours ?? []).map((a) => big({ name: a.title, art: a.art })), picked = chosen().map(big);
      const arts = yours.length < 5 ? [...picked, ...yours] : [...yours, ...picked];
      return [...new Set(arts.filter(Boolean))].slice(0, 10).map((url) => ({ photo: true, url }));
    },
    /** True when there is something new. What was made before stays if this fails. */
    async ensure(all) {
      const t = taste(all);
      if (!t.songs.length && !t.artists.length) { made = null; localStorage.removeItem(KEY); return false; }
      if (made && made.day === today() && t.heard.size - made.from < 10 && (made.chosen ?? "") === chosenSign()) return false;
      making ??= make(t).finally(() => { making = null; });
      made = await making;
      try { localStorage.setItem(KEY, JSON.stringify(made)); } catch { /* made again next time */ }
      return true;
    },
  };
  window.shiny.masthead = masthead;
})();
