'use strict';
/** What a season does to all that is not land: the leaves, the grass and the moss there are, and snow. */
const { R, at } = require('./kit');
const { HILLS, SNOW } = require('./lands');

const LEAF = {
  spring: ['#2a6148', '#3d844c', '#5ba654', '#83c560', '#b1df7c', '#dff3a6'], summer: R.leaf,
  autumn: ['#5a2b2c', '#8a4030', '#b85f36', '#da8a42', '#f0b95a', '#fbe08c'], winter: ['#5f7d9f', '#85a1bd', '#aac3d6', '#cfdfea', '#ebf3f7', '#ffffff'],
  // A winter in which no snow lies.
  bare: Object.assign(['#4b3a3c', '#5f4a48', '#77605a', '#8f776c', '#a8907f', '#c0aa95'], { bare: true }),
};
/** What [draw] draws with the leaves, grass and moss of [season]. */
function inSeason(season, draw) {
  const was = { leaf: R.leaf, grass: R.grass, moss: R.moss };
  Object.assign(R, { leaf: LEAF[season], grass: HILLS[season].grass, ...(season === 'winter' && { moss: SNOW }) });
  try { return draw(); } finally { Object.assign(R, was); }
}

/** Snow on whatever of [a] looks up, where [lies] says that some can. */
function snowed(a, lies = () => true) {
  const was = a.cells.slice();
  const has = (x, y) => x >= 0 && x < a.wide && y >= 0 && y < a.tall && !!was[y * a.wide + x];
  for (let x = 0; x < a.wide; x++) for (let y = 0; y < a.tall; y++) {
    if (!has(x, y) || has(x, y - 1) || !lies(x, y)) continue;
    // On nothing thin: no pole and no wire holds any.
    if (!has(x, y + 3) || !(has(x - 1, y + 2) || has(x + 1, y + 2))) continue;
    const n = at(x >> 1, y >> 3, 5);
    const deep = 1 + (n > 0.25 ? 1 : 0) + (n > 0.7 ? 1 : 0);
    for (let k = 0; k < deep; k++) a.set(x, y + k, k === deep - 1 && deep > 1 ? SNOW[3] : SNOW[5]);
    if (n > 0.55 && y > 0) a.set(x, y - 1, SNOW[5]);
  }
  return a;
}

module.exports = { SEASONS: Object.keys(LEAF), inSeason, snowed };
