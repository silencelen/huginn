'use strict';
/**
 * The buddy's art, as data for sprite.js: shapes, stamps and colours.
 *
 * Every part id here is a part in parts.json (the catalogue: names, tiers, odds),
 * and every part there has art here; the tests hold the two together.
 *
 * Drawing rules that keep any mix looking like one creature:
 *  - Light comes from the top left. Bodies are chunky and round, about 20 of the 32
 *    pixels wide, so there is room for ears above and for wings and a tail beside.
 *  - Parts are coloured from the buddy's own palette. Only what is not creature
 *    (leaves, metal, light, wood) uses the fixed colours.
 *  - The left side is drawn; "mirror" gives the right side. The tail is on the
 *    right, so what it holds is on the left.
 *
 * All original work, made for this project.
 */

/** A five-pointed star as a polygon. */
function star(role, cx, cy, outer, inner) {
  const op = ['p', role];
  for (let i = 0; i < 10; i++) {
    const a = ((i * 36 - 90) * Math.PI) / 180;
    const r = i % 2 ? inner : outer;
    op.push(cx + r * Math.cos(a), cy + r * Math.sin(a));
  }
  return op;
}

// --- colours -----------------------------------------------------------------------

/** Colours that are the same on every buddy. */
const fixed = {
  k: '#231d35',                                  // eyes
  w: '#ffffff', W: '#c6d0e2', Z: '#8a95b0', z: '#5b6480', // white to iron
  c: '#f79fa8',                                  // cheeks, inner ears
  m: '#5f2638', t: '#f0808f',                    // mouth, tongue
  f: '#fff4bd', y: '#ffe071', Y: '#f2a33a',      // light, glow, amber
  g: '#f3c548', G: '#b57d20',                    // gold
  M: '#c79867', n: '#97643e', N: '#603c28',      // wood
  j: '#b9e27a', v: '#5fa843', V: '#437f3b',      // leaf, darker than the grass it stands on
  p: '#ff9c8a', r: '#e2544c', R: '#a5303b',      // red
  i: '#aeeaf7', I: '#58afd2',                    // ice
  P: '#c4a5f7', q: '#9a70e4', Q: '#5e3eab',      // violet
  u: '#4fdcb8', U: '#2b9c93',                    // teal
  3: '#4a57a8', 1: '#2c336c', 2: '#1b1f48',      // night
};

/**
 * Each buddy's own colours: ink (brows, cracks, the number on its sign), shade, base,
 * highlight, light (belly, paws), and an accent with its light and dark. The ink is a
 * dark tint, never black.
 */
const palettes = {
  slate: { o: '#2c3044', s: '#717d9b', b: '#97a4c0', h: '#c0cbe0', l: '#f2f3fa', e: '#9cc0ee', a: '#6594d6', d: '#41659f' },
  fawn: { o: '#46291f', s: '#ab7449', b: '#d59e6b', h: '#efc797', l: '#fbead0', e: '#f0a184', a: '#d56a4c', d: '#97412f' },
  sage: { o: '#253a2f', s: '#67a088', b: '#9ad3b6', h: '#c8edd6', l: '#effae9', e: '#ffd08a', a: '#ec9f4a', d: '#b46d28' },
  frost: { o: '#34486c', s: '#86aed6', b: '#b0d1f1', h: '#e0f0fc', l: '#f3faff', e: '#a3cdf4', a: '#5f9ddd', d: '#3a74b4' },
  ember: { o: '#4a151d', s: '#b03a35', b: '#e26140', h: '#fa9d62', l: '#ffe0b3', e: '#ffe28a', a: '#ffbf43', d: '#d5831c' },
  honey: { o: '#50300f', s: '#d08d22', b: '#f4bb3f', h: '#ffdf7e', l: '#fff5cf', e: '#c98a52', a: '#94592e', d: '#633819' },
  'moss-gold': { o: '#28351a', s: '#5f7f31', b: '#87a742', h: '#b7cd64', l: '#f3ebb0', e: '#ffe588', a: '#e8b93a', d: '#ad8018' },
  tide: { o: '#0f2a4d', s: '#216da0', b: '#3699ca', h: '#76d0e6', l: '#d2f4f2', e: '#ffb79f', a: '#f5836c', d: '#bb503f' },
  aurora: { o: '#271f52', s: '#7a5bd4', b: '#54cfa6', h: '#a4f3cb', l: '#e4fcee', e: '#d3b8fb', a: '#a77cf0', d: '#6b46bd' },
  gilded: { o: '#4b2c07', s: '#b27b17', b: '#e6b02b', h: '#fff0a0', l: '#fffbe2', e: '#ffffff', a: '#fff0c2', d: '#d3a13a' },
};

/** What an elder's colours fade towards, and how far. Moss turns brown, or it would be one with the grass. */
const weathered = { '': ['#c4bfba', 0.28], 'moss-gold': ['#c8a078', 0.22] };

/** Shading, by a shape's own colour: lit, itself, in shadow. */
const ramps = {
  b: ['h', 'b', 's'], l: ['w', 'l', 'h'], a: ['e', 'a', 'd'], e: ['e', 'e', 'a'], s: ['b', 's', 's'],
  v: ['j', 'v', 'V'], n: ['M', 'n', 'N'], M: ['M', 'M', 'n'], g: ['f', 'g', 'G'], y: ['f', 'y', 'Y'],
  w: ['w', 'w', 'W'], W: ['w', 'W', 'Z'], Z: ['W', 'Z', 'z'], z: ['Z', 'z', 'z'],
  r: ['p', 'r', 'R'], i: ['w', 'i', 'I'], q: ['P', 'q', 'Q'], u: ['i', 'u', 'U'], 1: ['3', '1', '2'],
};

/**
 * What a colour turns to where a part in front casts its shadow on it. "S" is each
 * buddy's own deep shade; a colour not here is already the darkest of its kind.
 */
const shadows = {
  h: 'S', b: 'S', s: 'S', l: 's', e: 'a', a: 'd', c: 'S',
  w: 'W', W: 'Z', Z: 'z', f: 'Y', y: 'Y', Y: 'G', g: 'G', G: 'N', M: 'n', n: 'N',
  j: 'V', v: 'V', p: 'R', r: 'R', i: 'I', P: 'Q', q: 'Q', u: 'U', 3: '2', 1: '2',
};

/** One step brighter, for a shimmering buddy's band of light. */
const brighter = {
  s: 'b', b: 'h', h: 'l', l: 'w', d: 'a', a: 'e', e: 'w', V: 'v', v: 'j', N: 'n', n: 'M', G: 'g', g: 'f', y: 'f',
  Y: 'y', W: 'w', Z: 'W', R: 'r', r: 'p', I: 'i', i: 'w', Q: 'q', q: 'P', U: 'u', u: 'i', 2: '1', 1: '3',
};

// --- parts ------------------------------------------------------------------------

/**
 * Bodies hold every anchor. eyes is [centre x, y, how far each eye is from the centre];
 * brow and neck are [centre x, y, half the body's width there].
 */
