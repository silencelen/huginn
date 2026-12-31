'use strict';
// Somebody interrupts a turn (Esc, or Interrupt in an app): Claude Code stands at its prompt, fires no hook event, and the session read as
// working for minutes. What says it is the end of its transcript (lib/turnstop.js).
//
// SAFETY: test/final-review-rig.js: a daemon and a tmux socket of its own, and no Claude Code.

require('./no-owner-contact'); // before any daemon is spawned
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { stoppedIn, stoppedAt } = require('../lib/turnstop');
const { decideAlerts } = require('../lib/alerts');
const { rig, wait, BOX } = require('./final-review-rig');

const T0 = Date.parse('2026-12-30T10:00:00.000Z');
const at = (s) => new Date(T0 + s * 1000).toISOString();
const user = (s, text, more) => ({ type: 'user', timestamp: at(s), message: { role: 'user', content: [{ type: 'text', text }] }, ...more });
const claude = (s, text) => ({ type: 'assistant', timestamp: at(s), message: { role: 'assistant', content: [{ type: 'text', text }] } });
const STOP = '[Request interrupted by user]';
const lines = (...records) => records.map((r) => JSON.stringify(r));

test('the end of a transcript: interrupted, or not', () => {
  const said = [user(0, 'count'), claude(1, 'one two')];
  assert.equal(stoppedIn(lines(...said, user(2, STOP))), T0 + 2000);
  assert.equal(stoppedIn(lines(...said, user(2, '[Request interrupted by user for tool use]'), { type: 'file-history-snapshot' }, { type: 'system', timestamp: at(3) })), T0 + 2000);
  assert.equal(stoppedIn(lines(...said)), null);
  assert.equal(stoppedIn(lines(...said, user(2, STOP), user(3, 'go on'))), null, 'it was asked again');
  assert.equal(stoppedIn(lines(...said, user(2, STOP), claude(3, 'three'))), null);
  assert.equal(stoppedIn(lines(...said, user(2, STOP), user(3, '<command-name>/model</command-name>'), user(3, '<local-command-stdout>Set model</local-command-stdout>'))), T0 + 2000);
  assert.equal(stoppedIn(lines(...said, user(2, STOP, { isSidechain: true }))), null, 'a helper\'s is not the session\'s');
  assert.equal(stoppedIn(lines(...said, user(2, `he wrote ${STOP}`))), null);
  assert.equal(stoppedIn(lines(...said, user(2, STOP), user(3, 'a word from another session', { isMeta: true, origin: { kind: 'peer' } }))), null, 'a message of another session begins a turn');
  assert.equal(stoppedIn(lines(...said, user(2, STOP), user(3, 'a note of Claude Code\'s own', { isMeta: true }))), T0 + 2000);
  assert.equal(stoppedIn([...lines(user(2, STOP)), '{"type":"user","mess']), T0 + 2000, 'a line that is still being written');
  assert.equal(stoppedIn([]), null);
});

