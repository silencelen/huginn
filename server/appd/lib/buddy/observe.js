'use strict';
/**
 * What the buddy may know of the server, turned into feed events (feed.js KINDS):
 * counts and kinds only, worked out from facts the daemon already holds.
 *
 * ⚠ NO NAMES CROSS. A session's name is used here only as a key between two looks
 * and never enters an event; the plan's account is compared, never copied. Every
 * event goes through feed.validateEvent in the buffer, so a field the schema does
 * not know cannot reach the buddy even by mistake.
 */

const F = require('./feed');
const { agedLimits } = require('../autoswitch');

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;
/** An edge is kept for a day, but for these: they come at every look, and are told for an hour at most. */
const KEPT_MS = Object.freeze(Object.fromEntries(['tool.used', 'tests.red', 'tests.green', 'tests.mended'].map((kind) => [kind, 60 * MINUTE])));
/** Of the test runs of one look no more than these are told one by one. */
const RUNS_MAX = 20;
/** A turn this long is a long one. */
const LONG_TURN_MS = 10 * MINUTE;
/** Room in the five-hour window jumping up by this much is a reset. */
const RESET_JUMP = 30;
/** A plan reading older than this says nothing about now. */
const PLAN_STALE_MS = 15 * MINUTE;

/**
 * Kinds where only the newest event matters: a new one replaces the old (per
 * window, for usage). Every other kind is an edge, kept for a day.
 */
const STATE_KINDS = new Set([
  'usage.room', 'prompt.waiting', 'context.used', 'server.alerts', 'server.load', 'server.space',
  'money.over_budget', 'model.running', 'work.running', 'tests.now', 'client.opened', 'person.back',
]);

function keyOf(ev) {
  return ev.kind === 'usage.room' ? `${ev.kind}:${ev.window}` : ev.kind;
}

/**
 * The feed the hub keeps in memory: the newest of each state kind, and a day of edges.
 * What an event is told as is how long ago it was, by [uptime]: a clock that is set makes
 * no event older, or news again. It is asked once for all of them.
 * @param o.uptime  ms that only ever go forward; without one the times it is given are taken as they are
 */
function createBuffer({ keepMs = DAY, maxEdges = 4000, log = () => { }, uptime = (now) => now } = {}) {
  const latest = new Map();
  let edges = [];
  const refused = new Set();
  const age = (held, up) => Math.max(0, up - held.from);
  const fresh = (up) => edges.filter((h) => age(h, up) <= (KEPT_MS[h.ev.kind] ?? keepMs));
  return {
    /** @returns whether the event was kept */
    push(ev, now = Date.now()) {
      const ok = F.validateEvent(ev);
      if (!ok.ok) {
        const k = `${ev && ev.kind}:${ok.why}`;
        if (!refused.has(k)) { refused.add(k); log(`buddy: feed event refused (${k})`); }
        return false;
      }
      const up = uptime(now);
      const held = { ev, from: up - (now - ev.at) };
      if (STATE_KINDS.has(ev.kind)) { latest.set(keyOf(ev), held); return true; }
      edges.push(held);
      if (edges.length > maxEdges) edges = edges.slice(-maxEdges);
      edges = fresh(up);
      return true;
    },
    /** What was known of a kind is known no longer. */
    forget(kind) {
      for (const [k, { ev }] of latest) if (ev.kind === kind) latest.delete(k);
      edges = edges.filter(({ ev }) => ev.kind !== kind);
    },
    events(now = Date.now()) {
      const up = uptime(now);
      return [...latest.values(), ...fresh(up)].map((h) => ({ ...h.ev, at: now - age(h, up) }));
    },
    size: () => latest.size + edges.length,
  };
}

/** A model's family from Claude Code's display name or an id. */
function modelFamily(name) {
  const s = String(name || '').toLowerCase();
  if (s.includes('opus')) return 'opus';
  if (s.includes('sonnet')) return 'sonnet';
  if (s.includes('haiku')) return 'haiku';
  if (s.includes('fable') || s.includes('mythos')) return 'fable';
  return 'other';
}

const pct = (v) => Math.max(0, Math.min(100, Math.round(v)));

/**
 * One look at the session list (the daemon's listSessions rows).
 *
 * A turn runs from the first look that finds its session working to the first that
 * finds it neither working nor asking: a permission prompt is a pause in a turn, not
 * its end, and the time it stood waiting is not counted as work.
 * @param prev  the previous look, or null for the first (which raises no edges)
 * @param up    ms of a clock that only goes forward: how long something lasted is taken by it
 * @returns {{ events: object[], look: object }}
 */
