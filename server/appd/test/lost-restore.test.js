'use strict';
// The pure half of bringing sessions back after their tmux server is lost
// (lib/lost-restore.js, 2026-11-29): why the server stopped, which causes come
// back by themselves, the memory a resume waits for, the order, the storm
// guard, the push texts and the restore route's body.

const { test } = require('node:test');
const assert = require('node:assert');
const lib = require('../lib/lost-restore');
const reg = require('../lib/session-registry');

const GiB = 1024 ** 3;
const U = 'huginn-tmux.service';
const START = `Started ${U} - /usr/bin/tmux start-server ; set-option -g exit-empty off.`;
const j = (...lines) => lines.join('\n');

test('cause: an OOM kill, said by systemd\'s result', () => {
  const text = j(START,
    `${U}: A process of this unit has been killed by the OOM killer.`,
    `${U}: Main process exited, code=killed, status=9/KILL`,
    `${U}: Failed with result 'oom-kill'.`,
    `${U}: Consumed 2h 3min 4.567s CPU time, 9.1G memory peak.`);
  assert.equal(lib.causeFromJournal(text).cause, 'oom');
  assert.match(lib.causeFromJournal(text).line, /oom-kill/);
});

test('cause: a SIGKILL with the OOM killer\'s line in the same stop is out of memory; without it, a signal', () => {
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: A process of this unit has been killed by the OOM killer.`,
    `${U}: Main process exited, code=killed, status=9/KILL`,
    `${U}: Failed with result 'signal'.`)).cause, 'oom');
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Main process exited, code=killed, status=9/KILL`,
    `${U}: Failed with result 'signal'.`)).cause, 'signal');
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Main process exited, code=dumped, status=11/SEGV`,
    `${U}: Failed with result 'core-dump'.`)).cause, 'signal');
  // No result line at all (cut by -n): the exit line decides.
  assert.equal(lib.causeFromJournal(`${U}: Main process exited, code=killed, status=6/ABRT`).cause, 'signal');
});

test('cause: an exit with an error code', () => {
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Main process exited, code=exited, status=1/FAILURE`,
    `${U}: Failed with result 'exit-code'.`)).cause, 'exit-code');
});

test('cause: a clean stop is normal — a kill-server, a SIGTERM systemd counts as clean, an older systemd\'s word', () => {
  assert.equal(lib.causeFromJournal(j(START, `${U}: Deactivated successfully.`, `${U}: Consumed 1min CPU time.`)).cause, 'normal');
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Main process exited, code=killed, status=15/TERM`,
    `${U}: Deactivated successfully.`)).cause, 'normal');
  assert.equal(lib.causeFromJournal(`${U}: Succeeded.`).cause, 'normal');
  assert.equal(lib.causeFromJournal(`${U}: Main process exited, code=exited, status=0/SUCCESS`).cause, 'normal');
});

test('cause: the LAST stop decides — a child killed earlier, or an older server\'s stop, is not this one\'s cause', () => {
  // OOMPolicy=continue: a CHILD was OOM-killed and the unit ran on; later
  // somebody ran `tmux kill-server`. That is a person's stop.
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: A process of this unit has been killed by the OOM killer.`,
    `${U}: Deactivated successfully.`)).cause, 'normal');
  // An older server in the same unit name stopped one way, a newer one another.
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Failed with result 'oom-kill'.`,
    START,
    `${U}: Deactivated successfully.`)).cause, 'normal');
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Deactivated successfully.`,
    START,
    `${U}: A process of this unit has been killed by the OOM killer.`,
    `${U}: Main process exited, code=killed, status=9/KILL`,
    `${U}: Failed with result 'signal'.`)).cause, 'oom');
  // A new server already started in the same name after the loss: the stop before it.
  assert.equal(lib.causeFromJournal(j(START,
    `${U}: Failed with result 'oom-kill'.`,
    START)).cause, 'oom');
});

