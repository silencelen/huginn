'use strict';
// What the buddy learns of the server: session looks become waits, turns and
// sessions; the plan reading becomes room left, a reset or a switch. No name ever
// crosses into an event.

const { test } = require('node:test');
const assert = require('node:assert');
const O = require('../lib/buddy/observe');
const F = require('../lib/buddy/feed');

const T0 = Date.UTC(2026, 11, 22, 10, 0);
const MIN = 60_000;

const row = (name, state, more = {}) => ({ name, state, stateSince: Math.floor(T0 / 1000) - 600, ...more });

test('the first look raises no edges, only the present', () => {
  const { events } = O.sessionEvents(null, [row('alpha', 'running'), row('beta', 'attention')], T0);
  assert.deepStrictEqual(events.map((e) => e.kind), ['prompt.waiting', 'work.running']);
  assert.deepStrictEqual([events[0].count, Math.round(events[0].oldestMinutes)], [1, 10], 'a wait older than the daemon keeps its age');
});

test('later looks see turns finish, prompts answered, sessions come and go', () => {
  const a = O.sessionEvents(null, [row('alpha', 'running'), row('beta', 'attention'), row('gamma', 'idle')], T0);
  const b = O.sessionEvents(a.look, [row('alpha', 'idle'), row('beta', 'running'), row('delta', 'idle')], T0 + 30_000);
  const kinds = b.events.map((e) => e.kind).sort();
  assert.deepStrictEqual(kinds, ['prompt.answered', 'prompt.waiting', 'session.ended', 'session.started', 'turn.finished', 'work.running']);
  const answered = b.events.find((e) => e.kind === 'prompt.answered');
  assert.strictEqual(answered.seconds, 630);
  for (const e of b.events) assert.ok(F.validateEvent(e).ok, JSON.stringify(e));
  assert.ok(!JSON.stringify(b.events).match(/alpha|beta|gamma|delta/), 'no session name crosses');
});

test('a look at the server itself tells what it could measure, and nothing else', () => {
  assert.deepStrictEqual(O.hostEvents({ load: 'strained', space: 'plenty' }, T0), [{ kind: 'server.load', at: T0, level: 'strained' }, { kind: 'server.space', at: T0, level: 'plenty' }]);
  assert.deepStrictEqual(O.hostEvents({ load: null, space: 'short' }, T0).map((e) => e.kind), ['server.space']);
  for (const none of [null, undefined, {}, { load: null, space: null }]) assert.deepStrictEqual(O.hostEvents(none, T0), []);
  for (const e of O.hostEvents({ load: 'busy', space: 'short' }, T0)) assert.ok(F.validateEvent(e).ok && O.STATE_KINDS.has(e.kind), e.kind);
});

test('a look at the work tells what was used, how the tests went, and how they stand', () => {
  const tests = { red: 2, green: 1, mended: 1, failing: 0, passing: 1, streak: 0 };
  const events = O.workEvents({ tools: { read: 3, edit: 0, command: 2, web: 0, agent: 0 }, tests }, T0);
  assert.deepStrictEqual(events, [
    { kind: 'tool.used', at: T0, tool: 'read', count: 3 }, { kind: 'tool.used', at: T0, tool: 'command', count: 2 },
    { kind: 'tests.red', at: T0 }, { kind: 'tests.red', at: T0 }, { kind: 'tests.green', at: T0 }, { kind: 'tests.mended', at: T0 },
    { kind: 'tests.now', at: T0, failing: 0, passing: 1, streak: 0 },
  ]);
  for (const e of events) assert.ok(F.validateEvent(e).ok, e.kind);
  // How they stand is a reading, the rest has happened: one says the same over and over, and the others add up.
  assert.deepStrictEqual(events.map((e) => O.STATE_KINDS.has(e.kind)), [false, false, false, false, false, false, true]);
});

test('which tools were used and how tests went is kept for as long as it is told, and what happened for a day', () => {
  const b = O.createBuffer();
  b.push({ kind: 'tool.used', at: T0, tool: 'edit', count: 1 }, T0);
  b.push({ kind: 'tests.red', at: T0 }, T0);
  b.push({ kind: 'turn.finished', at: T0, count: 1 }, T0);
  const kinds = (minutes) => b.events(T0 + minutes * MIN).map((e) => e.kind);
  assert.deepStrictEqual([kinds(59), kinds(61), kinds(23 * 60)], [['tool.used', 'tests.red', 'turn.finished'], ['turn.finished'], ['turn.finished']]);
});

