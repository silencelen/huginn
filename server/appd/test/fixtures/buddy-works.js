'use strict';
// What a family makes, of every kind and size: whole, as the buddy's own words would have given it.

const assert = require('node:assert');
const { isWhole, BUILDING_FOR, INSTRUMENTS, SCENES } = require('../../lib/buddy/works');

const SIZES = ['snack', 'meal', 'feast'];
const kindOf = (house) => Object.keys(BUILDING_FOR).find((k) => BUILDING_FOR[k] === house);
const made = {
  text: (size, i) => ({ body: 'Puddles. '.repeat({ snack: 20, meal: 90, feast: 300 }[size]).slice(0, 2900 - i) }),
  painting: (size, i) => { const n = { snack: 8, meal: 16, feast: 24 }[size]; return { palette: ['#8fd3ef', '#e2544c', '#fffaf0'], rows: Array.from({ length: n }, (_, y) => Array.from({ length: n }, (_x, x) => '012.'[(x + y * i) % 4]).join('')) }; },
  postcard: (size, i) => ({ scene: SCENES[(i * 7) % SCENES.length], tale: 'It was a long way. '.repeat({ snack: 9, meal: 30, feast: 90 }[size]).slice(0, 1900 - i) }),
  tune: (size, i) => ({ instrument: INSTRUMENTS[i % 3], notes: Array.from({ length: { snack: 9, meal: 25, feast: 60 }[size] }, (_, n) => (n % 7 === 6 ? ['rest', 2] : [`${'CDEFGAB'[(n * i + n) % 7]}${3 + (n % 4)}`, [1, 2, 4][n % 3]])) }),
};
/** The first [n] works of [house], of all sizes or of this [size], from the eldest on. */
const works = (house, n, size) => Array.from({ length: n }, (_, j) => {
  const i = j + 1;
  const kind = kindOf(house);
  const w = { id: `w${i * 3}`, at: i, generation: 1 + Math.floor(i / 9), maker: 'Veneiu', title: `Work ${i}`, kind, building: house, size: size || SIZES[i % 3], ...made[kind](size || SIZES[i % 3], i) };
  assert.ok(isWhole(w), `${house} ${i}`);
  return w;
});

module.exports = { works };
