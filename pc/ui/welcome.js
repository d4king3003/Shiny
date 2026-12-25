// The welcome: the first time Shiny opens, three steps. The listener's artists, to start the recommendations
// from; their phone, to bring what they already play; and the basics. After the phone's Setup.
// Started with SHINY_PREVIEW=welcome it only shows itself: nothing chosen is kept, and all is put back on leaving.
(() => {
  const { invoke } = window.shiny;
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const pill = (label, act, lit = false) => { const b = el("button", `pill${lit ? " lit" : ""}`, label); b.addEventListener("click", act); return b; };
  const read = (key) => { try { return JSON.parse(localStorage.getItem(key) || "[]"); } catch { return []; } };
  const face = (url, w) => url ? url.replace(/=[wsh]\d+.*$/, `=w${w}-h${w}-l90-rj`) : "";
  const MOST = 5;
  const KEPT = ["shiny.look", "shiny.mastColour", "shiny.startArtists", "shiny.colour", "shiny.nowStyle", "shiny.automix", "shiny.crossfade", "shiny.welcomed"];

  function open({ preview = false } = {}) {
    if (document.querySelector(".welcome")) return;
    const sound = window.shiny.sound;
    const before = Object.fromEntries(KEPT.map((k) => [k, localStorage.getItem(k)]));
    const was = { automix: sound.automix(), fade: sound.fade(), style: window.shiny.nowStyle() };
    let picked = read("shiny.startArtists"), step = 0, autostart = false, timer = null, paired = false;
    // The steps of the way chosen at the door: from the phone, or from nothing.
    let flow = [];

    const box = el("div", "welcome"), card = el("div", "welcome-card");
    const brand = el("div", "welcome-brand", "Shiny");
    const body = el("div", "welcome-body");
    const foot = el("div", "welcome-foot");
    const back = pill("Atrás", () => (step ? go(step - 1) : door()));
    const dashes = el("div", "welcome-dashes");
    const next = pill("", () => (step < flow.length - 1 ? go(step + 1) : finish()));
    foot.append(back, dashes, next);
    card.append(brand, body, foot);

    // The door, as on the phone: the sea at night in black and white, the name in the middle, and two ways in.
    const water = el("video", "welcome-water");
    Object.assign(water, { muted: true, loop: true, playsInline: true, src: "welcome/water.mp4" });
    water.addEventListener("playing", () => water.classList.add("on"), { once: true });
    const hall = el("div", "welcome-door");
    const mid = el("div", "welcome-door-mid");
    mid.append(el("div", "welcome-door-name", "Shiny"), el("p", "welcome-door-words", "Tu música, también en la computadora."));
    const ways = el("div", "welcome-door-ways");
    ways.append(
      pill("Ya uso Shiny en mi teléfono", () => start([phone, basics]), true),
      pill("Empezar desde cero", () => start([artists, basics])),
    );
    mid.append(ways, el("p", "welcome-door-note", "Con tu teléfono vinculado, tus artistas, me gusta, playlists e historial llegan solos."));
    hall.append(water, el("div", "welcome-door-shade"), mid);
    box.append(hall, card);
    if (preview) box.append(el("p", "welcome-note", "Vista previa: no se guarda nada"));
    document.body.append(box);

    function door() {
      clearInterval(timer);
      box.classList.add("at-door");
      if (!matchMedia("(prefers-reduced-motion: reduce)").matches) water.play().catch(() => {});
    }
    function start(steps) {
      flow = steps;
      dashes.replaceChildren(...flow.map(() => el("i")));
      box.classList.remove("at-door");
      water.pause();
      go(0);
    }
    function label() {
      const last = step === flow.length - 1, at = flow[step];
      const skip = (at === artists && !picked.length) || (at === phone && !paired);
      next.textContent = last ? "Entrar" : skip ? "Omitir" : "Siguiente";
      next.classList.toggle("lit", last || !skip);
      [...dashes.children].forEach((d, i) => d.classList.toggle("on", i <= step));
    }
    function go(n) {
      if (n < 0 || n >= flow.length) return;
      clearInterval(timer);
      step = n;
      body.replaceChildren(...flow[n]());
      body.classList.remove("in"); void body.offsetWidth; body.classList.add("in");
      label();
    }

    // --- 1. Their artists ---------------------------------------------------------------------------

    function artists() {
      const search = el("input", "welcome-search");
      search.type = "search";
      search.placeholder = "Busca a los artistas que escuchas";
      search.spellcheck = false;
      const chosenRow = el("div", "welcome-picked"), grid = el("div", "welcome-grid"), count = el("p", "aside");
      count.setAttribute("aria-live", "polite");
      let found = [], asked = 0, wait = null;

      const has = (id) => picked.some((a) => a.id === id);
      function toggle(a) {
        if (has(a.id)) picked = picked.filter((x) => x.id !== a.id);
        else if (picked.length < MOST) picked = [...picked, a];
        else { count.textContent = `Ya elegiste ${MOST}. Quita uno para cambiarlo.`; return; }
        draw();
        label();
      }
      function person(a) {
        const b = el("button", `welcome-artist${has(a.id) ? " on" : ""}`);
        b.setAttribute("aria-pressed", String(has(a.id)));
        const i = el("img");
        i.alt = "";
        i.loading = "lazy";
        if (a.art) i.src = face(a.art, 240);
        b.append(i, el("span", null, a.name));
        b.addEventListener("click", () => toggle(a));
        return b;
      }
      function draw() {
        chosenRow.replaceChildren(...picked.map((a) => {
          const c = el("button", "welcome-chip");
          const i = el("img"); i.alt = ""; if (a.art) i.src = face(a.art, 60);
          c.append(i, el("span", null, a.name), el("b", null, "×"));
          c.title = `Quitar a ${a.name}`;
          c.addEventListener("click", () => toggle(a));
          return c;
        }));
        grid.replaceChildren(...found.map(person));
        count.textContent = `${picked.length} de ${MOST}`;
      }
      async function look() {
        const q = search.value.trim(), mine = ++asked;
        if (!q) { found = []; draw(); return; }
        try {
          const r = await invoke("find", { query: q, kind: "artist" });
          if (mine !== asked) return;
          found = r.filter((i) => i.kind === "artist" && i.id).slice(0, 12).map((i) => ({ id: i.id, name: i.title, art: i.art || null }));
        } catch { if (mine === asked) found = []; }
        draw();
        if (mine === asked && q && !found.length) grid.replaceChildren(el("p", "aside", "No encontré a nadie con ese nombre."));
      }
      search.addEventListener("input", () => { clearTimeout(wait); wait = setTimeout(look, 300); });
      draw();
      setTimeout(() => search.focus(), 50);
      return [
        el("h1", "welcome-title", "Tus artistas"),
        el("p", "aside", `Elige hasta ${MOST}. Con ellos empiezan tus recomendaciones; luego Shiny aprende de lo que escuches.`),
        search, chosenRow, grid, count,
      ];
    }

    // --- 2. Their phone -------------------------------------------------------------------------------

    function phone() {
      const place = el("div", "welcome-box");
      const say = (title, words) => { const t = el("div"); t.append(el("strong", null, title), el("p", "aside", words)); return t; };
      async function paint() {
        let s;
        try { s = await invoke("phone_state"); } catch { place.replaceChildren(say("No se pudo consultar", "Puedes vincularlo después en Ajustes → Tu teléfono.")); return; }
        // Linked only once the phone has really come: a key made for the code isn't a phone yet.
        if (s.paired && s.last_sync) {
          clearInterval(timer);
          paired = true;
          label();
          place.replaceChildren(say("Tu teléfono está vinculado", "Tus me gusta, playlists e historial llegan solos, y las recomendaciones salen de lo que ya escuchas."));
          return;
        }
        if (place.querySelector(".qr")) return;
        if (preview) {
          place.replaceChildren(say("Sin vincular", "En la vista previa no se crea el código."));
          return;
        }
        code();
      }
      async function code() {
        let svg;
        // The code already made is shown again; a new one only when there was none.
        try { svg = await invoke("phone_code", { new: false }); } catch (e) { window.shiny.say?.(String(e)); return; }
        const qr = el("img", "qr");
        qr.alt = "Código para vincular el teléfono";
        qr.src = `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
        const steps = el("ol", "steps");
        steps.append(el("li", null, "Abre Shiny en el teléfono, en el mismo Wi-Fi."), el("li", null, "Entra en Ajustes → Tu computadora y pulsa escanear."), el("li", null, "Apunta a este código."));
        const row = el("div", "welcome-qr");
        row.append(qr, steps);
        place.replaceChildren(row);
        clearInterval(timer);
        timer = setInterval(() => { if (place.isConnected) paint(); else clearInterval(timer); }, 2500);
      }
      paint();
      return [
        el("h1", "welcome-title", "Vincula tu teléfono"),
        el("p", "aside", "Tus artistas, me gusta, playlists e historial vienen de tu teléfono: no tienes que elegir nada aquí."),
        place,
      ];
    }

    // --- 3. The basics --------------------------------------------------------------------------------

    function basics() {
      const rows = el("div", "welcome-box rows");
      const row = (title, ...keys) => {
        const r = el("div", "welcome-row"), k = el("div", "keys-row");
        k.append(...keys);
        r.append(el("strong", null, title), k);
        return r;
      };
      const choice = (options, now, set) => {
        const keys = options.map(([value, name]) => pill(name, () => { set(value); keys.forEach((k, i) => k.classList.toggle("lit", options[i][0] === value)); }, now === value));
        return keys;
      };
      const between = sound.automix() ? "mix" : sound.fade() > 0 ? "fade" : "none";
      const colour = window.shiny.colourRow();
      colour.classList.add("welcome-colour");
      rows.append(
        looks(),
        colour,
        row("Letras", ...choice([["sky", "Constelaciones"], ["line", "Línea"], ["verse", "Página"]], window.shiny.nowStyle(), (k) => window.shiny.nowStyle(k))),
        row("Entre canciones", ...choice([["mix", "Automix DJ"], ["fade", "Fundido"], ["none", "Nada"]], between, (v) => {
          sound.setAutomix(v === "mix");
          sound.setFade(v === "fade" ? Math.max(sound.fade(), 6) : v === "none" ? 0 : sound.fade());
        })),
        row("Abrir con Windows", ...choice([[false, "No"], [true, "Sí"]], autostart, (v) => { autostart = v; })),
      );
      if (!preview) invoke("autostart").then((on) => { autostart = on; }).catch(() => {});
      return [el("h1", "welcome-title", "Lo básico"), el("p", "aside", "Todo se cambia después en Ajustes."), rows];
    }

    /** "Cómo se ve": the same picture twice, in black and white and in colour. It's the first artist chosen,
     *  or a cover from Escuchar's own shelves; Shiny's statue when there's none yet. */
    function looks() {
      const box = el("div", "welcome-looks");
      const photo = picked[0]?.art ? face(picked[0].art, 480) : null;
      const shown = photo ?? document.querySelector(".drift image, .card img")?.getAttribute("src") ?? "statues/statue.jpg";
      const now = window.shiny.look.get();
      const tiles = [["mono", "Blanco y negro"], ["colour", "A color"]].map(([v, name]) => {
        const t = el("button", `welcome-look look-${v}${now === v ? " on" : ""}`);
        const i = el("img"); i.alt = ""; i.src = shown;
        t.append(i, el("span", null, name));
        t.addEventListener("click", () => { window.shiny.look.set(v); tiles.forEach((x) => x.classList.toggle("on", x === t)); });
        return t;
      });
      box.append(...tiles);
      const r = el("div", "welcome-row");
      const words = el("div");
      words.append(el("strong", null, "Cómo se ve"), el("p", "aside", "Portadas, fotos y videos."));
      r.append(words, box);
      return r;
    }

    // --- Leaving ---------------------------------------------------------------------------------------

    async function finish() {
      clearInterval(timer);
      if (preview) return close();
      localStorage.setItem("shiny.startArtists", JSON.stringify(picked));
      localStorage.setItem("shiny.welcomed", "1");
      // Lists from the old Shiny for PC come over only on the way from nothing: from the phone, the phone's lists are the ones.
      if (flow[0] === artists && !localStorage.getItem("shiny.pcImported")) await window.shiny.importPc?.(true).catch(() => {});
      else localStorage.setItem("shiny.pcImported", "1");
      try { if (autostart !== await invoke("autostart")) await invoke("set_autostart", { on: autostart }); } catch { /* stays as it was */ }
      close();
    }
    function close() {
      clearInterval(timer);
      if (preview) {
        sound.setAutomix(was.automix);
        sound.setFade(was.fade);
        window.shiny.nowStyle(was.style);
        for (const [k, v] of Object.entries(before)) v == null ? localStorage.removeItem(k) : localStorage.setItem(k, v);
        window.shiny.colour.apply();
        window.shiny.look.apply();
      }
      box.classList.add("out");
      setTimeout(() => { box.remove(); window.shiny.refresh?.(); }, 300);
    }
    box.addEventListener("keydown", (e) => { if (e.key === "Escape" && preview) close(); });
    door();
  }

  window.shiny.welcome = () => open();
  // Decided now, before lists brought from elsewhere arrive: only what was played and liked tells a taste.
  const fresh = !localStorage.getItem("shiny.welcomed") && !read("shiny.plays").length && !read("shiny.likes").length
    && !read("shiny.history").length && !read("shiny.startArtists").length;
  invoke("preview").then((p) => {
    if (p === "welcome") return open({ preview: true });
    if (fresh) open();
  }).catch(() => {});
})();
