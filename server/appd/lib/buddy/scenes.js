'use strict';
/**
 * How each of the things goes that the buddy gets up to by itself (doings.js): the way it goes for that, over and over, what is there with it and
 * which picture of that is to be seen when, and what it does when somebody comes upon it. All of it drawn by art/doings.js.
 *
 * A scene is told in the time of its way: a thing of it keeps time with that, and begins its clip anew where the way does. Places are columns and
 * rows of the garden as far as it goes with one tree (garden.js), or of one part of a room.
 *
 * ⚠ A CLIENT THAT KNOWS NO SCENE SEES IT STAND [at] ITS PLACE, with the [plain] ones of those things beside it: whatever is odd to look at without
 * the rest of it is not one of these.
 */

const { stream } = require('./rng');
const { natureOf } = require('./nature');
const { beyond, TURF, UNDER, SNOWMEN } = require('./garden');

/** A row it walks on in front of all that stands along the path, and the one the oak stands on. */
const ROW = TURF + 30;
const TREE = Object.freeze([208, TURF + 4]);
/** So long it takes for a pixel as it walks, and as it runs. */
const WALKS = 42;
const RUNS = 26;

/** The way it goes: each leg from where it is, for so long, to where the next one begins. [high]: so far over the grass there, all the time; [up]: as high as it hops in the middle of that. */
class Way {
  constructor([x, y], right = false) { Object.assign(this, { x, y, high: 0, right, legs: [], ms: 0 }); }

  leg(ms, clip, up = 0) {
    const { x, y, high, right } = this;
    this.legs.push({ at: [x, y], ms, up, high, clip, right });
    this.ms += ms;
    return this;
  }
  /** It is there for so long, [high] over the grass if that is said, and looks to the [right], or not. */
  stays(ms, clip = 'now', { right = this.right, high = this.high } = {}) { Object.assign(this, { right, high }); return this.leg(ms, clip); }
  /** From one of these to the next, over and over until so long is over. */
  turns(ms, clips, each) { for (let t = 0, i = 0; t < ms; t += each, i++) this.stays(Math.min(each, ms - t), clips[i % clips.length]); return this; }
  /** So many hops on the spot. */
  hops(many, { ms = 330, up = 6, clip = 'glad' } = {}) { for (let i = 0; i < many; i++) this.leg(ms, clip, up); return this; }
  /** It gets to column [x] (and row [y], and so [high]) in that time. */
  to(x, ms, clip, { y = this.y, up = 0, high = this.high, right = x === this.x ? this.right : x > this.x } = {}) {
    this.right = right;
    this.leg(ms, clip, up);
    return Object.assign(this, { x, y, high });
  }
  walks(x, { ms = Math.abs(x - this.x) * WALKS, clip = 'walk', ...o } = {}) { return this.to(x, ms, clip, o); }
  /** All at once it is somewhere else: what is told picture by picture. */
  is(x, y, high) { if (x !== this.x || y !== this.y || high !== this.high) this.leg(0, this.legs.at(-1)?.clip || 'now'); return Object.assign(this, { x, y, high }); }
}

/** The steps of a clip as a sheet has them (frames.js), from what [f] says of each moment: which picture, and how far from its place; or null: there is nothing. */
function film(long, f, step = 100) {
  const out = [];
  for (let t = 0; t < long; t += step) {
    const is = f(t) || [NOTHING, 0, 0];
    const now = [is[0], Math.min(step, long - t), Math.round(is[1] || 0), Math.round(is[2] || 0)];
    const last = out.at(-1);
    // A client shows nothing for less than that, and would be late from then on.
    if (last && (now[1] < SHORTEST_MS || (last[0] === now[0] && last[2] === now[2] && last[3] === now[3]))) last[1] += now[1]; else out.push(now);
  }
  return out;
}
/** No step of a clip is shorter than this. */
const SHORTEST_MS = 30;
/** The picture there is of nothing at all. */
const NOTHING = -1;
const part = (t, a, b) => Math.max(0, Math.min(1, (t - a) / (b - a)));
const soft = (u) => u * u * (3 - 2 * u);
/** Which picture of so many, each for so long, is to be seen at [t]. */
const each = (t, many, ms) => Math.floor(t / ms) % many;
/** One that begins at [from]: the pictures from [first] on, each for so long, and then nothing. */
const once = (t, from, many, ms, first = 0) => { const n = Math.floor((t - from) / ms); return n >= 0 && n < many ? [first + n] : null; };

/**
 * A thing of a scene: [name] is that of its drawing without `own`, [f] as film() has it, or a number: that picture, all the time. [plain]: it
 * simply stands there; [only]: it is there only as long as the buddy is at that, such as its shadow, or what it is about to let go of.
 */
const thing = (id, name, at, f = 0, { front = false, plain = false, only = false, step = 100, lit = false } = {}) => ({ id: `own-${id}`, name, at, f, front, plain, only, step, lit });

