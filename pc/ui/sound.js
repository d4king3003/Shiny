// How Shiny sounds: the crossfade between songs and the equaliser. Kept on this computer and sent to the
// player at start and on every change.
(() => {
  const { invoke } = window.shiny;
  const BANDS = ["60 Hz", "150 Hz", "400 Hz", "1 kHz", "2,4 kHz", "15 kHz"];
  const PRESETS = [
    ["Plano", [0, 0, 0, 0, 0, 0]],
    ["Acústico", [4, 3, 1, 1, 2, 2]],
    ["Graves potentes", [6, 4, 1, 0, 0, 0]],
    ["Menos graves", [-6, -4, -1, 0, 0, 0]],
    ["Clásica", [4, 3, -1, -1, 1, 4]],
    ["Dance", [5, 4, 1, 0, 2, 3]],
    ["Electrónica", [5, 3, 0, -1, 2, 4]],
    ["Hip-hop", [5, 4, 1, -1, 1, 2]],
    ["Latina", [3, 2, 0, -1, 1, 4]],
    ["Pop", [-1, 1, 3, 3, 1, -1]],
    ["R&B", [4, 5, 1, -1, 1, 2]],
    ["Rock", [5, 3, -1, -1, 2, 4]],
    ["Voces", [-2, -1, 2, 4, 3, 0]],
    ["Más agudos", [0, 0, 0, 1, 3, 6]],
    ["Altavoces pequeños", [4, 3, 1, 0, -1, -3]],
  ];

  const read = () => {
    try { return { on: false, gains: [0, 0, 0, 0, 0, 0], preset: "Plano", ...JSON.parse(localStorage.getItem("shiny.eq") || "{}") }; }
    catch { return { on: false, gains: [0, 0, 0, 0, 0, 0], preset: "Plano" }; }
  };
  let eq = read();
  let fade = Number(localStorage.getItem("shiny.crossfade") ?? 0);
  let automix = localStorage.getItem("shiny.automix") === "1";
  // Whether your own lossless files play in place of YouTube (the player's cap: 0 never, 2 any file;
  // an old "Lossless only" choice counts as on), how much wider the stereo is made (0–3), and whether
  // a plain STEREO mark is shown.
  const WIDTHS = ["No", "Poco", "Medio", "Mucho"];
  let cap = Number(localStorage.getItem("shiny.qualityCap") ?? 2) > 0 ? 2 : 0;
  let width = Number(localStorage.getItem("shiny.stereoWidth") ?? 0);
  let stereoBadge = localStorage.getItem("shiny.stereoBadge") !== "0";

  let sendTimer = 0;
  function sendEq() {
    localStorage.setItem("shiny.eq", JSON.stringify(eq));
    clearTimeout(sendTimer);
    sendTimer = setTimeout(() => invoke("set_eq", { on: eq.on, gains: eq.gains }).catch(() => {}), 30);
  }
  function setFade(s) {
    fade = s;
    localStorage.setItem("shiny.crossfade", String(s));
    invoke("set_crossfade", { seconds: s }).catch(() => {});
  }
  function setAutomix(on) {
    automix = on;
    localStorage.setItem("shiny.automix", on ? "1" : "0");
    invoke("set_automix", { on }).catch(() => {});
  }
  /** What the pages and desktop mode use of it. No name turns the equaliser off. */
  window.shiny.sound = {
    eq: () => eq,
    choose(name) {
      const p = PRESETS.find(([n]) => n === name);
      eq = p ? { on: true, gains: [...p[1]], preset: name } : { ...eq, on: false };
      sendEq();
    },
    automix: () => automix,
    setAutomix,
    fade: () => fade,
    setFade,
    stereoBadge: () => stereoBadge,
  };
  // The player starts with what was chosen last time.
  invoke("set_eq", { on: eq.on, gains: eq.gains }).catch(() => {});
  invoke("set_crossfade", { seconds: fade }).catch(() => {});
  invoke("set_automix", { on: automix }).catch(() => {});
  invoke("set_quality_cap", { cap }).catch(() => {});
  invoke("set_width", { width: width / 3 }).catch(() => {});

  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };

  /** The curve: six points on a line through the bands, dragged up and down. */
  function curve(onChange) {
    const box = el("div", "eq-curve");
    const c = el("canvas");
    c.width = 1280; c.height = 360;
    const labels = el("div", "eq-labels");
    labels.append(...BANDS.map((b) => el("span", null, b)));
    box.append(c, labels);
    const g = c.getContext("2d");
    const W = c.width, H = c.height, pad = 60;
    const xs = BANDS.map((_, i) => pad + (i * (W - 2 * pad)) / 5);
    const yOf = (db) => H / 2 - (db / 12) * (H / 2 - 30);
    const dbOf = (y) => Math.max(-12, Math.min(12, Math.round(((H / 2 - y) / (H / 2 - 30)) * 12 * 2) / 2));
    let held = -1, over = -1;

    function draw() {
      g.clearRect(0, 0, W, H);
      g.strokeStyle = "rgba(255,255,255,0.08)";
      g.lineWidth = 2;
      for (const db of [-12, -6, 0, 6, 12]) { g.beginPath(); g.moveTo(pad, yOf(db)); g.lineTo(W - pad, yOf(db)); g.stroke(); }
      g.fillStyle = "rgba(255,255,255,0.35)";
      g.font = "22px Segoe UI";
      for (const db of [-12, 0, 12]) g.fillText(`${db > 0 ? "+" : ""}${db}`, 4, yOf(db) + 8);
      const pts = xs.map((x, i) => [x, yOf(eq.gains[i])]);
      // A smooth line through the points (Catmull–Rom), and the area under it.
      const path = new Path2D();
      path.moveTo(pts[0][0], pts[0][1]);
      for (let i = 0; i < pts.length - 1; i++) {
        const p0 = pts[Math.max(0, i - 1)], p1 = pts[i], p2 = pts[i + 1], p3 = pts[Math.min(pts.length - 1, i + 2)];
        path.bezierCurveTo(p1[0] + (p2[0] - p0[0]) / 6, p1[1] + (p2[1] - p0[1]) / 6, p2[0] - (p3[0] - p1[0]) / 6, p2[1] - (p3[1] - p1[1]) / 6, p2[0], p2[1]);
      }
      const tone = eq.on ? window.shiny.colour.rgba : (alpha) => `rgba(150, 145, 140, ${alpha})`;
      const area = new Path2D(path);
      area.lineTo(xs[5], H); area.lineTo(xs[0], H); area.closePath();
      const fill = g.createLinearGradient(0, 0, 0, H);
      fill.addColorStop(0, tone(0.35));
      fill.addColorStop(1, tone(0));
      g.fillStyle = fill;
      g.fill(area);
      g.strokeStyle = tone(1);
      g.lineWidth = 5;
      g.stroke(path);
      pts.forEach(([x, y], i) => {
        g.beginPath();
        g.arc(x, y, i === held || i === over ? 17 : 13, 0, Math.PI * 2);
        g.fillStyle = "#f3ece4";
        g.fill();
        if (i === held || i === over) {
          g.fillStyle = "#f3ece4";
          g.font = "600 24px Segoe UI";
          const t = `${eq.gains[i] > 0 ? "+" : ""}${eq.gains[i]} dB`;
          g.fillText(t, x - g.measureText(t).width / 2, y - 28 < 24 ? y + 48 : y - 28);
        }
      });
    }
    const at = (e) => {
      const r = c.getBoundingClientRect();
      return [((e.clientX - r.left) / r.width) * W, ((e.clientY - r.top) / r.height) * H];
    };
    const nearest = (x) => xs.reduce((best, xi, i) => (Math.abs(xi - x) < Math.abs(xs[best] - x) ? i : best), 0);
    c.addEventListener("pointerdown", (e) => {
      const [x, y] = at(e);
      held = nearest(x);
      c.setPointerCapture(e.pointerId);
      move(y);
    });
    c.addEventListener("pointermove", (e) => {
      const [x, y] = at(e);
      if (held >= 0) move(y);
      else { const n = nearest(x); if (n !== over) { over = n; draw(); } }
    });
    c.addEventListener("pointerleave", () => { over = -1; draw(); });
    c.addEventListener("pointerup", () => { held = -1; draw(); });
    function move(y) {
      const db = dbOf(y);
      if (eq.gains[held] === db && eq.on) { draw(); return; }
      eq.gains[held] = db;
      eq.on = true;
      eq.preset = "Personalizado";
      sendEq();
      draw();
      onChange();
    }
    draw();
    return { box, draw };
  }

  /** Ajustes' "Reproducción": the crossfade, then the equaliser. */
  function section(pill) {
    const box = el("div", "sound");

    const mixRow = el("div", "setting");
    const mixWords = el("div");
    mixWords.append(el("strong", null, "Automix"));
    mixRow.title = "Las canciones se unen como lo haría un DJ: Shiny escucha el tempo de cada una, hace que los golpes caigan juntos, intercambia los graves a la mitad y salta los silencios del principio y del final. Cuando está activado, reemplaza al fundido cruzado.";
    const mixKey = pill(automix ? "Activado" : "Desactivado", () => {
      setAutomix(!automix);
      mixKey.textContent = automix ? "Activado" : "Desactivado";
      mixKey.classList.toggle("lit", automix);
      fadeRow.classList.toggle("muted", automix);
      slider.disabled = automix;
    }, automix);
    mixRow.append(mixWords, mixKey);

    const fadeRow = el("div", "setting");
    const words = el("div");
    const said = el("strong", null, "");
    const tell = () => { said.textContent = fade ? `Fundido cruzado · ${fade} s` : "Fundido cruzado · apagado"; };
    tell();
    words.append(said);
    fadeRow.title = "El final de una canción y el inicio de la siguiente suenan juntos estos segundos, una bajando mientras la otra sube. Nunca entre canciones seguidas de un mismo álbum. En 0, siguen una tras otra sin pausa.";
    const slider = el("input", "fade-slider");
    slider.type = "range"; slider.min = "0"; slider.max = "12"; slider.step = "1"; slider.value = String(fade);
    slider.addEventListener("input", () => { setFade(Number(slider.value)); tell(); });
    const sliderBox = el("div", "fade-box");
    sliderBox.append(el("span", null, "0 s"), slider, el("span", null, "12 s"));
    fadeRow.append(words, sliderBox);
    fadeRow.classList.toggle("muted", automix);
    slider.disabled = automix;

    const eqHead = el("div", "setting");
    const eqWords = el("div");
    eqWords.append(el("strong", null, "Ecualizador"));
    eqHead.title = "Sube o baja seis bandas, de los graves a los agudos. Arrastra los puntos o elige un preajuste.";
    const onKey = pill(eq.on ? "Activado" : "Desactivado", () => { eq.on = !eq.on; sendEq(); refresh(); }, eq.on);
    eqHead.append(eqWords, onKey);

    const chips = el("div", "chips presets");
    const graph = curve(() => refresh());
    function refresh() {
      onKey.textContent = eq.on ? "Activado" : "Desactivado";
      onKey.classList.toggle("lit", eq.on);
      chips.replaceChildren(...PRESETS.map(([name, gains]) => pill(name, () => {
        eq.gains = [...gains];
        eq.preset = name;
        eq.on = true;
        sendEq();
        refresh();
      }, eq.on && eq.preset === name)));
      if (eq.preset === "Personalizado") chips.append(pill("Personalizado", () => {}, eq.on));
      graph.draw();
    }
    refresh();
    window.shiny.colour.changed = () => { if (box.isConnected) graph.draw(); };
    /** A row whose choice is one of a few words. */
    const choice = (title, tip, names, now, put) => {
      const row = el("div", "setting"), words = el("div"), keys = el("div", "chips");
      words.append(el("strong", null, title));
      row.title = tip;
      const draw = () => keys.replaceChildren(...names.map((n, i) => pill(n, () => { put(i); draw(); }, i === now())));
      draw();
      row.append(words, keys);
      return row;
    };
    const capRow = el("div", "setting"), capWords = el("div");
    capWords.append(el("strong", null, "Lossless y Hi-Res de tus archivos"), el("p", "aside", "Si tienes en tus carpetas el FLAC, ALAC o WAV de una canción, suena ese en vez del de YouTube. Tiene que ser la misma grabación: mismo título y versión, mismo artista y ±3 s de duración. Shiny mide el archivo: más de 16 bits o más de 48 kHz es Hi-Res; si no, Lossless. Apagado, siempre suena YouTube."));
    const capKey = pill(cap ? "Activado" : "Desactivado", () => {
      cap = cap ? 0 : 2;
      localStorage.setItem("shiny.qualityCap", String(cap));
      invoke("set_quality_cap", { cap }).catch(() => {});
      capKey.textContent = cap ? "Activado" : "Desactivado";
      capKey.classList.toggle("lit", !!cap);
    }, !!cap);
    capRow.append(capWords, capKey);
    const widthRow = choice("Estéreo amplio", "Separa un poco más la izquierda de la derecha. En No, el sonido sale tal como viene.", WIDTHS, () => width, (i) => {
      width = i; localStorage.setItem("shiny.stereoWidth", String(i)); invoke("set_width", { width: i / 3 }).catch(() => {});
    });
    const badgeRow = el("div", "setting"), badgeWords = el("div");
    badgeWords.append(el("strong", null, "Insignia STEREO"));
    badgeRow.title = "Muestra STEREO en Reproduciendo cuando el audio espacial de Windows está apagado.";
    const badgeKey = pill(stereoBadge ? "Activado" : "Desactivado", () => {
      stereoBadge = !stereoBadge;
      localStorage.setItem("shiny.stereoBadge", stereoBadge ? "1" : "0");
      badgeKey.textContent = stereoBadge ? "Activado" : "Desactivado";
      badgeKey.classList.toggle("lit", stereoBadge);
    }, stereoBadge);
    badgeRow.append(badgeWords, badgeKey);
    box.append(mixRow, fadeRow, capRow, widthRow, badgeRow, eqHead, graph.box, chips);
    return box;
  }

  window.shiny.soundSettings = section;
})();