test('a look at a great many test runs pushes nothing else out of what is remembered', () => {
  const tools = Object.fromEntries(F.TOOL_KINDS.map((k) => [k, 0]));
  const b = O.createBuffer();
  for (let i = 0; i < 24 * 60; i++) {
    const t = T0 + i * MIN;
    b.push({ kind: 'turn.finished', at: t, count: 1 }, t);
    for (const e of O.workEvents({ tools, tests: { red: 1000, green: 0, mended: 0, failing: 1, passing: 0, streak: 1000 } }, t)) b.push(e, t);
  }
  assert.strictEqual(b.events(T0 + (24 * 60 - 1) * MIN).filter((e) => e.kind === 'turn.finished').length, 24 * 60);
});

test('a long turn is timed from when this module first saw it running', () => {
  const a = O.sessionEvents(null, [row('alpha', 'running')], T0);
  const b = O.sessionEvents(a.look, [row('alpha', 'running', { stateSince: Math.floor((T0 + 9 * MIN) / 1000) })], T0 + 9 * MIN);
  const c = O.sessionEvents(b.look, [row('alpha', 'idle')], T0 + 12 * MIN);
  assert.deepStrictEqual(c.events.filter((e) => e.kind === 'turn.long'), [{ kind: 'turn.long', at: T0 + 12 * MIN, minutes: 12 }]);
});

test('a permission prompt is a pause in a turn, not its end, and waiting is not working', () => {
  // One turn: 12 minutes of work in four stretches, with three prompts of 5 minutes between them.
  let look = null;
  const seen = [];
  const at = (minute, state) => { const r = O.sessionEvents(look, [row('alpha', state)], T0 + minute * MIN); look = r.look; seen.push(...r.events); };
  for (let m = 0; m <= 27; m++) at(m, m === 27 ? 'idle' : m % 8 >= 3 ? 'attention' : 'running');
  const of = (kind) => seen.filter((e) => e.kind === kind);
  assert.strictEqual(of('turn.finished').length, 1);
  assert.deepStrictEqual(of('turn.long').map((e) => e.minutes), [12]);
  assert.strictEqual(of('prompt.answered').length, 3);
  // Answered with a no, it ends there; a prompt with no turn before it (a new session's first question) ends nothing.
  look = null; seen.length = 0;
  at(0, 'running'); at(1, 'attention'); at(2, 'idle');
  assert.strictEqual(of('turn.finished').length, 1);
  look = null; seen.length = 0;
  at(0, 'idle'); at(1, 'attention'); at(2, 'idle');
  assert.strictEqual(of('turn.finished').length, 0);
});

test('the running model comes out as kinds, and how full its context is does not come out at all', () => {
  const a = O.sessionEvents(null, [row('alpha', 'running', { compacting: false })], T0);
  const rows = [
    row('alpha', 'running', { compacting: true, context: { percent: 91.6 }, model: 'Opus 5.5', effort: 'xhigh', fast: { on: true }, activityAt: 5 }),
    row('beta', 'running', { contextPercent: 40, model: 'Sonnet 5.5', activityAt: 1 }),
  ];
  const b = O.sessionEvents(a.look, rows, T0 + MIN);
  const by = Object.fromEntries(b.events.map((e) => [e.kind, e]));
  assert.deepStrictEqual(b.events.filter((e) => /context|compact/.test(JSON.stringify(e))), []);
  assert.deepStrictEqual([by['model.running'].model, by['model.running'].effort, by['model.running'].fast], ['opus', 'xhigh', true]);
  assert.strictEqual(O.modelFamily('claude-haiku-5-5'), 'haiku');
  assert.strictEqual(O.modelFamily('Fable 5.2'), 'fable');
  assert.strictEqual(O.modelFamily(null), 'other');
});

test('the plan reading is room left; a jump up is a reset, a new account a switch', () => {
  const plan = (five, week, acct) => ({ limits: [{ kind: 'session', percent: five }, { kind: 'weekly_all', percent: week }], account: { accountUuid: acct } });
  const a = O.planEvents(null, plan(82, 40, 'u1'), T0);
  assert.deepStrictEqual(a.events, [
    { kind: 'usage.room', at: T0, window: 'five_hour', percent: 18 },
    { kind: 'usage.room', at: T0, window: 'seven_day', percent: 60 },
  ]);
  const b = O.planEvents(a.look, plan(3, 41, 'u1'), T0 + MIN);
  assert.ok(b.events.some((e) => e.kind === 'usage.reset'));
  const c = O.planEvents(b.look, plan(50, 10, 'u2'), T0 + 2 * MIN);
  assert.ok(c.events.some((e) => e.kind === 'account.switched'));
  assert.ok(!c.events.some((e) => e.kind === 'usage.reset'), 'a switch is not also a reset');
  assert.ok(!JSON.stringify(c.events).includes('u2'), 'the account is compared, never copied');
  assert.deepStrictEqual(O.planEvents(null, null, T0).events, []);
});

