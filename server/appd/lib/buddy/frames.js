'use strict';
/**
 * Moving pictures of a buddy: the clips a client plays.
 *
 * A client keeps no art and no timing of its own. It is given a sheet: every
 * picture once, a palette, and clips over the pictures. It plays what fits:
 *   now      what the buddy is doing, for as long as it is doing it (a loop)
 *   walk     the same buddy on the move, when it wanders the window (a loop)
 *   petted   its answer to a pet, and
 *   poked    to a poke: played once, at the touch, before the server has answered
 * An egg has its own sheet: waiting (a loop) and hatching (once). So has the buddy that looks over
 * an edge, on a phone: now and walk, seen from its chin up. And so has each elder in its nest: now
 * and petted, with the brim of the nest before it.
 *
 * A picture is 32 strings of 32 letters ("." is see-through); the palette turns
 * letters into colours. A step of a clip is [picture, milliseconds, dx, dy]: dx and
 * dy move the picture on the client's own ground, in buddy pixels (a hop is up, so
 * negative), and are left out when they are both 0.
 */

const S = require('./sprite');
const { mix } = require('./land');
const { piece } = require('./drawn');

// A step here is [milliseconds, what roles() is told on top of the look, dx, dy].
const rest = (ms) => [ms, {}];
const breath = (ms) => [ms, { breath: true }];
const blink = (ms = 120) => [ms, { blink: true }];

const HOP = [[130, { breath: true }], [110, { wings: 1 }, 0, -2], [130, { wings: -1, beat: 1 }, 0, -4], [110, { beat: 1 }, 0, -2], [150, { breath: true, beat: 1 }], [260, { beat: 1 }]];
const WORK = [[300, { beat: 0 }], [240, { beat: 1, breath: true }], [300, { beat: 0 }], [240, { beat: 1, breath: true }], [300, { beat: 0 }], [240, { beat: 1, breath: true }],
  [120, { beat: 0, blink: true }], [260, { beat: 0 }], [240, { beat: 1, breath: true }]];

/** One loop for each pose (mood.js). What it holds and how it looks come from its mood and pose. */
const NOW = {
  idle: [rest(560), breath(560), rest(420), blink(), breath(560), rest(560),
    [180, { breath: true, tail: 1 }], breath(180), [180, { breath: true, tail: 1 }],
    rest(560), breath(560), blink(110), rest(130), blink(110), [140, { ears: -1 }], rest(300), breath(560)],
  asleep: [[1100, { breath: true, beat: 0 }], [1100, { beat: 1 }]],
  waiting: [rest(620), breath(620), rest(480), blink(), breath(620)],
  worried: [[520, { beat: 0 }], [520, { beat: 1, breath: true }], [380, { beat: 0 }], [120, { beat: 1, blink: true }], [520, { beat: 1, breath: true }]],
  huddled: [[110, { breath: true }, 1, 0], breath(110), [110, { breath: true }, 1, 0], breath(700)],
  stretching: [[420, { breath: true, beat: 0 }], [240, { beat: 1 }], [900, { tall: true, ears: 1, beat: 0 }], [240, { beat: 1 }]],
  glad: [...HOP, ...HOP, rest(480), blink(), [480, { breath: true, beat: 1 }]],
  tired: [rest(1000), breath(1000), rest(800), blink(260), breath(1000)],
  reading: [rest(900), breath(900), blink(130), rest(700), [260, { beat: 1 }]],
  hammering: WORK,
  stirring: WORK,
  spyglass: [rest(900), breath(700), [900, { beat: 1 }], [700, { beat: 1, breath: true }]],
  sparks: [[260, { beat: 0 }], [260, { beat: 1, breath: true }]],
  // What it likes to do best, while there is nothing else to do.
  humming: [[420, { beat: 0 }], [420, { beat: 1, breath: true, tail: 1 }], [420, { beat: 0 }], [420, { beat: 1, breath: true }]],
  painting: [[700, { beat: 0 }], [420, { beat: 1, breath: true }], [380, { beat: 0 }], [420, { beat: 1, breath: true }], [120, { beat: 0, blink: true }], [900, { beat: 0, breath: true }]],
  watering: [[900, { beat: 0 }], [500, { beat: 1, breath: true }], [500, { beat: 1 }], [500, { beat: 1, breath: true }], [120, { beat: 0, blink: true }]],
  napping: [[1300, { breath: true, beat: 0 }], [1300, { beat: 1 }]],
  /** Up with somebody at night. */
  lantern: [[700, { beat: 0 }], [700, { beat: 1, breath: true }], [560, { beat: 0 }], [120, { beat: 1, blink: true }], [700, { beat: 1, breath: true }]],
};
/** A prompt has waited long: it hops with its sign up. */
const POP_OUT = [...HOP, ...HOP, rest(520), breath(520)];
const WALK = [[130, { step: 1, tail: 1 }, 0, -1], breath(110), [130, { step: 2 }, 0, -1], [110, { breath: true, tail: 1 }]];
const PETTED = [[160, { breath: true, beat: 0 }], [160, { beat: 0, tail: 1 }], [160, { breath: true, beat: 1 }], [160, { beat: 1, tail: 1 }], [160, { breath: true, beat: 0 }], [320, { beat: 0 }]];
const POKED = [breath(70), [140, { ears: 1 }, 0, -3], [110, { ears: 1 }, 0, -2], breath(120), rest(420)];

