'use strict';
// Lays the garden in layers over each other, as docs/reference/api.md tells a client to.

const rgba = (c) => [1, 3, 5, 7].map((i) => (i < c.length ? parseInt(c.slice(i, i + 2), 16) : 255));
/** What a picture has in the place (x, y): [red, green, blue, how much it covers], or undefined. */
function reader({ palette, rows }) {
  const colours = Object.fromEntries(Object.entries(palette).map(([letter, c]) => [letter, rgba(c)]));
  return (x, y) => colours[rows[y][x]];
}

/** So many columns such a piece goes to the right from where it was drawn, when a view has the [wide] columns of the garden from [x] on. */
function goesBy(piece, x, wide) {
  const { from, rests, lags, covers: [first, end], least = -Infinity } = piece;
  const most = Math.max(x, first) - from;
  const less = Math.max(least, Math.min(x + wide, end) - from - piece.wide);
  return Math.round(Math.max(less, Math.min(most, (x + wide / 2 - rests) * lags)));
}

/** The view of the [wide] columns from [x] on: { wide, tall, at(x, y) }, each place [r, g, b]. Only of what is in [of]; and with [rest] everything is where it was drawn. */
function laid(garden, { x = 0, wide = garden.wide, of = ['sky', 'far', 'near'], rest = false } = {}) {
  const { behind, tall } = garden;
  const cells = new Float64Array(wide * tall * 3).fill(NaN);
  const put = (px, py, c) => {
    if (!c || px < 0 || py < 0 || px >= wide || py >= tall) return;
    const i = (py * wide + px) * 3;
    for (let k = 0; k < 3; k++) cells[i + k] = c[3] === 255 ? c[k] : cells[i + k] + ((c[k] - cells[i + k]) * c[3]) / 255;
  };
  const lay = (p, left, top, sees = () => true) => { const at = reader(p); for (let j = 0; j < p.tall; j++) for (let i = 0; i < p.wide; i++) if (sees(left + i, top + j)) put(left + i, top + j, at(i, j)); };
  if (of.includes('sky')) { const at = reader(behind.sky); for (let j = 0; j < tall; j++) for (let i = 0; i < wide; i++) put(i, j, at((x + i) % behind.sky.wide, Math.min(j, behind.sky.tall - 1))); }
  if (of.includes('far')) for (const p of behind.far) {
    const [first, end, row] = p.seen;
    lay(p, p.from + (rest ? 0 : goesBy(p, x, wide)) - x, p.top, (i, j) => j < row || (x + i >= first && x + i < end));
  }
  if (of.includes('near')) lay(garden, -x, 0);
  return { wide, tall, at: (i, j) => { const k = (j * wide + i) * 3; return Number.isNaN(cells[k]) ? null : [cells[k], cells[k + 1], cells[k + 2]]; } };
}

module.exports = { laid, goesBy, reader };