test('cause: nothing readable is unknown, never a guess', () => {
  for (const t of [null, undefined, '', '\n\n', 'garbage', START, '-- No entries --',
    `${U}: Failed with result 'timeout'.`, `${U}: Failed with result 'start-limit-hit'.`,
    'error: something the server printed']) {
    assert.equal(lib.causeFromJournal(t).cause, 'unknown', String(t));
  }
});

test('which causes come back by themselves: every one but normal — no-unit too, like unknown', () => {
  for (const c of ['oom', 'signal', 'exit-code', 'unknown', 'no-unit']) assert.equal(lib.autoRestorable(c), true, c);
  for (const c of ['normal', '', null, undefined, 'OOM', 'other']) assert.equal(lib.autoRestorable(c), false, String(c));
  assert.equal(lib.waitsForPerson('normal'), true);
  assert.equal(lib.waitsForPerson('no-unit'), false, 'a server outside any unit that is gone crashed or was killed');
});

test('the memory floor is min(max(4 GiB, 20% of the total), 50% of the total): one a small machine can reach', () => {
  assert.equal(lib.memFloor(16 * GiB), 4 * GiB);
  assert.equal(lib.memFloor(20 * GiB), 4 * GiB);
  assert.equal(lib.memFloor(64 * GiB), Math.ceil(0.2 * 64 * GiB));
  assert.equal(lib.memFloor(8 * GiB), 4 * GiB, 'half of 8 GiB is still the 4 GiB floor');
  assert.equal(lib.memFloor(4 * GiB), 2 * GiB);
  assert.equal(lib.memFloor(2 * GiB), 1 * GiB);
  for (const t of [1 * GiB, 3 * GiB, 6 * GiB]) assert.ok(lib.memFloor(t) < t, `${t / GiB} GiB`);
  for (const bad of [0, -1, NaN, null, undefined, 'x']) assert.equal(lib.memFloor(bad), 4 * GiB, String(bad));
});

test('alive at the loss: in the server\'s last listing, or launched after it; with no listing known, every row', () => {
  const watch = { names: ['a', 'b'], listedAt: 1000 };
  assert.equal(lib.aliveAtLoss({ name: 'a', updatedAt: 1000 }, watch), true);
  assert.equal(lib.aliveAtLoss({ name: 'e', updatedAt: 990 }, watch), false, 'ended before the listing');
  assert.equal(lib.aliveAtLoss({ name: 'e', updatedAt: 999 }, watch), false, 'last seen a second before the listing');
  assert.equal(lib.aliveAtLoss({ name: 'n', updatedAt: 1000 }, watch), true, 'launched in the listing\'s own second: never dropped');
  assert.equal(lib.aliveAtLoss({ name: 'n', updatedAt: 1001 }, watch), true, 'launched after the listing');
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: 5 }, { names: null, listedAt: 0 }), true);
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: 5 }, null), true);
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: 'junk' }, { names: [], listedAt: 1000 }), false);
});

test('one conversation once: the row seen most recently keeps it, the others are ended; no id, no match', () => {
  const rows = [
    { name: 'e', claudeSessionId: 'c1', updatedAt: 900, createdAt: 10 },
    { name: 'b', claudeSessionId: 'c1', updatedAt: 1000, createdAt: 20 },
    { name: 'a', claudeSessionId: 'c2', updatedAt: 1000, createdAt: 5 },
    { name: 't1', claudeSessionId: 'c3', updatedAt: 1000, createdAt: 30 },
    { name: 't2', claudeSessionId: 'c3', updatedAt: 1000, createdAt: 40 },
    { name: 'n1', claudeSessionId: null, updatedAt: 1 },
    { name: 'n2', updatedAt: 1 },
  ];
  const { keep, ended } = lib.onePerConversation(rows);
  assert.deepEqual(keep.map((r) => r.name), ['b', 'a', 't2', 'n1', 'n2']);
  assert.deepEqual(ended, [{ name: 'e', kept: 'b' }, { name: 't1', kept: 't2' }]);
  assert.deepEqual(lib.onePerConversation([]), { keep: [], ended: [] });
});

