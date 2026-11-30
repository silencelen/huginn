'use strict';
// The sessions lost with their tmux server come back by themselves (2026-11-29).
//
// ⚠ THE NIGHT. The tmux server was OOM-killed while the daemon kept running.
// The daemon brings every recorded session back after a REBOOT, at start-up;
// this was no reboot, so 21 sessions stayed down until an operator resumed them
// by hand — smallest transcript first, waiting whenever memory was short. The
// owner's rule: after a crash every session comes back on its ORIGINAL
// conversation, projects as they were; never a fresh replacement, never a
// subset.
//
// Against a real daemon on a private tmux server, in order (each test starts
// where the last one left the host):
//   1. the 11-29 shape (+ ATTACK 3, 8): a plain session, a project lead, a
//      member and one whose transcript is gone; the server is killed and a NEW,
//      EMPTY one answers. All four come back in it, smallest transcript first,
//      each on its own conversation (the project's launch shape for the lead
//      and the member, a plain `claude` in its own folder for the one with
//      nothing to resume); the marks go; exactly two pushes;
//   2. ATTACK 4, 7, 10: the server dies again minutes later: no automatic run,
//      one push saying why; GET /v1/sessions/lost lists them; the restore
//      route's refusals; POST brings them back, a name already running again is
//      not made twice.
// The causes, memory, a daemon stopped mid-run and the cleanup are
// routes-lost-restore-cause.test.js. SAFETY: see test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lostrst-${process.pid}`;
const PFX = `lr${process.pid}`;
const SLUG = `${PFX}p`;
const A = `${PFX}-a`;          // plain, a mid-sized transcript
const L = `${SLUG}-lead`;      // the project's lead, the biggest transcript
const M = `${SLUG}-docs`;      // a member spawned from the manifest, the smallest
const F = `${PFX}-f`;          // plain, its transcript gone
const NAMES = [A, L, M, F];
const ID = Object.fromEntries(NAMES.map((n) => [n, crypto.randomUUID()]));
const ACT_MS = 20_000;
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

let h, d, projectId, placeF;

before(async () => {
  h = harness('lostrst', SOCK);
  placeF = path.join(h.tmp, 'f-place');
  fs.mkdirSync(placeF);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: A, createdAt: now - 400, claudeSessionId: ID[A], cwd: h.tmp, updatedAt: now - 60 },
    { name: L, createdAt: now - 300, claudeSessionId: ID[L], cwd: h.tmp, updatedAt: now - 60 },
    { name: M, createdAt: now - 200, claudeSessionId: ID[M], cwd: h.tmp, updatedAt: now - 60 },
    { name: F, createdAt: now - 100, claudeSessionId: ID[F], cwd: placeF, updatedAt: now - 60 },
  ]);
  h.transcript(ID[A], h.tmp, 3000);
  h.transcript(ID[L], h.tmp, 9000);
  h.transcript(ID[M], h.tmp, 1000);
  projectId = h.seedProject({
    slug: SLUG, lead: L, leadId: ID[L],
    member: { role: 'docs', name: M, sessionId: ID[M], firstPrompt: 'the docs part', effort: 'low' },
  });
  // The server ran in its unit for days, and the daemon knows which one.
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of NAMES) h.newSession(n, n === F ? placeF : h.tmp);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot();
  await h.registerPush(d);
});

after(async () => { if (h) await h.cleanup(); });