const body = {
  round: {
    ops: [['E', 'b', 16, 20.5, 9.7, 8.6]],
    anchors: { top: [16, 12], ear: [10.5, 14], eyes: [16, 19.5, 4.5], mouth: [16, 23], tail: [24.5, 25], wing: [7.5, 20], belly: [16, 26], feet: [11.5, 28.8], hand: [6.5, 25], brow: [16, 15, 7.4], neck: [16, 26, 7.6], over: [25, 7], lap: [16, 27.4], base: [16, 29] },
  },
  pear: {
    ops: [['E', 'b', 16, 17, 7.2, 6.2], ['P', 'b', 9.2, 16.4, 22.8, 16.4, 26, 22.6, 6, 22.6], ['E', 'b', 16, 22.8, 10.4, 6.4]],
    anchors: { top: [16, 10.6], ear: [11.4, 12.4], eyes: [16, 17.6, 3.8], mouth: [16, 21], tail: [25, 25], wing: [7.6, 19], belly: [16, 25.6], feet: [11, 28.8], hand: [6, 24.4], brow: [16, 13.4, 5.8], neck: [16, 24.2, 9.8], over: [24.5, 6], lap: [16, 27.4], base: [16, 29] },
  },
  bean: {
    ops: [['R', 'b', 7.6, 9.6, 16.4, 19.6, 8], ['e', 'x', 27, 18.4, 3.8, 4.6]],
    anchors: { top: [15.6, 9.8], ear: [11, 12.2], eyes: [15.5, 17.4, 3.7], mouth: [15.5, 20.8], tail: [23, 25.4], wing: [8.2, 19.4], belly: [15.6, 25.6], feet: [11.6, 28.8], hand: [6.8, 24.2], brow: [15.6, 13, 6.2], neck: [15.7, 24.2, 7.4], over: [24, 6], lap: [16, 27.4], base: [16, 29] },
  },
  loaf: {
    ops: [['R', 'b', 5, 15, 22, 14.2, 6.8], ['E', 'b', 16, 17, 9, 3.6]],
    marks: [['l', 's', 10, 18, 12, 16], ['l', 's', 15, 17, 17, 15], ['l', 's', 20, 18, 22, 16]],
    anchors: { top: [16, 14], ear: [9.5, 16.5], eyes: [16, 20.4, 5], mouth: [16, 23.4], tail: [25.4, 25], wing: [6.6, 21.5], belly: [16, 27], feet: [10.5, 28.8], hand: [5.4, 25.5], brow: [16, 17, 9.4], neck: [16, 26.6, 9.8], over: [25, 9], lap: [16, 27.8], base: [16, 29] },
  },
  puff: {
    ops: [['E', 'b', 16, 21, 8, 7.6], ['E', 'b', 8.2, 22.4, 3.8, 3.8], ['E', 'b', 23.8, 22.4, 3.8, 3.8], ['E', 'b', 10, 16.6, 3.9, 3.8],
      ['E', 'b', 22, 16.6, 3.9, 3.8], ['E', 'b', 16, 14.2, 4.6, 4], ['E', 'b', 11.4, 26, 3.8, 3.2], ['E', 'b', 20.6, 26, 3.8, 3.2]],
    anchors: { top: [16, 10.6], ear: [9.8, 14.2], eyes: [16, 20, 4.5], mouth: [16, 23.4], tail: [25.4, 25], wing: [6.4, 20.5], belly: [16, 26], feet: [11.5, 29], hand: [5.4, 25.6], brow: [16, 15.4, 8], neck: [16, 26.2, 8.6], over: [25.5, 7], lap: [16, 27.6], base: [16, 29.2] },
  },
  acorn: {
    ops: [['E', 'b', 16, 21, 8.6, 8], ['P', 'b', 12.6, 26.6, 19.4, 26.6, 16, 30.4]],
    over: [[['R', 'n', 5.6, 10, 20.8, 7.4, 5.6], ['r', 'N', 15, 7.8, 2, 2.6],
      ['d', 'N', 10, 12, 11, 12, 15, 12, 16, 12, 20, 12, 21, 12, 8, 14, 9, 14, 12, 14, 13, 14, 18, 14, 19, 14, 22, 14, 23, 14, 10, 16, 11, 16, 15, 16, 16, 16, 20, 16, 21, 16]]],
    anchors: { top: [16, 10.6], ear: [8.8, 13.6], eyes: [16, 20.4, 4], mouth: [16, 23.4], tail: [23.6, 25], wing: [7.8, 22], belly: [16, 26.5], feet: [11.6, 28.8], hand: [7, 25.5], brow: [16, 16.6, 9.8], neck: [16, 26.8, 6.4], over: [25.5, 6], lap: [16, 27.6], base: [16, 29] },
  },
  teacup: {
    ops: [['E', 'b', 16, 15.8, 8.6, 6.8]],
    over: [
      [['t', 'W', 8.4, 21.8, 1.9, 5, 21.6, 1.9, 4, 23.6, 1.9, 5.6, 25.8, 1.9, 9, 25.6, 1.9], ['t', 'w', 8.4, 21.2, 1.1, 5, 21, 1.1, 4, 23, 1.1],
        ['P', 'w', 7, 19.4, 25, 19.4, 24.8, 22.4, 23.4, 25.6, 20.6, 28.2, 11.4, 28.2, 8.6, 25.6, 7.2, 22.4], ['r', 'Z', 11.5, 27.6, 9, 1.4, 0.4],
        ['l', 'a', 8, 21.5, 23.6, 21.5], ['d', 'a', 11, 24, 12, 25, 11, 26, 10, 25, 16, 24, 17, 25, 16, 26, 15, 25, 21, 24, 22, 25, 21, 26, 20, 25]],
      [['E', 'b', 10, 20.3, 1.8, 1.5], ['E', 'b', 22, 20.3, 1.8, 1.5]],
    ],
    feetUnder: true,
    anchors: { top: [16, 8.2], ear: [11, 12.6], eyes: [16, 14.4, 4.2], mouth: [16, 17], tail: [23.6, 22.5], wing: [8.5, 15], belly: [16, 23.2], feet: [12.2, 29], hand: [6.6, 21.6], brow: [16, 11, 6], neck: [16, 21, 8.4], over: [25, 5], lap: [16, 27.4], base: [16, 29] },
  },
  lantern: {
    ops: [['R', 'y', 6.6, 13.6, 18.8, 14, 4], ['e', 'f', 16, 20.4, 6.4, 5]],
    over: [[['l', 's', 7, 15, 7, 26], ['l', 's', 24, 15, 24, 26], ['P', 'b', 5, 15.2, 27, 15.2, 22.6, 10.4, 9.4, 10.4], ['R', 'b', 5.8, 25.8, 20.4, 3.6, 1.4], ['r', 's', 14, 8.8, 4, 1.8]]],
    unmarked: true,
    anchors: { top: [16, 10.2], ear: [9.4, 13], eyes: [16, 20, 4], mouth: [16, 23.2], tail: [25, 25.5], wing: [6.8, 20], belly: [16, 26], feet: [11.6, 29.4], hand: [6, 24.5], brow: [16, 16.6, 8], neck: [16, 26.4, 9.4], over: [25, 6], lap: [16, 27.8], base: [16, 29.4] },
  },
  starlit: {
    ops: [['E', '1', 16, 20.5, 9.7, 8.6], ['e', 'b', 16, 21, 7.4, 4.6], ['d', 'w', 10, 15, 21, 14, 16, 13, 12, 27, 23, 18, 19, 27], ['d', 'y', 13, 16, 18, 15, 8, 18, 15, 28, 22, 26, 9, 25]],
    unmarked: true,
    anchors: { top: [16, 12], ear: [10.5, 14], eyes: [16, 20, 4.5], mouth: [16, 23.2], tail: [24.5, 25], wing: [7.5, 20], belly: [16, 26], feet: [11.5, 28.8], hand: [6.5, 25], brow: [16, 15, 7.4], neck: [16, 26.2, 7.4], over: [25, 7], lap: [16, 27.4], base: [16, 29] },
  },
};

