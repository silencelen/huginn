'use strict';
// A restore waits for the disks as it does for memory (#92): each `claude
// --resume` reads its whole conversation, and thirty of them one behind the
// other, with the usage sweep beside them, held a slow disk for half an hour.
// A machine whose disks never rest still gets its sessions back.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');
const { budget } = require('./load-budget');
const L = require('../lib/lost-restore');
const runtime = require('../lib/runtime');

const SOCK = `huginn-lrdisks-${process.pid}`;
const PFX = `lrd${process.pid}`;
let h, d, ioFile;

const io = (avg10, avg60 = avg10) => {
  fs.writeFileSync(`${ioFile}.tmp`, `some avg10=${avg10} avg60=${avg60} avg300=0.00 total=1\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=1\n`);
  fs.renameSync(`${ioFile}.tmp`, ioFile);
};
const back = (names) => names.filter((n) => h.hasSession(n));
const until = (fn, what) => h.until(fn, budget(20_000), what);

/** The machine starts again with [count] sessions to bring back. → their names, smallest conversation first. */
async function reboot(tag, count, env = {}) {
  if (d) await d.stop();
  h.killServer();
  const now = Math.floor(Date.now() / 1000);
  const names = Array.from({ length: count }, (_, i) => `${PFX}-${tag}${i + 1}`);
  h.seedRegistry(names.map((name, i) => {
    const id = crypto.randomUUID();
    h.transcript(id, h.tmp, 1000 * (i + 1));
    return { name, createdAt: now - 500 + i, claudeSessionId: id, cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 90_000 };
  }));
  h.rememberUnit('huginn-tmux.service');
  h.reboot();
  d = await h.boot({
    HUGINN_APPD_IO_PRESSURE_FILE: ioFile, HUGINN_APPD_RESTORE_GAP_MS: '50', HUGINN_APPD_RESTORE_IO_CHECK_MS: '50',
    HUGINN_APPD_RESTORE_IO_WAIT_MS: '60000', HUGINN_APPD_USAGE_FIRST_MS: '100', ...env,
  });
  return names;
}

before(async () => {
  h = harness('lrdisks', SOCK);
  ioFile = path.join(h.tmp, 'io.pressure');
  h.meminfo(12);
});
after(async () => { if (h) await h.cleanup(); });

test('busy disks hold each step, and calm ones let it go on', async () => {
  io('63.10');
  const names = await reboot('busy', 3);
  await until(() => /waiting before \S+: the disks are busy \(63 %/.test(h.log()), 'the wait');
  await wait(1_000);
  assert.deepEqual(back(names), [], 'nothing while they are busy');
  assert.ok(!/usage: startup sweep/.test(h.log()), 'nor the usage sweep beside it');
  io('3.00', '55.00');
  await until(() => back(names).length === 3, 'all of them');
  await until(() => /session restore \(reboot\): 3\/3 back/.test(h.log()), 'the end');
  await wait(1_000);
  assert.ok(!/usage: startup sweep/.test(h.log()), 'the sweep waits until the last minute was calm, too');
  io('3.00');
  await until(() => /usage: startup sweep/.test(h.log()), 'the usage sweep');
});

test('disks that never rest: a step waits so long and no longer, and the run as a whole neither', async () => {
  io('88.00');
  const names = await reboot('never', 4, { HUGINN_APPD_RESTORE_IO_WAIT_MS: '700', HUGINN_APPD_RESTORE_IO_TOTAL_MS: '1500' });
  await until(() => back(names).length === 4, 'all of them');
  await until(() => /session restore \(reboot\): 4\/4 back/.test(h.log()), 'the end');
  assert.match(h.log(), /the disks stayed busy .* going on/);
});

test('no such file, or nonsense in it: as if the disks were calm', async () => {
  fs.writeFileSync(ioFile, 'some avg10=1.2.3 avg60=x\n\0garbage');
  const a = await reboot('odd', 2);
  await until(() => back(a).length === 2, 'both');
  fs.rmSync(ioFile);
  const b = await reboot('none', 2);
  await until(() => back(b).length === 2, 'both');
  assert.ok(!/the disks are busy/.test(h.log()));
  await until(() => /usage: startup sweep/.test(h.log()), 'the usage sweep');
});

test('stopped in the middle of the wait: it ends at once, and the next start goes on', async () => {
  io('70.00');
  const names = await reboot('stop', 2);
  await until(() => /the disks are busy/.test(h.log()), 'the wait');
  const t = Date.now();
  await d.stop();
  assert.ok(Date.now() - t < budget(6_000), 'the stop does not wait for the disks');
  assert.deepEqual(back(names), []);
  io('1.00');
  d = await h.boot({ HUGINN_APPD_IO_PRESSURE_FILE: ioFile, HUGINN_APPD_RESTORE_GAP_MS: '50', HUGINN_APPD_RESTORE_IO_CHECK_MS: '50' });
  await until(() => back(names).length === 2, 'both, by the next start');
});

test('the gap grows with the conversation that was just brought back', () => {
  assert.equal(L.extraGapMs(0), 0);
  assert.equal(L.extraGapMs(null), 0);
  assert.equal(L.extraGapMs(20e6), 0, 'an everyday one');
  assert.ok(L.extraGapMs(546e6) > 20_000 && L.extraGapMs(546e6) < 60_000);
  assert.equal(L.extraGapMs(1e12), 60_000);
});

test('the pressure line, read or not', () => {
  const p = (t) => runtime.pressureCalm(t, { max: 40, minute: true });
  assert.equal(p('some avg10=39.99 avg60=39.00 avg300=90 total=1'), true);
  assert.equal(p('some avg10=40.00 avg60=1.00 avg300=0 total=1'), false);
  assert.equal(p('some avg10=1.00 avg60=41.00 avg300=0 total=1'), false);
  assert.equal(runtime.pressureCalm('some avg10=1.00 avg60=41.00', { max: 40 }), true);
  for (const odd of [null, undefined, '', 'full avg10=99', 'some avg10=1.2.3 avg60=9.9.9', 'some avg10=. avg60=.', {}]) assert.equal(p(odd), true, String(odd));
});
