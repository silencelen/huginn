'use strict';
// What is kept of a session on disk holds words of its messages, so it goes when the
// transcript goes: when the daemon is told, when it notices, at its start, and never
// comes back from what the memory still has.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { KB, freshLib, tmp, lines, store, graph, lone } = require('./walk-help');
const keptMaps = require('../lib/keptmaps');

const libs = [];
const start = (dir, env = {}) => { const l = freshLib({ HUGINN_APPD_MAPS_KEEP_FROM: 4, ...env }); l.keepMapsIn(dir); libs.push(l); return l; };
test.after(() => { for (const l of libs) l.keepMapsIn(null); });
const wire = (g) => JSON.parse(JSON.stringify(g));
const left = (dir) => fs.readdirSync(dir).filter((f) => f.endsWith('.map') || f.endsWith('.tmp'));

test('every question finds a deleted transcript out, and its map is gone then; another session\'s stays', async () => {
  const ways = {
    map: (lib, s) => lib.sessionMapAsync(s.file, s.sid),
    overview: (lib, s) => lib.sessionOverviewAsync(s.file, s.sid),
    cursor: (lib, s) => lib.sessionCursorAsync(s.file, s.sid),
    ready: (lib, s) => lib.sessionReadyAsync(s.file, s.sid),
  };
  for (const [what, ask] of Object.entries(ways)) {
    const dir = tmp('kept');
    const src = tmp('sess');
    const [s, other] = [store(src, 1, 60 * KB, [10 * KB]), store(src, 2, 60 * KB)];
    const lib = start(dir);
    await graph(lib, s);
    await graph(lib, other);
    await lib.mapsKept();
    assert.strictEqual(left(dir).length, 2);
    fs.unlinkSync(s.file);
    assert.strictEqual(await ask(lib, s), null, what);
    await lib.mapsKept();
    assert.strictEqual(left(dir).length, 1, what);
    // Back again (a restore from an archive): counted anew, and kept anew.
    fs.writeFileSync(s.file, lines('n', 90 * KB, { each: 2 * KB }));
    assert.deepStrictEqual(wire(await graph(lib, s)), await lone(s));
    await lib.mapsKept();
    assert.strictEqual(left(dir).length, 2, what);
  }
});

test('without a question: when the daemon has deleted some, or looks by itself', async () => {
  const dir = tmp('kept');
  const src = tmp('sess');
  const all = [1, 2, 3].map((n) => store(src, n, 60 * KB));
  const lib = start(dir);
  for (const s of all) await graph(lib, s);
  await lib.mapsKept();
  fs.unlinkSync(all[0].file);
  fs.rmSync(all[2].file);
  await lib.forgetGoneMaps();
  assert.strictEqual(left(dir).length, 1);
  await lib.forgetGoneMaps();
  assert.strictEqual(left(dir).length, 1);
  lib.keepMapsIn(null);
  await lib.forgetGoneMaps();
});

test('deleted while the daemon was stopped: gone at its start, with what a write cut short has left', async () => {
  const dir = tmp('kept');
  const src = tmp('sess');
  const all = [1, 2].map((n) => store(src, n, 60 * KB));
  const lib = start(dir);
  for (const s of all) await graph(lib, s);
  await lib.mapsKept();
  lib.keepMapsIn(null);
  fs.unlinkSync(all[0].file);
  fs.writeFileSync(path.join(dir, `${'0'.repeat(32)}.map.${process.pid + 1}.0a1b2c3d.tmp`), 'words');
  await start(dir).mapsKept();
  assert.strictEqual(left(dir).length, 1);
});

test('what the memory still has of it is not written again: not when its walk ends, not when the cache lets it go', async () => {
  const dir = tmp('kept');
  const src = tmp('sess');
  const lib = start(dir, { HUGINN_APPD_GRAPH_CACHE_BYTES: 1 });
  const s = store(src, 99, 60 * KB, [10 * KB]);
  await graph(lib, s);
  fs.appendFileSync(s.file, lines('x', 30 * KB, { from: 501 }));
  await lib.mapsKept();
  await graph(lib, s);
  fs.unlinkSync(s.file);
  for (let n = 1; n <= 30; n++) await graph(lib, store(src, n, 4 * KB));
  await lib.mapsKept();
  await lib.forgetGoneMaps();
  const store_ = keptMaps.open({ dir, walk: 'x' });
  assert.ok(!fs.existsSync(store_.at(s.file, s.sid)));
});

test('deleted while it is being written: what was written goes', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 60 * KB);
  const at = keptMaps.open({ dir, walk: 'w' });
  assert.strictEqual(await at.save(s.file, s.sid, (async function* words() { yield '{"words":1}'; fs.unlinkSync(s.file); yield '{"words":2}'; }())), false);
  assert.deepStrictEqual(left(dir), []);
  assert.strictEqual(await at.save(s.file, s.sid, []), false, 'and nothing is begun for one that is gone');
  assert.deepStrictEqual(left(dir), []);
});

test('a transcript that cannot be looked at just now is not taken for a deleted one', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 60 * KB);
  const lib = start(dir);
  await graph(lib, s);
  await lib.mapsKept();
  const [sync, off] = [fs.statSync, fs.promises.stat];
  const no = () => { throw Object.assign(new Error('the disk hangs'), { code: 'EIO' }); };
  fs.statSync = (p, ...a) => (p === s.file ? no() : sync(p, ...a));
  fs.promises.stat = async (p, ...a) => (p === s.file ? no() : off(p, ...a));
  try {
    assert.strictEqual(await lib.sessionCursorAsync(s.file, s.sid), null);
    await lib.forgetGoneMaps();
  } finally { fs.statSync = sync; fs.promises.stat = off; }
  assert.strictEqual(left(dir).length, 1);
});
