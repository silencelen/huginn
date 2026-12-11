'use strict';

// HOSTILE CHECKS ON THE PUSH RETIRE ORDER (2026-12-11).
//
// A dead push token now leaves push.json only after clients.json is on disk
// without the phone's row: retireClientRows, which the daily sweep awaits for up
// to 5 s. deliverPush does not wait for it: it returns right after its sends and
// retires each dead token in the background, off its caller's path. These checks
// run the real functions, lifted out of huginn-appd.js, against an in-memory
// push.json and a clients.json whose rename the test holds, so the order shows
// without a daemon and on any box.
//
// FINDING: the alert tick pushes its alerts one after another and awaits each
// deliverPush. With a dead token registered and a clients.json save that does
// not land (a disk that hangs, a full one), every deliverPush now waits the full
// 5 s before it returns, and the token stays, so each later alert of the tick
// reaches the live phones 5 s later than the one before it, on every tick.
// GUARD: the order itself under two alerts at once, and a phone that registers a
// new token while the row save is out.

const { test } = require('node:test');
const assert = require('node:assert');
const { lift } = require('./lift-appd');
const pushLib = require('../lib/pushtokens');
const clientsLib = require('../lib/clients');
const stateFileLib = require('../lib/statefile');

const LIVE = 'live-install';
const DEAD = 'dead-install';
const LIVE_TOK = 'live-token';
const DEAD_TOK = 'dead-token';

const has = (obj, s) => !!obj && JSON.stringify(obj).includes(s);
const clone = (o) => JSON.parse(JSON.stringify(o));

/**
 * Two phones, both registered, both checked in, both rows on disk. FCM says
 * DEAD_TOK is unregistered and takes every other token. `w.gate` holds each
 * clients.json rename until it resolves; `w.onRename` runs as a rename begins.
 */
async function world() {
  const w = { liveSends: [], pushSaves: [], clientsDisk: null, gate: Promise.resolve(), onRename: null };
  let written = null;
  const fsp = {
    writeFile: async (file, text) => { written = text; },
    rename: async () => {
      const text = written;
      if (w.onRename) w.onRename();
      await w.gate;
      w.clientsDisk = JSON.parse(text);
    },
  };
  const store = stateFileLib.open({
    file: 'clients.json', fallback: () => clientsLib.emptyState(), fsp, label: 'clients',
    readFileSync: () => { throw Object.assign(new Error('absent'), { code: 'ENOENT' }); },
  });
  const now = Date.now();
  w.pushDisk = pushLib.emptyState();
  pushLib.register(w.pushDisk, LIVE, LIVE_TOK, now, { model: 'Pixel 9' });
  pushLib.register(w.pushDisk, DEAD, DEAD_TOK, now, { model: 'Pixel 8' });
  for (const id of [LIVE, DEAD]) clientsLib.noteSeen(store.get(), id, { kind: 'poll', ua: 'test', notify: true }, now);
  store.changed();
  assert.equal(await store.flush(), true);
  assert.ok(has(w.clientsDisk, LIVE) && has(w.clientsDisk, DEAD), 'both rows start on disk');
  w.box = lift(['flushClients', 'retireDeadInstall', 'retireClientRows', 'deliverPush'], {
    fcm: {
      send: async (token) => {
        await new Promise((r) => setImmediate(r));
        if (token === DEAD_TOK) return { ok: false, dead: true, status: 404, error: 'UNREGISTERED' };
        w.liveSends.push(Date.now());
        return { ok: true };
      },
    },
    loadPushState: () => clone(w.pushDisk),
    savePushState: (s) => {
      w.pushDisk = clone(s);
      w.pushSaves.push({ token: has(s, DEAD_TOK), row: has(w.clientsDisk, DEAD) });
    },
    pushLib, clientsLib, clientStore: store, clientState: store.get(), log: () => {},
  }, 'let clientDirty = false;');
  return w;
}