test('one conversation once never ends a project row: a lead or member wins over a newer plain row; of two project rows the loser is held, not ended', () => {
  const rows = [
    { name: 'lead', claudeSessionId: 'c1', updatedAt: 900, createdAt: 10 },
    { name: 'plain', claudeSessionId: 'c1', updatedAt: 1000, createdAt: 50 },
    { name: 'm1', claudeSessionId: 'c2', updatedAt: 800, createdAt: 20 },
    { name: 'm2', claudeSessionId: 'c2', updatedAt: 900, createdAt: 30 },
    { name: 'p1', claudeSessionId: 'c3', updatedAt: 900, createdAt: 30 },
    { name: 'p2', claudeSessionId: 'c3', updatedAt: 1000, createdAt: 40 },
  ];
  const inProject = new Set(['lead', 'm1', 'm2']);
  const { keep, ended } = lib.onePerConversation(rows, (r) => inProject.has(r.name));
  assert.deepEqual(keep.map((r) => r.name), ['lead', 'm2', 'p2']);
  assert.deepEqual(ended, [
    { name: 'plain', kept: 'lead' },
    { name: 'm1', kept: 'm2', project: true },
    { name: 'p1', kept: 'p2' },
  ]);
  // No predicate: as before, the newest row wins.
  assert.deepEqual(lib.onePerConversation(rows).keep.map((r) => r.name), ['plain', 'm2', 'p2']);
});

test('a recorded cause is never replaced by a weaker one: no-unit and unknown never overwrite a cause the journal said', () => {
  for (const strong of ['oom', 'signal', 'exit-code', 'normal']) {
    for (const weak of ['no-unit', 'unknown']) assert.equal(lib.keepCause(strong, weak), strong, `${weak} over ${strong}`);
  }
  assert.equal(lib.keepCause('oom', 'normal'), 'normal', 'a cause the journal said replaces another');
  assert.equal(lib.keepCause('signal', 'exit-code'), 'exit-code');
  assert.equal(lib.keepCause('unknown', 'no-unit'), 'no-unit', 'between two that say nothing, the newer');
  assert.equal(lib.keepCause(null, 'no-unit'), 'no-unit');
  assert.equal(lib.keepCause(undefined, 'oom'), 'oom');
  assert.equal(lib.keepCause('oom', null), 'oom', 'no reading keeps what there is');
});

test('push: a reboot run that leaves sessions down says so; one that brought every one back says nothing', () => {
  assert.equal(lib.rebootText({ total: 21, back: 19, kept: ['a', 'b'] }),
    'After the restart, 19 of 21 sessions are back; 2 are kept and can be brought back: a, b.');
  assert.equal(lib.rebootText({ total: 2, back: 0, kept: ['a', 'b'] }),
    'After the restart, 0 of 2 sessions are back; 2 are kept and can be brought back: a, b.');
  assert.equal(lib.rebootText({ total: 1, back: 0, kept: ['a'] }),
    'After the restart, 0 of 1 session is back; 1 is kept and can be brought back: a.');
  assert.equal(lib.rebootText({ total: 3, back: 1, kept: ['b'] }),
    'After the restart, 1 of 3 sessions is back; 1 is kept and can be brought back: b.');
  assert.equal(lib.rebootText({ total: 21, back: 21, kept: [] }), null);
  assert.equal(lib.rebootText({ total: 3, back: 2, kept: [] }), null, 'one running already elsewhere is not down');
  const many = Array.from({ length: 12 }, (_, i) => `s${i}`);
  assert.match(lib.rebootText({ total: 12, back: 0, kept: many }), /: s0, s1, s2, s3, s4, s5, s6, s7 and 4 more\.$/);
});

