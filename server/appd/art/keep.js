'use strict';
/**
 * Boards as they are kept in a file (lib/buddy/drawn.js reads it): a table of all the colours there are in any of them, and for
 * each board which of those is where, in two bytes a place. What each is by night is in that table too.
 */
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { moonlit } = require('./kit');
const { INSIDE } = require('./furniture');

/** Which sources a file was drawn from: all of this folder, and what it shares with the daemon. */
const SOURCES = [...fs.readdirSync(__dirname).filter((f) => f.endsWith('.js')).sort(), '../lib/buddy/ramps.js', '../lib/buddy/walls.js'];
const from = () => SOURCES.reduce((h, f) => h.update(f).update(fs.readFileSync(path.join(__dirname, f))), crypto.createHash('sha1')).digest('hex');
/** What the colour [c] is by night: in a room that is still to come, as it depends on what lamps there are. */
const dark = (a, i, c) => (a.layers[i] >= INSIDE ? c : moonlit(c));

/** The box all of these boards need, which are the pictures of one thing. */
function around(boards) {
  let [x0, y0, x1, y1] = [Infinity, Infinity, 0, 0];
  for (const { cells, wide } of boards) cells.forEach((c, i) => { if (!c) return; const [x, y] = [i % wide, Math.floor(i / wide)]; x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x + 1); y1 = Math.max(y1, y + 1); });
  return [x0, y0, x1, y1];
}

/** Keeps [all] of them, { name: board, or the boards of one that moves }, as [name].json in the folder [out]. */
function write(out, name, all) {
  const colours = new Map();
  const cells = [];
  const pictures = {};
  for (const [what, is] of Object.entries(all)) {
    const boards = [is].flat();
    const [x0, y0, x1, y1] = around(boards);
    const [first] = boards;
    const [fx, fy] = first.foot || [0, 0];
    pictures[what] = {
      wide: x1 - x0, tall: y1 - y0, foot: [fx - x0, fy - y0], at: cells.length, ...(boards.length > 1 && { many: boards.length }),
      ...(first.glows.length && { glows: first.glows.map(([x, y, ...more]) => [+(x - x0).toFixed(2), +(y - y0).toFixed(2), ...more]) }),
      ...(first.seats && { seats: first.seats }),
      ...(first.hangs && { hangs: first.hangs }),
      ...(first.door && { door: [first.door[0] - fx, first.door[1] - fy] }),
      ...(first.leaf && { leaf: [first.leaf[0] - fx, first.leaf[1] - fy, ...first.leaf.slice(2)] }),
      ...(first.lamps?.length && { lamps: first.lamps.map(([x, y, ...more]) => [+(x - x0).toFixed(2), +(y - y0).toFixed(2), ...more]) }),
      ...(first.bare !== undefined && { bare: first.bare - x0 }),
      ...(first.shades.length && { shades: first.shades.map(([x, y, w, h]) => [+(x - x0).toFixed(2), +(y - y0).toFixed(2), w, h]) }),
    };
    for (const a of boards) for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++) {
      const i = y * a.wide + x;
      const c = a.cells[i];
      if (!c) { cells.push(0); continue; }
      // By day, by night, how near it is, and what is there while no light is in the sky, if that is something else.
      const [day, night] = a.plain.get(i) || [];
      const key = [c, a.dark.get(i) || dark(a, i, c), a.layers[i], ...(day ? [day, night || dark(a, i, day)] : [])].join(' ').replaceAll('#', '');
      if (!colours.has(key)) colours.set(key, colours.size + 1);
      cells.push(colours.get(key));
    }
  }
  if (colours.size > 0xffff) throw new Error(`${name}: more colours than two bytes can count`);
  // The low bytes first and then the high ones: they pack better apart.
  const bytes = Buffer.alloc(cells.length * 2);
  cells.forEach((n, i) => { bytes[i] = n & 255; bytes[cells.length + i] = n >> 8; });
  const packed = zlib.brotliCompressSync(bytes, { params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 11, [zlib.constants.BROTLI_PARAM_LGWIN]: 24, [zlib.constants.BROTLI_PARAM_SIZE_HINT]: bytes.length } });
  fs.writeFileSync(path.join(out, `${name}.json`), `${JSON.stringify({ from: from(), colours: [...colours.keys()], pictures, cells: packed.toString('base64') })}\n`);
}

module.exports = { from, write };