/** It takes a nap, and somebody wants to play: it opens its eyes, looks at that, and shuts them again. */
const PEEKS = [[260, { blink: true }], [1100, {}], [140, { blink: true }], [900, { breath: true }], [320, { blink: true }]];

const EGG_WAITING = [[1400, {}], [130, { lean: -1 }], [90, {}], [130, { lean: 1 }], [90, {}], [130, { lean: -1 }], [900, {}]];
const EGG_HATCHING = [[120, { lean: -1 }], [120, { lean: 1 }], [420, { crack: 1 }], [120, { crack: 1, lean: 1 }], [120, { crack: 1, lean: -1 }],
  [420, { crack: 2 }], [110, { crack: 2, lean: -1 }], [110, { crack: 2, lean: 1 }], [520, { crack: 3 }]];
const HATCHED = [[260, { breath: true, beat: 0 }], [160, { beat: 1 }, 0, -3], [220, { breath: true, beat: 1 }], [700, { beat: 0 }]];

/**
 * What else it does while it is at something of its own (scenes.js): how it is drawn for that, over and over. A face has nothing floating round
 * it there (`bare`), [quarters] of a turn put it on its back or upside down, and `none` of it is to be seen while it is inside something.
 */
const [FLAP, FALL] = [{ wings: 1 }, { wings: -1, breath: true }];
const own = (mood, steps, o = {}) => ({ steps: steps.map(([ms, how = {}]) => [ms, { bare: true, ...how }]), as: { pose: 'idle', mood, ...o } });
const ACTS = Object.freeze({
  stands: own('content', [[620], [620, { breath: true }]]),
  blinks: own('content', [[130, { blink: true }], [900]]),
  bends: own('content', [[340, { breath: true }], [340, { breath: true, beat: 1, tail: 1 }]]),
  digs: own('content', [[350, FLAP], [350, FALL]]),
  sits: own('content', [[600, { breath: true }]]),
  glad: own('pleased', [[190, FLAP], [190, FALL]]),
  cheers: own('delighted', [[260, { ...FLAP, tall: true, ears: 1 }], [260, { wings: -1, tall: true, ears: 1 }]]),
  rides: own('delighted', [[150, { ...FLAP, ears: -1 }], [150, { ears: -1, breath: true }]]),
  wow: own('poked', [[400, { ears: 1 }]]),
  low: own('tired', [[900], [900, { breath: true }]]),
  peers: own('sleepy', [[700], [700, { breath: true }]]),
  shut: own('resting', [[900], [900, { breath: true }]]),
  sings: own('humming', [[380], [380, { breath: true }]]),
  sways: own('humming', [[190, { tail: 1, ...FLAP }], [190, { breath: true }]]),
  lies: own('content', [[900, { quarters: 3 }], [900, { quarters: 3, breath: true }], [130, { quarters: 3, blink: true }], [770, { quarters: 3 }]]),
  liesGlad: own('pleased', [[700, { quarters: 3 }], [700, { quarters: 3, breath: true }]]),
  liesUp: own('pleased', [[300, { ...FLAP, breath: true }]]),
  spins: own('pleased', [0, 1, 2, 3].map((quarters) => [96, { quarters }])),
  reads: { steps: NOW.reading, as: { pose: 'reading', mood: 'content' } },
  hammers: { steps: [[300, { beat: 0 }], [240, { beat: 1, breath: true }]], as: { pose: 'hammering', mood: 'content' } },
  gone: { steps: [[1_000, { none: true }]], as: { pose: 'idle', mood: 'content' } },
});

