'use strict';
// A lost-session restore run stops when the daemon shuts down.
//
// The run's gate slept the gap between two sessions (and waited for memory)
// without looking at the shutdown, so a shutdown that outlasts the gap — it
// ends jobs and sweeps tmux first — could still create the next session. Now a
// shutting-down daemon creates nothing more, and what it did not bring back is
// left owed exactly as a killed run leaves it: the next start goes on.
//
// The slow shutdown: a `tmux` stand-in first on the daemon's PATH that sleeps
// on `list-windows` (the shutdown's size sweep) while a flag file exists.
//
// SAFETY: test/lost-restore-harness.js (private tmux socket, scratch dirs).

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');
const { REAL_TMUX } = require('./tmux-shim');

let n = 0;

/** A scratch host with three lost, pending sessions and an automatic run owed. */
function scene(tag) {
  const h = harness(tag, `huginn-rsd${n++}-${process.pid}`);
  const P = [1, 2, 3].map((i) => `${tag}${process.pid}-p${i}`);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(P.map((name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: crypto.randomUUID(), cwd: h.tmp, updatedAt: now - 400,
    lostAt: now - 330, lostServer: { pid: 4242, start: now - 90_000 }, lostCause: 'oom', restorePending: true,
  })));
  const reg = h.registry();
  P.forEach((name, i) => h.transcript(reg[name].claudeSessionId, h.tmp, 1000 * (i + 1)));
  const began = Date.now() - 5 * 60_000;
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({
    v: 1, lastAutoAt: began,
    run: { reason: 'lost', auto: true, names: P, startedAt: began, incident: { at: began - 20_000, cause: 'oom' } },
  }));
  h.rememberUnit('huginn-tmux.service');
  h.journal(OOM_JOURNAL);
  const flag = path.join(h.tmp, 'slow-tmux');
  fs.writeFileSync(path.join(h.tmp, 'bin', 'tmux'), [
    '#!/bin/sh',
    'case "$*" in *list-windows*) [ -f "$HG_SLOW_FLAG" ] && sleep 4 ;; esac',
    `exec ${REAL_TMUX} "$@"`,
    '',
  ].join('\n'), { mode: 0o755 });
  const slow = { HG_SLOW_FLAG: flag };
  return { h, P, flag, slow };
}

const created = (h, P) => P.filter((p) => h.hasSession(p));
const exited = (d) => new Promise((r) => { if (d.child.exitCode !== null || d.child.signalCode) r(); else { d.child.once('exit', r); setTimeout(r, 15_000); } });

test('SIGTERM during the gap: no session is created after it, and the rest stay owed', async () => {
  const { h, P, flag, slow } = scene('rsa');
  try {
    h.meminfo(8);
    const d = await h.boot({ ...slow, HUGINN_APPD_RESTORE_GAP_MS: '1500' });
    await h.until(() => h.claudeCalls().length >= 1, 20_000, 'the first session');
    fs.writeFileSync(flag, '');
    d.child.kill('SIGTERM');
    await exited(d);
    await wait(500);
    assert.equal(created(h, P).length, 1, `sessions made after the SIGTERM: ${created(h, P)}\n${d.log()}`);
    const left = Object.values(h.registry()).filter((r) => P.includes(r.name) && r.restorePending);
    assert.equal(left.length, 2, 'the two not brought back stay restorePending (owed)');
    // The next start goes on with them.
    fs.rmSync(flag, { force: true });
    await h.boot({ ...slow });
    await h.until(() => created(h, P).length === 3, 30_000, 'the owed sessions back at the next start');
  } finally { await h.cleanup(); }
});

test('SIGTERM during the memory wait: nothing is created when memory comes back', async () => {
  const { h, P, flag, slow } = scene('rsb');
  try {
    h.meminfo(8);
    const d = await h.boot({ ...slow, HUGINN_APPD_RESTORE_GAP_MS: '300' });
    await h.until(() => h.claudeCalls().length >= 1, 20_000, 'the first session');
    h.meminfo(1);                 // under the floor: the run waits for memory
    await wait(1200);
    fs.writeFileSync(flag, '');
    d.child.kill('SIGTERM');
    await wait(300);
    h.meminfo(8);                 // memory is back while the shutdown is still going
    await exited(d);
    await wait(500);
    assert.equal(created(h, P).length, 1, `sessions made after the SIGTERM: ${created(h, P)}\n${d.log()}`);
  } finally { await h.cleanup(); }
});

test('a run with no shutdown brings every session back, unchanged', async () => {
  const { h, P, slow } = scene('rsc');
  try {
    h.meminfo(8);
    await h.boot({ ...slow, HUGINN_APPD_RESTORE_GAP_MS: '300' });
    await h.until(() => created(h, P).length === 3, 30_000, 'all three sessions');
    // The run clears each row's restorePending after that session settles, a moment after it is created: wait for
    // that as the event it is (the full suite on 12-04 looked straight after the third creation and saw one left).
    const pending = () => Object.values(h.registry()).filter((r) => P.includes(r.name) && r.restorePending).length;
    await h.until(() => pending() === 0, 30_000, 'every restored row cleared');
    assert.equal(pending(), 0);
  } finally { await h.cleanup(); }
});
