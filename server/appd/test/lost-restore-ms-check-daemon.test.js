'use strict';
// The persisted watch against the millisecond rule, in a real daemon.
//
// persistWatch rewrites lost-restore.json only when the server, the names or
// the unit change, so the listing on disk (and its listedAtMs) is the last
// CHANGE's, while every later listing with the same names keeps restamping the
// rows. A daemon restarted in between, then the server lost: every row that was
// alive comes back, the ones the listings had and one launched after the last
// listing, which no listing ever had and only its millisecond keeps alive.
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
const { harness, OOM_JOURNAL, wait } = require('./lost-restore-harness');

const SOCK = `huginn-lrmscheck-${process.pid}`;
const PFX = `k73${process.pid}`;
const A = `${PFX}-a`;   // in every listing
const B = `${PFX}-b`;   // in every listing
const C = `${PFX}-c`;   // launched after the last listing, as the daemon stopped
const ID = { [A]: crypto.randomUUID(), [B]: crypto.randomUUID(), [C]: crypto.randomUUID() };
const ACT_MS = 25_000;
// The confirm window outlasts the test: nothing here is pruned by an absence.
const ENV = { HUGINN_APPD_ABSENT_CONFIRM_MS: '120000', HUGINN_USAGE_CCUSAGE: '0' };

let h, d;

const lostFile = () => path.join(h.dataDir, 'lost-restore.json');
const onDisk = () => { try { return JSON.parse(fs.readFileSync(lostFile(), 'utf8')); } catch { return null; } };

before(async () => {
  h = harness('lrmscheck', SOCK);
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry([A, B].map((name, i) => ({ name, createdAt: now - 400 + i, claudeSessionId: ID[name], cwd: h.tmp, updatedAt: now - 60 })));
  [A, B, C].forEach((n, i) => h.transcript(ID[n], h.tmp, 1000 * (i + 1)));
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

test('GUARD persisted watch: the file keeps the last change\'s listing; restarted, then lost: every live row comes back', async () => {
  const X = h.serverNow();
  await h.until(() => [A, B].every((n) => h.stampedWith(h.registry()[n], X)), ACT_MS, 'A and B recorded in their server');
  // Later listings restamp the rows; the file keeps the older listing (no change since).
  await h.until(() => {
    const w = onDisk() && onDisk().watch;
    const a = h.registry()[A];
    return !!w && Array.isArray(w.names) && w.names.includes(A) && w.names.includes(B) && Number.isSafeInteger(w.listedAtMs)
      && !!a && Number.isSafeInteger(a.updatedAtMs) && a.updatedAtMs > w.listedAtMs + 1500;
  }, ACT_MS, 'rows restamped more than 1.5 s after the listing the file keeps');
  await d.stop();

  // C: launched in X after the last listing, recorded as registryAdd records a launch; no listing had it.
  const ms = Date.now();
  const reg = h.registry();
  reg[C] = { name: C, createdAt: Math.floor(ms / 1000), claudeSessionId: ID[C], cwd: h.tmp,
    serverPid: X.pid, serverStart: X.start, updatedAt: Math.floor(ms / 1000), updatedAtMs: ms };
  fs.writeFileSync(path.join(h.dataDir, 'active-sessions.json'), JSON.stringify({ version: 1, sessions: reg }, null, 2));
  h.newSession(C);
  h.stateFile(C, ID[C], h.tmp);
  const w = onDisk().watch;
  assert.ok(!w.names.includes(C) && w.listedAtMs < reg[A].updatedAtMs, `the file's listing is older than the rows' last stamps: ${JSON.stringify(w)}`);

  h.killServer({ unit: 'failed' });
  h.startServer();
  d = await h.boot(ENV);
  await h.until(async () => [A, B, C].every((n) => h.hasSession(n))
    && (await h.settledCalls()).filter((c) => [A, B, C].some((n) => c.args === `--resume ${ID[n]}`)).length >= 3,
  ACT_MS, 'A, B and C back on their own conversations');
  await wait(1000);

  const r = h.registry();
  for (const n of [A, B, C]) assert.ok(r[n] && !h.marked(r[n]), `${n} runs again, unmarked: ${JSON.stringify(r[n])}`);
  assert.doesNotMatch(h.allLogs(), new RegExp(`${C}[^\\n]*ended in the tmux server before it stopped`));
});
