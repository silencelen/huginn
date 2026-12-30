'use strict';
// A session's days as a picture (lib/daypicture): work, waiting for the person and
// helpers, in steps; first as drawn, then as the walk of a transcript brings it.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { picture, STEP_DAY, DAY_STEPS, LIFE_STEPS } = require('../lib/daypicture');
const { sessionGraph, sessionOverview, resetCache } = require('../lib/sessiongraph');

const Q = STEP_DAY;                                      // a quarter of an hour
const NOW = Math.floor(Date.now() / 1000 / Q) * Q + 600;   // ten minutes into one
const said = (ts) => ({ kind: 'user', ts, endTs: ts });
const works = (ts, endTs) => ({ kind: 'action', ts, endTs });
const at = (ago) => Math.floor(NOW / Q) * Q - ago * Q;     // the beginning of the quarter [ago] back
/** What the day says of the quarter [ago] back, as [work, wait, helpers]. */
const quarter = (p, ago) => { const i = (at(ago) - p.day.from) / Q; return [p.day.work[i], p.day.wait[i], p.day.helpers[i] || 0]; };
const quarters = (p, ...ago) => ago.map((q) => quarter(p, q));

test('work, then waiting until the person writes; what is not over yet goes on from `until`', () => {
  const p = picture({ nodes: [said(at(4)), works(at(4), at(3)), said(at(1)), works(at(1), at(1) + 450)] });
  assert.deepStrictEqual(quarters(p, 4, 3, 2, 1), [[100, 0, 0], [0, 100, 0], [0, 100, 0], [50, 0, 0]]);
  assert.deepStrictEqual([p.open, p.until], ['wait', at(1) + 450]);
  assert.strictEqual(p.day.from, at(1 + DAY_STEPS - 1));
  assert.strictEqual(p.day.work.length, DAY_STEPS);
  const still = picture({ nodes: [said(at(3)), works(at(3), at(1))], working: true });
  assert.deepStrictEqual([still.open, still.until], ['work', at(1)]);
});

test('a gap between two steps of work is no waiting', () => {
  const p = picture({ nodes: [said(at(6)), works(at(6), at(5)), works(at(2), at(1)), said(at(0))] });
  assert.deepStrictEqual(quarters(p, 6, 5, 4, 3, 2, 1), [[100, 0, 0], [0, 0, 0], [0, 0, 0], [0, 0, 0], [100, 0, 0], [0, 100, 0]]);
});

test('a question of Claude\'s is waiting, in the middle of a turn too, and while it is open', () => {
  const p = picture({ nodes: [said(at(5)), works(at(5), at(1))], asks: [{ from: at(4), to: at(2) }] });
  assert.deepStrictEqual(quarters(p, 5, 4, 3, 2), [[100, 0, 0], [0, 100, 0], [0, 100, 0], [100, 0, 0]]);
  const open = picture({ nodes: [said(at(5)), works(at(5), at(4))], asks: [{ from: at(4), to: null }], working: true });
  assert.deepStrictEqual([open.open, open.until], ['wait', at(4)]);
});

test('nobody is waited for while a helper is out; the most at once is what a step shows', () => {
  const helpers = [[at(5), at(3)], [at(5) + 60, at(4)], [at(4), at(3)], [at(2), at(2)]];
  const p = picture({ nodes: [said(at(6)), works(at(6), at(5)), works(at(3), at(2)), said(at(0))], helpers });
  assert.deepStrictEqual(quarters(p, 6, 5, 4, 3, 2, 1), [[100, 0, 0], [0, 0, 2], [0, 0, 2], [100, 0, 0], [0, 100, 1], [0, 100, 0]]);
  const out = picture({ nodes: [said(at(6)), works(at(6), at(5))], helpers: [[at(4), at(2)]] });
  assert.deepStrictEqual([out.open, out.until, ...quarters(out, 5, 4, 3)], ['wait', at(2), [0, 100, 0], [0, 0, 1], [0, 0, 1]]);
  const wrote = picture({ nodes: [said(at(6)), works(at(6), at(5)), said(at(2)), works(at(2), at(1))], helpers: [[at(5), at(3)]] });
  assert.deepStrictEqual(quarters(wrote, 4, 3), [[0, 0, 1], [0, 100, 0]]);
});

