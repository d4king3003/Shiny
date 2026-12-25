// "Recomendaciones", as on Shiny's phone: a row of covers on glass that drifts by itself, seen at both sides through
// the curved edge of thick glass (Sections.kt's CardRow and Shaders.kt's EDGE_REFRACTION). Here the row never ends.
(() => {
  const NS = "http://www.w3.org/2000/svg";
  const el = (tag, cls, text) => { const n = document.createElement(tag); if (cls) n.className = cls; if (text != null) n.textContent = text; return n; };
  // The phone's own measures, a third larger as the covers are here: a strip of some two fifths of a cover, how much is
  // pulled inward, how much taller it gets, how far it's smeared and its colours split; and the pace in px a second.
  const EDGE = 86, PULL = 0.62, LIFT = 0.16, SMEAR = 5.6, SPLIT = 4.6, PACE = 26, REST = 3;
  const wheel = { at: 0, ours: false };
  addEventListener("wheel", (e) => {
    if (e.timeStamp - wheel.at > 220) wheel.ours = !!e.target.closest?.(".drift");
    wheel.at = e.timeStamp;
  }, { capture: true, passive: true });
  let made = 0;

  /** The glass of the edges as a filter, for a box of [w] × [h]: what each point shows is worked out into pictures. */
  function lens(filter, w, h) {
    const edge = Math.min(w * 0.16, EDGE), cy = h / 2;
    const at = (x) => { const t = Math.max(0, 1 - Math.min(x, w - x) / edge); return { t, k: t * t * (3 - 2 * t) }; };
    const picture = (pw, ph, dot) => {
      const c = document.createElement("canvas");
      c.width = pw; c.height = ph;
      const g = c.getContext("2d"), d = g.createImageData(pw, ph);
      for (let y = 0; y < ph; y++) for (let x = 0; x < pw; x++) d.data.set(dot((x + 0.5) * w / pw, (y + 0.5) * h / ph), (y * pw + x) * 4);
      g.putImageData(d, 0, 0);
      return c.toDataURL();
    };
    const inward = (x) => { const { t, k } = at(x); return k * PULL * edge * t * (x < cx ? 1 : -1); };
    const cx = w / 2, spanX = PULL * edge * 2.04, spanY = cy * 2.04 * (1 - 1 / (1 + LIFT));
    const code = (v, span) => Math.round((v / span + 0.5) * 255);
    const wide = Math.round(w);
    const maps = {
      side: picture(wide, 1, (x) => [code(inward(x), spanX), 128, 0, 255]),
      tall: picture(Math.round(w / 2), Math.round(h), (x, y) => [128, code((y - cy) * (1 / (1 + LIFT * at(x).k) - 1), spanY), 0, 255]),
      // Where the glass is, and where it smears. The middle is left exactly as it was drawn.
      on: picture(wide, 1, (x) => [255, 255, 255, Math.round(255 * Math.min(1, at(x).t * 8))]),
      soft: picture(wide, 1, (x) => [255, 255, 255, Math.round(255 * Math.min(1, at(x).k * 1.6))]),
    };
    const put = (name, set) => { const n = document.createElementNS(NS, name); for (const k in set) n.setAttribute(k, set[k]); return n; };
    const box = { x: 0, y: 0, width: w, height: h };
    const show = (id) => put("feImage", { href: maps[id], result: id, preserveAspectRatio: "none", ...box });
    const over = (a, b, mask, result) => [
      put("feComposite", { in: a, in2: mask, operator: "in", result: `${result}-a` }),
      put("feComposite", { in: b, in2: mask, operator: "out", result: `${result}-b` }),
      put("feComposite", { in: `${result}-a`, in2: `${result}-b`, operator: "arithmetic", k1: 0, k2: 1, k3: 1, k4: 0, result }),
    ];
    const tint = (from, r, g, b, result) => put("feColorMatrix", { in: from, type: "matrix", values: `${r} 0 0 0 0 0 ${g} 0 0 0 0 0 ${b} 0 0 0 0 0 1 0`, result });
    const add = (a, b, result) => put("feComposite", { in: a, in2: b, operator: "arithmetic", k1: 0, k2: 1, k3: 1, k4: 0, result });
    for (const k in box) filter.setAttribute(k, box[k]);
    filter.replaceChildren(
      show("side"), show("tall"), show("on"), show("soft"),
      put("feDisplacementMap", { in: "SourceGraphic", in2: "side", scale: spanX, xChannelSelector: "R", yChannelSelector: "G", result: "pulled" }),
      put("feDisplacementMap", { in: "pulled", in2: "tall", scale: spanY, xChannelSelector: "R", yChannelSelector: "G", result: "lifted" }),
      // On black, as the page is, so the colours can be added one by one.
      put("feFlood", { "flood-color": "#000", result: "black" }),
      put("feComposite", { in: "lifted", in2: "black", operator: "over", result: "solid" }),
      put("feGaussianBlur", { in: "solid", stdDeviation: `${SMEAR} 0`, result: "smeared" }),
      tint("smeared", 0.86, 1.05, 0.86, "body"),
      put("feOffset", { in: "solid", dx: -SPLIT, result: "early" }), tint("early", 0.24, 0, 0, "red"),
      put("feOffset", { in: "solid", dx: SPLIT, result: "late" }), tint("late", 0, 0, 0.24, "blue"),
      add("body", "red", "warm"), add("warm", "blue", "split"),
      ...over("split", "solid", "soft", "glass"),
      ...over("glass", "SourceGraphic", "on", "all"),
    );
  }

  /** The row. [cards] makes its cards afresh each time it's asked, as many times as the width needs them. */
  function drift(cards) {
    const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
    const box = el("div", "drift"), belt = el("div", "belt"), foot = el("div", "drift-foot"), steps = el("div", "drift-steps");
    const svg = document.createElementNS(NS, "svg"), filter = document.createElementNS(NS, "filter");
    const id = `edge-glass-${++made}`;
    svg.setAttribute("class", "lens");
    svg.setAttribute("aria-hidden", "true");
    filter.id = id;
    filter.setAttribute("filterUnits", "userSpaceOnUse");
    filter.setAttribute("color-interpolation-filters", "sRGB");
    svg.append(filter);
    const first = cards(), count = first.length;
    belt.append(...first);
    box.append(belt);

    let x = 0, one = 0, idle = REST - 1, pace = 0, goal = null, held = null, over = false, last = 0, running = false, was = -1;
    const wrap = (v) => one ? ((v % one) + one) % one : 0;
    const pages = Math.min(9, Math.ceil(count / 2));
    steps.append(...Array.from({ length: pages }, () => el("i")));
    const draw = () => {
      belt.style.transform = `translate3d(${-wrap(x)}px, 0, 0)`;
      const now = one ? Math.floor((wrap(x) / one) * pages + 0.5) % pages : 0;
      if (now !== was) { was = now; [...steps.children].forEach((s, i) => { s.classList.toggle("on", i === now); s.classList.toggle("done", i < now); }); }
    };
    const seen = () => box.offsetParent !== null && !document.hidden && inView;
    const wants = () => seen() && (goal != null || pace || (!calm && document.hasFocus()));
    function tick(now) {
      if (!box.isConnected || !wants()) { running = false; return; }
      const dt = Math.min(0.05, (now - last) / 1000);
      last = now;
      if (goal != null) {
        // A press of the keys: most of the way at once, then easing in.
        x += (goal - x) * (1 - Math.exp(-dt * 9));
        if (Math.abs(goal - x) < 0.4) { x = goal; goal = null; }
        idle = 0;
      } else if (pace) {
        x += pace * dt;
        pace *= Math.exp(-dt * 3.2);
        if (Math.abs(pace) < 12) pace = 0;
        idle = 0;
      } else if (held || over || calm) idle = held ? 0 : Math.min(idle, REST - 0.6);
      else { idle += dt; if (idle >= REST) x += PACE * dt * Math.min(1, (idle - REST) / 0.8); }
      draw();
      requestAnimationFrame(tick);
    }
    const wake = () => { if (!running && box.isConnected && wants()) { running = true; last = performance.now(); requestAnimationFrame(tick); } };

    let inView = true;
    new IntersectionObserver(([e]) => { inView = e.isIntersecting; wake(); }).observe(box);
    const timer = setInterval(() => { if (box.isConnected) wake(); else clearInterval(timer); }, 400);
    let soon = 0;
    new ResizeObserver(() => {
      const w = box.clientWidth, h = box.clientHeight;
      if (!w || !h) return;
      const gap = parseFloat(getComputedStyle(belt).columnGap) || 0;
      one = count * (first[0].offsetWidth + gap);
      // Enough of them that the row goes round without a hole.
      const rounds = 1 + Math.ceil(w / one);
      for (let have = belt.children.length / count; have < rounds; have++) belt.append(...cards().map((c) => { c.tabIndex = -1; c.setAttribute("aria-hidden", "true"); return c; }));
      draw();
      if (calm) return;
      clearTimeout(soon);
      soon = setTimeout(() => { lens(filter, w, h); box.style.filter = `url(#${id})`; }, box.style.filter ? 160 : 0);
    }).observe(box);

    const step = () => (one / count) * Math.max(1, Math.floor((box.clientWidth * 0.6) / (one / count)));
    const go = (way) => { pace = 0; goal = (goal ?? x) + way * step(); wake(); };
    const key = (way) => {
      const b = el("button", "slide");
      b.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${way < 0 ? "M15 5l-7 7 7 7" : "M9 5l7 7-7 7"}"/></svg>`;
      b.title = way < 0 ? "Anteriores" : "Siguientes";
      b.addEventListener("click", () => go(way));
      return b;
    };
    foot.append(key(-1), steps, key(1));

    box.addEventListener("pointerenter", () => { over = true; });
    box.addEventListener("pointerleave", () => { over = false; });
    box.addEventListener("wheel", (e) => {
      // Over the songs the wheel moves them, and the page stays; a turn begun outside goes on moving the page.
      const by = (e.deltaX || e.deltaY) * (e.deltaMode === 1 ? 33 : 1);
      if (!by || e.ctrlKey || !wheel.ours) return;
      e.preventDefault();
      pace = 0;
      goal = (goal ?? x) + by * 1.5;
      wake();
    }, { passive: false });
    // Dragged like the phone's: it follows the pointer, and keeps going a little when let go.
    let dragged = false;
    box.addEventListener("pointerdown", (e) => { if (e.button === 0) { held = { from: e.clientX, x: e.clientX, at: e.timeStamp }; dragged = false; goal = null; pace = 0; } });
    box.addEventListener("pointermove", (e) => {
      if (!held) return;
      if (!dragged) {
        if (Math.abs(e.clientX - held.from) < 6) return;
        dragged = true;
        box.setPointerCapture(e.pointerId);
        box.classList.add("dragged");
        held.x = e.clientX;
      }
      const by = held.x - e.clientX, dt = Math.max(1, e.timeStamp - held.at) / 1000;
      held.pace = (held.pace ?? 0) * 0.6 + (by / dt) * 0.4;
      held.x = e.clientX; held.at = e.timeStamp;
      x += by;
      draw();
    });
    const drop = (e) => {
      if (!held) return;
      if (dragged && !calm && e.timeStamp - held.at < 80) pace = Math.max(-2400, Math.min(2400, held.pace ?? 0));
      held = null;
      box.classList.remove("dragged");
      wake();
    };
    box.addEventListener("pointerup", drop);
    box.addEventListener("pointercancel", drop);
    box.addEventListener("click", (e) => { if (dragged) { e.preventDefault(); e.stopPropagation(); dragged = false; } }, true);
    box.addEventListener("dragstart", (e) => e.preventDefault());
    // Reached with the keyboard: brought to the middle.
    box.addEventListener("focusin", (e) => {
      box.scrollLeft = 0;
      if (!e.target.matches(":focus-visible")) return;
      const c = e.target.closest(".glass");
      if (c) { pace = 0; goal = c.offsetLeft - (box.clientWidth - c.offsetWidth) / 2; x = wrap(x); wake(); }
    });

    const out = el("div", "drift-box");
    out.append(svg, box, foot);
    return out;
  }

  window.shiny.drift = drift;
})();
