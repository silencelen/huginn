'use strict';
// A session's days as a picture: when it worked, when it waited for the person and
// how many helpers ran, in steps small enough to be sent each time.
//
// Every time here is a moment (epoch seconds), and the steps lie on whole multiples of
// their length since the epoch: a reader draws them in its own time zone, on the night
// the clocks change too. Quarters of an hour, for the last day, are inside one hour
// everywhere.
//
//   WORK is a turn, from its message to its last word, without the time a question of
//   Claude's was open.
//   WAIT is from the end of the last work to the next message of a person, for REST_AFTER
//   at most, and as long as a question of Claude's is open or something else needs a
//   person: a permission, or an account that is to be chosen. That leaves no trace in a
//   transcript, and comes from who saw it (lib/needs.js).
//   REST is what comes after so much waiting. And when something else woke the session (a
//   helper that came back, a scheduled prompt, another session), what lay before: nobody
//   was waited for.
//   NOTHING of the three is the time while a helper was out and the session was not at
//   work, and what a session was cut off for in the middle of its work (the server was
//   switched off): the walk tells it by what came next.
//   HELPERS are the transcripts of helpers with something going on in them, the most
//   at once in a step. A helper that is written to again later rests in between.
//
// Pure: the walk (lib/sessiongraph.js) brings the turns, the questions and the helpers.

const STEP_DAY = 900;
/** 25 hours: the last day whole, and "since midnight" too on the night that has an hour twice. */
const DAY_STEPS = 101;
/** The lengths a step of the whole life can have, and how many steps it has at most. */
const STEPS = [900, 1800, 3600, 7200, 14_400, 21_600, 43_200, 86_400, 172_800, 345_600, 604_800];
const LIFE_STEPS = 400;
/** A session that is done and hears from nobody for four hours waits for nobody any more. */
const REST_AFTER = 4 * 3600;
/** Two clocks may be so far apart, and none ran ahead. */
const SKEW = 120;

/** What of [spans] (sorted, apart) is not in [holes] (sorted, apart). */
function without(spans, holes) {
  const out = [];
  let h = 0;
  for (const [a, b] of spans) {
    let at = a;
    while (h > 0 && holes[h - 1][1] > a) h -= 1;
    for (; h < holes.length && holes[h][0] < b; h++) {
      if (holes[h][0] > at) out.push([at, holes[h][0]]);
      at = Math.max(at, holes[h][1]);
    }
    if (b > at) out.push([at, b]);
  }
  return out;
}

/** [spans] sorted and joined where they touch. */
function joined(spans) {
  const out = [];
  for (const [a, b] of spans.filter((s) => s[0] > 0 && s[1] >= s[0]).sort((x, y) => x[0] - y[0])) {
    const last = out[out.length - 1];
    if (last && a <= last[1]) last[1] = Math.max(last[1], b);
    else out.push([a, b]);
  }
  return out;
}

/** Of each step how much lies in [spans], in seconds. */
function secondsIn(spans, { from, step, count }) {
  const out = new Array(count).fill(0);
  for (const [a, b] of spans) {
    for (let i = Math.max(0, Math.floor((a - from) / step)); i < count && from + i * step < b; i++) {
      out[i] += Math.min(b, from + (i + 1) * step) - Math.max(a, from + i * step);
    }
  }
  return out;
}

/** Of each step the most of [spans] that were at once; [] when there were none. */
function mostAtOnce(spans, { from, step, count }) {
  const out = new Array(count).fill(0);
  const moves = [];
  for (const [a, b] of spans) if (a > 0 && b >= from && b >= a) moves.push([Math.max(a, from), 1], [Math.max(b, a + 1), -1]);
  // One that ends as another begins was not there at once with it.
  moves.sort((x, y) => x[0] - y[0] || x[1] - y[1]);
  let n = 0;
  moves.forEach(([at, way], k) => {
    n += way;
    const end = k + 1 < moves.length ? moves[k + 1][0] : at;
    if (n > 0 && end > at) for (let i = Math.floor((at - from) / step); i < count && from + i * step < end; i++) out[i] = Math.max(out[i], n);
  });
  return out.some((v) => v) ? out : [];
}

/**
 * [nodes] in the time that was. A clock that ran ahead and was set back to `ts` when there
 * were `n` of them had written nothing before that later than `ts`; nor is anything later
 * than [now].
 */
function inTime(nodes, ends, resets, now) {
  const out = [];
  let cap = now;
  let k = resets.length - 1;
  for (let i = nodes.length - 1; i >= 0; i--) {
    for (; k >= 0 && i < resets[k].n; k--) cap = Math.min(cap, resets[k].ts);
    const { kind, ts, endTs, durMs } = nodes[i];
    if (!ts || ts > cap + SKEW) continue;
    const end = Math.max(ts, endTs || 0, ends.get(i) || 0);
    out.push({ kind, ts, end: end > cap + SKEW ? Math.max(ts, cap) : end, durMs });
  }
  return out.reverse();
}

/**
 * One row of steps: percent of each step that was work, waiting and rest, and the helpers. A percent of a long step is
 * minutes, and work is rounded up: what all of them are together is said in seconds, beside them.
 */
