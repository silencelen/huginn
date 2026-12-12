'use strict';

// push.json kept in memory and saved off the loop (lib/statefile.js), checked
// against the orders it must keep: no read-change-save saves over another
// caller's change, and a dead phone's client row leaves the disk before its
// push token does. The real loadPushState, savePushState, deliverPush, the
// retirement and the daily sweep run lifted out of huginn-appd.js against two
// real stores (push.json, clients.json) whose disk is a map in memory. Every
// rename is one moment a crash (a kill, a power cut) can keep, so the pair of
// files is recorded at each one. No daemon is started.

const { test } = require('node:test');
const assert = require('node:assert');
const { lift } = require('./lift-appd');
const pushLib = require('../lib/pushtokens');
const clientsLib = require('../lib/clients');
const stateFileLib = require('../lib/statefile');

const LIVE = 'live-install';
const DEAD = 'dead-install';
const LIVE_TOK = 'live-token';
const LIVE_TOK2 = 'live-token-rotated';
const DEAD_TOK = 'dead-token';
const DEAD_TOK2 = 'dead-token-new';

const has = (obj, s) => !!obj && JSON.stringify(obj).includes(s);
const clone = (o) => (o === undefined ? undefined : JSON.parse(JSON.stringify(o)));
const tick = () => new Promise((r) => setImmediate(r));

/** Waits for [cond], looked at every 10 ms, up to [ms]: true when it holds. */
async function until(cond, ms = 4000) {
  for (const end = Date.now() + ms; !cond() && Date.now() < end;) await new Promise((r) => setTimeout(r, 10));
  return cond();
}

/**
 * Two phones, both registered and both rows on disk. FCM calls every token in
 * `w.dead` dead and takes the rest. `w.gate[name]` (a function returning a
 * promise) holds that file's renames, `w.fail[name]` fails its writes (a full
 * disk), `w.onSend` / `w.onValidate` run inside an FCM round trip.
 */
function world() {
  const w = { disk: {}, moments: [], logs: [], gate: {}, fail: {}, dead: new Set([DEAD_TOK]) };
  const fspFor = (name) => {
    let written = null;
    return {
      writeFile: async (file, text) => {
        await tick();
        if (w.fail[name]) throw Object.assign(new Error('ENOSPC: no space left on device'), { code: 'ENOSPC' });
        written = text;
      },
      rename: async () => {
        const text = written;
        await (w.gate[name] ? w.gate[name]() : tick());
        w.disk[name] = JSON.parse(text);
        w.moments.push({ name, push: clone(w.disk['push.json']), clients: clone(w.disk['clients.json']) });
      },
    };
  };
  const log = (...a) => w.logs.push(a.join(' '));
  const now = Date.now();
  const seedPush = pushLib.emptyState();
  pushLib.register(seedPush, LIVE, LIVE_TOK, now, { model: 'Pixel 9' });
  pushLib.register(seedPush, DEAD, DEAD_TOK, now, { model: 'Pixel 8' });
  const seedClients = clientsLib.emptyState();
  for (const id of [LIVE, DEAD]) clientsLib.noteSeen(seedClients, id, { kind: 'poll', ua: 'test', notify: true }, now);
  w.disk['push.json'] = clone(seedPush);
  w.disk['clients.json'] = clone(seedClients);
  w.pushStore = stateFileLib.open({
    file: 'push.json', fallback: () => pushLib.emptyState(), fsp: fspFor('push.json'), log, label: 'push',
    readFileSync: () => JSON.stringify(seedPush),
  });
  w.clientStore = stateFileLib.open({
    file: 'clients.json', fallback: () => clientsLib.emptyState(), fsp: fspFor('clients.json'), log, label: 'clients',
    readFileSync: () => JSON.stringify(seedClients),
  });
  const verdict = (token) => (w.dead.has(token)
    ? { ok: false, dead: true, status: 404, error: 'UNREGISTERED' } : { ok: true });
  w.box = lift(['loadPushState', 'savePushState', 'flushClients', 'retireDeadInstall', 'retireClientRows',
    'deliverPush', 'pushReconcileTick'], {
    fcm: {
      send: async (token) => { await tick(); if (w.onSend) w.onSend(token); return verdict(token); },
      validate: async (token) => { await tick(); if (w.onValidate) w.onValidate(token); return verdict(token); },
    },
    pushStore: w.pushStore, jsonCopy: (o) => JSON.parse(JSON.stringify(o)),
    pushLib, clientsLib, clientStore: w.clientStore, clientState: w.clientStore.get(), log,
  }, 'let clientDirty = false;');
  return w;
}

/** POST /v1/push/register's own steps: read, register, save, with no await between. */
function registerRoute(w, installId, token) {
  const st = w.box.loadPushState();
  const r = pushLib.register(st, installId, token, Date.now(), { model: 'Pixel 9' });
  return r.changed ? w.box.savePushState(st) : null;
}

/** The renames at which clients.json still holds [installId]'s row and push.json no longer holds [token]. */
const rowWithoutToken = (w, installId, token) => w.moments.filter((m) => has(m.clients, installId) && !has(m.push, token));