test('a moment of work is seen, a moment of waiting is not, and no step holds more than all of it', () => {
  const p = picture({ nodes: [said(at(3)), works(at(3), at(3) + 2), said(at(3) + 5), works(at(3) + 5, at(2) - 4), said(at(2)), works(at(2), at(1))] });
  assert.deepStrictEqual(quarters(p, 3, 2), [[100, 0, 0], [100, 0, 0]]);
  const short = picture({ nodes: [said(at(3)), works(at(3), at(3) + 2), said(at(1))] });
  assert.deepStrictEqual(quarter(short, 3), [1, 99, 0]);
});

test('nothing with a time in it, times out of order, the clock set back: no picture, or a sound one', () => {
  assert.strictEqual(picture({ nodes: [] }), null);
  assert.strictEqual(picture({ nodes: [said(null), works(null, null)], asks: [{ from: null, to: null }], helpers: [[null, 5]] }), null);
  const odd = [
    { nodes: [said(at(3)), works(at(3), at(5)), said(at(4)), works(at(1), null)] },
    { nodes: [said(at(3)), works(at(3), NOW + 90_000), said(at(2))] },
    { nodes: [works(5, 6), said(at(3))] },
    { nodes: [said(at(3))], asks: [{ from: at(2), to: at(4) }, { from: null, to: null }, { from: NOW + 50, to: null }] },
    { nodes: [said(at(3))], helpers: [[at(2), at(4)], [null, at(1)], [at(1), NOW + 50]] },
    { nodes: [], helpers: [[at(2), at(1)]] },
    { nodes: [{ kind: 'compact', ts: 50, endTs: 50, durMs: 9e9 }, said(at(1))] },
  ];
  for (const o of odd) {
    const p = picture(o);
    for (const r of [p.day, p.life]) {
      assert.ok(r.work.length > 0 && r.work.length <= LIFE_STEPS && r.wait.length === r.work.length, `${r.work.length}`);
      assert.ok(!r.helpers.length || r.helpers.length === r.work.length);
      assert.ok(r.from + r.step * r.work.length > p.until, 'the last step holds the last moment');
      r.work.forEach((w, i) => assert.ok(w >= 0 && r.wait[i] >= 0 && w + r.wait[i] <= 100, JSON.stringify(o)));
    }
  }
});

test('in every time zone, and on the night the clocks change, a quarter begins with one', () => {
  const p = picture({ nodes: [said(at(3)), works(at(3), at(1))] });
  for (const timeZone of ['America/Los_Angeles', 'Asia/Kathmandu', 'Australia/Lord_Howe', 'Europe/Berlin']) {
    const f = new Intl.DateTimeFormat('en-GB', { timeZone, minute: 'numeric' });
    p.day.work.forEach((_, i) => assert.strictEqual(Number(f.format((p.day.from + i * p.day.step) * 1000)) % 15, 0));
  }
  const midnight = Date.parse('2026-10-26T00:00:00+01:00') / 1000;    // the day before had 25 hours in Berlin
  const d = picture({ nodes: [works(midnight - 25 * 3600, midnight - 1)] }).day;
  assert.ok(d.from <= midnight - 25 * 3600);
  assert.strictEqual(d.work.filter((v) => v === 100).length, 100, 'that day is in it whole');
});