function sessionEvents(prev, rows, now = Date.now(), up = now) {
  const look = { at: up, rows: Object.create(null) };
  const events = [];
  let waiting = 0;
  let running = 0;
  let oldest = null;
  let ctx = null;
  let newest = null;
  for (const r of Array.isArray(rows) ? rows : []) {
    if (!r || typeof r.name !== 'string') continue;
    const st = typeof r.state === 'string' ? r.state : null;
    const was = prev ? prev.rows[r.name] : undefined;
    const inTurn = !!(was && was.turn);
    let waitSince = null;
    if (st === 'attention' && was && was.state === 'attention') waitSince = was.waitSince;
    else if (st === 'attention') {
      // The state file says when it began, by a clock that may have been set since: no earlier
      // than the last look, which did not find it waiting.
      const waited = Number.isFinite(r.stateSince) ? Math.max(0, now - r.stateSince * 1000) : 0;
      waitSince = Math.max(up - waited, prev ? prev.at : -Infinity);
    }
    // When the turn began, by this module's own looks: the state file's time moves on
    // every tool call, so it is not when the run began.
    let turn = null;
    if (st === 'running') turn = inTurn ? { ...was.turn } : { since: up, waited: 0 };
    else if (st === 'attention' && inTurn) turn = { ...was.turn };
    if (turn && was && was.state === 'attention' && prev) turn.waited += Math.max(0, up - prev.at);
    const rec = { state: st, compacting: !!r.compacting, turn, waitSince };
    look.rows[r.name] = rec;
    if (st === 'running') running++;
    if (st === 'attention') {
      waiting++;
      if (oldest === null || rec.waitSince < oldest) oldest = rec.waitSince;
    }
    if (st === 'running' || st === 'attention') {
      const p = r.context && Number.isFinite(r.context.percent) ? r.context.percent : (Number.isFinite(r.contextPercent) ? r.contextPercent : null);
      if (p !== null) ctx = ctx === null ? p : Math.max(ctx, p);
      const act = Number.isFinite(r.activityAt) ? r.activityAt : 0;
      if (st === 'running' && r.model && (!newest || act > newest.act)) newest = { act, r };
    }
    if (!prev) continue;
    if (!was) { events.push({ kind: 'session.started', at: now }); continue; }
    if (inTurn && !turn) {
      events.push({ kind: 'turn.finished', at: now, count: 1 });
      const worked = up - was.turn.since - was.turn.waited;
      if (worked >= LONG_TURN_MS) events.push({ kind: 'turn.long', at: now, minutes: Math.round(worked / MINUTE) });
    }
    if (was.state === 'attention' && st === 'running') {
      events.push({ kind: 'prompt.answered', at: now, seconds: Math.max(0, Math.round((up - was.waitSince) / 1000)) });
    }
    if (!was.compacting && rec.compacting) events.push({ kind: 'context.compacted', at: now });
  }
  if (prev) for (const name of Object.keys(prev.rows)) if (!(name in look.rows)) events.push({ kind: 'session.ended', at: now });
  events.push({ kind: 'prompt.waiting', at: now, count: waiting, oldestMinutes: oldest === null ? 0 : Math.max(0, (up - oldest) / MINUTE) });
  events.push({ kind: 'work.running', at: now, count: running });
  if (ctx !== null) events.push({ kind: 'context.used', at: now, percent: pct(ctx) });
  if (newest) {
    const r = newest.r;
    events.push({
      kind: 'model.running', at: now, model: modelFamily(r.model),
      effort: F.EFFORTS.includes(r.effort) ? r.effort : 'unknown',
      fast: !!(r.fast && r.fast.on === true),
    });
  }
  return { events, look };
}

/** The first `session` and `weekly_all` rows of a normalised plan (lib/plan.js). */
function windowsOf(plan) {
  const out = { five: null, week: null };
  for (const l of (plan && Array.isArray(plan.limits)) ? plan.limits : []) {
    if (!l || !Number.isFinite(l.percent)) continue;
    if (l.kind === 'session' && out.five === null) out.five = l.percent;
    if (l.kind === 'weekly_all' && out.week === null) out.week = l.percent;
  }
  return out;
}

const NO_PLAN = Object.freeze({ five: null, fiveAt: null, account: null, fetchedAt: null, readAt: null });

