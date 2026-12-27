'use strict';
// The buddy's feed: everything it is allowed to know about the server, and nothing else.
//
// The buddy is siloed. It never sees a conversation, a file, a name or any text a
// person or a model wrote. What it gets is this feed: a fixed list of event kinds,
// each carrying only numbers, booleans and words from a closed list. appd works
// some of these out from places the buddy may not look (a red test run is found
// in a transcript), but only the count crosses over.
//
// Two steps, each refusing what it does not know:
//   validateEvent  one event against the schema: unknown kinds, unknown fields,
//                  free strings and out-of-range numbers are all refused;
//   summarize      the accepted events of a recent window, folded into a snapshot
//                  (latest values and counts).
// What it notices of that, in the words of its own world, is said by world.js nowLines():
// the ONLY way feed facts reach a model prompt.

const { NAMES } = require('./calendar');

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

const TOOL_KINDS = ['read', 'edit', 'command', 'web', 'agent'];
const MODELS = ['opus', 'sonnet', 'haiku', 'fable', 'other'];
const EFFORTS = ['low', 'medium', 'high', 'xhigh', 'max', 'unknown'];

/**
 * The schema. A field's type is 'pct' (integer 0-100), 'count' (integer >= 0),
 * 'minutes' or 'seconds' (number >= 0), 'bool', or an array of allowed words.
 */
const KINDS = Object.freeze({
  'usage.room': { window: ['five_hour', 'seven_day'], percent: 'pct' },
  'usage.reset': {},
  'account.switched': {},
  'turn.finished': { count: 'count' },
  'turn.long': { minutes: 'minutes' },
  'tool.used': { tool: TOOL_KINDS, count: 'count' },
  // Each run of tests that failed, or passed, and that some passed that had failed before; and how they stand: in how many
  // sessions they fail now, in how many they pass, and the most that failed one after another in one of them.
  'tests.red': {},
  'tests.green': {},
  'tests.mended': {},
  'tests.now': { failing: 'count', passing: 'count', streak: 'count' },
  'prompt.waiting': { count: 'count', oldestMinutes: 'minutes' },
  'prompt.answered': { seconds: 'seconds' },
  'context.used': { percent: 'pct' },
  'context.compacted': {},
  'work.running': { count: 'count' },
  'session.started': {},
  'session.ended': {},
  'client.opened': { client: ['desktop', 'android', 'terminal'] },
  'person.back': { awayMinutes: 'minutes' },
  'server.alerts': { count: 'count', severity: ['none', 'info', 'warning', 'critical'] },
  'server.load': { level: ['normal', 'busy', 'strained'] },
  'server.space': { level: ['plenty', 'short'] },
  'server.outage': {},
  'money.over_budget': { count: 'count' },
  // How fast it goes about goes by this, and it is told to no model.
  'model.running': { model: MODELS, effort: EFFORTS, fast: 'bool' },
  // What today is called, and how many years ago to the day its family and its person met.
  'day.special': { name: ['', ...NAMES], years: 'count' },
  'buddy.hatched': {},
  'buddy.petted': { count: 'count' },
  'buddy.poked': { count: 'count' },
  // How often each of these has been played with it today, the last time now, and how some of that went (state.js PLAYED).
  'buddy.played': { ball: 'count', hide: 'count', lift: 'count', kite: 'count', roast: 'count', stones: 'count', treasure: 'count', hops: 'count', golden: 'count', burnt: 'count' },
  'buddy.hushed': {},
  'buddy.treat': { size: ['snack', 'meal', 'feast'] },
});

const MAX_NUMBER = 10_000_000;

function fieldOk(type, v) {
  if (Array.isArray(type)) return typeof v === 'string' && type.includes(v);
  switch (type) {
    case 'pct': return Number.isInteger(v) && v >= 0 && v <= 100;
    case 'count': return Number.isInteger(v) && v >= 0 && v <= MAX_NUMBER;
    case 'minutes':
    case 'seconds': return typeof v === 'number' && Number.isFinite(v) && v >= 0 && v <= MAX_NUMBER;
    case 'bool': return typeof v === 'boolean';
    default: return false;
  }
}

/** Check one event. @returns {{ ok: true } | { ok: false, why: string }} */
function validateEvent(ev) {
  if (!ev || typeof ev !== 'object' || Array.isArray(ev)) return { ok: false, why: 'not an object' };
  const spec = typeof ev.kind === 'string' && Object.hasOwn(KINDS, ev.kind) ? KINDS[ev.kind] : null;
  if (!spec) return { ok: false, why: 'unknown kind' };
  if (!Number.isFinite(ev.at) || ev.at < 0) return { ok: false, why: 'bad at' };
  for (const key of Object.keys(ev)) {
    if (key === 'kind' || key === 'at') continue;
    if (!Object.hasOwn(spec, key)) return { ok: false, why: `unknown field ${key}` };
  }
  for (const [key, type] of Object.entries(spec)) {
    if (!Object.hasOwn(ev, key)) return { ok: false, why: `missing ${key}` };
    if (!fieldOk(type, ev[key])) return { ok: false, why: `bad ${key}` };
  }
  return { ok: true };
}