test('five months of days and nights, with helpers, stay far under ten kilobytes', () => {
  const nodes = [];
  const helpers = [];
  for (let t = NOW - 150 * 86_400, i = 0; t < NOW - 4000; t += 2700, i++) {
    nodes.push(said(t), works(t, t + 700 + (i * 37) % 900));
    for (let h = 0; h < 12; h++) helpers.push([t + h * 40, t + 600 + h * 90]);
  }
  const t0 = process.cpuUsage();                         // its own work: what else the computer does is no matter
  const p = picture({ nodes, helpers, asks: [{ from: nodes[1].ts + 10, to: nodes[1].ts + 50 }] });
  const spent = process.cpuUsage(t0);
  const ms = (spent.user + spent.system) / 1000;
  const bytes = JSON.stringify(p).length;
  assert.ok(bytes < 5000, `${bytes} bytes`);
  assert.ok(p.life.work.length > 100 && p.life.work.length <= LIFE_STEPS);
  assert.strictEqual(p.life.from % p.life.step, 0);
  assert.ok(ms < 1000, `${ms} ms for ${nodes.length} blocks and ${helpers.length} helpers`);
});

test('the sums are in seconds, and as exact as what was written', () => {
  // One question a day, answered in a minute, for eight months: a percent of a day is a quarter of an hour.
  const nodes = [];
  for (let d = 240; d >= 0; d--) nodes.push(said(NOW - d * 86_400 - 60), works(NOW - d * 86_400 - 60, NOW - d * 86_400));
  const p = picture({ nodes });
  assert.strictEqual(p.life.step, 86_400);
  assert.deepStrictEqual(p.life.sums, { work: 241 * 60, wait: 240 * 4 * 3600, rest: 240 * (20 * 3600 - 60) });
  assert.ok(p.life.work.reduce((a, b) => a + b, 0) * 864 > 200_000, 'the per cents alone say two days');
  // The last day has 25 hours and what is begun of a quarter, and what was before is not in its sums.
  assert.deepStrictEqual(p.day.sums, { work: 120, wait: 4 * 3600, rest: 20 * 3600 - 60 + (90_600 - 86_460) });
  // As long as it was, and never more than there was time.
  const day = picture({ nodes: [said(at(4)), works(at(4), at(3) + 7), said(at(1)), works(at(1), at(1) + 450)] });
  assert.deepStrictEqual(day.day.sums, { work: Q + 7 + 450, wait: 2 * Q - 7, rest: 0 });
  assert.deepStrictEqual(day.life.sums, day.day.sums);
  // Half a second of a clock that has them is no broken number.
  const odd = picture({ nodes: [said(at(4) + 0.25), works(at(4) + 0.25, at(3) + 0.5)] });
  for (const r of [odd.day, odd.life]) for (const v of Object.values(r.sums)) assert.ok(Number.isInteger(v) && v >= 0, JSON.stringify(r.sums));
});

// ------------------------------------------------------------ through the walk

const iso = (ts) => new Date(ts * 1000).toISOString();
let n = 0;
const claude = (ts, ...content) => ({
  type: 'assistant', uuid: `a${n += 1}`, requestId: `r${n}`, timestamp: iso(ts),
  message: { role: 'assistant', id: `m${n}`, model: 'claude-opus-5-5', content, usage: { input_tokens: 1, output_tokens: 10 } },
});
const uses = (id, name, input = {}) => ({ type: 'tool_use', id, name, input });
const says = (text) => ({ type: 'text', text });
const person = (ts, content) => ({ type: 'user', uuid: `u${n += 1}`, timestamp: iso(ts), message: { role: 'user', content } });
const result = (ts, id) => person(ts, [{ type: 'tool_result', tool_use_id: id, content: 'ok' }]);
const over = (ts) => ({ type: 'system', subtype: 'turn_duration', durationMs: 5, timestamp: iso(ts) });
const jsonl = (list) => `${list.map((r) => JSON.stringify(r)).join('\n')}\n`;

function session(t, records, agents = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'picture-'));
  t.after(() => { resetCache(); fs.rmSync(dir, { recursive: true, force: true }); });
  const file = path.join(dir, 's-alex.jsonl');
  fs.writeFileSync(file, jsonl(records));
  for (const [name, list] of Object.entries(agents)) {
    const f = path.join(dir, 's-alex', 'subagents', name);
    fs.mkdirSync(path.dirname(f), { recursive: true });
    fs.writeFileSync(f, jsonl(list));
    const last = Date.parse(list[list.length - 1].timestamp) / 1000;
    fs.utimesSync(f, last, last);
  }
  return file;
}