// ---- where it is found -----------------------------------------------------------------------------------------------------

/** How somebody of that nature takes it: a bold one shows what it can do, a shy one does not want to be seen, and the others feel caught. */
const takesIt = (genome) => { const { bold } = natureOf(genome); return bold > 0 ? 'shows' : bold < 0 ? 'hides' : 'caught'; };
/** What it says to that. The quiet ones say nothing. */
const SAYS = Object.freeze({
  shows: ['Look! Look what I can do!', 'Watch me!', 'Did you see that?', 'And now without holding on!'],
  caught: ['Oh! I was only looking.', 'I was only standing here.', 'Oh. Have you been there for long?'],
  hides: ['There is nobody here.'],
});
/**
 * What it does then, once: beside what it is at, on the grass. After that it goes on with that as if nothing had been.
 * @param at     where on the grass
 * @param right  which way it looks there
 * @param back   { at, high }: where it hops back to at the end, to go on with that
 */
function foundAt(how, at, right, back) {
  const w = shownAt(how, at, right);
  w.right = back.at[0] === w.x ? w.right : back.at[0] > w.x;
  return w.leg(BACK_MS, 'glad', 12).legs;
}
/** Where it is so many ms after the beginning of a way, and how [high]. */
function isAt(way, t) {
  let left = t;
  const i = way.findIndex((leg) => { if (left < leg.ms) return true; left -= leg.ms; return false; });
  const [leg, next] = [way[i], way[(i + 1) % way.length]];
  const k = left / leg.ms;
  return { at: [0, 1].map((n) => Math.round(leg.at[n] + (next.at[n] - leg.at[n]) * k)), high: Math.round(leg.high + (next.high - leg.high) * k) };
}
/** So long it takes to be at it again. */
const BACK_MS = 460;
function shownAt(how, at, right) {
  const w = new Way(at, right);
  if (how === 'shows') return w.leg(420, 'wow', 7).hops(3, { ms: 260, up: 7 }).stays(420, 'blinks').leg(1_150, 'spins', 36).stays(260, 'blinks').stays(1_700, 'cheers');
  if (how === 'caught') return w.leg(420, 'wow', 7).stays(1_000, 'stands').stays(500, 'blinks').stays(2_100, 'sings', { right: !right }).stays(700, 'stands', { right });
  // Whoever it does not see does not see it.
  return w.leg(420, 'wow', 7).stays(1_500, 'shut').stays(900, 'peers').stays(1_100, 'shut').stays(1_100, 'peers').stays(300, 'blinks');
}

// ---- out of doors ------------------------------------------------------------------------------------------------------------

