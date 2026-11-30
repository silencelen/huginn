'use strict';
// A session lost WITH its tmux server is not a session that ended.
//
// ⚠ THE INCIDENT (2026-11-29). The tmux server was OOM-killed and every session
// died with it. The next server that answered was a NEW one, and to it every
// recorded name was "no such session": within a minute the registry pruned
// every row (a reboot restore would have had nothing to bring back) and the
// projects reconcile archived two projects for a lead that was "gone". The
// confirm rule (missing for the window AND a living server says no such
// session) was met by a server those sessions had never lived in.
//
// The rule: "gone" is believable only from the SAME server the session was last
// seen in, a server being its pid AND its start time. A row last seen in a
// server that no longer answers is LOST WITH ITS SERVER: kept, marked, held for
// a restore, never pruned or archived for, and dropped only after a week.
//
// Pure module tests: no daemon, no tmux.

const { test } = require('node:test');
const assert = require('node:assert');
const reg = require('../lib/session-registry');
const projects = require('../lib/projects');
const { absenceLedger } = require('../lib/absence');

const UUID = '2f9a1c4e-1111-2222-3333-abcdef012345';
const DAY = 24 * 60 * 60;
const NOW = 1_796_000_000;
const X = { pid: 4100, start: NOW - 10 * DAY };          // the server the sessions lived in
const GONE = { gone: true, why: "can't find session: a" };
const EMPTY = { gone: null, why: 'no current target' };   // what an EMPTY server answers has-session
const UNREACHABLE = { gone: null, why: 'error connecting to /tmp/tmux-0/default (No such file or directory)' };

/** A row as a daemon that stamps the server leaves it. */
function row(name, extra = {}) {
  return {
    name, createdAt: NOW - 3 * DAY, claudeSessionId: UUID, cwd: '/w',
    restoredAt: null, runtimeGen: null, runtimeClaude: null,
    serverPid: X.pid, serverStart: X.start, updatedAt: NOW - 60, ...extra,
  };
}

// ---- 1. identity ----------------------------------------------------------

test('mergeLive stamps every live row with the server it was listed by, pid and start time', () => {
  const out = reg.mergeLive({}, [{ name: 'a', createdAt: 5, serverPid: '4100', serverStart: String(X.start) }], NOW);
  assert.strictEqual(out.a.serverPid, 4100);
  assert.strictEqual(out.a.serverStart, X.start);
  const again = reg.mergeLive(out, [{ name: 'a', createdAt: 5 }], NOW + 60);
  assert.strictEqual(again.a.serverPid, 4100, 'carried like restoredAt when a listing has none');
  assert.strictEqual(again.a.serverStart, X.start);
  const moved = reg.mergeLive(again, [{ name: 'a', createdAt: 5, serverPid: 5200, serverStart: NOW }], NOW + 120);
  assert.deepStrictEqual([moved.a.serverPid, moved.a.serverStart], [5200, NOW], 'live in a new server: the new one');
});

test('a half or malformed identity is no identity, never half of one mixed with the last', () => {
  const out = reg.mergeLive({ a: row('a') }, [{ name: 'a', serverPid: 9999, serverStart: 'soon' }], NOW);
  assert.deepStrictEqual([out.a.serverPid, out.a.serverStart], [X.pid, X.start], 'kept whole');
  for (const bad of [{}, { serverPid: 1 }, { serverStart: 5 }, { serverPid: -1, serverStart: 5 },
    { serverPid: 'x', serverStart: 'y' }, { serverPid: 1.5, serverStart: 5 }]) {
    assert.strictEqual(reg.serverOf(bad), null, JSON.stringify(bad));
  }
  for (const nothing of [null, undefined, 'a', 7]) assert.strictEqual(reg.serverOf(nothing), null);
  assert.deepStrictEqual(reg.serverOf(row('a')), X);
});

