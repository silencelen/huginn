'use strict';
// The lost-restore harness' calls survive a held daemon loop (2026-12-05).
//
// ⚠ THE GATE. A full-suite run on a busy box lost one PATCH of routes-projects-reopen as
// `fetch failed` after 7.8 s, while the same daemon lived on and answered the rest of the file.
// Reproduced here: the test's next call went out at once on the connection fetch had kept alive;
// the daemon's event loop was then held past its keep-alive (5 s, plus Node's 1 s buffer) by one
// long synchronous callback; when the loop came free its keep-alive timer ran before the read, and
// the socket closed with the request unread (ECONNRESET). The daemon never saw the request. The
// harness now opens a fresh connection for every call: one sent during a hold waits in the
// listener's queue and is read when the loop is free.
//
// SAFETY: see test/lost-restore-harness.js — stand-in `claude` and systemd, scratch HOME / data /
// state / Claude folders, no weekly ccusage. The hold is the harness shim's SIGUSR2 hook, which is
// off unless HUGINN_TEST_HOLD_LOOP_MS is set, and only this file sets it.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness, wait } = require('./lost-restore-harness');

const HOLD_MS = 7500; // past the daemon's keep-alive of 5 s + 1 s
const PFX = `hl${process.pid}`;
let h, d, mark;

before(async () => {
  h = harness('heldloop', `huginn-heldloop-${process.pid}`);
  h.rememberUnit('huginn-tmux.service');
  const X = h.startServer();
  h.units.unit('huginn-tmux.service', 'loaded', 'active', X.pid);
  h.newSession(`${PFX}-keeper`);
  h.meminfo(12);
  mark = path.join(h.tmp, 'hold-begun');
  d = await h.boot({
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_CLAUDE_DIR: path.join(h.tmp, 'claude'),
    HUGINN_TEST_HOLD_LOOP_MS: String(HOLD_MS),
    HUGINN_TEST_HOLD_LOOP_MARK: mark,
  });
});

after(async () => { if (h) await h.cleanup(); });

const projectFile = (id) => path.join(h.dataDir, 'projects', `${id}.json`);

/** An archived project written straight into the store, as routes-projects-reopen seeds one. */
function seedArchived(slug) {
  const id = crypto.randomUUID();
  const t = Math.floor(Date.now() / 1000);
  const rec = {
    id, name: `Held ${slug}`, slug, kind: 'software', status: 'archived', brief: 'a seeded record', cwd: h.tmp,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: null, spawnedAt: t - 900, endedAt: null },
    members: [],
    manifest: {
      tag: crypto.randomBytes(5).toString('hex'), rev: 1, receivedAt: t - 850, type: 'software', scope: '', summary: null,
      sessions: [{ role: 'api', firstPrompt: 'the api part', cwd: null, model: null, effort: null, mode: null }],
      untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: 'the lead session is gone', endedAt: t - 60, createdAt: t - 900, updatedAt: t - 60, rev: 5,
  };
  fs.mkdirSync(path.dirname(projectFile(id)), { recursive: true });
  fs.writeFileSync(projectFile(id), JSON.stringify(rec, null, 2));
  return rec;
}

/** SIGUSR2 to the test's own daemon; resolves once its loop is held. */
async function holdLoop() {
  try { fs.unlinkSync(mark); } catch { /* none yet */ }
  process.kill(d.child.pid, 'SIGUSR2');
  for (let i = 0; i < 300 && !fs.existsSync(mark); i++) await wait(20);
  assert.ok(fs.existsSync(mark), 'the daemon began its hold');
}

for (const inFlight of [1, 4]) {
  test(`${inFlight} call(s) sent while the daemon's loop is held past its keep-alive are answered, not reset`, async () => {
    const rec = seedArchived(`${PFX}${inFlight}`);
    const before = fs.readFileSync(projectFile(rec.id), 'utf8');
    const patch = (body) => d.api(`/v1/projects/${rec.id}`, { method: 'PATCH', body: JSON.stringify(body) });
    const first = await patch({ rev: rec.rev, brief: 'a new brief' }); // the connection fetch would keep alive
    assert.equal(first.status, 409, JSON.stringify(first.body));
    const held = (d.log().match(/loop: held \d+ ms/g) || []).length;
    await holdLoop();
    const t = Date.now();
    const out = await Promise.all(Array.from({ length: inFlight }, (_, i) => patch({ rev: rec.rev, name: `Another name ${i}` })
      .then((r) => `${r.status}`, (e) => `NETWORK ${e.message} ${e.cause ? e.cause.code || e.cause.message : e.code || ''}`)));
    assert.deepEqual(out, Array(inFlight).fill('409'), 'every call sent during the hold is answered');
    assert.ok(Date.now() - t >= HOLD_MS - 1500, 'the calls were answered only after the hold');
    assert.ok((d.log().match(/loop: held \d+ ms/g) || []).length > held, 'the daemon saw its own loop held');
    assert.equal(d.child.exitCode, null, 'the daemon lives');
    assert.equal(fs.readFileSync(projectFile(rec.id), 'utf8'), before, 'the record untouched');
  });
}