const SCENES = {
  /** From one end to the other and back, twice, in pictures that follow each other faster than one can count them: rope and buddy are never apart. */
  swings({ elders }) {
    // On a young oak, on one with a nest on the other side, and from under the nest there is on this one.
    const is = Math.min(2, elders);
    const [px, py] = [[TREE[0] + 29, TREE[1] - 38], [267, TREE[1] - 50], [267, TREE[1] - 35]][is];
    const small = is !== 1;
    const long = small ? 27 : 50;
    const [each, steps, sides] = [66, 48, 24];
    const at = (i) => Math.round(sides / 2 + (sides / 2) * tri(i / steps));
    const turn = (n) => 0.66 * Math.sin(((n / sides) * 2 - 1) * (Math.PI / 2));
    const row = ROW - 4;
    const w = new Way([px, row], true);
    for (let i = 0; i < steps; i++) {
      const a = turn(at(i));
      w.is(Math.round(px + Math.sin(a) * long), row, row - Math.round(py + Math.cos(a) * long));
      w.stays(each, Math.abs(a) > 0.42 ? 'cheers' : 'sits', { right: i < steps / 4 || i >= (steps * 3) / 4 });
    }
    w.is(px, row, row - Math.round(py + long));
    w.legs[0].high = w.high;
    const f = (t) => [at(Math.min(steps - 1, Math.floor(t / each)))];
    const size = small ? 0 : 1;
    return {
      way: w, still: 12 * each,
      things: [thing('bough', `bough ${is}`, [px, py]), thing('ropes', `ropes ${size}`, [px, py], f, { step: each }), thing('swing', `swing ${size}`, [px, py], f, { front: true, step: each })],
      aside: [px + (small ? 34 : 44), row], looks: false, rest: 0,
    };
  },

  leaves() {
    const [x, y] = [262, ROW + 3];
    const from = x + 90;
    const w = new Way([from, y]);
    w.walks(x + 50, { ms: 1_400, clip: 'walk' }).to(x, 700, 'cheers', { up: 34 });
    const into = w.ms;
    w.stays(1_400, 'gone');
    const pops = w.ms;
    w.to(x, 220, 'wow', { high: 13 }).stays(500, 'wow').turns(1_200, ['glad', 'peers'], 600).stays(900, 'blinks');
    const sinks = w.ms;
    w.to(x, 300, 'glad', { high: 0 }).stays(140, 'gone');
    const out = w.ms;
    w.to(x + 50, 620, 'glad', { up: 26, right: true }).walks(from, { ms: 1_100, clip: 'walk' }).stays(700, 'blinks', { right: false });
    const inside = (t) => t > into && t < out;
    return {
      way: w, still: pops + 900, aside: [x + 50, y], looks: false, rest: 0,
      // It is gone in there, and looks whether anybody is still there.
      hides: new Way([x, y]).stays(2_300, 'gone').to(x, 200, 'peers', { high: 13 }).stays(1_300, 'peers').to(x, 200, 'peers', { high: 0 }).stays(1_800, 'gone').to(x, 200, 'peers', { high: 13 }).stays(1_200, 'peers').stays(200, 'blinks'), hidden: into + 700,
      things: [
        thing('heap', 'heap', [x, y], (t) => [inside(t) ? 1 : 0, t > into && t < into + 420 ? each(t, 2, 60) : 0], { front: true, plain: true, step: 60 }),
        thing('flurry', 'flurry', [x, y - 14], (t) => once(t, into - 40, 18, 85) || once(t, pops, 9, 95) || once(t, out, 13, 85), { only: true, front: true, step: 40 }),
        thing('leaf', 'leaf', [x, y], (t) => (t > pops + 200 && t < sinks ? [0, 5, -41] : null), { only: true, front: true, step: 40 }),
      ],
    };
  },

  boats() {
    const [x, y] = [beyond(289), TURF + 16];
    const w = new Way([x, y], true);
    const long = 9_000;
    for (let n = 0; n < 3; n++) w.to(x + 5, 220, 'bends', { right: true }).stays(140, 'bends').to(x, 200, 'stands', { right: true }).hops(3, { ms: 320, up: 4 }).stays(1_480, 'stands');
    const [shore, far] = [beyond(310), 60];
    return {
      way: w, still: 2_600, aside: [x - 18, y], looks: true, rest: 1_000,
      things: [
        ...[2, 1, 0].map((n) => thing(`boat-${n}`, `boat ${n}`, [shore, TURF - 3 + (n - 1) * 3], (t) => { const u = (t / long - n / 3 + 1) % 1; return u < 0.04 || u > 0.96 ? null : [0, part(u, 0.04, 1) * far, Math.sin(t / 420 + n * 2) * 0.9]; }, { step: 150 })),
        ...[0, 1, 2].map((n) => thing(`next-${n}`, `boat ${n}`, [x, y], (t) => { const u = t - n * 3_000; const before = t - ((n + 2) % 3) * 3_000 - 2_450; return u >= 0 && u < 360 ? [0, 15 + (u / 360) * 7, -6 - (u / 360) * 11] : before >= 0 && before < 550 ? [0, 15, -1] : null; }, { only: true, front: true, step: 60 })),
      ],
    };
  },

  /** One cloud after the other goes by over it, and each of them is something. They are low enough to be there to their upper edge in a window that is wide and not high. */
  clouds() {
    const [x, y] = [92, TURF + 16];
    const w = new Way([x, y]);
    const sky = ['ship', 'self', 'cup'];
    const turn = 6_400;
    for (const what of sky) w.stays(2_300, 'lies').stays(what === 'self' ? 2_600 : 1_500, 'liesGlad').stays(what === 'self' ? 1_500 : 2_600, 'lies');
    return {
      way: w, still: turn + 3_000, aside: [x + 26, y + 2], looks: false, rest: turn + 3_000,
      things: sky.map((what, n) => thing(`cloud-${what}`, `cloud ${what}`, [70, 164], (t) => { const u = (t - n * turn) / turn; return u < 0.02 || u > 0.98 ? null : [Math.min(2, Math.floor(Math.min(u, 1 - u) * 14)), 24 - u * 52]; }, { step: 160 })),
    };
  },

  /** It hops before its lamp, bows with a crown on, grows and grows as it goes nearer to that, and is frightened of itself. */
  shadow() {
    const [x, y] = [560, ROW - 4];
    const w = new Way([x, y], true);
    w.hops(6, { ms: 450, up: 6 }).stays(300, 'stands');
    const crowned = w.ms;
    w.stays(1_900, 'cheers').stays(700, 'bends').stays(1_200, 'cheers');
    const bare = w.ms;
    w.stays(300, 'blinks').walks(x - 10, { ms: 1_500, right: true }).stays(200, 'stands');
    const large = w.ms;
    w.leg(520, 'wow', 5).to(x - 26, 420, 'wow', { right: false }).stays(1_300, 'shut').stays(700, 'peers', { right: true }).walks(x, { ms: 900 }).stays(500, 'blinks');
    const grows = (t) => soft(part(t, bare + 300, large)) - soft(part(t, large + 940, large + 3_300));
    return {
      way: w, still: crowned + 900, aside: [x, y], looks: false, rest: crowned - 100,
      things: [
        thing('screen', 'screen', [x + 66, y], 0, { plain: true }),
        thing('shade', null, [x + 66, y - 9], (t) => {
          const up = t < 2_700 ? Math.abs(Math.sin((t / 450) * Math.PI)) * 6 : 0;
          const n = t >= crowned && t < bare ? (t > crowned + 1_900 && t < crowned + 2_600 ? 2 : 1) : grows(t) > 0.75 ? 5 : grows(t) > 0.45 ? 4 : grows(t) > 0.15 ? 3 : 0;
          return [n, 0, -Math.round(up * 2)];
        }, { only: true, step: 75 }),
        thing('lamp', 'lamp', [x - 28, y + 3], 0, { plain: true, lit: true }),
        thing('crown', 'crown', [x + 1, y], (t) => (t >= crowned && t < bare ? [0, 0, -HEAD + (t > crowned + 1_900 && t < crowned + 2_600 ? 3 : 0)] : null), { only: true, front: true, step: 60 }),
      ],
    };
  },

  rainmusic() {
    const y = ROW + 1;
    const [x, first] = [262, 300];
    const w = new Way([x, y], true);
    for (let i = 0; i < 4; i++) w.stays(760, 'sings').stays(760, 'sways');
    const tune = [0, 2, 1, 3, 4, 3, 1, 2, 0, 3, 2, 4, 1, 3, 0, 2];
    const [beat, falls] = [380, 300];
    return {
      way: w, still: 900, aside: [x, y], looks: true, rest: 900,
      things: [
        thing('parasol', 'parasol', [x - 12, y + 1], 0, { plain: true }), thing('pots', 'pots', [first, y], 0, { plain: true }),
        ...POTS.map(([dx, dy, tall], n) => thing(`drip-${n}`, `drip ${n}`, [first + dx, y + dy - tall + 2], (t) => {
          for (const [i, pot] of tune.entries()) if (pot === n) {
            const u = (t - i * beat + falls + w.ms) % w.ms;
            // It comes down, splashes, and what one hears goes up from there.
            if (u < falls) return [0, 0, Math.floor(u / 60) * 15 - 75];
            const k = Math.floor((u - falls) / 110);
            if (k < 10) return k < 3 ? [1 + k] : [4, Math.sin(k + n) * 3, -12 - (k - 3) * 6];
          }
          return null;
        }, { only: true, front: true, step: 30 })),
      ],
    };
  },

  angel({ spot }) {
    const [x, y] = ANGELS[spot] || ANGELS[0];
    const w = new Way([x, y], true);
    w.turns(4_200, ['glad', 'liesUp'], 300).to(x + 54, 800, 'cheers', { up: 26 }).stays(900, 'stands', { right: false }).stays(300, 'blinks').hops(4, { ms: 380, up: 6 }).stays(700, 'stands');
    const goes = w.ms;
    w.walks(x + 10, { ms: 1_300 }).to(x, 260, 'glad', { up: 5 });
    return {
      way: w, still: 6_800, aside: [x + 54, y], looks: false, rest: 5_000,
      things: [thing('angel', 'angel', [x, y], (t) => (t < 300 ? null : t < 4_200 ? [Math.min(3, Math.floor(t / 900))] : t < goes ? [3] : [t < goes + 500 ? 4 : 5]), { plain: false })],
    };
  },

  tea({ spot, night }) {
    const [sx] = SNOWMEN[spot][1];
    // Beyond the lookout there is more room on the other side of it.
    const d = spot === 2 ? 1 : -1;
    const at = (far) => sx + d * far;
    const y = ROW;
    const w = new Way([at(79), y], d < 0);
    w.turns(3_200, ['sings', 'stands'], 190).stays(1_100, 'stands').stays(300, 'blinks').stays(600, 'bends').hops(9, { ms: 270, up: 4 }).stays(1_200, 'stands').stays(170, 'blinks');
    const cups = [at(33) - 7, at(33) + 8];
    return {
      way: w, still: 6_400, aside: [at(79), y], looks: d < 0, rest: 5_600,
      things: [
        thing('table', 'table', [at(33), y], 0, { plain: true }), ...cups.map((x, n) => thing(`steam-${n}`, 'steam', [x, y - 20], (t) => [(each(t, 6, 190) + n * 2) % 6], { only: true })),
        thing('talk', 'talk', [at(79) - d * 17, y - 20], (t) => (t < 3_200 ? [each(t, 2, 170)] : null), { only: true, step: 85, front: true }),
        thing('dots', 'dots', [sx, y - 52], (t) => (t > 3_400 && t < 5_000 ? [Math.min(2, Math.floor((t - 3_400) / 330))] : null), { only: true, front: true }),
        ...(night ? [thing('lamp', 'lamp', [at(58), y + 5], 0, { plain: true, lit: true })] : []),
      ],
    };
  },

  // ---- in the library ----------------------------------------------------------------------------------------------------

  books() {
    const [first, y] = [12, 0];
    const last = first + 11 * 11;
    const w = new Way([last - 4, y + 5]);
    w.stays(900, 'bends').stays(500, 'glad').walks(first - 6, { ms: 1_900, y: y + 8 }).stays(700, 'blinks', { right: true }).stays(260, 'bends');
    const push = w.ms;
    w.walks(last - 2, { ms: 1_600, y: y + 8 }).stays(1_200, 'wow').hops(4, { ms: 300, up: 5 }).stays(1_400, 'stands').stays(500, 'peers').stays(900, 'stands', { right: false });
    return {
      way: w, still: push + 1_100, aside: [last - 4, y + 5], looks: false, rest: 0,
      things: [thing('books', 'books', [first, y], (t) => [t < push - 60 ? 0 : t > w.ms - 60 ? 0 : Math.min(17, Math.floor((t - push + 60) / 95))], { step: 45, plain: true }), thing('dust', 'dust', [last - 8, y], (t) => once(t, push + 1_650, 7, 75), { only: true, front: true, step: 30 })],
    };
  },

  /** It reads in there until its lamp goes out, for as long as it takes to be glad that this was only the wind. */
  tent() {
    const [x, y] = [72, 3];
    const w = new Way([x, y - 1]);
    w.stays(6_000, 'reads').stays(2_200, 'gone').stays(500, 'blinks').stays(3_300, 'reads');
    return {
      way: w, still: 1_500, aside: [x, y - 1], looks: false, rest: 0,
      // Its lamp goes out, and there are two eyes in the dark.
      hides: new Way([x, y - 1]).stays(6_200, 'gone').stays(300, 'blinks'), hidden: 6_300,
      things: [thing('tent', 'tent', [x, y], (t) => { const u = t - 6_000; return [u < 0 || u >= 2_200 ? 0 : u > 900 && u < 1_040 ? 1 : 2 + each(u, 2, 600)]; }, { step: 30, plain: true })],
    };
  },

  // ---- what takes days ---------------------------------------------------------------------------------------------------

  cart({ step }) {
    const y = ROW + 1;
    if (step === 0 || step === 2) {
      const w = new Way([672, y], true);
      w.stays(2_600, 'hammers').stays(500, 'stands').stays(170, 'blinks').stays(2_600, 'hammers').stays(900, 'peers');
      const beats = (t) => (t < 2_600 || (t > 3_270 && t < 5_870)) && t % 540 > 300 && t % 540 < 480;
      return {
        way: w, still: 400, aside: [672, y], looks: true, rest: 500,
        things: [...(step ? [thing('cart', 'cart', [706, y], 3, { plain: true }), thing('wheel', 'wheel', [728, y + 3], 0, { plain: true })] : [thing('planks', 'planks', [702, y], 0, { plain: true }), thing('wheel', 'wheel', [742, y], 0, { plain: true }), thing('wheel-2', 'wheel', [756, y + 3], 1, { plain: true })]),
          thing('spark', 'spark', [688, y - 9], (t) => (beats(t) ? [each(t, 2, 90)] : null), { only: true, front: true, step: 60 })],
      };
    }
    const sits = 14;
    if (step === 1) {
      const w = new Way([560, y], true);
      Object.assign(w, { high: sits });
      w.to(690, 1_500, 'rides');
      const off = w.ms;
      w.stays(900, 'wow').to(664, 340, 'wow', { high: 0, up: 8 }).stays(1_800, 'low', { right: true }).stays(170, 'blinks').walks(700, { ms: 900 }).walks(716, { ms: 500 });
      const back = w.ms;
      // It pushes it back to where the hill begins.
      w.walks(588, { ms: 5_400, right: false }).stays(500, 'stands').to(560, 420, 'glad', { up: 10, high: sits });
      return {
        way: w, still: off + 400, aside: [664, y], looks: true, rest: off + 1_900,
        things: [
          thing('cart', 'cart', [690, y], (t) => (t < off ? [each(t, 3, 80), -130 + (t / off) * 130, each(t, 2, 80) ? -1 : 0] : t < back ? [3, 0, 1] : [3, -part(t, back, back + 5_400) * 130, 1]), { step: 75 }),
          thing('wheel', 'wheel', [706, y + 1], (t) => (t < off ? null : t < off + 1_900 ? [each(t, 3, 90), soft(part(t, off, off + 1_900)) * 12 * 12] : t < off + 2_600 ? [0, 144] : null), { front: true, step: 60 }),
          thing('dust', 'dust', [690, y], (t) => once(t, off, 7, 80), { only: true, front: true, step: 40 }),
        ],
      };
    }
    const w = new Way([540, y], true);
    Object.assign(w, { high: sits });
    w.to(860, 2_900, 'rides').stays(260, 'glad').to(540, 2_900, 'rides').stays(260, 'glad');
    return {
      way: w, still: 1_400, aside: [750, y], looks: false, rest: 1_450,
      // It goes along under who sits in it.
      things: [{ ...thing('cart', 'cart', [2, 0], (t) => [t % 3_160 < 2_900 ? each(t, 3, 60) : 0, 0, each(t, 2, 75) ? -1 : 0], { step: 60 }), goes: true }],
    };
  },

  balloon({ step }) {
    const [at, y] = SEWN;
    if (step < 2) {
      const w = new Way([at, y], true);
      w.turns(4_200, ['stands', 'bends'], 420).stays(170, 'blinks').stays(1_200, 'peers').turns(2_520, ['stands', 'bends'], 420);
      return { way: w, still: 500, aside: [at, y], looks: true, rest: 0, things: [thing('cloth', 'cloth', [at + 40, y + 2], 0, { plain: true }), ...(step ? [thing('basket', 'basket', [at - 30, y], 0, { plain: true })] : []), thing('needle', 'needle', [at + 12, y - 1], (t) => [Math.floor(t / 420) % 2], { only: true, front: true })] };
    }
    if (step === 2) {
      const w = new Way([at, y], true);
      for (let i = 0; i < 6; i++) w.stays(520, 'stands').stays(620, 'sings');
      w.stays(1_100, 'low').stays(170, 'blinks');
      return { way: w, still: 800, aside: [at, y], looks: true, rest: 0, things: [thing('half', 'half', [at + 44, y], (t) => [t < 6_840 && t % 1_140 > 520 ? 1 : 0], { plain: true, step: 40 }), thing('basket', 'basket', [at - 30, y], 0, { plain: true }), thing('breath', 'breath', [at + 13, y - 9], (t) => (t < 6_840 && t % 1_140 > 520 ? [Math.floor((t % 1_140 - 520) / 210) % 3] : null), { only: true, front: true, step: 40 })] };
    }
    const long = 12_000;
    const x = at + 30;
    const high = (t) => Math.round(soft(part(t, 900, 4_200)) * 29 - soft(part(t, 8_600, 11_000)) * 29 + Math.sin(t / 520) * 1.4 * part(t, 900, 2_000) * (1 - part(t, 9_500, 11_000)));
    const side = (t) => Math.round(Math.sin(t / 1_400) * 5 * part(t, 900, 2_600) * (1 - part(t, 9_000, 11_000)));
    const w = new Way([x, y], false);
    Object.assign(w, { high: IN_BASKET });
    for (let t = 0; t < long; t += 120) { w.is(x + side(t), y, IN_BASKET + high(t)); w.stays(120, t < 1_500 ? 'wow' : t % 3_000 < 1_500 ? 'glad' : 'stands', { right: t % 5_000 > 2_500 }); }
    w.is(x, y, IN_BASKET);
    const goes = (t) => [0, side(t), -high(t)];
    return {
      way: w, still: 5_400, aside: [x - 32, y], looks: true, rest: 0,
      things: [thing('tether', 'tether', [x + 44, y + 2], (t) => [Math.max(0, Math.min(15, Math.round(high(t) / 2)))], { step: 120 }), thing('balloon', 'balloon', [x, y], goes, { step: 120, plain: true }), thing('basket', 'basket', [x, y], goes, { front: true, step: 120, plain: true })],
    };
  },

  /** One who is old buries it, and another one comes upon that. */
  box({ unearths }) {
    const [x, y] = BURIED;
    const dig = (w, from) => { w.stays(4_200, 'digs').stays(300, 'blinks'); return (t) => (t >= from && t < from + 4_200 ? once((t - from) % 700, 0, 7, 75) : null); };
    if (unearths) {
      const w = new Way([x - 84, y], true);
      w.walks(x - SIDE).stays(900, 'peers').stays(400, 'wow');
      const from = w.ms;
      const dirt = dig(w, from);
      const open = w.ms;
      w.leg(420, 'wow', 6).stays(1_200, 'glad').stays(5_200, 'reads').hops(3).walks(x - 84, { ms: 2_400 }).stays(600, 'stands', { right: true });
      return { way: w, still: open + 2_400, aside: [x - SIDE, y], looks: true, rest: open + 100, things: [thing('mark', 'mark', [x, y], (t) => (t < from + 1_400 ? [0] : null), { plain: true }), thing('opened', 'opened', [x, y], (t) => (t >= from + 1_400 ? [0] : null)), thing('dirt', 'dirt', [x, y], dirt, { only: true, front: true, step: 30 })] };
    }
    const w = new Way([x - SIDE, y], true);
    const dirt = dig(w, 0);
    w.stays(700, 'glad').stays(260, 'stands').stays(900, 'bends').stays(500, 'glad');
    const shuts = w.ms;
    w.stays(700, 'bends').leg(420, 'cheers', 8);
    const buried = w.ms;
    w.stays(1_600, 'shut').stays(1_500, 'stands').stays(170, 'blinks').stays(900, 'stands');
    return { way: w, still: 5_200, aside: [x - SIDE, y], looks: true, rest: 5_200, things: [thing('opened', 'opened', [x, y], (t) => (t > 1_400 && t < shuts + 700 ? [0] : null)), thing('mark', 'mark', [x, y], (t) => (t >= buried ? [0] : null), { plain: true }), thing('dirt', 'dirt', [x, y], (t) => dirt(t) || once(t, buried, 7, 75), { only: true, front: true, step: 30 })] };
  },
};
/** Where it buries what is meant for whoever comes after it. */
const BURIED = Object.freeze([176, ROW + 4]);
/** So far beside that it digs. */
const SIDE = 28;
/** So high is its head over its feet, and the edge of the basket over the ground that is on. */
const HEAD = 21;
const IN_BASKET = 6;
/** From -1 over 1 and back in one turn, as a swing goes: its pictures are as far from each other in time as they are drawn. */
const tri = (u) => { const v = (u + 0.25) % 1; return v < 0.5 ? v * 4 - 1 : 3 - v * 4; };
/** Each of its pots: how far from the first, how much further down, and how tall (art/doings.js). */
const POTS = Object.freeze([[0, 0, 14], [25, 3, 11], [52, 0, 17], [80, 3, 9], [103, 0, 19]]);