/** [canvas] by so many quarters of a turn, round the middle of what is on it. On its back it lies on the ground, wherever that has put it. */
function turned(canvas, quarters) {
  const all = canvas.flatMap((c, i) => (c === null ? [] : [[i % S.SIZE, Math.floor(i / S.SIZE), c]]));
  const [xs, ys] = [0, 1].map((k) => all.map((a) => a[k]));
  const [cx, cy] = [xs, ys].map((v) => (Math.min(...v) + Math.max(...v)) / 2);
  const by = all.map(([x, y, c]) => { let [p, q] = [x - cx, y - cy]; for (let k = 0; k < quarters; k++) [p, q] = [-q, p]; return [Math.round(p + S.SIZE / 2 - 0.5), Math.round(q), c]; });
  const down = Math.max(...ys) - Math.max(...by.map(([, y]) => y));
  const out = new Array(canvas.length).fill(null);
  for (const [x, y, c] of by) if (x >= 0 && x < S.SIZE && y + down >= 0 && y + down < S.SIZE) out[(y + down) * S.SIZE + x] = c;
  return out;
}
/** The clips of those of [names] there are. */
function actsOf(names, r, as) {
  const draw = (by) => ({ quarters = 0, none = false, ...step }) => { if (none) return new Array(S.SIZE * S.SIZE).fill(null); const canvas = as(by)(step); return quarters ? turned(canvas, quarters) : canvas; };
  return Object.fromEntries(names.map((name) => [name, r.clip(ACTS[name].steps, draw(ACTS[name].as))]));
}

/** Fast mode hurries it along, and an old buddy takes its time on its feet. */
const ZOOMIES = 0.6;
const UNHURRIED = 1.5;

/** A shimmer's band of light: how far it moves each step, and when it starts over. */
const GLEAM_STEP = 4;
const GLEAM_SPAN = 72;

/** Gathers clips, keeping each distinct picture once. Looking [over] an edge it hops behind that, not off it: the picture shows more of it. */
function reel(look, over = false) {
  const frames = [];
  const seen = new Map();
  let gleam = 0;
  const keep = (canvas) => {
    const rows = S.rows(canvas);
    const key = rows.join('');
    if (!seen.has(key)) { seen.set(key, frames.length); frames.push(rows); }
    return seen.get(key);
  };
  const clip = (steps, draw, pace = 1) => steps.map(([ms, o, dx = 0, dy = 0]) => {
    // The band moves on with every step, so a shimmering buddy has more pictures.
    if (look.shimmer) gleam = (gleam + GLEAM_STEP) % GLEAM_SPAN;
    const step = [keep(draw(over ? { ...o, gleam, over, up: -dy } : { ...o, gleam })), Math.round(ms * pace)];
    const move = over ? 0 : dy;
    return dx || move ? [...step, dx, move] : step;
  });
  return { frames, clip };
}

/** What it is doing now, and the same buddy on the move. */
function about(look, o, { clip }, as) {
  // It puts its tool down to walk, but keeps hold of its sign, and of its light.
  const free = o.pose === 'waiting' || o.pose === 'lantern' ? {} : { pose: 'idle', mood: 'content' };
  const pace = o.zoomies ? ZOOMIES : 1;
  return {
    now: clip(o.popOut ? POP_OUT : NOW[o.pose] || NOW.idle, as({}), pace),
    walk: clip(WALK, as(free), o.stage === 'elder' ? pace * UNHURRIED : pace),
  };
}

/** Draws [look] in one state after another, for one sheet. */
function drawer(look, o) {
  const memo = S.newMemo();
  return (more) => (step) => S.roles(look, { ...o, ...more, ...step }, memo);
}

/**
 * Everything a client needs to show this buddy as it is now.
 * @param look { parts, shimmer }
 * @param o { stage, pose, mood, outfit, warns, dressed, festive, sign, popOut, zoomies }   as state.view() gives them
 * @param o.acts  what else it does just now, by the names above
 */