test('ATTACK 3: identity is pid AND start time — same second, another pid, is another server', () => {
  assert.strictEqual(reg.sameServer(X, { pid: X.pid, start: X.start }), true);
  assert.strictEqual(reg.sameServer(X, { pid: X.pid + 1, start: X.start }), false, 'started the same second, not the same server');
  assert.strictEqual(reg.sameServer(X, { pid: X.pid, start: X.start + 1 }), false, 'a reused pid is not the same server');
  assert.strictEqual(reg.sameServer(X, null), false);
  assert.strictEqual(reg.sameServer(null, null), false, 'two unknowns are not a match');

  const v = reg.endedVerdict(GONE, { pid: X.pid + 1, start: X.start }, row('a'));
  assert.strictEqual(v.gone, null, 'a new server with the old start time cannot say it ended');
  assert.strictEqual(v.lost, true);
  assert.deepStrictEqual(v.lostServer, X);
});

test('parseServer reads the probe\'s identity line and nothing else', () => {
  assert.deepStrictEqual(reg.parseServer(`4100\t${X.start}\n`), X);
  assert.deepStrictEqual(reg.parseServer(`\n4100\t${X.start}\n`), X);
  for (const bad of ['', null, undefined, 'no current target', '4100\n', `4100 ${X.start}`, `-4\t${X.start}`]) {
    assert.strictEqual(reg.parseServer(bad), null, JSON.stringify(bad));
  }
});

// ---- 2. the verdict a reconcile acts on -----------------------------------

test('ATTACK 1: a NEW server saying "no such session" about a row from another server: lost, not ended', () => {
  const Y = { pid: 5200, start: NOW - 30 };
  const v = reg.endedVerdict(GONE, Y, row('a'));
  assert.strictEqual(v.gone, null, 'the 11-29 prune');
  assert.strictEqual(v.lost, true);
  assert.deepStrictEqual(v.lostServer, X);
  assert.match(v.why, /^it was in a tmux server that is gone \(last seen \d{4}-\d\d-\d\d \d\d:\d\d:\d\d\) — kept for restore$/);
  // An EMPTY new server answers has-session with "no current target": the same.
  const e = reg.endedVerdict(EMPTY, Y, row('a'));
  assert.strictEqual(e.gone, null);
  assert.strictEqual(e.lost, true, 'a server that has no sessions at all is still not the one it lived in');
  assert.strictEqual(e.why, v.why, 'one reason, whatever the new server said: it is noted once');
});

test('ATTACK 2: the SAME server saying "no such session": ended, exactly as today', () => {
  assert.deepStrictEqual(reg.endedVerdict(GONE, { ...X }, row('a')), GONE);
  // "no current target" from the SAME server: it is alive and has no sessions
  // at all, so this one really ended (the host's last session). Held, its row
  // stayed forever and a later restore would bring an ended session back.
  assert.deepStrictEqual(reg.endedVerdict(EMPTY, { ...X }, row('a')),
    { gone: true, why: 'the tmux server it lived in has no sessions left' });
  // Any other failure to answer from the same server is still a hold.
  const SLOW = { gone: null, why: 'timed out (SIGTERM)' };
  assert.deepStrictEqual(reg.endedVerdict(SLOW, { ...X }, row('a')), SLOW, 'a timeout stays a hold');
});

test('ATTACK 5: a row from an older daemon (no serverStart) keeps today\'s rule, and nothing throws', () => {
  const old = { name: 'a', createdAt: 1, claudeSessionId: null, cwd: null, updatedAt: 2 };
  assert.deepStrictEqual(reg.endedVerdict(GONE, { pid: 1, start: 2 }, old), GONE);
  assert.deepStrictEqual(reg.endedVerdict(GONE, null, old), GONE);
  assert.deepStrictEqual(reg.endedVerdict(GONE, { pid: 1, start: 2 }, null), GONE, 'no row at all');
  assert.deepStrictEqual(reg.endedVerdict(GONE, null, { ...old, serverPid: 7 }), GONE, 'half an identity is none');
  for (const weird of [undefined, 'x', 7, [], { lostAt: 'soon' }, { serverPid: {}, serverStart: [] }]) {
    assert.doesNotThrow(() => reg.endedVerdict(GONE, { pid: 1, start: 2 }, weird), String(weird));
  }
});

