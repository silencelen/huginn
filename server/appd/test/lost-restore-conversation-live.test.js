'use strict';
// Restore after a lost tmux server (2026-11-29): one conversation runs once,
// anywhere. A run never resumes a conversation that is ALREADY RUNNING under
// another name — two Claudes on one transcript.
//
// onePerConversation dedupes only the run's own rows. A person who resumed a
// lost session's conversation in a session of their own (by hand, while the
// run waited on memory, or before asking the route) got a second Claude on it
// from the restore. restoreEntries now asks conversationRunning — the archive
// revive's 409 test — before each creation; the lost row is not brought back.
// It is HELD, never dropped: lost, for the route, once the other one has ended
// (the run looks once more after its other sessions first).
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { harness, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrconvlive-${process.pid}`;
const PFX = `k27${process.pid}`;
const L = `${PFX}-lost`;    // lost with a server a person stopped, on conversation C
const H = `${PFX}-hand`;    // a person's own session, running conversation C now
const L2 = `${PFX}-lost2`;  // lost too, on conversation D, which a Claude outside tmux runs now
const ID_C = crypto.randomUUID();
const ID_D = crypto.randomUUID();
const ACT_MS = 25_000;
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

let h, d, sleeper;

before(async () => {
  h = harness('lrconvlive', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: L, createdAt: now - 400, claudeSessionId: ID_C, cwd: h.tmp, updatedAt: now - 400,
      lostAt: now - 330, lostServer: { pid: 4444, start: now - 90_000 }, lostCause: 'normal' },
    { name: L2, createdAt: now - 390, claudeSessionId: ID_D, cwd: h.tmp, updatedAt: now - 400,
      lostAt: now - 330, lostServer: { pid: 4444, start: now - 90_000 }, lostCause: 'normal' },
  ]);
  h.transcript(ID_C, h.tmp, 2000);
  h.transcript(ID_D, h.tmp, 1000);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  h.newSession(H);
  h.stateFile(H, ID_C, h.tmp);   // its title hook: it runs conversation C
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.meminfo(12);
  d = await h.boot();
});

after(async () => {
  if (sleeper && sleeper.exitCode === null) sleeper.kill();
  if (h) await h.cleanup();
});

test('the restore route does not put a second Claude on a conversation already running under another name', async () => {
  await h.until(() => h.registry()[H] && h.registry()[H].claudeSessionId === ID_C, ACT_MS, 'the hand-made session recorded on C');
  const r = await d.post('/v1/sessions/restore', { names: [L] });
  // Either answer is fine — a refusal, or a run that leaves L for later — but not a second Claude on C.
  await wait(3000);
  const onC = (await h.settledCalls()).filter((c) => c.args.split(' ').includes(ID_C));
  assert.equal(onC.length, 0,
    `${H} runs conversation C, and the restore (${r.status}) resumed C again as ${L}: ${JSON.stringify(onC)}`);
  // Not brought back, and held: its row stays lost, its line says where C runs.
  assert.equal(r.status, 202, JSON.stringify(r.body));
  await h.until(() => new RegExp(`${esc(L)} is not brought back — its conversation runs in the session ${esc(H)} already: held, lost, for the restore route`)
    .test(h.log()), ACT_MS, 'the line naming where C runs');
  assert.ok(h.registry()[L] && h.registry()[L].lostAt > 0 && h.registry()[L].restorePending === undefined, `${L} is held, lost: ${JSON.stringify(h.registry()[L])}`);
  assert.ok(h.hasSession(H), 'the person\'s own session is untouched');
});

test('nor on one a Claude outside tmux runs (Claude Code\'s own registry): the restore leaves it down, the revive answers 409', async () => {
  // A live process standing in for a `claude --resume D` started over SSH: its
  // row in the scratch Claude folder's own session registry, with its start time.
  sleeper = spawn('sleep', ['120'], { stdio: 'ignore' });
  const stat = fs.readFileSync(`/proc/${sleeper.pid}/stat`, 'utf8');
  const procStart = stat.slice(stat.lastIndexOf(')') + 2).split(' ')[19];
  fs.mkdirSync(path.join(h.claudeDir, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(h.claudeDir, 'sessions', `${sleeper.pid}.json`),
    JSON.stringify({ pid: sleeper.pid, procStart: Number(procStart), sessionId: ID_D, cwd: h.tmp, entrypoint: 'cli', kind: 'interactive' }));

  // The archive's revive asks the same question (one function), and refuses.
  const arch = path.join(h.dataDir, 'archive', ID_D);
  fs.mkdirSync(arch, { recursive: true });
  fs.writeFileSync(path.join(arch, 'record.json'), JSON.stringify({ id: ID_D, tmuxName: `${PFX}-arch`, cwd: h.tmp, archivedAt: Math.floor(Date.now() / 1000) }));
  const rv = await d.post(`/v1/archive/${ID_D}/revive`, {});
  assert.equal(rv.status, 409, JSON.stringify(rv.body));
  assert.match(rv.body.error, new RegExp(`already running in a Claude process \\(pid ${sleeper.pid}\\)`));

  // The previous test's run may still be ending: the route answers 409 until it has.
  let r = null;
  await h.until(async () => { r = await d.post('/v1/sessions/restore', { names: [L2] }); return r.status !== 409; }, ACT_MS, 'the route free');
  assert.equal(r.status, 202, JSON.stringify(r.body));
  await h.until(() => new RegExp(`${esc(L2)} is not brought back — its conversation runs in a Claude process \\(pid ${sleeper.pid}\\) already`).test(h.log()),
    ACT_MS, 'the line naming where D runs');
  await wait(500);
  assert.equal((await h.settledCalls()).filter((c) => c.args.split(' ').includes(ID_D)).length, 0, 'no second Claude on D');
  assert.ok(!h.hasSession(L2), `${L2} is not recreated`);
  assert.ok(h.registry()[L2] && h.registry()[L2].lostAt > 0, `${L2} is held, lost: ${JSON.stringify(h.registry()[L2])}`);
});