test('of a long transcript only its end is read, and a line that is cut there does no harm', async (t) => {
  const dir = fs.mkdtempSync(path.join(require('node:os').tmpdir(), 'turnstop-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 't.jsonl');
  fs.writeFileSync(file, `${lines(claude(0, 'x'.repeat(700_000)), user(2, STOP)).join('\n')}\n`);
  assert.equal(await stoppedAt(file, fs.statSync(file).size), T0 + 2000);
  await assert.rejects(stoppedAt(path.join(dir, 'gone.jsonl'), 10));
});

test('an interrupted run is no run that finished', () => {
  const now = T0; const long = Math.floor(now / 1000) - 3 * 3600;
  const seen = (word, more) => ({ sessions: { oak: word }, sessionsSince: { oak: long }, sessionsAttached: {}, sessionsProject: {}, chats: {}, ...more });
  const kinds = (next) => decideAlerts(seen('running'), next, {}, now, now - 10_000).alerts.map((a) => a.kind);
  assert.deepEqual(kinds(seen('idle')), ['session_finished']);
  assert.deepEqual(kinds(seen('idle', { interrupted: { oak: true } })), []);
});

test('a request that stands, and what a helper left standing, are not hidden by an interruption', { timeout: 120_000 }, async () => {
  const r = rig('cutask', { HUGINN_APPD_TELEGRAM_SCRIPT: '' });
  try {
    const sid = crypto.randomUUID();
    const file = path.join(r.tmp, 'claude', 'projects', '-srv-x', `${sid}.jsonl`);
    const write = (...records) => fs.appendFileSync(file, records.map((x) => `${JSON.stringify({ ...x, timestamp: new Date().toISOString() })}\n`).join(''));
    fs.mkdirSync(path.dirname(file), { recursive: true });
    write(user(0, 'go'), claude(1, 'on it'));
    const s = await r.session(BOX, { state: 'running', title: 'claude', sid, transcript: file });
    const asks = path.join(r.state, '.start', 'session', s.name);
    fs.mkdirSync(asks, { recursive: true });
    const id = `${Date.now()}000000-${process.pid}`;
    // A helper in the background asked to start a session: it goes on waiting when the turn is interrupted.
    fs.writeFileSync(path.join(asks, `${id}.json`), JSON.stringify({ v: 1, id, kind: 'session', pid: process.pid, ts: Date.now(),
      requester: { kind: 'session', id: s.name }, directory: r.tmp, prompt: 'look', name: null }));
    await r.start();
    const row = async () => (await r.api('/v1/sessions')).body.sessions.find((y) => y.name === s.name) || {};
    const said = async () => { const x = await row(); return [x.state, x.interrupted]; };
    assert.deepEqual(await said(), ['attention', undefined]);
    write(user(2, STOP));
    for (let i = 0; i < 7; i++) { await wait(1000); assert.deepEqual(await said(), ['attention', undefined]); }
    fs.rmSync(path.join(asks, `${id}.json`));
    await r.until('it to be at rest, once nothing is asked any more', async () => (await said())[0] === 'idle');
    assert.deepEqual(await said(), ['idle', true]);
  } finally { await r.end(); }
});

test('a session whose turn is interrupted is at rest a moment later, and works again with the next prompt', { timeout: 120_000 }, async () => {
  const r = rig('cut', { HUGINN_APPD_TELEGRAM_SCRIPT: '' });
  try {
    const [sid, other] = [crypto.randomUUID(), crypto.randomUUID()];
    const file = (id) => path.join(r.tmp, 'claude', 'projects', '-srv-x', `${id}.jsonl`);
    const now = (more) => ({ ...more, timestamp: new Date().toISOString() });
    const write = (id, ...records) => fs.appendFileSync(file(id), records.map((x) => `${JSON.stringify(now(x))}\n`).join(''));
    fs.mkdirSync(path.dirname(file(sid)), { recursive: true });
    write(sid, user(0, 'count to 500'), claude(1, 'one two three'));
    write(other, user(0, 'build it'), claude(1, 'It builds.'));
    const s = await r.session(BOX, { state: 'running', title: 'claude', sid, transcript: file(sid) });
    const long = await r.session(BOX, { state: 'running', title: 'claude', sid: other, transcript: file(other) });
    await r.start();
    const word = async (x) => ((await r.api('/v1/sessions')).body.sessions.find((y) => y.name === x.name) || {}).state;
    await wait(5000);
    assert.deepEqual([await word(s), await word(long)], ['running', 'running'], 'a turn in which nothing is written for a while goes on');
    write(sid, user(2, STOP));
    await r.until('it to be at rest', async () => (await word(s)) === 'idle');
    assert.equal(await word(long), 'running');
    const rows = (await r.api('/v1/sessions')).body.sessions;
    assert.deepEqual([s, long].map((x) => rows.find((y) => y.name === x.name).interrupted), [true, undefined]);
    const page = async (x) => { const { state, interrupted } = (await r.api(`/v1/sessions/${x.name}/transcript`)).body; return [state, interrupted]; };
    assert.deepEqual([await page(s), await page(long)], [['idle', true], ['running', undefined]], 'the conversation says the same');
    write(sid, user(3, 'go on'));
    s.word('running');
    assert.equal(await word(s), 'running');
    await wait(5000);
    assert.equal(await word(s), 'running');
  } finally { await r.end(); }
});