test('push: the reboot push names every session — back, back without its conversation, kept, held — and a held one is never "can be brought back"', () => {
  assert.equal(lib.rebootText({ total: 4, back: ['a', 'f'], fresh: ['f'], kept: ['k'], held: [{ name: 'h', pid: 4242 }] }),
    'After the restart, 2 of 4 sessions are back: a, f; f came back without its conversation (nothing on disk to resume);'
    + ' 1 is kept and can be brought back: k; h is held: its conversation still runs in pid 4242.');
  assert.equal(lib.rebootText({ total: 3, back: ['a'], held: [{ name: 'h', session: 'x' }, { name: 'g' }] }),
    'After the restart, 1 of 3 sessions is back: a; 2 are held, their conversations still running elsewhere:'
    + ' h (in the session x), g (in a Claude process outside tmux).');
  assert.equal(lib.rebootText({ total: 2, back: ['a', 'b'], fresh: ['b'] }), null, 'nothing down: no push');
  assert.equal(lib.rebootText({ total: 1, back: [], held: [{ name: 'h', pid: 7 }] }),
    'After the restart, 0 of 1 session is back; h is held: its conversation still runs in pid 7.');
});

test('push: the end of a run names a held session and where its conversation still runs', () => {
  assert.equal(lib.endText({ total: 2, back: 1, held: [{ name: 'a', pid: 4242 }] }), '1 of 2 is back; a is held: its conversation still runs in pid 4242.');
  assert.equal(lib.endText({ total: 3, back: 1, live: ['c'], held: [{ name: 'a', session: 'x' }, { name: 'b', pid: 9 }] }),
    '1 of 3 is back; c was running again already; 2 are held, their conversations still running elsewhere: a (in the session x), b (in pid 9).');
});

test('meminfo: MemTotal and MemAvailable in bytes, or null when either is missing', () => {
  const text = 'MemTotal:       16777216 kB\nMemFree:          262144 kB\nMemAvailable:    1048576 kB\nBuffers: 0 kB\n';
  assert.deepEqual(lib.parseMeminfo(text), { total: 16 * GiB, available: GiB });
  assert.equal(lib.parseMeminfo('MemTotal: 16777216 kB\n'), null);
  assert.equal(lib.parseMeminfo('MemAvailable: 1 kB\n'), null);
  for (const bad of [null, '', 'garbage', 'MemTotal: lots kB\nMemAvailable: 1 kB']) assert.equal(lib.parseMeminfo(bad), null, String(bad));
});

test('order: smallest transcript first, a missing transcript last, ties by when the session was made', () => {
  const rows = [
    { name: 'a', createdAt: 30 }, { name: 'b', createdAt: 10 }, { name: 'c', createdAt: 40 },
    { name: 'd', createdAt: 20 }, { name: 'e', createdAt: 5 },
  ];
  const size = { a: 3000, b: null, c: 10, d: 3000, e: undefined };
  assert.deepEqual(lib.restoreOrder(rows, (r) => size[r.name]).map((r) => r.name), ['c', 'd', 'a', 'e', 'b']);
  assert.deepEqual(rows.map((r) => r.name), ['a', 'b', 'c', 'd', 'e'], 'the input is not reordered in place');
});

test('storm guard: no automatic run within the window of the last one\'s START', () => {
  const W = 30 * 60_000;
  const now = 10_000_000_000;
  assert.equal(lib.stormGuard({ lastAutoAt: null, now, windowMs: W }).ok, true);
  assert.equal(lib.stormGuard({ lastAutoAt: 0, now, windowMs: W }).ok, true);
  const g = lib.stormGuard({ lastAutoAt: now - 10 * 60_000, now, windowMs: W });
  assert.equal(g.ok, false);
  assert.equal(g.sinceMs, 10 * 60_000);
  assert.equal(lib.stormGuard({ lastAutoAt: now - W - 1, now, windowMs: W }).ok, true);
});

test('the clock in a push is the 12-hour local time', () => {
  const at = (h, m) => new Date(2026, 10, 29, h, m, 0).getTime();
  assert.equal(lib.clock(at(15, 7)), '3:07 PM');
  assert.equal(lib.clock(at(0, 5)), '12:05 AM');
  assert.equal(lib.clock(at(12, 30)), '12:30 PM');
  assert.equal(lib.clock(at(9, 0)), '9:00 AM');
});

