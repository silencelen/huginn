'use strict';
// Restore after a lost tmux server (2026-11-29): a start that is a REBOOT stays
// one until its restore has taken the sessions up.
//
// The new boot id went into lost-restore.json first thing at start-up. A
// daemon stopped before the reboot restore had marked its rows (systemd not
// answering, "restart huginn-appd once it answers"; no tmux server to be had)
// then read the SAME boot at its next start: a restart after a loss, judged
// as one — the old server's unit's journal says it was stopped cleanly at the
// shutdown, `normal`, and the sessions wait for a person; or no server watched
// any more, and nothing comes back at all. The boot id is now kept only once
// the reboot restore has marked its rows and recorded its run (or had nothing
// to bring back).
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');

const ACT_MS = 25_000;
/** The old server's unit at the shutdown: a clean stop. */
const SHUTDOWN_JOURNAL = [
  'Started huginn-tmux.service - /usr/bin/tmux start-server ; set-option -g exit-empty off.',
  'Stopping huginn-tmux.service - /usr/bin/tmux start-server ; set-option -g exit-empty off...',
  'huginn-tmux.service: Deactivated successfully.',
  'Stopped huginn-tmux.service - /usr/bin/tmux start-server ; set-option -g exit-empty off.',
].join('\n');

/** A host that was running two sessions in one server, then rebooted. → `{ h, names, ids }`. */
function rebooted(tag, n) {
  const h = harness(tag, `huginn-${tag}-${process.pid}`);
  const now = Math.floor(Date.now() / 1000);
  const names = [1, 2].map((i) => `${n}${process.pid}-s${i}`);
  const ids = names.map(() => crypto.randomUUID());
  const server = { pid: 4848, start: now - 90_000 };
  h.seedRegistry(names.map((name, i) => ({
    name, createdAt: now - 400 + i, claudeSessionId: ids[i], cwd: h.tmp, updatedAt: now - 60, serverPid: server.pid, serverStart: server.start,
  })));
  names.forEach((_, i) => h.transcript(ids[i], h.tmp, 1000 * (i + 1)));
  const oldBoot = fs.readFileSync(path.join(h.tmp, 'boot_id'), 'utf8').trim().toLowerCase();
  // What the daemon of the old boot kept: its boot, and the server it watched.
  fs.writeFileSync(path.join(h.dataDir, 'lost-restore.json'), JSON.stringify({
    v: 1, bootId: oldBoot,
    watch: { server, names, listedAt: now - 60, holder: { unit: 'huginn-tmux.service' } },
  }));
  h.rememberUnit('huginn-tmux.service');
  h.journal(SHUTDOWN_JOURNAL);
  h.meminfo(12);
  h.reboot();
  return { h, names, ids };
}

/** The second start brings both back as a reboot does, and nothing reads `normal`. */
async function secondStartIsAReboot(h, names, ids) {
  const d = await h.boot();
  await h.until(() => names.every((n) => h.hasSession(n)) && h.claudeCalls().length >= 2, ACT_MS, 'both back')
    .catch((e) => { throw new Error(`${e.message}\n--- second start ---\n${d.log()}`); });
  assert.match(d.log(), /tmux server is gone \(reboot\?\)/, 'read as a reboot');
  assert.doesNotMatch(d.log(), /the same boot: this daemon restarted after the loss/);
  assert.deepEqual((await h.settledCalls()).map((c) => c.args).sort(), ids.map((id) => `--resume ${id}`).sort());
  await wait(500);
  const reg = h.registry();
  assert.ok(names.every((n) => !reg[n] || reg[n].lostCause !== 'normal'), `no row reads normal: ${JSON.stringify(reg)}`);
  assert.ok(!h.pushes().some((p) => /shut down/.test(p.text)), JSON.stringify(h.pushes()));
  assert.equal(JSON.parse(fs.readFileSync(path.join(h.dataDir, 'lost-restore.json'), 'utf8')).bootId,
    fs.readFileSync(path.join(h.tmp, 'boot_id'), 'utf8').trim().toLowerCase(), 'the new boot id kept once its run is recorded');
}

test('a reboot start that could not tell whether a server runs (systemd silent) is still a reboot at the next start', async () => {
  const { h, names, ids } = rebooted('lrbootida', 'k43');
  try {
    const ctl = h.units.env.HG_UNITS;
    fs.writeFileSync(path.join(ctl, 'systemctl-fail'), '');
    let d = await h.boot();
    await h.until(() => /systemd could not say whether/.test(d.log()), ACT_MS, 'the first start restoring nothing');
    await d.stop();
    assert.equal((await h.settledCalls()).length, 0);
    fs.rmSync(path.join(ctl, 'systemctl-fail'), { force: true });
    await secondStartIsAReboot(h, names, ids);
  } finally { await h.cleanup(); }
});

test('a reboot start that could not get a tmux server is still a reboot at the next start', async () => {
  const { h, names, ids } = rebooted('lrbootidb', 'k44');
  try {
    h.units.failRun('Failed to start transient service unit: Connection timed out');
    const d = await h.boot();
    await h.until(() => /— restoring nothing/.test(d.log()), ACT_MS, 'the first start restoring nothing');
    await d.stop();
    assert.equal((await h.settledCalls()).length, 0);
    h.units.runWorks();
    await secondStartIsAReboot(h, names, ids);
  } finally { await h.cleanup(); }
});