/** What sits on top of its head. "lift" is how far a hat has to rise to clear it. */
const head = {
  plain: {},
  tuft: { ops: [['T', 'b', -2.4, 1.8, 2.4, -4.4, -1.4, 1.2], ['T', 'b', -0.6, 1.8, 3.4, -0.4, -2, 2.8, 3.4, -4.4, 1.4]] },
  crest: {
    ops: [['E', 'a', -3.6, -0.8, 1.8, 3.6, -34], ['E', 'a', 3.6, -0.8, 1.8, 3.6, 34], ['E', 'a', 0, -2.2, 2, 4.8], ['r', 'a', -4, 0.4, 8, 1.6],
      ['l', 'd', -2, 0, -2.6, -2], ['l', 'd', 1.4, 0, 2, -2]],
  },
  mushroom: {
    lift: 5,
    ops: [['E', 'a', 0, 2, 10.4, 9], ['r', 'x', -12, 2, 24, 10], ['r', 'l', -7.6, 0.6, 15.2, 1.4, 0.6],
      ['e', 'w', -5.2, -2, 1.9, 1.6], ['e', 'w', 0.8, -4.2, 2, 1.5], ['e', 'w', 6, -1.6, 1.6, 1.5]],
  },
  'horn-crown': {
    lift: 3,
    ops: [['t', 'M', -8.2, 4, 3.4, -9.4, 0.6, 1.4], ['t', 'M', 8.8, 4, 3.4, 9.8, 0.6, 1.4], ['t', 'M', -3.8, 1.8, 3.8, -4.6, -4, 1.4], ['t', 'M', 5, 1.8, 3.8, 5.4, -4, 1.4], ['t', 'M', 0.6, 1.4, 4.2, 0.6, -6.4, 1.4],
      ['t', 'f', -8.6, 3.6, 2.2, -9.6, 0.4, 1], ['t', 'f', 8, 3.6, 2.2, 9.2, 0.4, 1], ['t', 'f', -4.4, 1.4, 2.4, -5, -4, 1], ['t', 'f', 4.2, 1.4, 2.4, 4.8, -4, 1], ['t', 'f', -0.2, 1, 2.6, 0, -6.4, 1]],
  },
  halo: { lift: 3, glow: true, ops: [['s', 'halo', 0, -4.6]] },
};

const ears = {
  none: {},
  round: { mirror: true, ops: [['E', 'b', -1, -2.4, 3.5, 3.5], ['e', 'c', -0.8, -2, 1.7, 1.7]] },
  long: { mirror: true, ops: [['E', 'b', -1.4, -5.6, 2.6, 6.6, -10], ['e', 'c', -1.5, -5.6, 1.1, 4.6, -10]] },
  tufted: { mirror: true, ops: [['P', 'b', -5, 2.4, -4.6, -6.4, 3.4, -1.4], ['p', 'c', -3.6, 0.6, -3.4, -3.8, 0.6, -1], ['l', 'd', -4, -5.4, -5, -7.4]] },
  leaf: { mirror: true, ops: [['E', 'v', -3, -4.4, 2.7, 5.6, -30], ['l', 'V', -0.5, -0.5, -5, -7.5]] },
  antlers: { mirror: true, ops: [['T', 'n', 0, 1, 2.2, -1.6, -4, 2.2, -0.6, -8.4, 1.6], ['T', 'n', -1.6, -3.4, 2, -5.4, -6, 1.6]] },
  crystal: { mirror: true, ops: [['p', 'i', -5, 1.4, -6, -4, -3.4, -9, -0.4, -4, 0.6, 1.4], ['p', 'I', -2.4, 1.4, -3.4, -9, -0.4, -4, 0.6, 1.4], ['l', 'w', -4.8, -2.6, -3.8, -6.6]] },
};

const eyes = {
  dot: { stamp: 'eyeDot' },
  button: { stamp: 'eyeButton' },
  sleepy: { stamp: 'eyeSleepy' },
  sparkle: { stamp: 'eyeSparkle' },
  starry: { stamp: 'eyeStarry' },
  moon: { stamp: 'eyeMoon' },
  aurora: { stamp: 'eyeAurora' },
};

const tail = {
  stub: { ops: [['E', 'b', 1.4, 0, 3.2, 3]] },
  curl: { ops: [['T', 'b', -1, 1.8, 3, 3.2, 1.6, 2.8, 5, -0.8, 2.6, 4.4, -4, 2.4, 2, -4.6, 2]] },
  fan: {
    ops: [['P', 'a', -1, 2.8, 0, -7, 2, -7.8, 3.6, -6.6, 3.8, -5, 5.6, -5, 6.4, -3.4, 5.4, -1.6, 6.4, -0.6, 6.2, 1.8, 4, 3.4], ['l', 'd', 1, -0.5, 3.2, -4.6], ['l', 'd', 1.6, 1, 4.8, -1.2],
      ['d', 'e', 1.5, -7, 5, -4, 5.5, 0.5, 2.5, -6, 4.5, -3.5, 4.5, 1.5]],
  },
  plume: { ops: [['T', 'b', 0, 1.4, 4.4, 2.8, 0, 5.4, 3.2, -5, 6, 1.6, -9.4, 4.6], ['e', 'l', 1.8, -10, 2, 1.8]] },
  lantern: {
    ops: [['T', 'b', -1, 1.6, 2.8, 1.4, 0.4, 2.6, 2.6, -4.6, 2.2, 3, -10, 2, 5, -10.4, 1.6],
      ['r', 'N', 3.6, -8.8, 3, 1.4], ['R', 'y', 2.6, -7.6, 5, 4.6, 1], ['r', 'f', 4.2, -6.4, 1.8, 2.4], ['r', 'N', 3.2, -3.2, 3.8, 1.2]],
  },
  comet: { ops: [['t', 'Y', -1, 2.2, 5, 2.4, -1.6, 3.8, 3.6, -5.4, 2.4], ['t', 'y', -0.6, 2, 2.8, 2.6, -2.2, 1.8, 3.4, -5, 1.4], star('y', 3.4, -6.8, 4.4, 2.3), star('f', 3.2, -7, 2.7, 1.3)] },
  ribbon: {
    glow: true,
    ops: [['T', 'q', -1, 2.4, 3.2, 2.6, 2.6, 3.2, 5.2, 1, 3, 5, -1.4, 2.8], ['t', 'P', 5, -1.4, 2.6, 2.8, -3.4, 2.4], ['t', 'u', 2.6, -3.6, 2.4, 2.6, -6.2, 2.4, 4.4, -8, 2.2], ['t', 'i', 4.4, -8, 2.2, 5.6, -11, 1.6]],
  },
};

