// Shiny's marks, drawn on a 24 by 24 square. In a page's HTML, data-ic="name" puts one in.
(() => {
  const L = (d) => `<path d="${d}"/>`;
  const F = (d) => `<path class="f" d="${d}"/>`;
  const dot = (x, y, r) => `<circle class="s" cx="${x}" cy="${y}" r="${r}"/>`;
  const ring = (x, y, r) => `<circle cx="${x}" cy="${y}" r="${r}"/>`;
  const HEART = "M12 20C5 15.5 3 12 3 8.8 3 6 5 4.2 7.5 4.2 9.5 4.2 11.2 5.4 12 7c.8-1.6 2.5-2.8 4.5-2.8C19 4.2 21 6 21 8.8 21 12 19 15.5 12 20z";
  const EYE = L("M2.5 12Q12 1.5 21.5 12 12 22.5 2.5 12z") + ring(12, 12, 3.2);
  const MIC = `<rect class="s" x="9" y="2.5" width="6" height="12" rx="3"/>` + L("M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3.5");
  const HEAD = L("M4 13v-1a8 8 0 0 1 16 0v1") + `<rect class="s" x="3" y="12" width="5" height="8" rx="2"/><rect class="s" x="16" y="12" width="5" height="8" rx="2"/>`;
  const OFF = L("M4 3.5l16 17");
  const MARKS = {
    play: F("M6.5 3.8v16.4L20.5 12z"),
    pause: `<rect class="s" x="5.5" y="3.5" width="4.6" height="17" rx="1.4"/><rect class="s" x="13.9" y="3.5" width="4.6" height="17" rx="1.4"/>`,
    forward: F("M1.5 6v12L12 12z") + F("M12.2 6v12l10.5-6z"),
    back: F("M22.5 6v12L12 12z") + F("M11.8 6v12L1.3 12z"),
    repeat: L("M4 12v-2q0-3 3-3h12M16 4l3 3-3 3M20 12v2q0 3-3 3H5M8 14l-3 3 3 3"),
    heart: L(HEART),
    heartFull: `<path class="f" d="${HEART}"/>`,
    dots: dot(5, 12, 1.7) + dot(12, 12, 1.7) + dot(19, 12, 1.7),
    quote: L("M7 4h10q4 0 4 4v5q0 4-4 4h-4l-4.5 3.5V17H7q-4 0-4-4V8q0-4 4-4z") + dot(9.3, 9.6, 1.5) + dot(14.3, 9.6, 1.5) + L("M10.5 9.8 8.9 13.2M15.5 9.8l-1.6 3.4"),
    sliders: L("M6 4v16M12 4v16M18 4v16") + `<path style="stroke-width:3.4" d="M3.4 15h5.2M9.4 8h5.2M15.4 13h5.2"/>`,
    speaker: F("M3.5 9H7l5-4.2v14.4L7 15H3.5z") + L("M17.2 8.8a4.5 4.5 0 0 1 0 6.4M19.5 6.4a7.5 7.5 0 0 1 0 11.2"),
    search: `<g style="stroke-width:2.2">${ring(10.5, 10.5, 6.3)}${L("M15.2 15.2 20 20")}</g>`,
    ring: ring(12, 12, 9) + ring(12, 12, 4.8) + dot(12, 12, 1.6),
    collapse: L("M4.5 4.5 10 10M10.2 5v5.2H5M19.5 19.5 14 14M13.8 19v-5.2H19"),
    cards: `<rect x="7" y="4.5" width="10" height="15" rx="2"/>` + L("M3.5 7v10M20.5 7v10"),
    eye: EYE,
    eyeOff: EYE + L("M4 3.5l16 17"),
    refresh: L("M17.75 7.2A7.5 7.5 0 1 1 9.4 4.95M19.5 3.5 18 7.5 14 6.5"),
    lists: dot(4.5, 6, 1.5) + dot(4.5, 12, 1.5) + dot(4.5, 18, 1.5) + L("M9 6h11M9 12h11M9 18h11"),
    up: L("M6 15l6-6 6 6"),
    down: L("M6 9l6 6 6-6"),
    left: L("M15 5l-7 7 7 7"),
    close: L("M6.5 6.5l11 11M17.5 6.5l-11 11"),
    mic: MIC, micOff: MIC + OFF,
    head: HEAD, headOff: HEAD + OFF, chat: HEAD + dot(12, 14, 2),
    share: `<rect x="2.5" y="4.5" width="19" height="12.5" rx="2"/>` + L("M8 20.5h8M8.8 11.2 12 8l3.2 3.2M12 8.4V14"),
    leave: F("M2.5 14.5Q12 5.5 21.5 14.5L19 17.5 15.5 15.5V12.5Q12 11.3 8.5 12.5V15.5L5 17.5z"),
    grip: [6, 12, 18].map((y) => dot(9, y, 1.5) + dot(15, y, 1.5)).join(""),
    automix: ring(8.6, 12, 5.8) + ring(15.4, 12, 5.8),
    spark: F("M12 2.5c.5 6.1 3.4 9 9.5 9.5-6.1.5-9 3.4-9.5 9.5-.5-6.1-3.4-9-9.5-9.5 6.1-.5 9-3.4 9.5-9.5z"),
    outputs: `<rect x="6" y="2.5" width="12" height="19" rx="2.5"/>` + ring(12, 14.5, 3.6) + dot(12, 7, 1.3),
  };
  const icon = (name) => `<svg class="ic" viewBox="0 0 24 24" aria-hidden="true">${MARKS[name]}</svg>`;
  /** Puts a mark in [el], only when it isn't there already. */
  const setIcon = (el, name) => { if (el.dataset.ic !== name || !el.firstChild) { el.dataset.ic = name; el.innerHTML = icon(name); } };
  for (const el of document.querySelectorAll("[data-ic]")) el.innerHTML = icon(el.dataset.ic);
  window.ShinyIcons = { icon, setIcon };
})();