test('push: the start of an automatic run', () => {
  const at = new Date(2026, 10, 29, 15, 7, 0).getTime();
  assert.equal(lib.startText({ at, cause: 'oom', count: 21 }),
    'The terminal server stopped (noticed at 3:07 PM, out of memory). Bringing back 21 sessions on their own conversations, smallest first.');
  assert.equal(lib.startText({ at, cause: 'unknown', count: 1 }),
    'The terminal server stopped (noticed at 3:07 PM, cause unknown). Bringing back 1 session on its own conversation.');
  assert.match(lib.startText({ at, cause: 'no-unit', count: 2 }), /\(noticed at 3:07 PM, cause unknown\)/);
  assert.match(lib.startText({ at, cause: 'signal', count: 2 }), /\(noticed at 3:07 PM, killed by a signal\)/);
  assert.match(lib.startText({ at, cause: 'exit-code', count: 2 }), /\(noticed at 3:07 PM, exited with an error\)/);
});

test('push: the end of a run, in the owner\'s words', () => {
  assert.equal(lib.endText({ total: 21, back: 21 }), '21 of 21 sessions are back.');
  assert.equal(lib.endText({ total: 1, back: 1 }), '1 of 1 session is back.');
  assert.equal(lib.endText({ total: 21, back: 19, failed: ['a', 'b'] }), '19 of 21 are back; 2 could not be recreated: a, b.');
  assert.equal(lib.endText({ total: 4, back: 3, live: ['a'] }), '3 of 4 are back; a was running again already.',
    'a name a person made again is not counted as back');
  assert.equal(lib.endText({ total: 3, back: 3, fresh: ['f'] }),
    '3 of 3 sessions are back; f started without its conversation (nothing on disk to resume).');
  assert.equal(lib.endText({ total: 4, back: 1, kept: ['x', 'y', 'z'], keptWhy: 'memory', waitMs: 30 * 60_000 }),
    '1 of 4 is back; 3 are kept and can be brought back (memory stayed low for 30 minutes): x, y, z.');
  assert.match(lib.endText({ total: 1, back: 0, kept: ['x'], keptWhy: 'memory', waitMs: 1500 }), /\(memory stayed low for 2 seconds\): x\.$/);
  assert.match(lib.endText({ total: 1, back: 0, kept: ['x'], keptWhy: 'memory', waitMs: 60_000 }), /for 1 minute\)/);
  assert.equal(lib.endText({ total: 2, back: 1, kept: ['x'], keptWhy: 'stopped' }),
    '1 of 2 is back; 1 is kept and can be brought back (the terminal server stopped again): x.');
  // A long list is cut, not dropped.
  const many = Array.from({ length: 12 }, (_, i) => `s${i}`);
  assert.match(lib.endText({ total: 12, back: 0, failed: many }), /s0, s1, s2, s3, s4, s5, s6, s7 and 4 more\.$/);
});

test('push: kept, not restored — a person\'s stop, the storm guard, a run already going, a server that would not start', () => {
  const at = new Date(2026, 10, 29, 15, 7, 0).getTime();
  assert.equal(lib.keptText({ at, cause: 'normal', count: 2, why: 'normal' }),
    'The terminal server was shut down (noticed at 3:07 PM). 2 sessions are kept and can be brought back.');
  assert.equal(lib.keptText({ at, cause: 'oom', count: 21, why: 'storm', stormMin: 30 }),
    'The terminal server stopped again (noticed at 3:07 PM, out of memory), less than 30 minutes after the last automatic restore began. '
    + '21 sessions are kept and can be brought back.');
  assert.equal(lib.keptText({ at, cause: 'signal', count: 1, why: 'busy' }),
    'The terminal server stopped again (noticed at 3:07 PM, killed by a signal) while sessions were still being brought back. '
    + '1 session is kept and can be brought back.');
  assert.equal(lib.keptText({ at, cause: 'unknown', count: 3, why: 'refused' }),
    'The terminal server stopped (noticed at 3:07 PM, cause unknown), and a new one could not be started. '
    + '3 sessions are kept and can be brought back.');
});