test('from a transcript: a question, a helper in the background that is written to again, a scheduled prompt', (t) => {
  const file = session(t, [
    person(at(12), 'please look at the tests'),
    claude(at(12), uses('q1', 'AskUserQuestion')),
    result(at(11), 'q1'),
    claude(at(11), uses('h1', 'Agent', { prompt: 'look', run_in_background: true })),
    result(at(11) + 5, 'h1'),
    claude(at(10), says('A helper is at it.')),
    over(at(10)),
    person(at(8), '<task-notification><task-id>x</task-id></task-notification>'),
    claude(at(7), says('It is done.')),
    over(at(7)),
    person(at(5), 'thanks, go on'),
    claude(at(4), says('Done.')),
    over(at(4)),
  ], {
    'agent-one.jsonl': [person(at(11) + 5, 'look'), claude(at(8), says('ok')), person(at(6), 'and once more'), claude(at(6) + 60, says('ok'))],
    'workflows/wf_1/agent-two.jsonl': [person(at(9), 'look'), claude(at(8), says('ok'))],
  });
  const g = sessionGraph(file, 's-alex', { now: NOW * 1000 });
  assert.deepStrictEqual(quarters(g.picture, 12, 11, 10, 9, 8, 7, 6, 5), [
    [0, 100, 0],        // the question
    [100, 0, 1], [0, 0, 1], [0, 0, 2],
    [0, 0, 0],          // woken by the helper that came back
    [0, 100, 0],        // nobody wrote
    [0, 93, 1],         // the helper's second task, a minute of it
    [100, 0, 0],
  ]);
  assert.deepStrictEqual([g.picture.open, g.picture.until], ['wait', at(4)]);
  assert.deepStrictEqual(sessionGraph(file, 's-alex', { now: (NOW + 9 * 86_400) * 1000 }).picture, g.picture, 'whenever it is asked');
  assert.deepStrictEqual(sessionOverview(file, 's-alex', { now: NOW * 1000 }).picture, g.picture, 'the page without the map says the same');
  assert.strictEqual(g.totals.agentCount, 2, 'a workflow\'s are among the helpers');
});

test('a question that was never answered ends with the next message; one whose session goes on is open', (t) => {
  const file = session(t, [person(at(9), 'plan it'), claude(at(8), uses('p1', 'ExitPlanMode'))]);
  const g = sessionGraph(file, 's-alex', { now: NOW * 1000 });
  assert.deepStrictEqual([g.picture.open, g.picture.until, quarter(g.picture, 9)], ['wait', at(8), [100, 0, 0]]);
  fs.appendFileSync(file, jsonl([person(at(4), 'something else'), claude(at(3), says('ok'))]));
  const more = sessionGraph(file, 's-alex', { now: NOW * 1000 });
  assert.deepStrictEqual([more.picture.open, more.picture.until, ...quarters(more.picture, 8, 5, 4)], ['work', at(3), [0, 100, 0], [0, 100, 0], [100, 0, 0]]);
});

// ------------------------------------------------------------------- at rest

/** What the day says of the quarter [ago] back, as [work, wait, rest]. */
const states = (p, ...ago) => ago.map((q) => { const i = (at(q) - p.day.from) / Q; return [p.day.work[i], p.day.wait[i], p.day.rest[i] || 0]; });