test('GUARD: two alerts at once, a dead token and a rotation during the sends, both files saved off the loop: no rename leaves the dead row on disk without its token, and the rotation and both counts land', async () => {
  const w = world();
  w.gate['clients.json'] = () => new Promise((r) => setTimeout(r, 150)); // clients.json on a slow disk
  let rotated = null;
  w.onSend = (token) => { if (token === LIVE_TOK && rotated === null) rotated = registerRoute(w, LIVE, LIVE_TOK2); };
  const [a, b] = await Promise.all([
    w.box.deliverPush({ kind: 'alert', key: 'one' }),
    w.box.deliverPush({ kind: 'alert', key: 'two' }),
  ]);
  assert.equal(a.sent + b.sent, 2);
  assert.equal(a.dead + b.dead, 2);
  assert.notEqual(rotated, null, 'the rotation was saved during the sends');
  assert.equal(await w.pushStore.savedThrough(rotated, 5000), true, 'the rotation did not land within the route\'s bound');
  assert.ok(await until(() => !has(w.disk['push.json'], DEAD_TOK) && !has(w.disk['clients.json'], DEAD)),
    'the retirement did not reach the disk within 4 s');
  assert.equal(await w.pushStore.flush(), true);
  assert.equal(await w.clientStore.flush(), true);
  assert.deepEqual(rowWithoutToken(w, DEAD, DEAD_TOK), [], 'a crash at one of these renames keeps a row whose token is gone');
  const disk = w.disk['push.json'];
  assert.equal(disk.tokens[LIVE].token, LIVE_TOK2, 'the rotation made during the sends was saved over');
  assert.equal(pushLib.sentTo(disk, LIVE), 2, 'a delivered count was lost');
  assert.equal(disk.pushed, 2, 'a delivered count was lost');
  assert.ok(has(w.disk['clients.json'], LIVE), 'the live phone keeps its row');
});

test('GUARD: the daily sweep finds a token dead while that phone registers a new one: the new token and the row stay on disk, and nothing saves over the registration', async () => {
  const w = world();
  let saved = null;
  w.onValidate = (token) => { if (token === DEAD_TOK && saved === null) saved = registerRoute(w, DEAD, DEAD_TOK2); };
  const r = await w.box.pushReconcileTick();
  assert.equal(r.checked, 2);
  assert.equal(r.dead, 0, 'the sweep dropped a token registered while it ran');
  assert.notEqual(saved, null, 'the registration was saved during the sweep');
  assert.equal(await w.pushStore.savedThrough(saved, 5000), true, 'the registration did not land within the route\'s bound');
  assert.equal(await w.pushStore.flush(), true);
  assert.equal(await w.clientStore.flush(), true);
  assert.equal(w.disk['push.json'].tokens[DEAD].token, DEAD_TOK2, 'the registration was saved over');
  assert.ok(has(w.disk['clients.json'], DEAD), 'the row of a phone that just registered left clients.json');
  assert.deepEqual(rowWithoutToken(w, DEAD, DEAD), [], 'a rename left the row without any token');
});

test('GUARD: push.json cannot be saved (a full disk) through a dead verdict: said once, the token stays on disk until a save lands, that save follows the row\'s, and no count on disk goes back', async () => {
  const w = world();
  w.dead.clear();
  await w.box.deliverPush({ kind: 'alert', key: 'one' }); // both phones take it; push.json saves
  assert.equal(await w.pushStore.flush(), true);
  assert.equal(w.disk['push.json'].pushed, 2);
  w.fail['push.json'] = true;
  w.dead.add(DEAD_TOK);
  const r = await w.box.deliverPush({ kind: 'alert', key: 'two' });
  assert.equal(r.sent, 1);
  assert.equal(r.dead, 1);
  assert.ok(await until(() => !has(w.disk['clients.json'], DEAD)), 'the dead row never left clients.json');
  assert.ok(await until(() => !has(w.pushStore.get(), DEAD_TOK)), 'the token never left the memory');
  assert.ok(has(w.disk['push.json'], DEAD_TOK), 'the token left the disk while push.json could not be saved');
  await w.box.deliverPush({ kind: 'alert', key: 'three' }); // the live phone only, the disk still full
  assert.ok(has(w.disk['push.json'], DEAD_TOK) && w.disk['push.json'].pushed === 2, 'push.json changed while it could not be saved');
  w.fail['push.json'] = false;
  assert.equal(await w.pushStore.flush(), true);
  const disk = w.disk['push.json'];
  assert.ok(!has(disk, DEAD_TOK), 'the token stayed once a save landed');
  assert.equal(disk.pushed, 4);
  assert.equal(pushLib.sentTo(disk, LIVE), 3);
  assert.deepEqual(rowWithoutToken(w, DEAD, DEAD_TOK), [], 'a crash at one of these renames keeps a row whose token is gone');
  const counts = w.moments.filter((m) => m.name === 'push.json').map((m) => m.push.pushed || 0);
  assert.ok(counts.every((n, i) => i === 0 || n >= counts[i - 1]), `a count on disk went back: ${counts.join(' -> ')}`);
  assert.equal(w.logs.filter((l) => /^push: could not persist state/.test(l)).length, 1, w.logs.join('\n'));
  assert.equal(w.logs.filter((l) => /^push: saved again/.test(l)).length, 1, w.logs.join('\n'));
});