test('ATTACK 1 + 3 + 8: the server dies and a NEW EMPTY one answers — every session back on its own conversation, smallest first, two pushes', async () => {
  const X = h.serverNow();
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'every session recorded in its server');
  h.killServer({ unit: 'failed' });
  const Y = h.startServer();
  assert.notEqual(Y.pid, X.pid, 'a new server');

  await h.until(() => h.claudeCalls().length >= 4, ACT_MS, 'all four sessions started again');
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the end push');
  for (const n of NAMES) assert.ok(h.hasSession(n), `${n} runs in the new server`);
  assert.deepEqual(h.units.runCalls(), [], 'a server answered: no second one was started');

  // Each on its ORIGINAL conversation; the project's two in the project's launch shape.
  const calls = await h.settledCalls();
  assert.equal(calls.length, 4, JSON.stringify(calls));
  const resumed = (id) => calls.find((c) => c.args.split(' ').includes(id));
  assert.equal(resumed(ID[A]).args, `--resume ${ID[A]}`);
  const lead = resumed(ID[L]).args;
  assert.match(lead, new RegExp(`^--resume ${ID[L]} --name ${esc(SLUG)}/lead `), lead);
  assert.ok(lead.includes(`--append-system-prompt-file ${h.persona(projectId, 'lead')}`), lead);
  const member = resumed(ID[M]).args;
  assert.match(member, new RegExp(`^--resume ${ID[M]} --name ${esc(SLUG)}/docs --effort low `), member);
  assert.ok(member.includes(`--append-system-prompt-file ${h.persona(projectId, 'docs')}`), member);
  assert.doesNotMatch(member, /--model/, 'a resume keeps the model it was on');
  // ATTACK 8: nothing on disk to resume: a plain `claude`, in its own folder.
  const fresh = calls.filter((c) => !c.args.includes('--resume'));
  assert.deepEqual(fresh, [{ cwd: placeF, args: '' }]);
  assert.equal(resumed(ID[A]).cwd, h.tmp);

  // ATTACK 3: smallest transcript first, the missing one last.
  assert.deepEqual(h.restoreOrder(), [M, A, L, F]);

  // Marked as restored, and no longer lost — and still so after the next passes.
  const clean = () => NAMES.every((n) => {
    const r = h.registry()[n];
    return r && r.restoredAt > 0 && !h.marked(r) && r.claudeSessionId === ID[n];
  });
  await h.until(clean, ACT_MS, 'every row restored and unmarked');
  await wait(4 * 250);
  assert.ok(clean(), JSON.stringify(h.registry(), null, 1));
  await h.until(() => NAMES.every((n) => h.stampedWith(h.registry()[n], Y)), ACT_MS, 'every row recorded in the new server');

  // The cause came from the unit that held the lost server, read-only.
  const asked = h.journalCalls();
  assert.equal(asked.length, 1, asked.join('\n'));
  assert.match(asked[0], /^-u huginn-tmux\.service --since \d{4}-\d\d-\d\d \d\d:\d\d:\d\d -o cat --no-pager -n 60$/);

  // Exactly two pushes: the start and the end.
  await wait(1000);
  const pushes = h.pushes();
  assert.equal(pushes.length, 2, JSON.stringify(pushes));
  assert.equal(pushes[0].title, 'Terminal server stopped');
  assert.match(pushes[0].text, /^The terminal server stopped \(noticed at \d{1,2}:\d\d [AP]M, out of memory\)\. Bringing back 4 sessions on their own conversations, smallest first\.$/);
  assert.equal(pushes[1].title, 'Sessions restored');
  assert.equal(pushes[1].text, `4 of 4 sessions are back; ${F} started without its conversation (nothing on disk to resume).`);
  assert.doesNotMatch(daemonText(), /session registry: dropped|project [^:\n]+: (dropped|archived)/);
});

