// The light at the screen's edges, as Shiny's rememberPulse, EdgeLight and glowKind draw it.
// Used by desktop mode.
(() => {
  const MEDIA = "http://media.localhost";

  /** Shiny's own fixed colour sets; the first (null) is the cover's. */
  const STYLES = [
    null,
    ["#FF8A2B", "#FFC04D", "#FF5A1F"],
    ["#FF3D8B", "#FF7AB8", "#B14DFF"],
    ["#2BD9FF", "#4D7CFF", "#7AF0E0"],
    ["#42F08A", "#C6FF4D", "#1FD6B0"],
    ["#B14DFF", "#5B5BFF", "#FF4DE1"],
    ["#FFFFFF", "#BFD0FF", "#FFE9CF"],
  ];
  const KINDS = [
    ["Wave", "Onda"], ["Line", "Línea"], ["Snow", "Nieve"], ["Hearts", "Corazones"], ["Fire", "Fuego"],
    ["Snakes", "Serpientes"], ["Fireworks", "Cohetes"], ["Bubbles", "Burbujas"], ["Stars", "Estrellas"],
  ];
  const PLACES = [["All", "Todo"], ["Bottom", "Abajo"], ["Top", "Arriba"], ["Corners", "Esquinas"]];
  const NO_COLOUR = [[255, 255, 255], [191, 198, 214], [232, 226, 216]];

  const hex = (h) => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
  const rgba = (c, a) => `rgb(${c[0] | 0} ${c[1] | 0} ${c[2] | 0} / ${Math.max(0, Math.min(1, a)).toFixed(3)})`;
  const mixRgb = (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];

  function hsv(r, g, b) {
    r /= 255; g /= 255; b /= 255;
    const max = Math.max(r, g, b), min = Math.min(r, g, b), d = max - min;
    let h = 0;
    if (d) h = (max === r ? ((g - b) / d + 6) % 6 : max === g ? (b - r) / d + 2 : (r - g) / d + 4) / 6;
    return [h, max ? d / max : 0, max];
  }
  function rgbOf([h, s, v]) {
    const f = (n) => { const k = (n + h * 6) % 6; return v - v * s * Math.max(0, Math.min(k, 4 - k, 1)); };
    return [f(5) * 255, f(3) * 255, f(1) * 255];
  }

  /** The three strongest hues of a cover (by saturation² × brightness), brightened enough to glow. */
  function coverColours(url) {
    return new Promise((done) => {
      if (!url) return done(NO_COLOUR);
      const img = new Image();
      img.crossOrigin = "anonymous";
      img.onerror = () => done(NO_COLOUR);
      img.onload = () => {
        const c = document.createElement("canvas");
        c.width = c.height = 48;
        const g = c.getContext("2d", { willReadFrequently: true });
        g.drawImage(img, 0, 0, 48, 48);
        const d = g.getImageData(0, 0, 48, 48).data;
        const weight = new Array(24).fill(0);
        const sum = Array.from({ length: 24 }, () => [0, 0, 0]);
        for (let i = 0; i < d.length; i += 4) {
          const [h, s, v] = hsv(d[i], d[i + 1], d[i + 2]);
          if (s < 0.22 || v < 0.18) continue;
          const w = s * s * v;
          const bin = Math.min(23, Math.floor(h * 24));
          weight[bin] += w;
          sum[bin][0] += h * w; sum[bin][1] += s * w; sum[bin][2] += v * w;
        }
        const picked = [];
        for (const bin of [...weight.keys()].sort((a, b) => weight[b] - weight[a])) {
          if (weight[bin] < 0.5 || picked.length === 3) break;
          if (picked.every((p) => Math.min(Math.abs(p - bin), 24 - Math.abs(p - bin)) >= 3)) picked.push(bin);
        }
        const found = picked.map((bin) => {
          const [h, s, v] = sum[bin].map((x) => x / weight[bin]);
          return rgbOf([h, Math.min(0.95, Math.max(0.6, s)), Math.max(0.92, v)]);
        });
        done(found.length ? [0, 1, 2].map((i) => found[i % found.length]) : NO_COLOUR);
      };
      img.src = `${MEDIA}/img?u=${encodeURIComponent(url)}`;
    });
  }

  /** A number from 0 to 1 that's always the same for i and salt. */
  function chance(i, salt) {
    const v = Math.sin(i * 127.1 + salt * 311.7) * 43758.547;
    return v - Math.floor(v);
  }

  function create(canvas) {
    const ctx = canvas.getContext("2d");
    // The soft rim is drawn blurred on a tiny canvas and stretched: smooth light for almost no work.
    const rim = document.createElement("canvas");
    rim.width = 160; rim.height = 90;
    const rc = rim.getContext("2d");
    function softRim(sweepAt, layers) {
      const rw = rim.width, rh = rim.height, k = rw / canvas.width;
      rc.clearRect(0, 0, rw, rh);
      const g = rc.createConicGradient(0, rw / 2, rh / 2);
      for (let i = 0; i <= 12; i++) g.addColorStop(i / 12, rgba(ink(i / 12 + sweepAt), 1));
      rc.strokeStyle = g;
      for (const [width, blur, alpha, inset] of layers) {
        rc.filter = `blur(${Math.max(0.3, blur * k).toFixed(2)}px)`;
        rc.globalAlpha = Math.max(0, Math.min(1, alpha));
        rc.lineWidth = Math.max(0.5, width * k);
        const i = (inset || 0) * k;
        rc.strokeRect(i, i, rw - 2 * i, rh - 2 * i);
      }
      rc.filter = "none";
      rc.globalAlpha = 1;
      ctx.imageSmoothingEnabled = true;
      ctx.imageSmoothingQuality = "high";
      ctx.drawImage(rim, 0, 0, canvas.width, canvas.height);
    }
    const pulse = { beat: 0, body: 0, seconds: 0 };
    let usual = 0, peak = 0.12;
    let cover = NO_COLOUR, inks = NO_COLOUR, shown = NO_COLOUR;
    let kind = "Wave", place = "All", style = 0;

    function size() {
      // The soft wave can be drawn small and stretched; shapes need more pixels to stay sharp.
      const [w, h] = kind === "Wave" ? [480, 270] : [960, 540];
      if (canvas.width !== w) { canvas.width = w; canvas.height = h; }
    }
    function pick() { inks = STYLES[style] ? STYLES[style].map(hex) : cover; }

    function step(dt, playing, level) {
      const heard = playing ? level : 0;
      // Measured against the song's own usual level and recent peak, so quiet and loud masters move alike.
      usual += (heard - usual) * Math.min(1, dt / 0.6);
      peak = Math.max(heard, peak - peak * dt * 0.25, 0.05);
      const kick = Math.max(0, Math.min(1, (heard - usual) / Math.max(peak - usual, 0.02)));
      pulse.beat = kick > pulse.beat ? pulse.beat + (kick - pulse.beat) * Math.min(1, dt / 0.03) : pulse.beat * Math.max(0, 1 - dt / 0.22);
      pulse.body += (Math.max(0, Math.min(1, heard / peak)) - pulse.body) * Math.min(1, dt / 0.35);
      if (playing) pulse.seconds += dt * (0.4 + pulse.body);
      // Colours cross slowly to the new song's.
      const k = Math.min(1, dt / 1.4 * 3);
      shown = shown.map((c, i) => mixRgb(c, inks[i], k));
    }

    function ink(turn) {
      const t = ((((turn % 1) + 1) % 1) * 3);
      const i = Math.floor(t) % 3;
      return mixRgb(shown[i], shown[(i + 1) % 3], t - Math.floor(t));
    }

    function paint() {
      size();
      const w = canvas.width, h = canvas.height, p = pulse, t = p.seconds;
      const round = 2 * (w + h), short = Math.min(w, h), unit = short / 1080;
      const depth = short * (0.018 + 0.022 * p.body + 0.05 * p.beat);
      const strength = Math.min(1, 0.42 + 0.25 * p.body + 0.33 * p.beat);
      const at = (turn, inset = 0) => {
        let d = ((((turn % 1) + 1) % 1)) * round;
        if (d < w) return [d, inset];
        d -= w; if (d < h) return [w - inset, d];
        d -= h; if (d < w) return [w - d, h - inset];
        return [inset, h - (d - w)];
      };
      const sideX = (i, deep) => (i % 2 === 0 ? chance(i, 1) * deep : w - chance(i, 1) * deep);
      const orb = (x, y, r, c, a) => {
        r = Math.max(0.5, r);
        const g = ctx.createRadialGradient(x, y, 0, x, y, r);
        g.addColorStop(0, rgba(c, a));
        g.addColorStop(1, rgba(c, 0));
        ctx.fillStyle = g;
        ctx.beginPath(); ctx.arc(x, y, r, 0, Math.PI * 2); ctx.fill();
      };
      const dot = (x, y, r, c, a) => { ctx.fillStyle = rgba(c, a); ctx.beginPath(); ctx.arc(x, y, Math.max(0.3, r), 0, Math.PI * 2); ctx.fill(); };
      const line = (x1, y1, x2, y2, c, a, width) => {
        ctx.strokeStyle = rgba(c, a); ctx.lineWidth = width; ctx.lineCap = "round";
        ctx.beginPath(); ctx.moveTo(x1, y1); ctx.lineTo(x2, y2); ctx.stroke();
      };
      const sweepOf = (drift) => {
        const g = ctx.createConicGradient(0, w / 2, h / 2);
        for (let i = 0; i <= 12; i++) g.addColorStop(i / 12, rgba(ink(i / 12 + drift), 1));
        return g;
      };
      const WHITE = [255, 255, 255];

      ctx.clearRect(0, 0, w, h);
      ctx.globalCompositeOperation = "source-over";
      ctx.globalAlpha = 1;

      if (kind === "Wave") {
        const drift = t * 0.05;
        // As Shiny's: a wide soft stroke under a narrower strong one, both blurred.
        softRim(drift, [[depth * 1.3, depth * 0.55, strength * 0.6], [depth * 0.55, depth * 0.2, strength]]);
        ctx.globalCompositeOperation = "lighter";
        for (let i = 0; i < 9; i++) {
          const turn = i / 9 + t * (0.025 + 0.006 * (i % 3)) * (i % 2 === 0 ? 1 : -0.6);
          const [x, y] = at(turn);
          orb(x, y, depth * (1.7 + 0.7 * Math.sin(t * 1.3 + (i * 2 * Math.PI) / 9)), ink(turn + drift), 0.55 * strength);
        }
        for (let i = 0; i < 60; i++) {
          const life = (t * (0.12 + (i % 7) * 0.018) + i * 0.618) % 1;
          const [fx, fy] = at(i * 0.381966 + t * 0.008);
          const vx = w / 2 - fx, vy = h / 2 - fy, len = Math.hypot(vx, vy) || 1;
          dot(fx + (vx / len) * depth * 2.2 * life, fy + (vy / len) * depth * 2.2 * life, 0.5 + (i % 3) * 0.3, ink(i * 0.2), (1 - life) * strength * (0.35 + 0.65 * p.beat));
        }
        ctx.globalCompositeOperation = "source-over";
        ctx.strokeStyle = rgba(WHITE, 0.18 + 0.45 * p.beat);
        ctx.lineWidth = 1.2 + 1.6 * p.beat;
        ctx.strokeRect(0, 0, w, h);
      } else if (kind === "Line") {
        const inset = 6 * unit, grow = (1 + p.beat) * unit;
        softRim(t * 0.08, [[24 * grow, 10 * unit, 0.18 * strength, inset], [11 * grow, 4 * unit, 0.4 * strength, inset]]);
        // The thin bright line stays sharp.
        ctx.strokeStyle = sweepOf(t * 0.08);
        ctx.globalAlpha = Math.min(1, strength);
        ctx.lineWidth = 4 * grow;
        ctx.strokeRect(inset, inset, w - 2 * inset, h - 2 * inset);
        ctx.globalAlpha = 1;
      } else if (kind === "Snow") {
        ctx.globalCompositeOperation = "lighter";
        for (let i = 0; i < 220; i++) {
          const fall = (chance(i, 2) + t * (0.03 + 0.05 * chance(i, 3))) % 1;
          const x = (i % 6 === 0 ? chance(i, 1) * w : sideX(i, 190 * unit)) + Math.sin(t + i) * 18 * unit;
          const r = (2 + 4 * chance(i, 4)) * unit * (1 + 0.6 * p.beat);
          orb(x, fall * h, r * 2.2, WHITE, strength);
          dot(x, fall * h, r * 0.6, WHITE, 0.8 * strength);
        }
      } else if (kind === "Hearts") {
        for (let i = 0; i < 56; i++) {
          const life = (chance(i, 2) + t * (0.05 + 0.05 * chance(i, 3))) % 1;
          const cx = sideX(i, 170 * unit) + Math.sin(t * 1.4 + i) * 14 * unit;
          const cy = h * (1.05 - 1.1 * life);
          const r = (9 + 17 * chance(i, 4)) * unit * (1 + 0.45 * p.beat);
          ctx.fillStyle = rgba(ink(chance(i, 5)), Math.sin(life * Math.PI) * (0.5 + 0.5 * strength));
          ctx.beginPath();
          ctx.moveTo(cx, cy + r);
          ctx.bezierCurveTo(cx - r * 1.6, cy, cx - r * 0.9, cy - r * 1.2, cx, cy - r * 0.4);
          ctx.bezierCurveTo(cx + r * 0.9, cy - r * 1.2, cx + r * 1.6, cy, cx, cy + r);
          ctx.fill();
        }
      } else if (kind === "Fire") {
        ctx.globalCompositeOperation = "lighter";
        for (let i = 0; i < 150; i++) {
          const life = (chance(i, 2) + t * (0.25 + 0.25 * chance(i, 3))) % 1;
          const x = chance(i, 1) * w + Math.sin(t * 3 + i) * 12 * unit;
          const rise = (110 + 190 * chance(i, 4)) * unit * (0.6 + p.body * 0.5 + p.beat);
          orb(x, h - life * rise, (55 - 40 * life) * unit, mixRgb([255, 210, 59], [255, 42, 0], life), (1 - life) * strength * 0.75);
        }
        for (let i = 0; i < 70; i++) {
          const life = (chance(i, 6) + t * 0.2) % 1;
          orb(sideX(i, 90 * unit), h * (1 - life), 7 * unit, [255, 138, 31], (1 - life) * strength);
        }
      } else if (kind === "Snakes") {
        for (let s = 0; s < 6; s++) {
          const head = s / 6 + t * 0.06 * (1 + 0.15 * (s % 3));
          const body = (j) => { const turn = head - j * 0.0009; return at(turn, (30 + 20 * Math.sin(turn * 150 - t * 3)) * unit); };
          const c = ink(s / 6);
          for (let j = 140; j >= 1; j--) {
            const k = 1 - j / 150;
            const [x1, y1] = body(j), [x2, y2] = body(j - 1);
            line(x1, y1, x2, y2, c, 1, (3 + 17 * k) * unit * (1 + 0.35 * p.beat));
          }
          const [hx, hy] = body(0);
          dot(hx, hy, 3 * unit, WHITE, 1);
        }
      } else if (kind === "Fireworks") {
        for (let i = 0; i < 9; i++) {
          const clock = t * 0.35 + i * 0.37;
          const life = clock % 1;
          const n = Math.floor(clock) * 9 + i;
          const cx = i % 2 === 0 ? (0.03 + 0.2 * chance(n, 1)) * w : (0.97 - 0.2 * chance(n, 1)) * w;
          const cy = (0.08 + 0.8 * chance(n, 2)) * h;
          const reach = (60 + 130 * chance(n, 3)) * unit * (1 - (1 - life) * (1 - life));
          const c = ink(chance(n, 4));
          const drop = life * life * 45 * unit;
          for (let j = 0; j < 28; j++) {
            const a = (j / 28) * 2 * Math.PI, dx = Math.cos(a), dy = Math.sin(a);
            line(cx + dx * reach * 0.7, cy + dy * reach * 0.7 + drop, cx + dx * reach, cy + dy * reach + drop, c, (1 - life) * (0.4 + strength), 3.5 * unit);
          }
        }
      } else if (kind === "Bubbles") {
        for (let i = 0; i < 48; i++) {
          const life = (chance(i, 2) + t * (0.04 + 0.04 * chance(i, 3))) % 1;
          const cx = sideX(i, 200 * unit) + Math.sin(t + i) * 20 * unit;
          const cy = h * (1.1 - 1.2 * life);
          const r = (10 + 34 * chance(i, 4)) * unit * (1 + 0.3 * p.beat);
          const c = ink(chance(i, 5));
          dot(cx, cy, r, c, 0.16 * strength);
          ctx.strokeStyle = rgba(c, 0.85 * strength); ctx.lineWidth = 2.2 * unit;
          ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2); ctx.stroke();
          dot(cx - r * 0.4, cy - r * 0.4, r * 0.16, WHITE, 0.7 * strength);
        }
      } else if (kind === "Stars") {
        ctx.globalCompositeOperation = "lighter";
        for (let i = 0; i < 130; i++) {
          const twinkle = 0.5 + 0.5 * Math.sin(t * (2 + 3 * chance(i, 2)) + i);
          const [cx, cy] = at(chance(i, 1), chance(i, 3) * chance(i, 3) * 190 * unit);
          const r = (4 + 14 * chance(i, 4)) * unit * (0.5 + twinkle * 0.6 + p.beat * 0.6);
          const c = mixRgb(ink(chance(i, 5)), WHITE, 0.45);
          const a = twinkle * (0.4 + strength);
          line(cx - r, cy, cx + r, cy, c, a, 2 * unit);
          line(cx, cy - r, cx, cy + r, c, a, 2 * unit);
          orb(cx, cy, r * 0.8, c, twinkle * strength);
        }
      }

      // Kept to the chosen part of the screen.
      ctx.globalCompositeOperation = "destination-in";
      const mask = (g) => { ctx.fillStyle = g; ctx.fillRect(0, 0, w, h); };
      const seen = "rgb(0 0 0 / 1)", gone = "rgb(0 0 0 / 0)";
      if (place === "Bottom") { const g = ctx.createLinearGradient(0, 0, 0, h); g.addColorStop(0.55, gone); g.addColorStop(0.9, seen); mask(g); }
      if (place === "Top") { const g = ctx.createLinearGradient(0, 0, 0, h); g.addColorStop(0.1, seen); g.addColorStop(0.45, gone); mask(g); }
      if (place === "Corners") {
        const a = ctx.createLinearGradient(0, 0, w, 0);
        [[0.1, seen], [0.32, gone], [0.68, gone], [0.9, seen]].forEach(([s, c]) => a.addColorStop(s, c));
        mask(a);
        const b = ctx.createLinearGradient(0, 0, 0, h);
        [[0.14, seen], [0.4, gone], [0.6, gone], [0.86, seen]].forEach(([s, c]) => b.addColorStop(s, c));
        mask(b);
      }
      ctx.globalCompositeOperation = "source-over";
    }

    return {
      pulse,
      step,
      paint,
      /** Paused, it eases to a stop and then nothing needs drawing. */
      still: (playing) => !playing && pulse.beat < 0.002 && pulse.body < 0.002,
      async cover(url) { cover = await coverColours(url); pick(); },
      set(settings) {
        kind = settings.kind ?? kind;
        place = settings.place ?? place;
        style = settings.style ?? style;
        pick();
      },
      colours: () => inks,
    };
  }

  /** The light's choices, kept between windows and visits. */
  function settings() {
    try { return { on: true, kind: "Wave", place: "All", style: 0, ...JSON.parse(localStorage.getItem("shiny.light") || "{}") }; }
    catch { return { on: true, kind: "Wave", place: "All", style: 0 }; }
  }
  function save(s) { localStorage.setItem("shiny.light", JSON.stringify(s)); }

  window.ShinyLight = { create, settings, save, STYLES, KINDS, PLACES, rgba };
})();