const SNAPSHOT = Symbol('buddy.feed.snapshot');

/**
 * How long a reading stands for the present. The daemon looks at least once a minute
 * while there is something to see, so an older one is about something that has ended:
 * a session that closed with a full context, a plan reading that stopped coming.
 */
const FRESH_MS = Object.freeze({
  'usage.room': 20 * MINUTE, 'prompt.waiting': 5 * MINUTE, 'context.used': 5 * MINUTE, 'work.running': 3 * MINUTE, 'model.running': 10 * MINUTE,
  'server.alerts': 20 * MINUTE, 'server.load': 5 * MINUTE, 'server.space': 5 * MINUTE, 'tests.now': 5 * MINUTE,
});

/** That tests pass again which had failed it is glad of for a moment. */
const MENDED_MS = MINUTE;

/**
 * How little room is little. The five hours come back within the day; the week comes back
 * days later, so it counts only once it is nearly spent, and then before the five hours.
 */
const FIVE_HOUR_LOW = 20;
const WEEK_LOW = 5;

/** The window its account runs out of first: { window, percent }, or null while that is not known. */
function tightest(five, week) {
  if (week !== null && week <= WEEK_LOW && (five === null || week < five)) return { window: 'seven_day', percent: week };
  return five === null ? null : { window: 'five_hour', percent: five };
}

function latest(events, kind, pred = () => true) {
  let best = null;
  for (const e of events) if (e.kind === kind && pred(e) && (!best || e.at >= best.at)) best = e;
  return best;
}

function within(events, kind, nowMs, ms) {
  return events.filter((e) => e.kind === kind && e.at <= nowMs && nowMs - e.at <= ms);
}

const sum = (list, f) => list.reduce((s, e) => s + f(e), 0);
const minutesSince = (e, nowMs) => (e ? Math.max(0, Math.round((nowMs - e.at) / MINUTE)) : null);

/**
 * Fold events into a snapshot of the present. Events that fail validation are
 * dropped here as well, so a snapshot can only ever hold schema values, and so are
 * readings too old to be about now.
 * @param o.since   since when the sessions have been watched without a break: a count
 *                  reaches back no further, and is told as reaching no further
 * @param o.steady  ms of a clock that only goes forward, for telling one event from the next
 */