test('ATTACK 4 + 7 + 10: lost again minutes later — no automatic run, one push; the route lists, refuses, and brings them back', async () => {
  const before4 = h.pushes().length;
  const calls0 = (await h.settledCalls()).length;
  h.meminfo(1);   // under the floor: the route's run will wait, and the test can look at it waiting
  h.killServer();
  await h.until(() => h.pushes().length > before4, ACT_MS, 'the push that says why nothing came back');
  await h.until(() => NAMES.every((n) => h.registry()[n] && h.registry()[n].lostCause === 'oom'), ACT_MS, 'every row lost, the cause on it');
  await wait(1500);
  const pushes = h.pushes().slice(before4);
  assert.equal(pushes.length, 1, JSON.stringify(pushes));
  assert.equal(pushes[0].title, 'Terminal server stopped');
  assert.match(pushes[0].text, /^The terminal server stopped again \(noticed at \d{1,2}:\d\d [AP]M, out of memory\), less than 30 minutes after the last automatic restore began\. 4 sessions are kept and can be brought back\.$/);
  assert.equal((await h.settledCalls()).length, calls0, 'nothing was started');
  assert.deepEqual(h.units.runCalls(), [], 'and no server either');
  assert.equal(h.serverNow(), null);

  // GET /v1/sessions/lost: who, where, which conversation, when, why, which project.
  const lost = await d.api('/v1/sessions/lost');
  assert.equal(lost.status, 200, JSON.stringify(lost.body));
  const rows = Object.fromEntries(lost.body.sessions.map((r) => [r.name, r]));
  assert.deepEqual(Object.keys(rows).sort(), [...NAMES].sort());
  for (const n of NAMES) {
    assert.equal(rows[n].claudeSessionId, ID[n]);
    assert.equal(rows[n].cwd, n === F ? placeF : h.tmp);
    assert.equal(rows[n].cause, 'oom');
    assert.ok(Number.isInteger(rows[n].lostAt) && rows[n].lostAt > 0);
    assert.deepEqual(Object.keys(rows[n]).sort(), ['cause', 'claudeSessionId', 'cwd', 'lostAt', 'name', 'project']);
  }
  assert.equal(rows[L].project, SLUG);
  assert.equal(rows[M].project, SLUG);
  assert.equal(rows[A].project, null);
  const st = await d.api('/v1/status');
  assert.equal(st.status, 200);
  assert.deepEqual({ ...st.body.tmux.lost, at: typeof st.body.tmux.lost.at },
    { count: 4, at: 'number', cause: 'oom', restoring: false, auto: false });

  // ATTACK 10: the refusals.
  assert.equal((await d.noAuth('/v1/sessions/restore', { method: 'POST', body: '{}' })).status, 401);
  assert.equal((await d.noAuth('/v1/sessions/lost')).status, 401);
  assert.equal((await d.post('/v1/sessions/restore', { names: ['nope-x'] })).status, 400);
  const mixed = await d.post('/v1/sessions/restore', { names: [A, 'nope-x'] });
  assert.equal(mixed.status, 400);
  assert.match(mixed.body.error, /"nope-x" is not a session lost with its tmux server/);
  assert.equal((await d.post('/v1/sessions/restore', { names: [] })).status, 400);
  assert.equal((await d.post('/v1/sessions/restore', { names: 'all' })).status, 400);
  assert.equal((await h.settledCalls()).length, calls0);
  assert.deepEqual(h.units.runCalls(), [], 'a refused request started nothing');

  // POST brings them back — through a server started as a unit, never inside the daemon.
  const go = await d.post('/v1/sessions/restore', {});
  assert.equal(go.status, 202, JSON.stringify(go.body));
  assert.equal(go.body.restoring, true);
  assert.deepEqual([...go.body.names].sort(), [...NAMES].sort());
  assert.equal(h.units.runCalls().length, 1, 'one server started');
  assert.match(h.units.runCalls()[0], /--unit=huginn-tmux-2 /, 'the held name skipped');
  const busy = await d.post('/v1/sessions/restore', {});
  assert.equal(busy.status, 409, JSON.stringify(busy.body));
  const st2 = await d.api('/v1/status');
  assert.equal(st2.body.tmux.lost.restoring, true);
  assert.equal(st2.body.tmux.lost.auto, false);
  await wait(800);
  assert.equal((await h.settledCalls()).length, calls0, 'the memory floor holds the run');

  // ATTACK 7: A runs again before the run gets to it — made by hand in the new server.
  h.newSession(A);
  h.meminfo(12);
  await h.until(() => h.claudeCalls().length >= calls0 + 3, ACT_MS, 'the other three back');
  await h.until(() => NAMES.every((n) => h.registry()[n] && !h.marked(h.registry()[n])), ACT_MS, 'every row unmarked');
  await wait(1500);
  const again = (await h.settledCalls()).slice(calls0);
  assert.equal(again.length, 3, JSON.stringify(again));
  assert.ok(!again.some((c) => c.args.includes(ID[A])), 'A was not made twice');
  assert.match(h.startCommand(A), /cat >\/dev\/null/, 'A is the one made by hand');
  for (const n of [L, M]) assert.ok(again.some((c) => c.args.split(' ').includes(ID[n])), `${n} resumed`);
  assert.equal(Object.values(h.registry()).filter((r) => r.name === A).length, 1);
  assert.equal(h.pushes().length, before4 + 1, 'a restore somebody asked for sends no push');
  const after = await d.api('/v1/sessions/lost');
  assert.deepEqual(after.body.sessions, []);
  assert.equal((await d.post('/v1/sessions/restore', {})).status, 400, 'nothing is lost now');
  const st3 = await d.api('/v1/status');
  assert.equal(st3.body.tmux.lost.count, 0);
  assert.equal(st3.body.tmux.lost.restoring, false);
});

function daemonText() { return h.allLogs(); }
