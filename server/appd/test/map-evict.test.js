'use strict';
// Kept maps and a cache that lets sessions go (lib/sessiongraph.js touch, keepSoon):
// more sessions than it holds, asked in turn while they grow.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const { KB, freshLib, tmp, lines, store, watchReads, graph, lone } = require('./walk-help');

const libs = [];
test.after(() => { for (const l of libs) l.keepMapsIn(null); });
const wire = (g) => JSON.parse(JSON.stringify(g));

test('sessions that the cache lets go are taken up from the disk, however they take turns and grow', { timeout: 100_000 }, async (t) => {
  const dir = tmp('kept');
  const lib = freshLib({ HUGINN_APPD_MAPS_KEEP_FROM: 4, HUGINN_APPD_GRAPH_CACHE_BYTES: 1 });
  lib.keepMapsIn(dir);
  libs.push(lib);
  const src = tmp('sess');
  const all = Array.from({ length: 30 }, (_, i) => store(src, i + 1, 100 * KB, [20 * KB], { each: 2 * KB }));
  const w = watchReads(all.flatMap((s) => s.files));
  let new_ = all.reduce((n, s) => n + s.size(), 0);
  for (let round = 0; round < 4; round++) {
    await Promise.all(all.map(async (s, i) => {
      if (round && (i + round) % 2) { const more = lines(`m${round}`, 6 * KB, { each: 2 * KB, from: 1001 + 100 * round }); fs.appendFileSync(i % 3 ? s.file : s.agentFiles[0], more); new_ += Buffer.byteLength(more); }
      assert.deepStrictEqual(wire(await graph(lib, s)), await lone(s), `session ${i}, round ${round}`);
    }));
    await lib.mapsKept();
  }
  w.restore();
  t.diagnostic(`${new_} bytes written, ${w.of()} read by this library and the one that walks from the start`);
});
