'use strict';
// The notice after a restart of the server (#94) where it does not get out at the
// first try, and where the power goes a second time before it was sent.
//
// SAFETY: test/lost-restore-harness.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { harness } = require('./lost-restore-harness');
const { budget } = require('./load-budget');

const PFX = `rvn${process.pid}`;
const N = (s) => `${PFX}-${s}`;
const MIN = 60_000;
let h, d, relay, told;

/** A conversation whose last turn has no end, or has one, [agoMs] ago. */
function conversation(id, answered, agoMs) {
  const f = h.transcript(id, h.tmp, 10);
  const at = (ms) => new Date(Date.now() - ms).toISOString();
  const say = (content, stop) => ({ type: 'assistant', message: { role: 'assistant', content: [content], stop_reason: stop }, sessionId: id, timestamp: at(agoMs) });
  fs.writeFileSync(f, [
    { type: 'user', message: { role: 'user', content: 'do it' }, sessionId: id, timestamp: at(agoMs + 1000) },
    ...(answered ? [say({ type: 'text', text: 'done' }, 'end_turn'), { type: 'system', subtype: 'turn_duration', durationMs: 1000, sessionId: id, timestamp: at(agoMs) }]
      : [say({ type: 'tool_use', id: 't', name: 'Bash', input: { command: 'make' } }, 'tool_use')]),
  ].map((l) => JSON.stringify(l)).join('\n') + '\n');
}
function seed(rows) {
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(rows.map(([s, answered], i) => {
    const id = crypto.randomUUID();
    conversation(id, answered, 38 * MIN);
    return { name: N(s), createdAt: now - 90_000 + i, claudeSessionId: id, cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 190_000 };
  }));
}
function cut(downMs) {
  h.killServer();
  h.rememberUnit('huginn-tmux.service');
  h.reboot();
  const alive = path.join(h.dataDir, 'alive');
  fs.writeFileSync(alive, ''); const t = new Date(Date.now() - downMs); fs.utimesSync(alive, t, t);
}
const sent = () => { try { return fs.readFileSync(told, 'utf8'); } catch { return ''; } };
const env = (more) => ({ HUGINN_APPD_RESTORE_GAP_MS: '50', HUGINN_APPD_TELEGRAM_SCRIPT: relay, ...more });

before(async () => {
  h = harness('rvnotice', `huginn-rvnotice-${process.pid}`);
  h.meminfo(12);
  relay = path.join(h.tmp, 'relay.sh'); told = path.join(h.tmp, 'told');
  // Refuses while `no-way-out` is there, as with no network yet.
  fs.writeFileSync(relay, `#!/bin/bash\nif [ -f '${h.tmp}/no-way-out' ]; then echo tried >> '${h.tmp}/tried'; exit 1; fi\n{ printf '%s\\n' "$*"; cat; } >> '${told}'\n`, { mode: 0o755 });
});
after(async () => { if (h) await h.cleanup(); });

test('Telegram only, and no way out yet: it is tried again', async () => {
  seed([['tele', true]]);
  fs.writeFileSync(path.join(h.tmp, 'no-way-out'), '');
  cut(37 * MIN);
  d = await h.boot(env());
  await h.until(() => fs.existsSync(path.join(h.tmp, 'tried')), budget(20_000), 'the first try');
  fs.rmSync(path.join(h.tmp, 'no-way-out'));
  await h.until(() => /restarted|sessions are back/i.test(sent()), 75_000, 'the notice, a minute after a first try that failed');
});

test('the power goes again before the notice: what was cut is still named', async () => {
  await d.stop();
  fs.rmSync(told, { force: true });
  seed([['mid', false], ['idle', true]]);
  cut(37 * MIN);
  d = await h.boot(env({ HUGINN_APPD_RESTORE_GAP_MS: '60000' }));
  await h.until(() => new RegExp(`${N('mid')} resumed`).test(h.log()) || new RegExp(`${N('idle')} resumed`).test(h.log()), budget(20_000), 'the first session back');
  const first = h.log().includes(`${N('mid')} resumed`) ? 'mid' : 'idle';
  assert.equal(first, 'mid', 'the one that was cut came back first');
  await d.stop();
  assert.equal(sent(), '', 'and nobody was told yet');
  cut(3 * MIN);
  d = await h.boot(env());
  await h.until(() => sent() !== '', budget(30_000), 'the notice');
  assert.match(sent(), new RegExp(N('mid')), sent());
});