const wings = {
  none: {},
  nubs: { mirror: true, ops: [['E', 'b', -1.6, -1.2, 3.2, 1.9, 38], ['E', 'b', -1.2, 1.4, 2.6, 1.5, 14]] },
  small: {
    mirror: true,
    ops: [['p', 's', 2, -2.4, -1.4, -5, -4.6, -6.4, -6.2, -5.6, -5.4, -3, -6.2, -2.4, -5.4, 0, -4.4, 0.4, -4.8, 1.8, -3.4, 3.4, -1, 4.4, 2, 4.8],
      ['p', 'l', 2, -3.4, -1.4, -6, -4.6, -7.4, -6.2, -6.6, -5.4, -4, -6.2, -3.4, -5.4, -1, -4.4, -0.6, -4.8, 0.8, -3.4, 2.4, -1, 3.4, 2, 3.8], ['l', 'h', -4.6, -3.8, -1, -2], ['l', 'h', -3.8, -0.8, -0.6, 0.4]],
  },
  leaf: { mirror: true, ops: [['E', 'v', -1.6, 3.2, 4.2, 2.3, -14], ['l', 'V', 0, 3, -3.6, 3.6], ['E', 'v', -2.6, -3, 5, 2.9, 48], ['l', 'V', 0, -0.4, -4.4, -5.4]] },
  moth: { mirror: true, ops: [['E', 'a', -1.6, 3, 3.8, 3.2, -20], ['E', 'a', -2, -3, 5.2, 4.4, 40], ['e', 'l', -3, -3.8, 1.8, 1.4, 40], ['l', 'd', -5, 1, 1, 0], ['d', 'l', -3, 4, -2, 4]] },
  aurora: { mirror: true, glow: true, ops: [['t', 'q', 1, 3.4, 3, -3.6, 2.4, 2.6, -6, -1, 1.4], ['t', 'P', 1, 1, 3, -3.6, -1.6, 2.6, -5.8, -6, 1.4], ['t', 'u', 1, -1.4, 3, -2.8, -5.2, 2.6, -4, -10, 1.4]] },
};

const feet = {
  stubby: { mirror: true, ops: [['E', 'b', 0, 0, 3, 1.8]] },
  paws: { mirror: true, ops: [['E', 'l', -0.2, -0.2, 3.5, 2.2], ['d', 's', -1.4, 0.8, 0.8, 0.8]] },
  talons: { mirror: true, ops: [['r', 'Y', -1, -1.8, 2, 2.2], ['r', 'Y', -3, 0.4, 6, 1.6], ['d', 'G', -3, 0.6, 2, 0.6, -0.5, 0.6]] },
  roots: { mirror: true, ops: [['T', 'n', 0.4, -1, 2.8, -2.8, 1, 1.6], ['T', 'n', 0.2, -0.8, 2.4, 0.2, 1.2, 1.6], ['T', 'n', 0.6, -1, 2.4, 2.8, 1, 1.4]] },
  cloud: { anchor: 'base', ops: [['e', 'W', 0, 0.8, 11.4, 1.7], ['e', 'w', -0.8, 0, 10, 1.2], ['e', 'W', -6.6, -0.4, 3.6, 2.4], ['e', 'w', -7, -0.9, 3, 1.9], ['e', 'W', 6.8, -0.2, 3.4, 2.2], ['e', 'w', 6.4, -0.7, 2.8, 1.8], ['e', 'W', 0.2, -1, 4.4, 3], ['e', 'w', -0.2, -1.5, 3.8, 2.5], ['l', 'Z', -7, 2, 7, 2]] },
  glide: { anchor: 'base', hover: 2, ground: [['e', 'y', 0, 1.4, 6, 0.85], ['r', 'f', -3, 0.9, 6, 1]] },
};

/** Markings, on the body only; the belly is the anchor. */
const pattern = {
  plain: {},
  belly: { ops: [['e', 'l', 0, 0.4, 6.2, 4.4]] },
  spots: { ops: [['e', 's', -8, -8, 1.7, 1.6], ['e', 's', 6.6, -11, 2, 1.6], ['e', 's', 8.6, -4.4, 1.5, 1.6], ['e', 's', -2, -13, 1.6, 1.2], ['e', 's', -8, -0.6, 1.6, 1.5], ['e', 's', -2.4, 1.4, 1.7, 1], ['e', 's', 5, 0.8, 1.8, 1.3]] },
  stripes: {
    ops: [['p', 's', -12, -9.4, -5.4, -7.4, -12, -5.6], ['p', 's', -12, -4.4, -6, -2.4, -12, -0.6], ['p', 's', 12, -9.4, 5.4, -7.4, 12, -5.6], ['p', 's', 12, -4.4, 6, -2.4, 12, -0.6],
      ['p', 's', -1.5, -17, 1.5, -17, 0, -9], ['p', 's', -6.4, -16, -3, -17, -3.6, -9.8], ['p', 's', 6.4, -16, 3, -17, 3.6, -9.8]],
  },
  moss: {
    ops: [['e', 'V', -5.4, -11, 4, 2.8], ['e', 'v', -5.8, -11.6, 3.6, 2.2], ['e', 'V', 8, -1.4, 2.8, 2.6], ['e', 'v', 8, -2, 2.4, 2], ['e', 'V', -7, 1.4, 2.8, 1.8], ['e', 'v', -7, 1, 2.4, 1.4],
      ['d', 'j', -7, -12, -5, -12, 8, -3, -8, 0, -3, -12]],
  },
  runes: { ops: [['s', 'runeA', -6.5, -1.5], ['s', 'runeB', 0, -11.5], ['s', 'runeC', 6.5, -1.5]] },
  stars: { ops: [['l', 'l', -7, -8.5, -4, -12, 0, -10.5, 4, -12.5, 7, -9], ['d', 'w', -7, -8.5, -4, -12, 0, -10.5, 4, -12.5, 7, -9, -7, -1, 7, 0, 3, 1], ['d', 'f', -5, -1, 8, -3]] },
};

// --- stamps -----------------------------------------------------------------------

