'use strict';

// HOSTILE CHECKS ON THE RETIREMENT KEYED BY INSTALL AND TOKEN (2026-12-11).
//
// deliverPush retires each dead token in the background, at most one retirement
// in flight per install and token (deliverPush.retiring), so one dead token
// registered under two install ids is retired once for each install. These run
// the real functions, lifted out of huginn-appd.js, against an in-memory
// push.json and a clients.json whose renames the test holds, fails or lets land
// one at a time.
//
// FINDING: the two retirements write clients.json separately, and a write
// serializes the state when it starts. A check-in by one of the installs while
// the first row save is out (its app still runs and polls) is carried to disk
// by the second retirement's write. The first retirement then drops its token
// and drops that row again only in memory (retireDeadInstall's backstop flush,
// not awaited), and the second retirement saves push.json without the token
// while clients.json on disk still holds the row. A crash before the next
// clients.json write keeps a row that no verdict can drop.
// GUARD: with no check-in, both rows land before their tokens leave, the two
// saves landing one at a time and the second failing once; a re-registration of
// the token under the first install after its retirement is kept; the live
// phone stays.

const { test } = require('node:test');
const assert = require('node:assert');
const { lift } = require('./lift-appd');
const pushLib = require('../lib/pushtokens');
const clientsLib = require('../lib/clients');
const stateFileLib = require('../lib/statefile');

const has = (obj, s) => !!obj && JSON.stringify(obj).includes(s);
const clone = (o) => JSON.parse(JSON.stringify(o));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const inFlight = (w) => (w.box.deliverPush.retiring ? w.box.deliverPush.retiring.size : 0);
const seen = (state, id) => clientsLib.noteSeen(state, id, { kind: 'poll', ua: 'test', notify: true }, Date.now());

/**
 * `phones` maps install id to token: each is registered, checked in, its row on
 * disk. FCM says each token in `dead` is unregistered and takes the rest. While
 * `w.hold` is set, each clients.json rename waits in `w.renames` until the test
 * calls its release('ok' | 'fail'). Each push.json save keeps its own text and
 * the clients.json on disk at that moment.
 */
async function world(phones, dead) {
  const w = { pushSaves: [], logs: [], clientsDisk: null, hold: false, renames: [] };
  let written = null;
  const fsp = {
    writeFile: async (file, text) => { written = text; },
    rename: async () => {
      const text = written;
      if (w.hold) {
        const how = await new Promise((resolve) => { w.renames.push({ text, release: (h = 'ok') => resolve(h) }); });
        if (how === 'fail') throw Object.assign(new Error('no space left on device'), { code: 'ENOSPC' });
      }
      w.clientsDisk = JSON.parse(text);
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
  w.state = store.get();
  w.box = lift(['flushClients', 'retireDeadInstall', 'retireClientRows', 'deliverPush'], {
    fcm: {
      send: async (token) => {
        await new Promise((r) => setImmediate(r));
        if (dead.includes(token)) return { ok: false, dead: true, status: 404, error: 'UNREGISTERED' };
        return { ok: true };
      },
    },
    loadPushState: () => clone(w.pushDisk),
    savePushState: (s) => {
      w.pushDisk = clone(s);
      w.pushSaves.push({ push: JSON.stringify(s), clients: JSON.stringify(w.clientsDisk) });
    },
    pushLib, clientsLib, clientStore: store, clientState: w.state, log: (...a) => w.logs.push(a.join(' ')),
  }, 'let clientDirty = false;');
  w.until = async (done, ms) => {
    for (const end = Date.now() + ms; !done() && Date.now() < end;) await sleep(10);
    return done();
  };
  w.holds = (id) => !!(w.pushDisk.tokens && w.pushDisk.tokens[id]);
  // push.json saves without `tok` while clients.json on disk still held `id`'s row.
  w.early = (tok, id) => w.pushSaves.filter((x) => !x.push.includes(tok) && x.clients.includes(id));
  // push.json saves without `id`'s token while clients.json on disk still held `id`'s row.
  w.rowLate = (id) => w.pushSaves.filter((x) => !(JSON.parse(x.push).tokens || {})[id] && x.clients.includes(id));
  w.releaseAll = () => { w.hold = false; for (const r of w.renames) r.release('ok'); };
  w.failed = () => w.logs.filter((l) => /retiring a dead token failed/.test(l));
  return w;
}

test('GUARD: one dead token under two install ids, the row saves landing one at a time and the second failing once: each row is on disk before its token leaves, a re-registration after the first drop is kept, the live phone stays', async () => {
  const w = await world({ 'phone-live': 'tok-live', 'phone-one': 'tok-dead', 'phone-two': 'tok-dead' }, ['tok-dead']);
  w.hold = true;
  try {
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [1, 2]);
    assert.equal(inFlight(w), 2, 'one retirement per install');
    assert.ok(await w.until(() => w.renames.length === 1, 2000), 'the first row save is out');
    assert.ok(w.holds('phone-one') && w.holds('phone-two'), 'no token leaves before a row save lands');
    w.renames[0].release('ok');
    assert.ok(await w.until(() => !w.holds('phone-one') && w.renames.length === 2, 2000),
      'phone-one\'s token leaves once its row is on disk, and phone-two\'s row save is out');
    assert.ok(w.holds('phone-two'), 'phone-two keeps the token while its row save is out');
    // phone-one's app registers the same token again, after its retirement.
    pushLib.register(w.pushDisk, 'phone-one', 'tok-dead', Date.now(), { model: 'Pixel 8' });
    w.renames[1].release('fail');
    assert.ok(await w.until(() => w.renames.length === 3, 3000), 'the failed save is tried again inside the wait');
    assert.ok(w.holds('phone-two'), 'a failed row save keeps the token');
    w.renames[2].release('ok');
    assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'both retirements reached their verdict');
  } finally { w.releaseAll(); }
  assert.ok(await w.until(() => !has(w.clientsDisk, 'phone-two'), 2000), 'phone-two\'s row left clients.json');
  assert.deepEqual(Object.keys(w.pushDisk.tokens).sort(), ['phone-live', 'phone-one'],
    'phone-two\'s dead token left; the live phone and the re-registration stayed');
  assert.ok(has(w.clientsDisk, 'phone-live'), 'the live phone keeps its row');
  for (const id of ['phone-one', 'phone-two']) {
    assert.deepEqual(w.rowLate(id), [], `push.json was saved without ${id}'s token while clients.json on disk held its row`);
  }
  assert.deepEqual(w.failed(), []);
});

