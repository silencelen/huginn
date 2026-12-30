'use strict';
// Who waits for a cold walk, and for how long (2026-12-28). After a restart every
// long session is read from the start, one at a time. The small one on screen waited
// behind all the big ones asked before it, and a walk whose asker had long gone went
// on for an hour.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const { KB, MB, freshLib, tmp, sleep, store, watchReads, graph, lone } = require('./walk-help');

const COLD = { HUGINN_APPD_COLDWALK_MIN: MB, HUGINN_APPD_COLDWALK_BPS: 64 * MB };
/** Read once: a step ends at its last whole line, and what is left of the next one is read again with it. */
const ONCE = 1.1;

test('a small session asked after a big one is answered first, and the big one goes on from where it was', { timeout: 120_000 }, async (t) => {
  const lib = freshLib(COLD);
  const dir = tmp('coldwait');
  const big = store(dir, 1, 60 * MB, [4 * MB]);
  const small = store(dir, 2, 3 * MB);
  const w = watchReads([...big.files, ...small.files]);
  const ended = [];
  const pBig = graph(lib, big).then((g) => { ended.push('big'); return g; });
  while (!w.log.length) await sleep(5);
  const pSmall = graph(lib, small).then((g) => { ended.push('small'); return g; });
  const [gBig, gSmall] = await Promise.all([pBig, pSmall]);
  w.restore();
  assert.deepStrictEqual(ended, ['small', 'big']);
  assert.deepStrictEqual(gBig, await lone(big));
  assert.deepStrictEqual(gSmall, await lone(small));
  t.diagnostic(`read ${w.of()} bytes of ${big.size() + small.size()}`);
  assert.ok(w.of() <= ONCE * (big.size() + small.size()), 'nothing is read twice');
});

test('a big one is not starved by small ones that keep coming', { timeout: 120_000 }, async (t) => {
  const lib = freshLib(COLD);
  const dir = tmp('coldwait');
  const big = store(dir, 1, 60 * MB);
  let n = 10;
  let done = false;
  const w = watchReads(big.files);
  const pBig = graph(lib, big).then((g) => { done = true; return g; });
  let small = 0;
  const come = async () => { while (!done && n < 400) { const s = store(dir, n++, 2 * MB, [], { each: 200 * KB }); await graph(lib, s); if (!done) small += s.size(); } };
  await Promise.all([come(), come(), come(), pBig]);   // two at least always wait
  w.restore();
  t.diagnostic(`beside ${big.size()} bytes of the big one, ${small} of small ones`);
  assert.ok(done && n < 400, 'it ended while they still came');
  assert.ok(small > 0);
});

test('a walk nobody waits for stops, keeps what it has, and goes on from there', { timeout: 120_000 }, async (t) => {
  const lib = freshLib({ ...COLD, HUGINN_APPD_COLDWALK_BPS: 20 * MB, HUGINN_APPD_COLDWALK_KEEP_MS: 400 });
  const s = store(tmp('coldwait'), 1, 40 * MB, [2 * MB]);
  const w = watchReads(s.files);
  const first = await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 50 });
  assert.deepStrictEqual([first.totalBytes, first.readBytes < s.size() / 4], [s.size(), true]);
  while (w.of() <= 2 * MB) await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 20 });      // a step takes as long as the machine is busy
  await sleep(1200);
  const stopped = w.of();
  await sleep(600);
  assert.strictEqual(w.of(), stopped, 'nothing is read for nobody');
  assert.ok(stopped > 2 * MB && stopped < s.size() / 2, `${stopped}`);
  let far = null;
  let last = 0;
  for (let i = 0; i < 400 && (far = await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 100 })); i++) {
    assert.ok(far.readBytes >= last && far.readBytes <= far.totalBytes, 'it only goes forward');
    last = far.readBytes;
    if (i === 0) assert.ok(far.readBytes >= stopped - 2 * MB, 'from where it stopped');
  }
  assert.strictEqual(far, null, 'whoever keeps asking gets it');
  const got = await graph(lib, s);
  w.restore();
  assert.deepStrictEqual(got, await lone(s));
  t.diagnostic(`stopped after ${stopped} bytes, read ${w.of()} of ${s.size()} in all`);
  assert.ok(w.of() <= ONCE * s.size());
});