const stamps = {
  eyeDot: ['kk', 'kk', 'kk'],
  eyeButton: ['.kk.', 'kwkk', 'kkkk', '.kk.'],
  eyeSleepy: ['.ss.', 'ssss', 'kkkk', 'kwkk', '.kk.'],
  eyeSparkle: ['.kk.', 'kwwk', 'kwkk', 'kkkw', '.kk.'],
  eyeStarry: ['.kkk.', 'kkykk', 'kyfyk', 'kkykk', '.kkk.'],
  eyeMoon: ['.fff.', 'fkkkf', 'fkwkf', 'ykkky', '.yyy.'],
  eyeAurora: ['.kkk.', 'kwqqk', 'kqquk', 'kuuuk', '.kkk.'],
  eyeShut: ['kkkk'],
  eyeWide: ['.kkk.', 'kwwkk', 'kwkkk', 'kkkkk', '.kkk.'],
  eyeSleep: ['k..k', '.kk.'],
  eyeHappy: ['.kk.', 'k..k'],
  eyeHalf: ['..ss', 'sskk', 'kkkk', '.kk.'],
  // A brow lies on the top row of its eye; "_" is the face behind it, kept clear above the
  // line so that a hat or a fringe cannot swallow it.
  browWorried4: ['__oo', 'oo..'],
  browWorried5: ['__ooo', 'ooo..'],
  browGrumpy4: ['oo__', '..oo'],
  browGrumpy5: ['ooo__', '..ooo'],
  elderBrow: ['.www', 'wwwW', 'W...'],
  blush: ['cc'],
  mouth_smile: ['m..m', '.mm.'],
  mouth_open: ['mmmm', 'mttm', '.mm.'],
  mouth_flat: ['mm'],
  mouth_oh: ['mm', 'mm'],
  mouth_wavy: ['.m.m', 'm.m.'],
  runeA: ['a.a', 'aa.', 'a..', 'a..'],
  runeB: ['.a.', 'a.a', '.a.', '.a.'],
  runeC: ['aa.', 'a.a', 'aa.', 'a.a'],
  halo: ['....GggggG....', '..GgggggggGG..', '.gfG......GgG.', '.gfg......ggG.', '..gffffggggG..', '....gggGGG....'],
  shellCap: [
    '.....llll.....',
    '...wwllllll...',
    '..wllllbbllh..',
    '.wlllllbbllhh.',
    '.llllllllllhh.',
    'llbllllllllhhh',
    'lllllllllbblhh',
    '.lll.llll.lhh.',
    '..l...ll...h..',
  ],
  drop: ['.i.', 'iiI', 'iwI', '.I.'],
  heart: ['r.r', 'rrr', '.r.'],
  heartBig: ['pr.rr', 'rrrrr', '.rrr.', '..r..'],
  zee: ['ZZZ', '.Z.', 'ZZZ'],
  zeeBig: ['ZZZZ', '..Z.', '.Z..', 'ZZZZ'],
  mark: ['rr', 'rr', 'rr', '..', 'rr'],
  star: ['..f..', '..f..', 'ffwff', '..f..', '..f..'],
  starSmall: ['.f.', 'fwf', '.f.'],
  wisp: ['..y..', '.yfy.', 'yfffy', 'ykfky', '.yyy.'],
  wispLow: ['.....', '.yyy.', 'yfffy', 'ykfky', '.yyy.'],
  glass: ['.NNNN.', 'N....N', 'N....N', 'N....N', 'N....N', '.NNNN.'],
  digit1: ['.o.', 'oo.', '.o.', '.o.', 'ooo'],
  digit2: ['oo.', '..o', '.o.', 'o..', 'ooo'],
  digit3: ['oo.', '..o', '.o.', '..o', 'oo.'],
  digit4: ['o.o', 'o.o', 'ooo', '..o', '..o'],
  digit5: ['ooo', 'o..', 'oo.', '..o', 'oo.'],
  digit6: ['.oo', 'o..', 'ooo', 'o.o', 'ooo'],
  digit7: ['ooo', '..o', '.o.', '.o.', '.o.'],
  digit8: ['ooo', 'o.o', 'ooo', 'o.o', 'ooo'],
  digit9: ['ooo', 'o.o', 'ooo', '..o', 'oo.'],
  digitMany: ['ooo....', 'o.o..o.', 'ooo.ooo', '..o..o.', 'oo.....'],
  /** A server in its rack, and what has struck it. */
  rack: ['zzzzz', 'zwwrz', 'zzzzz', 'zwwrz', 'zzzzz', 'zwwYz', 'zzzzz'],
  flash: ['..Y', '.YY', '.Y.', 'YYY', '..Y', '.Y.', 'Y..'],
  note: ['..qq.', '..qPq', '..q..', 'qqq..', 'Pqq..'],
  notes: ['.qqqqq', '.q...q', '.q...q', 'qq..qq', 'Pq..Pq'],
};

// --- moods, tools and clothes -------------------------------------------------------

/** What each mood (mood.js) does to the face, and what shows around it. eyes "own" are the buddy's part. */
const moods = {
  sleeping: { eyes: 'eyeSleep', mouth: 'flat', props: ['zzz'] },
  resting: { eyes: 'eyeSleep', mouth: 'flat', props: ['zzz'] },
  sleepy: { eyes: 'eyeHalf', mouth: 'flat', props: [] },
  huddled: { eyes: 'own', brow: 'browWorried', mouth: 'wavy', props: ['sweat'] },
  waiting: { eyes: 'own', mouth: 'open', props: ['sign'] },
  worried: { eyes: 'own', brow: 'browWorried', mouth: 'wavy', props: ['sweat'] },
  anxious: { eyes: 'own', brow: 'browWorried', mouth: 'wavy', props: ['sweats'] },
  refreshed: { eyes: 'eyeHappy', mouth: 'open', props: ['sparkles'] },
  busy: { eyes: 'own', mouth: 'smile', props: [] },
  glad: { eyes: 'eyeHappy', mouth: 'open', props: ['hearts'] },
  pleased: { eyes: 'eyeHappy', mouth: 'smile', props: [] },
  tired: { eyes: 'eyeHalf', mouth: 'flat', props: [] },
  content: { eyes: 'own', mouth: 'smile', props: [] },
  delighted: { eyes: 'eyeHappy', mouth: 'open', props: ['hearts'] },
  grumpy: { eyes: 'own', brow: 'browGrumpy', mouth: 'flat', props: ['huff'] },
  // Not moods of its own: how it answers a pet and a poke, wherever its mood is.
  petted: { eyes: 'eyeHappy', mouth: 'open', props: ['hearts'] },
  poked: { eyes: 'eyeWide', mouth: 'oh', props: ['mark'] },
  // And how it looks at what it likes to do best, whatever its mood is then.
  napping: { eyes: 'eyeSleep', mouth: 'smile', props: ['zzz'] },
  humming: { eyes: 'eyeHappy', mouth: 'oh', props: [] },
};

/** The poses that have a face of their own among those. */
const faces = { napping: 'napping', humming: 'humming' };

/** The tool for each kind of work it is busy with, for what it likes to do best, and for a walk in the dark. */
const poses = { reading: 'book', hammering: 'hammer', stirring: 'pot', spyglass: 'spyglass', sparks: 'sparks', humming: 'notes', painting: 'easel', watering: 'can', lantern: 'lantern' };

const hand = (x = 0, y = 0) => ['E', 'b', x, y, 2.3, 2.3];
const warning = [['r', 'n', -0.8, -12, 1.8, 14], ['R', 'n', -6.5, -22.6, 13, 11, 1], ['r', 'w', -5.5, -21.6, 11, 9], ['s', 'rack', -2.5, -17.1], ['s', 'flash', 3, -17.1]];
const potBody = [['E', '1', 0, 0.4, 6.8, 3.2], ['r', '3', -7, -2, 14, 1.6, 0.8], ['r', 'j', -5.4, -2.2, 10.8, 1.2, 0.5]];
const bookBody = [['p', 'R', -8, -1.4, 0, 0, 8, -1.4, 8, 3.2, -8, 3.2], ['p', 'w', -7, -2.4, 0, -0.8, 0, 2.8, -7, 1.8], ['p', 'w', 7, -2.4, 0, -0.8, 0, 2.8, 7, 1.8]];