test('ATTACK 8 / 4: no server reachable is held as today — and never read as "another server"', () => {
  assert.deepStrictEqual(reg.endedVerdict(UNREACHABLE, null, row('a')), UNREACHABLE);
  // A "gone" with no identity beside it cannot be compared: held, not ended.
  const v = reg.endedVerdict(GONE, null, row('a'));
  assert.strictEqual(v.gone, null);
  assert.notStrictEqual(v.lost, true, 'not knowing the server is not a new server');
});

test('a session tmux still has is kept, whichever server has it', () => {
  const here = { gone: false, why: 'tmux has it' };
  assert.deepStrictEqual(reg.endedVerdict(here, { pid: 5200, start: NOW }, row('a')), here);
  assert.deepStrictEqual(reg.endedVerdict(here, X, row('a')), here);
});

test('a row already marked lost is held for restore without asking tmux, with the same reason', () => {
  const lost = row('a', { lostAt: NOW, lostServer: X });
  const v = reg.endedVerdict(null, null, lost);
  assert.strictEqual(v.gone, null);
  assert.strictEqual(v.lost, true);
  assert.deepStrictEqual(v.lostServer, X);
  assert.strictEqual(v.why, reg.endedVerdict(GONE, { pid: 1, start: 1 }, row('a')).why,
    'marked or not yet marked, the projects reconcile reads one reason and notes it once');
  assert.strictEqual(reg.endedVerdict(GONE, X, lost).gone, null, 'even if a probe were made');
});

test('the reason names the last sighting in local time, as the log says it', () => {
  const at = new Date(2026, 10, 29, 15, 7, 9).getTime() / 1000;
  assert.strictEqual(reg.localTime(at), '2026-11-29 15:07:09');
  const v = reg.endedVerdict(GONE, { pid: 1, start: 1 }, row('a', { updatedAt: at }));
  // The time is the row's LAST SIGHTING (updatedAt), not when the server stopped.
  assert.strictEqual(v.why, 'it was in a tmux server that is gone (last seen 2026-11-29 15:07:09) — kept for restore');
});

// ---- 3. marking, reviving, expiring ---------------------------------------

test('markLost stamps lostAt and lostServer once, and leaves the last sighting alone', () => {
  const before = { a: row('a'), b: row('b') };
  const out = reg.markLost(before, 'a', X, NOW);
  assert.strictEqual(out.a.lostAt, NOW);
  assert.deepStrictEqual(out.a.lostServer, X);
  assert.strictEqual(out.a.updatedAt, before.a.updatedAt, 'updatedAt stays the last time it was seen alive');
  assert.strictEqual(out.a.claudeSessionId, UUID, 'and everything a restore needs is still there');
  assert.strictEqual(before.a.lostAt, undefined, 'pure: the input is not changed');
  assert.strictEqual(out.b.lostAt, undefined);
  const again = reg.markLost(out, 'a', { pid: 1, start: 1 }, NOW + 500);
  assert.strictEqual(again.a.lostAt, NOW, 'never re-stamped: the week counts from the loss');
  assert.deepStrictEqual(again.a.lostServer, X);
  assert.deepStrictEqual(reg.markLost(out, 'nobody', X, NOW), out, 'no row, nothing made up');
  assert.strictEqual(reg.isLost(out.a), true);
  assert.strictEqual(reg.isLost(out.b), false);
  assert.strictEqual(reg.isLost(null), false);
  assert.strictEqual(reg.isLost({ lostAt: 'soon' }), false);
});

test('ATTACK 6: a lost row whose name is live again loses its marks — one row, the new server\'s', () => {
  const lost = reg.markLost({ a: row('a') }, 'a', X, NOW);
  const Y = { pid: 5200, start: NOW + 10 };
  const out = reg.mergeLive(lost, [{ name: 'a', createdAt: NOW + 20, serverPid: Y.pid, serverStart: Y.start }], NOW + 30);
  assert.deepStrictEqual(Object.keys(out), ['a']);
  assert.strictEqual('lostAt' in out.a, false);
  assert.strictEqual('lostServer' in out.a, false);
  assert.strictEqual(reg.isLost(out.a), false);
  assert.deepStrictEqual(reg.serverOf(out.a), Y);
  assert.strictEqual(out.a.claudeSessionId, UUID, 'the id stays sticky until the hook writes the new one');
});

