'use strict';
// Restore after a lost tmux server (2026-11-29): a lost session whose OWN
// Claude has not died yet when the run reaches it.
//
// The tmux server is OOM-killed; systemd is still stopping what was in its
// unit, and the Claude of session A is still alive (a slow exit under memory
// pressure, or one that outlived its pty) when the automatic run gets to A.
// conversationRunning finds A's conversation in Claude Code's own registry,
// and endedElsewhere treats the PLAIN row as an end: it is DELETED. Seconds
// later that process is gone, and A is gone with it: not running anywhere,
// not lost, not restorable through the route. The conversation never ran
// "elsewhere" — it was A's own process, on its way out.
//
// So "its conversation runs elsewhere" never drops a row: A is HELD (lost,
// for the route), the run tries it once more after its other sessions, and the
// end push says where its conversation still runs. One whose Claude is gone by
// that second look comes back on its own conversation.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');
const { REAL_TMUX } = require('./tmux-shim');

const esc = (x) => x.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

const SOCK = `huginn-chkr3a-${process.pid}`;
const PFX = `c31${process.pid}`;
const A = `${PFX}-a`;   // its own Claude still exiting when the run reaches it
const B = `${PFX}-b`;   // an ordinary lost session
const ID_A = crypto.randomUUID();
const ID_B = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d, orphan, going;

/** A process standing in for a Claude on [id], in Claude Code's own registry. */
function claudeOutsideTmux(id) {
  const p = spawn('sleep', ['120'], { stdio: 'ignore' });
  registered(p.pid, id);
  return p;
}
function registered(pid, id) {
  const stat = fs.readFileSync(`/proc/${pid}/stat`, 'utf8');
  const procStart = stat.slice(stat.lastIndexOf(')') + 2).split(' ')[19];
  fs.mkdirSync(path.join(h.claudeDir, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(h.claudeDir, 'sessions', `${pid}.json`),
    JSON.stringify({ pid, procStart: Number(procStart), sessionId: id, cwd: h.tmp, entrypoint: 'cli', kind: 'interactive' }));
}

/**
 * Such a process that ends BETWEEN the run's two looks at it, however slow the
 * machine is: the daemon asks tmux before each look, and the tmux it finds
 * (tmuxThatEndsIt) ends this process, and waits until it is gone, as soon as the
 * daemon's log has the line of the first look. A kill from here came up to
 * seconds late, after the second look. It is nobody's child here, so that it
 * does not wait for this process to be taken off the list.
 */
function claudeGoneAfterFirstLook(id) {
  const pid = Number(spawnSync('sh', ['-c', 'sleep 120 >/dev/null 2>&1 & echo $!'], { encoding: 'utf8' }).stdout);
  registered(pid, id);
  fs.writeFileSync(path.join(h.tmp, 'ends-after-look'), String(pid));
  return pid;
}
function tmuxThatEndsIt() {
  fs.writeFileSync(path.join(h.tmp, 'bin', 'tmux'), ['#!/bin/sh',
    `if P=$(cat '${h.tmp}/ends-after-look' 2>/dev/null) && grep -q "${A}: its conversation runs in a Claude process (pid $P)" '${h.tmp}'/daemon-*.log; then`,
    '  while kill "$P" 2>/dev/null; do sleep 0.02; done', 'fi',
    `exec '${REAL_TMUX}' "$@"`, ''].join('\n'), { mode: 0o755 });
}
const lives = (pid) => { try { process.kill(pid, 0); return true; } catch { return false; } };
const dead = (p) => new Promise((r) => (p.exitCode !== null || p.signalCode ? r() : p.once('exit', r)));

before(async () => {
  h = harness('chkr3a', SOCK);
  tmuxThatEndsIt();
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: A, createdAt: now - 400, claudeSessionId: ID_A, cwd: h.tmp, updatedAt: now - 60 },
    { name: B, createdAt: now - 300, claudeSessionId: ID_B, cwd: h.tmp, updatedAt: now - 60 },
  ]);
  h.transcript(ID_A, h.tmp, 1000);
  h.transcript(ID_B, h.tmp, 2000);
  h.stateFile(A, ID_A, h.tmp);
  h.stateFile(B, ID_B, h.tmp);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [A, B]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  // A wide gap: the second look at A comes well after the first.
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: '1500' });
  await h.registerPush(d);
});

after(async () => {
  if (orphan && orphan.exitCode === null) orphan.kill();
  if (going && lives(going)) process.kill(going);
  if (h) await h.cleanup();
});

test('a lost session whose own Claude is still exiting is held for the route, not dropped as ended', async () => {
  const X = h.serverNow();
  await h.until(() => [A, B].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'both recorded in their server');

  // A's own Claude, in Claude Code's registry, alive a little past its server.
  orphan = claudeOutsideTmux(ID_A);

  h.killServer({ unit: 'failed' });
  h.startServer();
  await h.until(() => h.pushes().length >= 2, ACT_MS, 'the automatic run\'s end push');
  assert.ok(!(await h.settledCalls()).some((c) => c.args.split(' ').includes(ID_A)), 'no second Claude on A while its own still runs (holds)');

  // Looked at twice — once in its turn, once after B — and held, its line naming where.
  const log = h.log();
  assert.match(log, new RegExp(`${esc(A)}: its conversation runs in a Claude process \\(pid ${orphan.pid}\\) — tried again after the other sessions`));
  assert.match(log, new RegExp(`${esc(A)} is not brought back — its conversation runs in a Claude process \\(pid ${orphan.pid}\\) already: held, lost, for the restore route`));
  assert.ok(h.hasSession(B), 'B is back');
  assert.equal(h.pushes()[1].text, `1 of 2 is back; ${A} is held: its conversation still runs in pid ${orphan.pid}.`, 'the end push names it honestly');

  // Its own Claude finishes dying.
  orphan.kill();
  await dead(orphan);
  await wait(1500);

  const lost = await d.api('/v1/sessions/lost');
  const listed = (lost.body && lost.body.sessions || []).some((s) => s.name === A);
  assert.ok(h.registry()[A] && listed,
    `${A} is gone for good: its row was dropped while its OWN Claude was still exiting (row: ${JSON.stringify(h.registry()[A])}, `
    + `lost list: ${JSON.stringify(lost.body)}, pushes: ${JSON.stringify(h.pushes())}, log: ${(h.log().match(new RegExp(`${A} is not brought back[^\\n]*`)) || [''])[0]})`);
  assert.equal(h.registry()[A].restorePending, undefined, 'no longer pending: the route brings it back');
});

test('one whose own Claude is gone by the second look comes back on its own conversation', async () => {
  // The route, A held as above: its Claude alive at the first look, gone before the second.
  going = claudeGoneAfterFirstLook(ID_A);
  const from = h.log().length;
  const r = await d.post('/v1/sessions/restore', { names: [A] });
  assert.equal(r.status, 202, JSON.stringify(r.body));
  await h.until(() => h.log().slice(from).includes(`${A}: its conversation runs in a Claude process (pid ${going})`), ACT_MS, 'the first look');
  await h.until(() => !lives(going), ACT_MS, 'its own Claude to be gone');
  await h.until(() => h.claudeCalls().some((c) => c.args.split(' ').includes(ID_A)), ACT_MS, 'A resumed at the second look');
  assert.ok(h.hasSession(A), `${A} is back`);
  assert.equal((await h.settledCalls()).filter((c) => c.args.split(' ').includes(ID_A)).length, 1, 'once');
  await h.until(() => h.registry()[A] && !h.marked(h.registry()[A]), ACT_MS, 'A no longer lost');
});
