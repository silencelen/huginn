'use strict';
// The "Huginn server storage" push: one per new report over a threshold, at most
// one per 24 h, and a restarted daemon does not send it again.
//
// The tick lives in huginn-appd.js, so it is lifted out of the source and run
// against a scratch DATA_DIR with a stubbed deliverPush (see lift-appd.js).
// SAFETY: no daemon, no network; everything under one mkdtemp.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cleanupLib = require('../lib/cleanup');
const cleanupNoticeLib = require('../lib/cleanupnotice');
const { lift } = require('./lift-appd');

const GB = 1024 ** 3;
const HOUR = 60 * 60 * 1000;

function rig() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'cleanup-notice-'));
  const clock = { now: Date.parse('2026-11-29T05:00:00Z') };
  const pushes = [];
  const devices = { sent: 1 };
  class FakeDate extends Date { static now() { return clock.now; } }
  const boot = () => lift(['cleanupNoticeTick', 'cleanupSettingsView', 'readCleanupJson', 'writeCleanupJson'], {
    fs, path, Date: FakeDate, Number, Math, String, JSON, Object,
    process: { env: {} },
    CLEANUP_DIR: dir,
    cleanupLib, cleanupNoticeLib,
    log: () => { },
    deliverPush: async (a) => { pushes.push(a); return { sent: devices.sent, dead: 0, failed: 0 }; },
  }, 'let cleanupNoticeMtime = null;');
  let mtime = clock.now;
  const report = (o) => {
    const r = { v: 1, scannedAt: clock.now, items: [], disk: { percent: 50 }, reclaimableBytes: 0, ...o };
    const f = path.join(dir, 'report.json');
    fs.writeFileSync(f, JSON.stringify(r));
    mtime += 1000;
    fs.utimesSync(f, new Date(mtime), new Date(mtime));
  };
  return { dir, clock, pushes, devices, boot, report, cleanup: () => fs.rmSync(dir, { recursive: true, force: true }) };
}

test('a report over the threshold pushes once; a second within 24 h does not; a restart does not', async (t) => {
  const r = rig(); t.after(r.cleanup);
  let box = r.boot();
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 0, 'no report, no push');

  r.report({ disk: { percent: 92 }, reclaimableBytes: 38 * GB });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1);
  const p = r.pushes[0];
  assert.equal(p.kind, 'storage');
  assert.equal(p.title, 'Huginn server storage');
  assert.equal(p.text, 'Disk 92% full. 38 GB can be freed — open Server storage to choose.');

  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1, 'the same report is not judged twice');

  r.clock.now += 5 * HOUR;
  r.report({ disk: { percent: 95 }, reclaimableBytes: 40 * GB });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1, 'a second report within 24 h');

  box = r.boot();   // a restart: fresh module state, the same DATA_DIR
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1, 'a restart re-sent the notice');

  r.clock.now += 20 * HOUR;
  r.report({ disk: { percent: 95 }, reclaimableBytes: 40 * GB });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 2, 'past 24 h a new report over the line pushes again');
});

test('under both thresholds: no push; reclaimable alone is enough', async (t) => {
  const r = rig(); t.after(r.cleanup);
  const box = r.boot();
  r.report({ disk: { percent: 60 }, reclaimableBytes: 2 * GB });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 0);
  r.clock.now += HOUR;
  r.report({ disk: { percent: 60 }, reclaimableBytes: 12 * GB });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1);
  assert.match(r.pushes[0].text, /^Disk 60% full\. 12 GB can be freed/);
});

test('a push that reached no device does not start the 24 h window', async (t) => {
  const r = rig(); t.after(r.cleanup);
  const box = r.boot();
  r.devices.sent = 0;
  r.report({ disk: { percent: 92 }, reclaimableBytes: 0 });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1);
  r.devices.sent = 1;
  r.clock.now += HOUR;
  r.report({ disk: { percent: 92 }, reclaimableBytes: 0 });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 2);
  assert.equal(r.pushes[1].text, 'Disk 92% full. Open Server storage to see what fills it.');
});

test('the thresholds come from the settings file', async (t) => {
  const r = rig(); t.after(r.cleanup);
  fs.writeFileSync(path.join(r.dir, 'settings.json'), JSON.stringify({ notifyPercent: 70 }));
  const box = r.boot();
  r.report({ disk: { percent: 75 }, reclaimableBytes: 0 });
  await box.cleanupNoticeTick();
  assert.equal(r.pushes.length, 1);
});
