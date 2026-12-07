'use strict';
// The daemon stamps a row's last write and the listing it keeps with the id of
// its run and its monotonic clock, on disk too (lib/lost-restore aliveAtLoss
// orders them only within one run); a restarted daemon is another run.
//
// SAFETY: test/lost-restore-harness.js (a private tmux socket, a scratch
// HUGINN_APPD_CLAUDE_DIR, ccusage off).

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, OOM_JOURNAL } = require('./lost-restore-harness');

const SOCK = `huginn-lrmono-${process.pid}`;
const PFX = `m41${process.pid}`;
const A = `${PFX}-a`;
const B = `${PFX}-b`;
const ID = { [A]: crypto.randomUUID(), [B]: crypto.randomUUID() };
const ACT_MS = 25_000;
// The confirm window outlasts the test: nothing here is pruned by an absence.
const ENV = { HUGINN_APPD_ABSENT_CONFIRM_MS: '120000', HUGINN_USAGE_CCUSAGE: '0' };

let h, d;

const lostFile = () => path.join(h.dataDir, 'lost-restore.json');
const onDisk = () => { try { return JSON.parse(fs.readFileSync(lostFile(), 'utf8')); } catch { return null; } };
/** A row whose last write carries a run and a monotonic reading, the same write as its seconds stamp. */
const stamped = (r) => !!r && typeof r.updatedRun === 'string' && r.updatedRun.length > 0 && Number.isSafeInteger(r.updatedAtMono)
  && Number.isSafeInteger(r.updatedAtMs) && Math.floor(r.updatedAtMs / 1000) === r.updatedAt;

before(async () => {
  h = harness('lrmono', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([A, B].map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  [A, B].forEach((n, i) => h.transcript(ID[n], h.tmp, 1000 * (i + 1)));
  [A, B].forEach((n) => h.stateFile(n, ID[n], h.tmp));
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  for (const n of [A, B]) h.newSession(n);
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.journal(OOM_JOURNAL);
  h.meminfo(12);
  d = await h.boot(ENV);
});

after(async () => { if (h) await h.cleanup(); });

test('rows and the listing on disk carry one run and its monotonic clock; a restarted daemon is another run', async () => {
  const X = h.serverNow();
  let seen = null;
  await h.until(() => {
    const w = onDisk() && onDisk().watch;
    const reg = h.registry();
    if (!w || !Array.isArray(w.names) || typeof w.listedRun !== 'string' || !Number.isSafeInteger(w.listedAtMono)) return false;
    if (![A, B].every((n) => w.names.includes(n) && h.stampedWith(reg[n], X) && stamped(reg[n]))) return false;
    seen = { w, a: reg[A], b: reg[B] };
    // The rows are restamped by every later pass; the file keeps the listing of the last change.
    return seen.a.updatedAtMono >= w.listedAtMono && seen.b.updatedAtMono >= w.listedAtMono;
  }, ACT_MS, 'A and B stamped with a run and a monotonic reading no earlier than the listing on disk');
  const { w, a, b } = seen;
  assert.equal(a.updatedRun, w.listedRun, `the rows and the listing are one run: ${JSON.stringify({ a, w })}`);
  assert.equal(b.updatedRun, w.listedRun);

  await d.stop();
  d = await h.boot(ENV);
  await h.until(() => {
    const w2 = onDisk() && onDisk().watch;
    const r = h.registry()[A];
    return stamped(r) && r.updatedRun !== w.listedRun && !!w2 && w2.listedRun === r.updatedRun && Number.isSafeInteger(w2.listedAtMono);
  }, ACT_MS, 'the restarted daemon restamps the rows and the listing on disk with its own run');
});