test('FINDING: a dead token and a clients.json save that does not land hold the next alert of a tick 5 s from a live phone', async () => {
  const w = await world();
  w.gate = new Promise(() => {}); // a disk that hangs: this rename never returns
  // The alert tick's own loop: for (const a of alerts) { const r = await deliverPush(a); ... }
  for (const a of [{ kind: 'alert', key: 'one' }, { kind: 'alert', key: 'two' }]) await w.box.deliverPush(a);
  assert.equal(w.liveSends.length, 2);
  const gap = w.liveSends[1] - w.liveSends[0];
  assert.ok(gap < 1000, `the second alert reached the live phone ${gap} ms after the first: `
    + 'deliverPush waited for the dead phone\'s row save before it returned');
  assert.ok(has(w.pushDisk, LIVE_TOK), 'the live phone keeps its token');
});

test('GUARD: two alerts at once: the dead token leaves push.json only once clients.json lacks its row, the live phone keeps both', async () => {
  const w = await world();
  let open;
  w.gate = new Promise((r) => { open = r; });
  const timer = setTimeout(() => open(), 300);
  await Promise.all([w.box.deliverPush({ kind: 'alert', key: 'a' }), w.box.deliverPush({ kind: 'alert', key: 'b' })]);
  // deliverPush returns right after its sends (the FINDING): the retirement runs
  // off its path, so wait for the retirement itself, with a time limit, and fail
  // when the limit ended the wait: a retirement that throws or never finishes.
  const retired = () => !has(w.pushDisk, DEAD_TOK) && !has(w.clientsDisk, DEAD);
  for (const end = Date.now() + 4000; !retired() && Date.now() < end;) {
    await new Promise((r) => setTimeout(r, 10));
  }
  clearTimeout(timer);
  assert.ok(retired(), 'the wait ended by its 4 s limit, not by the retirement: the token or the row is still on disk');
  const early = w.pushSaves.filter((s) => !s.token && s.row);
  assert.deepEqual(early, [], 'push.json was saved without the token while clients.json still held the row');
  assert.ok(!has(w.pushDisk, DEAD_TOK), 'the dead token is retired');
  assert.ok(!has(w.clientsDisk, DEAD), 'its row is gone from clients.json');
  assert.ok(has(w.pushDisk, LIVE_TOK) && has(w.clientsDisk, LIVE), 'the live phone keeps its token and its row');
});

test('GUARD: a phone that registers a new token while its row save is out keeps that token', async () => {
  const w = await world();
  let open;
  w.gate = new Promise((r) => { open = r; });
  w.onRename = () => {
    w.onRename = null;
    // POST /v1/push/register lands while the retirement waits on clients.json.
    pushLib.register(w.pushDisk, DEAD, 'fresh-token', Date.now(), { model: 'Pixel 8' });
    setTimeout(() => open(), 100);
  };
  await w.box.deliverPush({ kind: 'alert', key: 'c' });
  // The retirement runs off deliverPush's path: wait for it, with a time limit,
  // and fail when the limit ended the wait (a retirement that throws or never
  // finishes would pass the checks below: the registration alone keeps the new
  // token). The registration already took the old token out of push.json, so its
  // verdict is the push.json save made once clients.json lacks the row.
  const verdict = () => !has(w.pushDisk, DEAD_TOK) && !has(w.clientsDisk, DEAD) && w.pushSaves.some((s) => !s.row);
  for (const end = Date.now() + 4000; !verdict() && Date.now() < end;) {
    await new Promise((r) => setTimeout(r, 10));
  }
  assert.ok(verdict(), 'the wait ended by its 4 s limit, not by the retirement: no push.json save once clients.json lacked the row');
  const mine = pushLib.list(w.pushDisk).find((d) => d.installId === DEAD);
  assert.equal(mine && mine.token, 'fresh-token', 'the new registration survives the verdict on the old token');
  assert.ok(has(w.pushDisk, LIVE_TOK), 'the live phone keeps its token');
});