test('who hears from nobody for four hours is at rest, and an open question is not', () => {
  const p = picture({ nodes: [said(at(40)), works(at(40), at(39)), said(at(10)), works(at(10), at(9))] });
  assert.deepStrictEqual(states(p, 40, 39, 24, 23, 11, 10, 9), [[100, 0, 0], [0, 100, 0], [0, 100, 0], [0, 0, 100], [0, 0, 100], [100, 0, 0], [0, 0, 0]]);
  assert.deepStrictEqual([p.open, p.until, p.restsAt], ['wait', at(9), at(9) + 4 * 3600], 'and from `until` on the same');
  const asked = picture({ nodes: [said(at(40)), works(at(40), at(39))], asks: [{ from: at(39), to: null }], working: true });
  assert.deepStrictEqual([asked.open, asked.restsAt], ['wait', null]);
  const late = picture({ nodes: [said(at(40)), works(at(40), at(39)), said(at(10)), works(at(10), at(9))], asks: [{ from: at(39), to: at(10) }] });
  assert.deepStrictEqual([states(late, 23, 11), late.day.rest], [[[0, 100, 0], [0, 100, 0]], []], 'none in all of it: an empty row');
  const working = picture({ nodes: [said(at(4)), works(at(4), at(3))], working: true });
  assert.deepStrictEqual([working.open, working.restsAt], ['work', null]);
});

test('what something else woke rested before; after a helper the four hours begin again', () => {
  const woken = picture({ nodes: [said(at(9)), works(at(9), at(8)), works(at(5), at(4))] });
  assert.deepStrictEqual(states(woken, 9, 8, 6, 5), [[100, 0, 0], [0, 0, 100], [0, 0, 100], [100, 0, 0]]);
  const helped = picture({ nodes: [said(at(60)), works(at(60), at(59)), said(at(4))], helpers: [[at(59), at(30)]] });
  assert.deepStrictEqual(states(helped, 59, 31, 30, 15, 14, 5), [[0, 0, 0], [0, 0, 0], [0, 100, 0], [0, 100, 0], [0, 0, 100], [0, 0, 100]]);
  const back = picture({ nodes: [said(at(60)), works(at(60), at(59))], helpers: [[at(59), at(30)]] });
  assert.deepStrictEqual([back.until, back.restsAt], [at(30), at(30) + 4 * 3600]);
});

test('needed for something the transcript does not tell: waiting, not work, and as long as it lasts', () => {
  const nodes = [said(at(40)), works(at(40), at(2))];
  const p = picture({ nodes, needs: [[at(38), at(6)], [at(6), at(6) + 1], [null, 5]] });
  assert.deepStrictEqual(states(p, 39, 38, 7, 6, 5), [[100, 0, 0], [0, 100, 0], [0, 100, 0], [100, 0, 0], [100, 0, 0]]);
  const still = picture({ nodes, needs: [[at(2) + 6, null]], working: true });
  assert.deepStrictEqual([still.open, still.until, still.restsAt, ...states(still, 3)], ['wait', at(2), null, [100, 0, 0]]);
});

test('from a transcript: hours without a word in a turn, told by what comes next', (t) => {
  const of = (...records) => sessionGraph(session(t, records), 's-alex', { now: NOW * 1000 }).picture;
  const begins = [person(at(60), 'go on'), claude(at(60) + 60, uses('b1', 'Bash'))];
  const long = of(...begins, result(at(20), 'b1'), claude(at(20) + 60, says('Done.')), over(at(20) + 60));
  assert.deepStrictEqual(states(long, 59, 40, 21), [[100, 0, 0], [100, 0, 0], [100, 0, 0]], 'a tool that ran for ten hours');
  const off = of(...begins, person(at(20), 'are you there?'), claude(at(20) + 60, says('Yes.')), over(at(20) + 60));
  assert.deepStrictEqual(states(off, 59, 40, 21, 20), [[0, 0, 0], [0, 0, 0], [0, 0, 0], [7, 0, 0]], 'the server was off, and a person came back');
  const stopped = of(...begins, result(at(20), 'b1'), person(at(20) + 5, '[Request interrupted by user for tool use]'), person(at(19), 'enough'), claude(at(18), says('ok')));
  assert.deepStrictEqual(states(stopped, 59, 40, 21, 19), [[100, 0, 0], [100, 0, 0], [100, 0, 0], [100, 0, 0]], 'the same tool, stopped by the person');
  const unmarked = of(person(at(60), 'go on'), claude(at(60) + 60, says('Done.')), person(at(55), 'thanks'), claude(at(55) + 60, says('ok')));
  assert.deepStrictEqual(states(unmarked, 58, 56), [[0, 100, 0], [0, 100, 0]], 'a turn whose end nobody marked');
  const twice = of(...begins, { ...person(at(40), 'Continue from where you left off.'), isMeta: true }, claude(at(40) + 60, says('Done.')),
    person(at(30), 'and now?'), claude(at(30) + 60, says('ok')), over(at(30) + 60));
  assert.deepStrictEqual(states(twice, 41, 39, 31), [[0, 0, 0], [0, 100, 0], [0, 100, 0]], 'cut once, and then done');
});

