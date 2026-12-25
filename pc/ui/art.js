// The wide head of an artist's page, or of a playlist that bears an artist's name: their portrait and a short silent
// film in black and white, their own lettering, and who they are at its foot. After Shiny for PC's ArtistHero.
(() => {
  const { invoke } = window.shiny;
  const $ = (id) => document.getElementById(id);
  const on = (key) => localStorage.getItem(key) !== "0";
  const el = (tag, cls) => { const e = document.createElement(tag); e.className = cls; return e; };
  const filmUrl = (url, wide) => `http://media.localhost/film?w=${wide}&u=${encodeURIComponent(url)}`;

  /** A name as it's compared: small letters, no accents, no signs. */
  const plain = (text) => (text || "").normalize("NFD").replace(/\p{M}+/gu, "").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();
  /** Whether [title] holds [artist]'s name whole: "Love songs" doesn't name an artist called "Lo". */
  const names = (title, artist) => { const who = plain(artist); return who.length > 2 && ` ${plain(title)} `.includes(` ${who} `); };
  const artistsOf = (song) => (song.artists || "").split(/,| & | y /).map((a) => a.trim()).filter(Boolean);

  /** The artist a playlist's title names, among those of its own songs: the one with most of them. */
  function named(title, songs) {
    const count = new Map();
    for (const s of songs) {
      artistsOf(s).forEach((name, i) => {
        if (!names(title, name)) return;
        const x = count.get(plain(name)) ?? { name, id: null, songs: 0 };
        x.songs++;
        if (i === 0 && s.artist_id) x.id = s.artist_id;
        count.set(plain(name), x);
      });
    }
    return [...count.values()].sort((a, b) => b.songs - a.songs)[0] ?? null;
  }

  /** Seconds of a videoclip that go round. */
  const PIECE = 20;
  /**
   * A film over what it moves, seen from its first frame; it stops whenever it's out of sight. A [clip] is a whole
   * videoclip: only a piece of it plays, past its opening, over and over. [failed]: what to do if it can't be seen.
   */
  function film(src, box, { clip = false, failed } = {}) {
    const v = el("video", clip ? "film clip" : "film");
    v.muted = true; v.loop = true; v.playsInline = true; v.disablePictureInPicture = true;
    if (clip) {
      let from = 0;
      v.addEventListener("loadedmetadata", () => { from = v.duration > PIECE * 2 ? v.duration * 0.3 : 0; v.currentTime = from; }, { once: true });
      v.addEventListener("timeupdate", () => { if (from && v.currentTime > from + PIECE) v.currentTime = from; });
    }
    v.src = src;
    let seen = false;
    const go = () => { if (seen && $("now").hidden && $("desk").hidden) v.play().catch(() => {}); else v.pause(); };
    v.addEventListener("playing", () => v.classList.add("on"), { once: true });
    v.addEventListener("error", () => { if (!v.isConnected) return; v.remove(); failed?.(); }, { once: true });
    const covers = new MutationObserver(go);
    for (const id of ["now", "desk"]) covers.observe($(id), { attributes: true, attributeFilter: ["hidden"] });
    const sight = new IntersectionObserver((e) => {
      seen = e[e.length - 1].isIntersecting;
      go();
      // Its page is gone: so is the film.
      if (!v.isConnected) { sight.disconnect(); covers.disconnect(); v.removeAttribute("src"); v.load(); }
    });
    box.append(v);
    sight.observe(v);
  }

  /** A picture that comes in once it's whole. */
  function layer(url, box) {
    const i = el("img", "layer");
    i.alt = "";
    i.decoding = "async";
    i.addEventListener("load", () => i.classList.add("on"), { once: true });
    i.addEventListener("error", () => i.remove(), { once: true });
    i.src = url;
    box.append(i);
  }

  /** An artist's videoclips, the first of their page first; never one that only shows words or a still. */
  const clipsOf = (p) => {
    const still = /\b(letra|lyrics?|audio|visuali[sz]er|animated|animado)\b/i;
    const shelf = p.shelves.find((s) => s.items.some((i) => i.kind === "video"));
    return (shelf?.items ?? []).filter((i) => i.kind === "video" && !still.test(i.title)).slice(0, 4).map((i) => i.id);
  };

  /** The head itself: empty and dark until [show] and [art] fill it. */
  function banner({ title, detail, kind, mono = true }) {
    const box = el("header", `banner${mono ? " mono" : ""}`), media = el("div", "banner-media"), words = el("div", "banner-words");
    const strap = el("span", "kind"), h = el("h1", ""), foot = el("p", "aside");
    strap.textContent = kind ?? "";
    h.textContent = title;
    if ([...title].length > 18) h.classList.add("long");
    foot.textContent = detail ?? "";
    words.append(strap, h, foot);
    box.append(media, words);
    return {
      box,
      show(url) { if (url) layer(url, media); },
      art(a, lettering) {
        if (!a) return;
        if (a.picture) layer(a.picture, media);
        if (a.film && on("shiny.artistFilm")) film(filmUrl(a.film, 1280), media);
        if (a.logo && lettering) {
          const logo = el("img", "banner-logo"), aspect = Math.min(8, Math.max(0.3, a.aspect || 1));
          logo.alt = title;
          logo.style.height = `${Math.min(104, 540 / aspect)}px`;
          logo.addEventListener("load", () => h.replaceChildren(logo), { once: true });
          logo.src = a.logo;
        }
      },
      /** With no film of their own, a piece of one of the videoclips on their page [p]. */
      clip(p) {
        if (!on("shiny.artistFilm")) return;
        const ids = clipsOf(p);
        const next = () => { const id = ids.shift(); if (id && box.isConnected) film(`http://media.localhost/video/${id}`, media, { clip: true, failed: next }); };
        next();
      },
    };
  }

  const titlesOf = (p) => p.shelves.flatMap((s) => s.items.filter((i) => i.kind !== "artist" && i.kind !== "playlist").map((i) => i.title));
  /** Apple's portrait, lettering and film of the artist whose page is [p]; none when they're turned off or there are none. */
  const artistArt = async (id, p, more = []) => {
    const a = on("shiny.artistArt") ? await invoke("artist_art", { id, name: p.title, titles: [...new Set([...titlesOf(p), ...more])] }).catch(() => null) : null;
    // A picture the listener chose wins, and stays still: no film over it.
    const mine = faceOf(p.title);
    return mine ? { ...(a ?? {}), picture: mine, film: null, own: true } : a;
  };

  /** Puts an album's or song's moving cover over its still one, if it has one and they're wanted. */
  async function moving(ask, box, still, songs = []) {
    if (!on("shiny.movingCovers")) return false;
    const url = await ask().catch(() => null);
    if (!still()) return false;
    if (!url) {
      // No cover in motion: a piece of the videoclip of one of its first songs.
      for (const song of songs.slice(0, 3)) {
        const own = (await invoke("clips", { song, foundSoFar: new window.__TAURI__.core.Channel() }).catch(() => [])).find((c) => c.own);
        if (!still()) return false;
        if (own) { film(`http://media.localhost/video/${own.id}`, box, { clip: true }); return true; }
      }
      return false;
    }
    film(filmUrl(url, 720), box);
    return true;
  }

  // --- The listener's own pictures of their artists: faces/<name>.webp in Shiny's folder ------------------
  let faces = new Set();
  invoke("own_faces").then((names) => { faces = new Set(names); }).catch(() => {});
  /** The listener's own picture of [name], if they put one in. */
  function faceOf(name) {
    const k = (name || "").trim().toLowerCase();
    return k && faces.has(k) ? `http://media.localhost/face/${encodeURIComponent(k)}` : null;
  }
  window.shiny.faceOf = faceOf;

  window.ShinyArt = { banner, named, names, plain, artistsOf, artistArt, moving, filmUrl, on };
})();