/** What an app has a word for: what it does, by what it is and how far it has come with that. */
const doesOf = ({ what, step, unearths = false }) => (what === 'cart' && step > 2 ? 'rides' : what === 'balloon' && step > 2 ? 'floats' : what === 'box' && unearths ? 'unearths' : { swings: 'swings', leaves: 'leaps', clouds: 'gazes', tent: 'hideout' }[what] || what);

/**
 * The scene of what it is at.
 * @param o { what, spot, step, unearths, seq }   as doings.js has it      @param o.elders  how many sit in the oak beside the silo      @param o.night  it is dark
 * @param o.genome, o.seed   whose nature it is, and the family's dice for what it says
 * @returns { at, right, way, things, still, found: { how, way, says, rest } }: [found] is what it does once when somebody comes upon it, while its things are as at [rest] of its way, from where it all goes on then; a thing is { id, name, at, front, plain, only, goes, lit, clip }, `goes`: its place is told from the feet of the buddy
 */
function sceneOf({ what, spot = 0, step = 0, unearths = false, seq = 0, elders = 0, night = false, genome, seed }) {
  const { way, things, still, aside, looks, rest, hides = null, hidden = rest } = SCENES[what]({ spot, step, unearths, elders, night });
  const how = takesIt(genome);
  const r = stream(seed, 'doing says', seq);
  const { chatty } = natureOf(genome);
  const says = r.chance(how === 'hides' ? 0.2 : 0.55 + chatty * 0.2) ? r.pick(SAYS[how]) : null;
  return {
    at: way.legs[0].at.slice(), right: way.legs[0].right, way: way.legs, still,
    found: how === 'hides' && hides ? { how, way: hides.legs, says, rest: hidden } : { how, way: foundAt(how, aside, looks, isAt(way.legs, rest)), says, rest },
    things: things.map(({ f, step: by, goes = false, ...it }) => ({ ...it, goes, clip: typeof f === 'number' ? [[f, 1_000]] : film(way.ms, f, by) })),
  };
}
/** The clips of the buddy's own sheet that this takes (frames.js ACTS). */
const clipsOf = ({ way, found }) => [...new Set([...way, ...found.way].map((leg) => leg.clip))].filter((clip) => clip !== 'now' && clip !== 'walk').sort();

