'use strict';
/**
 * Draws a buddy: one 32x32 picture put together from its parts.
 *
 * The server draws, and every client paints the finished pixels it is given, so
 * all of them show the same buddy and new art needs no new app. The art itself is
 * data in art.js; frames.js strings pictures into the clips a client plays.
 *
 * How a picture is made:
 *  - A part is a list of shapes placed on an anchor point that the BODY defines
 *    (where its eyes, ears, tail, wings, hands and feet go), so any part fits any
 *    body. Parts are painted back to front. Nothing has an outline: a part leaves a
 *    one-pixel shadow on whatever is behind it, which keeps two parts of one colour
 *    apart, and nothing at all against the page.
 *  - A pixel is a role, one letter ("b" = the body's base colour), and the buddy's
 *    palette turns roles into colours.
 *  - A shape marked shaded is lit from the top left, using its colour's ramp.
 *  - Growing up scales the creature about the point between its feet. Its face never
 *    scales, which is what makes a hatchling big-eyed.
 *  - A part that would run off the canvas is moved over until it fits, and what it
 *    wears makes way for its face.
 *
 * Shapes are arrays, in coordinates relative to the part's anchor (a capital
 * letter means shaded):
 *   ["e", role, cx, cy, rx, ry, degrees]   filled ellipse, turned by degrees
 *   ["r", role, x, y, w, h, radius]        filled rounded rectangle
 *   ["p", role, x1, y1, x2, y2, ...]       filled polygon
 *   ["t", role, x1, y1, w1, x2, y2, w2...] a round stroke through points, each with its width
 *   ["l", role, x1, y1, x2, y2, ...]       a one-pixel line through points
 *   ["d", role, x1, y1, x2, y2, ...]       single pixels
 *   ["s", stamp, x, y]                     a stamp from art.js, centred on x, y; its size is fixed
 * The role "x" clears what the same part drew there (the hole in a handle).
 */

const ART = require('./art');

const SIZE = 32;
const CELLS = SIZE * SIZE;
/** Where it stands, under row 30, between its feet: the creature grows and shrinks about it. */
const FOOT = Object.freeze([16, 31]);
const STAGE_SCALE = Object.freeze({ hatchling: 0.72, fledgling: 0.86, grown: 1, elder: 1 });
/** Looking over an edge, which is where the ground is otherwise, it has the middle of its eyes on this row, and its chin on the edge. */
const EYES_OVER = 26;

const blank = () => new Array(CELLS).fill(null);
const half = (v) => Math.round(v * 2) / 2;
const mirrorRows = (rows) => rows.map((r) => [...r].reverse().join(''));

// --- shapes ----------------------------------------------------------------------

/** A part being drawn: its roles, which of them are shaded, and how far it reaches (off the canvas too). */
const newLayer = () => ({ cells: blank(), lit: new Array(CELLS).fill(false), left: SIZE, top: SIZE, right: -1, bottom: -1 });

function put(layer, x, y, role, shaded = false) {
  if (role !== 'x') {
    if (x < layer.left) layer.left = x;
    if (x > layer.right) layer.right = x;
    if (y < layer.top) layer.top = y;
    if (y > layer.bottom) layer.bottom = y;
  }
  if (x < 0 || y < 0 || x >= SIZE || y >= SIZE) return;
  const i = y * SIZE + x;
  layer.cells[i] = role === 'x' ? null : role;
  layer.lit[i] = shaded && role !== 'x';
}

/** Set the pixels whose centre passes [test], inside the box. */
function fillWhere(layer, x0, y0, x1, y1, test, role, shaded) {
  for (let y = Math.floor(y0) - 1; y <= Math.ceil(y1) + 1; y++) {
    for (let x = Math.floor(x0) - 1; x <= Math.ceil(x1) + 1; x++) if (test(x + 0.5, y + 0.5)) put(layer, x, y, role, shaded);
  }
}

