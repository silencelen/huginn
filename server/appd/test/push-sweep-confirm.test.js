'use strict';

// A HOSTILE CHECK OF THE SWEEP'S HOLD (2026-12-11).
//
// The daily sweep (pushReconcileTick) leaves an install whose retirement is out
// (deliverPush.retiring) to that retirement, and holds the same keys for its own
// installs while its row save is out, released in a `finally`. These attack the
// hold: a row save that never answers must hold no alert back, to any phone, and
// must not keep an install for good; a throw inside the hold must let its
// installs go; a new token and a check-in during the hold are kept. They run the
// real functions, lifted out of huginn-appd.js, against an in-memory push.json
// and a clients.json whose renames the test can hold. Every push.json save and
// every clients.json rename that lands records both files as they are on disk
// then: none may hold an install's row without its token.

const { test } = require('node:test');
const assert = require('node:assert');
const { lift } = require('./lift-appd');
const pushLib = require('../lib/pushtokens');
const clientsLib = require('../lib/clients');
const stateFileLib = require('../lib/statefile');

const has = (obj, s) => !!obj && JSON.stringify(obj).includes(s);
const clone = (o) => JSON.parse(JSON.stringify(o));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const tick = () => new Promise((r) => setImmediate(r));
const inFlight = (w) => (w.box.deliverPush.retiring ? w.box.deliverPush.retiring.size : 0);
const seen = (state, id) => clientsLib.noteSeen(state, id, { kind: 'poll', ua: 'test', notify: true }, Date.now());
const verdict = (dead, token) => (dead.includes(token)
  ? { ok: false, dead: true, status: 404, error: 'UNREGISTERED' } : { ok: true });

/**
 * `phones` maps install id to token: each is registered, checked in, its row on
 * disk. A send says each token in `dead.send` is unregistered (read at the send,
 * so a test may change it), the sweep's validate each token in `dead.validate`.
 * While `w.hold` is set each clients.json rename waits in `w.renames` until the
 * test calls its release(). `w.onLoad`, when set, runs at every push.json read
 * and may throw.
 */
async function world(phones, dead) {
  const w = { pushSaves: 0, disk: [], logs: [], clientsDisk: null, hold: false, renames: [], onLoad: null };
  const snap = () => w.disk.push({ push: JSON.stringify(w.pushDisk), clients: JSON.stringify(w.clientsDisk) });
  let written = null;
  const fsp = {
    writeFile: async (file, text) => { written = text; },
    rename: async () => {
      const text = written;
      if (w.hold) await new Promise((resolve) => { w.renames.push({ text, release: resolve }); });
      w.clientsDisk = JSON.parse(text);
      snap();
    },
  };
  const store = stateFileLib.open({
    file: 'clients.json', fallback: () => clientsLib.emptyState(), fsp, label: 'clients',
    readFileSync: () => { throw Object.assign(new Error('absent'), { code: 'ENOENT' }); },
  });
  const now = Date.now();
  w.pushDisk = pushLib.emptyState();
  for (const [id, tok] of Object.entries(phones)) {
    pushLib.register(w.pushDisk, id, tok, now, { model: 'Pixel 8' });
    seen(store.get(), id);
  }
  store.changed();
  assert.equal(await store.flush(), true);
  w.store = store;
  w.state = store.get();
  w.box = lift(['flushClients', 'retireDeadInstall', 'retireClientRows', 'deliverPush', 'pushReconcileTick'], {
    fcm: {
      send: async (token) => { await tick(); return verdict(dead.send, token); },
      validate: async (token) => { await tick(); return verdict(dead.validate, token); },
    },
    loadPushState: () => { if (w.onLoad) w.onLoad(); return clone(w.pushDisk); },
    savePushState: (s) => { w.pushDisk = clone(s); w.pushSaves += 1; snap(); },
    pushLib, clientsLib, clientStore: store, clientState: w.state, log: (...a) => w.logs.push(a.join(' ')),
  }, 'let clientDirty = false;');
  // POST /v1/push/register: a fresh read, the new token, push.json saved.
  w.register = (id, tok) => {
    const s = clone(w.pushDisk);
    pushLib.register(s, id, tok, Date.now(), { model: 'Pixel 8' });
    w.pushDisk = s;
    snap();
  };
  w.until = async (done, ms = 2000) => {
    for (const end = Date.now() + ms; !done() && Date.now() < end;) await sleep(10);
    return done();
  };
  w.holds = (id) => !!(w.pushDisk.tokens && w.pushDisk.tokens[id]);
  // The disk states (push.json, clients.json) that held `id`'s row without its token.
  w.rowWithoutToken = (id) => w.disk.filter((d) => !(JSON.parse(d.push).tokens || {})[id] && d.clients.includes(id));
  w.releaseAll = () => { w.hold = false; for (const r of w.renames) r.release(); };
  w.failed = () => w.logs.filter((l) => /retiring a dead token failed|reconcile failed/.test(l));
  w.lines = (re) => w.logs.filter((l) => re.test(l)).length;
  return w;
}

