'use strict';

// THE DAILY SWEEP LEAVES A RETIREMENT IN PROGRESS ALONE (2026-12-11).
//
// retireDeadInstall reads a row absent from memory as a row that no clients.json
// write carried to disk since the drop, which holds only while one retirement at
// a time drops an install's row. The daily sweep (pushReconcileTick) leaves an
// install whose retirement is out (deliverPush.retiring) to that retirement, and
// holds the same keys for its own installs while it waits. These run the real
// functions, lifted out of huginn-appd.js, against an in-memory push.json and a
// clients.json whose renames the test can hold (and let land one at a time) or
// fail. Every push.json save and every clients.json rename that lands records
// both files as they are on disk then: a stop at any step leaves one of those
// pairs, and none may hold an install's row without its token.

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
 * disk. A send says each token in `dead.send` is unregistered, the sweep's
 * validate each token in `dead.validate`. While `w.hold` is set each
 * clients.json rename waits in `w.renames` until the test calls its release();
 * while `w.fail` is set each rename fails.
 */
async function world(phones, dead) {
  const w = { pushSaves: 0, disk: [], logs: [], clientsDisk: null, hold: false, fail: false, renames: [] };
  const snap = () => w.disk.push({ push: JSON.stringify(w.pushDisk), clients: JSON.stringify(w.clientsDisk) });
  let written = null;
  const fsp = {
    writeFile: async (file, text) => { written = text; },
    rename: async () => {
      const text = written;
      if (w.hold) await new Promise((resolve) => { w.renames.push({ text, release: resolve }); });
      if (w.fail) throw Object.assign(new Error('no space left on device'), { code: 'ENOSPC' });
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
    loadPushState: () => clone(w.pushDisk),
    savePushState: (s) => { w.pushDisk = clone(s); w.pushSaves += 1; snap(); },
    pushLib, clientsLib, clientStore: store, clientState: w.state, log: (...a) => w.logs.push(a.join(' ')),
  }, 'let clientDirty = false;');
  w.until = async (done, ms = 2000) => {
    for (const end = Date.now() + ms; !done() && Date.now() < end;) await sleep(10);
    return done();
  };
  w.holds = (id) => !!(w.pushDisk.tokens && w.pushDisk.tokens[id]);
  // The disk states (push.json, clients.json) that held `id`'s row without its token.
  w.rowWithoutToken = (id) => w.disk.filter((d) => !(JSON.parse(d.push).tokens || {})[id] && d.clients.includes(id));
  w.releaseAll = () => { w.hold = false; for (const r of w.renames) r.release(); };
  w.failed = () => w.logs.filter((l) => /retiring a dead token failed/.test(l));
  w.lines = (re) => w.logs.filter((l) => re.test(l)).length;
  return w;
}

test('two installs, one with an alert retirement out and one stale: the sweep retires the stale one, row first, and leaves the other to its retirement', async () => {
  const w = await world({ 'phone-one': 'tok-one', 'phone-two': 'tok-two' },
    { send: ['tok-one'], validate: ['tok-one', 'tok-two'] });
  let sweep = null;
  w.hold = true;
  try {
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [1, 1]);
    assert.ok(await w.until(() => w.renames.length === 1), 'the alert retirement\'s row save is out');
    seen(w.state, 'phone-one'); // phone-one's app checks in during the wait
    sweep = w.box.pushReconcileTick();
    assert.ok(await w.until(() => !has(w.state, 'phone-two')), 'the sweep dropped phone-two\'s row in memory');
    assert.ok(has(w.state, 'phone-one'), 'and left phone-one\'s row alone');
    assert.equal(inFlight(w), 2, 'the alert\'s key and the sweep\'s own');
    w.renames[0].release();
    assert.ok(await w.until(() => w.renames.length === 2), 'the sweep\'s row save is out once the alert\'s landed');
    assert.ok(w.holds('phone-two'), 'no token leaves before its row save lands');
    w.renames[1].release();
    assert.deepEqual(await sweep, { checked: 2, dead: 1 });
  } finally { w.releaseAll(); }
  assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'both retirements reached their verdicts');
  assert.ok(!w.holds('phone-two') && !has(w.state, 'phone-two') && !has(w.clientsDisk, 'phone-two'), 'phone-two swept');
  assert.ok(w.holds('phone-one') && has(w.state, 'phone-one'), 'phone-one checked in: its retirement kept the token and the row');
  assert.equal(w.lines(/install phone-two gone/), 1);
  assert.equal(w.lines(/install phone-one gone/), 0);
  assert.equal(w.lines(/install phone-one .*kept/), 1, 'kept, logged once');
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.rowWithoutToken('phone-two'), []);
  assert.deepEqual(w.failed(), []);
});

