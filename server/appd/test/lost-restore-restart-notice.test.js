'use strict';
// One notice when the server has restarted and its sessions are back (#94):
// when it went and came back, how many are back, and which ones were in the
// middle of an answer, since those stand idle now. The run that leaves sessions
// down says that already (lost-restore-reboot-push*.test.js); the two are one.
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

const SOCK = `huginn-lrnotice-${process.pid}`;
const PFX = `lrn${process.pid}`;
const N = (s) => `${PFX}-${s}`;
const MIN = 60_000;
let h, d;

const pushes = () => fs.readFileSync(path.join(h.tmp, 'push-sends.jsonl'), 'utf8').split('\n').filter(Boolean)
  .map((l) => JSON.parse(l).message.data).filter((p) => ['server_restarted', 'sessions_lost'].includes(p.kind))
  .map(({ kind, title, text }) => ({ kind, title, text }));
const until = (fn, what) => h.until(fn, budget(20_000), what);

/** The conversation of a session, its last record as given, [agoMs] ago. */
function conversation(id, last, agoMs) {
  const f = h.transcript(id, h.tmp, 10);
  const at = (ms) => new Date(Date.now() - ms).toISOString();
  const lines = [{ type: 'user', message: { role: 'user', content: 'do it' }, sessionId: id, timestamp: at(agoMs + 1000) }];
  if (last === 'answered') {
    lines.push({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: id, timestamp: at(agoMs) });
    lines.push({ type: 'system', subtype: 'turn_duration', durationMs: 1000, sessionId: id, timestamp: at(agoMs) });
  } else lines.push({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'tool_use', id: 't', name: 'Bash', input: { command: 'make' } }], stop_reason: 'tool_use' }, sessionId: id, timestamp: at(agoMs) });
  fs.writeFileSync(f, lines.map((l) => JSON.stringify(l)).join('\n') + '\n');
}

/** The machine goes [downMs] ago and comes back now. [rows]: `[suffix, how its conversation ends, more]`. */
async function reboot(rows, { downMs = 37 * MIN, env = {} } = {}) {
  if (d) await d.stop();
  h.killServer();
  const now = Math.floor(Date.now() / 1000);
  h.seedRegistry(rows.map(([s, last, more = {}], i) => {
    const id = crypto.randomUUID();
    if (last) conversation(id, last, more.agoMs ?? downMs + 5_000);
    return { name: N(s), createdAt: now - 90_000 + i, claudeSessionId: last ? id : null, cwd: h.tmp, updatedAt: now - 60, serverPid: 4747, serverStart: now - 190_000, ...more.row };
  }));
  h.rememberUnit('huginn-tmux.service');
  h.reboot();
  const alive = path.join(h.dataDir, 'alive');
  if (downMs === null) fs.rmSync(alive, { force: true });
  else { fs.writeFileSync(alive, ''); const t = new Date(Date.now() - downMs); fs.utimesSync(alive, t, t); }
  fs.writeFileSync(path.join(h.tmp, 'push-sends.jsonl'), '');
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: '50', ...env });
}

before(async () => {
  h = harness('lrnotice', SOCK);
  h.meminfo(12);
  d = await h.boot();
  await h.registerPush(d);
});
after(async () => { if (h) await h.cleanup(); });

test('every session back: one notice, with the times and the turns that were cut', async () => {
  const hour = Math.floor(Date.now() / 1000) - 3600;
  await reboot([
    ['idle', 'answered'], ['cut', 'working'],
    // Cut by an earlier restart, and nobody has spoken to it since: no news.
    ['before', 'working', { agoMs: 5 * 3_600_000, row: { restoredAt: hour } }],
    ['new', null],
  ]);
  await until(() => pushes().length, 'the notice');
  await wait(1_000);
  const all = pushes();
  assert.equal(all.length, 1, JSON.stringify(all));
  assert.equal(all[0].kind, 'server_restarted');
  assert.equal(all[0].title, 'The server restarted');
  assert.match(all[0].text, /^It was down from \d{1,2}:\d\d [AP]M( on \d+ \w+)? to \d{1,2}:\d\d [AP]M( on \d+ \w+)?\. All 4 sessions are back; /);
  assert.ok(all[0].text.endsWith(`${N('new')} came back without its conversation (nothing on disk to resume). `
    + `In the middle of an answer when it stopped, waiting for you now: ${N('cut')}.`), all[0].text);
});

