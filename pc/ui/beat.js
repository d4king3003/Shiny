// The way into desktop mode, at the foot of the sidebar: it comes forward and goes back with each blow of the music's
// bass, so it's noticed. Whatever window is in front, as long as Shiny can be seen.
(() => {
  const { invoke } = window.shiny;
  const key = document.getElementById("open-desk"), light = key.querySelector(".desk-light"), words = key.querySelector("strong");
  if (matchMedia("(prefers-reduced-motion: reduce)").matches) return;

  const playing = () => window.shiny.last?.playing && !document.getElementById("list").hidden && !document.hidden;
  let running = false, asking = false, last = 0, count = null, struck = 0, gap = 600;
  // How far forward it is and how fast it goes: a spring, struck at each blow, that comes back a little past its place.
  let at = 0, speed = 0;
  const STIFF = 210, DAMP = 13;
  function strike(strength, now) {
    speed += 9 + 11 * strength;
    struck = now;
  }
  function step(t) {
    const on = playing();
    // The music gone, it settles and then asks for nothing.
    if (!on && Math.abs(at) < 0.003 && Math.abs(speed) < 0.05) {
      running = false;
      count = null;
      at = speed = 0;
      key.classList.remove("live");
      words.style.transform = light.style.opacity = light.style.transform = "";
      return;
    }
    requestAnimationFrame(step);
    const dt = Math.min(0.05, (t - last) / 1000);
    last = t;
    if (on && !asking) {
      asking = true;
      invoke("kicks").then(([n, strength]) => {
        const now = performance.now();
        if (count != null && n !== count) {
          const since = now - struck;
          if (since > 300 && since < 1100) gap += (since - gap) * 0.3;
          strike(strength, now);
        }
        count = n;
      }).catch(() => {}).finally(() => { setTimeout(() => { asking = false; }, 12); });
    }
    // A stretch without bass: it keeps the count, softly.
    if (on && t - struck > Math.max(1300, gap * 2.2)) { strike(0, t); struck = t - Math.max(1300, gap * 2.2) + gap; }
    for (let n = 0; n < 4; n++) {
      speed += (-STIFF * at - DAMP * speed) * (dt / 4);
      at += speed * (dt / 4);
    }
    const x = Math.max(-0.35, Math.min(1.15, at));
    words.style.transform = `scale(${(1 + 0.2 * x).toFixed(4)})`;
    light.style.opacity = (0.6 + 0.4 * Math.max(0, x)).toFixed(3);
    light.style.transform = `scaleY(${(1 + 0.24 * Math.max(0, x)).toFixed(3)})`;
  }
  setInterval(() => {
    if (running || !playing()) return;
    running = true;
    key.classList.add("live");
    last = struck = performance.now();
    requestAnimationFrame(step);
  }, 300);
})();