test('an old plan reading: a window that has reset since is full, and one nobody renews is not told', () => {
  const plan = (percent, resetsAt, fetchedAt, acct = 'u1') => ({ limits: [{ kind: 'session', percent, resetsAt: new Date(resetsAt).toISOString() }], account: { accountUuid: acct }, fetchedAt });
  const a = O.planEvents(null, plan(97, T0 + 5 * MIN, T0), T0 + MIN);
  assert.deepStrictEqual(a.events.map((e) => e.percent), [3]);
  const b = O.planEvents(a.look, plan(97, T0 + 5 * MIN, T0), T0 + 6 * MIN);
  assert.deepStrictEqual(b.events.map((e) => [e.kind, e.percent]), [['usage.room', 100], ['usage.reset', undefined]]);
  const c = O.planEvents(a.look, plan(97, T0 + 300 * MIN, T0), T0 + 20 * MIN);
  assert.deepStrictEqual([c.events, c.look], [[], a.look], 'the login expired twenty minutes ago, say');
  // The new account's reading has no five-hour row yet: the old one's number is not its.
  const d = O.planEvents(a.look, { limits: [], account: { accountUuid: 'u2' }, fetchedAt: T0 + 2 * MIN }, T0 + 2 * MIN);
  assert.strictEqual(d.look.five, null);
});

test('more room is a reset that has just been only when the room before was read a short while ago', () => {
  const plan = (percent, fetchedAt) => ({ limits: [{ kind: 'session', percent }], account: { accountUuid: 'u1' }, fetchedAt });
  const kinds = (r) => r.events.map((e) => e.kind);
  const a = O.planEvents(null, plan(95, T0), T0);
  assert.deepStrictEqual(kinds(O.planEvents(a.look, plan(3, T0 + 15 * MIN), T0 + 15 * MIN)), ['usage.room', 'usage.reset']);
  assert.deepStrictEqual(kinds(O.planEvents(a.look, plan(3, T0 + 180 * MIN), T0 + 180 * MIN)), ['usage.room'], 'some time in three hours');
  // Looks that brought nothing new do not make the last reading any younger.
  const b = O.planEvents(a.look, plan(95, T0), T0 + 14 * MIN);
  const c = O.planEvents(O.planEvents(b.look, null, T0 + 15 * MIN).look, plan(95, T0), T0 + 16 * MIN);
  assert.deepStrictEqual([kinds(c), kinds(O.planEvents(c.look, plan(3, T0 + 20 * MIN), T0 + 20 * MIN))], [[], ['usage.room']]);
});

test('a login that nobody can name for a while is no other account, nor is it known to be the same', () => {
  const { fingerprint } = require('../lib/accounts');
  const plan = (percent, account) => ({ limits: [{ kind: 'session', percent }], account });
  const nameless = (token) => ({ accountUuid: null, slug: fingerprint({ claudeAiOauth: { refreshToken: token } }) });
  const kinds = (r) => r.events.map((e) => e.kind);
  const a = O.planEvents(null, plan(95, { accountUuid: 'u1', slug: 'u1' }), T0);
  const b = O.planEvents(a.look, plan(3, nameless('one')), T0 + MIN);
  const c = O.planEvents(b.look, plan(4, nameless('two')), T0 + 2 * MIN);
  assert.deepStrictEqual([kinds(b), kinds(c)], [['usage.room'], ['usage.room']]);
  // When somebody can say: by its uuid, or by the name it is saved under.
  assert.deepStrictEqual(kinds(O.planEvents(c.look, plan(5, { accountUuid: 'u1' }), T0 + 3 * MIN)), ['usage.room', 'usage.reset']);
  assert.deepStrictEqual(kinds(O.planEvents(c.look, plan(95, { accountUuid: null, slug: 'u1' }), T0 + 3 * MIN)), ['usage.room'], 'the room of nobody knows whom was not its');
  assert.deepStrictEqual(kinds(O.planEvents(c.look, plan(5, { accountUuid: null, slug: 'u2' }), T0 + 3 * MIN)), ['usage.room', 'account.switched']);
  // Where nobody could ever say, more room is still a reset.
  const d = O.planEvents(null, plan(95, nameless('one')), T0);
  assert.deepStrictEqual(kinds(O.planEvents(d.look, plan(3, nameless('two')), T0 + MIN)), ['usage.room', 'usage.reset']);
});

test('a reading the daemon kept says whose it is, so that the next one is held against its own', () => {
  const { lift } = require('./appd-lift');
  const kept = (of) => lift(['buddyPlan'], { planCache: { data: null }, liveLogin: () => of, hstate: () => ({ lastReading: { of, limits: [{ kind: 'session', percent: 95 }], readAt: T0 } }) }).fns.buddyPlan();
  const kinds = (look, account) => O.planEvents(look, { limits: [{ kind: 'session', percent: 10 }], account }, T0 + MIN).events.map((e) => e.kind);
  const { look } = O.planEvents(null, kept('u1'), T0);
  assert.deepStrictEqual(kinds(look, { accountUuid: 'u1', slug: 'u1' }), ['usage.room', 'usage.reset']);
  assert.deepStrictEqual(kinds(look, { accountUuid: 'u2', slug: 'u2' }), ['usage.room', 'account.switched']);
  assert.deepStrictEqual(kinds(look, { accountUuid: null, slug: 'd2bb5b5355116d27' }), ['usage.room'], 'another login, for all anybody knows');
});