test('sessions left down: the one notice there is says all of it', async () => {
  h.meminfo(1);
  await reboot([['kept', 'working']], { env: { HUGINN_APPD_RESTORE_MEM_WAIT_MS: '800' } });
  await until(() => pushes().length, 'the notice');
  h.meminfo(12);
  await wait(1_000);
  const all = pushes();
  assert.equal(all.length, 1, JSON.stringify(all));
  assert.equal(all[0].kind, 'sessions_lost');
  assert.match(all[0].text, new RegExp(`^After the restart, 0 of 1 session is back; 1 is kept and can be brought back: ${N('kept')}\\. The server was down from .*\\.$`));
  assert.ok(!all[0].text.includes('waiting for you'), 'a session that is not back waits for nobody');
});

test('stopped in the middle of the restore: the next start tells it once, with what the first one knew', async () => {
  h.meminfo(1);
  await reboot([['a', 'working'], ['b', 'answered']]);
  await until(() => /waiting before /.test(h.log()), 'the wait for memory');
  await d.stop();
  assert.deepEqual(pushes(), [], 'not before it is over');
  h.meminfo(12);
  d = await h.boot({ HUGINN_APPD_RESTORE_GAP_MS: '50' });
  await until(() => pushes().length, 'the notice');
  await wait(800);
  assert.equal(pushes().length, 1);
  assert.match(pushes()[0].text, new RegExp(`^It was down from .* All 2 sessions are back\\. In the middle .*: ${N('a')}\\.$`));
});

test('nothing to bring back: nothing to say; and a restart of the daemon alone neither', async () => {
  await reboot([]);
  await wait(1_500);
  assert.deepEqual(pushes(), []);
  await d.stop();
  d = await h.boot();
  await wait(1_000);
  assert.deepEqual(pushes(), []);
});

test('the words', () => {
  const day = new Date(2026, 11, 20, 15, 12).getTime();
  const T = (o) => L.restartText({ total: 2, back: ['a', 'b'], from: day, to: day + 37 * MIN, ...o });
  assert.equal(T({}), 'It was down from 3:12 PM to 3:49 PM. All 2 sessions are back.');
  assert.equal(T({ total: 1, back: ['a'] }), 'It was down from 3:12 PM to 3:49 PM. The session a is back.');
  assert.equal(T({ to: day + 20 * 3_600_000 }), 'It was down from 3:12 PM on 20 December to 11:12 AM on 21 December. All 2 sessions are back.');
  assert.equal(T({ to: day + 30_000 }), 'All 2 sessions are back.', 'half a minute is not worth two times');
  for (const odd of [{ from: null }, { to: day - MIN }, { from: NaN }]) assert.equal(T(odd), 'All 2 sessions are back.', 'a clock that was wrong');
  assert.equal(T({ total: 3, live: ['c'] }), 'It was down from 3:12 PM to 3:49 PM. 2 of 3 sessions are back; c was running again already.');
  assert.equal(T({ back: [] }), null, 'nothing was brought back');
  const many = Array.from({ length: 40 }, (_, i) => `s${i}`);
  assert.equal(T({ total: 40, back: many, cut: many }), 'It was down from 3:12 PM to 3:49 PM. All 40 sessions are back. '
    + 'In the middle of an answer when it stopped, waiting for you now: s0, s1, s2, s3, s4, s5, s6, s7 and 32 more.');
});
