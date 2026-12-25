// Transitions made by hand between two songs of a list, the editor where they're made, and the lists
// brought over from Shiny for PC.
(() => {
  const { invoke } = window.shiny;
  const KEY = "shiny.transitions";
  const read = () => { try { return JSON.parse(localStorage.getItem(KEY) || "[]"); } catch { return []; } };
  let saved = read();
  const keep = () => { localStorage.setItem(KEY, JSON.stringify(saved)); window.shiny.libraryChanged?.(); };
  /** The player gets the saved ones, and while the editor is open, the one being made. */
  const send = (draft) => invoke("set_transitions", { list: draft ? [...saved.filter((t) => !(t.a === draft.a && t.b === draft.b)), draft] : saved }).catch(() => {});
  send();

  const transitions = {
    all: () => saved,
    /** Those the phone brought, in place of the ones here. */
    take(list) { saved = list; localStorage.setItem(KEY, JSON.stringify(saved)); send(); },
    get: (a, b) => saved.find((t) => t.a === a && t.b === b) || null,
    put(t) { saved = [...saved.filter((x) => !(x.a === t.a && x.b === t.b)), t]; keep(); send(); },
    drop(a, b) { saved = saved.filter((t) => !(t.a === a && t.b === b)); keep(); send(); },
  };

  // --- Lists from Shiny for PC --------------------------------------------------------------------

  /** Brings Shiny for PC's lists in, once each: a list already here with the same songs is left alone. */
  async function importPc(quiet) {
    let got;
    try { got = await invoke("shiny_pc_lists"); }
    catch (e) { if (!quiet) window.shiny.say(String(e)); return 0; }
    const lists = JSON.parse(localStorage.getItem("shiny.lists") || "[]");
    const same = (a, b) => a.length === b.length && a.every((s, i) => s.id === b[i].id);
    let added = 0;
    got.lists.forEach((l, i) => {
      if (!l.songs.length || lists.some((x) => x.title === l.title && same(x.songs, l.songs))) return;
      lists.push({ id: String(Date.now() + i), title: l.title, songs: l.songs, made: Date.now(), from: "pc", local: true });
      added++;
    });
    localStorage.setItem("shiny.lists", JSON.stringify(lists));
    for (const t of got.transitions) if (!transitions.get(t.a, t.b)) saved.push(t);
    keep();
    send();
    localStorage.setItem("shiny.pcImported", "1");
    if (!quiet) window.shiny.say(added ? `${added} ${added === 1 ? "lista traída" : "listas traídas"} de Shiny PC` : "Tus listas de Shiny PC ya estaban aquí");
    return added;
  }

  // --- The editor ---------------------------------------------------------------------------------

  const VOLUME = [["even", "Cruce parejo"], ["early", "La nueva entra primero"], ["overlap", "Las dos juntas"], ["late", "La nueva al final"], ["cut", "Corte en el golpe"]];
  const EQ = [["none", "Sin cambio"], ["start", "Graves cambian al inicio"], ["mid", "Graves cambian a la mitad"], ["end", "Graves cambian al final"]];
  const FILTER = [["none", "Ninguno"], ["out_high", "La que sale se adelgaza"], ["out_low", "La que sale se apaga"], ["in_low", "La que entra se abre"]];
  const PRESETS = [
    ["Mezcla DJ", { volume: "early", eq: "mid", filter: "none" }],
    ["Fundido", { volume: "even", eq: "none", filter: "none" }],
    ["Subida", { volume: "late", eq: "end", filter: "in_low" }],
    ["Barrido", { volume: "overlap", eq: "mid", filter: "out_high" }],
    ["Corte", { volume: "cut", eq: "none", filter: "none" }],
  ];

  /** The same curves the player uses, for drawing. */
  function gains(volume, t) {
    const c = (x) => Math.min(1, Math.max(0, x));
    const up = (a, b) => Math.sin(c((t - a) / (b - a)) * Math.PI / 2);
    const down = (a, b) => Math.cos(c((t - a) / (b - a)) * Math.PI / 2);
    switch (volume) {
      case "early": { const k = 1 - 0.2 * Math.sin(t * Math.PI); return [down(0.5, 1) * k, up(0, 0.5) * k]; }
      case "overlap": { const k = 1 - 0.25 * Math.sin(t * Math.PI); return [down(0.8, 1) * k, up(0, 0.2) * k]; }
      case "late": return [down(0.85, 1), up(0.5, 0.9)];
      case "cut": return [t < 0.5 ? 1 : 0, t < 0.5 ? 0 : 1];
      default: return [down(0, 1), up(0, 1)];
    }
  }
  const SWAP = { start: 0.15, mid: 0.5, end: 0.85 };

  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const clock = (ms) => { const s = Math.max(0, Math.round(ms / 1000)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };

  /** The editor for the way from song [a] into song [b], drawn into [page] (the side panel). */
  async function editor(page, a, b, still, close) {
    const top = el("header", "mix-head");
    const saveKey = el("button", "pill lit", "Guardar");
    const shut = el("button", "mix-close", "✕");
    shut.title = "Cerrar";
    shut.addEventListener("click", close);
    top.append(el("h2", null, "Editar transición"), saveKey, shut);
    page.append(top);

    const songRow = (s) => {
      const r = el("div", "mix-song");
      const i = el("img"); i.alt = ""; if (s.art) i.src = s.art;
      const w = el("div");
      w.append(el("strong", null, s.title), el("span", null, s.artists));
      const bpm = el("span", "bpm", "…");
      r.append(i, w, bpm);
      return { r, bpm };
    };
    const ra = songRow(a), rb = songRow(b);
    const stage = el("div", "mix-stage");
    const canvas = el("canvas");
    const playKey = el("button", "mix-play", "▶");
    playKey.title = "Escuchar la transición";
    const bars = el("span", "mix-bars", "");
    stage.append(canvas, playKey, bars);
    const wait = el("p", "note wait", "Escuchando las dos canciones… (unos segundos)");
    page.append(ra.r, stage, rb.r, wait);

    let A, B, plan;
    try {
      [A, B] = await Promise.all([invoke("analyse_song", { id: a.id }), invoke("analyse_song", { id: b.id })]);
      plan = await invoke("auto_plan", { a: a.id, b: b.id });
    } catch (e) {
      if (still()) wait.textContent = `No se pudieron escuchar: ${e}`;
      return;
    }
    if (!still()) return;
    wait.remove();
    ra.bpm.textContent = `${Math.round(A.bpm)} BPM`;
    rb.bpm.textContent = `${Math.round(B.bpm)} BPM`;

    const mine = transitions.get(a.id, b.id);
    const t = mine ? { ...mine } : {
      a: a.id, b: b.id, volume: "early", eq: "mid", filter: "none",
      start_ms: plan.start_ms, len_ms: plan.len_ms, b_from_ms: plan.b_from_ms, match_tempo: true,
    };
    let custom = !!mine;
    const speed = () => (t.match_tempo && plan.matched ? plan.speed : 1);
    const bar = A.beat_ms * 4;

    // --- Presets and the three controls ---
    const presets = el("div", "chips presets");
    const controls = el("div", "mix-controls");
    const select = (label, options, key, mark) => {
      const row = el("label", "mix-row");
      const dot = el("i"); dot.style.background = mark;
      const name = el("span", null, label);
      const s = el("select");
      for (const [v, text] of options) { const o = el("option", null, text); o.value = v; s.append(o); }
      s.value = t[key];
      s.addEventListener("change", () => { t[key] = s.value; changed(); });
      row.append(dot, name, s);
      return { row, set: () => (s.value = t[key]) };
    };
    const vol = select("Volumen", VOLUME, "volume", "var(--glow)");
    const eq = select("Ecualizador", EQ, "eq", "#e7cf6a");
    const fil = select("Filtro", FILTER, "filter", "#c99ae6");
    const sync = el("label", "mix-row");
    const box = el("input"); box.type = "checkbox"; box.checked = t.match_tempo;
    box.addEventListener("change", () => { t.match_tempo = box.checked; changed(); });
    sync.append(el("i"), el("span", null, plan.matched ? "Sincronizar ritmos" : "Sincronizar ritmos (los tempos están muy lejos)"), box);
    box.disabled = !plan.matched;
    controls.append(vol.row, eq.row, fil.row, sync);
    page.append(el("h3", "mix-sub", "Estilos"), presets, controls);

    function paintPresets() {
      const which = custom ? PRESETS.find(([, p]) => p.volume === t.volume && p.eq === t.eq && p.filter === t.filter)?.[0] ?? "Personalizada" : "Automática";
      const chip = (name, act) => { const c = el("button", `pill${which === name ? " lit" : ""}`, name); c.addEventListener("click", act); return c; };
      presets.replaceChildren(
        chip("Automática", () => reset()),
        ...PRESETS.map(([name, p]) => chip(name, () => { Object.assign(t, p); changed(); })),
        ...(which === "Personalizada" ? [chip("Personalizada", () => {})] : []),
      );
    }
    function reset() {
      Object.assign(t, { volume: "early", eq: "mid", filter: "none", start_ms: plan.start_ms, len_ms: plan.len_ms, b_from_ms: plan.b_from_ms, match_tempo: true });
      custom = false;
      box.checked = true;
      [vol, eq, fil].forEach((c) => c.set());
      paintPresets(); draw();
      if (previewing) send(t);
    }
    function changed() {
      custom = true;
      paintPresets();
      draw();
      if (previewing) send(t);
    }

    // --- The stage: both songs' waves on one time line, the transition boxed between them ---
    const W = 840, H = 600, LANE = 220, AY = 40, BY = 330;
    canvas.width = W; canvas.height = H;
    const g = canvas.getContext("2d");
    // What's shown: the first song's time, from before the transition to after it.
    let view0 = 0, span = 0;
    const frame = () => {
      span = Math.max(24_000, t.len_ms * 1.6 + 12_000);
      view0 = t.start_ms + t.len_ms / 2 - span / 2;
    };
    frame();
    const xOf = (ms) => ((ms - view0) / span) * W;
    const msOf = (x) => view0 + (x / W) * span;
    // The second song's own time at a moment of the first's.
    const bAt = (ms) => t.b_from_ms + (ms - t.start_ms) * speed();
    let playhead = null;

    function wave(data, from, to, y, colour, timeOf) {
      g.fillStyle = colour;
      const top = Math.max(...data.slice(0, 3000)) || 1;
      for (let x = Math.max(0, xOf(from)); x < Math.min(W, xOf(to)); x += 3) {
        const ms = timeOf(msOf(x));
        const v = data[Math.floor(ms / 100)] ?? 0;
        const h = Math.max(1.5, (v / top) * (LANE / 2 - 4));
        g.fillRect(x, y + LANE / 2 - h, 2, h * 2);
      }
    }
    function curve(y, which) {
      g.beginPath();
      for (let x = xOf(t.start_ms); x <= xOf(t.start_ms + t.len_ms); x += 2) {
        const k = (msOf(x) - t.start_ms) / t.len_ms;
        const v = gains(t.volume, Math.min(1, Math.max(0, k)))[which];
        const py = y + 6 + (1 - v) * (LANE - 12);
        x === xOf(t.start_ms) ? g.moveTo(x, py) : g.lineTo(x, py);
      }
      g.stroke();
    }

    function draw() {
      g.clearRect(0, 0, W, H);
      // Beats of the first song; bar lines stronger.
      for (let ms = A.first_beat_ms + Math.ceil((view0 - A.first_beat_ms) / A.beat_ms) * A.beat_ms; ms < view0 + span; ms += A.beat_ms) {
        const k = Math.round((ms - A.first_beat_ms) / A.beat_ms);
        g.fillStyle = k % 4 === 0 ? "rgba(255,255,255,0.10)" : "rgba(255,255,255,0.04)";
        g.fillRect(xOf(ms), 18, 1.5, H - 36);
      }
      const x0 = xOf(t.start_ms), x1 = xOf(t.start_ms + t.len_ms);
      g.fillStyle = "rgba(255,255,255,0.045)";
      g.beginPath(); g.roundRect(x0, AY - 12, x1 - x0, BY + LANE - AY + 24, 14); g.fill();
      // The first song until it ends; the second from where it comes in.
      wave(A.wave, 0, Math.min(A.duration_ms, t.start_ms + t.len_ms + 800), AY, window.shiny.colour.rgba(0.85), (ms) => ms);
      wave(A.wave, t.start_ms + t.len_ms, A.duration_ms, AY, window.shiny.colour.rgba(0.18), (ms) => ms);
      wave(B.wave, t.start_ms, view0 + span, BY, "rgba(143,183,217,0.9)", bAt);
      wave(B.wave, view0, t.start_ms, BY, "rgba(143,183,217,0.18)", bAt);
      // Loudness through the transition, over each wave.
      g.lineWidth = 3;
      g.strokeStyle = "#f3ece4";
      curve(AY, 0); curve(BY, 1);
      // Where the basses change hands.
      if (t.eq !== "none" && t.volume !== "cut") {
        const x = xOf(t.start_ms + t.len_ms * SWAP[t.eq]);
        g.strokeStyle = "#e7cf6a"; g.setLineDash([8, 7]); g.lineWidth = 2.5;
        g.beginPath(); g.moveTo(x, AY - 8); g.lineTo(x, BY + LANE + 8); g.stroke();
        g.setLineDash([]);
        g.fillStyle = "#e7cf6a"; g.font = "600 19px Segoe UI";
        g.fillText("graves", x + 8, H - 8);
      }
      if (t.filter !== "none") {
        g.fillStyle = "#c99ae6"; g.font = "600 19px Segoe UI";
        g.fillText(t.filter === "in_low" ? "filtro ↗" : "filtro ↘", x0 + 10, t.filter === "in_low" ? BY - 2 : AY - 16 + 14);
      }
      // The handle that sets the length.
      g.fillStyle = "#f3ece4";
      g.beginPath(); g.roundRect(x1 - 5, (AY + BY + LANE) / 2 - 28, 10, 56, 5); g.fill();
      g.fillStyle = "rgba(255,255,255,0.55)"; g.font = "18px Segoe UI";
      g.fillText(clock(t.start_ms), Math.max(4, x0 + 4), H - 6);
      g.fillText(`entra en ${clock(t.b_from_ms)}`, Math.max(4, x0 + 4), BY - 10);
      if (playhead != null) {
        const x = xOf(playhead);
        g.fillStyle = "#7fe3a0";
        g.fillRect(x - 1.5, 10, 3, H - 20);
      }
      const n = Math.max(1, Math.round(t.len_ms / bar));
      bars.textContent = t.volume === "cut" ? "corte" : `${n} ${n === 1 ? "compás" : "compases"} · ${(t.len_ms / 1000).toFixed(1)} s`;
    }

    // Dragging: the top wave moves where the transition starts; the bottom one, where the next song
    // comes in; the handle, how long it lasts. Everything lands on beats.
    let drag = null;
    const at = (e) => { const r = canvas.getBoundingClientRect(); return [((e.clientX - r.left) / r.width) * W, ((e.clientY - r.top) / r.height) * H]; };
    const near = (ms, first, beat) => first + Math.round((ms - first) / beat) * beat;
    canvas.addEventListener("pointerdown", (e) => {
      const [x, y] = at(e);
      const x1 = xOf(t.start_ms + t.len_ms);
      if (Math.abs(x - x1) < 18) drag = { what: "len" };
      else if (y < (AY + LANE + BY) / 2) drag = { what: "start", x, start: t.start_ms };
      else drag = { what: "from", x, from: t.b_from_ms };
      canvas.setPointerCapture(e.pointerId);
    });
    canvas.addEventListener("pointermove", (e) => {
      const [x] = at(e);
      if (!drag) { canvas.style.cursor = Math.abs(x - xOf(t.start_ms + t.len_ms)) < 18 ? "ew-resize" : "grab"; return; }
      const dms = ((x - (drag.x ?? x)) / W) * span;
      if (drag.what === "len") {
        const want = Math.max(bar, msOf(x) - t.start_ms);
        t.len_ms = Math.min(32 * bar, Math.round(want / bar) * bar, A.duration_ms - t.start_ms);
      } else if (drag.what === "start") {
        t.start_ms = Math.min(A.duration_ms - t.len_ms, Math.max(0, near(drag.start + dms, A.first_beat_ms, A.beat_ms)));
      } else {
        // Dragging the second song right brings in an earlier part of it.
        t.b_from_ms = Math.min(B.duration_ms - 10_000, Math.max(0, near(drag.from - dms * speed(), B.first_beat_ms, B.beat_ms)));
      }
      changed();
    });
    const end = () => { if (drag?.what === "len" || drag?.what === "start") { frame(); draw(); } drag = null; };
    canvas.addEventListener("pointerup", end);
    canvas.addEventListener("pointercancel", end);

    // --- Hearing it: both songs from a few seconds before, with what's on screen ---
    let previewing = false;
    playKey.addEventListener("click", () => {
      if (previewing) { stopPreview(); return; }
      previewing = true;
      playKey.textContent = "■";
      send(t);
      invoke("preview_transition", { a, b, fromMs: Math.max(0, Math.round(t.start_ms - 6000)) });
    });
    function stopPreview() {
      if (!previewing) return;
      previewing = false;
      playKey.textContent = "▶";
      playhead = null;
      send();
      invoke("status").then((st) => { if (st.playing) invoke("toggle"); });
      draw();
    }
    const follow = (st) => {
      if (!previewing || !still()) return;
      const s = st.index != null ? st.queue[st.index] : null;
      if (s?.id === a.id) playhead = st.position_ms;
      else if (s?.id === b.id) playhead = t.start_ms + (st.position_ms - t.b_from_ms) / speed();
      else { stopPreview(); return; }
      if (playhead > t.start_ms + t.len_ms + 8000) stopPreview();
      draw();
    };
    window.shiny.listeners.push(follow);

    saveKey.addEventListener("click", () => {
      if (custom) { transitions.put({ ...t }); window.shiny.say("Transición guardada"); }
      else { transitions.drop(a.id, b.id); window.shiny.say("Se queda la transición automática"); }
      changedList();
    });

    paintPresets();
    draw();
    // Leaving the page stops what it's playing.
    return () => { stopPreview(); const i = window.shiny.listeners.indexOf(follow); if (i >= 0) window.shiny.listeners.splice(i, 1); };
  }

  // --- The side panel: the editor opens where "A continuación" is, beside the list ---
  let panel = null, panelLeave = null, changedList = () => {};
  function closeMix() {
    if (!panel) return;
    if (panelLeave) panelLeave();
    panel.remove();
    panel = panelLeave = null;
    document.querySelector("aside.next").classList.remove("mixing");
    document.getElementById("list").classList.remove("mixing");
    window.shiny.mixOpen = null;
    changedList();
  }
  async function openMix(a, b, onChange) {
    closeMix();
    changedList = onChange || (() => {});
    const aside = document.querySelector("aside.next");
    aside.classList.add("mixing");
    document.getElementById("list").classList.add("mixing");
    const mine = el("div", "side-mix");
    panel = mine;
    aside.append(mine);
    window.shiny.mixOpen = { a: a.id, b: b.id };
    changedList();
    panelLeave = (await editor(mine, a, b, () => panel === mine, closeMix)) || null;
    if (panel !== mine && panelLeave) panelLeave();
  }

  window.shiny.openMix = openMix;
  window.shiny.closeMix = closeMix;
  window.shiny.transitions = transitions;
  window.shiny.importPc = importPc;
  window.shiny.mixEditor = editor;
})();