test('an install the sweep left to a retirement out is looked at again by the next sweep, which retires it, row first', async () => {
  const w = await world({ 'phone-one': 'tok-one' }, { send: ['tok-one'], validate: ['tok-one'] });
  w.hold = true;
  try {
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [0, 1]);
    assert.ok(await w.until(() => w.renames.length === 1), 'the alert retirement\'s row save is out');
    seen(w.state, 'phone-one'); // the app checks in during the wait
    assert.deepEqual(await w.box.pushReconcileTick(), { checked: 1, dead: 0 }, 'this sweep leaves it to the retirement out');
    assert.ok(has(w.state, 'phone-one'), 'the sweep did not drop the row');
    w.renames[0].release();
    assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'the alert\'s retirement reached its verdict');
    assert.ok(w.holds('phone-one') && has(w.state, 'phone-one'), 'checked in: token and row kept for the next verdict');
    // The app stops checking in; the next day's sweep looks again.
    const at = w.renames.length;
    const next = w.box.pushReconcileTick();
    assert.ok(await w.until(() => w.renames.length === at + 1), 'the sweep\'s row save is out');
    assert.equal(inFlight(w), 1, 'the sweep holds the install while it waits');
    assert.ok(w.holds('phone-one'), 'no token leaves before the row save lands');
    w.renames[at].release();
    assert.deepEqual(await next, { checked: 1, dead: 1 });
  } finally { w.releaseAll(); }
  assert.equal(inFlight(w), 0);
  assert.ok(!w.holds('phone-one') && !has(w.state, 'phone-one') && !has(w.clientsDisk, 'phone-one'), 'token and row gone');
  assert.equal(w.lines(/install phone-one gone/), 1);
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.failed(), []);
});

test('the sweep first: an alert verdict on the same install while the sweep\'s row save is out adds nothing, and a check-in during the wait keeps the token and the row, logged once', async () => {
  const w = await world({ 'phone-one': 'tok-one' }, { send: ['tok-one'], validate: ['tok-one'] });
  let sweep = null;
  w.hold = true;
  try {
    sweep = w.box.pushReconcileTick();
    assert.ok(await w.until(() => w.renames.length === 1), 'the sweep\'s row save is out');
    assert.equal(inFlight(w), 1, 'the sweep holds the install');
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [0, 1]);
    await sleep(50);
    assert.equal(inFlight(w), 1, 'the verdict added no retirement');
    seen(w.state, 'phone-one'); // the app checks in during the wait
    w.store.changed(); // its write (the periodic flush) is taken once the sweep's lands
    w.renames[0].release();
    assert.deepEqual(await sweep, { checked: 1, dead: 0 }, 'the row is back: nothing dropped');
    assert.ok(await w.until(() => w.renames.length === 2), 'the check-in\'s write is out');
    w.renames[1].release();
    assert.ok(await w.until(() => has(w.clientsDisk, 'phone-one')), 'the row is on disk again');
  } finally { w.releaseAll(); }
  assert.equal(inFlight(w), 0);
  assert.ok(w.holds('phone-one') && has(w.state, 'phone-one'), 'token and row kept for the next verdict');
  assert.equal(w.lines(/install phone-one .*kept/), 1, 'kept, logged once');
  assert.equal(w.lines(/install phone-one gone/), 0);
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.failed(), []);
});

test('a sweep whose row save keeps failing keeps the token, saves no push.json and lets the install go; once saves land again the next sweep retires it, row first', async () => {
  const w = await world({ 'phone-one': 'tok-one' }, { send: ['tok-one'], validate: ['tok-one'] });
  const saves = w.pushSaves;
  w.fail = true;
  const sweep = w.box.pushReconcileTick();
  assert.ok(await w.until(() => !has(w.state, 'phone-one')), 'the sweep dropped the row in memory; its save fails');
  const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
  assert.deepEqual([r.sent, r.dead], [0, 1]);
  assert.equal(inFlight(w), 1, 'the verdict added no retirement while the sweep waits');
  assert.deepEqual(await sweep, { checked: 1, dead: 0 }, 'the save never landed: nothing dropped');
  assert.ok(w.holds('phone-one') && w.pushSaves === saves, 'the token stays and push.json is not saved');
  assert.equal(inFlight(w), 0, 'the install is let go');
  w.fail = false;
  w.store.changed();
  assert.equal(await w.store.flush(), true, 'saves land again');
  assert.deepEqual(await w.box.pushReconcileTick(), { checked: 1, dead: 1 }, 'the next sweep retires it');
  assert.ok(!w.holds('phone-one') && !has(w.clientsDisk, 'phone-one'), 'token and row gone');
  assert.deepEqual(w.rowWithoutToken('phone-one'), []);
  assert.deepEqual(w.failed(), []);
});