// ---- what it leaves ---------------------------------------------------------------------------------------------------------

/** What lies there after each of them, where, and what that is in words. */
const LEAVES = Object.freeze({
  leaves: { name: 'heap', n: 1, at: () => [262, ROW + 3], says: 'A heap of leaves, and somebody has been in it.' },
  boats: { name: 'boat 1', at: () => [beyond(292), TURF + 17], says: 'A paper boat that did not want to go.' },
  clouds: { name: 'lay', at: () => [92, TURF + 18], says: 'Somebody has lain in the grass here for a long time.' },
  shadow: { name: 'evening', at: () => [560, ROW - 4], says: 'A crown and a lamp. There was a play here in the evening.' },
  rainmusic: { name: 'pots', at: () => [300, ROW + 1], says: 'Pots, full of rain. Each of them has its own note.' },
  angel: { name: 'angel', n: 3, at: (spot) => ANGELS[spot] || ANGELS[0], says: 'An angel in the snow. It has ears.' },
  tea: { name: 'table', at: (spot) => [SNOWMEN[spot][1][0] + (spot === 2 ? 33 : -33), ROW], says: 'Two cups. One of them is still full.' },
  books: { name: 'books', n: 17, at: () => [12, 0], house: 'library', says: 'All of its books, one on the other.' },
  tent: { name: 'tent', n: 1, at: () => [72, 3], house: 'library', says: 'Its blankets, over two chairs. Nobody is in there.' },
});
/** An angel is made here, or there while its snowman stands beside the first place. */
const ANGELS = Object.freeze([[112, ROW], [84, ROW + 4]]);
/** What of that it does best, as it writes it down for whoever comes after it. */
const LIKED = Object.freeze({
  swings: 'to swing until I could see over the fence', leaves: 'to jump into the leaves', boats: 'to send paper boats to the sea', clouds: 'to look at the clouds', shadow: 'to play with my shadow',
  rainmusic: 'to listen to the rain in my pots', angel: 'to make angels in the snow', tea: 'to have tea with the snowman', books: 'to set up all the books', tent: 'to read under the blankets',
});
const list = (all) => (all.length > 1 ? `${all.slice(0, -1).join(', ')} and ${all.at(-1)}` : all[0]);
/** The letter in the box, of somebody who [did] that most. */
const letterOf = (did) => `Dear you, whoever you are. I liked best ${did.length ? list(did.map((what) => LIKED[what])) : 'to be here'}. Now it is your turn.`;
/** How far its cart and its balloon have come, as they stand there from one day to the next, by how many steps are done. */
const [PARKED, SEWN] = [[706, ROW + 1], [beyond(66), ROW - 2]];
const STANDS = Object.freeze({
  cart: [
    null, { all: [['cart', 0, 0, 0]], says: 'A cart. Nobody has tried yet whether it goes.' }, { all: [['cart', 3, 0, 0], ['wheel', 0, 22, 3]], says: 'A cart that has lost a wheel.' },
    { all: [['cart', 0, 0, 0]], says: 'The cart has all of its wheels again.' }, { all: [['cart', 0, 0, 0]], says: 'Its cart. It goes down the path, and up again.' },
  ],
  balloon: [
    null, { all: [['cloth', 0, 40, 2]], says: 'Much cloth, and a needle in it. Something is being sewn here.' }, { all: [['cloth', 0, 40, 2], ['basket', 0, -30, 0]], says: 'Much cloth, and a basket. What will that be?' },
    { all: [['half', 0, 44, 0], ['basket', 0, -30, 0]], says: 'A balloon, almost. It waits for a morning without wind.' }, { all: [['cloth', 0, 40, 2], ['basket', 0, -30, 0]], says: 'Its balloon. On a still morning it goes up.' },
  ],
});
/**
 * All that lies or stands there of what it has done (doings.js left, standing), as things a client can show: { id, name, n, at, house, says }.
 * @param nameOf  what the one of that generation is called
 */