function rows(grid, { work, wait, rest, helpers }) {
  const part = (s) => (100 * s) / grid.step;
  const [works, waited, rested] = [work, wait, rest].map((spans) => secondsIn(spans, grid));
  const sum = (each) => Math.round(each.reduce((n, s) => n + s, 0));
  // A minute of work is seen in the longest step; a moment of waiting is none.
  const w = works.map((s) => Math.min(100, Math.ceil(part(s))));
  const waits = waited.map((s, i) => Math.min(100 - w[i], Math.round(part(s))));
  const rests = rested.map((s, i) => Math.min(100 - w[i] - waits[i], Math.round(part(s))));
  return {
    from: grid.from, step: grid.step, work: w, wait: waits, rest: rests.some((v) => v) ? rests : [], helpers: mostAtOnce(helpers, grid),
    sums: { work: sum(works), wait: sum(waited), rest: sum(rested) },
  };
}

const gridOf = (first, until, step) => {
  const from = Math.floor(first / step) * step;
  return { from, step, count: Math.floor(until / step) - from / step + 1 };
};

/**
 * What was written says all of it, and not when it is asked: whoever is told that
 * nothing was written since still has the picture that is true.
 *
 * @param nodes    the map's blocks, in their order (lib/sessiongraph.js)
 * @param ends     place of a block -> until when its turn went on after it
 * @param asks     [{from, to}] questions of Claude's; `to` null: still open
 * @param needs    [[from, to], …] when something else needed a person; `to` null: it still does
 * @param off      [[from, to], …] when the session was cut off in the middle of its work
 * @param resets   [{n, ts}, …] the clock was set back to `ts` when there were `n` blocks
 * @param helpers  [[from, to], …] in any order
 * @param working  the last turn is not over
 * @param now      epoch seconds: nothing was written later than that
 * @returns null for a session in which nothing has a time, else
 *   {until, open, restsAt, day: {from, step, work, wait, rest, helpers, sums}, life: {…}}: known
 *   up to `until`, the last thing that was written; from there on `open` goes on, and
 *   waiting is rest from `restsAt` on (null: it does not come to that)
 */
function picture({ nodes, ends = new Map(), asks = [], needs = [], off = [], resets = [], helpers = [], working = false, now = Infinity }) {
  const work = [];
  const gaps = [];                                     // [from, to, a person ended it]
  let last = 0;                                        // when the last work ended, or the last message came
  let first = 0;
  let was = null;
  for (const { kind, ts, end, durMs } of inTime(nodes, ends, resets, now)) {
    const from = kind === 'compact' ? ts - (durMs || 0) / 1000 : ts;
    // What comes after a compaction is the same turn, and its first word takes a while.
    if (last && from > last && (was !== 'compact' || kind === 'user')) gaps.push([last, from, kind === 'user']);
    if (kind !== 'user') work.push([from, end]);
    if (!first) first = ts;
    last = Math.max(last, end);
    was = kind;
  }
  const late = now + SKEW;
  const out = helpers.filter(([a, b]) => a > 0 && b >= a && b <= late);
  const open = asks.filter((q) => q.from && q.from <= late).map((q) => [q.from, q.to > late ? now : q.to]);
  const until = Math.max(last, ...open.map(([a, b]) => (b === null ? a : b)), out.reduce((n, [, b]) => Math.max(n, b), 0));
  if (!until) return null;
  const asked = [...open, ...needs.filter(([a]) => a > 0 && a <= until)];
  const questions = joined(asked.map(([a, b]) => [a, Math.min(b ?? until, until)]));
  const isOpen = [...open, ...needs].some(([, b]) => b === null);
  if (!working && last) gaps.push([last, until, true]);
  const away = joined(out);
  const still = joined(off);
  const wait = [];
  const rest = [];
  for (const [a, b, person] of gaps) {
    for (const [x, y] of without(without([[a, b]], away), still)) {
      const till = person ? Math.min(y, x + REST_AFTER) : x;
      if (till > x) wait.push([x, till]);
      if (y > till) rest.push([till, y]);
    }
  }
  first = [...work, ...questions, ...out].reduce((n, [a]) => (a > 0 ? Math.min(n, a) : n), first || until);
  const is = {
    work: without(without(joined(work), questions), still),
    wait: joined([...wait, ...questions]),
    rest: without(joined(rest), questions),
    helpers: out,
  };
  const step = STEPS.find((s) => gridOf(first, until, s).count <= LIFE_STEPS) || Math.ceil((until - first) / (LIFE_STEPS - 1) / 604_800) * 604_800;
  const goesOn = working && !isOpen ? 'work' : 'wait';
  return {
    until,
    open: goesOn,
    restsAt: goesOn === 'wait' && !isOpen ? Math.max(last, away.length ? away[away.length - 1][1] : 0) + REST_AFTER : null,
    day: rows({ from: (Math.floor(until / STEP_DAY) - DAY_STEPS + 1) * STEP_DAY, step: STEP_DAY, count: DAY_STEPS }, is),
    life: rows(gridOf(first, until, step), is),
  };
}

module.exports = { picture, STEP_DAY, DAY_STEPS, LIFE_STEPS, REST_AFTER };