test('GUARD: a sweep whose row save never answers holds no alert back, to its own install\'s phone or another, lets the install go at its ceiling with the token kept, and the next dead verdict retires it, row first', async () => {
  const dead = { send: [], validate: ['tok-one'] };
  const w = await world({ 'phone-one': 'tok-one', 'phone-two': 'tok-two' }, dead);
  let swept = null;
  w.hold = true;
  try {
    w.box.pushReconcileTick().then((x) => { swept = x; });
    assert.ok(await w.until(() => w.renames.length === 1), 'the sweep\'s row save is out, and stays stuck');
    assert.ok(!has(w.state, 'phone-one') && has(w.state, 'phone-two'), 'the sweep dropped phone-one\'s row in memory');
    assert.equal(inFlight(w), 1, 'the sweep holds phone-one');
    // FCM still takes a send to phone-one: each alert reaches both phones at once.
    for (const key of ['a', 'b']) {
      const at = Date.now();
      const r = await w.box.deliverPush({ kind: 'alert', key });
      const took = Date.now() - at;
      assert.deepEqual([r.sent, r.dead, r.failed], [2, 0, 0], `alert ${key} reached both phones`);
      assert.ok(took < 1000, `alert ${key} was not held by the stuck save (${took} ms)`);
    }
    // phone-one's app is uninstalled now: a dead verdict while the sweep holds it adds nothing.
    dead.send.push('tok-one');
    const r = await w.box.deliverPush({ kind: 'alert', key: 'c' });
    assert.deepEqual([r.sent, r.dead], [1, 1], 'phone-two still reached at once');
    assert.equal(inFlight(w), 1, 'no second retirement of phone-one');
    assert.ok(await w.until(() => swept !== null, 12000), 'the sweep answered at its ceiling');
    assert.deepEqual(swept, { checked: 2, dead: 0 }, 'its save never landed: nothing dropped');
    assert.equal(inFlight(w), 0, 'the sweep let phone-one go');
    assert.ok(w.holds('phone-one') && w.holds('phone-two'), 'no token left');
    assert.equal(w.renames.length, 1, 'the row save is still stuck');
    const r2 = await w.box.deliverPush({ kind: 'alert', key: 'd' });
    assert.deepEqual([r2.sent, r2.dead], [1, 1]);
    assert.equal(inFlight(w), 1, 'the next dead verdict started phone-one\'s retirement');
    assert.ok(w.holds('phone-one'), 'no token leaves before its row save lands');
    w.renames[0].release();
    assert.ok(await w.until(() => inFlight(w) === 0, 6000), 'the retirement reached its verdict');
  } finally { w.releaseAll(); }
  assert.ok(!w.holds('phone-one') && !has(w.state, 'phone-one') && !has(w.clientsDisk, 'phone-one'), 'phone-one retired');
  assert.ok(w.holds('phone-two') && has(w.state, 'phone-two') && has(w.clientsDisk, 'phone-two'), 'phone-two untouched');
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.rowWithoutToken('phone-two'), []);
  assert.deepEqual(w.failed(), []);
});

