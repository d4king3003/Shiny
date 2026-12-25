// Where the sound goes out: the computer's speakers, in a pane that rises from its key and sinks back
// into it. The same pane in the window's bar and in desktop mode. What's chosen is kept and used again at start.
(() => {
  const { invoke } = window.shiny;
  const { icon } = window.ShinyIcons;
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const KEY = "shiny.output";
  const kept = localStorage.getItem(KEY);
  if (kept) invoke("set_output", { name: kept }).catch(() => {});

  /** "Altavoces (Realtek Audio)" → ["Realtek Audio", "Altavoces"]: the device first, then what it is. */
  const split = (name) => {
    const m = /^(.*?)\s*\((.+)\)\s*$/.exec(name ?? "");
    return m ? [m[2], m[1]] : [name ?? "", ""];
  };

  /** Fills [box] with the pane; [again] draws it anew after a choice. */
  async function draw(box, again) {
    let o;
    try { o = await invoke("outputs"); } catch { box.replaceChildren(el("p", "out-note", "No se pudieron leer las bocinas.")); return; }
    const playing = window.shiny.last?.playing;
    const head = el("div", "out-head");
    head.innerHTML = icon("speaker");
    head.append(el("strong", null, "Dónde suena"));

    const list = el("div", "out-card out-list");
    const item = (title, sub, on, act) => {
      const b = el("button", `out-item${on ? " on" : ""}`);
      const words = el("span", "out-words");
      words.append(el("strong", null, title), el("span", null, sub));
      const lead = el("i");
      lead.innerHTML = title === "Automático" ? icon("spark") : icon("speaker");
      b.append(lead, words);
      if (on) b.insertAdjacentHTML("beforeend", '<svg class="out-check" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>');
      b.addEventListener("click", async () => { await act(); setTimeout(again, 350); });
      return b;
    };
    list.append(item("Automático", "Lo que use esta computadora", o.chosen == null, () => {
      localStorage.removeItem(KEY);
      return invoke("set_output", { name: null });
    }));
    for (const d of o.devices) {
      const [dev, kind] = split(d), here = d === o.current;
      const sub = here ? (playing ? "Sonando" : "Aquí suena") : "Toca para que suene aquí";
      list.append(item(dev, kind ? `${kind} · ${sub}` : sub, o.chosen === d, () => {
        localStorage.setItem(KEY, d);
        return invoke("set_output", { name: d });
      }));
    }
    box.replaceChildren(head, list);
  }

  // The window's own pane, over the key at the bar's end.
  const key = document.getElementById("out-key");
  const pane = el("div", "out-pane");
  pane.hidden = true;
  document.body.append(pane);
  let open = false;
  const place = () => {
    const r = key.getBoundingClientRect();
    pane.style.right = `${Math.max(12, innerWidth - r.right - 12)}px`;
    pane.style.bottom = `${innerHeight - r.top + 12}px`;
  };
  function show(on) {
    if (on === open) return;
    open = on;
    key.classList.toggle("on", on);
    if (on) {
      place();
      pane.hidden = false;
      pane.classList.remove("out-away");
      draw(pane, () => open && draw(pane, () => {}));
    } else {
      pane.classList.add("out-away");
      setTimeout(() => { if (!open) pane.hidden = true; }, 220);
    }
  }
  key?.addEventListener("click", () => show(!open));
  document.addEventListener("pointerdown", (e) => { if (open && !pane.contains(e.target) && !key.contains(e.target)) show(false); });
  document.addEventListener("keydown", (e) => { if (open && e.key === "Escape") show(false); });
  addEventListener("resize", () => open && place());

  window.ShinyOutputs = { draw };
})();
