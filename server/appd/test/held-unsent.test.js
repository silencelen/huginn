'use strict';
// A message that waited, was typed and did not go (the box kept it), or was refused: it stays in the list and says why. Without a
// restart in between it holds nobody back, and it leaves the list by itself once a later Enter has taken it along.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { conversation } = require('../lib/heldsends');
const { rig, wait, bashDialog, BOX } = require('./asks-rig');

const user = (text) => `${JSON.stringify({ type: 'user', message: { content: text } })}\n`;
const queue = (operation, content) => `${JSON.stringify({ type: 'queue-operation', operation, ...(content === undefined ? {} : { content }) })}\n`;

test('one that was left in the box is found again where a later Enter took it along, and in nothing that only sounds like it', async () => {
  const file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'held-told-')), 'c.jsonl');
  const look = async (records, told, sent = []) => {
    fs.writeFileSync(file, records.join(''));
    const c = conversation(file, 0);
    await c.more();
    const found = c.has([...sent.map((text, i) => ({ id: `s${i}`, text, from: 0 })), ...told.map((text, i) => ({ id: `t${i}`, text, from: 0, told: true }))]);
    return told.map((_, i) => found.get(`t${i}`));
  };
  assert.deepEqual(await look([user('go onand the tests')], ['go on'], ['and the tests']), [true], 'as one with the next');
  assert.deepEqual(await look([user('go on'), user('and the tests')], ['go on'], ['and the tests']), [true], 'each by itself');
  assert.deepEqual(await look([queue('enqueue', 'go on\nand the tests')], ['go on'], ['and the tests']), [true], 'into the queue there');
  assert.deepEqual(await look([user('go on')], ['go on'], ['go on']), [true], 'sent again: the box had it, and got its Enter');
  assert.deepEqual(await look([user('onetwothree')], ['one', 'two'], ['three']), [true, true]);
  assert.deepEqual(await look([user('please, do the migration now, and quickly')], ['do the migration now']), [true], 'with words of somebody\'s own around it');
  assert.deepEqual(await look([user('and the tests')], ['go on'], ['and the tests']), [false]);
  assert.deepEqual(await look([user('go on with the tests')], ['go on']), [false], 'a short one is in many a sentence');
  assert.deepEqual(await look([user('do the migration now, and the tests')], ['do the migration now'], ['do the migration now, and the tests']), [false], 'that is another message, whole');
  fs.rmSync(path.dirname(file), { recursive: true });
});

let R;
before(async () => { R = rig('unsent', { HUGINN_APPD_STARTUP_GRACE_MS: '0' }); await R.start(); });
after(() => R.end());
const ask = bashDialog('touch probe.txt');
const typing = async (s) => (await R.api(`/v1/sessions/${s.name}/typing`)).body;
const send = async (s, text) => (await R.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'] })).body;
const answered = (s) => { s.draw(BOX); s.word('idle'); };
const session = async (n) => {
  const transcript = path.join(R.tmp, `${n}.jsonl`);
  fs.writeFileSync(transcript, '');
  return { s: await R.session(ask, { title: 'claude', transcript }), transcript };
};
/** Two that waited, of which the box lets go only with the second one's Enter. */
const pair = async (n) => {
  const { s, transcript } = await session(n);
  s.stuck('second');
  const [a, b] = [await send(s, 'first, do the migration'), await send(s, 'second, write it up')];
  assert.deepEqual([a.delivered, b.delivered], [false, false]);
  answered(s);
  await R.until('the second to go', () => s.typed().length);
  const y = await R.until('the queue to be empty', async () => { const now = await typing(s); return now.queued === 0 && !now.delivering && now; });
  assert.deepEqual([s.typed(), y.lastError, y.blockedBy], [['first, do the migrationsecond, write it up'], null, null]);
  assert.deepEqual(y.held.map((e) => [e.id, e.text, e.unsure]), [[a.sendId, 'first, do the migration', true]]);
  assert.match(y.held[0].why, /typed into the session but not sent/);
  return { s, transcript, a };
};

test('typed and not let go: the next goes all the same; the first is listed with why until the conversation has both, as one', async () => {
  const { s, transcript } = await pair('one');
  fs.appendFileSync(transcript, user('something else'));
  assert.equal((await typing(s)).held.length, 1);
  fs.appendFileSync(transcript, user('first, do the migrationsecond, write it up'));
  assert.deepEqual((await typing(s)).held, []);
  assert.ok(!fs.existsSync(path.join(R.state, '.held', s.name)), 'nor is it kept for a restart');
});

test('and where the conversation has each by itself; a take-back asked for then is told that it went', async () => {
  const { s, transcript, a } = await pair('two');
  fs.appendFileSync(transcript, user('first, do the migration') + user('second, write it up'));
  assert.deepEqual([(await R.post(`/v1/sessions/${s.name}/queued/${a.sendId}/delete`)).body.result, (await typing(s)).held], ['already_delivered', []]);
});

test('sent again, it is not typed again: its Enter is given, and it leaves the list', async () => {
  const { s, transcript } = await session('again');
  s.stuck('never');
  await send(s, 'do the migration, please');
  answered(s);
  const y = await R.until('it to be told', async () => { const now = await typing(s); return now.held.some((e) => e.unsure) && now; });
  assert.deepEqual([y.queued, y.held[0].inBox, s.typed()], [0, true, []]);
  s.stuck(null);
  assert.equal((await send(s, 'do the migration, please')).delivered, true);
  fs.appendFileSync(transcript, user('do the migration, please'));
  assert.deepEqual([s.typed(), (await typing(s)).held], [['do the migration, please'], []]);
});

test('over a restart it is in the list as before, and holds nobody back there either', async () => {
  const { s } = await pair('over');
  const before = (await typing(s)).held;
  s.stuck(null);
  await R.kill();
  await R.start();
  const y = await typing(s);
  assert.deepEqual([y.held, y.lastError], [before, null]);
  assert.equal((await send(s, 'the third')).delivered, true);
  assert.deepEqual(s.typed().slice(1), ['the third']);
  assert.equal((await R.post(`/v1/sessions/${s.name}/queued/${before[0].id}/delete`)).body.text, 'first, do the migration');
  await wait(100);
  assert.deepEqual((await typing(s)).held, []);
});