/**
 * What it holds or shows. These do not grow with it; a tool is a little smaller in a
 * hatchling's hands. "beats" are the two halves of a moving one; a function gets the
 * options roles() was called with.
 */
const props = {
  zzz: { anchor: 'over', glow: true, beats: [[['s', 'zee', 1.5, 0.5], ['s', 'zeeBig', 5, -4]], [['s', 'zee', 2.5, -0.5], ['s', 'zeeBig', 5, -5]]] },
  huff: { anchor: 'over', glow: true, beats: [[['E', 'W', 2.4, 4.6, 2, 1.6]], [['E', 'W', 3, 3, 2.7, 2.1], ['E', 'W', 4.6, -0.6, 1.5, 1.4]]] },
  sweat: { anchor: 'over', ops: [['s', 'drop', 2.5, 7]] },
  sweats: { anchor: 'over', beats: [[['s', 'drop', 1.5, 5], ['s', 'drop', 4.5, 11]], [['s', 'drop', 2.5, 7], ['s', 'drop', 4.5, 9]]] },
  sparkles: { anchor: 'over', glow: true, edge: 'Y', beats: [[['s', 'star', 1, 1], ['s', 'starSmall', -19.5, 5], ['s', 'starSmall', 3, 13]], [['s', 'starSmall', 1, 1], ['s', 'star', -19.5, 5], ['s', 'starSmall', 2, 11]]] },
  hearts: { anchor: 'over', beats: [[['s', 'heartBig', 1, 1], ['s', 'heart', -20, 3]], [['s', 'heartBig', 1, -1], ['s', 'heart', -20, 1]]] },
  mark: { anchor: 'over', ops: [['s', 'mark', 2, 0]] },
  sign: {
    anchor: 'hand',
    ops: (o) => {
      const n = o.sign || 1;
      return [['r', 'n', -0.8, -13, 1.8, 15], ['R', 'M', -5.5, -21.6, 11, 9, 1], ['s', n > 9 ? 'digitMany' : `digit${n}`, 0, -17.1], hand()];
    },
  },
  /** Something is wrong on the server: a sign with that on it. It holds it up, or has put it up behind it when there is something else in its paws. */
  trouble: { anchor: 'hand', ops: [...warning, hand()] },
  wave: { anchor: 'hand', tool: true, beats: [[['T', 'b', 0.6, 0.6, 3.4, -3, -4.6, 4]], [['T', 'b', 0.6, 0.6, 3.4, -1.6, -5.8, 4]]] },
  book: {
    anchor: 'lap', tool: true,
    beats: [
      [...bookBody, ['l', 'W', -1, -0.4, -1, 2.4], ['l', 'Z', -6, -0.6, -3, 0], ['l', 'Z', -6, 1, -3, 1.6], ['l', 'Z', 2, 0, 5, -0.6], ['l', 'Z', 2, 1.6, 5, 1]],
      [...bookBody, ['l', 'Z', -6, -0.6, -3, 0], ['l', 'Z', -6, 1, -3, 1.6], ['l', 'Z', 4, -0.2, 5, -0.6], ['l', 'Z', 4, 1.6, 5, 1], ['p', 'W', 0, 2.6, 0, -1, 3, -3.4, 3, 0.8]],
    ],
  },
  hammer: {
    anchor: 'hand', tool: true,
    beats: [
      [['t', 'n', 0, 0.6, 2, -2, -7, 2], ['R', 'Z', -6, -11, 8, 4.6, 1], hand()],
      [['t', 'n', 0.4, 0.8, 2, -2.4, 1.4, 2], ['R', 'Z', -5, -1.4, 4, 5.6, 1], hand(0.6, 0.6), ['d', 'y', 0, 4.4, -1, 3]],
    ],
  },
  pot: {
    anchor: 'lap', tool: true,
    beats: [
      [['t', 'n', 5, -1, 1.6, 8.6, -4, 1.6], ...potBody, ['e', 'j', -6, -3, 1.1, 1.1], hand(10, -3.6)],
      [['t', 'n', 2.4, -1, 1.6, 8.6, -4, 1.6], ...potBody, ['e', 'j', -7.6, -4.4, 1.1, 1.1], ['d', 'j', -4.5, -3], hand(10, -3.6)],
    ],
  },
  spyglass: {
    anchor: 'eyes', tool: true,
    beats: [
      [['T', 'g', -3.6, 0, 3, -7, -1.6, 3.4], ['T', 'g', -7, -1.6, 4.4, -11, -3.8, 5], ['e', 'i', -12, -4.2, 1.5, 2.2, 25], ['l', 'G', -7, -4, -6, 0]],
      [['T', 'g', -3.6, 0, 3, -7, -0.8, 3.4], ['T', 'g', -7, -0.8, 4.4, -11.4, -1.8, 5], ['e', 'i', -12.4, -2, 1.5, 2.2, 12], ['l', 'G', -7, -3, -7, 1]],
    ],
  },
  notes: { anchor: 'over', beats: [[['s', 'notes', 2, 1], ['s', 'note', -20, 4]], [['s', 'notes', 3, -1], ['s', 'note', -20.5, 1]]] },
  /** Its picture grows with each stroke, and is another one the next time. */
  easel: {
    anchor: 'hand', tool: true,
    beats: [
      [['t', 'n', -6.4, -1, 1.4, -7, 4.6, 1.4], ['t', 'n', -0.4, -1, 1.4, 0.4, 4.6, 1.4], ['r', 'N', -8, -10.6, 9.4, 10, 0.6], ['r', 'w', -7, -9.6, 7.4, 8], ['r', 'I', -7, -9.6, 7.4, 4], ['r', 'v', -7, -4.6, 7.4, 3], ['e', 'y', -4.4, -7.4, 1.4, 1.4],
        ['t', 'M', 2.6, 1, 1.2, -0.4, -3.4, 1.2], ['d', 'r', -1, -4]],
      [['t', 'n', -6.4, -1, 1.4, -7, 4.6, 1.4], ['t', 'n', -0.4, -1, 1.4, 0.4, 4.6, 1.4], ['r', 'N', -8, -10.6, 9.4, 10, 0.6], ['r', 'w', -7, -9.6, 7.4, 8], ['r', 'I', -7, -9.6, 7.4, 4], ['r', 'v', -7, -4.6, 7.4, 3], ['e', 'y', -4.4, -7.4, 1.4, 1.4], ['e', 'r', -2.6, -4.4, 1.2, 1.2],
        ['t', 'M', 2.4, 1.4, 1.2, -1.6, -1.6, 1.2], ['d', 'r', -2, -2]],
    ],
  },
  /** Held low, as its face is near its hands. And no drop falls lower than the grass: all of it would move up to be seen. */
  can: {
    anchor: 'hand', tool: true,
    beats: [
      [['t', 'U', 1.6, -1.2, 1.2, 3.4, 0.6, 1.2, 1.8, 3, 1.2], ['R', 'u', -4.4, -1.4, 6.4, 5.4, 1], ['T', 'u', -4, 2.2, 1.6, -7.4, -0.8, 1.4], ['e', 'U', -8, -1.4, 1.4, 1.2, 35], hand(1.6, 0.2)],
      [['t', 'U', 1.2, -0.6, 1.2, 3.6, 0.4, 1.2, 2.4, 3, 1.2], ['P', 'u', -4.8, -0.4, 1.2, -1.8, 2.4, 3, -3.6, 4.4], ['T', 'u', -3.8, 2.6, 1.6, -7.6, 1.4, 1.4], ['e', 'U', -8, 1.2, 1.2, 1.4, 20], ['d', 'i', -8, 3, -7, 4, -9, 4], hand(1.8, 0.4)],
    ],
  },
  /** On a short stick, and swinging a little. */
  lantern: {
    anchor: 'hand', tool: true, glow: true,
    beats: [
      [['t', 'n', 1, 1.4, 1.4, -3.4, -8, 1.4], ['l', 'N', -3.4, -7.6, -3.4, -6], ['r', 'G', -5.4, -6, 4.4, 1.2], ['r', 'y', -5.4, -4.8, 4.4, 4.6], ['r', 'f', -4.4, -4.2, 2, 3.2], ['r', 'G', -5.4, -0.4, 4.4, 1.2], hand()],
      [['t', 'n', 1, 1.4, 1.4, -3.4, -8, 1.4], ['l', 'N', -3.4, -7.6, -3.8, -6], ['r', 'G', -6.2, -6, 4.4, 1.2], ['r', 'y', -6.2, -4.8, 4.4, 4.6], ['r', 'f', -5.2, -4.2, 2, 3.2], ['r', 'G', -6.2, -0.4, 4.4, 1.2], hand()],
    ],
  },
  /** Helpers at work: small sparks with faces of their own. */
  sparks: {
    anchor: 'over', glow: true, edge: 'Y',
    beats: [
      [['s', 'wisp', 1.5, 1.5], ['s', 'wispLow', -20.5, -0.5], ['s', 'wisp', -20.5, 17.5]],
      [['s', 'wispLow', 1.5, 3.5], ['s', 'wisp', -20.5, -1.5], ['s', 'wispLow', -20.5, 18.5]],
    ],
  },
};