test('one that waits for the turn and is not wanted any more never reads; a caller that says so is told', { timeout: 60_000 }, async () => {
  const lib = freshLib({ ...COLD, HUGINN_APPD_COLDWALK_KEEP_MS: 100 });
  const dir = tmp('coldwait');
  const [a, b] = [store(dir, 1, 12 * MB), store(dir, 2, 30 * MB)];
  const w = watchReads(b.files);
  const pA = graph(lib, a);
  await sleep(20);
  let waits = true;
  const pB = lib.sessionGraphAsync(b.file, b.sid, { wanted: () => waits }).then(() => 'answered', (e) => e.code);
  await sleep(50);
  waits = false;
  await pA;
  assert.strictEqual(await pB, 'NOT_WANTED');
  assert.strictEqual(w.of(), 0);
  w.restore();
  assert.deepStrictEqual(await graph(lib, b), await lone(b), 'asked again, it is read');
});

test('forty long sessions asked at once, each asked again until it is there: all right, nothing read twice', { timeout: 180_000 }, async (t) => {
  const lib = freshLib({ ...COLD, HUGINN_APPD_COLDWALK_BPS: 400 * MB });
  const dir = tmp('coldwait');
  const all = Array.from({ length: 40 }, (_, i) => store(dir, i + 1, 2 * MB + i * 50 * KB, [], { each: 200 * KB }));
  const w = watchReads(all.flatMap((s) => s.files));
  const order = [];
  await Promise.all(all.map(async (s, i) => {
    while (await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 200 })) { /* still counting */ }
    order.push(i);
    s.got = await graph(lib, s);
  }));
  w.restore();
  for (const s of all) assert.deepStrictEqual(s.got, await lone(s));
  t.diagnostic(`in the order ${order.join(' ')}; read ${w.of()} of ${all.reduce((n, s) => n + s.size(), 0)}`);
  assert.ok(w.of() <= ONCE * all.reduce((n, s) => n + s.size(), 0));
});

test('what cannot be waited for: a session that is not there, a small one, one whose disk fails', { timeout: 60_000 }, async () => {
  const lib = freshLib(COLD);
  const dir = tmp('coldwait');
  assert.strictEqual(await lib.sessionReadyAsync(`${dir}/no.jsonl`, 'no', { waitMs: 1000 }), null);
  const small = store(dir, 1, 100 * KB);
  assert.strictEqual(await lib.sessionReadyAsync(small.file, small.sid, { waitMs: 1000 }), null);
  const s = store(dir, 2, 4 * MB);
  const real = fs.promises.open;
  fs.promises.open = async (p, ...r) => {
    const fh = await real.call(fs.promises, p, ...r);
    if (String(p) === s.file) fh.read = async () => { throw Object.assign(new Error('EIO'), { code: 'EIO' }); };
    return fh;
  };
  try { await assert.rejects(lib.sessionReadyAsync(s.file, s.sid, { waitMs: 5000 }), { code: 'EIO' }); } finally { fs.promises.open = real; }
  while (await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 100 })) { /* still counting */ }
  assert.deepStrictEqual(await graph(lib, s), await lone(s));
});

test('the time of day set back by an hour does not make a walk rest for it', { timeout: 60_000 }, async (t) => {
  const lib = freshLib({ ...COLD, HUGINN_APPD_COLDWALK_LEASE_MS: 5000 });
  const s = store(tmp('coldwait'), 1, 8 * MB);
  const w = watchReads(s.files);
  const real = Date.now;
  const t0 = performance.now();
  try {
    const p = graph(lib, s);
    while (!w.log.length) await sleep(2);
    Date.now = () => real() - 3_600_000;
    await p;
  } finally { Date.now = real; w.restore(); }
  t.diagnostic(`${Math.round(performance.now() - t0)} ms`);
  assert.ok(performance.now() - t0 < 5000);
});
