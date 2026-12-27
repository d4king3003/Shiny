// The window's pages: Escuchar, Descubrir, Biblioteca, and the artist, album and playlist pages opened from them.
(() => {
  const { invoke, row, put } = window.shiny;
  const $ = (id) => document.getElementById(id);
  const page = $("page");

  // --- What's kept on this computer: songs liked, and those heard ------------------------------

  const read = (key) => { try { return JSON.parse(localStorage.getItem(key) || "[]"); } catch { return []; } };
  let likes = read("shiny.likes");
  let heard = read("shiny.history");
  // Every play, for the Profile's sums: what, by whom, how long, and when.
  let plays = read("shiny.plays");
  // The phone's plays, as it last sent them over the link: added to this computer's in the Profile.
  let phonePlays = [];
  const everyPlay = () => phonePlays.length ? [...phonePlays, ...plays].sort((a, b) => a.at - b.at) : plays;
  const askPhonePlays = () => invoke("phone_plays").then((p) => {
    const changed = (p?.length || 0) !== phonePlays.length;
    phonePlays = p || [];
    if (changed && ["profile", "home"].includes(route().name)) show(page.scrollTop);
  }).catch(() => {});
  setTimeout(askPhonePlays, 0);
  let lists = read("shiny.lists");
  // The lists made in Shiny for PC come over by themselves the first time.
  // Not before the welcome is through: it says whether they come from the phone instead.
  if (!localStorage.getItem("shiny.pcImported") && localStorage.getItem("shiny.welcomed")) {
    setTimeout(async () => {
      if (await window.shiny.importPc(true)) {
        lists = read("shiny.lists");
        libraryChanged();
        say("Tus listas de Shiny PC ya están en Biblioteca");
        if (route().name === "library") show();
      }
    }, 0);
  }
  // The phone knows lists by number.
  lists.forEach((l, i) => { if (!/^\d+$/.test(l.id)) l.id = String(Date.now() + i); });
  const keepLists = () => { localStorage.setItem("shiny.lists", JSON.stringify(lists)); libraryChanged(); };
  const keepLikes = () => { localStorage.setItem("shiny.likes", JSON.stringify(likes)); libraryChanged(); };

  // --- The library shared with the phone: every change goes to the player's side, which speaks with it ---

  let pushTimer = 0, pushing = false, unsent = false, phone = null;
  function libraryChanged() {
    unsent = true;
    clearTimeout(pushTimer);
    pushTimer = setTimeout(() => push(true), 300);
    window.dispatchEvent(new Event("shiny-library"));
  }
  window.shiny.libraryChanged = libraryChanged;
  async function push(edited) {
    if (pushing) { clearTimeout(pushTimer); pushTimer = setTimeout(() => push(edited), 300); return; }
    pushing = true;
    unsent = false;
    try {
      const [rev, theirs] = await invoke("library_put", { rev: Number(localStorage.getItem("shiny.libRev") || 0), lists, likes, transitions: window.shiny.transitions.all() });
      if (theirs) {
        lists = theirs.lists;
        likes = theirs.likes;
        localStorage.setItem("shiny.lists", JSON.stringify(lists));
        localStorage.setItem("shiny.likes", JSON.stringify(likes));
        window.shiny.transitions.take(theirs.transitions);
        unsent = false;
        heart();
        if (["library", "list", "home"].includes(route().name)) show(page.scrollTop);
        say(edited ? "Tu teléfono cambió algo a la vez: repite tu último cambio" : "Biblioteca al día con tu teléfono");
      }
      localStorage.setItem("shiny.libRev", String(rev));
    } catch (e) {
      say(`No se pudo guardar para el teléfono: ${e}`);
    }
    pushing = false;
  }
  setTimeout(() => push(false), 0);
  setInterval(async () => {
    const had = phone?.last_sync;
    try { phone = await invoke("phone_state"); } catch { return; }
    // The phone has just come (or come back): its plays are asked for at once.
    if (phone.last_sync && phone.last_sync !== had) askPhonePlays();
    if (!unsent && !pushing && phone.rev > Number(localStorage.getItem("shiny.libRev") || 0)) push(false);
  }, 3000);
  const liked = (id) => likes.some((s) => s.id === id);

  function like(song) {
    if (liked(song.id)) likes = likes.filter((s) => s.id !== song.id);
    else likes.unshift(song);
    keepLikes();
    heart();
    if (route().name === "library") show();
  }

  // A song counts as heard once it's played, and goes to the top of the history.
  let lastHeard = null;
  window.shiny.listeners.push((st) => {
    const s = st.index != null ? st.queue[st.index] : null;
    heart();
    if (!s || !st.playing || st.loading || s.id === lastHeard) return;
    lastHeard = s.id;
    heard = [{ song: s, at: Date.now() }, ...heard.filter((h) => h.song.id !== s.id)].slice(0, 300);
    localStorage.setItem("shiny.history", JSON.stringify(heard));
    plays.push({ id: s.id, title: s.title, artists: s.artists, art: s.art, artist_id: s.artist_id ?? null, ms: st.duration_ms || s.duration_ms || 0, at: Date.now(), explicit: !!s.explicit });
    if (plays.length > 5000) plays = plays.slice(-5000);
    localStorage.setItem("shiny.plays", JSON.stringify(plays));
  });

  function heart() {
    const st = window.shiny.last;
    const s = st && st.index != null ? st.queue[st.index] : null;
    const on = !!s && liked(s.id);
    window.ShinyIcons.setIcon($("like"), on ? "heartFull" : "heart");
    $("like").classList.toggle("on", on);
    $("like").hidden = !s;
  }
  $("like").addEventListener("click", () => {
    const st = window.shiny.last;
    const s = st && st.index != null ? st.queue[st.index] : null;
    if (s) like(s);
  });

  // --- Where the listener is: a room, and the pages opened from it -----------------------------

  let stack = [{ name: "home" }];
  const route = () => stack[stack.length - 1];

  function enter(room) {
    window.shiny.closeNow?.();
    stack = [{ name: room }];
    for (const b of document.querySelectorAll(".room")) b.classList.toggle("on", b.dataset.room === room);
    show();
  }
  function open(name, id) {
    window.shiny.closeNow?.();
    route().scroll = page.scrollTop;
    stack.push({ name, id });
    show();
  }
  function back() {
    if (stack.length < 2) return;
    stack.pop();
    show(route().scroll);
  }
  for (const b of document.querySelectorAll(".room")) b.addEventListener("click", () => enter(b.dataset.room));
  // The menu folded to its marks, or open: kept as it was left. Folded, each mark says its name on hover.
  const foldKey = document.getElementById("side-fold");
  function fold(on) {
    document.getElementById("list").classList.toggle("folded", on);
    localStorage.setItem("shiny.sideFolded", on ? "1" : "0");
    const say = on ? "Abrir el menú" : "Contraer el menú";
    foldKey.title = say;
    foldKey.setAttribute("aria-label", say);
    for (const b of document.querySelectorAll(".room")) b.title = on ? b.querySelector(".room-name").textContent : "";
  }
  foldKey.addEventListener("click", () => fold(!document.getElementById("list").classList.contains("folded")));
  if (localStorage.getItem("shiny.sideFolded") === "1") fold(true);
  $("back").addEventListener("click", back);
  addEventListener("mouseup", (e) => { if (e.button === 3) back(); });
  document.addEventListener("keydown", (e) => {
    if (e.altKey && e.code === "ArrowLeft") back();
  });

  // --- Pieces every page uses -------------------------------------------------------------------

  function el(tag, cls, text) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }
  function img(src, cls) {
    const i = el("img", cls);
    i.alt = "";
    i.loading = "lazy";
    if (src) i.src = src;
    return i;
  }
  function head(title, aside) {
    const h = el("header", "page-head");
    h.append(el("h1", null, title));
    if (aside) h.append(el("p", "aside", aside));
    return h;
  }
  /** A shelf still on its way, as the phone's SkeletonShelf: its blocks lit by one light that sweeps by. */
  function skeleton() {
    const s = el("div", "skeleton-shelf"), row = el("div", "row");
    row.append(...Array.from({ length: 6 }, () => el("i", "sk card")));
    s.append(el("i", "sk bar"), row);
    return s;
  }
  function waiting(text = "Cargando…") {
    return el("p", "note wait", text);
  }
  function failed(why, retry) {
    const box = el("div", "notice");
    box.append(el("strong", null, why), el("span", null, "Revisa tu conexión y vuelve a intentarlo."));
    const b = el("button", "pill lit", "Reintentar");
    b.addEventListener("click", retry);
    box.append(b);
    return box;
  }
  function pill(label, act, lit = false) {
    const b = el("button", `pill${lit ? " lit" : ""}`, label);
    b.addEventListener("click", act);
    return b;
  }
  const play = (songs, i) => invoke("play", { queue: songs, index: i });
  const shuffle = (songs) => {
    const a = [...songs];
    for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; }
    return a;
  };

  /** Automix, turned on and off from beside the songs it joins. */
  function automixKey() {
    const b = pill("Automix", () => { window.shiny.sound.setAutomix(!window.shiny.sound.automix()); look(); });
    b.title = "Une cada canción con la siguiente como un DJ";
    const look = () => b.classList.toggle("lit", window.shiny.sound.automix());
    look();
    return b;
  }

  const count = (n) => `${n} ${n === 1 ? "canción" : "canciones"}`;
  /** How long songs run, together. */
  function runs(songs) {
    const min = Math.round(songs.reduce((n, x) => n + (x.duration_ms || 0), 0) / 60000);
    return !min ? "" : min < 60 ? `${min} min` : `${Math.floor(min / 60)} h ${min % 60} min`;
  }

  // Tempo and key of each song, as measured: asked for as its row comes into sight, one song at a time.
  const measures = new Map();
  let wanted = [], measuring = false;
  async function measureNext() {
    if (measuring) return;
    measuring = true;
    let failed = 0;
    while (wanted.length && failed < 3) {
      const { id, li } = wanted.shift();
      if (!li.isConnected || measures.has(id)) continue;
      try { measures.set(id, await invoke("measure", { id })); failed = 0; }
      catch { failed++; }
      for (const x of page.querySelectorAll(`li[data-id="${CSS.escape(id)}"]`)) paintMeasure(x);
      await new Promise((r) => setTimeout(r, 600));
    }
    if (failed) wanted = [];
    measuring = false;
  }
  function paintMeasure(li) {
    const m = measures.get(li.dataset.id), bpm = li.querySelector(".bpm"), key = li.querySelector(".tone");
    if (!m || !bpm) return;
    bpm.textContent = m.bpm ?? "–";
    key.textContent = m.key ?? "–";
    key.classList.toggle("has", !!m.key);
  }

  const SORTS = [["own", "Tu orden"], ["title", "Título"], ["artist", "Artista"], ["album", "Álbum"]];
  /**
   * Songs in full, with their columns, a search and an order. [at]: where the search and the order are remembered.
   * [move], [extra] and [between] make it a list of the listener's own: songs dragged by their grip, lines in their
   * menu, and what stands between a song and the next.
   */
  function songTable(songs, { at, move, extra, between } = {}) {
    const { plain } = window.ShinyArt;
    const box = el("div", "table"), tools = el("div", "table-tools"), body = el("ol", "songs numbered full");
    const find = el("input", "table-find");
    find.placeholder = "Buscar aquí";
    find.type = "search";
    find.spellcheck = false;
    find.value = at.query ?? "";
    const sorts = el("div", "chips");
    sorts.append(...SORTS.map(([k, label]) => pill(label, () => { at.sort = k; draw(); })));
    tools.append(find, sorts);
    const names = el("div", "table-head");
    names.append(...["", "", "Título", "Álbum", "BPM", "Tono", "Duración", ""].map((x) => el("span", null, x)));
    const sight = new IntersectionObserver((seen) => {
      for (const e of seen) {
        if (!e.isIntersecting) continue;
        sight.unobserve(e.target);
        if (!measures.has(e.target.dataset.id)) wanted.push({ id: e.target.dataset.id, li: e.target });
      }
      measureNext();
    });

    function draw() {
      const sort = at.sort ?? "own", words = plain(find.value).split(" ").filter(Boolean);
      at.query = find.value;
      [...sorts.children].forEach((c, i) => c.classList.toggle("lit", SORTS[i][0] === sort));
      let view = songs.map((song, i) => ({ song, i, text: plain(`${song.title} ${song.artists} ${song.album ?? ""}`) })).filter((x) => words.every((w) => x.text.includes(w)));
      if (sort !== "own") {
        const key = (x) => plain(sort === "title" ? x.song.title : sort === "artist" ? x.song.artists : x.song.album) || "\uffff";
        view = view.map((x) => ({ ...x, key: key(x) })).sort((a, b) => (a.key < b.key ? -1 : a.key > b.key ? 1 : a.i - b.i));
      }
      const own = sort === "own" && !words.length, shown = view.map((x) => x.song);
      body.classList.toggle("movable", own && !!move);
      sight.disconnect();
      body.replaceChildren(...view.flatMap(({ song, i }, k) => {
        const li = row(song, () => play(shown, k));
        li.dataset.at = i;
        // The album has a column of its own.
        li.querySelector(".by").lastChild.textContent = song.artists;
        const album = el(song.album_id ? "button" : "span", "album", song.album ?? "");
        if (song.album_id) album.addEventListener("click", (e) => { e.stopPropagation(); open("collection", song.album_id); });
        li.querySelector(".dur").before(album, el("span", "bpm"), el("span", "tone"));
        if (extra) li.menuExtra = extra(song, i);
        if (own && move) {
          const grip = el("button", "grip");
          grip.innerHTML = window.ShinyIcons.icon("grip");
          grip.title = "Arrastra para mover";
          grip.addEventListener("click", (e) => e.stopPropagation());
          grip.addEventListener("pointerdown", (e) => drag(e, li, i));
          li.append(grip);
        }
        paintMeasure(li);
        if (window.ShinyArt.on("shiny.measure") && !measures.has(song.id)) sight.observe(li);
        const gap = own && between && songs[i + 1] ? between(song, songs[i + 1]) : null;
        return gap ? [li, gap] : [li];
      }));
      if (!view.length) body.append(el("p", "note", "Ninguna canción con eso."));
      window.shiny.mark();
    }

    /** A song taken by its grip goes where it's let go; near an edge the page moves along. */
    function drag(e, li, from) {
      if (e.button) return;
      e.preventDefault();
      e.stopPropagation();
      const rows = [...body.querySelectorAll("li[data-at]")], start = e.clientY, top = page.scrollTop;
      const height = li.offsetHeight, places = rows.map((r) => r.offsetTop + r.offsetHeight / 2);
      let to = from, y = e.clientY, run = true;
      li.classList.add("held");
      body.classList.add("sorting");
      const step = () => {
        if (!run) return;
        const edge = page.getBoundingClientRect(), pull = y < edge.top + 70 ? -12 : y > edge.bottom - 70 ? 12 : 0;
        if (pull) page.scrollTop += pull;
        const by = y - start + page.scrollTop - top, mid = places[from] + by;
        li.style.transform = `translateY(${by}px)`;
        to = places.reduce((n, p, i) => n + (i !== from && p < mid ? 1 : 0), 0);
        rows.forEach((r, i) => { if (r !== li) r.style.transform = i > from && i <= to ? `translateY(${-height}px)` : i < from && i >= to ? `translateY(${height}px)` : ""; });
        requestAnimationFrame(step);
      };
      const track = (m) => { y = m.clientY; };
      const drop = (keep) => {
        run = false;
        removeEventListener("pointermove", track);
        removeEventListener("pointerup", up);
        removeEventListener("pointercancel", lost);
        li.classList.remove("held");
        body.classList.remove("sorting");
        if (keep && to !== from) { songs.splice(to, 0, ...songs.splice(from, 1)); move(); }
        draw();
      };
      const up = () => drop(true), lost = () => drop(false);
      addEventListener("pointermove", track);
      addEventListener("pointerup", up);
      addEventListener("pointercancel", lost);
      requestAnimationFrame(step);
    }

    let typing = 0;
    find.addEventListener("input", () => { clearTimeout(typing); typing = setTimeout(draw, 140); });
    box.append(tools, names, body);
    draw();
    // What was measured on another day.
    invoke("measured", { ids: songs.map((x) => x.id) }).then((m) => {
      for (const [id, x] of Object.entries(m ?? {})) measures.set(id, x);
      for (const li of body.children) if (li.dataset.id) { paintMeasure(li); if (measures.has(li.dataset.id)) sight.unobserve(li); }
    }).catch(() => {});
    return { box, draw, shown: () => [...body.querySelectorAll("li[data-at]")].map((li) => songs[li.dataset.at]) };
  }

  function songList(songs, { numbered = false } = {}) {
    const ol = el("ol", `songs${numbered ? " numbered" : ""}`);
    ol.append(...songs.map((s, i) => row(s, () => play(songs, i))));
    return ol;
  }

  function card(item, onOpen) {
    const c = el("button", `card ${item.kind}`);
    c.append(img(item.art), el("strong", null, item.title), el("span", null, item.subtitle));
    c.title = item.title;
    c.addEventListener("click", onOpen);
    if (item.song) c.addEventListener("contextmenu", (e) => { e.preventDefault(); menu(item.song, e); });
    return c;
  }

  /** A shelf: songs as a list, everything else as a row of covers that scrolls sideways. */
  function shelf(s) {
    const box = el("section", "shelf");
    box.append(el("h2", null, s.title));
    const songs = s.items.filter((i) => i.song).map((i) => i.song);
    if (s.list) {
      const ol = el("ol", "songs grid");
      ol.append(...songs.slice(0, 12).map((x, i) => row(x, () => play(songs, i))));
      box.append(ol);
      return box;
    }
    const lane = el("div", "lane");
    lane.append(...s.items.map((item) => card(item, () => {
      if (item.song) play(songs, songs.indexOf(item.song));
      else open(item.kind === "artist" ? "artist" : "collection", item.id);
    })));
    box.append(lane);
    return box;
  }

  // --- The pages -------------------------------------------------------------------------------

  // Escuchar's shelves for everyone: the kind chosen (none: all), what has come so far, and the key to more.
  let front = { door: null, filters: [], shelves: null, next: null };
  const pages = new Map();
  let search = { query: "", kind: "all", found: null, error: null };
  let libraryTab = "lists";
  // Your own music files, as last read; read again when the tab opens.
  let files = { dirs: [], songs: [] }, filesRead = false;
  async function readFiles(again) {
    try { files = await invoke("local_songs", { again }); } catch { return; }
    filesRead = true;
    window.dispatchEvent(new Event("shiny-library"));
    if (route().name === "library") show(page.scrollTop);
  }
  readFiles(false);
  let shownAt = 0;

  let leave = null;
  async function show(scroll = 0) {
    if (leave) { leave(); leave = null; }
    const r = route();
    const mine = ++shownAt;
    layQueue();
    $("back").hidden = stack.length < 2;
    page.replaceChildren();
    page.classList.remove("enter");
    void page.offsetWidth;
    page.classList.add("enter");
    page.scrollTop = 0;
    const still = () => mine === shownAt;
    if (r.name === "home") await homePage(still);
    else if (r.name === "search") searchPage(still);
    else if (r.name === "library") libraryPage();
    else if (r.name === "profile") profilePage();
    else if (r.name === "settings") settingsPage();
    else if (r.name === "list") listPage(r.id, still);
    else if (r.name === "foryou") madePage(r.id);
    else if (r.name === "mix") await mixPage(r.id, still);
    else if (r.name === "artist") await artistPage(r.id, still);
    else if (r.name === "collection") await collectionPage(r.id, still);
    else if (r.name === "more") await morePage(r.id, still);
    if (still()) {
      page.scrollTop = scroll;
      window.shiny.mark();
    }
  }

  // --- Escuchar, laid out as in Shiny for PC -----------------------------------------------------

  /** A section's head: the small line above, its name, and what's at its right. */
  function sectionHead(title, line, ...right) {
    const h = el("header", "sec-head");
    const words = el("div");
    if (line) words.append(el("span", "strap", line));
    words.append(el("h2", null, title));
    h.append(words, ...right);
    return h;
  }
  /** Cards in a row, with two keys at its head that slide it nearly a screen's width. */
  function lane(title, line, cards, more) {
    const box = el("section", "sec");
    const track = el("div", "lane");
    track.append(...cards);
    const slide = (way) => {
      const b = el("button", "slide");
      b.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${way < 0 ? "M15 5l-7 7 7 7" : "M9 5l7 7-7 7"}"/></svg>`;
      b.title = way < 0 ? "Anteriores" : "Siguientes";
      b.addEventListener("click", () => track.scrollBy({ left: way * track.clientWidth * 0.8, behavior: "smooth" }));
      return b;
    };
    const [a, b] = [slide(-1), slide(1)];
    const ends = () => { a.disabled = track.scrollLeft < 4; b.disabled = track.scrollLeft + track.clientWidth > track.scrollWidth - 4; };
    track.addEventListener("scroll", ends, { passive: true });
    new ResizeObserver(ends).observe(track);
    const keys = el("div", "slides");
    // The page of moods is keys, not covers: Escuchar already has them as filters.
    if (more && more.id !== "FEmusic_moods_and_genres") keys.append(seeAll(title, more));
    keys.append(a, b);
    box.append(sectionHead(title, line, keys), track);
    return box;
  }
  /** Songs in columns, read down each one. */
  function songColumns(title, line, songs, more) {
    const box = el("section", "sec");
    const ol = el("ol", "songs columns");
    const wide = page.clientWidth - 80, columns = wide > 1100 ? 3 : wide > 640 ? 2 : 1;
    const shown = songs.slice(0, columns * 4);
    ol.style.gridTemplateColumns = `repeat(${columns}, minmax(0, 1fr))`;
    ol.style.gridTemplateRows = `repeat(${Math.ceil(shown.length / columns)}, auto)`;
    ol.append(...shown.map((s, i) => row(s, () => play(songs, i))));
    box.append(sectionHead(title, line, ...(more ? [seeAll(title, more)] : [])), ol);
    return box;
  }
  function seeAll(title, door) {
    const b = el("button", "see-all", "Ver todo");
    b.addEventListener("click", () => /^(VL|MPREb)/.test(door.id) ? open("collection", door.id) : open("more", { title, door }));
    return b;
  }
  const opened = (item) => card(item, () => open(item.kind === "artist" ? "artist" : "collection", item.id));
  /** One of YouTube Music's own shelves. */
  function catalogue(s) {
    const songs = s.items.filter((i) => i.song).map((i) => i.song);
    if (s.list && songs.length === s.items.length) return songColumns(s.title, null, songs, s.more);
    return lane(s.title, null, s.items.map((i) => i.song ? card(i, () => play(songs, songs.indexOf(i.song))) : opened(i)), s.more);
  }
  /** Everything of one shelf. */
  async function morePage({ title, door }, still) {
    page.append(head(title));
    const key = `${door.id}|${door.params}`;
    if (!pages.has(key)) {
      const wait = waiting();
      page.append(wait);
      try { pages.set(key, await invoke("feed", { door })); }
      catch (err) { if (still()) wait.replaceWith(failed(String(err), () => show())); return; }
      if (!still()) return;
      wait.remove();
    }
    const { shelves } = pages.get(key);
    if (shelves.length > 1) { page.append(...shelves.map(catalogue)); return; }
    const items = shelves[0]?.items ?? [], songs = items.filter((i) => i.song).map((i) => i.song);
    if (!items.length) page.append(el("p", "note", "YouTube Music no mostró nada aquí."));
    else if (shelves[0].list && songs.length === items.length) page.append(songList(songs));
    else {
      const grid = el("div", "cards");
      grid.append(...items.map((i) => i.song ? card(i, () => play(songs, songs.indexOf(i.song))) : opened(i)));
      page.append(grid);
    }
  }
  /** Who else is in a mix: the one thing worth saying under its name. */
  const withWho = (m) => m.note?.startsWith("Con ") ? m.note : "";
  // The phone's plays count too: a computer just linked already knows the listener's taste.
  const all = () => ({ plays: everyPlay(), likes, lists });

  /** Songs not yet heard, on the row that drifts, as on the phone. */
  function picks(songs) {
    const box = el("section", "sec picks");
    // Over the heading, in the app's colour, a smaller line rises: other songs, still of their taste.
    const headKey = el("button", "picks-head"), hint = el("span", "picks-again");
    headKey.type = "button";
    hint.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 11a8 8 0 1 0-2.3 5.7M20 4.5V11h-6.5"/></svg>';
    const said = el("span", null, "Buscar otras canciones");
    hint.append(said);
    headKey.append(hint, el("h2", null, "Recomendaciones"));
    headKey.setAttribute("aria-label", "Recomendaciones: buscar otras canciones");
    headKey.addEventListener("click", async () => {
      if (headKey.classList.contains("busy")) return;
      headKey.classList.add("busy");
      box.classList.add("loading");
      said.textContent = "Buscando canciones nuevas…";
      let ok = false;
      // The light sweeps for a moment at least, even when the songs are already at hand.
      try { [ok] = await Promise.all([window.shiny.forYou.other(all()), new Promise((r) => setTimeout(r, 900))]); } catch { /* said below */ }
      headKey.classList.remove("busy");
      box.classList.remove("loading");
      if (ok && box.isConnected) { const fresh = picks(window.shiny.forYou.get().songs); fresh.classList.add("renew"); box.replaceWith(fresh); return; }
      said.textContent = "No encontré otras ahora; prueba en un rato";
      setTimeout(() => { said.textContent = "Buscar otras canciones"; }, 3500);
    });
    box.append(headKey, window.shiny.drift(() => songs.map((s, i) => {
      const c = card({ kind: "song", title: s.title, subtitle: s.artists, art: s.art, song: s }, () => play(songs, i));
      c.classList.add("glass");
      c.querySelector("img").loading = "eager";
      if (s.art) c.style.setProperty("--art", `url("${s.art.replace(/=[wsh]\d+.*$/, "=w60-h60-l90-rj")}")`);
      return c;
    })));
    return box;
  }

  async function homePage(still) {
    const known = everyPlay().length || likes.length || lists.some((l) => l.songs.length) || window.shiny.forYou.chosen().length;
    const mast = window.shiny.masthead(page, "Inicio", null, window.shiny.forYou.faces, () => known || !!phone?.last_sync);
    leave = mast.end;
    const mine = el("div"), rest = el("div"), explore = el("div", "explore");
    explore.append(sectionHead("Explorar", null));
    page.append(mast.box, mine, rest);

    function drawMine() {
      const f = window.shiny.forYou.get();
      mine.replaceChildren();
      if (!f) return;
      if (f.songs.length) mine.append(picks(f.songs));
      if (f.mixes.length) mine.append(lane("Tus mezclas", null, f.mixes.map((m) => {
        const c = el("button", "card mix");
        c.append(mosaic(m), el("strong", null, m.title), el("span", null, withWho(m)));
        c.addEventListener("click", () => open("foryou", m.id));
        return c;
      })));
      const again = window.shiny.forYou.again(all());
      if (again.length) mine.append(lane("Vuelve a escuchar", null, again.map((s, i) => card({ kind: "song", title: s.title, subtitle: s.artists, art: s.art, song: s }, () => play(again, i)))));
      if (f.yours.length) mine.append(lane("Tus artistas", null, f.yours.map((a) => opened({ ...a, art: window.shiny.faceOf(a.title) ?? a.art }))));
      if (f.similar.length) mine.append(lane("Artistas que te pueden gustar", null, f.similar.map(opened)));
      if (f.releases.length) mine.append(lane("Nuevo de tus artistas", null, f.releases.map(opened)));
    }
    async function prepare() {
      drawMine();
      if (!known) {
        const n = el("div", "blank");
        n.append(el("h2", null, "Aún no conozco tu gusto"), el("p", "aside", "Escucha algunas canciones y vuelve aquí."));
        mine.append(n);
        return;
      }
      if (!window.shiny.forYou.get()) mine.append(skeleton(), skeleton());
      try {
        if (await window.shiny.forYou.ensure(all()) && still()) { drawMine(); window.shiny.mark(); }
      } catch {
        if (still() && !window.shiny.forYou.get()) mine.replaceChildren(failed("No se pudieron preparar tus recomendaciones", prepare));
      }
    }
    const chips = el("div", "chips"), foot = el("div", "foot");
    explore.append(chips);
    const drawChips = () => chips.replaceChildren(...front.filters.map(([label, door]) => {
      const on = front.door?.params === door.params && front.door?.id === door.id;
      return pill(label, () => { front = { ...front, door: on ? null : door, shelves: null, next: null }; drawChips(); explored(); }, on);
    }));
    async function explored() {
      drawChips();
      const asked = front.door;
      if (!front.shelves) {
        rest.replaceChildren(explore, waiting("Trayendo lo que suena ahora…"));
        try {
          const f = await invoke("feed", { door: asked });
          if (front.door !== asked) return;
          front = { door: asked, filters: front.filters.length ? front.filters : f.filters, shelves: f.shelves, next: f.next };
          drawChips();
        } catch (err) {
          if (still() && front.door === asked) rest.replaceChildren(explore, failed(String(err), explored));
          return;
        }
      }
      if (still()) { rest.replaceChildren(explore, ...front.shelves.map(catalogue), foot); window.shiny.mark(); near(); }
    }
    // Near the foot of the page, the next sections are brought.
    let bringing = false;
    async function further() {
      if (bringing || !front.next || !front.shelves || !foot.isConnected) return;
      bringing = true;
      const { door, next } = front;
      foot.replaceChildren(waiting("Trayendo más…"));
      try {
        const f = await invoke("feed", { next });
        if (front.next === next && front.door === door) {
          front.shelves.push(...f.shelves);
          front.next = f.next;
          if (still()) { foot.before(...f.shelves.map(catalogue)); window.shiny.mark(); }
        }
      } catch { front.next = null; }
      foot.replaceChildren();
      bringing = false;
      if (still()) near();
    }
    const near = () => { if (page.scrollTop + page.clientHeight > page.scrollHeight - 900) further(); };
    page.addEventListener("scroll", near, { passive: true });
    leave = () => { mast.end?.(); page.removeEventListener("scroll", near); };
    prepare();
    explored();
  }

  /** One of the mixes made for the listener. */
  function madePage(id) {
    const m = window.shiny.forYou.mix(id);
    if (!m) { page.append(el("p", "note", "Esta mezcla ya cambió: se rehacen cada día. Vuelve a Inicio para ver las de hoy.")); return; }
    const h = el("header", "collection");
    const cover = mosaic(m);
    cover.classList.add("cover");
    const words = el("div"), keys = el("div", "keys-row");
    keys.append(pill("▶ Reproducir", () => play(m.songs, 0), true), pill("Aleatorio", () => play(shuffle(m.songs), 0)), automixKey(), pill("Guardar en Biblioteca", () => {
      const day = new Date().toLocaleDateString("es", { day: "numeric", month: "short" });
      lists.unshift({ id: String(Date.now()), title: `${m.title} · ${day}`, songs: [...m.songs], made: Date.now() });
      keepLists();
      say("Guardada en tu Biblioteca");
    }));
    words.append(el("h1", null, m.title), el("p", "aside", [withWho(m), count(m.songs.length)].filter(Boolean).join(" ")), keys);
    h.append(cover, words);
    page.append(h, songList(m.songs));
  }

  // What's next stands at the right except in Escuchar, which has the whole width; the bar's key shows or hides it.
  let queueShown = { home: false, rest: true };
  try { queueShown = { ...queueShown, ...JSON.parse(localStorage.getItem("shiny.queueShown")) }; } catch { /* as it was */ }
  const place = () => route().name === "home" ? "home" : "rest";
  // The panel holds what's next or the song's words, as on the phone; its keys at the top switch between them.
  let nextTab = localStorage.getItem("shiny.nextTab") === "words" ? "words" : "queue";
  function layQueue() {
    const shown = queueShown[place()], words = nextTab === "words";
    $("list").classList.toggle("alone", !shown);
    $("list").classList.toggle("at-home", place() === "home");
    $("list").classList.toggle("words-side", shown && words);
    $("queue-key").classList.toggle("on", shown && !words);
    $("lyrics-key").classList.toggle("on", shown && words);
    $("tab-queue").classList.toggle("on", !words);
    $("tab-words").classList.toggle("on", words);
    $("next-title").textContent = words ? "Letra" : "A continuación";
    $("queue").hidden = words;
    $("side-words").hidden = !words;
    if (!words) $("next-from").hidden = true;
    window.shiny.sideWords?.(shown && words);
  }
  const keepNext = () => { localStorage.setItem("shiny.queueShown", JSON.stringify(queueShown)); localStorage.setItem("shiny.nextTab", nextTab); layQueue(); };
  /** The bar's keys: the panel opens on what they show, and closes when it shows it already. */
  function showNext(tab) {
    if (queueShown[place()] && nextTab === tab) queueShown[place()] = false;
    else { queueShown[place()] = true; nextTab = tab; }
    keepNext();
  }
  window.shiny.showNext = showNext;
  window.shiny.layQueue = () => layQueue();
  $("queue-key").addEventListener("click", () => showNext("queue"));
  $("tab-queue").addEventListener("click", () => { nextTab = "queue"; keepNext(); });
  $("tab-words").addEventListener("click", () => { nextTab = "words"; keepNext(); });
  $("next-close").addEventListener("click", () => { queueShown[place()] = false; keepNext(); });

  const KINDS = [["all", "Todo"], ["song", "Canciones"], ["artist", "Artistas"], ["album", "Álbumes"], ["video", "Vídeos"], ["playlist", "Listas"]];
  const lookFor = (kind, query) => kind === "song" ? invoke("search", { query }) : kind === "video" ? invoke("search_videos", { query }) : invoke("find", { query, kind });

  function searchPage(still) {
    page.append(head("Buscar", "Busca canciones, artistas, álbumes, vídeos y listas."));
    const form = el("form", "find-form");
    form.autocomplete = "off";
    const input = el("input");
    input.type = "search";
    input.placeholder = "¿Qué quieres escuchar?";
    input.spellcheck = false;
    input.value = search.query;
    form.append(input);
    const chips = el("div", "chips");
    chips.append(...KINDS.map(([k, label]) => pill(label, () => { search.kind = k; run(); })));
    const out = el("div", "found");
    page.append(form, chips, out);
    setTimeout(() => input.focus(), 0);
    const light = () => [...chips.children].forEach((c, i) => c.classList.toggle("lit", KINDS[i][0] === search.kind));

    const tab = (kind) => { const b = el("button", "see-all", "Ver todo"); b.addEventListener("click", () => { search.kind = kind; run(); }); return b; };
    /** One kind's findings among all of them. */
    function part(kind, title, found) {
      if (!found?.length) return null;
      const songs = kind === "song" || kind === "video";
      if (kind === "song") {
        const box = songColumns(title, null, found.slice(0, 12));
        box.querySelector(".sec-head").append(tab(kind));
        return box;
      }
      const box = lane(title, null, found.slice(0, 16).map((x, i) => songs ? card({ kind: "video", title: x.title, subtitle: x.artists, art: x.art, song: x }, () => play(found, i)) : opened(x)));
      box.querySelector(".slides").prepend(tab(kind));
      return box;
    }
    function draw() {
      light();
      out.replaceChildren();
      if (search.error) { out.append(failed(search.error, run)); return; }
      const found = search.found;
      if (!found) return;
      if (search.kind === "all") {
        const parts = KINDS.slice(1).map(([k, label]) => part(k, label, found[k])).filter(Boolean);
        out.append(...(parts.length ? parts : [el("p", "note", "No encontré nada con eso.")]));
      } else if (!found.length) out.append(el("p", "note", "No encontré nada con eso."));
      else if (search.kind === "song" || search.kind === "video") out.append(songList(found));
      else {
        const grid = el("div", "cards");
        grid.append(...found.map(opened));
        out.append(grid);
      }
      window.shiny.mark();
    }
    async function run() {
      clearTimeout(typing);
      light();
      search.query = input.value.trim();
      search.found = null;
      search.error = null;
      if (!search.query) { out.replaceChildren(); return; }
      const { query, kind } = search, asked = search.asked = {};
      if (!out.querySelector(".wait")) out.replaceChildren(waiting("Buscando…"));
      let found = null, error = null;
      if (kind === "all") {
        const kinds = KINDS.slice(1).map((k) => k[0]);
        const got = await Promise.allSettled(kinds.map((k) => lookFor(k, query)));
        // One kind that fails doesn't take the others with it.
        if (got.every((g) => g.status === "rejected")) error = String(got[0].reason);
        else found = Object.fromEntries(kinds.map((k, i) => [k, got[i].value ?? []]));
      } else {
        try { found = await lookFor(kind, query); } catch (err) { error = String(err); }
      }
      if (search.asked !== asked) return;
      search.found = found;
      search.error = error;
      if (still()) draw();
    }
    // It looks as it's written, once the typing rests.
    let typing = 0;
    input.addEventListener("input", () => { clearTimeout(typing); typing = setTimeout(run, 380); });
    form.addEventListener("submit", (e) => { e.preventDefault(); run(); });
    draw();
  }

  function libraryPage() {
    page.append(head("Biblioteca"));
    const chips = el("div", "chips");
    const tabs = [["lists", `Tus listas · ${lists.length}`], ["likes", `Me gusta · ${likes.length}`], ["files", `Tus archivos · ${files.songs.length}`], ["history", `Historial · ${heard.length}`]];
    chips.append(...tabs.map(([k, label]) => pill(label, () => { libraryTab = k; show(); }, libraryTab === k)));
    page.append(chips);
    if (libraryTab === "lists") {
      const grid = el("div", "cards");
      const make = el("button", "card make");
      make.append(el("div", "plus", "+"), el("strong", null, "Nueva lista"));
      make.addEventListener("click", () => newList());
      const link = el("button", "card make");
      link.append(el("div", "plus", "⇣"), el("strong", null, "Importar lista"));
      link.addEventListener("click", importList);
      // A folder of your computer, an album or many: its songs join Tus archivos and their albums show here.
      const pc = el("button", "card make");
      pc.append(el("div", "plus", "♪"), el("strong", null, "Añadir álbum"));
      pc.title = "Elige una carpeta de tu computadora con un álbum o varios. Sus canciones entran en Tus archivos y sus álbumes salen aquí, Lossless, Hi-Res o normales.";
      pc.addEventListener("click", async () => {
        try { if (await invoke("local_add_folder")) { say("Leyendo la carpeta…"); await readFiles(false); say("Álbum añadido"); } } catch (e) { say(String(e)); }
      });
      // The liked songs too, as on the phone: four of their covers on the sleeve, the heart while there are none.
      const likedArts = [...new Set(likes.map((s) => s.art).filter(Boolean))].slice(0, 4);
      let likedFill;
      if (likedArts.length) {
        likedFill = el("div", "mosaic");
        if (likedArts.length < 4) likedFill.append(img(likedArts[0]));
        else { likedFill.append(...likedArts.map((a) => img(a))); likedFill.classList.add("four"); }
      } else {
        likedFill = el("div", "plus loved");
        likedFill.innerHTML = window.ShinyIcons.icon("heartFull");
      }
      const loved = vinylCard("likes", likedFill, likedArts[0], "Tus me gustas", count(likes.length), () => { libraryTab = "likes"; show(); });
      // Right after them, each album of your files: those all lossless first, with their mark in the corner.
      const groups = albumGroups(files.songs);
      const fine = [...groups].sort(([a], [b]) => !/Lossless/.test(albumLines.get(a) ?? "") - !/Lossless/.test(albumLines.get(b) ?? ""));
      const albumCards = fine.map(([name, list]) => {
        const art = list.find((s) => s.art)?.art;
        const fill = art ? img(art) : el("div", "plus", "♪");
        const c = vinylCard(`local:${name}`, fill, art, name, count(list.length), () => { localAlbum = name; libraryTab = "album"; show(); });
        // Its mark inside the cover, in the lower left corner, on glass; the numbers in its little window.
        const corner = albumLine(el("span", "sleeve-mark"), albumLines.get(name), false);
        c.querySelector(".sleeve").append(corner);
        return c;
      });
      readAlbumLines(groups, () => { if (route().name === "library" && libraryTab === "lists") show(page.scrollTop); });
      grid.append(loved, ...albumCards, ...lists.map((l) => listCard(l)), make, link, pc);
      page.append(grid);
      return;
    }
    if (libraryTab === "files") { filesTab(); return; }
    if (libraryTab === "album") { localAlbumTab(); return; }
    const songs = libraryTab === "likes" ? likes : heard.map((h) => h.song);
    if (!songs.length) {
      page.append(el("p", "note", libraryTab === "likes"
        ? "Aún no marcas canciones. Pulsa el corazón en la barra de abajo mientras suena una que te guste."
        : "Aquí aparecerá lo que escuches."));
      return;
    }
    const keys = el("div", "keys-row");
    page.append(keys);
    if (libraryTab === "likes") {
      const table = songTable(songs, { at: likesView });
      keys.append(pill("▶ Reproducir", () => play(table.shown(), 0), true), pill("Aleatorio", () => play(shuffle(table.shown()), 0)), automixKey(), queueKey(() => table.shown()));
      page.append(table.box);
      return;
    }
    keys.append(pill("▶ Reproducir", () => play(songs, 0), true), pill("Aleatorio", () => play(shuffle(songs), 0)), pill("Borrar historial", () => { heard = []; localStorage.removeItem("shiny.history"); show(); }));
    // Day by day, the latest first.
    let day = null, ol = null;
    heard.forEach((h, i) => {
      if (dayOf(h.at) !== day) {
        day = dayOf(h.at);
        const name = day === dayOf(Date.now()) ? "Hoy" : day === dayOf(Date.now() - 864e5) ? "Ayer" : new Date(h.at).toLocaleDateString("es", { weekday: "long", day: "numeric", month: "long" });
        ol = el("ol", "songs");
        page.append(el("h2", "day-name", name), ol);
      }
      const li = row(h.song, () => play(songs, i));
      li.querySelector(".dur").textContent = new Date(h.at).toLocaleTimeString("es", { hour: "numeric", minute: "2-digit" });
      ol.append(li);
    });
  }
  const likesView = {}, filesView = {};
  /** Your own files: the folders they come from, and every song in them with its true quality. */
  function filesTab() {
    const keys = el("div", "keys-row");
    const add = pill("+ Añadir carpeta", async () => {
      try { if (await invoke("local_add_folder")) { say("Carpeta añadida"); readFiles(false); } } catch (e) { say(String(e)); }
    }, !files.songs.length);
    const again = pill("Buscar de nuevo", async () => { say("Leyendo tus carpetas…"); await readFiles(true); say(count(files.songs.length)); });
    const songs = files.songs;
    if (songs.length) keys.append(pill("▶ Reproducir", () => play(table.shown(), 0), true), pill("Aleatorio", () => play(shuffle(table.shown()), 0)), automixKey(), queueKey(() => table.shown()));
    keys.append(add);
    if (files.dirs.length) keys.append(again);
    page.append(keys);
    if (files.dirs.length) {
      const box = el("div", "folders");
      box.append(...files.dirs.map((d) => {
        const chip = el("span", "folder"), name = el("span", null, d.split(/[\\/]/).filter(Boolean).pop() || d), x = el("button", null, "✕");
        name.title = d;
        x.title = "Quitar esta carpeta";
        x.addEventListener("click", () => confirmIt("¿Quitar la carpeta?", "Sus canciones dejan de salir en Shiny. Los archivos no se borran.", "Quitar", async () => { await invoke("local_remove_folder", { dir: d }); readFiles(false); }));
        chip.append(name, x);
        return chip;
      }));
      page.append(box);
    }
    if (!songs.length) {
      page.append(el("p", "note", files.dirs.length ? "No se encontraron canciones en esas carpetas." : "FLAC, WAV, ALAC, AIFF, MP3 y Ogg."));
      return;
    }
    page.append(localAlbums(songs));
    const table = songTable(songs, { at: filesView });
    page.append(table.box);
  }
  /** The albums in your folders, each with what its files hold under its name, as Shiny on the phone. */
  const albumLines = new Map();
  /** Your files grouped by their album tag: [name, songs], albums of two songs or more. */
  function albumGroups(songs) {
    const groups = new Map();
    for (const s of songs) if (s.album) (groups.get(s.album) || groups.set(s.album, []).get(s.album)).push(s);
    return [...groups].filter(([, list]) => list.length > 1).sort(([a], [b]) => a.localeCompare(b));
  }
  /** Reads what the files of the albums not yet read hold, then calls [done]. */
  function readAlbumLines(albums, done) {
    const missing = albums.filter(([name]) => !albumLines.has(name));
    if (!missing.length) return;
    invoke("local_album_quality", { albums: Object.fromEntries(missing.map(([n, l]) => [n, l.map((s) => s.id)])) })
      .then((got) => { for (const [name] of missing) albumLines.set(name, got[name] ?? ""); done(); })
      .catch(() => {});
  }
  /** An album's line, its mark first when its files are all lossless. */
  /** An album's mark under its name: Shiny's lossless mark and its word on glass. The numbers wait in its little window. */
  function albumLine(box, line, touchable = true) {
    box.replaceChildren();
    const parts = (line || "").split(/\s+·\s+/);
    const tier = parts.find((p) => /Lossless/.test(p));
    if (!tier) return box;
    const hi = tier.startsWith("Hi-Res");
    const pill = el("span", "chain lit album-pill");
    pill.innerHTML = window.ShinyQuality.wave(hi);
    pill.append(hi ? "Hi-Res Lossless" : "Lossless");
    // On a cover in the library it's only shown: a click there opens the album, never the little window by mistake.
    if (touchable) {
      pill.setAttribute("role", "button");
      pill.tabIndex = 0;
      pill.title = "Ver la calidad de sus archivos";
      const openIt = (e) => { e.stopPropagation(); e.preventDefault(); qualityWindow(hi, parts.filter((p) => p !== tier)); };
      pill.addEventListener("click", openIt);
      pill.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") openIt(e); });
    }
    box.append(pill);
    return box;
  }
  /** The little window of an album's quality: the mark, its word, its numbers and codec ("24-bit/96 kHz FLAC"). */
  function qualityWindow(hi, rest) {
    const nums = rest.find((p) => /kHz/.test(p))?.replace(/\s+/g, " ").replace(/-bit /, "-bit/");
    const codec = rest.find((p) => !/kHz/.test(p));
    const box = el("div", "quality-window");
    const mark = el("div", "quality-mark");
    mark.innerHTML = window.ShinyQuality.wave(hi);
    const keys = el("div", "quality-keys");
    const settings = el("button", null, "Ajustes de calidad"), ok = el("button", null, "OK");
    settings.addEventListener("click", () => { closeModal(); enter("settings"); });
    ok.addEventListener("click", closeModal);
    keys.append(settings, ok);
    box.append(mark, el("strong", null, hi ? "Hi-Res Lossless" : "Lossless"));
    const said = [nums, codec].filter(Boolean).join(" ");
    if (said) box.append(el("span", null, said));
    box.append(keys);
    $("modal").replaceChildren(box);
    $("modal").hidden = false;
  }
  let localAlbum = null;
  const albumView = {};
  /** One album of your files: its cover, its name, what its files hold, and its songs. */
  function localAlbumTab() {
    const list = albumGroups(files.songs).find(([n]) => n === localAlbum)?.[1];
    const back = pill("← Tus listas", () => { libraryTab = "lists"; show(); });
    if (!list) { page.append(back, el("p", "note", "Este álbum ya no está en tus carpetas.")); return; }
    const top = el("div", "local-album-head"), cover = el("img"), words = el("div");
    if (list[0].art) cover.src = list[0].art;
    const line = albumLine(el("p", "album-quality"), albumLines.get(localAlbum));
    words.append(el("h2", null, localAlbum), el("span", null, [list[0].artists, count(list.length)].join(" · ")), line);
    top.append(cover, words);
    const keys = el("div", "keys-row");
    keys.append(pill("▶ Reproducir", () => play(list, 0), true), pill("Aleatorio", () => play(shuffle(list), 0)), queueKey(() => list));
    page.append(back, top, keys, songTable(list, { at: albumView }).box);
    readAlbumLines([[localAlbum, list]], () => albumLine(line, albumLines.get(localAlbum)));
  }
  function localAlbums(songs) {
    const albums = albumGroups(songs);
    const box = el("div", "local-albums");
    if (!albums.length) return box;
    box.append(el("h3", "chain-head", "Álbumes"));
    const lines = [];
    for (const [name, list] of albums) {
      const card = el("button", "local-album");
      const img = el("img");
      if (list[0].art) img.src = list[0].art;
      const words = el("div");
      const q = albumLine(el("p", "album-quality"), albumLines.get(name));
      words.append(el("strong", null, name), el("span", null, list[0].artists), q);
      card.append(img, words);
      card.title = `Reproducir «${name}»`;
      card.addEventListener("click", () => play(list, 0));
      lines.push([name, list, q]);
      box.append(card);
    }
    readAlbumLines(albums, () => { for (const [name, , q] of lines) albumLine(q, albumLines.get(name)); });
    return box;
  }
  /** Puts these songs after what's already waiting. */
  const queueKey = (songs) => pill("Añadir a la fila", () => { const x = songs(); invoke("enqueue", { songs: x }); say(`${count(x.length)} a la fila`); });

  function importList() {
    modal("Importar una lista", (box) => {
      const form = el("form", "find-form"), input = el("input"), ok = el("button", null, "Importar"), words = el("p", "aside", "Enlace de una lista pública de YouTube o Spotify.");
      input.placeholder = "https://…";
      ok.type = "submit";
      form.append(input, ok);
      box.append(form, words);
      form.addEventListener("submit", async (e) => {
        e.preventDefault();
        if (!input.value.trim() || ok.disabled) return;
        ok.disabled = true;
        words.textContent = "Abriendo la lista…";
        const said = new window.__TAURI__.core.Channel();
        said.onmessage = ([title, done, all]) => { words.textContent = all ? `${title}: ${done} de ${all}…` : `${title}: ${count(done)}…`; };
        try {
          const got = await invoke("import_link", { link: input.value, said });
          const l = { id: String(Date.now()), title: got.title, songs: got.songs, made: Date.now() };
          lists.unshift(l);
          keepLists();
          say(`«${l.title}» importada: ${count(l.songs.length)}`);
          if (route().name === "library") show();
          if (box.isConnected) closeModal();
          if (got.missing.length) modal(`${count(got.missing.length)} sin encontrar`, (b) => { const ul = el("ul", "lost"); ul.append(...got.missing.map((m) => el("li", null, m))); b.append(el("p", "aside", `El resto ya está en «${l.title}».`), ul); });
        } catch (err) { words.textContent = String(err); ok.disabled = false; }
      });
      setTimeout(() => input.focus(), 0);
    });
  }

  async function load(id, still) {
    if (pages.has(id)) return pages.get(id);
    const wait = waiting();
    page.append(wait);
    try {
      const p = await invoke("open_page", { id });
      pages.set(id, p);
      if (still()) wait.remove();
      return p;
    } catch (err) {
      if (still()) wait.replaceWith(failed(String(err), () => show()));
      return null;
    }
  }

  async function artistPage(id, still) {
    const p = await load(id, still);
    if (!p || !still()) return;
    const b = window.ShinyArt.banner({ title: p.title, detail: p.subtitle, kind: "Artista" });
    b.show(window.shiny.faceOf(p.title) ?? p.art);
    window.ShinyArt.artistArt(id, p).then((a) => { if (!still()) return; b.art(a, true); if (!a?.film && !a?.own) b.clip(p); });
    const top = p.shelves.find((s) => s.list);
    const topSongs = top ? top.items.filter((i) => i.song).map((i) => i.song) : [];
    const keys = el("div", "keys-row under-banner");
    if (topSongs.length) keys.append(pill("▶ Reproducir", () => play(topSongs, 0), true), pill("Aleatorio", () => play(shuffle(topSongs), 0)), pill("Radio", async () => {
      const like = (await invoke("radio", { id: topSongs[0].id }).catch(() => [])).map((i) => i.song).filter(Boolean);
      if (like.length) { play(like, 0); say(`Radio de ${p.title}`); } else say("No se pudo abrir la radio");
    }));
    page.append(b.box, keys);
    if (p.detail) {
      const about = el("p", "about", p.detail.replace(/[\u200b]/g, "").trim());
      about.title = "Pulsa para leer todo";
      about.addEventListener("click", () => about.classList.toggle("open"));
      page.append(about);
    }
    page.append(...p.shelves.map(shelf));
  }

  async function collectionPage(id, still) {
    const p = await load(id, still);
    if (!p || !still()) return;
    const album = p.kind === "album";
    const h = el("header", "collection");
    const words = el("div");
    words.append(el("span", "kind", album ? "Álbum" : "Lista de reproducción"), el("h1", null, p.title));
    const by = el(p.by ? "button" : "p", `by${p.by ? " link" : ""}`, p.subtitle);
    if (p.by) by.addEventListener("click", () => open("artist", p.by));
    words.append(by, el("p", "aside", p.detail));
    const keys = el("div", "keys-row");
    if (p.songs.length) {
      keys.append(pill("▶ Reproducir", () => play(p.songs, 0), true), pill("Aleatorio", () => play(shuffle(p.songs), 0)), automixKey(), queueKey(() => p.songs));
      keys.append(pill("Guardar en Biblioteca", () => { lists.unshift({ id: String(Date.now()), title: p.title, songs: [...p.songs], made: Date.now() }); keepLists(); say("Guardada en tu Biblioteca"); }));
    }
    words.append(keys);
    const cover = el("div", "cover moving");
    cover.append(img(p.art));
    h.append(cover, words);
    const ol = songList(p.songs, { numbered: album });
    page.append(h, ol, ...p.shelves.map(shelf));
    if (album) window.ShinyArt.moving(() => invoke("album_film", { id, title: p.title, artist: p.songs[0]?.artists || p.subtitle }), cover, still, p.songs);
    // A long playlist comes a hundred songs at a time.
    while (p.next && p.songs.length < 2000 && still()) {
      let more;
      try { more = await invoke("more_songs", { next: p.next }); } catch { return; }
      const from = p.songs.length;
      p.next = more[0].length ? more[1] : null;
      p.songs.push(...more[0]);
      if (still()) { ol.append(...more[0].map((x, i) => row(x, () => play(p.songs, from + i)))); window.shiny.mark(); }
    }
  }

  // --- Floating pieces: a song's menu, a question, a few words at the foot -------------------

  let toastTimer = 0;
  function say(words) {
    const t = $("toast");
    t.textContent = words;
    t.hidden = false;
    t.classList.remove("in"); void t.offsetWidth; t.classList.add("in");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { t.hidden = true; }, 2600);
  }

  function closeMenu() { $("menu").hidden = true; }
  addEventListener("pointerdown", (e) => { if (!$("menu").hidden && !$("menu").contains(e.target)) closeMenu(); }, true);
  addEventListener("keydown", (e) => { if (e.key === "Escape") { closeMenu(); closeModal(); } });
  addEventListener("blur", closeMenu);

  function menuLine(label, act, cls = "") {
    const b = el("button", `line ${cls}`, label);
    b.addEventListener("click", () => { closeMenu(); act(); });
    return b;
  }

  async function artistOf(song) {
    if (song.artist_id) return song.artist_id;
    const name = (song.artists || "").split(/,| y | & /)[0].trim();
    if (!name) return null;
    const found = await invoke("find", { query: name, kind: "artist" }).catch(() => []);
    return found[0]?.id ?? null;
  }

  /** A song's menu, where it was asked for. [extra]: lines for where it stands (a list, the queue). */
  function menu(song, e, extra = []) {
    const lines = [
      menuLine("Reproducir a continuación", () => { invoke("play_next", { song }); say("Sonará después de esta"); }),
      menuLine("Añadir a la fila", () => { invoke("enqueue", { songs: [song] }); say("Añadida a la fila"); }),
      menuLine(liked(song.id) ? "Quitar de Me gusta" : "Me gusta", () => { like(song); say(liked(song.id) ? "Añadida a Me gusta" : "Quitada de Me gusta"); }),
      menuLine("Añadir a una lista…", () => pickList(song)),
      menuLine(`Ir a ${(song.artists || "el artista").split(/,| y | & /)[0]}`, async () => {
        const id = await artistOf(song);
        if (id) { if (!$("desk").hidden) return; open("artist", id); } else say("No encontré la página del artista");
      }),
    ];
    if (song.album_id) lines.push(menuLine("Ir al álbum", () => open("collection", song.album_id)));
    for (const x of extra || []) lines.push(menuLine(x.label, x.act, x.soft ? "" : "warn"));
    const name = el("div", "menu-head");
    name.append(img(song.art), el("div", null));
    name.lastChild.append(el("strong", null, song.title), el("span", null, song.artists));
    popup(e, name, ...lines);
  }
  /** The floating menu, by the pointer or by the key that asked for it. */
  function popup(e, ...lines) {
    const m = $("menu");
    m.replaceChildren(...lines);
    m.hidden = false;
    const w = m.offsetWidth, h = m.offsetHeight;
    // From the keyboard there's no pointer: the menu opens by the key itself.
    let x = e.clientX, y = e.clientY;
    if (!x && !y && e.target?.getBoundingClientRect) { const r = e.target.getBoundingClientRect(); x = r.right - w; y = r.bottom + 4; }
    m.style.left = `${Math.max(10, Math.min(x, innerWidth - w - 10))}px`;
    m.style.top = `${Math.max(10, Math.min(y, innerHeight - h - 10))}px`;
  }
  window.shiny.menu = menu;
  window.shiny.modal = (title, build) => modal(title, build);
  window.shiny.closeModal = () => closeModal();

  function closeModal() { $("modal").hidden = true; }
  /** A little window over the page; [body] gets its parts. */
  function modal(title, build) {
    const box = el("div", "modal-box");
    box.append(el("h2", null, title));
    build(box);
    $("modal").replaceChildren(box);
    $("modal").hidden = false;
  }
  $("modal").addEventListener("pointerdown", (e) => { if (e.target === $("modal")) closeModal(); });

  function ask(title, value, done) {
    modal(title, (box) => {
      const form = el("form", "find-form");
      const input = el("input");
      input.value = value;
      input.placeholder = "Nombre de la lista";
      const ok = el("button", null, "Guardar");
      ok.type = "submit";
      form.append(input, ok);
      form.addEventListener("submit", (e) => { e.preventDefault(); const v = input.value.trim(); if (v) { closeModal(); done(v); } });
      box.append(form);
      setTimeout(() => { input.focus(); input.select(); }, 0);
    });
  }
  function confirmIt(title, words, yes, act) {
    modal(title, (box) => {
      box.append(el("p", "aside", words));
      const keys = el("div", "keys-row");
      keys.append(pill(yes, () => { closeModal(); act(); }, true), pill("Cancelar", closeModal));
      box.append(keys);
    });
  }

  // --- Your own lists ----------------------------------------------------------------------------

  function newList(first) {
    ask("Nueva lista", "", (title) => {
      const l = { id: String(Date.now()), title, songs: first ? [first] : [], made: Date.now() };
      lists.unshift(l);
      keepLists();
      say(first ? `Añadida a ${title}` : `Lista «${title}» creada`);
      if (route().name === "library") show();
    });
  }
  function addTo(l, song) {
    if (l.songs.some((s) => s.id === song.id)) { say(`Ya estaba en ${l.title}`); return; }
    l.songs.push(song);
    keepLists();
    say(`Añadida a ${l.title}`);
  }
  function pickList(song) {
    modal("Añadir a una lista", (box) => {
      const make = el("button", "line", "+ Nueva lista");
      make.addEventListener("click", () => { closeModal(); newList(song); });
      box.append(make, ...lists.map((l) => {
        const b = el("button", "line", `${l.title} · ${l.songs.length}`);
        b.addEventListener("click", () => { closeModal(); addTo(l, song); });
        return b;
      }));
    });
  }
  // A list's own photo stays on this computer: which lists have one, and when it was put there.
  const photos = (() => { try { return JSON.parse(localStorage.getItem("shiny.photos")) || {}; } catch { return {}; } })();
  const photoUrl = (id) => photos[id] ? `http://media.localhost/photo/${id}?v=${photos[id]}` : null;
  const keepPhotos = () => localStorage.setItem("shiny.photos", JSON.stringify(photos));
  function pickPhoto(l) {
    const input = el("input");
    input.type = "file";
    input.accept = "image/*";
    input.addEventListener("change", async () => {
      const file = input.files[0];
      if (!file) return;
      try {
        // Kept no larger than it's ever shown.
        const pic = await createImageBitmap(file), k = Math.min(1, 1800 / Math.max(pic.width, pic.height));
        const c = document.createElement("canvas");
        c.width = Math.max(1, Math.round(pic.width * k)); c.height = Math.max(1, Math.round(pic.height * k));
        c.getContext("2d").drawImage(pic, 0, 0, c.width, c.height);
        await invoke("list_photo", { id: l.id, jpeg: c.toDataURL("image/jpeg", 0.9).split(",")[1] });
        photos[l.id] = Date.now();
        keepPhotos();
        show();
      } catch { say("No se pudo usar esa foto"); }
    });
    input.click();
  }
  async function dropPhoto(id) {
    if (!photos[id]) return;
    delete photos[id];
    keepPhotos();
    await invoke("list_photo", { id, jpeg: null }).catch(() => {});
  }
  function mosaic(l) {
    const box = el("div", "mosaic");
    if (photoUrl(l.id)) { box.append(img(photoUrl(l.id))); return box; }
    const arts = [...new Set(l.songs.map((s) => s.art).filter(Boolean))].slice(0, 4);
    if (arts.length < 4) box.append(img(arts[0]));
    else box.append(...arts.map((a) => img(a)));
    box.classList.toggle("four", arts.length >= 4);
    return box;
  }
  // A list as a record in its sleeve, as on the phone: the sleeve its mosaic, the record peeking out to the right
  // with the first cover on its label. Opened, the record slides further out and turns; back on the list, it slides
  // home again.
  let leftFrom = null;
  function vinylCard(key, sleeveFill, label, title, detail, onOpen) {
    const c = el("button", "card vinyl");
    const art = el("div", "vinyl-art"), disc = el("div", "disc"), turn = el("div", "disc-turn"), sleeve = el("div", "sleeve");
    const face = el("div", "disc-label");
    if (label) face.append(img(label));
    turn.append(face, el("i", "disc-hole"));
    disc.append(turn);
    sleeve.append(sleeveFill);
    art.append(disc, sleeve);
    c.append(art, el("strong", null, title), el("span", null, detail));
    if (leftFrom === key) { c.classList.add("home"); leftFrom = null; }
    c.addEventListener("click", () => {
      if (c.classList.contains("opening")) return;
      if (matchMedia("(prefers-reduced-motion: reduce)").matches) { onOpen(); return; }
      c.classList.remove("home");
      c.classList.add("opening");
      leftFrom = key;
      setTimeout(onOpen, 300);
    });
    return c;
  }
  function listCard(l) {
    const first = photoUrl(l.id) ?? l.songs.map((s) => s.art).find(Boolean);
    return vinylCard(`list:${l.id}`, mosaic(l), first, l.title, count(l.songs.length), () => open("list", l.id));
  }
  /** Another recording of the song at [i] in [l], chosen from what the catalogue has. */
  function changeVersion(l, i) {
    const old = l.songs[i];
    modal("Cambiar versión", (box) => {
      const form = el("form", "find-form"), input = el("input"), out = el("ol", "songs versions");
      input.value = `${old.title} ${window.ShinyArt.artistsOf(old)[0] ?? ""}`;
      form.append(input, Object.assign(el("button", null, "Buscar"), { type: "submit" }));
      const run = async () => {
        out.replaceChildren(waiting("Buscando…"));
        const query = input.value.trim();
        const got = await Promise.allSettled([invoke("search", { query }), invoke("search_videos", { query })]);
        const seen = new Set([old.id]);
        const found = got.flatMap((g) => g.value ?? []).filter((x) => !seen.has(x.id) && seen.add(x.id)).slice(0, 24);
        out.replaceChildren(...(found.length ? found.map((x) => row(x, () => {
          if (l.songs[i]?.id !== old.id) return;
          l.songs[i] = x;
          keepLists();
          closeModal();
          show(page.scrollTop);
          say(`Ahora suena «${x.title}» en su lugar`);
        })) : [el("p", "note", "No encontré otras versiones.")]));
      };
      form.addEventListener("submit", (e) => { e.preventDefault(); run(); });
      box.append(form, out);
      run();
    });
  }

  function listPage(id, still) {
    const l = lists.find((x) => x.id === id);
    if (!l) { page.append(el("p", "note", "Esta lista ya no existe.")); return; }
    const art = window.ShinyArt, at = route();
    const detail = ["Tu lista", count(l.songs.length), runs(l.songs)].filter(Boolean).join("  ·  ");
    const keys = el("div", "keys-row");
    const redraw = () => show(page.scrollTop);
    const table = l.songs.length ? songTable(l.songs, {
      at,
      move: keepLists,
      extra: (s, i) => [
        ...(i > 0 ? [{ label: "Mover al principio", soft: true, act: () => { l.songs.unshift(...l.songs.splice(i, 1)); keepLists(); redraw(); } }] : []),
        ...(i < l.songs.length - 1 ? [{ label: "Mover al final", soft: true, act: () => { l.songs.push(...l.songs.splice(i, 1)); keepLists(); redraw(); } }] : []),
        { label: "Cambiar versión…", soft: true, act: () => changeVersion(l, i) },
        { label: "Quitar de esta lista", act: () => { l.songs.splice(i, 1); keepLists(); redraw(); } },
      ],
      between: localStorage.getItem("shiny.showMix") === "0" ? null : (s, next) => {
        // Between two songs: the way from one into the other, opened in the editor.
        const join = el("li", "join");
        const made = window.shiny.transitions.get(s.id, next.id);
        const isOpen = window.shiny.mixOpen?.a === s.id && window.shiny.mixOpen?.b === next.id;
        const b = el("button", `join-key${made ? " made" : ""}${isOpen ? " open" : ""}`, made ? "✎ Personalizada" : "✦ Auto");
        b.title = `Editar la transición de «${s.title}» a «${next.title}»`;
        b.addEventListener("click", () => window.shiny.openMix(s, next, () => { if (route().name === "list") redraw(); }));
        join.append(b);
        return join;
      },
    }) : null;
    if (table) {
      const mix = localStorage.getItem("shiny.showMix") !== "0";
      const mixKey = pill("Transiciones", () => { localStorage.setItem("shiny.showMix", mix ? "0" : "1"); redraw(); }, mix);
      mixKey.title = "Muestra u oculta la transición entre cada canción y la siguiente";
      keys.append(pill("▶ Reproducir", () => play(table.shown(), 0), true), pill("Aleatorio", () => play(shuffle(table.shown()), 0)), automixKey(), mixKey);
    }
    const more = pill("⋯", (e) => popup(e, ...[
      l.songs.length && ["Añadir a la fila", () => { invoke("enqueue", { songs: l.songs }); say(`${count(l.songs.length)} a la fila`); }],
      l.local && phone?.paired && ["Enviar al teléfono", () => { l.local = false; keepLists(); redraw(); say("Aparecerá en tu teléfono en la próxima sincronización"); }],
      ["Renombrar", () => ask("Renombrar lista", l.title, (t) => { l.title = t; keepLists(); redraw(); })],
      [photos[id] ? "Cambiar foto…" : "Poner una foto…", () => pickPhoto(l)],
      photos[id] && ["Quitar foto", async () => { await dropPhoto(id); redraw(); }],
      ["Borrar lista", () => confirmIt("¿Borrar la lista?", `«${l.title}» y sus ${count(l.songs.length)} se quitan de tu biblioteca. Las canciones siguen en YouTube Music.`, "Borrar", () => {
        lists = lists.filter((x) => x !== l); keepLists(); dropPhoto(id); back(); say("Lista borrada");
      }), "warn"],
    ].filter(Boolean).map(([label, act, cls]) => menuLine(label, act, cls))));
    more.title = "Más opciones de la lista";
    keys.append(more);

    // Its own photo first; else the artist it's named for; else its covers.
    const who = photos[id] ? null : art.named(l.title, l.songs);
    if (photos[id] || who) {
      const b = art.banner({ title: l.title, detail, mono: !!who });
      if (who) nameHead(b, who, l, still); else b.show(photoUrl(id));
      keys.classList.add("under-banner");
      page.append(b.box, keys);
    } else {
      const h = el("header", "collection"), words = el("div"), cover = mosaic(l);
      cover.classList.add("cover");
      words.append(el("h1", null, l.title), el("p", "aside", detail), keys);
      h.append(cover, words);
      page.append(h);
    }
    if (!table) { page.append(el("p", "note", "Vacía por ahora. En cualquier canción, pulsa ⋯ y «Añadir a una lista…».")); return; }
    page.append(table.box, goWell(l, still));
  }

  /** Fills a playlist's head with the artist it's named for. */
  async function nameHead(b, who, l, still) {
    const art = window.ShinyArt, key = art.plain(who.name);
    let known = {};
    try { known = JSON.parse(localStorage.getItem("shiny.named")) || {}; } catch { /* none yet */ }
    let id = who.id ?? known[key];
    if (!id) {
      const found = await invoke("find", { query: who.name, kind: "artist" }).catch(() => []);
      id = found.find((x) => art.plain(x.title) === key)?.id;
      if (id) localStorage.setItem("shiny.named", JSON.stringify({ ...known, [key]: id }));
    }
    let p = id && pages.get(id);
    if (id && !p) { p = await invoke("open_page", { id }).catch(() => null); if (p) pages.set(id, p); }
    if (!still()) return;
    if (!p) { b.show(l.songs.find((s) => s.art)?.art); return; }
    b.show(p.art);
    const own = l.songs.filter((s) => art.artistsOf(s).some((a) => art.plain(a) === key)).map((s) => s.title);
    const a = await art.artistArt(id, p, own);
    if (!still()) return;
    b.art(a, false);
    if (!a?.film) b.clip(p);
  }

  // --- Songs that go well with a list: of its own kind, and measured in a key and at a tempo that fit -----

  /** How two keys go together on the Camelot wheel: 0 the same, 1 neighbours, null not at all. */
  function keyGap(a, b) {
    const x = /^(\d+)([AB])$/.exec(a || ""), y = /^(\d+)([AB])$/.exec(b || "");
    if (!x || !y) return null;
    if (a === b) return 0;
    if (x[1] === y[1]) return 1;
    const step = (x[1] - y[1] + 12) % 12;
    return x[2] === y[2] && (step === 1 || step === 11) ? 1 : null;
  }
  /** How far apart two tempi are, half and double being the same beat. */
  const tempoGap = (a, b) => a && b ? Math.min(...[b / a, 2 * b / a, b / (2 * a)].map((r) => Math.abs(r - 1))) : 1;

  const wellFound = new Map();
  function goWell(l, still) {
    const box = el("section", "sec go-well"), out = el("ol", "songs"), words = el("p", "aside"), key = pill("Buscar", run);
    const st = wellFound.get(l.id) ?? { found: [], heard: new Set() };
    wellFound.set(l.id, st);
    box.append(sectionHead("Mezclan bien", null, key), words, out);
    key.title = "Busca canciones parecidas y mide cada una, descargándola una vez";
    function draw() {
      out.replaceChildren(...st.found.filter((f) => !l.songs.some((s) => s.id === f.song.id)).map((f) => {
        const li = row(f.song, () => play([f.song], 0));
        li.querySelector(".by").textContent = `${f.song.artists} · va con «${f.to.title}»: ${f.key ? "tono vecino" : "mismo tono"}, ${f.tempo < 0.01 ? "mismo tempo" : "tempo parecido"}`;
        const add = pill("Añadir", (e) => { e.stopPropagation(); addTo(l, f.song); show(page.scrollTop); });
        li.querySelector(".dur").replaceWith(add);
        return li;
      }));
      if (!st.busy) { words.textContent = st.note ?? ""; key.textContent = st.heard.size ? "Buscar más" : "Buscar"; }
    }
    const measure = async (id) => {
      if (!measures.has(id)) measures.set(id, await invoke("measure", { id }));
      return measures.get(id);
    };
    async function run() {
      if (st.busy) return;
      st.busy = true;
      st.note = null;
      key.textContent = "Buscando…";
      words.textContent = "Escuchando tu lista…";
      const mine = [];
      for (const song of shuffle(l.songs).slice(0, 8)) {
        if (!still()) break;
        try { const m = await measure(song.id); if (m.bpm && m.key) mine.push({ song, m }); } catch { /* the next one */ }
      }
      const have = new Set([...l.songs.map((s) => s.id), ...st.heard]), pool = [];
      for (const { song } of mine) {
        if (!still()) break;
        const near = await invoke("radio", { id: song.id }).catch(() => []);
        let n = 0;
        for (const x of near) if (x.song && !have.has(x.song.id) && n < 6) { have.add(x.song.id); pool.push(x.song); n++; }
      }
      const before = st.found.length;
      for (const [i, song] of pool.entries()) {
        if (!still() || st.found.length >= before + 8) break;
        words.textContent = `Midiendo ${i + 1} de ${pool.length}: ${song.title}`;
        st.heard.add(song.id);
        const m = await measure(song.id).catch(() => null);
        const best = m && mine.map((x) => ({ song, to: x.song, key: keyGap(m.key, x.m.key), tempo: tempoGap(m.bpm, x.m.bpm) }))
          .filter((x) => x.key != null && x.tempo <= 0.06).sort((a, b) => a.key - b.key || a.tempo - b.tempo)[0];
        if (best) { st.found.push(best); st.found.sort((a, b) => a.key - b.key || a.tempo - b.tempo); draw(); }
      }
      st.busy = false;
      st.note = !mine.length ? "No pude medir ninguna canción de la lista." : st.found.length === before ? "Ninguna de las que escuché va en tono y tempo con tu lista. Puedes buscar más." : null;
      if (still()) draw();
    }
    draw();
    return box;
  }

  async function mixPage(id, still) {
    const l = lists.find((x) => x.id === id.list);
    const a = l?.songs[id.at], b = l?.songs[id.at + 1];
    if (!a || !b) { page.append(el("p", "note", "Estas canciones ya no están juntas en la lista.")); return; }
    leave = await window.shiny.mixEditor(page, a, b, still) || null;
  }

  // --- Perfil: what the plays add up to, worked out as the phone's Profile does it ---------------

  const dayOf = (t) => { const d = new Date(t); return `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`; };
  // As the phone names them, in the same order and by the same words.
  const TYPES = [
    ["Cine y bandas sonoras", /\bfrom\s+["“'‘(]|\bO\.?S\.?T\.?\b|soundtrack/i],
    ["Remixes", /\bremix(ed)?\b|\bmashup\b|\bedit\b/i],
    ["Slowed y lo-fi", /\bslowed\b|\breverb\b|\blo-?fi\b|\bsped up\b/i],
    ["En vivo", /[([\-–]\s*live\b|\blive at\b|\blive from\b/i],
    ["Acústico", /\bacoustic\b|\bunplugged\b/i],
    ["Covers", /\bcover\b/i],
    ["Instrumental", /\binstrumental\b|\bkaraoke\b/i],
  ];
  const DAY_NAMES = ["lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo"];
  const MONTHS = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];
  const namesOf = (p) => p.names?.length ? p.names : (p.artists || "").split(", ").map((n) => n.trim()).filter(Boolean);
  const pct = (f) => Math.max(0, Math.min(100, Math.floor(f * 100)));
  const hourName = (h) => h === 0 ? "medianoche" : h === 12 ? "mediodía" : h < 12 ? `${h} a.m.` : `${h - 12} p.m.`;
  const clockOf = (ms) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, "0")}`;
  const genres = new Map();

  function profileStats(all) {
    const plays = [...all].sort((a, b) => a.at - b.at);
    const total = plays.length;
    const share = (n, of = total) => of ? n / of : 0;
    const now = new Date();
    const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
    const byTrack = new Map();
    const tallies = new Map();
    const days = new Map(), daysMinutes = new Map();
    const hours = new Array(24).fill(0), weekdays = new Array(7).fill(0);
    const kinds = new Map();
    let ms = 0, afterDark = 0, morning = 0, collabs = 0, explicit = 0, lengthed = 0;
    for (const p of plays) {
      const length = p.ms || 0;
      ms += length;
      if (length > 0) lengthed++;
      const at = new Date(p.at), day = dayOf(p.at), h = at.getHours();
      days.set(day, (days.get(day) ?? 0) + 1);
      daysMinutes.set(day, (daysMinutes.get(day) ?? 0) + Math.floor(length / 60000));
      hours[h]++;
      weekdays[(at.getDay() + 6) % 7]++;
      if (h >= 21 || h < 5) afterDark++;
      if (h >= 5 && h <= 10) morning++;
      const names = namesOf(p);
      if (names.length > 1) collabs++;
      if (p.explicit) explicit++;
      const k = (TYPES.find(([, r]) => r.test(p.title || "")) ?? ["Originales de estudio"])[0];
      kinds.set(k, (kinds.get(k) ?? 0) + 1);
      const t = byTrack.get(p.id) ?? { first: p.at, last: p.at, plays: 0, song: null };
      t.plays++; t.last = p.at;
      t.song = { id: p.id, title: p.title, artists: p.artists, art: p.art, artist_id: p.artist_id, duration_ms: p.ms || null, explicit: !!p.explicit };
      byTrack.set(p.id, t);
      const seen = new Set();
      names.forEach((n, i) => {
        const key = n.toLowerCase();
        if (seen.has(key)) return;
        seen.add(key);
        const a = tallies.get(key) ?? { name: n, id: null, plays: 0, ms: 0, art: p.art };
        if (!a.id && i === 0 && p.artist_id) a.id = p.artist_id;
        a.plays++; a.ms += length; a.art = p.art;
        tallies.set(key, a);
      });
    }
    const songs = [...byTrack.values()].sort((a, b) => b.plays - a.plays || b.last - a.last);
    const artists = [...tallies.values()].sort((a, b) => b.plays - a.plays || b.ms - a.ms);
    const top3 = new Set(artists.slice(0, 3).map((a) => a.name.toLowerCase()));
    const byTop3 = plays.filter((p) => namesOf(p).some((n) => top3.has(n.toLowerCase()))).length;
    const monthAgo = new Date(today); monthAgo.setDate(monthAgo.getDate() - 29);
    const freshSongs = songs.filter((s) => s.first >= +monthAgo).length;
    const monthPlays = plays.filter((p) => p.at >= +monthAgo).length;
    const last30 = (m) => Array.from({ length: 30 }, (_, i) => { const d = new Date(today); d.setDate(d.getDate() - (29 - i)); return m.get(dayOf(d)) ?? 0; });
    let streak = 0;
    const cur = new Date(today);
    if (!days.has(dayOf(cur))) cur.setDate(cur.getDate() - 1);
    while (days.has(dayOf(cur))) { streak++; cur.setDate(cur.getDate() - 1); }
    let best = 0, run = 0, prev = null;
    const dayList = [...new Set(plays.map((p) => { const d = new Date(p.at); return +new Date(d.getFullYear(), d.getMonth(), d.getDate()); }))].sort((a, b) => a - b);
    for (const d of dayList) {
      const next = prev == null ? null : new Date(prev); if (next) next.setDate(next.getDate() + 1);
      run = next && +next === d ? run + 1 : 1;
      best = Math.max(best, run);
      prev = d;
    }
    const repeatShare = share(total - songs.length);
    const topThreeShare = share(byTop3);
    const afterDarkShare = share(afterDark);
    const personas = [];
    if (afterDarkShare >= 0.4) personas.push("Ave nocturna");
    if (share(morning) >= 0.4) personas.push("Madrugador");
    if (topThreeShare >= 0.6 && artists.length > 3) personas.push("El fiel");
    if (repeatShare >= 0.5) personas.push("En bucle");
    if (total >= 5 && share(artists.length) >= 0.6) personas.push("El explorador");
    if (best >= 7) personas.push("Todos los días");
    personas.push("El oyente");
    const most = (of) => { const m = new Map(); for (const p of of) { const x = m.get(p.id) ?? { plays: 0, song: byTrack.get(p.id).song }; x.plays++; m.set(p.id, x); } return [...m.values()].sort((a, b) => b.plays - a.plays)[0]; };
    const times = (n) => n === 1 ? "Una vez" : `${n} reproducciones`;
    const prompts = [];
    const week = most(plays.filter((p) => p.at >= Date.now() - 7 * 86400000));
    if (week) prompts.push(["No paro de escucharla esta semana", week.song, times(week.plays)]);
    const late = most(plays.filter((p) => new Date(p.at).getHours() <= 4));
    if (late) prompts.push(["Mi canción de las 2 a.m.", late.song, times(late.plays)]);
    if (songs[0]) prompts.push(["A la que siempre vuelvo", songs[0].song, times(songs[0].plays)]);
    if (plays[0]) { const d = new Date(plays[0].at); prompts.push(["Donde empezó todo", byTrack.get(plays[0].id).song, `${d.getDate()} de ${MONTHS[d.getMonth()]}`]); }
    const seenSongs = new Set();
    const peak = (v) => { const m = Math.max(...v); return m > 0 ? v.indexOf(m) : null; };
    const since = plays[0] ? new Date(plays[0].at) : null;
    return {
      total, ms, songs, artists, repeatShare, comebacks: songs.filter((s) => s.plays > 1).length, topThreeShare, afterDarkShare, afterDark,
      freshShare: share(freshSongs, monthPlays), freshSongs, playsByDay: last30(days), minutesByDay: last30(daysMinutes), hours, weekdays,
      streak, best, activeDays: days.size, since: since && `${MONTHS[since.getMonth()]} de ${since.getFullYear()}`,
      kinds: [...kinds].sort((a, b) => b[1] - a[1]), collabShare: share(collabs), explicitShare: share(explicit), averageMs: lengthed ? ms / lengthed : 0,
      prompts: prompts.filter(([, s]) => !seenSongs.has(s.id) && seenSongs.add(s.id)), persona: personas[0], second: personas[1] !== "El oyente" ? personas[1] : null,
      peakHour: peak(hours), peakDay: peak(weekdays),
    };
  }

  /** A small drawing under a figure: bars, a line, the leaders lit, or a strip of days. */
  function sketch(kind, values, marked = 0) {
    const box = el("div", `sketch ${kind}`);
    const top = Math.max(1, ...values.map(Number));
    if (kind === "trend") {
      const w = 300, h = 44, step = w / Math.max(1, values.length - 1);
      const pts = values.map((v, i) => `${(i * step).toFixed(1)},${(h - (v / top) * (h - 4) - 2).toFixed(1)}`).join(" ");
      box.innerHTML = `<svg viewBox="0 0 ${w} ${h}" preserveAspectRatio="none"><polyline points="${pts}" fill="none" stroke="currentColor" stroke-width="2" vector-effect="non-scaling-stroke" stroke-linejoin="round"/></svg>`;
    } else values.forEach((v, i) => {
      const b = el("i");
      if (kind === "strip") { if (v) b.className = "on"; }
      else { b.style.height = `${Math.max(6, (v / top) * 100)}%`; if (kind === "dist" ? i < marked : v === top && v > 0) b.className = "on"; }
      box.append(b);
    });
    return box;
  }

  function profilePage() {
    askPhonePlays();
    const all = everyPlay();
    if (!all.length) {
      page.append(head("Perfil"));
      const n = el("div", "notice");
      n.append(el("strong", null, "Aún no has escuchado nada"));
      page.append(n);
      return;
    }
    const s = profileStats(all);
    page.append(head("Perfil", [s.persona, s.second].filter(Boolean).join(" · ") + (s.since ? ` — escuchando desde ${s.since}` : "")));

    // Lo más escuchado.
    const top = el("section", "shelf");
    top.append(el("h2", null, "Lo más escuchado"));
    const lane = el("div", "lane");
    lane.append(...s.artists.slice(0, 10).map((a) => card({ kind: "artist", title: a.name, subtitle: `${a.plays} ${a.plays === 1 ? "vez" : "veces"}`, art: a.art }, async () => {
      const id = a.id ?? await artistOf({ artists: a.name });
      if (id) open("artist", id);
    })));
    top.append(lane);
    page.append(top);

    // Cuánto suma.
    const minutes = Math.floor(s.ms / 60000), small = minutes < 60, hrs = minutes / 60;
    const sums = el("section", "shelf"), stats = el("div", "stats");
    const stat = (label, big, detail, context, drawing) => {
      const b = el("div", "stat");
      b.title = context;
      b.append(el("span", "stat-label", label), el("strong", null, big), el("em", null, detail), drawing);
      return b;
    };
    stats.append(
      stat(small ? "Minutos" : "Horas", small ? String(minutes) : hrs < 10 ? hrs.toFixed(1) : String(Math.floor(hrs)), "de música escuchada", "Contado según la duración de cada canción que escuchaste", sketch("trend", s.minutesByDay)),
      stat("Reproducciones", String(s.total), `${s.songs.length} ${s.songs.length === 1 ? "canción distinta" : "canciones distintas"}`, "Cada barra es uno de los últimos treinta días", sketch("bars", s.playsByDay)),
      stat("Artistas", String(s.artists.length), s.artists[0] ? `Lidera ${s.artists[0].name}` : "Aún sin nombre", "Las barras iluminadas son los tres que más escuchas", sketch("dist", s.artists.slice(0, 18).map((a) => a.plays), 3)),
      stat("Racha", `${s.streak} ${s.streak === 1 ? "día" : "días"}`, `récord: ${s.best} · ${s.activeDays} ${s.activeDays === 1 ? "día" : "días"} en total`, `Escuchaste algo ${s.activeDays} ${s.activeDays === 1 ? "día" : "días"} en total`, sketch("strip", s.playsByDay.map((n) => n > 0))),
    );
    sums.append(el("h2", null, "Cuánto suma"), stats);
    page.append(sums);

    // Cómo escuchas.
    const how = el("section", "shelf"), rings = el("div", "rings");
    const ring = (label, n, detail, about) => {
      const r = el("div", "ring");
      r.title = about;
      const c = 2 * Math.PI * 42;
      r.innerHTML = `<svg viewBox="0 0 100 100"><circle cx="50" cy="50" r="42" class="track"/><circle cx="50" cy="50" r="42" class="fill" stroke-dasharray="${(c * n / 100).toFixed(1)} ${c.toFixed(1)}" transform="rotate(-90 50 50)"/></svg>`;
      const t = el("b", null, `${n}%`);
      r.append(t, el("span", null, label), el("em", null, detail), el("small", null, about));
      return r;
    };
    rings.append(
      ring("En bucle", pct(s.repeatShare), `${s.comebacks} ${s.comebacks === 1 ? "canción repetida" : "canciones repetidas"}`, "Canciones a las que vuelves"),
      ring("Lealtad", pct(s.topThreeShare), s.artists.slice(0, 3).map((a) => a.name).join(", "), "Reproducciones de tus tres favoritos"),
      ring("De noche", pct(s.afterDarkShare), `${s.afterDark} después de las 9 p.m.`, "De nueve de la noche a cinco"),
      ring("Descubrimiento", pct(s.freshShare), `${s.freshSongs} nuevas este mes`, "Primeras escuchas de este mes"),
    );
    how.append(el("h2", null, "Cómo escuchas"), rings);
    page.append(how);

    // Tus horas: by hour, then by day of the week.
    const when = el("section", "shelf");
    when.append(el("h2", null, "Tus horas"));
    const most = Math.max(...s.hours);
    const bars = el("div", "hours");
    s.hours.forEach((n, h) => {
      const b = el("div", "hour"), fill = el("i");
      fill.style.height = `${most ? Math.max(3, (n / most) * 100) : 3}%`;
      if (n === most && n > 0) fill.className = "on";
      b.title = `${h}:00 · ${n} ${n === 1 ? "canción" : "canciones"}`;
      b.append(fill, el("span", null, h % 6 === 0 ? `${h}h` : ""));
      bars.append(b);
    });
    when.append(bars);
    if (s.peakHour != null) when.append(el("p", "aside peak", `Tu hora pico: ${hourName(s.peakHour)}`));
    const wk = el("div", "week"), wmost = Math.max(...s.weekdays);
    s.weekdays.forEach((n, i) => {
      const d = el("div", "wday"), fill = el("i");
      fill.style.height = `${wmost ? Math.max(4, (n / wmost) * 100) : 4}%`;
      if (n === wmost && n > 0) fill.className = "on";
      d.title = `${DAY_NAMES[i]} · ${n}`;
      d.append(fill, el("span", null, DAY_NAMES[i][0].toUpperCase()));
      wk.append(d);
    });
    when.append(wk);
    if (s.peakDay != null) when.append(el("p", "aside peak", `Tu día: ${DAY_NAMES[s.peakDay]}`));
    page.append(when);

    // Qué escuchas: the genres of the artists heard most, as the phone asks them.
    const shares = (title, aside, rowsOf) => {
      const sec = el("section", "shelf"), rows = el("div", "kinds");
      sec.append(el("h2", null, title));
      if (aside) sec.append(el("p", "aside", aside));
      sec.append(rows);
      const topShare = Math.max(0.01, ...rowsOf.map(([, f]) => f));
      for (const [k, f] of rowsOf) {
        const r = el("div", "kind-row"), bar = el("i"), line = el("div", "kind-bar");
        bar.style.width = `${(f / topShare) * 100}%`;
        line.append(bar);
        r.append(el("span", null, k), line, el("em", null, `${pct(f)}%`));
        rows.append(r);
      }
      return sec;
    };
    const genreSlot = el("div");
    page.append(genreSlot);
    const leaders = s.artists.slice(0, 12);
    Promise.all(leaders.map((a) => genres.has(a.name) ? genres.get(a.name) : invoke("artist_genre", { name: a.name }).catch(() => null).then((g) => { genres.set(a.name, g); return g; }))).then((gs) => {
      const w = new Map();
      gs.forEach((g, i) => { if (g) w.set(g, (w.get(g) ?? 0) + leaders[i].plays); });
      const sum = Math.max(1, [...w.values()].reduce((x, y) => x + y, 0));
      const rows = [...w].sort((a, b) => b[1] - a[1]).slice(0, 6).map(([g, n]) => [g, n / sum]);
      if (rows.length && genreSlot.isConnected) genreSlot.replaceWith(shares("Qué escuchas", "Según los artistas que más escuchas", rows));
    });

    // Qué tipo de canciones, and three traits beneath.
    page.append(shares("Qué tipo de canciones", "Según sus títulos", s.kinds.slice(0, 6).map(([k, n]) => [k, n / s.total])));
    const traits = el("div", "traits");
    const trait = (big, label) => { const t = el("div", "trait"); t.append(el("strong", null, big), el("span", null, label)); return t; };
    traits.append(trait(s.averageMs > 0 ? clockOf(s.averageMs) : "–", "Canción promedio"), trait(`${pct(s.collabShare)}%`, "Colaboraciones"), trait(`${pct(s.explicitShare)}%`, "Explícito"));
    page.append(traits);

    // En tus propias palabras: questions, each with the song that answers it; a touch plays it and what's like it.
    if (s.prompts.length) {
      const sec = el("section", "shelf"), list = el("div", "prompts");
      sec.append(el("h2", null, "En tus propias palabras"), el("p", "aside", "Toca para reproducir"), list);
      for (const [q, song, detail] of s.prompts) {
        const r = el("button", "prompt");
        const words = el("div");
        words.append(el("em", null, q), el("strong", null, song.title), el("span", null, [song.artists, detail].filter(Boolean).join("  ·  ")));
        r.append(words, img(song.art));
        r.addEventListener("click", async () => {
          const like = (await invoke("radio", { id: song.id }).catch(() => [])).map((i) => i.song).filter((x) => x && x.id !== song.id);
          play([song, ...like], 0);
        });
        list.append(r);
      }
      page.append(sec);
    }

    // Top canciones.
    const best = el("section", "shelf");
    best.append(el("h2", null, "Top canciones"));
    const tops = s.songs.slice(0, 10).map((x) => x.song);
    const ol = el("ol", "songs numbered");
    ol.append(...s.songs.slice(0, 10).map((x, i) => {
      const li = row(x.song, () => play(tops, i));
      li.querySelector(".dur").textContent = `${x.plays}×`;
      return li;
    }));
    best.append(ol);
    page.append(best);
  }

  // --- Ajustes --------------------------------------------------------------------------------

  const flag = (key, fallback = true) => { const v = localStorage.getItem(key); return v == null ? fallback : v === "1"; };
  /** One setting. What it does is said when the pointer rests on it; [words] as a piece of the page stay in sight. */
  function setting(title, words, ...keys) {
    const b = el("div", "setting");
    const t = el("div");
    t.append(el("strong", null, title));
    if (words instanceof Node) t.append(words);
    else if (words) b.title = words;
    const k = el("div", "keys-row");
    k.append(...keys);
    b.append(t, k);
    return b;
  }
  function group(n, title, ...rows) {
    const g = el("section", "group");
    const h = el("h2");
    h.append(el("span", "roman", n), document.createTextNode(title));
    g.append(h, ...rows);
    return g;
  }
  function toggleKey(key, fallback) {
    const on = flag(key, fallback);
    return pill(on ? "Activado" : "Desactivado", () => { localStorage.setItem(key, on ? "0" : "1"); show(page.scrollTop); }, on);
  }

  const COLOURS = [["Naranja", "#e8a25c"], ["Dorado", "#e6cb5a"], ["Rojo", "#f0605a"], ["Rosa", "#f38bb5"], ["Morado", "#ab8df2"], ["Azul", "#6ca8f5"], ["Turquesa", "#5cd3cb"], ["Verde", "#74d48e"], ["Blanco", "#f3ece4"]];
  /** The app's colour: one of these, or any other from the square at the end. */
  function colourRow() {
    const { colour } = window.shiny, box = el("div", "colours");
    const own = el("label", "own-colour"), input = el("input");
    input.type = "color";
    input.setAttribute("aria-label", "Elegir otro color");
    own.title = "Elegir otro color";
    own.append(input);
    const keys = COLOURS.map(([name, hex]) => {
      const b = el("button", "colour");
      b.style.setProperty("--its", hex);
      b.title = name;
      b.setAttribute("aria-label", name);
      b.addEventListener("click", () => { colour.set(hex); look(); });
      return b;
    });
    const look = () => {
      const now = colour.get(), mine = !COLOURS.some((c) => c[1] === now);
      keys.forEach((k, i) => k.classList.toggle("on", COLOURS[i][1] === now));
      own.classList.toggle("on", mine);
      if (mine) own.style.setProperty("--its", now); else own.style.removeProperty("--its");
      input.value = now;
    };
    input.addEventListener("input", () => { colour.set(input.value); look(); });
    look();
    box.append(...keys, own);
    return setting("Color de la app", null, box);
  }

  function settingsPage() {
    page.append(head("Ajustes"));
    const light = ShinyLight.settings();
    const covers = Number(localStorage.getItem("shiny.covers") ?? 1);
    page.append(
      group("I", "Color", colourRow(),
        setting("Imágenes", "Portadas, fotos de artistas, videos y fondos. Mixto: portadas a color y artistas en blanco y negro.",
          ...[["mono", "Blanco y negro"], ["mixed", "Mixto"], ["colour", "A color"]].map(([v, label]) => pill(label, () => { window.shiny.look.set(v); show(page.scrollTop); }, window.shiny.look.get() === v)))),
      group("II", "Reproducción", window.shiny.soundSettings(pill)),
      group("III", "Discord", ...discordRows()),
      group("IV", "Tu teléfono", ...phoneRows()),
      group("V", "Portadas",
        setting("Fotos de artistas", "El retrato y el rótulo del artista arriba de su página y de las listas que llevan su nombre. Se piden a Apple Music con el nombre del artista. Desactivado, queda la foto de YouTube Music.", toggleKey("shiny.artistArt", true)),
        setting("Video del artista", "Un video sin sonido sobre su foto: el corto de Apple Music si el artista lo tiene, y si no, un pedazo de uno de sus videoclips.", toggleKey("shiny.artistFilm", true)),
        setting("Portadas en movimiento", "La portada animada del álbum en su página y en Reproduciendo. Si no existe, un pedazo del videoclip.", toggleKey("shiny.movingCovers", true)),
        setting("Tempo y tono", "En tus listas, los BPM y el tono de cada canción. Para medirlos se descarga cada canción una vez, mientras miras la lista.", toggleKey("shiny.measure", true)),
      ),
      group("VI", "Modo escritorio",
        setting("Video de fondo", "Detrás de todo, el videoclip de la canción al compás de la música, o videos del artista. Desactivado, queda la portada difuminada: gasta menos memoria y datos.", toggleKey("shiny.deskVideo", true)),
        setting("Letras", "Las palabras de la canción grandes en el centro, palabra por palabra cuando la letra tiene tiempos. La consulta envía título, artista, álbum y duración a LyricsPlus, BetterLyrics, Unison y LRCLIB, nada más. Su estilo se elige con la tecla de letra del modo escritorio.", toggleKey("shiny.deskWords", true)),
        setting("Luz en los bordes", "Una luz con los colores de la portada que sigue el ritmo. Su estilo, dónde va y sus colores se eligen con la tecla de los anillos del modo escritorio.",
          pill(light.on ? "Activado" : "Desactivado", () => { ShinyLight.save({ ...light, on: !light.on }); show(page.scrollTop); }, light.on)),
        setting("Portadas", "En carrusel con la fila, una sola junto a la letra, u ocultas.",
          ...["Carrusel", "Una al lado", "Ocultas"].map((label, i) => pill(label, () => { localStorage.setItem("shiny.covers", String(i)); show(page.scrollTop); }, covers === i))),
      ),
      group("VII", "Tus datos",
        setting("Historial de escucha", el("p", "aside", `${plays.length} ${plays.length === 1 ? "reproducción" : "reproducciones"}`),
          pill("Borrar", () => confirmIt("¿Borrar el historial?", "Se borra todo lo que has escuchado en esta computadora, y con ello tus estadísticas.", "Borrar", () => {
            plays = []; heard = []; localStorage.removeItem("shiny.plays"); localStorage.removeItem("shiny.history"); show(); say("Historial borrado");
          }))),
        setting("Me gusta", el("p", "aside", count(likes.length)),
          pill("Quitar todas", () => confirmIt("¿Quitar todas de Me gusta?", "Las canciones siguen en YouTube Music; solo se quitan de tu lista.", "Quitar", () => {
            likes = []; keepLikes(); heart(); show(); say("Me gusta vacío");
          }))),
        setting("Tus listas", el("p", "aside", `${lists.length} ${lists.length === 1 ? "lista" : "listas"}`), pill("Abrir", () => { libraryTab = "lists"; enter("library"); })),
      ),
      group("VIII", "Acerca de",
        setting("Shiny Tauri", "La versión de Shiny para PC hecha en Rust, para gastar menos memoria. La música, las búsquedas y las páginas vienen de YouTube Music."),
        setting("Versión", el("p", "aside", (() => { const a = window.shiny.updates?.about() ?? {}; return a.version ? `Shiny ${a.version}${a.portable ? " · portable" : ""}` : ""; })()),
          pill("Buscar actualizaciones", () => window.shiny.updates?.check())),
        setting("Bienvenida", "Elige otra vez tus artistas, el color, las letras y lo que pasa entre canciones.", pill("Abrir", () => window.shiny.welcome?.()))),
    );
  }

  // --- Discord: "Escuchando…" on the profile -------------------------------------------------------

  const discordSaved = () => { try { return JSON.parse(localStorage.getItem("shiny.discord") || "null"); } catch { return null; } };
  // What was chosen last time goes to the player at start; with nothing chosen, Shiny PC's app is used.
  if (discordSaved()) invoke("discord_set", discordSaved()).catch(() => {});

  /** What Discord's profile shows, changed; with no change, only asked for. */
  window.shiny.discordShow = async (change) => {
    const state = await invoke("discord_state");
    if (!change) return state;
    const now = { on: state.on, client: state.from_pc ? null : state.client, ...change };
    localStorage.setItem("shiny.discord", JSON.stringify(now));
    return invoke("discord_set", now);
  };

  function discordRows() {
    const words = el("p", "aside", "Buscando Discord…");
    const key = pill("…", () => {});
    const idWords = el("p", "aside", "");
    const input = el("input", "id-field");
    input.placeholder = "Client ID (solo números)";
    input.inputMode = "numeric";
    input.spellcheck = false;
    // The saved id is never shown: the field stays empty and only says that one is kept.
    const keep = pill("Usar", () => {
      const typed = input.value.trim();
      if (!typed && state && !state.from_pc && state.client) return;
      apply({ client: typed || null });
      input.value = "";
    });
    let state = null;
    async function apply(change) {
      state = await window.shiny.discordShow(change);
      paint();
      // The connection is tried within a couple of seconds.
      setTimeout(async () => { state = await invoke("discord_state"); paint(); }, 2500);
    }
    function paint() {
      key.textContent = state.on ? "Activado" : "Desactivado";
      key.classList.toggle("lit", state.on);
      words.textContent = !state.client
        ? "Falta el Client ID"
        : !state.on ? ""
        : state.connected ? "Conectado"
        : "Discord no está abierto";
      idWords.textContent = state.from_pc || state.client ? "" : "Es el «Application ID» en discord.com/developers/applications";
      input.placeholder = !state.from_pc && state.client ? "Client ID guardado" : "Client ID (solo números)";
    }
    key.addEventListener("click", () => state && apply({ on: !state.on }));
    invoke("discord_state").then((s) => { state = s; paint(); }).catch(() => { words.textContent = "No se pudo consultar Discord."; });
    const idBox = el("div", "keys-row");
    idBox.append(input, keep);
    return [setting("Mostrar lo que escuchas", words, key), setting("Aplicación de Discord", idWords, idBox)];
  }

  // --- Tu teléfono: the link with Shiny on the phone ------------------------------------------------

  function phoneRows() {
    const words = el("p", "aside", "Consultando…");
    const keys = el("div", "keys-row");
    const row = setting("Playlists, transiciones y Me gusta", words, keys);
    let was = null;
    async function paint() {
      let s;
      try { s = await invoke("phone_state"); } catch { words.textContent = "No se pudo consultar."; return; }
      phone = s;
      words.textContent = s.trouble ? s.trouble
        : !s.paired ? "Sin vincular"
        : !s.last_sync ? "Esperando al teléfono"
        : `Vinculado · ${new Date(s.last_sync).toLocaleString("es", { day: "numeric", month: "short", hour: "numeric", minute: "2-digit" })}`;
      if (was === s.paired) return;
      was = s.paired;
      keys.replaceChildren(...(s.paired
        ? [pill("Ver código", () => code(false)), pill("Olvidar", () => confirmIt("¿Olvidar el teléfono?", "Dejan de sincronizarse. Lo que hay en cada uno se queda como está.", "Olvidar", async () => { await invoke("phone_forget"); paint(); }))]
        : [pill("Vincular", () => code(true), true)]));
    }
    async function code(fresh) {
      let svg;
      try { svg = await invoke("phone_code", { new: fresh }); } catch (e) { say(String(e)); return; }
      paint();
      modal("Vincula tu teléfono", (box) => {
        const qr = el("img", "qr");
        qr.alt = "Código para vincular el teléfono";
        qr.src = `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
        const steps = el("ol", "steps");
        steps.append(el("li", null, "En el teléfono, abre Shiny en el mismo Wi-Fi que esta computadora."), el("li", null, "Entra en Ajustes → Tu computadora y pulsa escanear."), el("li", null, "Apunta a este código."));
        box.append(qr, steps, el("p", "aside", "La primera vez quedan las listas y los Me gusta del teléfono. Si Windows pregunta, permite a Shiny en redes privadas. No compartas este código: es la llave de tu biblioteca. El teléfono se vincula con una sola computadora a la vez, así que dejará de sincronizarse con Shiny PC."), pill("Listo", closeModal, true));
      });
    }
    paint();
    const timer = setInterval(() => { if (row.isConnected) paint(); else clearInterval(timer); }, 3000);
    return [row];
  }

  // Opening an artist from anywhere else (the bar, desktop mode).
  window.shiny.openArtist = (id) => open("artist", id);
  window.shiny.artistOf = artistOf;
  window.shiny.say = say;
  window.shiny.colourRow = colourRow;
  window.shiny.refresh = () => show(page.scrollTop);
  /** Your albums, as the library shows them after your likes, the lossless first: [{ id, title, tier, songs }],
   * [tier] empty for the others. [ready] runs once their quality is read. */
  function myAlbums(ready) {
    const groups = albumGroups(files.songs);
    if (ready) readAlbumLines(groups, ready);
    const tier = (name) => (/Lossless/.test(albumLines.get(name) ?? "") ? albumLines.get(name).split("   ·   ")[0] : "");
    return groups.map(([name, songs]) => ({ id: `local:${name}`, title: name, tier: tier(name), songs }))
      .sort((a, b) => !a.tier - !b.tier);
  }
  Object.assign(window.shiny, { liked, like, likes: () => likes, lists: () => lists, albums: myAlbums, plays: () => everyPlay() });

  heart();
  show();
})();