/**
 * Clothes. Its person picks one of them, and has the more to pick from the older the family is (state.js WARDROBE). The helmet is
 * for a server in trouble (mood.js), and the hats further down are for special days. Two worn on the same spot
 * never both show. A function gets how the body is made there:
 *   neck, brow   half its width at the neck and at the brow
 *   below        how far down from the neck there is still canvas
 */
const wardrobe = {
  cloak: {
    spot: 'back', anchor: 'neck',
    behind: ({ neck: w, below }) => { const hem = Math.min(4.4, below); return [['P', 'q', -w - 0.6, -8, w + 0.6, -8, w + 4.6, hem, -w - 4.6, hem]]; },
    front: ({ neck: w, below }) => {
      const hem = Math.min(4.4, below);
      return [['P', 'q', -w - 1.4, -1.4, -w + 3, -0.4, -w + 1, hem, -w - 4.4, hem], ['P', 'q', w + 1.4, -1.4, w - 3, -0.4, w - 1, hem, w + 4.4, hem],
        ['T', 'q', -w, -0.8, 2.2, 0, 0.2, 2.4, w, -0.8, 2.2], ['e', 'g', 0, 0.4, 1.6, 1.6], ['d', 'f', -0.5, -0.2]];
    },
  },
  scarf: {
    spot: 'neck', anchor: 'neck',
    front: ({ neck: w, below }) => [['r', 'r', 2.6, 0.4, 3.4, Math.min(4.4, below - 0.4), 0.8], ['l', 'p', 3, 2.6, 5, 2.6], ['T', 'r', -w, -0.6, 2.4, 0, 0.2, 2.8, w, -0.6, 2.4],
      ['l', 'p', -4.5, -0.6, -4.5, 0.8], ['l', 'p', -0.5, -0.8, -0.5, 1]],
  },
  cap: { spot: 'top', anchor: 'hat', front: [['E', 'u', 0, -0.6, 7, 3.4], ['r', 'U', -5, 1.4, 10, 1.4, 0.7], ['r', 'U', -0.8, -5.2, 1.8, 2]] },
  circlet: {
    spot: 'brow', anchor: 'brow',
    front: ({ brow: w }) => [['t', 'G', -w, 0, 1.6, 0, 1.2, 1.6, w, 0, 1.6], ['t', 'g', -w, -0.8, 1, 0, 0.4, 1, w, -0.8, 1], ['e', 'r', 0, 0.4, 1.5, 1.6], ['d', 'p', -0.5, -0.4]],
  },
  /** For as long as it is on there is nothing else on its head, also of what grows there. */
  helmet: {
    spot: 'top', anchor: 'hat', alone: ['brow', 'bow'], covers: true,
    front: ({ brow: w }) => [['P', 'g', -w - 0.4, 2, -w - 0.2, -1.8, -w * 0.76, -4.8, -w * 0.34, -6.4, w * 0.34, -6.4, w * 0.76, -4.8, w + 0.2, -1.8, w + 0.4, 2],
      ['r', 'G', 1.6, -6, 1.5, 7], ['r', 'f', -w * 0.62, -4, 2, 3.4, 0.8], ['R', 'g', -w - 2.6, 1, w * 2 + 5.2, 2.2, 1.1]],
  },
  /**
   * On a special day (calendar.js), whatever else it has on its head: the hat of that day, or its ears.
   */
  santa: {
    spot: 'top', anchor: 'hat',
    front: [['P', 'r', -5.4, 0.6, -4.2, -3.4, -0.6, -6.6, 3.4, -6.2, 7.4, -3, 5, -2.6, 5.4, 0.6], ['R', 'w', -6.6, -0.6, 13.2, 2.8, 1.4], ['E', 'w', 7.4, -2.2, 2, 2]],
  },
  party: {
    spot: 'top', anchor: 'hat',
    front: [['P', 'u', -4.6, 1.2, 0, -8, 4.6, 1.2], ['l', 'y', -3.4, -0.6, 2.4, -2.6], ['l', 'y', -1.8, -3.8, 1.2, -4.8], ['r', 'q', -4.8, 0.4, 9.6, 1.2, 0.6], ['E', 'r', 0, -8, 1.7, 1.7]],
  },
  hearts: {
    spot: 'top', anchor: 'hat',
    front: [['l', 'R', -2.6, 0, -4.4, -4], ['l', 'R', 2.4, 0, 4.2, -4], ['t', 'r', -5.6, 1.6, 1.4, -3, 0.2, 1.4, 3, 0.2, 1.4, 5.6, 1.6, 1.4], ['s', 'heartBig', -5, -5.6], ['s', 'heartBig', 5, -5.6]],
  },
  topper: {
    spot: 'top', anchor: 'hat',
    front: [['R', 'v', -4.2, -7, 8.4, 7.6, 0.8], ['r', '2', -4.2, -1.8, 8.4, 1.8], ['r', 'g', -1.6, -2.2, 3.2, 2.6], ['r', '2', -0.6, -1.4, 1.2, 1], ['R', 'v', -7, 0, 14, 2, 1]],
  },
  rabbit: {
    spot: 'top', anchor: 'hat',
    front: [['E', 'w', -3.4, -4.6, 2, 5.2, -12], ['e', 'c', -3.4, -4.2, 0.9, 3.6, -12], ['E', 'w', 3.4, -4.6, 2, 5.2, 12], ['e', 'c', 3.4, -4.2, 0.9, 3.6, 12],
      ['t', 'q', -5.8, 1.6, 1.4, -3, 0.2, 1.4, 3, 0.2, 1.4, 5.8, 1.6, 1.4]],
  },
  stars: {
    spot: 'top', anchor: 'hat',
    front: [['R', 'w', -4.2, -7, 8.4, 7.6, 0.6], ['r', 'r', -3, -7, 1.4, 5.2], ['r', 'r', -0.2, -7, 1.4, 5.2], ['r', 'r', 2.6, -7, 1.4, 5.2], ['r', '1', -4.2, -1.8, 8.4, 2.2], ['d', 'w', -3, -1, 0, -1, 3, -1], ['R', 'w', -7, 0.2, 14, 1.9, 0.9]],
  },
  witch: {
    spot: 'top', anchor: 'hat',
    front: [['P', 'q', -4.4, 0.6, -2.2, -4.8, 1.2, -8.2, 4.4, -7.8, 2.4, -5.4, 4.4, 0.6], ['r', 'Y', -4.2, -1.6, 8.4, 1.8], ['r', 'f', -1.2, -1.9, 2.4, 2.2], ['r', 'Y', -0.4, -1.2, 0.9, 0.9], ['R', 'q', -7.4, 0, 14.8, 2, 1]],
  },
  leaves: {
    spot: 'top', anchor: 'hat',
    front: [['t', 'n', -6, 1.4, 1.2, -3, 0, 1.2, 3, 0, 1.2, 6, 1.4, 1.2], ['p', 'r', -6.6, 1.6, -7.4, -1.2, -5, -2, -4, 0.4], ['p', 'Y', -4.4, 0.6, -4.6, -2.8, -2, -3, -1.6, -0.2], ['p', 'R', -1.8, 0, -1.4, -3.6, 1.4, -3.6, 1.6, 0],
      ['p', 'g', 1.6, 0, 2, -3, 4.6, -2.6, 4.2, 0.6], ['p', 'r', 4, 0.6, 5, -2, 7.4, -1.2, 6.6, 1.6], ['E', 'n', 0, 0.6, 1.3, 1.6]],
  },
  bow: { spot: 'bow', anchor: 'hat', front: [['P', 'r', 5.4, 1.2, 1.4, -1.8, 1.4, 4], ['P', 'r', 5.4, 1.2, 9.4, -1.8, 9.4, 4], ['r', 'R', 4.6, 0.2, 1.8, 2.2, 0.6]] },
  hat: { spot: 'top', anchor: 'hat', front: [['R', '1', -3.5, -5.4, 7, 6, 1], ['r', 'r', -3.5, -1.4, 7, 1.4], ['R', '1', -6.5, 0, 13, 1.8, 0.9]] },
  spectacles: { spot: 'eyes', glasses: true },
  heirloom: {
    spot: 'neck', anchor: 'neck',
    front: ({ neck: w, below }) => { const y = Math.min(1.6, below - 2.2); return [['l', 'g', -w, -1, -w / 2, -0.2, 0, 0, w / 2, -0.2, w - 0.6, -1], ['E', 'g', 0, y, 2.2, 2.2], ['d', 'r', -0.5, y - 0.4]]; },
  },
};

