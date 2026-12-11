'use strict';

// HOSTILE CHECKS ON THE RETIREMENT OFF THE PUSH PATH (2026-12-11).
//
// deliverPush returns right after its sends and retires each dead token in the
// background, at most one retirement in flight per token (deliverPush.retiring).
// These run the real functions, lifted out of huginn-appd.js, against an
// in-memory push.json and a clients.json whose renames the test holds or fails.
//
// FINDING: the in-flight set is keyed by the token alone, while a retirement is
// per install, and pushtokens.register keys tokens by install id without ever
// refusing one token under a second install id. With one dead token under two
// install ids, the second install's verdict is skipped: its row stays in the
// client state the alert tick's Telegram fallback reads (appOnline) and its token
// stays until a later verdict. Before, both rows were out of that state when
// deliverPush returned, and both tokens left on the same verdict.
// GUARD: a row save that fails keeps the token for its next verdict, which
// retires it once the disk works, without the tick ever waiting; two tokens
// retiring at once, a re-registration and a deliverPush racing them keep the rows
// leaving first, the new token and the live phone.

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

/**
 * `phones` maps install id to token: each is registered, checked in, its row on
 * disk. FCM says each token in `dead` is unregistered and takes the rest.
 * `w.gate` holds each clients.json rename until it resolves, `w.fail` makes each
 * rename throw ENOSPC, `w.onRename` runs as a rename begins. Each push.json save
 * keeps its own text and the clients.json on disk at that moment.
 */
