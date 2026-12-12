'use strict';

// HOSTILE CHECKS ON A RETIREMENT THAT KEEPS ITS TOKEN (2026-12-11).
//
// retireDeadInstall keeps the token and the row when the install's row is back
// in memory after the row save landed (the app checked in during the wait), and
// drops the token otherwise, reading a row absent from memory as a row that no
// clients.json write carried to disk since the check-in. These run the real
// functions, lifted out of huginn-appd.js, against an in-memory push.json and a
// clients.json whose renames the test holds and lets land one at a time.
//
// FINDING: a row leaves memory only by retireClientRows, and the daily sweep
// (pushReconcileTick) is not held back by deliverPush.retiring. When an earlier
// clients.json write is out at the alert's row drop, the retirement's own save
// is the NEXT write, taken when the earlier one lands, so a check-in in between
// rides it to disk. The sweep, retiring the same install meanwhile, drops that
// row in memory again before the retirement looks: the retirement finds no row,
// drops the token and saves push.json while clients.json on disk holds the row
// until the sweep's own save lands (a stop, or saves that keep failing, before
// then keeps a row with no token).
// GUARD: a phone that checks in during every retirement keeps its token and row
// at the same cost for each alert; the first alert after it stops checking in
// retires both, the row first.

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
 * disk. FCM (send and the sweep's validate) says each token in `dead` is
 * unregistered. While `w.hold` is set, each clients.json rename waits in
 * `w.renames` until the test calls its release(). Each push.json save keeps its
 * own text and the clients.json on disk at that moment.
 */
async function world(phones, dead) {
  const w = { pushSaves: [], logs: [], clientsDisk: null, hold: false, renames: [], sends: 0 };
  let written = null;
  const fsp = {
    writeFile: async (file, text) => { written = text; },
    rename: async () => {
      const text = written;
      if (w.hold) await new Promise((resolve) => { w.renames.push({ text, release: resolve }); });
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
  w.store = store;
  w.state = store.get();
  w.box = lift(['flushClients', 'retireDeadInstall', 'retireClientRows', 'deliverPush', 'pushReconcileTick'], {
    fcm: {
      send: async (token) => { w.sends += 1; await tick(); return verdict(dead, token); },
      validate: async (token) => { await tick(); return verdict(dead, token); },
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
  // push.json saves without `id`'s token while clients.json on disk still held `id`'s row.
  w.rowLate = (id) => w.pushSaves.filter((x) => !(JSON.parse(x.push).tokens || {})[id] && x.clients.includes(id));
  w.releaseAll = () => { w.hold = false; for (const r of w.renames) r.release(); };
  w.failed = () => w.logs.filter((l) => /retiring a dead token failed/.test(l));
  return w;
}

test('FINDING: a check-in while an earlier clients.json write is out rides the alert retirement\'s row save to disk, and the daily sweep drops that row in memory before the retirement looks: push.json is saved without the token while clients.json on disk holds the row', async () => {
  const w = await world({ 'phone-one': 'tok-dead' }, ['tok-dead']);
  let sweep = null;
  w.hold = true;
  try {
    w.store.changed(); // an ordinary write (the 60 s flush, another app's check-in) is out
    assert.ok(await w.until(() => w.renames.length === 1, 2000), 'the earlier write is out');
    const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
    assert.deepEqual([r.sent, r.dead], [0, 1]);
    assert.ok(await w.until(() => !has(w.state, 'phone-one'), 2000), 'the retirement dropped the row in memory');
    seen(w.state, 'phone-one'); // the app still runs and checks in
    w.renames[0].release();
    assert.ok(await w.until(() => w.renames.length === 2, 2000), 'the retirement\'s row save is out');
    assert.ok(has(JSON.parse(w.renames[1].text), 'phone-one'), 'taken after the check-in, it carries the row');
    let swept = false;
    sweep = w.box.pushReconcileTick().then((x) => { swept = true; return x; });
    // Before the fix the sweep dropped the row in memory and its save waited;
    // since then it leaves an install with a retirement out to that retirement.
    assert.ok(await w.until(() => swept || !has(w.state, 'phone-one'), 2000),
      'the sweep dropped the row in memory (its save waits) or left the install to the retirement out');
    w.renames[1].release();
    assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'the alert\'s retirement reached its verdict');
  } finally { w.releaseAll(); }
  await sweep;
  assert.deepEqual(w.failed(), []);
  assert.deepEqual(w.rowLate('phone-one'), [],
    'push.json was saved without phone-one\'s token while clients.json on disk held its row (a stop before the sweep\'s save lands keeps it)');
});

test('GUARD: a phone that checks in during every retirement keeps its token and row at the same cost per alert; the first alert after it stops checking in retires both, the row first', async (t) => {
  const w = await world({ 'phone-one': 'tok-dead' }, ['tok-dead']);
  const cost = [];
  const count = () => [w.sends, w.renames.length, w.pushSaves.length, w.logs.length];
  w.hold = true;
  try {
    for (let i = 0; i < 4; i++) {
      const before = count();
      const r = await w.box.deliverPush({ kind: 'alert', key: `k${i}` });
      assert.deepEqual([r.sent, r.dead], [0, 1]);
      assert.ok(await w.until(() => w.renames.length === before[1] + 1, 2000), 'the row save is out');
      seen(w.state, 'phone-one'); // the app checks in during the wait
      w.renames[before[1]].release();
      assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'the retirement reached its verdict');
      await sleep(100); // anything this alert still writes lands in its own count
      cost.push(count().map((n, k) => n - before[k]));
      assert.ok(w.holds('phone-one') && has(w.state, 'phone-one'), `alert ${i}: the token and the row are kept`);
    }
    t.diagnostic(`per alert [sends, clients.json writes, push.json saves, log lines]: ${JSON.stringify(cost)}`);
    for (const c of cost) assert.deepEqual(c, cost[0], 'the cost of an alert does not grow');
    assert.deepEqual(cost[0].slice(0, 3), [1, 1, 1], 'one send, one clients.json write, one push.json save per alert');
    assert.ok(cost[0][3] <= 3, `a few log lines per alert, not more: ${cost[0][3]}`);
    assert.equal(w.logs.filter((l) => /install phone-one .*kept/.test(l)).length, 4, 'the kept token is logged once per alert');
    // The app stops checking in: the next alert retires the row, then the token.
    const at = w.renames.length;
    await w.box.deliverPush({ kind: 'alert', key: 'last' });
    assert.ok(await w.until(() => w.renames.length === at + 1, 2000), 'the row save is out');
    assert.ok(w.holds('phone-one'), 'no token leaves before the row save lands');
    w.renames[at].release();
    assert.ok(await w.until(() => inFlight(w) === 0 && !w.holds('phone-one'), 4000), 'the token left once the row was on disk');
  } finally { w.releaseAll(); }
  assert.ok(!has(w.state, 'phone-one') && !has(w.clientsDisk, 'phone-one'), 'the row left memory and clients.json');
  assert.deepEqual(w.rowLate('phone-one'), []);
  assert.deepEqual(w.failed(), []);
});