test('GUARD: one dead token under two install ids, phone-one checking in during the first row save, which the second retirement\'s write carries to disk: phone-one keeps its token and its row for the next verdict, and push.json is never saved without an install\'s token while clients.json on disk holds its row', async () => {
  // This was the FINDING: the first retirement dropped the token, and the row
  // that came back was dropped again only in memory. A retirement that finds
  // its install's row back now keeps both (retireDeadInstall).
  const w = await world({ 'phone-one': 'tok-dead', 'phone-two': 'tok-dead' }, ['tok-dead']);
  w.hold = true;
  try {
    await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.ok(await w.until(() => w.renames.length === 1, 2000), 'phone-one\'s row save is out');
    // phone-one's app still runs: its long poll stamps it as listening again.
    seen(w.state, 'phone-one');
    w.renames[0].release('ok');
    assert.ok(await w.until(() => inFlight(w) === 1 && w.renames.length === 2, 2000),
      'phone-one\'s retirement reached its verdict, and phone-two\'s row save is out');
    assert.ok(has(JSON.parse(w.renames[1].text), 'phone-one'), 'the second write, taken after the check-in, carries phone-one\'s row');
    w.renames[1].release('ok');
    assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'both retirements reached their verdict');
  } finally { w.releaseAll(); }
  for (const id of ['phone-one', 'phone-two']) {
    assert.deepEqual(w.rowLate(id), [], `push.json was saved without ${id}'s token while clients.json on disk held its row`);
  }
  assert.deepEqual(Object.keys(w.pushDisk.tokens), ['phone-one'], 'phone-one keeps its token for the next verdict; phone-two\'s left');
  assert.ok(has(w.state, 'phone-one') && has(w.clientsDisk, 'phone-one') && !has(w.clientsDisk, 'phone-two'),
    'phone-one keeps its row, in memory and on disk; phone-two\'s left clients.json');
  const kept = w.logs.filter((l) => /kept/.test(l));
  assert.equal(kept.length, 1, 'the kept token is logged once');
  assert.match(kept[0], /install phone-one /);
  assert.deepEqual(w.failed(), []);
});

// GUARD (two different dead tokens): phone-one's app checks in during the first
// row save, and the second retirement's write carries its row back to disk. The
// retirement that finds its install's row back in memory keeps the token and the
// row for the next verdict, so push.json is never saved without an install's
// token while clients.json on disk holds that install's row. phone-two goes as
// before, its row on disk first. The next failed send retires phone-one.
test('GUARD: two different dead tokens on two install ids, one phone checking in during the first row save: push.json is never saved without an install\'s token while clients.json on disk holds its row; that phone keeps both for the next verdict, which retires it', async () => {
  const w = await world({ 'phone-one': 'tok-one', 'phone-two': 'tok-two' }, ['tok-one', 'tok-two']);
  w.hold = true;
  try {
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [0, 2]);
    assert.equal(inFlight(w), 2, 'one retirement per install');
    assert.ok(await w.until(() => w.renames.length === 1, 2000), 'phone-one\'s row save is out');
    // phone-one's app still runs: its long poll stamps it as listening again.
    seen(w.state, 'phone-one');
    w.renames[0].release('ok');
    assert.ok(await w.until(() => inFlight(w) === 1 && w.renames.length === 2, 2000),
      'phone-one\'s retirement reached its verdict, and phone-two\'s row save is out');
    assert.ok(has(JSON.parse(w.renames[1].text), 'phone-one'), 'the second write, taken after the check-in, carries phone-one\'s row');
    w.renames[1].release('ok');
    assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'both retirements reached their verdict');
  } finally { w.releaseAll(); }
  for (const id of ['phone-one', 'phone-two']) {
    assert.deepEqual(w.rowLate(id), [], `push.json was saved without ${id}'s token while clients.json on disk held its row`);
  }
  assert.deepEqual(Object.keys(w.pushDisk.tokens), ['phone-one'], 'phone-one keeps its token for the next verdict; phone-two\'s left');
  assert.ok(has(w.clientsDisk, 'phone-one') && !has(w.clientsDisk, 'phone-two'), 'phone-one keeps its row; phone-two\'s left clients.json');
  assert.equal(w.logs.filter((l) => /install phone-one .*kept/.test(l)).length, 1, 'the kept token is logged once');
  // The next failed send retires phone-one, its row on disk first.
  const again = await w.box.deliverPush({ kind: 'alert', key: 'two' });
  assert.deepEqual([again.sent, again.dead], [0, 1]);
  assert.ok(await w.until(() => inFlight(w) === 0 && !w.holds('phone-one'), 4000), 'the next verdict retired phone-one');
  assert.ok(!has(w.clientsDisk, 'phone-one'), 'phone-one\'s row left clients.json');
  assert.deepEqual(w.rowLate('phone-one'), [], 'push.json was saved without phone-one\'s token while clients.json on disk held its row');
  assert.deepEqual(w.failed(), []);
});