test('the restore route\'s body: every lost session, or the named ones, each of them lost', () => {
  const lost = ['a', 'b', 'c'];
  assert.deepEqual(lib.restoreRequest({}, lost), { names: ['a', 'b', 'c'] });
  assert.deepEqual(lib.restoreRequest({ names: null }, lost), { names: ['a', 'b', 'c'] });
  assert.deepEqual(lib.restoreRequest({ names: ['c', 'a', 'c'] }, lost), { names: ['c', 'a'] });
  assert.match(lib.restoreRequest({}, []).error, /no session is lost/);
  for (const body of [{ names: [] }, { names: 'a' }, { names: [1] }, { names: [''] }, { names: {} },
    { names: Array.from({ length: 501 }, () => 'a') }]) {
    assert.ok(lib.restoreRequest(body, lost).error, JSON.stringify(body).slice(0, 60));
  }
  for (const body of [null, [], 'x', 3]) assert.ok(lib.restoreRequest(body, lost).error, String(body));
  const e = lib.restoreRequest({ names: ['a', 'nope'] }, lost).error;
  assert.match(e, /"nope" is not a session lost with its tmux server/);
  // A name that is not even a session name is not echoed back.
  const odd = lib.restoreRequest({ names: ['a\nb'] }, lost).error;
  assert.ok(odd && !odd.includes('\n'), odd);
});

// ---- the registry's half (lib/session-registry.js) ---------------------------

const S = { pid: 4321, start: 1_764_000_000 };
const row = (name, extra = {}) => ({ name, createdAt: 100, claudeSessionId: null, cwd: '/w', updatedAt: 200, serverPid: S.pid, serverStart: S.start, ...extra });

test('setLostFields: only on rows that are lost; undefined removes; nothing else moves', () => {
  let r = { a: row('a'), b: row('b'), c: row('c') };
  r = reg.markLost(r, 'a', S, 300);
  r = reg.markLost(r, 'b', S, 300);
  const next = reg.setLostFields(r, ['a', 'b', 'c', 'nobody'], { lostCause: 'oom', restorePending: true });
  assert.equal(next.a.lostCause, 'oom');
  assert.equal(next.b.restorePending, true);
  assert.deepEqual(next.c, r.c, 'a row that is not lost (it came back) is never marked');
  assert.ok(!('nobody' in next));
  assert.equal(r.a.lostCause, undefined, 'the input is not changed');
  const cleared = reg.setLostFields(next, ['a'], { restorePending: undefined });
  assert.ok(!('restorePending' in cleared.a));
  assert.equal(cleared.b.restorePending, true);
  assert.equal(reg.lostCauseOf(next.a), 'oom');
  assert.equal(reg.lostCauseOf(next.c), null, 'not lost: no cause');
  assert.equal(reg.lostCauseOf(reg.markLost({ d: row('d') }, 'd', S, 300).d), null, 'lost, not looked at yet');
});

test('pendingRows: the rows a run still has to bring back, oldest first; never a reserved name', () => {
  const r = {
    x: row('x', { createdAt: 30, restorePending: true }),
    y: row('y', { createdAt: 10, restorePending: true }),
    z: row('z', { restorePending: 'yes' }),
    login: row('login', { restorePending: true }),
    w: row('w'),
  };
  assert.deepEqual(reg.pendingRows(r).map((e) => e.name), ['y', 'x']);
  assert.deepEqual(reg.pendingRows(null), []);
});

test('a row live again loses every restore mark in the merge', () => {
  let r = reg.markLost({ a: row('a', { claudeSessionId: '12345678-1234-4123-8123-123456789abc' }) }, 'a', S, 300);
  r = reg.setLostFields(r, ['a'], { lostCause: 'oom', restorePending: true });
  const merged = reg.mergeLive(r, [{ name: 'a', createdAt: 100, serverPid: 99, serverStart: 1_764_000_500 }], 400);
  for (const k of reg.LOST_MARKS) assert.ok(!(k in merged.a), k);
  assert.equal(merged.a.claudeSessionId, '12345678-1234-4123-8123-123456789abc', 'the conversation is kept');
});