async function world(phones, dead) {
  const w = { pushSaves: [], logs: [], clientsDisk: null, gate: Promise.resolve(), fail: false, onRename: null };
  let written = null;
  const fsp = {
    writeFile: async (file, text) => { written = text; },
    rename: async () => {
      const text = written;
      if (w.onRename) w.onRename();
      await w.gate;
      if (w.fail) throw Object.assign(new Error('no space left on device'), { code: 'ENOSPC' });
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
    clientsLib.noteSeen(store.get(), id, { kind: 'poll', ua: 'test', notify: true }, now);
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
  // push.json saves without `tok` while clients.json on disk still held `id`'s row.
  w.early = (tok, id) => w.pushSaves.filter((x) => !x.push.includes(tok) && x.clients.includes(id));
  w.failed = () => w.logs.filter((l) => /retiring a dead token failed/.test(l));
  return w;
}

test('FINDING: one dead token under two install ids: the second install keeps its row in the state the alert tick\'s fallback reads, and its token', async () => {
  const w = await world({ 'phone-one': 'tok-dead', 'phone-two': 'tok-dead' }, ['tok-dead']);
  assert.equal(pushLib.list(w.pushDisk).length, 2, 'both installs hold the token');
  assert.equal(clientsLib.appOnline(w.state, Date.now()), true, 'both rows count as a route before the alert');
  const r = await w.box.deliverPush({ kind: 'alert', key: 'one' });
  assert.equal(r.sent, 0);
  // What the alert tick reads right after its deliverPush loop (appReached).
  const online = clientsLib.appOnline(w.state, Date.now());
  assert.ok(await w.until(() => inFlight(w) === 0, 4000), 'the retirement reached its verdict');
  const tokensLeft = pushLib.list(w.pushDisk).map((d) => d.installId);
  const rowsLeft = ['phone-one', 'phone-two'].filter((id) => has(w.clientsDisk, id));
  assert.deepEqual({ fallbackSeesARoute: online, tokensLeft, rowsLeft }, { fallbackSeesARoute: false, tokensLeft: [], rowsLeft: [] },
    'when deliverPush returned, a dead install\'s row was still in the state the Telegram fallback reads (the alert '
    + 'is held for a phone that is gone), and its verdict did not retire every install holding the dead token');
  assert.deepEqual(w.failed(), []);
});

test('GUARD: a row save that fails keeps the dead token for its next verdict, which retires it once the disk works; the tick never waits', async () => {
  const w = await world({ 'phone-one': 'tok-one' }, ['tok-one']);
  w.fail = true; // a full disk: every clients.json rename throws
  assert.equal(clientsLib.appOnline(w.state, Date.now()), true);
  const t0 = Date.now();
  // The alert tick's own loop: for (const a of alerts) { const r = await deliverPush(a); ... }
  for (const a of [{ kind: 'alert', key: 'a' }, { kind: 'alert', key: 'b' }]) {
    assert.equal((await w.box.deliverPush(a)).sent, 0);
  }
  assert.ok(Date.now() - t0 < 1000, `the tick waited ${Date.now() - t0} ms on the row save`);
  assert.equal(clientsLib.appOnline(w.state, Date.now()), false, 'the fallback sees the dead phone gone, as before');
  assert.ok(await w.until(() => inFlight(w) === 0, 8000), 'the retirement gives up within its limit');
  assert.ok(has(w.pushDisk, 'tok-one'), 'the failed row save kept the token for the next verdict');
  assert.ok(has(w.clientsDisk, 'phone-one'), 'the row save did fail');
  w.fail = false;
  await w.box.deliverPush({ kind: 'alert', key: 'c' });
  assert.ok(await w.until(() => inFlight(w) === 0 && !has(w.pushDisk, 'tok-one'), 4000), 'the next verdict retires the token');
  assert.ok(!has(w.clientsDisk, 'phone-one'), 'its row is gone from clients.json');
  assert.deepEqual(w.early('tok-one', 'phone-one'), [], 'push.json was saved without the token while clients.json held the row');
  assert.deepEqual(w.failed(), []);
});

test('GUARD: two dead tokens retiring at once, a re-registration during the row save and a deliverPush racing both: rows leave first, the new token and the live phone stay', async () => {
  const w = await world({ 'phone-live': 'tok-live', 'phone-one': 'tok-one', 'phone-two': 'tok-two' }, ['tok-one', 'tok-two']);
  let open;
  w.gate = new Promise((r) => { open = r; });
  const timer = setTimeout(() => open(), 300);
  w.onRename = () => {
    w.onRename = null;
    // POST /v1/push/register lands while the retirements wait on clients.json.
    pushLib.register(w.pushDisk, 'phone-one', 'tok-fresh', Date.now(), { model: 'Pixel 8' });
    w.registered = w.pushSaves.length;
  };
  await Promise.all([w.box.deliverPush({ kind: 'alert', key: 'a' }), w.box.deliverPush({ kind: 'alert', key: 'b' })]);
  assert.ok(await w.until(() => w.registered !== undefined, 1000), 'the registration landed');
  assert.equal(inFlight(w), 2, 'both retirements are out while the next push goes');
  const r = await w.box.deliverPush({ kind: 'alert', key: 'c' });
  assert.equal(r.sent, 2, 'the racing push reaches the live phone and the new token');
  const done = await w.until(() => inFlight(w) === 0 && !has(w.pushDisk, 'tok-two')
    && !has(w.clientsDisk, 'phone-one') && !has(w.clientsDisk, 'phone-two'), 4000);
  clearTimeout(timer);
  assert.ok(done, 'both retirements reached their verdict, after the rows left');
  assert.deepEqual(w.early('tok-two', 'phone-two'), [], 'push.json was saved without tok-two while clients.json held its row');
  assert.deepEqual(w.pushSaves.slice(w.registered).filter((x) => !x.push.includes('tok-fresh')), [],
    'a save after the registration lost the new token');
  const mine = pushLib.list(w.pushDisk).find((d) => d.installId === 'phone-one');
  assert.equal(mine && mine.token, 'tok-fresh', 'the new registration survives the verdict on the old token');
  assert.ok(has(w.pushDisk, 'tok-live') && has(w.clientsDisk, 'phone-live'), 'the live phone keeps its token and its row');
  assert.deepEqual(w.failed(), []);
});