function leftBy({ left, standing }, nameOf) {
  return [
    ...standing.flatMap(({ what, step, by, unopened }) => {
      if (what === 'box') return unopened ? [{ id: 'own-left-mark', name: 'mark', n: 0, at: BURIED.slice(), house: null, says: `${nameOf(by) || 'Somebody'} has buried something here, for somebody who is still to come.` }] : [];
      const from = what === 'cart' ? PARKED : SEWN;
      const { all, says } = STANDS[what][step];
      return all.map(([name, n, x, y]) => ({ id: `own-left-${name}`, name, n, at: [from[0] + x, from[1] + y], house: null, says }));
    }),
    ...left.map(({ what, spot, did, by }) => {
      if (what === 'box') return { id: 'own-left-opened', name: 'opened', n: 0, at: BURIED.slice(), house: null, says: `A letter from ${nameOf(by) || 'long ago'}: "${letterOf(did || [])}"` };
      const { name, n = 0, at, house = null, says } = LEAVES[what];
      return { id: `own-left-${name.replace(/ /g, '-')}`, name, n, at: at(spot), house, says };
    }),
  ];
}

// ---- in one still picture ------------------------------------------------------------------------------------------------------

/** The scene as the small meadow has it (garden.js out): where it stands, and what is beside it there as it begins. */
const stillOf = ({ at: [x, y], things }) => ({ stand: [x, y], roam: null, still: things.filter((q) => q.plain && q.clip[0][0] !== NOTHING).map(({ name, clip, at: [px, py] }) => ({ name: `own ${name}`, n: clip[0][0], at: [px, py - Math.max(0, y - TURF - UNDER)] })) });

module.exports = { SCENES, LEAVES, NOTHING, ROW, TREE, HEAD, sceneOf, clipsOf, doesOf, leftBy, stillOf, takesIt, isAt, film };