function buddySheet(look, { acts = [], ...o } = {}) {
  const r = reel(look);
  const as = drawer(look, o);
  const clips = {
    ...about(look, o, r, as),
    petted: r.clip(PETTED, as({ pose: 'idle', mood: 'petted' })),
    poked: r.clip(POKED, as({ pose: 'idle', mood: 'poked' })),
    ...(o.pose === 'napping' && { peeks: r.clip(PEEKS, as({ pose: 'tired', mood: 'tired' })) }),
    ...actsOf(acts, r, as),
  };
  return { size: S.SIZE, palette: S.paletteOf(look, o.stage), frames: r.frames, clips };
}

/** The same buddy looking over an edge, which is where the ground is in its other sheet; and as it is [petted] there, where it can be. */
function peekSheet(look, o = {}, { petted = false } = {}) {
  const r = reel(look, true);
  const as = drawer(look, o);
  const clips = { ...about(look, o, r, as), ...(petted && { petted: r.clip(PETTED, as({ pose: 'idle', mood: 'petted' })) }) };
  return { size: S.SIZE, palette: S.paletteOf(look, o.stage), frames: r.frames, clips };
}

/** The egg before it hatches, and hatching into the buddy inside. */
function eggSheet(look) {
  const { frames, clip } = reel(look);
  const memo = S.newMemo();
  const egg = (step) => S.eggRoles(look, step, memo);
  const chick = (step) => S.roles(look, { stage: 'hatchling', mood: 'refreshed', shell: true, ...step }, memo);
  const clips = { waiting: clip(EGG_WAITING, egg), hatching: [...clip(EGG_HATCHING, egg), ...clip(HATCHED, chick)] };
  return { size: S.SIZE, palette: S.paletteOf(look), frames, clips };
}

/** The row of an elder's picture the brim of its nest is on. */
const BRIM = 30;
/** By night they sit in the dark: so much of this is in their colours then. */
const DARK = ['#1d2553', 0.3];

/**
 * An elder where it lives now. Its pictures fit the garden's to the pixel (garden.js): the brim is in them, and
 * they are not mirrored again.
 * @param o { night, weather, dusk, asleep, right, festive }   the light and the weather its garden has; whether it sleeps, as by night if
 *   nothing is said; whether it looks right, as one left of the trunk does; and what it has on its head on a special day (art.js festive)
 * @param o.gone  it is down on the grass: there is only the nest
 */
function elderSheet(look, { night = false, weather = null, dusk = false, asleep = night, right = false, festive = null, gone = false } = {}) {
  const r = reel(look);
  const as = drawer(look, { stage: 'elder', pose: asleep ? 'asleep' : 'idle', mood: asleep ? 'sleeping' : 'content', festive });
  const clips = { now: r.clip(asleep ? NOW.asleep : NOW.idle, as({}), UNHURRIED), petted: r.clip(PETTED, as({ pose: 'idle', mood: 'petted' })) };
  const palette = { ...S.paletteOf(look, 'elder') };
  if (night) for (const c of Object.keys(palette)) palette[c] = mix(palette[c], ...DARK);
  const nest = piece('nest', { night, weather, dusk });
  const [left, top] = [S.SIZE / 2 - nest.foot[0], BRIM - nest.foot[1]];
  const brim = (x, y) => (x >= left && x < left + nest.wide && y >= top && y < top + nest.tall ? nest.cells[(y - top) * nest.wide + x - left] : null);
  const free = [...'0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'].filter((c) => !palette[c]);
  const letters = new Map([...new Set(nest.cells)].filter(Boolean).map((colour, i) => [colour, free[i]]));
  for (const [colour, letter] of letters) palette[letter] = colour;
  if (gone) {
    const rows = Array.from({ length: S.SIZE }, (_, y) => Array.from({ length: S.SIZE }, (_, x) => letters.get(brim(x, y)) || '.').join(''));
    return { size: S.SIZE, palette: Object.fromEntries([...letters].map(([colour, letter]) => [letter, colour])), frames: [rows], clips: { now: [[0, 1_000]], petted: [[0, 1_000]] } };
  }
  const frames = r.frames.map((rows) => rows.map((row, y) => {
    const own = right ? [...row].reverse() : [...row];
    return own.map((c, x) => letters.get(brim(x, y)) || c).join('');
  }));
  return { size: S.SIZE, palette, frames, clips };
}

/** One still picture: the family in the garden, a widget. */
function still(look, o = {}) {
  return { size: S.SIZE, palette: S.paletteOf(look, o.stage), rows: S.rows(S.roles(look, o)) };
}

module.exports = { NOW, ACTS, BRIM, buddySheet, peekSheet, eggSheet, elderSheet, still };