// --- age --------------------------------------------------------------------------

const extras = {
  /** The top of its own shell, which a hatchling wears on its first day. */
  shell: { spot: 'top', anchor: 'hat', front: [['s', 'shellCap', 0, -2.4]] },
  /** An elder's beard, under the mouth. */
  beard: [['P', 'w', -4.4, 0, 4.4, 0, 3.4, 2.6, 0, 5, -3.4, 2.6]],
  /** Where a shimmering buddy glints: x, y, and when in the sweep. */
  glints: [[24, 13, 26], [8, 17, 14], [19, 26, 38]],
};

const egg = {
  /** A pale shell, its far side in the buddy's own colour so that it shows on a pale page too. */
  shell: [['e', 'b', 16, 23, 8.8, 8.3], ['e', 'b', 16, 19.9, 7.2, 8.8], ['E', 'l', 15.3, 22.3, 8.2, 7.7], ['E', 'l', 15.4, 19.4, 6.8, 8.4]],
  /** On the pale shell, in the colours of the buddy inside. */
  marks: {
    plain: [['d', 'b', 12, 15, 19, 18, 11, 22, 20, 24, 15, 27, 16, 13]],
    belly: [['e', 'b', 16, 25, 6.4, 5], ['d', 'b', 13, 15, 19, 17, 11, 19]],
    spots: [['e', 'b', 12.5, 16.5, 1.8, 1.8], ['e', 'b', 19.5, 20, 2.2, 2], ['e', 'b', 12.5, 24.5, 2.2, 1.9], ['e', 'b', 19, 27, 1.7, 1.3], ['e', 'b', 18, 13, 1.2, 1]],
    stripes: [['l', 'b', 9, 17, 12, 15, 16, 17, 20, 15, 23, 17], ['l', 'b', 7, 22, 11, 20, 16, 22, 21, 20, 25, 22], ['l', 'b', 8, 27, 12, 25, 16, 27, 20, 25, 24, 27]],
    /** In its own shade, as on the buddy: at the edge of the egg it would look like a hole on the grass. */
    moss: [['e', 'V', 12.2, 15.3, 4, 3], ['e', 'v', 12.4, 14.9, 3.1, 2.1], ['e', 'V', 21, 24.3, 3.9, 3.3], ['e', 'v', 20.6, 23.8, 2.9, 2.4], ['e', 'V', 10.8, 26.2, 3, 2.3], ['e', 'v', 11.1, 25.8, 2.1, 1.5],
      ['d', 'j', 11, 14, 13, 14, 21, 23]],
    runes: [['s', 'runeA', 12, 19], ['s', 'runeB', 16, 23], ['s', 'runeC', 20, 19]],
    stars: [['l', 'b', 10, 23, 13, 18, 17, 21, 21, 16], ['d', 'a', 10, 23, 13, 18, 17, 21, 21, 16, 15, 13, 19, 27]],
  },
  /** Cracks, further along each time. */
  cracks: [
    [['l', 'o', 16, 11, 14, 14, 17, 16]],
    [['l', 'o', 16, 11, 14, 14, 17, 16, 14, 19, 16, 21], ['l', 'o', 8, 20, 11, 21, 13, 19]],
    [['l', 'o', 16, 11, 14, 14, 17, 16, 14, 19, 16, 21], ['l', 'o', 7, 21, 10, 19, 13, 22, 16, 20, 19, 22, 22, 19, 25, 21]],
  ],
};

module.exports = {
  fixed, palettes, weathered, ramps, shadows, brighter,
  parts: { body, head, ears, eyes, tail, wings, feet, pattern },
  stamps, moods, faces, poses, props, wardrobe, extras, egg,
  /** What it has on its head on each of the special days (calendar.js IDS), and on the day they met. */
  festive: { 'new-year': 'party', valentine: 'hearts', patrick: 'topper', easter: 'rabbit', fourth: 'stars', halloween: 'witch', thanksgiving: 'leaves', christmas: 'santa', met: 'party' },
};