/** What a login goes by while nobody can say whose it is (`fingerprint` of lib/accounts.js). */
const TOKEN_PRINT = /^[0-9a-f]{16}$/;

/**
 * Whose reading this is, or null while nobody can say. The print of a login's token is no name: a Claude run fetches
 * a new token every few hours, and each of them would be another account.
 */
function accountOf(plan) {
  const { accountUuid, slug } = plan.account || {};
  return accountUuid || (slug && !TOKEN_PRINT.test(slug) ? slug : null);
}

/**
 * One look at the plan reading (the daemon's cached normalised plan): room LEFT in
 * each window, a reset, and an account switch. A window whose reset time has passed
 * is full again, whatever the reading said, and a reading that has not been renewed
 * for a while (the login expired, say; `fetchedAt`) is not told at all.
 * @param prev  the previous look, or null for the first
 * @param up    ms of a clock that only goes forward: how old a reading is, is taken from the
 *              time it carries once, when it is first seen, and goes by this clock from then on
 * @returns {{ events: object[], look: object }}  the look has the five-hour room and when that was read
 *              (`fiveAt`), whose it was, and which reading this is (`fetchedAt`) and when it was taken (`readAt`)
 */
function planEvents(prev, plan, now = Date.now(), up = now) {
  const events = [];
  const was = prev || NO_PLAN;
  if (!plan) return { events, look: was };
  const fetchedAt = Number.isFinite(plan.fetchedAt) ? plan.fetchedAt : now;
  const readAt = fetchedAt === was.fetchedAt ? was.readAt : up - Math.max(0, now - fetchedAt);
  if (up - readAt > PLAN_STALE_MS) return { events, look: { ...was, fetchedAt, readAt } };
  const w = windowsOf({ limits: agedLimits(plan, now) });
  const five = w.five === null ? null : pct(100 - w.five);
  const week = w.week === null ? null : pct(100 - w.week);
  if (five !== null) events.push({ kind: 'usage.room', at: now, window: 'five_hour', percent: five });
  if (week !== null) events.push({ kind: 'usage.room', at: now, window: 'seven_day', percent: week });
  const acct = accountOf(plan);
  const same = acct === was.account;
  const switched = !same && !!acct && !!was.account;
  // More room than before is a reset only when it is the same account's, and one that has just been
  // only when the room before was read a short while ago: nobody knows when, in a longer time, it was.
  const just = same && was.five !== null && up - was.fiveAt <= PLAN_STALE_MS;
  if (switched) events.push({ kind: 'account.switched', at: now });
  else if (just && five !== null && five - was.five >= RESET_JUMP) events.push({ kind: 'usage.reset', at: now });
  // What an earlier reading said of another account is not carried over. One that nobody can say the account of
  // changes nothing that is remembered of the last one.
  const unknown = !same && !acct;
  const room = unknown || (five === null && !switched) ? { five: was.five, fiveAt: was.fiveAt } : { five, fiveAt: readAt };
  return { events, look: { ...room, account: acct || was.account, fetchedAt, readAt } };
}

/** How many projects are over their weekly budget: never which, nor by how much. */
function budgetEvent(over, now = Date.now()) {
  return { kind: 'money.over_budget', at: now, count: over || 0 };
}

/** What a look at the sessions' records says (work.js): how often each kind of tool was used, how the tests went, and how they stand. */
function workEvents({ tools, tests }, now = Date.now()) {
  const { failing, passing, streak } = tests;
  return [
    ...F.TOOL_KINDS.filter((k) => tools[k] > 0).map((tool) => ({ kind: 'tool.used', at: now, tool, count: tools[tool] })),
    ...['red', 'green', 'mended'].flatMap((how) => Array(Math.min(RUNS_MAX, tests[how])).fill({ kind: `tests.${how}`, at: now })),
    { kind: 'tests.now', at: now, failing, passing, streak },
  ];
}

/** What a look at the server itself says (host.js): only what could be measured here. */
function hostEvents(look, now = Date.now()) {
  const { load = null, space = null } = look || {};
  return [load && { kind: 'server.load', at: now, level: load }, space && { kind: 'server.space', at: now, level: space }].filter(Boolean);
}

module.exports = {
  STATE_KINDS, LONG_TURN_MS, RESET_JUMP, PLAN_STALE_MS,
  createBuffer, modelFamily, sessionEvents, windowsOf, planEvents, budgetEvent, workEvents, hostEvents,
};