function inPolygon(px, py, pts) {
  let inside = false;
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
    const [xi, yi] = pts[i];
    const [xj, yj] = pts[j];
    if ((yi > py) !== (yj > py) && px < ((xj - xi) * (py - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

function strokeLine(layer, a, b, role) {
  let x = Math.floor(a[0]);
  let y = Math.floor(a[1]);
  const x1 = Math.floor(b[0]);
  const y1 = Math.floor(b[1]);
  const dx = Math.abs(x1 - x);
  const dy = -Math.abs(y1 - y);
  const sx = x < x1 ? 1 : -1;
  const sy = y < y1 ? 1 : -1;
  let err = dx + dy;
  for (;;) {
    put(layer, x, y, role);
    if (x === x1 && y === y1) return;
    const e2 = 2 * err;
    if (e2 >= dy) { err += dy; x += sx; }
    if (e2 <= dx) { err += dx; y += sy; }
  }
}

/** The rows of a stamp; "." is see-through. */
function stampRows(name) {
  const rows = ART.stamps[name];
  if (!rows) throw new Error(`no stamp ${name}`);
  return rows;
}

/** Put a stamp's top left corner at (x0, y0). */
function stampAt(layer, rows, x0, y0) {
  rows.forEach((row, y) => { for (let x = 0; x < row.length; x++) if (row[x] !== '.') put(layer, x0 + x, y0 + y, row[x]); });
}

/** Draw one shape. (ox, oy) is the part's anchor on the canvas and k its scale. */
function draw(layer, op, ox, oy, k) {
  const kind = op[0].toLowerCase();
  const shaded = op[0] !== kind;
  const X = (x) => ox + x * k;
  const Y = (y) => oy + y * k;
  const points = (step) => {
    const out = [];
    for (let i = 2; i + step - 1 < op.length; i += step) out.push([X(op[i]), Y(op[i + 1]), step > 2 ? op[i + 2] * k : 0]);
    return out;
  };
  switch (kind) {
    case 'e': {
      const [, role, cx, cy, rx, ry, deg = 0] = op;
      const x = X(cx);
      const y = Y(cy);
      const a = rx * k;
      const b = ry * k;
      const cos = Math.cos((deg * Math.PI) / 180);
      const sin = Math.sin((deg * Math.PI) / 180);
      const w = deg ? Math.max(a, b) : a;
      const h = deg ? Math.max(a, b) : b;
      fillWhere(layer, x - w, y - h, x + w, y + h, (px, py) => {
        const u = (px - x) * cos + (py - y) * sin;
        const v = (py - y) * cos - (px - x) * sin;
        return (u / a) ** 2 + (v / b) ** 2 <= 1;
      }, role, shaded);
      return;
    }
    case 'r': {
      const [, role, rx, ry, w, h, radius = 0] = op;
      const l = X(rx);
      const t = Y(ry);
      const r = X(rx + w);
      const b = Y(ry + h);
      const rad = Math.min(radius * k, (r - l) / 2, (b - t) / 2);
      fillWhere(layer, l, t, r, b, (px, py) => {
        if (px < l || px > r || py < t || py > b) return false;
        if (rad <= 0) return true;
        const cx = Math.max(l + rad, Math.min(r - rad, px));
        const cy = Math.max(t + rad, Math.min(b - rad, py));
        return (px - cx) ** 2 + (py - cy) ** 2 <= rad ** 2;
      }, role, shaded);
      return;
    }
    case 'p': {
      const pts = points(2);
      const xs = pts.map((p) => p[0]);
      const ys = pts.map((p) => p[1]);
      fillWhere(layer, Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys), (px, py) => inPolygon(px, py, pts), op[1], shaded);
      return;
    }
    case 't': {
      const pts = points(3);
      for (let i = 0; i < Math.max(1, pts.length - 1); i++) {
        const [ax, ay, aw] = pts[i];
        const [bx, by, bw] = pts[i + 1] || pts[i];
        const len = (bx - ax) ** 2 + (by - ay) ** 2;
        const reach = Math.max(aw, bw, 1) / 2;
        fillWhere(layer, Math.min(ax, bx) - reach, Math.min(ay, by) - reach, Math.max(ax, bx) + reach, Math.max(ay, by) + reach, (px, py) => {
          const at = len ? Math.max(0, Math.min(1, ((px - ax) * (bx - ax) + (py - ay) * (by - ay)) / len)) : 0;
          const r = Math.max(1, aw + (bw - aw) * at) / 2;
          return (px - ax - (bx - ax) * at) ** 2 + (py - ay - (by - ay) * at) ** 2 <= r * r;
        }, op[1], shaded);
      }
      return;
    }
    case 'l': {
      const pts = points(2);
      if (pts.length === 1) strokeLine(layer, pts[0], pts[0], op[1]);
      for (let i = 0; i + 1 < pts.length; i++) strokeLine(layer, pts[i], pts[i + 1], op[1]);
      return;
    }
    case 'd': {
      for (const [x, y] of points(2)) put(layer, Math.floor(x), Math.floor(y), op[1]);
      return;
    }
    case 's': {
      const rows = stampRows(op[1]);
      stampAt(layer, rows, Math.round(X(op[2]) - rows[0].length / 2), Math.round(Y(op[3]) - rows.length / 2));
      return;
    }
    default: throw new Error(`unknown shape ${op[0]}`);
  }
}

// --- layers ----------------------------------------------------------------------

/** Light the shaded pixels from the top left, across their own bounds. */
function light({ cells, lit }) {
  let x0 = SIZE;
  let y0 = SIZE;
  let x1 = -1;
  let y1 = -1;
  for (let i = 0; i < CELLS; i++) if (lit[i]) {
    const x = i % SIZE;
    const y = (i - x) / SIZE;
    if (x < x0) x0 = x;
    if (x > x1) x1 = x;
    if (y < y0) y0 = y;
    if (y > y1) y1 = y;
  }
  if (x1 < 0) return;
  const cx = (x0 + x1 + 1) / 2;
  const cy = (y0 + y1 + 1) / 2;
  const hw = (x1 - x0 + 1) / 2;
  const hh = (y1 - y0 + 1) / 2;
  const small = Math.min(hw, hh) < 3;
  for (let i = 0; i < CELLS; i++) if (lit[i]) {
    const ramp = ART.ramps[cells[i]];
    if (!ramp) throw new Error(`role ${cells[i]} has no ramp to shade with`);
    const u = ((i % SIZE) + 0.5 - cx) / hw;
    const v = (Math.floor(i / SIZE) + 0.5 - cy) / hh;
    // Shade is a crescent on the far side; the highlight is a short stroke along the near edge.
    const along = (u + 0.42 - (v + 0.52)) / Math.SQRT2;
    const across = (u + 0.42 + (v + 0.52)) / Math.SQRT2;
    if ((u + 0.2) ** 2 + (v + 0.34) ** 2 > 1.12) cells[i] = ramp[2];
    else if (!small && (along / 0.36) ** 2 + (across / 0.17) ** 2 < 1) cells[i] = ramp[0];
  }
}

function flipped(layer) {
  const out = newLayer();
  for (let y = 0; y < SIZE; y++) for (let x = 0; x < SIZE; x++) {
    out.cells[y * SIZE + SIZE - 1 - x] = layer.cells[y * SIZE + x];
    out.lit[y * SIZE + SIZE - 1 - x] = layer.lit[y * SIZE + x];
  }
  return out;
}

/** Ragged edges: a hatchling's down stands out from its body here and there. */
function downy(layer) {
  const from = layer.cells.slice();
  for (let y = 1; y < SIZE - 1; y++) for (let x = 1; x < SIZE - 1; x++) {
    const i = y * SIZE + x;
    // The same on both sides, so it stays the same creature seen from either.
    if (from[i] !== null || (Math.min(x, SIZE - 1 - x) * 2 + y) % 3) continue;
    const next = from[i + 1] || from[i - 1] || from[i + SIZE];
    if (next) layer.cells[i] = next === 'h' ? 'b' : next;
  }
}

/** Which pixels a finished layer fills, and which lie right beside it. */
function finish(layer) {
  const { cells } = layer;
  const fill = [];
  const rim = [];
  for (let i = 0; i < CELLS; i++) {
    if (cells[i] !== null) { fill.push(i); continue; }
    const x = i % SIZE;
    if ((x > 0 && cells[i - 1] !== null) || (x < SIZE - 1 && cells[i + 1] !== null)
      || (i >= SIZE && cells[i - SIZE] !== null) || (i < CELLS - SIZE && cells[i + SIZE] !== null)) rim.push(i);
  }
  return { cells, fill, rim };
}

/** How far a span has to move to lie within [lo, hi]. One too long for it starts at lo. */
const nudge = (from, to, lo, hi) => (from < lo ? lo - from : to > hi ? Math.max(hi - to, lo - from) : 0);

/**
 * A part's pixels.
 * @param spec { ops, at: [x, y] on the canvas, scale,
 *   margin  keep it this far inside the canvas, moving it over if it has to (null: let it run off)
 *   side    'both' draws the left and flips it, so the two match exactly; 'right' is only the flipped one
 *   down    a hatchling's ragged edge }
 */
function makeLayer({ ops, at, scale, margin = null, side = 'left', down = false }) {
  const drawn = (dx, dy) => {
    const layer = newLayer();
    for (const op of ops) draw(layer, op, at[0] + dx, at[1] + dy, scale);
    return layer;
  };
  let layer = drawn(0, 0);
  if (margin !== null) {
    const dx = nudge(layer.left, layer.right, margin, SIZE - 1 - margin);
    const dy = nudge(layer.top, layer.bottom, margin, SIZE - 1 - margin);
    if (dx || dy) layer = drawn(dx, dy);
  }
  if (side === 'right') layer = flipped(layer);
  if (side === 'both') {
    const other = flipped(layer);
    light(other);
    light(layer);
    for (let i = 0; i < CELLS; i++) if (layer.cells[i] === null) layer.cells[i] = other.cells[i];
  } else light(layer);
  if (down) downy(layer);
  return finish(layer);
}

/**
 * What one buddy's pictures share. Most parts are the same from frame to frame, so
 * pass the same memo to every roles() call for one sheet and each is drawn once.
 */
const newMemo = () => ({ layers: new Map(), made: new Map() });

function layerFor(memo, spec) {
  const key = `${spec.at}|${spec.scale}|${spec.margin}|${spec.side}|${spec.down}`;
  let byKey = memo.layers.get(spec.ops);
  if (!byKey) memo.layers.set(spec.ops, byKey = new Map());
  let layer = byKey.get(key);
  if (!layer) byKey.set(key, layer = makeLayer(spec));
  return layer;
}

/** Shapes that depend on the body or on a number are made once per memo. */
function shapes(memo, ops, arg, key) {
  if (typeof ops !== 'function') return ops;
  let byKey = memo.made.get(ops);
  if (!byKey) memo.made.set(ops, byKey = new Map());
  if (!byKey.has(key)) byKey.set(key, ops(arg));
  return byKey.get(key);
}

/**
 * Paint a layer over the canvas: its shadow on what is already there, then itself.
 * A marking, a face and a glow cast none; a glow may have a warmer edge of its own.
 */
function paint(canvas, layer, { shadow = true, edge = null, clip = null, up = 0 } = {}) {
  const move = up * SIZE;
  for (const i of layer.rim) {
    const at = i - move;
    if (at < 0) continue;
    if (edge) canvas[at] = edge;
    else if (shadow && canvas[at] !== null) canvas[at] = ART.shadows[canvas[at]] || canvas[at];
  }
  for (const i of layer.fill) if (i >= move && (!clip || clip[i] !== null)) canvas[i - move] = layer.cells[i];
}

// --- the creature ------------------------------------------------------------------

/** A part's art. One this version does not know (a buddy from a newer one) is drawn as the slot's plainest. */
function partArt(slot, look) {
  const all = ART.parts[slot];
  const part = look.parts[slot];
  return all[part && part.id] || all[Object.keys(all)[0]];
}

/**
 * Where a body's anchors are on the canvas at this scale. The face never scales, so on a
 * small body it needs more room than its anchors leave: what it wears or grows on its
 * head makes way for it, brows included.
 */
function place(body, scale, lift, mouthRows) {
  const on = ([x, y]) => [half(FOOT[0] + (x - FOOT[0]) * scale), half(FOOT[1] + (y - FOOT[1]) * scale)];
  const P = Object.fromEntries(Object.entries(body.anchors).map(([name, at]) => [name, on(at)]));
  const [ex, ey] = P.eyes;
  // The body is drawn in canvas coordinates; rounding its place would put it off centre.
  P.body = [FOOT[0] * (1 - scale), FOOT[1] * (1 - scale)];
  P.apart = Math.max(body.anchors.eyes[2] * scale, 3);
  P.mouthTop = Math.max(Math.round(P.mouth[1] - mouthRows / 2), Math.round(ey) + (scale < 0.8 ? 2 : 1));
  P.hat = on([body.anchors.top[0], body.anchors.top[1] - lift]);
  P.hat[1] = Math.min(P.hat[1], half(ey - 3.5 - 2.8 * scale));
  P.top[1] = Math.min(P.top[1], half(ey - 3.6 - 2.4 * scale));
  P.brow[1] = Math.min(P.brow[1], ey - 5);
  P.neck[1] = Math.max(P.neck[1], half(P.mouthTop + 3 + 1.4 * scale));
  return { ...P, ex, ey };
}

/** Take one row out at [row] and let everything above settle by one: a breath. */
function settle(canvas, row) {
  for (let i = (row + 1) * SIZE - 1; i >= SIZE; i--) canvas[i] = canvas[i - SIZE];
  canvas.fill(null, 0, SIZE);
}

/** Move everything up by [n] rows, starting at [row] (that row is drawn again below, not lost). */
function raise(canvas, n, row = SIZE) {
  for (let i = 0; i < (row - n) * SIZE; i++) canvas[i] = canvas[i + n * SIZE];
  if (row === SIZE) canvas.fill(null, (SIZE - n) * SIZE);
}

/** Let everything down by [n] rows. What goes under the canvas is gone. */
function lower(canvas, n) {
  canvas.copyWithin(n * SIZE, 0, CELLS - n * SIZE);
  canvas.fill(null, 0, n * SIZE);
}

/** Lean what stands on the ground to one side: the higher a row, the further it moves. */
function tilt(canvas, to) {
  const from = canvas.slice();
  canvas.fill(null);
  for (let y = 0; y < SIZE; y++) {
    const dx = to * Math.max(0, Math.round((FOOT[1] - y) * 0.12));
    for (let x = Math.max(0, dx); x < Math.min(SIZE, SIZE + dx); x++) canvas[y * SIZE + x] = from[y * SIZE + x - dx];
  }
}

/** Empty rows above the picture. */
function headroom(canvas) {
  const i = canvas.findIndex((c) => c !== null);
  return i < 0 ? SIZE : Math.floor(i / SIZE);
}

/**
 * The buddy as 1024 role letters, row by row (null where it is see-through).
 *
 * @param look { parts: { slot: { id } }, shimmer }   (state.js looks, or a genome)
 * @param o {
 *   stage, mood, pose, outfit, dressed, sign   what state.view() gives a client
 *   festive           what it has on its head on a special day (art.js festive)
 *   warns: 'hand' | 'back'   something is wrong on the server: it holds up a sign with that on it, or has put it up behind it
 *   shell: bool       it hatched today and still wears the top of its shell
 *   breath: bool      the settled half of a breath
 *   blink: bool       eyes shut for a moment
 *   tall: bool        stretched up by a row
 *   step: 0 | 1 | 2   standing, left foot up, right foot up
 *   beat: 0 | 1       which half of a two-beat prop (a hammer up, a hammer down)
 *   wave: bool        a raised hand
 *   tail, ears, wings: px   how far that part has moved up (a flick, a flap)
 *   over: bool        it looks over an edge: seen from its chin up, with its paws on that
 *   up: px            and has hopped this far up behind it
 *   gleam: n          where a shimmer's band of light is
 * }
 * @param memo newMemo(), shared by the pictures of one sheet
 */
function roles(look, o = {}, memo = newMemo()) {
  const scale = STAGE_SCALE[o.stage] || 1;
  const face = ART.moods[ART.faces[o.pose] || o.mood] || ART.moods.content;
  const body = partArt('body', look);
  const feet = partArt('feet', look);
  const outfit = ART.wardrobe[o.outfit];
  const head = outfit && outfit.covers ? {} : partArt('head', look);
  const mouth = stampRows(`mouth_${face.mouth}`);
  const P = place(body, scale, head.lift || 0, mouth.length);
  const canvas = blank();

  /** A glow casts no shadow, and may have an edge of its own. */
  const cast = (p) => ({ shadow: !p.glow, edge: p.edge });
  const add = (ops, at, { side, down, k = scale, ...how } = {}) => {
    // Markings are cut to the body; everything else stays a pixel clear of the canvas edge.
    const margin = how.clip ? null : how.edge ? 2 : 1;
    const layer = layerFor(memo, { ops, at, scale: k, margin, side, down });
    paint(canvas, layer, how);
    return layer;
  };
  const addPart = (slot, anchor) => {
    const p = partArt(slot, look);
    if (p.ops) add(p.ops, P[anchor], { side: p.mirror ? 'both' : 'left', ...cast(p), up: o[slot] || 0 });
  };
  const addFeet = () => {
    if (!feet.ops) return;
    const at = P[feet.anchor || 'feet'];
    add(feet.ops, at, { side: 'left', up: o.step === 1 ? 1 : 0 });
    if (feet.mirror) add(feet.ops, at, { side: 'right', up: o.step === 2 ? 1 : 0 });
  };

  // What it wears: its outfit, which is a helmet or nothing, its shell on its first day, what its person has picked, and the
  // hat of a special day. On a shared spot the later one wins, but for what goes over all the others.
  const spots = new Map();
  for (const w of [outfit, o.shell && ART.extras.shell, ART.wardrobe[o.dressed], ART.wardrobe[o.festive], outfit && outfit.alone && outfit]) if (w) spots.set(w.spot, w);
  for (const spot of (outfit && outfit.alone) || []) spots.delete(spot);
  const worn = [...spots.values()];
  const fit = { neck: body.anchors.neck[2], brow: body.anchors.brow[2], below: (SIZE - 1 - P.neck[1]) / scale };
  const wear = (w, ops) => add(shapes(memo, ops, fit, fit.below), P[w.anchor], cast(w));

  // Behind the body.
  for (const w of worn) if (w.behind) wear(w, w.behind);
  addPart('wings', 'wing');
  addPart('tail', 'tail');
  addPart('ears', 'ear');
  if (o.warns === 'back') add(ART.props.trouble.ops.slice(0, -1), P.hand, { side: 'right', k: 1 });
  if (body.feetUnder) addFeet();

  // The body and its markings.
  const clip = add(body.ops, P.body, { down: o.stage === 'hatchling' }).cells;
  if (body.marks) add(body.marks, P.body, { shadow: false, clip });
  const pattern = partArt('pattern', look);
  if (pattern.ops && !body.unmarked) add(pattern.ops, P.belly, { shadow: false, clip });
  for (const ops of body.over || []) add(ops, P.body);
  if (!body.feetUnder) addFeet();
  if (head.ops) add(head.ops, P.top, cast(head));

  drawFace(canvas, P, { face, mouth, elder: o.stage === 'elder', blink: o.blink, eyes: partArt('eyes', look).stamp, glasses: worn.some((w) => w.glasses) });
  for (const w of worn) if (w.front) wear(w, w.front);

  // What it holds: what its mood shows, its tool, a raised hand.
  for (const name of [o.warns === 'hand' && 'trouble', ...(o.bare ? [] : face.props), ART.poses[o.pose], o.wave && 'wave']) {
    const p = ART.props[name];
    if (p) add(shapes(memo, p.beats ? p.beats[(o.beat || 0) % p.beats.length] : p.ops, o, o.sign), P[p.anchor], { k: p.tool && scale < 0.8 ? scale : 1, ...cast(p) });
  }

  const waist = Math.round(FOOT[1] - 6 * scale);
  if (o.breath) settle(canvas, waist);
  // Raised ears may have the top row already; then only they go up.
  if (o.tall) raise(canvas, Math.min(1, headroom(canvas)), waist);
  const floats = Math.min(feet.hover || 0, headroom(canvas));
  if (floats) raise(canvas, floats);
  if (feet.ground) {
    const { cells, fill } = layerFor(memo, { ops: feet.ground, at: P.base, scale, margin: 1 });
    for (const i of fill) if (canvas[i] === null) canvas[i] = cells[i];
  }
  if (o.over) {
    lower(canvas, Math.max(0, EYES_OVER - Math.round(P.ey) + floats - (o.up || 0)));
    // One that floats has the plainest of paws, as it needs some to hold on with.
    const { ops } = feet.mirror ? feet : ART.parts.feet.stubby;
    for (const [side, step] of [['left', 1], ['right', 2]]) paint(canvas, layerFor(memo, { ops, at: [P.hand[0] + 1, FOOT[1]], scale, margin: null, side }), { up: o.step === step ? 1 : 0 });
    // Under the edge there is nothing of it.
    canvas.fill(null, FOOT[1] * SIZE);
  }
  if (look.shimmer) gleam(canvas, o.gleam || 0);
  return canvas;
}

/**
 * The face. It never scales, only its place does. Light falls from one side, so the
 * glint is on the same side of both eyes; everything else is a mirrored pair.
 */
function drawFace(canvas, { ex, ey, apart, mouth: [mx], mouthTop }, { face, mouth, elder, blink, eyes, glasses }) {
  const layer = newLayer();
  const skin = canvas[Math.round(ey) * SIZE + Math.round(ex)] || 'b';
  const pair = (name, { dy = 0, out = 0, same = false, top } = {}) => {
    const rows = stampRows(name).map((row) => row.replace(/_/g, skin));
    const w = rows[0].length;
    const x0 = Math.round(ex - apart - out - w / 2);
    const y0 = top === undefined ? Math.round(ey + dy - rows.length / 2) : top;
    stampAt(layer, rows, x0, y0);
    stampAt(layer, same ? rows : mirrorRows(rows), 2 * ex - x0 - w, y0);
  };

  pair('blush', { dy: 3, out: 2 });
  if (blink && face.eyes !== 'eyeSleep') pair('eyeShut', { dy: 0.5 });
  else if (face.eyes === 'own') pair(eyes, { same: true });
  else pair(face.eyes, { dy: 0.5, same: face.eyes === 'eyeWide' });
  if (face.brow) {
    const own = stampRows(eyes);
    pair(`${face.brow}${own[0].length > 4 ? 5 : 4}`, { top: Math.round(ey - own.length / 2) - 1 });
  }
  if (elder) {
    pair('elderBrow', { dy: -4 });
    const beard = newLayer();
    for (const op of ART.extras.beard) draw(beard, op, mx, mouthTop + 1, 1);
    light(beard);
    paint(canvas, finish(beard));
  }
  if (glasses) {
    pair('glass');
    for (let x = Math.ceil(ex - apart + 3); x < ex + apart - 3; x++) put(layer, x, Math.floor(ey) - 1, 'N');
  }
  stampAt(layer, mouth, Math.round(mx - mouth[0].length / 2), mouthTop);
  paint(canvas, finish(layer), { shadow: false });
}

/** A shimmering buddy: a band of light that crosses it, one ramp step brighter, and a glint or two. */
function gleam(canvas, n) {
  for (let i = 0; i < CELLS; i++) {
    const d = (i % SIZE) + Math.floor(i / SIZE) - n;
    if (d >= 0 && d < 3 && ART.brighter[canvas[i]]) canvas[i] = ART.brighter[canvas[i]];
  }
  for (const [x, y, from] of ART.extras.glints) {
    if (n < from || n >= from + 12) continue;
    for (const [dx, dy] of [[0, 0], [1, 0], [-1, 0], [0, 1], [0, -1]]) canvas[(y + dy) * SIZE + x + dx] = dx || dy ? 'f' : 'w';
  }
}

/**
 * The buddy's egg: its colours and markings are the buddy's own, and nothing else shows.
 * @param o { lean: -1 | 0 | 1, crack: 0..3, gleam }
 */
function eggRoles(look, o = {}, memo = newMemo()) {
  const canvas = blank();
  const { egg } = ART;
  const add = (ops, how) => {
    const layer = layerFor(memo, { ops, at: [0, 0], scale: 1 });
    paint(canvas, layer, how);
    return layer;
  };
  const clip = add(egg.shell).cells;
  add(egg.marks[look.parts.pattern && look.parts.pattern.id] || egg.marks.plain, { shadow: false, clip });
  if (o.crack) add(egg.cracks[Math.min(o.crack, egg.cracks.length) - 1], { shadow: false, clip });
  if (o.lean) tilt(canvas, o.lean);
  if (look.shimmer) gleam(canvas, o.gleam || 0);
  return canvas;
}

// --- colours and frames -------------------------------------------------------------

/** Mix colour a towards colour b by t. */
function mix(a, b, t) {
  const at = (c, i) => parseInt(c.slice(i, i + 2), 16);
  return `#${[1, 3, 5].map((i) => Math.round(at(a, i) + (at(b, i) - at(a, i)) * t).toString(16).padStart(2, '0')).join('')}`;
}

/** Role letter -> colour, for one buddy. An elder's own colours have weathered. */
function paletteOf(look, stage) {
  const { palettes, fixed, weathered } = ART;
  const id = look.parts.palette && look.parts.palette.id;
  const own = { ...(palettes[id] || palettes.slate) };
  if (stage === 'elder') for (const role of Object.keys(own)) if (role !== 'o') own[role] = mix(own[role], ...(weathered[id] || weathered['']));
  return { ...fixed, ...own, S: mix(own.s, own.o, 0.4) };
}

/** Canvas to 32 strings of 32 letters, "." where it is see-through: how a frame travels. */
function rows(canvas) {
  const out = [];
  for (let y = 0; y < SIZE; y++) {
    let row = '';
    for (let x = 0; x < SIZE; x++) row += canvas[y * SIZE + x] || '.';
    out.push(row);
  }
  return out;
}

module.exports = { SIZE, FOOT, STAGE_SCALE, newMemo, roles, eggRoles, paletteOf, rows };
