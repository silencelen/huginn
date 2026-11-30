'use strict';
// Restore after a lost tmux server (2026-11-29): only an id somebody SAID makes
// a conversation "running".
//
// A live session with no state file gets an identity derived for it
// (deriveIdentity): its Claude's argv, the registry, its project, or — the
// guess — the one transcript in its folder that is newer than the session and
// nobody else's. A fresh `claude` (a restore with nothing to resume, a session
// made by hand) has no id in its argv, and the newest transcript in its folder
// can be a LOST session's, written up to the crash. That guess made the lost
// session's conversation "run elsewhere": the lost row was dropped (round 3),
// or held (round 4), and never came back. Only the title hook's state file,
// what a session was launched on, and Claude Code's own registry count; the
// guess does not.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { harness } = require('./lost-restore-harness');

const SOCK = `huginn-lrguess-${process.pid}`;
const PFX = `k41${process.pid}`;
const L = `${PFX}-lost`;    // lost, on conversation X, kept for the route (a person stopped its server)
const S = `${PFX}-fresh`;   // live, no state file, a process under its pane that names no conversation
const ID_X = crypto.randomUUID();
const ACT_MS = 25_000;

let h, d;

before(async () => {
  h = harness('lrguess', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([
    { name: L, createdAt: now - 400, claudeSessionId: ID_X, cwd: h.tmp, updatedAt: now - 400,
      lostAt: now - 330, lostServer: { pid: 4444, start: now - 90_000 }, lostCause: 'normal' },
  ]);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  // `sleep` under a shell: a non-shell child of the pane, what deriveIdentity
  // takes for the session's Claude when nothing else looks like one.
  h.tmux(['new-session', '-d', '-s', S, '-c', h.tmp, 'sleep 600; true']);
  // X's transcript, written after S was born: the one newest file in its folder.
  h.transcript(ID_X, h.tmp, 2000);
  h.meminfo(12);
  d = await h.boot();
});

after(async () => { if (h) await h.cleanup(); });

test('a session whose id is only the newest-transcript guess does not hold a lost conversation down', async () => {
  // The guess is in effect: the reconcile recorded it on S's row.
  await h.until(() => h.registry()[S] && h.registry()[S].claudeSessionId === ID_X, ACT_MS, 'S guessed to run X');
  const r = await d.post('/v1/sessions/restore', { names: [L] });
  assert.equal(r.status, 202, JSON.stringify(r.body));
  await h.until(() => h.claudeCalls().some((c) => c.args.split(' ').includes(ID_X))
    || /is not brought back — its conversation runs/.test(h.log()), ACT_MS, 'the run deciding about L');
  assert.ok((await h.settledCalls()).some((c) => c.args === `--resume ${ID_X}`),
    `${L} was not brought back: S's guessed id counted as X running there\n`
    + `${h.log().split('\n').filter((l) => l.includes(L) || l.includes(S)).join('\n')}`);
  assert.ok(h.hasSession(L), `${L} is back`);
});