test('ATTACK 7: a lost row older than 7 days expires; a 6-day one does not', () => {
  assert.strictEqual(reg.LOST_KEEP_S, 7 * DAY);
  const at = (days) => row('a', { lostAt: NOW - days * DAY, lostServer: X });
  assert.strictEqual(reg.lostExpired(at(8), NOW), true);
  assert.strictEqual(reg.lostExpired(at(7.01), NOW), true);
  assert.strictEqual(reg.lostExpired(at(7), NOW), false, 'older than seven days, not seven');
  assert.strictEqual(reg.lostExpired(at(6), NOW), false);
  assert.strictEqual(reg.lostExpired(row('a'), NOW), false, 'a row that is not lost never expires here');
  assert.strictEqual(reg.lostExpired(null, NOW), false);
});

test('lostRows: the lost rows, with what a restore needs', () => {
  let r = { a: row('a', { createdAt: 30 }), b: row('b', { createdAt: 10 }), c: row('c', { createdAt: 20 }) };
  r = reg.markLost(r, 'a', X, NOW);
  r = reg.markLost(r, 'b', X, NOW + 1);
  assert.deepStrictEqual(reg.lostRows(r), [
    { name: 'b', claudeSessionId: UUID, cwd: '/w', lostAt: NOW + 1, lostServer: X },
    { name: 'a', claudeSessionId: UUID, cwd: '/w', lostAt: NOW, lostServer: X },
  ], 'oldest session first, as restorePlan orders');
  assert.deepStrictEqual(reg.lostRows({}), []);
  assert.deepStrictEqual(reg.lostRows(null), []);
  assert.deepStrictEqual(reg.lostRows({ x: null, y: 'z' }), []);
});

test('a lost row stays on the reboot restore plan: kept FOR restore', () => {
  const r = reg.markLost({ a: row('a') }, 'a', X, NOW);
  assert.deepStrictEqual(reg.restorePlan(r, new Set()).map((e) => e.name), ['a']);
});

// ---- 4. the projects reconcile holds on the verdict -----------------------

test('ATTACK 10: a member whose row is lost reads gone:null "kept for restore"; confirmPlan holds, no drop, no archive', async () => {
  const WINDOW = 55_000;
  const T0 = NOW * 1000;
  const p = {
    id: 'p1', slug: 'web', status: 'active',
    lead: { role: 'lead', name: 'web-lead', sessionId: 'sid-lead' },
    members: [{ role: 'docs', name: 'web-docs', sessionId: 'sid-docs' }],
  };
  const rows = reg.markLost({ 'web-lead': row('web-lead'), 'web-docs': row('web-docs') }, 'web-docs', X, NOW);
  const asked = [];
  // The daemon's probe, with tmux saying "no such session" for everything: the
  // lead's row is not marked yet (its server is simply not the current one), the
  // member's is.
  const probe = async (name) => {
    asked.push(name);
    return reg.endedVerdict(GONE, { pid: 5200, start: NOW }, rows[name]);
  };
  const ledger = absenceLedger(WINDOW);
  const plan = projects.reconcilePlan(p, []);
  await projects.confirmPlan(p, plan, { ledger, now: T0, windowMs: WINDOW, probe });
  const due = await projects.confirmPlan(p, plan, { ledger, now: T0 + WINDOW, windowMs: WINDOW, probe });
  assert.deepStrictEqual(due.drop, [], 'the 11-29 drop');
  assert.strictEqual(due.endProject, false, 'the 11-29 archive');
  assert.deepStrictEqual(asked.sort(), ['web-docs', 'web-lead']);
  const held = due.notes.filter((n) => /would not confirm it is gone \(it was in a tmux server that is gone \(last seen .*\) — kept for restore\) — holding/.test(n));
  assert.strictEqual(held.length, 2, due.notes.join('\n'));
  const later = await projects.confirmPlan(p, plan, { ledger, now: T0 + WINDOW + 60_000, windowMs: WINDOW, probe });
  assert.deepStrictEqual(later.drop, []);
  assert.strictEqual(later.endProject, false);
  assert.deepStrictEqual(later.notes, [], 'held pass after pass, said once');
});
