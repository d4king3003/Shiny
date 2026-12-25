// "Línea": the song as one drawing. A white line writes the words by hand on black, runs from each phrase's last
// letter into the next, and draws the passages without words between them, while the view follows the pen.
// Ported from Shiny for PC, which ported it from PODIUM (feature/nowplaying/line, GPL-3.0).
//
// The drawing depends only on the words, the song and the view's shape; a moment of the song is a place along it,
// so after a jump the pen goes back over its own route.
(() => {
  const { hypot, min, max, floor, ceil, abs, sin, cos, PI } = Math;
  const clamp = (v, a, b) => max(a, min(b, v));
  const LIFT = 0, LETTER = 1, HAIR = 2, FLOURISH = 3;
  /** How long the pen takes over each kind of line: a lift is quick. */
  const PACE = [0.25, 1, 0.8, 1];

  // --- The hand: a single-stroke script, on a grid of 100 to the em with y up. Each letter: how far it
  // advances, the way the pen arrives (degrees), and its strokes; those with * are drawn after leaving it.
  const HAND = {
    "a": [40, 70, "28,44 C 22,51 6,51 3,31 C 0,13 9,0 17,1 C 24,2 28,18 30,50 C 29,32 28,14 31,5 C 33,0 37,2 40,10"],
    "b": [34, 60, "3,16 C 10,42 22,88 15,98 C 10,105 2,96 3,72 C 4,48 4,22 5,3 C 9,-2 20,-1 25,10 C 30,22 28,42 20,46 C 15,48 12,44 16,42 C 20,41 27,44 34,45"],
    "c": [32, 60, "25,40 C 27,47 22,51 15,50 C 6,49 1,36 2,22 C 3,8 10,0 18,1 C 24,2 28,6 32,12"],
    "d": [42, 70, "28,44 C 22,51 6,51 3,31 C 0,13 9,0 17,1 C 24,2 30,30 32,100 C 31,60 29,20 32,5 C 34,0 39,2 42,10"],
    "e": [30, 30, "4,18 C 14,22 26,30 25,42 C 24,51 12,52 7,42 C 2,32 2,12 10,4 C 16,-1 24,1 30,10"],
    "f": [28, 65, "4,18 C 12,48 22,92 15,99 C 9,104 4,95 5,75 C 6,45 7,5 7,-36 C 7,-46 15,-46 15,-34 C 15,-18 12,-4 28,8"],
    "g": [36, 70, "28,44 C 22,51 6,51 3,31 C 0,13 9,0 17,1 C 24,2 28,18 30,50 C 30,20 30,-18 28,-34 C 26,-48 12,-46 12,-36 C 12,-24 24,-8 36,8"],
    "h": [36, 65, "4,16 C 12,44 22,88 15,98 C 10,105 3,96 4,74 C 5,50 5,25 5,2 C 6,25 10,46 21,47 C 30,48 30,36 30,22 C 30,10 30,2 36,8"],
    "i": [16, 75, "5,48 C 4,30 4,12 6,4 C 8,-1 12,1 16,9 | *4,63 L 7,69"],
    "j": [20, 75, "7,48 C 7,20 8,-10 7,-32 C 6,-46 -5,-44 -3,-32 C -1,-20 10,-6 20,8 | *6,63 L 9,69"],
    "k": [34, 65, "4,16 C 12,44 22,88 15,98 C 10,105 3,96 4,74 C 5,50 5,25 5,2 C 6,24 14,46 24,46 C 31,46 31,35 22,31 C 18,29 13,28 11,28 C 18,24 22,2 28,2 C 30,2 32,4 34,8"],
    "l": [18, 65, "4,16 C 12,44 20,90 14,99 C 9,105 3,96 4,74 C 5,50 4,14 7,4 C 9,-1 14,1 18,9"],
    "m": [50, 75, "4,47 C 4,30 4,10 4,1 C 5,25 9,46 15,47 C 21,48 22,36 22,24 L 22,1 C 23,25 27,46 34,47 C 40,48 41,36 41,24 C 41,10 41,2 50,8"],
    "n": [34, 75, "4,47 C 4,30 4,10 4,1 C 5,25 9,46 16,47 C 23,48 24,36 24,24 C 24,10 24,2 34,8"],
    "o": [32, 60, "19,49 C 10,50 3,38 3,24 C 3,8 10,0 16,1 C 23,2 27,14 27,28 C 27,42 22,50 16,48 C 12,46 14,42 20,44 C 24,45 28,46 32,46"],
    "p": [34, 70, "4,47 C 4,20 4,-10 4,-44 C 4,-10 5,20 8,34 C 12,46 26,50 28,32 C 30,14 20,0 12,2 C 9,3 8,5 9,6 C 16,4 26,4 34,8"],
    "q": [40, 70, "28,44 C 22,51 6,51 3,31 C 0,13 9,0 17,1 C 24,2 28,18 30,50 L 30,-38 C 30,-46 37,-44 37,-34 C 37,-20 32,-4 40,8"],
    "r": [28, 75, "4,47 C 4,30 4,10 4,1 C 5,24 10,46 20,47 C 23,47 25,46 27,43"],
    "s": [28, 60, "4,22 C 8,32 12,44 15,51 C 18,40 27,28 25,14 C 23,2 12,-1 5,4 C 3,6 4,8 7,7 C 14,4 22,2 28,8"],
    "t": [26, 80, "8,76 C 7,50 6,20 8,6 C 10,-1 15,1 19,8 | 0,49 C 8,51 18,51 26,49"],
    "u": [34, 75, "4,47 C 3,30 3,10 10,3 C 16,-2 24,4 26,20 L 27,48 C 26,30 26,10 28,4 C 30,0 32,2 34,8"],
    "v": [30, 70, "3,47 C 5,30 9,12 13,1 C 17,14 22,34 24,47 C 25,49 26,47 30,46"],
    "w": [44, 70, "3,47 C 5,30 8,12 11,1 C 14,14 17,30 21,40 C 24,30 27,14 31,1 C 34,14 37,34 38,47 C 39,49 40,47 44,46"],
    "x": [30, 50, "3,44 C 10,48 14,40 15,24 C 16,8 20,0 30,8 | *27,46 L 4,2"],
    "y": [34, 75, "4,47 C 3,30 3,10 10,3 C 16,-2 24,4 26,20 L 27,48 C 27,20 27,-10 25,-34 C 24,-46 12,-46 12,-36 C 12,-24 24,-10 34,8"],
    "z": [30, 60, "3,47 C 10,49 20,49 26,48 C 18,34 10,16 3,1 C 10,3 20,0 30,8"],
    "A": [58, 60, "2,1 C 12,32 20,62 27,90 C 34,62 42,30 49,6 C 51,0 54,0 58,5 | *13,36 C 24,38 34,38 44,36"],
    "B": [50, 85, "6,1 L 6,90 C 30,92 40,84 40,70 C 40,56 28,48 10,48 C 34,48 46,38 46,24 C 46,8 30,0 6,1 C 20,-2 36,-1 50,6"],
    "C": [46, 80, "44,78 C 38,88 30,91 24,90 C 10,88 2,66 2,44 C 2,18 14,0 28,1 C 36,2 42,6 46,12"],
    "D": [54, 85, "6,1 L 6,90 | 6,90 C 36,90 50,70 50,44 C 50,16 34,0 6,1 C 20,-2 40,0 54,6"],
    "E": [44, 80, "38,86 C 30,92 10,92 10,76 C 10,62 22,52 30,50 C 14,50 2,40 2,24 C 2,6 18,-2 30,1 C 36,2 40,5 44,10"],
    "F": [44, 10, "4,88 C 18,92 32,88 44,90 | 14,90 C 14,60 13,30 12,1 | 4,46 C 14,48 26,48 36,46"],
    "G": [52, 80, "46,76 C 40,88 30,91 24,90 C 10,88 2,66 2,44 C 2,18 14,0 28,1 C 40,2 46,14 46,38 | 32,40 C 40,40 46,40 52,40"],
    "H": [54, 85, "6,90 L 6,1 | 48,90 L 48,1 C 50,-1 52,1 54,6 | *6,46 L 48,46"],
    "I": [22, 10, "3,88 C 8,90 14,90 19,89 | 11,89 C 11,60 11,30 11,1 | 3,1 C 9,0 15,0 21,2"],
    "J": [40, 85, "30,90 L 30,10 C 30,-30 22,-44 14,-44 C 6,-44 4,-34 10,-24 C 18,-12 30,-2 40,8"],
    "K": [48, 85, "6,90 L 6,1 | 44,90 C 30,72 18,56 7,44 C 20,34 32,12 40,2 C 42,0 45,1 48,6"],
    "L": [44, 85, "8,90 C 8,60 8,30 8,1 C 20,1 32,1 44,2"],
    "M": [64, 80, "4,1 C 6,30 8,60 10,90 C 18,62 26,36 32,14 C 38,36 46,62 54,90 C 56,60 58,30 60,1 C 61,0 63,1 64,4"],
    "N": [54, 80, "5,1 C 5,30 5,60 6,90 C 18,60 32,30 46,1 C 46,30 47,60 48,90"],
    "O": [56, 80, "30,90 C 14,90 3,70 3,44 C 3,18 14,0 28,1 C 42,2 53,20 53,46 C 53,72 42,90 30,90 C 24,90 22,84 28,82 C 36,80 46,80 56,82"],
    "P": [48, 85, "6,88 C 30,92 44,84 44,68 C 44,52 30,46 6,46 | 6,90 C 6,60 6,30 6,4 C 7,-1 10,0 13,4"],
    "Q": [58, 80, "30,90 C 14,90 3,70 3,44 C 3,18 14,0 28,1 C 42,2 53,20 53,46 C 53,72 42,90 30,90 | 32,18 C 40,8 48,0 58,2"],
    "R": [48, 85, "6,1 L 6,90 C 30,92 42,84 42,68 C 42,52 30,46 8,46 C 22,40 34,10 42,2 C 44,0 46,1 48,6"],
    "S": [44, 80, "40,80 C 36,88 28,91 22,90 C 10,89 4,80 4,70 C 4,48 40,48 40,24 C 40,6 28,-1 18,0 C 10,1 4,6 2,12"],
    "T": [50, 10, "2,88 C 18,91 34,89 50,90 | 26,90 C 26,60 25,30 24,1 C 26,-1 30,0 34,6"],
    "U": [52, 80, "4,90 C 4,60 4,30 10,10 C 16,-2 36,-2 42,10 C 46,20 46,60 46,90 C 46,60 46,30 47,4 C 48,0 50,1 52,6"],
    "V": [50, 80, "2,90 C 10,60 18,30 25,1 C 32,30 40,60 48,90"],
    "W": [70, 80, "2,90 C 8,60 14,30 18,1 C 24,30 30,56 35,70 C 40,56 46,30 52,1 C 56,30 62,60 68,90"],
    "X": [52, 60, "2,90 C 16,60 32,30 44,4 C 46,0 49,0 52,5 | *46,90 L 2,1"],
    "Y": [48, 80, "2,90 C 8,72 16,56 24,46 C 32,56 40,72 46,90 | 24,46 L 24,1 C 26,-1 30,0 34,6"],
    "Z": [46, 10, "4,88 C 16,90 30,90 42,89 C 30,60 16,30 3,1 C 16,3 30,0 46,6"],
    "0": [40, 80, "20,80 C 8,80 2,60 2,40 C 2,18 8,0 20,0 C 32,0 38,18 38,40 C 38,62 32,80 20,80"],
    "1": [28, 60, "6,64 C 12,68 18,74 20,80 C 20,54 20,28 20,1"],
    "2": [40, 80, "4,64 C 6,76 14,80 20,80 C 30,80 36,72 36,62 C 36,44 12,24 3,1 C 16,2 28,1 40,2"],
    "3": [38, 60, "4,72 C 8,78 14,80 20,80 C 30,80 34,72 34,64 C 34,52 24,46 14,45 C 26,45 36,38 36,24 C 36,8 26,-1 18,0 C 10,0 4,4 2,10"],
    "4": [42, 80, "30,1 L 30,80 C 20,62 10,46 2,28 C 14,28 30,28 42,28"],
    "5": [38, 10, "34,80 C 24,80 14,80 8,80 C 7,66 6,54 6,46 C 12,52 18,52 22,52 C 32,52 36,40 36,26 C 36,10 26,0 18,0 C 10,0 4,4 2,10"],
    "6": [40, 80, "32,78 C 26,80 22,80 20,80 C 8,80 2,60 2,34 C 2,12 10,0 20,0 C 30,0 36,10 36,22 C 36,36 28,46 20,46 C 12,46 6,40 4,30"],
    "7": [38, 10, "2,80 C 14,80 26,80 38,80 C 28,56 20,30 14,1"],
    "8": [40, 80, "20,46 C 10,50 6,58 6,66 C 6,76 12,80 20,80 C 28,80 34,76 34,66 C 34,58 30,50 20,46 C 8,42 2,34 2,22 C 2,8 10,0 20,0 C 30,0 38,8 38,22 C 38,34 32,42 20,46"],
    "9": [40, 80, "36,56 C 34,70 28,80 20,80 C 10,80 4,70 4,58 C 4,46 12,38 20,38 C 30,38 36,48 36,58 C 36,40 34,20 30,1"],
    ".": [12, 0, "6,1 C 8,1 8,4 6,4 C 4,4 4,1 6,1"],
    ",": [12, 80, "7,4 C 7,0 6,-6 3,-10"],
    "'": [10, 80, "6,84 C 6,78 5,72 3,66"],
    "’": [10, 80, "6,84 C 6,78 5,72 3,66"],
    "‘": [10, 80, "5,66 C 3,72 4,78 6,84"],
    "\"": [18, 80, "6,84 C 6,78 5,72 4,66 | 14,84 C 14,78 13,72 12,66"],
    "“": [18, 80, "4,66 C 3,72 4,78 6,84 | 12,66 C 11,72 12,78 14,84"],
    "”": [18, 80, "6,84 C 6,78 5,72 4,66 | 14,84 C 14,78 13,72 12,66"],
    "!": [14, 80, "7,90 C 7,60 7,40 7,22 | 7,1 C 9,1 9,4 7,4 C 5,4 5,1 7,1"],
    "¡": [14, 80, "7,46 C 9,46 9,49 7,49 C 5,49 5,46 7,46 | 7,26 C 7,10 7,-10 7,-40"],
    "?": [36, 80, "4,72 C 6,84 14,90 20,90 C 30,90 34,82 34,72 C 34,56 18,50 18,24 | 18,1 C 20,1 20,4 18,4 C 16,4 16,1 18,1"],
    "¿": [36, 80, "18,46 C 20,46 20,49 18,49 C 16,49 16,46 18,46 | 18,26 C 18,0 2,-6 2,-20 C 2,-30 6,-38 16,-38 C 22,-38 30,-34 32,-22"],
    "-": [24, 0, "3,30 C 10,31 16,31 22,30"],
    "–": [32, 0, "3,30 C 12,31 22,31 30,30"],
    "—": [44, 0, "3,30 C 16,31 30,31 42,30"],
    ":": [12, 80, "6,40 C 8,40 8,43 6,43 C 4,43 4,40 6,40 | 6,1 C 8,1 8,4 6,4 C 4,4 4,1 6,1"],
    ";": [12, 80, "6,40 C 8,40 8,43 6,43 C 4,43 4,40 6,40 | 7,4 C 7,0 6,-6 3,-10"],
    "(": [20, 100, "16,92 C 6,74 2,50 2,30 C 2,10 6,-12 16,-30"],
    ")": [20, 80, "4,92 C 14,74 18,50 18,30 C 18,10 14,-12 4,-30"],
    "[": [20, 180, "16,92 L 6,92 L 6,-30 L 16,-30"],
    "]": [20, 0, "4,92 L 14,92 L 14,-30 L 4,-30"],
    "&": [48, 60, "44,2 C 30,20 14,44 10,60 C 6,76 12,86 20,86 C 28,86 32,78 30,70 C 28,60 18,52 10,44 C 2,36 2,22 6,12 C 12,0 30,0 44,30"],
    "/": [30, 75, "2,-10 L 28,92"],
    "+": [34, 90, "17,52 L 17,14 | 3,33 L 31,33"],
    "…": [36, 0, "6,1 C 8,1 8,4 6,4 C 4,4 4,1 6,1 | 18,1 C 20,1 20,4 18,4 C 16,4 16,1 18,1 | 30,1 C 32,1 32,4 30,4 C 28,4 28,1 30,1"],
  };
  const MARKS = {
    "\u0301": [true, "-2,6 L 6,16"],
    "\u0300": [true, "-6,16 L 2,6"],
    "\u0302": [true, "-7,6 L 0,15 L 7,6"],
    "\u030c": [true, "-7,15 L 0,6 L 7,15"],
    "\u0308": [true, "-6,9 L -5,13 | 5,9 L 6,13"],
    "\u0303": [true, "-8,8 C -4,15 0,8 3,11 C 5,13 7,13 8,14"],
    "\u030a": [true, "0,6 C 4,6 4,14 0,14 C -4,14 -4,6 0,6"],
    "\u0304": [true, "-7,10 L 7,10"],
    "\u0306": [true, "-6,14 C -4,6 4,6 6,14"],
    "\u0307": [true, "0,8 L 1,12"],
    "\u030b": [true, "-6,6 L -1,16 | 2,6 L 7,16"],
    "\u0327": [false, "0,0 C 5,-3 6,-9 -1,-12"],
    "\u0328": [false, "2,0 C -4,-4 -4,-12 4,-12"],
  };
  const WIDTH = 1.08, SLANT = 0.16, ASCENT = 1, DESCENT = 0.45, LETTER_GAP = 0.05, SPACE = 0.26;

  /** Adds the curve's points to [out] (not its first), until each piece is flat. */
  function cubic(out, x0, y0, x1, y1, x2, y2, x3, y3, tol, depth = 0) {
    const ux = 3 * x1 - 2 * x0 - x3, uy = 3 * y1 - 2 * y0 - y3, vx = 3 * x2 - 2 * x3 - x0, vy = 3 * y2 - 2 * y3 - y0;
    if (max(ux * ux, vx * vx) + max(uy * uy, vy * vy) <= 16 * tol * tol || depth >= 10) { out.push(x3, y3); return; }
    const x01 = (x0 + x1) / 2, y01 = (y0 + y1) / 2, x12 = (x1 + x2) / 2, y12 = (y1 + y2) / 2, x23 = (x2 + x3) / 2, y23 = (y2 + y3) / 2;
    const xa = (x01 + x12) / 2, ya = (y01 + y12) / 2, xb = (x12 + x23) / 2, yb = (y12 + y23) / 2, xm = (xa + xb) / 2, ym = (ya + yb) / 2;
    cubic(out, x0, y0, x01, y01, xa, ya, xm, ym, tol, depth + 1);
    cubic(out, xm, ym, xb, yb, x23, y23, x3, y3, tol, depth + 1);
  }

  /** The strokes of a path of L and C, flattened: {points, mark, lx, ly}, the last being the final control point. */
  const strokesOf = (path) => path.split("|").map((part) => {
    const t = part.trim(), n = t.match(/[LC]|-?\d+(?:\.\d+)?/g);
    let i = 0, lx, ly;
    const num = () => Number(n[i++]);
    let x = num(), y = num();
    const points = [x, y];
    lx = x; ly = y;
    while (i < n.length) {
      if (n[i++] === "L") { lx = x; ly = y; x = num(); y = num(); points.push(x, y); continue; }
      const [a, b, c, d, e, f] = [num(), num(), num(), num(), num(), num()];
      cubic(points, x, y, a, b, c, d, e, f, 0.3);
      lx = c; ly = d; x = e; y = f;
    }
    return { points, mark: t[0] === "*", lx, ly };
  });

  const unit = (x, y) => { const l = hypot(x, y); return l ? [x / l, y / l] : [1, 0]; };
  const way = (x, y) => unit(x * WIDTH + y * SLANT, -y);
  const known = new Map();

  /** A letter the hand writes, in ems with y down, or null. An accented one is its letter and the accent's strokes. */
  function glyph(ch) {
    if (known.has(ch)) return known.get(ch);
    const parts = HAND[ch] ? [ch] : [...ch.normalize("NFD")];
    const g = HAND[parts[0]] && parts.slice(1).every((m) => MARKS[m]) ? letter(parts[0], parts.slice(1)) : null;
    known.set(ch, g);
    return g;
  }
  function letter(base, accents) {
    const [advance, arrival, path] = HAND[base];
    let all = strokesOf(path);
    // An accent above an i or a j takes the place of its dot.
    if ("ij".includes(base) && accents.some((m) => MARKS[m][0])) all = all.filter((s) => !s.mark);
    if (accents.length) {
      const body = all.filter((s) => !s.mark).flatMap((s) => s.points), xs = body.filter((_, i) => !(i % 2)), ys = body.filter((_, i) => i % 2);
      const small = base === base.toLowerCase(), centre = (min(...xs) + max(...xs)) / 2;
      let above = (small ? 50 : max(90, ...ys)) + 4;
      for (const m of accents) {
        const [up, marks] = MARKS[m], dy = up ? above : 0;
        for (const s of strokesOf(marks)) all.push({ points: s.points.map((v, i) => v + (i % 2 ? dy : centre)), mark: true });
        if (up) above += 12;
      }
    }
    const exit = all.findLastIndex((s) => !s.mark), out = all[exit], p = out.points, a = (arrival * PI) / 180;
    const ex = p.at(-2) - out.lx, ey = p.at(-1) - out.ly;
    const strokes = all.map((s) => s.points.map((v, i, q) => (i % 2 ? -v / 100 : (v * WIDTH + q[i + 1] * SLANT) / 100)));
    return { advance: (advance * WIDTH) / 100, strokes, exit, arrive: way(cos(a), sin(a)), leave: ex || ey ? way(ex, ey) : [1, 0], joins: /\p{L}/u.test(base) };
  }

  /**
   * What the hand doesn't write (another script, a sign), traced around the system's own letters: drawn small out of
   * sight, and its edge followed. [slant] leans it like the hand.
   */
  function traced(text, slant, rtl) {
    const id = `${text}|${slant}`;
    if (known.has(id)) return known.get(id);
    const c = document.createElement("canvas"), g = c.getContext("2d", { willReadFrequently: true }), font = '92px "Segoe UI", sans-serif', pad = 12, base = 120;
    g.font = font;
    const wide = g.measureText(text).width, W = c.width = ceil(wide) + pad * 2, H = c.height = 170;
    g.font = font;
    g.fillText(text, pad, base);
    const data = g.getImageData(0, 0, W, H).data, ink = (x, y) => data[(y * W + x) * 4 + 3];
    // Each square of four dots that the edge crosses gives a piece, from the side it goes out by to the side it came in by.
    const next = new Map(), place = new Map();
    for (let y = 0; y < H - 1; y++) for (let x = 0; x < W - 1; x++) {
      const v = [ink(x, y), ink(x + 1, y), ink(x + 1, y + 1), ink(x, y + 1)], on = v.map((a) => a > 127);
      if (on[0] === on[1] && on[1] === on[2] && on[2] === on[3]) continue;
      const side = [(y * W + x) * 2, (y * W + x + 1) * 2 + 1, ((y + 1) * W + x) * 2, (y * W + x) * 2 + 1];
      const spot = (k) => { const a = v[k], b = v[(k + 1) % 4], f = (127.5 - a) / (b - a); return k === 0 ? [x + f, y] : k === 1 ? [x + 1, y + f] : k === 2 ? [x + 1 - f, y + 1] : [x, y + 1 - f]; };
      for (let k = 0; k < 4; k++) {
        if (!on[k] || on[(k + 1) % 4]) continue;
        let back = (k + 3) % 4;
        while (on[back]) back = (back + 3) % 4;
        next.set(side[k], side[back]);
        place.set(side[k], spot(k));
      }
    }
    const strokes = [];
    while (next.size) {
      const points = [];
      let at = next.keys().next().value;
      const first = place.get(at);
      while (next.has(at)) { const [x, y] = place.get(at); points.push((x - pad - (y - base) * slant) / 100, (y - base) / 100); const n = next.get(at); next.delete(at); at = n; }
      points.push((first[0] - pad - (first[1] - base) * slant) / 100, (first[1] - base) / 100);
      if (points.length > 12) strokes.push(points);
    }
    const edge = (p) => (rtl ? -max(...p.filter((_, i) => !(i % 2))) : min(...p.filter((_, i) => !(i % 2))));
    strokes.sort((a, b) => edge(a) - edge(b));
    const t = strokes.length ? { advance: max(0.2, wide / 100), strokes, exit: strokes.length - 1, arrive: [1, 0], leave: [1, 0], joins: false } : null;
    known.set(id, t);
    return t;
  }

  // --- Setting a phrase: rows no wider than there's room for, each a little to the right of the one above ------

  const ROW_PITCH = 1.42, ROW_INDENT = 0.22, MIN_SCALE = 0.42;
  const fromRight = (text) => /[\u0590-\u08ff\ufb1d-\ufdff\ufe70-\ufefc]/.test(text.match(/\p{L}/u)?.[0] ?? "");
  function letters(word, rtl) {
    const chars = [...word.normalize("NFC")];
    // Letters may join in other scripts: a word with one the hand doesn't write is traced whole.
    if (chars.some((c) => /\p{L}/u.test(c) && !glyph(c))) return [traced(word, 0, rtl)].filter(Boolean);
    return chars.map((c) => glyph(c) ?? (/\p{M}|\p{C}/u.test(c) ? null : traced(c, SLANT))).filter(Boolean);
  }
  function setPhrase(texts, left, top, wide, tall) {
    const rtl = fromRight(texts.join(" ")), words = texts.map((w) => letters(w, rtl));
    const wordWide = (g, s) => (g.reduce((n, x) => n + x.advance, 0) + LETTER_GAP * max(0, g.length - 1)) * s;
    const rowWide = (row, s) => row.reduce((n, w) => n + wordWide(words[w], s), 0) + SPACE * s * max(0, row.length - 1);
    const height = (n, s) => (ASCENT + (n - 1) * ROW_PITCH + DESCENT) * s;
    const wrap = (s) => {
      const rows = [];
      let row = [], used = 0;
      words.forEach((w, i) => {
        const own = wordWide(w, s), need = row.length ? used + SPACE * s + own : own;
        if (!row.length || need <= wide - rows.length * ROW_INDENT * s) { row.push(i); used = need; } else { rows.push(row); row = [i]; used = own; }
      });
      if (row.length) rows.push(row);
      return rows;
    };
    let scale = 1, rows = wrap(scale);
    while (scale > MIN_SCALE && (height(rows.length, scale) > tall || max(...rows.map((r) => rowWide(r, scale))) > wide)) { scale = max(MIN_SCALE, scale * 0.9); rows = wrap(scale); }
    const placed = [];
    let right = left;
    rows.forEach((row, r) => {
      const start = left + r * ROW_INDENT * scale, w = rowWide(row, scale), base = top + ASCENT * scale + r * ROW_PITCH * scale;
      let x = rtl ? start + w : start;
      row.forEach((i, k) => {
        if (k) x += SPACE * scale * (rtl ? -1 : 1);
        const from = rtl ? x - wordWide(words[i], scale) : x;
        let at = from;
        placed[i] = { row: r, glyphs: words[i].map((g, j) => {
          if (j) at += LETTER_GAP * scale;
          const p = g.strokes[g.exit], one = { g, x: at, y: base, s: scale, inX: at + g.strokes[0][0] * scale, inY: base + g.strokes[0][1] * scale, outX: at + p.at(-2) * scale, outY: base + p.at(-1) * scale };
          at += g.advance * scale;
          return one;
        }) };
        x = rtl ? from : at;
      });
      right = max(right, start + w);
    });
    const all = placed.flatMap((w) => w.glyphs);
    return { words: placed, left, top, right, bottom: top + height(rows.length, scale), first: all[0], last: all.at(-1) };
  }

  // --- The pen's route: points, what each piece between them draws, and the pen's time at each -------------------

  class Route {
    xs = []; ys = []; kinds = []; tau = [];
    get x() { return this.xs.at(-1); }
    get y() { return this.ys.at(-1); }
    get time() { return this.tau.at(-1) ?? 0; }
    lineTo(x, y, kind) {
      const n = this.xs.length;
      if (n) {
        const d = hypot(x - this.xs[n - 1], y - this.ys[n - 1]);
        if (!d) return;
        this.kinds.push(kind);
        this.tau.push(this.tau[n - 1] + d * PACE[kind]);
      } else this.tau.push(0);
      this.xs.push(x); this.ys.push(y);
    }
    moveTo(x, y) { this.lineTo(x, y, LIFT); }
    curveTo(a, b, c, d, x, y, kind) { const p = []; cubic(p, this.x, this.y, a, b, c, d, x, y, 0.004); for (let i = 0; i < p.length; i += 2) this.lineTo(p[i], p[i + 1], kind); }
    /** One smooth curve from where [from] was left to ([x], [y]), arriving along [arrive]. */
    connect(from, x, y, [ax, ay], kind) {
      const d = hypot(x - from.x, y - from.y);
      if (d < 1e-4) return;
      const k = clamp(d * 0.45, 0.02, 0.6);
      this.curveTo(from.x + from.dx * k, from.y + from.dy * k, x - ax * k, y - ay * k, x, y, kind);
    }
    /** To the next phrase's first letter: ahead, one bend; back to the left, through the clear space at [gap]. */
    toPhrase(from, to, gap) {
      if (to.x > from.x + 0.4) {
        const k = clamp(hypot(to.x - from.x, to.y - from.y) * 0.45, 0.1, 1.8);
        this.curveTo(from.x + from.dx * k, from.y + from.dy * k, to.x - to.dx * k, to.y - to.dy * k, to.x, to.y, FLOURISH);
        return;
      }
      gap = max(gap, from.y + 0.25);
      const p = [[from.x, from.y], [from.x + 0.42, (from.y + gap) / 2 + 0.05], [from.x - 0.05, gap], [to.x - 0.45, gap + 0.04], [to.x, to.y]];
      const down = unit(to.x - p[3][0], to.y - p[3][1]), end = unit(to.dx + down[0], to.dy + down[1]);
      const t = p.map((_, i) => (i === 0 ? [from.dx, from.dy] : i === 4 ? end : unit(p[i + 1][0] - p[i - 1][0], p[i + 1][1] - p[i - 1][1])));
      for (let i = 0; i < 4; i++) {
        const k = hypot(p[i + 1][0] - p[i][0], p[i + 1][1] - p[i][1]) * 0.38;
        this.curveTo(p[i][0] + t[i][0] * k, p[i][1] + t[i][1] * k, p[i + 1][0] - t[i + 1][0] * k, p[i + 1][1] - t[i + 1][1] * k, ...p[i + 1], FLOURISH);
      }
    }
    done() {
      this.length = this.time;
      this.left = this.top = Infinity;
      this.right = this.bottom = -Infinity;
      for (const x of this.xs) { this.left = min(this.left, x); this.right = max(this.right, x); }
      for (const y of this.ys) { this.top = min(this.top, y); this.bottom = max(this.bottom, y); }
      return this;
    }
    /** The piece where the pen is at its time [t], and how far along it. */
    piece(t) {
      let lo = 0, hi = this.tau.length - 1;
      while (hi - lo > 1) { const m = (lo + hi) >> 1; if (this.tau[m] <= t) lo = m; else hi = m; }
      const a = this.tau[lo], b = this.tau[hi];
      return [lo, b > a ? clamp((t - a) / (b - a), 0, 1) : 1];
    }
    at(t) {
      if (this.xs.length < 2) return [this.xs[0] ?? 0, this.ys[0] ?? 0, false];
      const [i, f] = this.piece(t);
      return [this.xs[i] + (this.xs[i + 1] - this.xs[i]) * f, this.ys[i] + (this.ys[i + 1] - this.ys[i]) * f, this.kinds[i] !== LIFT];
    }
  }

  // --- What the pen draws where there are no words ------------------------------------------------------------------

  /** Each enters at 0,0 heading right and leaves the same way, so they follow one another. [beads]: dots lit in passing. */
  function motif(path, beads = []) {
    const p = strokesOf(path)[0].points.map((v, i) => (i % 2 ? -v / 100 : v / 100)), far = [0];
    for (let i = 2; i < p.length; i += 2) far.push(far.at(-1) + hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1]));
    // Where it crosses itself, a glint as the pen closes the crossing.
    const glints = [], n = far.length, len = far[n - 1];
    for (let j = 1; j < n; j++) for (let i = 1; i < j - 1; i++) {
      const [x1, y1, x2, y2] = p.slice(i * 2 - 2, i * 2 + 2), [x3, y3, x4, y4] = p.slice(j * 2 - 2, j * 2 + 2), d = (x2 - x1) * (y4 - y3) - (y2 - y1) * (x4 - x3);
      if (!d) continue;
      const a = ((x3 - x1) * (y4 - y3) - (y3 - y1) * (x4 - x3)) / d, b = ((x3 - x1) * (y2 - y1) - (y3 - y1) * (x2 - x1)) / d;
      if (a <= 0.001 || a >= 0.999 || b <= 0.001 || b >= 0.999) continue;
      const at = (far[j - 1] + (far[j] - far[j - 1]) * b) / len;
      if (glints.every((g) => abs(g - at) >= 0.04)) glints.push(at);
    }
    return { p, len, wide: p.at(-2), exit: p.at(-1), beads, glints };
  }
  const SWOOP = motif("0,0 C 60,0 90,-50 150,-50 C 210,-50 230,-10 300,-10");
  const MOTIFS = [
    motif("0,0 C 25,30 55,30 80,0 C 105,-30 135,-30 160,0 C 175,18 195,20 210,12"),
    motif("0,0 C 40,0 72,26 64,56 C 58,80 26,76 32,48 C 38,22 76,4 120,6"),
    motif("0,0 C 40,-6 86,18 80,56 C 74,94 22,92 18,58 C 15,32 42,22 56,36 C 66,46 60,62 46,60 C 36,58 36,46 46,44 C 66,40 96,14 140,6"),
    motif("0,0 C 20,26 56,30 76,0 C 96,-30 134,-28 134,0 C 134,28 96,30 76,0 C 60,-24 40,-30 30,-14 C 24,-4 60,4 170,4"),
    motif("0,0 C 45,22 115,22 160,0", [0.14, 0.38, 0.62, 0.86]),
    motif("0,0 C 14,0 20,-2 24,-8 C 28,-16 46,-16 48,-8 C 50,2 34,8 28,2 C 24,-4 30,-12 40,-12 C 46,-12 50,-8 49,-2 C 48,4 38,6 34,2 C 33,0 40,-2 48,-2 L 50,72 C 56,62 74,56 72,36 C 71,26 66,22 62,18 C 76,10 96,2 120,2"),
    motif("0,0 C 12,0 20,-6 26,-10 C 32,-14 44,-12 44,-4 C 44,6 30,8 26,2 C 22,-4 32,-10 40,-8 L 44,-2 L 46,66 C 62,70 80,74 96,78 L 94,8 C 92,-2 80,-2 78,6 C 76,14 90,16 94,8 C 100,0 112,-2 140,0"),
    motif("0,0 C 40,0 70,50 100,50 C 124,50 128,20 108,14 C 86,8 70,40 92,58 C 110,72 140,30 170,10"),
  ];

  // --- The whole song as one drawing, down the paper on a diagonal --------------------------------------------------

  const VIEW = 6.6, MIN_BETWEEN = 240;

  /** Slopes for a curve through the keys that never runs back, so the pen changes pace smoothly between words. */
  function slopes(times, parts) {
    const n = times.length, d = [], m = Array(n).fill(0);
    for (let i = 0; i < n - 1; i++) { const s = times[i + 1] - times[i]; d.push(s <= 0 ? 0 : (parts[i + 1] - parts[i]) / s); }
    m[0] = d[0]; m[n - 1] = d[n - 2];
    for (let i = 1; i < n - 1; i++) m[i] = d[i - 1] <= 0 || d[i] <= 0 ? 0 : (d[i - 1] + d[i]) / 2;
    for (let i = 0; i < n - 1; i++) {
      if (d[i] <= 0) { m[i] = m[i + 1] = 0; continue; }
      const a = m[i] / d[i], b = m[i + 1] / d[i], h = a * a + b * b;
      if (h > 9) { const t = 3 / Math.sqrt(h); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]; }
    }
    return m;
  }

  /** [phrases]: {texts, starts, end}; [dice]: always the same numbers for the same seed. */
  function compose(phrases, length, seed, aspect, dice) {
    const tall = VIEW * clamp(aspect, 0.4, 3), sections = [];
    let pen = { x: 0, y: 0, dx: 0.94, dy: 0.34 }, before = null, until = 0;

    /** The motifs that fill [ms] without words, one after another from the pen, or none if it's short. */
    function chain(ms) {
      const room = (ms / 1000) * 0.9 - (before ? 2.6 : 1.4), placed = [];
      if (room < 0.8) return { placed };
      const rnd = dice(seed + sections.length * 7919);
      let used = 0, was = null, x = pen.x + 0.35, y = pen.y + 0.3, end = [x, y];
      while (used < room && placed.length < 400) {
        let m = SWOOP;
        if (placed.length % 6 !== 5) do m = MOTIFS[floor(rnd() * MOTIFS.length)]; while (m === was);
        const s = 0.85 + rnd() * 0.3;
        placed.push({ m, x, y, s });
        used += m.len * s + 0.35;
        was = m;
        y += m.exit * s + 0.12 + rnd() * 0.3;
        end = [x + m.wide * s, y];
        x = end[0] + 0.22;
      }
      return { placed, end };
    }

    function between(from, to, placed, target, gap, a, b) {
      const r = new Route(), beads = [], glints = [];
      r.moveTo(pen.x, pen.y);
      let at = pen;
      for (const { m, x, y, s } of placed) {
        r.connect(at, x, y, [1, 0], FLOURISH);
        const t0 = r.time;
        for (let i = 2; i < m.p.length; i += 2) r.lineTo(x + m.p[i] * s, y + m.p[i + 1] * s, FLOURISH);
        const span = r.time - t0;
        for (const [marks, out] of [[m.beads, beads], [m.glints, glints]]) for (const f of marks) out.push(t0 + span * f);
        const [dx, dy] = unit(m.p.at(-2) - m.p.at(-4), m.p.at(-1) - m.p.at(-3));
        at = { x: r.x, y: r.y, dx, dy };
      }
      if (target) r.toPhrase(at, target, gap);
      else {
        // The song's end: the line settles into a last small curl.
        const { x, y, dx, dy } = at;
        r.curveTo(x + dx * 0.3, y + dy * 0.3, x + 0.55, y + 0.05, x + 0.5, y - 0.12, FLOURISH);
        r.curveTo(x + 0.46, y - 0.24, x + 0.3, y - 0.2, x + 0.36, y - 0.08, FLOURISH);
      }
      r.done();
      // The route smoothed, for the view to lean toward.
      const n = clamp(ceil(r.length / 0.2) + 1, 2, 2000), raw = [], soft = [];
      for (let i = 0; i < n; i++) raw.push(r.at((r.length * i) / (n - 1)));
      for (let i = 0; i < n; i++) { const near = raw.slice(max(0, i - 7), i + 8); soft.push([near.reduce((s, p) => s + p[0], 0) / near.length, near.reduce((s, p) => s + p[1], 0) / near.length]); }
      to = max(from, to);
      sections.push({ route: r, phrase: false, start: from, end: to, times: [from, to], parts: [0, 1], a, b, soft, motifs: placed.length > 0, beads: beads.map((t) => [t, ...r.at(t)]), glints: glints.map((t) => [t, ...r.at(t)]) });
    }

    function write(ph, set, middle) {
      const r = new Route(), marks = [];
      let last = null, row = -1;
      for (const w of set.words) {
        const first = w.glyphs[0];
        if (!first) { marks.push(r.time); continue; }
        // Between words of a row the line carries on, thinner; for a new row the pen lifts.
        if (last && w.row === row) r.connect(last, first.inX, first.inY, first.g.arrive, HAIR); else r.moveTo(first.inX, first.inY);
        marks.push(r.time);
        row = w.row;
        w.glyphs.forEach((o, i) => {
          const p = w.glyphs[i - 1];
          if (p) { if (p.g.joins && o.g.joins) r.connect({ x: p.outX, y: p.outY, dx: p.g.leave[0], dy: p.g.leave[1] }, o.inX, o.inY, o.g.arrive, LETTER); else r.moveTo(o.inX, o.inY); }
          for (const s of o.g.strokes) {
            r.moveTo(o.x + s[0] * o.s, o.y + s[1] * o.s);
            for (let k = 2; k < s.length; k += 2) r.lineTo(o.x + s[k] * o.s, o.y + s[k + 1] * o.s, LETTER);
          }
          r.moveTo(o.outX, o.outY);
        });
        const e = w.glyphs.at(-1);
        last = { x: e.outX, y: e.outY, dx: e.g.leave[0], dy: e.g.leave[1] };
      }
      r.done();
      const ok = r.length > 0;
      sections.push({ route: r, phrase: true, start: ph.starts[0], end: ph.end, times: ok ? [...ph.starts, ph.end] : [ph.starts[0], ph.end], parts: ok ? [...marks.map((t) => t / r.length), 1] : [0, 1], a: middle, b: middle, last: marks.at(-1), beads: [], glints: [] });
      return last;
    }

    const eye = () => before?.middle ?? [pen.x + VIEW * 0.36, pen.y + tall * 0.3];
    for (const ph of phrases) {
      const { placed, end } = chain(max(0, ph.starts[0] - until));
      let left = before ? before.left + VIEW * 0.24 : pen.x + 0.8, top = before ? before.bottom + 0.55 : pen.y + 0.45;
      // After a drawing the phrase starts just ahead of it.
      if (end) { left = end[0] + 0.12; top = end[1] - 0.2; }
      const set = setPhrase(ph.texts, left, top, VIEW * 0.8, tall * 0.46), f = set.first, middle = [(set.left + set.right) / 2, (set.top + set.bottom) / 2];
      const target = f ? { x: f.inX, y: f.inY, dx: f.g.arrive[0], dy: f.g.arrive[1] } : { x: set.left, y: set.top + ASCENT, dx: 1, dy: 0 };
      between(until, ph.starts[0], placed, target, before ? (before.bottom + set.top) / 2 : set.top - 0.275, eye(), middle);
      pen = write(ph, set, middle) ?? target;
      before = { left: set.left, bottom: set.bottom, middle };
      until = ph.end;
    }
    const over = max(length || until + (phrases.length ? 12000 : 240000), until), { placed, end } = chain(over - until), from = eye();
    between(until, over, placed, null, 0, from, end ? [end[0] - VIEW * 0.12, end[1] - tall * 0.05] : from);
    for (const s of sections) s.pace = slopes(s.times, s.parts);
    return { sections, tall };
  }

  /** The place along the drawing at [ms]: a section's number and how much of it is drawn. */
  function cursor(sections, ms) {
    if (ms <= sections[0].start) return 0;
    let lo = 0, hi = sections.length - 1;
    while (lo < hi) { const m = (lo + hi + 1) >> 1; if (sections[m].start <= ms) lo = m; else hi = m - 1; }
    const { times: T, parts: P, pace: S, end } = sections[lo];
    if (ms >= end) return lo + 1;
    if (ms <= T[0]) return lo + P[0];
    let i = 0;
    while (i < T.length - 2 && T[i + 1] <= ms) i++;
    const span = T[i + 1] - T[i];
    if (span <= 0) return lo + min(0.999999, P[i + 1]);
    const t = (ms - T[i]) / span, t2 = t * t, t3 = t2 * t;
    const f = (2 * t3 - 3 * t2 + 1) * P[i] + (t3 - 2 * t2 + t) * span * S[i] + (-2 * t3 + 3 * t2) * P[i + 1] + (t3 - t2) * span * S[i + 1];
    // Never a whole section before its end.
    return lo + min(0.999999, clamp(f, P[i], P[i + 1]));
  }

  // --- Drawing it -----------------------------------------------------------------------------------------------------

  const grey = (k) => `rgb(${Array(3).fill(Math.round(255 * k)).join(" ")})`;
  // Every ink is opaque, so where lines cross nothing shows twice. By kind: [while it's the latest, once settled, width].
  const INK = { [LETTER]: [1, 0.5, 2.3], [HAIR]: [0.34, 0.2, 1.3], [FLOURISH]: [0.76, 0.36, 1.8] };
  const GLOW = [[4.4, 0.055], [2.2, 0.14]];

  /** [lines]: {words: [{text, start, end}]}; [seedText]: what makes this song's drawing its own. */
  function create(lines, { length, seedText, dice }) {
    const phrases = lines.filter((l) => l.words.length).map(({ words }) => ({ texts: words.map((w) => w.text.trim()), starts: words.map((w) => w.start), end: words.at(-1).end }));
    phrases.forEach((a, i) => {
      a.end = max(a.end, a.starts.at(-1));
      const b = phrases[i + 1];
      if (!b || b.starts[0] - a.end >= MIN_BETWEEN) return;
      // Sung right up to the next: it's finished a little sooner, so the line has a moment to get there.
      const last = a.starts.at(-1);
      a.end = max(last, min(b.starts[0], max(last + (a.end - last) / 2, b.starts[0] - MIN_BETWEEN)));
    });
    const seed = [...seedText].reduce((h, c) => Math.imul(h ^ c.charCodeAt(0), 16777619), 2166136261);
    const c = document.createElement("canvas"), g = c.getContext("2d");
    c.className = "sky";
    c.setAttribute("aria-label", "La letra, escrita a mano en una sola línea");
    let w = 0, h = 0, k = 1, shape = 0, song = null, drawn = new Map(), growing = null;
    let shown = null, travel = null, was = 0;

    const strokes = () => ({ [LETTER]: new Path2D(), [HAIR]: new Path2D(), [FLOURISH]: new Path2D() });
    /** Adds the route's pieces [a] to [b] to the paths of their kind. */
    function add(paths, r, a, b) {
      for (let i = a; i < b; i++) {
        const kind = r.kinds[i];
        if (kind === LIFT) continue;
        if (i === a || r.kinds[i - 1] !== kind) paths[kind].moveTo(r.xs[i], r.ys[i]);
        paths[kind].lineTo(r.xs[i + 1], r.ys[i + 1]);
      }
    }
    const whole = (i) => { if (!drawn.has(i)) { const p = strokes(), r = song.sections[i].route; add(p, r, 0, r.kinds.length); drawn.set(i, p); } return drawn.get(i); };

    /** Where the pen is drawn: at the music's place, or on its way there after a jump. */
    function follow(target, t, dt) {
      if (shown == null) { shown = target; was = t; return; }
      const jumped = abs(t - was - dt * 1000) > 600;
      was = t;
      if (jumped && abs(target - shown) > 1e-4) travel = { from: shown, at: 0, ms: min(900, 280 + abs(target - shown) * 60) };
      if (travel) {
        travel.at += dt * 1000;
        const f = travel.at / travel.ms;
        if (f < 1) { shown = travel.from + (target - travel.from) * (1 - (1 - f) ** 3); return; }
        travel = null;
      }
      shown = target;
    }

    function eye(s, f, px, py) {
      let [x, y] = s.a;
      if (!s.phrase) {
        const e = f * f * (3 - 2 * f), at = f * (s.soft.length - 1), i = clamp(floor(at), 0, s.soft.length - 2), t = at - i;
        x += (s.b[0] - x) * e; y += (s.b[1] - y) * e;
        const near = min(1, min(f, 1 - f) / 0.14), lean = s.motifs ? near * near * (3 - 2 * near) : 0.35 * sin(PI * f);
        x += (s.soft[i][0] + (s.soft[i + 1][0] - s.soft[i][0]) * t - x) * lean;
        y += (s.soft[i][1] + (s.soft[i + 1][1] - s.soft[i][1]) * t - y) * lean;
      }
      // The pen never leaves the view.
      return [clamp(x, px - VIEW * 0.4, px + VIEW * 0.4), clamp(y, py - song.tall * 0.4, py + song.tall * 0.4)];
    }

    /** The inked pieces of [r] between the pen's times [from] and [to]. */
    function stretch(r, from, to, only) {
      if (to <= 0 || r.xs.length < 2) return;
      const [a, fa] = r.piece(max(0, from)), [b, fb] = r.piece(min(to, r.length));
      g.beginPath();
      for (let i = a; i <= b; i++) {
        if (r.kinds[i] === LIFT || (only && r.kinds[i] !== only)) continue;
        const f0 = i === a ? fa : 0, f1 = i === b ? fb : 1, dx = r.xs[i + 1] - r.xs[i], dy = r.ys[i + 1] - r.ys[i];
        g.moveTo(r.xs[i] + dx * f0, r.ys[i] + dy * f0);
        g.lineTo(r.xs[i] + dx * f1, r.ys[i] + dy * f1);
      }
      g.stroke();
    }
    const disc = (x, y, r) => { g.beginPath(); g.arc(x, y, r, 0, 7); g.fill(); };

    function paint() {
      const all = song.sections, n = min(floor(shown), all.length - 1), f = shown >= all.length ? 1 : shown - n, s = all[n], r = s.route, pen = f * r.length;
      const [px, py, down] = r.at(pen), [cx, cy] = eye(s, f, px, py), scale = w / VIEW, high = h / scale, dot = 1 / scale;
      // The section being written grows piece by piece; after a step back it's begun again.
      const [reach, part] = r.xs.length > 1 ? r.piece(pen) : [0, 0];
      if (growing?.n !== n || growing.to > reach) growing = { n, to: 0, paths: strokes() };
      add(growing.paths, r, growing.to, reach);
      growing.to = reach;
      for (const i of drawn.keys()) if (i < n - 4 || i >= n) drawn.delete(i);

      g.setTransform(k, 0, 0, k, 0, 0);
      g.clearRect(0, 0, w, h);
      g.scale(scale, scale);
      g.translate(VIEW / 2 - cx, high / 2 - cy);
      g.lineCap = g.lineJoin = "round";
      let current = -1;
      for (let i = n; i >= 0 && current < 0; i--) if (all[i].phrase && (i < n || pen > 0)) current = i;
      const seen = [];
      for (let i = max(0, n - 4); i <= n; i++) {
        const b = all[i].route;
        if (i === n || !(b.right < cx - VIEW / 2 - 0.2 || b.left > cx + VIEW / 2 + 0.2 || b.bottom < cy - high / 2 - 0.2 || b.top > cy + high / 2 + 0.2)) seen.push(i);
      }
      const pathsOf = (i) => (i === n ? growing.paths : whole(i));
      const lit = (i) => (all[i].phrase ? i === current : i >= n - 1);
      const [ax, ay] = [r.xs[reach] ?? 0, r.ys[reach] ?? 0], tip = r.kinds[reach];
      const each = (i, act) => {
        for (const kind of [LETTER, HAIR, FLOURISH]) {
          act(kind);
          g.stroke(pathsOf(i)[kind]);
          if (i === n && kind === tip && part > 0) { g.beginPath(); g.moveTo(ax, ay); g.lineTo(px, py); g.stroke(); }
        }
      };
      // The glow of every line first, so none is ever under another's.
      for (const [wide, light] of GLOW) for (const i of seen) each(i, () => {
        g.lineWidth = (all[i].phrase ? 2.3 : 1.8) * wide * dot;
        g.strokeStyle = grey(light * (lit(i) ? 1 : 0.55) * (all[i].phrase ? 1 : 0.9));
      });
      for (const i of seen) each(i, (kind) => { const [on, off, wide] = INK[kind]; g.lineWidth = wide * dot; g.strokeStyle = grey(lit(i) ? on : off); });

      for (const i of seen) if (i >= n - 1) {
        const past = all[i].beads.filter(([t]) => i < n || t <= pen);
        past.forEach(([t, x, y], j) => { g.fillStyle = grey(i === n && j === past.length - 1 && pen - t < 0.7 ? 1 : 0.76); disc(x, y, 2 * dot); });
      }
      g.strokeStyle = g.fillStyle = "#fff";
      for (const [t, x, y] of s.glints) {
        const age = pen - t;
        if (age < 0 || age > 0.9) continue;
        const left = 1 - age / 0.9, long = 5 * dot * (0.4 + 0.6 * left);
        g.lineWidth = 1.3 * dot;
        g.beginPath(); g.moveTo(x - long, y); g.lineTo(x + long, y); g.moveTo(x, y - long); g.lineTo(x, y + long); g.stroke();
        disc(x, y, 2 * dot * left);
      }
      // As the pen leaves a phrase, a light runs across its last word.
      const p = all[n - 1];
      if (p?.phrase && pen < 1.1) { const head = p.last + (p.route.length - p.last + 0.35) * (pen / 1.1); g.lineWidth = 2.3 * dot; stretch(p.route, head - 0.35, head, LETTER); }
      if (pen <= 0 || pen >= r.length) return;
      if (down) { g.lineWidth = 1.8 * dot; stretch(r, pen - 0.14, pen); }
      const halo = g.createRadialGradient(px, py, 0, px, py, 12 * dot);
      for (const [at, a] of [[0, 0.46], [0.45, 0.14], [1, 0]]) halo.addColorStop(at, `rgba(255,255,255,${a})`);
      g.fillStyle = halo;
      disc(px, py, 12 * dot);
      g.fillStyle = "#fff";
      disc(px, py, 2.7 * dot);
    }

    return {
      node: c,
      step(t, dt) {
        if (c.clientWidth !== w || c.clientHeight !== h || devicePixelRatio !== k) {
          w = c.clientWidth; h = c.clientHeight; k = devicePixelRatio;
          c.width = w * k; c.height = h * k;
          // Rounded, so a few dots more or less don't make another drawing.
          const now = Math.round((h / max(1, w)) * 50) / 50;
          if (w && now !== shape) { shape = now; song = compose(phrases, length, seed, shape, dice); drawn.clear(); growing = null; }
        }
        if (!w || !song) return;
        follow(cursor(song.sections, t), t, dt);
        paint();
      },
      still: () => !travel,
    };
  }

  window.ShinyLine = { create };
})();