test('from a transcript: two questions at once, and one that Claude went on without', (t) => {
  const both = { ...claude(at(9), uses('q1', 'AskUserQuestion')), requestId: 'same' };
  const file = session(t, [person(at(10), 'go on'), both, { ...claude(at(9) + 1, uses('q2', 'AskUserQuestion')), requestId: 'same' }, result(at(6), 'q1')]);
  const first = sessionGraph(file, 's-alex', { now: NOW * 1000 }).picture;
  assert.deepStrictEqual([first.open, ...states(first, 9, 7)], ['wait', [0, 100, 0], [0, 100, 0]], 'the second is open');
  fs.appendFileSync(file, jsonl([{ ...person(at(4), 'Continue from where you left off.'), isMeta: true }, claude(at(4), says('ok')), claude(at(2), says('Done.'))]));
  const more = sessionGraph(file, 's-alex', { now: NOW * 1000 }).picture;
  assert.deepStrictEqual([more.open, ...states(more, 5, 4, 3)], ['work', [0, 100, 0], [100, 0, 0], [100, 0, 0]]);
});

test('from a transcript: a clock that is set back takes what it said of the future along, and one old record does not', (t) => {
  const of = (list, agents) => sessionGraph(session(t, list, agents), 's-alex', { now: NOW * 1000 }).picture;
  const day = 86_400;
  const p = of([
    person(at(50) + day, 'hello'), claude(at(50) + day, uses('q1', 'AskUserQuestion')),
    person(at(9), 'go on'), claude(at(5), says('Done.')), over(at(5)),
  ], { 'agent-one.jsonl': [person(at(50) + day, 'look'), claude(at(49) + day, says('ok')), person(at(8), 'again'), claude(at(7), says('ok'))] });
  assert.deepStrictEqual([p.until, p.open, ...states(p, 9, 6)], [at(5), 'wait', [100, 0, 0], [100, 0, 0]]);
  assert.deepStrictEqual([p.day.helpers.filter((h) => h).length, p.life.work.length < 20], [1, true]);
  const jumped = of([person(at(9), 'go on'), claude(at(9), uses('q1', 'AskUserQuestion')), result(at(9) + day, 'q1'), person(at(5), 'and this'), claude(at(4), says('ok')), over(at(4))]);
  assert.deepStrictEqual([jumped.until, ...states(jumped, 8, 5)], [at(4), [0, 100, 0], [100, 0, 0]], 'it ran ahead while a question was open');
  const ahead = picture({ nodes: [said(at(9)), works(at(9), at(8))], asks: [{ from: at(8), to: NOW + day }], now: NOW });
  assert.strictEqual(ahead.until, NOW);
  // A message that was written while a tool ran bears the time it was written at.
  const late = of([person(at(20), 'go on'), claude(at(20), uses('b1', 'Bash')), result(at(10), 'b1'), person(at(15), 'and this too'), claude(at(9), says('ok')), over(at(9))]);
  assert.deepStrictEqual(states(late, 19, 14, 11), [[100, 0, 0], [100, 0, 0], [100, 0, 0]]);
});