test('a reading grows old by time that passes, not by a clock that is set', () => {
  const plan = { limits: [{ kind: 'session', percent: 100 }], account: { accountUuid: 'u1' }, fetchedAt: T0 };
  let up = 7000;
  const a = O.planEvents(null, plan, T0 + 2 * MIN, up);
  for (const set of [6 * 60, -6 * 60]) {
    up += MIN;
    assert.deepStrictEqual(O.planEvents(a.look, plan, T0 + set * MIN, up).events.map((e) => e.percent), [0], `set by ${set} minutes`);
  }
  assert.deepStrictEqual(O.planEvents(a.look, plan, T0 + 2 * MIN, 7000 + 13 * MIN).events.map((e) => e.percent), [0]);
  assert.deepStrictEqual(O.planEvents(a.look, plan, T0 + 2 * MIN, 7000 + 14 * MIN).events, [], 'two minutes old when it was first seen');
});

test('a day of events is told after one look at the clock', () => {
  let asked = 0;
  const b = O.createBuffer({ uptime: () => { asked++; return 5000; } });
  for (let i = 0; i < 300; i++) b.push({ kind: 'turn.finished', at: T0, count: 1 }, T0);
  assert.strictEqual(asked, 300);
  assert.deepStrictEqual([b.events(T0).length, asked], [300, 301]);
});

test('a state that is forgotten is no longer told, and nothing else goes with it', () => {
  const b = O.createBuffer();
  b.push({ kind: 'usage.room', at: T0, window: 'five_hour', percent: 5 }, T0);
  b.push({ kind: 'usage.room', at: T0, window: 'seven_day', percent: 70 }, T0);
  b.push({ kind: 'work.running', at: T0, count: 1 }, T0);
  b.push({ kind: 'usage.reset', at: T0 }, T0);
  b.forget('usage.room');
  assert.deepStrictEqual(b.events(T0).map((e) => e.kind), ['work.running', 'usage.reset']);
});

test('projects over their budget are a number, and the newest one counts', () => {
  assert.deepStrictEqual(O.budgetEvent(2, T0), { kind: 'money.over_budget', at: T0, count: 2 });
  assert.strictEqual(O.budgetEvent(null, T0).count, 0, 'nobody could say');
  const b = O.createBuffer();
  assert.strictEqual(b.push(O.budgetEvent(2, T0), T0), true);
  assert.strictEqual(b.push(O.budgetEvent(1, T0 + 1), T0 + 1), true);
  assert.deepStrictEqual(b.events(T0 + 1).map((e) => e.count), [1]);
  assert.strictEqual(b.push(O.budgetEvent('orchard', T0), T0), false, 'never a name');
});

test('the buffer keeps the newest of each state and a day of edges, and refuses free text', () => {
  const logs = [];
  const b = O.createBuffer({ log: (l) => logs.push(l) });
  assert.strictEqual(b.push({ kind: 'prompt.waiting', at: T0, count: 1, oldestMinutes: 1 }, T0), true);
  b.push({ kind: 'prompt.waiting', at: T0 + 1, count: 3, oldestMinutes: 2 }, T0 + 1);
  b.push({ kind: 'usage.room', at: T0, window: 'five_hour', percent: 50 }, T0);
  b.push({ kind: 'usage.room', at: T0, window: 'seven_day', percent: 70 }, T0);
  b.push({ kind: 'turn.finished', at: T0 - 2 * 24 * 3600_000, count: 1 }, T0);
  b.push({ kind: 'turn.finished', at: T0, count: 1 }, T0);
  assert.strictEqual(b.push({ kind: 'turn.finished', at: T0, count: 1, note: 'fixed the login bug' }, T0), false);
  assert.strictEqual(b.push({ kind: 'session.named', at: T0, name: 'alpha' }, T0), false);
  const evs = b.events(T0);
  assert.deepStrictEqual(evs.filter((e) => e.kind === 'prompt.waiting').map((e) => e.count), [3]);
  assert.strictEqual(evs.filter((e) => e.kind === 'usage.room').length, 2);
  assert.strictEqual(evs.filter((e) => e.kind === 'turn.finished').length, 1, 'an edge older than a day is gone');
  assert.strictEqual(logs.length, 2);
  const snap = F.summarize(evs, T0 + 1);
  assert.strictEqual(snap.waiting.count, 3);
});