function summarize(events, nowMs, { since = null, steady = nowMs } = {}) {
  const ok = (Array.isArray(events) ? events : [])
    .filter((e) => validateEvent(e).ok && e.at <= nowMs && !(nowMs - e.at > (FRESH_MS[e.kind] ?? Infinity)));

  const five = latest(ok, 'usage.room', (e) => e.window === 'five_hour');
  const week = latest(ok, 'usage.room', (e) => e.window === 'seven_day');
  const tight = tightest(five ? five.percent : null, week ? week.percent : null);
  const watched = Number.isFinite(since) ? Math.max(0, nowMs - since) : Infinity;
  const counted = (kind, ms) => within(ok, kind, nowMs, Math.min(ms, watched));

  const tools = {};
  for (const k of TOOL_KINDS) {
    tools[k] = sum(counted('tool.used', HOUR).filter((e) => e.tool === k), (e) => e.count);
  }
  const recentTools = within(ok, 'tool.used', nowMs, 10 * MINUTE);
  let recentTool = null;
  if (recentTools.length) {
    const byKind = {};
    for (const e of recentTools) byKind[e.tool] = (byKind[e.tool] || 0) + e.count;
    recentTool = Object.entries(byKind).sort((a, b) => b[1] - a[1] || TOOL_KINDS.indexOf(a[0]) - TOOL_KINDS.indexOf(b[0]))[0][0];
  }

  // Where many sessions work there is nearly always one whose tests fail: it goes by how most of them stand.
  const tests = latest(ok, 'tests.now');
  const failing = !!tests && tests.failing > tests.passing;

  const waiting = latest(ok, 'prompt.waiting');
  const ctx = latest(ok, 'context.used');
  const opened = latest(ok, 'client.opened');
  const back = latest(ok, 'person.back');
  const alerts = latest(ok, 'server.alerts');
  const load = latest(ok, 'server.load');
  const space = latest(ok, 'server.space');
  const outage = latest(ok, 'server.outage');
  const over = latest(ok, 'money.over_budget');
  const model = latest(ok, 'model.running');
  const running = latest(ok, 'work.running');
  const waitedMs = waiting && waiting.count > 0 ? waiting.oldestMinutes * MINUTE + (nowMs - waiting.at) : null;
  const lastPet = latest(ok, 'buddy.petted');
  const lastPoke = latest(ok, 'buddy.poked');
  const lastPlay = latest(ok, 'buddy.played');
  const lastHush = latest(ok, 'buddy.hushed');
  const lastTreat = latest(ok, 'buddy.treat');
  const today = latest(ok, 'day.special');
  const treats = { snack: 0, meal: 0, feast: 0 };
  for (const e of within(ok, 'buddy.treat', nowMs, DAY)) treats[e.size]++;

  const snap = {
    at: nowMs,
    steady,
    watchedMinutes: Number.isFinite(watched) ? Math.floor(watched / MINUTE) : null,
    usage: {
      fiveHour: five ? five.percent : null,
      sevenDay: week ? week.percent : null,
      tight,
      low: !!tight && (tight.window === 'seven_day' || tight.percent <= FIVE_HOUR_LOW),
      resetRecently: within(ok, 'usage.reset', nowMs, 15 * MINUTE).length > 0,
      switchedRecently: within(ok, 'account.switched', nowMs, 10 * MINUTE).length > 0,
    },
    work: {
      // Whether the sessions have been looked at lately: unwatched, no turns is not a quiet hour.
      known: !!running,
      turnsHour: sum(counted('turn.finished', HOUR), (e) => e.count),
      turnsDay: sum(counted('turn.finished', DAY), (e) => e.count),
      longTurnsHour: counted('turn.long', HOUR).length,
      tools,
      recentTool,
      running: running ? running.count : 0,
      // While the sessions are looked at, they say when the work is over.
      busy: running ? running.count > 0 : recentTool !== null,
      redHour: counted('tests.red', HOUR).length,
      greenHour: counted('tests.green', HOUR).length,
      greenRecently: within(ok, 'tests.green', nowMs, 10 * MINUTE).length > 0,
      redStreak: tests ? tests.streak : 0,
      failing,
      mended: !failing && within(ok, 'tests.mended', nowMs, MENDED_MS).length > 0,
    },
    waiting: {
      count: waiting ? waiting.count : 0,
      oldestMinutes: waitedMs === null ? 0 : Math.round(waitedMs / MINUTE),
      // Which wait it is: the moment it began, the same at every look, also when the clock has been set in between.
      since: waitedMs === null ? null : Math.round(steady - waitedMs),
    },
    context: {
      percent: ctx ? ctx.percent : null,
      compactedRecently: within(ok, 'context.compacted', nowMs, 30 * MINUTE).length > 0,
    },
    sessions: {
      startedDay: counted('session.started', DAY).length,
      startedRecently: within(ok, 'session.started', nowMs, 10 * MINUTE).length > 0,
      endedDay: counted('session.ended', DAY).length,
    },
    attention: {
      client: opened ? opened.client : null,
      lastOpenedMinutes: minutesSince(opened, nowMs),
      // For how long they had been away, for half an hour from then on, and how long ago they came back.
      backFromMinutes: back && nowMs - back.at <= 30 * MINUTE ? back.awayMinutes : 0,
      backMinutes: minutesSince(back, nowMs),
    },
    server: {
      known: !!(alerts || outage),
      alerts: alerts ? alerts.count : 0,
      severity: alerts ? alerts.severity : 'none',
      load: load ? load.level : null,
      space: space ? space.level : null,
      outage: !!outage && nowMs - outage.at <= 15 * MINUTE,
    },
    money: {
      overBudget: over ? over.count : 0,
    },
    model: model ? { model: model.model, effort: model.effort, fast: model.fast } : null,
    today: { name: today ? today.name : '', years: today ? today.years : 0 },
    own: {
      hatchedMinutes: minutesSince(latest(ok, 'buddy.hatched'), nowMs),
      petsDay: lastPet ? lastPet.count : 0,
      lastPetMinutes: minutesSince(lastPet, nowMs),
      pokesDay: lastPoke ? lastPoke.count : 0,
      lastPokeMinutes: minutesSince(lastPoke, nowMs),
      playedDay: Object.fromEntries(Object.keys(KINDS['buddy.played']).map((k) => [k, lastPlay ? lastPlay[k] : 0])),
      lastPlayMinutes: minutesSince(lastPlay, nowMs),
      lastHushMinutes: minutesSince(lastHush, nowMs),
      treatsDay: treats,
      lastTreat: lastTreat && nowMs - lastTreat.at <= 10 * MINUTE ? lastTreat.size : null,
    },
  };
  Object.defineProperty(snap, SNAPSHOT, { value: true });
  return deepFreeze(snap);
}

function deepFreeze(o) {
  for (const v of Object.values(o)) if (v && typeof v === 'object') deepFreeze(v);
  return Object.freeze(o);
}

function isSnapshot(s) { return !!(s && s[SNAPSHOT]); }

module.exports = { KINDS, TOOL_KINDS, MODELS, EFFORTS, FRESH_MS, validateEvent, summarize, deepFreeze, isSnapshot };
