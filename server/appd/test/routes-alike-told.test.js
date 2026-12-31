'use strict';
// Two that ask for the very same, one behind the other: what the notices on a phone say of them, and whether an answer from there counts (lib/alike.js).
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { rig, wait } = require('./asks-rig');
const { alikeRig, rows, YES, command } = require('./alike-rig');
const { CLOSED_MS } = require('../lib/alike');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'alike-told-'));
const PUSHED = path.join(tmp, 'pushed');
let R;
const { atWork, comes, next, answer, handBack, stateOf } = alikeRig(() => R);
before(async () => {
  fs.writeFileSync(PUSHED, '');
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  fs.writeFileSync(path.join(tmp, 'key.json'), JSON.stringify({ type: 'service_account', project_id: 'huginn-test', client_email: 'user@example.com',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }), token_uri: 'https://oauth2.googleapis.com/token' }), { mode: 0o600 });
  R = rig('alike-told', { HUGINN_FCM_KEY: path.join(tmp, 'key.json'), PUSHED, NODE_OPTIONS: `--require ${path.join(__dirname, 'fixtures', 'fcm-stand-in.js')}`, HUGINN_APPD_TELEGRAM_SCRIPT: '' });
  await R.start();
  assert.equal((await R.post('/v1/push/register', { installId: 'plum', token: 'of-a-phone' })).status, 200);
  assert.equal((await R.post('/v1/alerts', { enabled: true })).status, 200);
});
after(async () => { await R.end(); fs.rmSync(tmp, { recursive: true, force: true }); });

/** The notices of a session's questions so far. `fingerprint`: which question their buttons answer. */
const notices = (s) => fs.readFileSync(PUSHED, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)).filter((p) => p.subject === s.name && p.kind === 'session_attention');

test('nobody is told of the next one before it is known to be that, and then the notice has its name', async () => {
  const [one, other] = [{ rows, options: YES }, { rows: rows.map((l) => l.replace(command, 'mkdir pears')), options: YES }];
  await Promise.all([
    // Whoever sits there answers the first two as they come, and leaves: one that looks different, and one that looks like the last.
    ['two in a row', [other, one, one]],
    // The first of two is answered before anybody was told of it.
    ['told of none yet', [one, one]],
    // The session is given another name right behind the answer.
    ['another name', [one, one]],
  ].map(async ([way, asks], k) => {
    const s = await R.session([], { state: 'running', name: `told-${k}`, asks });
    await atWork(s);
    let there = await comes(s);
    const asked = asks.map((d) => handBack(s, 'Bash', { command: d === one ? command : 'mkdir pears' }, 5_000));
    if (way !== 'told of none yet') { s.word('attention'); await R.until(`${way}: the first notice`, () => notices(s).length); }
    assert.equal((await answer(s, there.fingerprint, 1))[0], 200, way);
    if (asks.length > 2) { there = await next(s, there.fingerprint); assert.equal((await answer(s, there.fingerprint, 1))[0], 200, way); }
    if (way === 'told of none yet') s.word('attention');
    if (way === 'another name') { assert.equal((await R.post(`/v1/sessions/${s.name}/rename`, { name: `${s.name}-new` })).status, 200); s.name = `${s.name}-new`; }
    // One may have gone out for the one before it, up to the very moment of its answer.
    const itsOwn = () => notices(s).filter((p) => p.text.includes(command) && p.fingerprint !== there.fingerprint);
    const [notice] = await R.until(`${way}: the notice of the last one, with its own name`, () => itsOwn().length && itsOwn(), 40_000);
    assert.deepEqual(await answer(s, notice.fingerprint, 3), [200, null], `${way}: its answers count`);
    assert.deepEqual(s.typed().map(([, label]) => label), [...asks.slice(1).map(() => 'Yes'), 'No']);
    for (const r of asked) r.ends();
    await wait(CLOSED_MS);
    assert.equal(itsOwn().length, 1, `${way}: once`);
  }));
});

test('an answer to the session\'s own question is none to a helper that waits behind it with the very same command', async () => {
  // Its own hook is gone, as after an hour: the helper's request is the only one there that asks for that.
  const own = rows.filter((l) => l.trim() !== 'agent').map((l) => l.replace(/ · from the .*$/, ''));
  assert.deepEqual([own.some((l) => /agent|general/.test(l)), own[1]], [false, ' Bash command'], own.join('\n'));
  const s = await R.session([], { state: 'running', asks: [{ rows: own, options: ['Yes', 'No'] }, { rows, options: ['Yes', 'No'] }] });
  await atWork(s);
  const its = handBack(s, 'Bash', { command }, 5_000);
  s.word('attention');
  await R.until('a notice', () => notices(s).length);
  assert.deepEqual(await answer(s, (await comes(s)).fingerprint, 1), [200, null]);
  const words = new Set();
  for (const end = Date.now() + 2 * CLOSED_MS; Date.now() < end; await wait(200)) words.add((await stateOf(s)).state);
  assert.deepEqual([...words], ['attention'], 'the helper\'s question stands there now');
  assert.deepEqual(await answer(s, (await comes(s)).fingerprint, 2), [200, null]);
  assert.deepEqual(s.typed(), [[0, 'Yes'], [1, 'No']]);
  await R.until('it is at work again', async () => (await stateOf(s)).state === 'running');
  its.ends();
});