test('GUARD: a throw inside the sweep\'s hold releases every key it took: the next alert\'s dead verdict retires one install and the next sweep the other, rows first', async () => {
  const dead = { send: ['tok-one'], validate: ['tok-one', 'tok-two'] };
  const w = await world({ 'phone-one': 'tok-one', 'phone-two': 'tok-two' }, dead);
  // Any throw once the row save has landed and before the tokens leave: here
  // the fresh push.json read.
  w.onLoad = () => { if (!has(w.clientsDisk, 'phone-one')) throw new Error('EIO: i/o error'); };
  await assert.rejects(w.box.pushReconcileTick(), /EIO/, 'the sweep threw inside its hold');
  w.onLoad = null;
  assert.equal(inFlight(w), 0, 'the throw released both keys');
  assert.ok(w.holds('phone-one') && w.holds('phone-two'), 'no token left with the throw');
  assert.ok(!has(w.clientsDisk, 'phone-one') && !has(w.clientsDisk, 'phone-two'), 'the rows had left first');
  const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
  assert.deepEqual([r.sent, r.dead], [1, 1], 'phone-two still reached');
  assert.ok(await w.until(() => inFlight(w) === 0 && !w.holds('phone-one'), 4000),
    'the alert\'s dead verdict was not ignored: phone-one retired');
  assert.deepEqual(await w.box.pushReconcileTick(), { checked: 1, dead: 1 }, 'the next sweep did not skip phone-two');
  assert.equal(inFlight(w), 0);
  assert.ok(!w.holds('phone-two') && !has(w.state, 'phone-two') && !has(w.clientsDisk, 'phone-two'), 'phone-two retired');
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.rowWithoutToken('phone-two'), []);
  assert.deepEqual(w.failed(), []);
});

test('GUARD: a new token registered and a check-in during the sweep\'s hold are kept, and the push.json the sweep saves for its other install carries the new token', async () => {
  const dead = { send: ['tok-two'], validate: ['tok-one', 'tok-two'] };
  const w = await world({ 'phone-one': 'tok-one', 'phone-two': 'tok-two' }, dead);
  let sweep = null;
  w.hold = true;
  try {
    sweep = w.box.pushReconcileTick();
    assert.ok(await w.until(() => w.renames.length === 1), 'the sweep\'s row save is out');
    assert.ok(!has(w.state, 'phone-one') && !has(w.state, 'phone-two'), 'both rows dropped in memory');
    assert.equal(inFlight(w), 2, 'the sweep holds both installs');
    // phone-one's app comes back with a new token: it registers it and checks in.
    w.register('phone-one', 'tok-new');
    seen(w.state, 'phone-one');
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [1, 1], 'the new token takes the alert');
    assert.equal(inFlight(w), 2, 'phone-two\'s verdict added no retirement');
    w.renames[0].release();
    assert.deepEqual(await sweep, { checked: 2, dead: 1 }, 'phone-two retired, phone-one left alone');
    assert.equal(w.pushDisk.tokens['phone-one'].token, 'tok-new', 'the sweep\'s push.json save carries the new token');
    w.store.changed(); // the periodic flush carries the check-in
    assert.ok(await w.until(() => w.renames.length === 2), 'the check-in\'s write is out');
    w.renames[1].release();
    assert.ok(await w.until(() => has(w.clientsDisk, 'phone-one')), 'the row is on disk again');
  } finally { w.releaseAll(); }
  assert.equal(inFlight(w), 0);
  assert.ok(has(w.state, 'phone-one') && w.pushDisk.tokens['phone-one'].token === 'tok-new', 'new token and row kept');
  assert.ok(!w.holds('phone-two') && !has(w.state, 'phone-two') && !has(w.clientsDisk, 'phone-two'), 'phone-two retired');
  assert.equal(w.lines(/install phone-one gone/), 0);
  assert.equal(w.lines(/install phone-two gone/), 1);
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.rowWithoutToken('phone-two'), []);
  assert.deepEqual(w.failed(), []);
});
