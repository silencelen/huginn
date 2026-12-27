'use strict';
// Whether the server itself is in trouble, from the kernel's pressure files and the room on its disk.
// A storm over the garden has to mean something: only what is far out of the ordinary, and has lasted.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { createHost } = require('../lib/buddy/host');

const GB = 1024 ** 3;
const line = (who, avg300) => `${who} avg10=0.00 avg60=1.50 avg300=${avg300.toFixed(2)} total=123456`;
/** The files of a machine: { cpu: [some, full], io: …, memory: … }, or what a file holds. */
function files(all, name = (what) => `${what}.pressure`, dir = '/own') {
  return Object.fromEntries(Object.entries(all).map(([what, v]) => [path.join(dir, name(what)), typeof v === 'string' ? v : `${line('some', v[0])}\n${line('full', v[1])}\n`]));
}
/** A host whose files and disk can be changed between two looks. */
function host({ size = 400, free = 200, contained = false, ...pressure } = {}) {
  const now = { files: files({ cpu: [0, 0], io: [0, 0], memory: [0, 0], ...pressure }), size, free };
  const h = createHost({
    dir: '/data', cgroup: '/own', proc: '/all', contained,
    read: async (f) => { if (now.files[f] === undefined) throw new Error('ENOENT'); return now.files[f]; },
    statfs: async (d) => { assert.strictEqual(d, '/data'); if (now.free === null) throw new Error('EIO'); return { bsize: 4096, blocks: (now.size * GB) / 4096, bavail: (now.free * GB) / 4096 }; },
  });
  return { look: h.look, set: (more) => Object.assign(now.files, files(more)), now };
}

test('a server that has room for everything is calm', async () => {
  assert.deepStrictEqual(await host().look(), { load: 'normal', space: 'plenty' });
  // Everybody waits a little for the processor on a busy day, and that is no storm.
  assert.strictEqual((await host({ cpu: [45, 0] }).look()).load, 'normal');
  assert.strictEqual((await host({ cpu: [70, 0] }).look()).load, 'busy');
});

test('what everything waits for makes it strained, whichever it is', async () => {
  for (const [what, share] of [['cpu', [93, 0]], ['io', [80, 55]], ['memory', [40, 24]]]) assert.strictEqual((await host({ [what]: share }).look()).load, 'strained', what);
  // That some wait for the disk or for memory is ordinary; it counts when nothing goes on.
  for (const what of ['io', 'memory']) assert.strictEqual((await host({ [what]: [99, 0] }).look()).load, 'normal', what);
  assert.strictEqual((await host({ cpu: [0, 99] }).look()).load, 'normal', 'and for the processor it is that some wait');
});

test('it does not come and go at the line where it begins', async () => {
  const h = host({ cpu: [89, 0] });
  const seen = [];
  for (const share of [89, 91, 88, 70, 64, 62, 88, 61, 41, 43, 61]) { h.set({ cpu: [share, 0] }); seen.push((await h.look()).load); }
  assert.deepStrictEqual(seen, ['busy', 'strained', 'strained', 'strained', 'strained', 'busy', 'busy', 'busy', 'normal', 'normal', 'busy']);
});

test('its own files come before those of the machine around it', async () => {
  const h = host({ cpu: [3, 0] });
  Object.assign(h.now.files, files({ cpu: [99, 0], io: [99, 99], memory: [99, 99] }, (what) => what, '/all'));
  assert.strictEqual((await h.look()).load, 'normal');
  delete h.now.files['/own/cpu.pressure'];
  assert.strictEqual((await h.look()).load, 'strained', 'where it has none of its own the machine is all there is');
  // In a container it is not: that is its neighbours' work.
  const inside = host({ contained: true });
  inside.now.files = h.now.files;
  assert.strictEqual((await inside.look()).load, 'normal', 'what it has of its own is told');
  inside.now.files = files({ cpu: [99, 0], io: [99, 99], memory: [99, 99] }, (what) => what, '/all');
  assert.strictEqual((await inside.look()).load, null);
});

test('a disk that hangs keeps nobody waiting, and is not asked twice', async () => {
  let asked = 0;
  let answer;
  const text = `${line('some', 99)}\n${line('full', 95)}\n`;
  const h = createHost({
    dir: '/data', cgroup: '/own', proc: '/all', contained: true, diskWaitMs: 20,
    read: async () => text, statfs: () => { asked++; return new Promise((ok) => { answer = ok; }); },
  });
  for (let i = 0; i < 3; i++) assert.deepStrictEqual(await h.look(), { load: 'strained', space: null }, 'that is a storm');
  assert.strictEqual(asked, 1);
  answer({ bsize: 4096, blocks: GB, bavail: GB });
  await new Promise((ok) => setImmediate(ok));
  const next = h.look();
  await new Promise((ok) => setImmediate(ok));
  answer({ bsize: 4096, blocks: GB, bavail: GB });
  assert.deepStrictEqual([(await next).space, asked], ['plenty', 2]);
});

test('a disk is short of room by its share when it is small, and by its size when it is large', async () => {
  for (const [size, free, says] of [[400, 6, 'plenty'], [400, 4.9, 'short'], [20_000, 6, 'plenty'], [20_000, 4, 'short'], [32, 2, 'plenty'], [32, 1.5, 'short'], [32, 0, 'short']]) {
    assert.strictEqual((await host({ size, free }).look()).space, says, `${free} of ${size} GB`);
  }
  const h = host({ free: 4.9 });
  const seen = [];
  for (const free of [4.9, 5.5, 7, 7.3, 5.5]) { h.now.free = free; seen.push((await h.look()).space); }
  assert.deepStrictEqual(seen, ['short', 'short', 'short', 'plenty', 'plenty'], 'and it has room again when there is some more');
});

test('what cannot be measured here is not told', async () => {
  const h = host();
  h.now.files = {};
  assert.deepStrictEqual(await h.look(), { load: null, space: 'plenty' });
  h.now.free = null;
  assert.deepStrictEqual(await h.look(), { load: null, space: null });
  h.now.free = 0;
  h.now.size = 0;
  assert.strictEqual((await h.look()).space, null, 'a disk without a size');
  h.now.files = files({ cpu: 'some avg10=99.00 avg60=99.00 avg3', io: '', memory: 'nothing here' });
  assert.strictEqual((await h.look()).load, null, 'files that say something else');
  // One of them is enough to know.
  h.set({ io: [60, 60] });
  assert.strictEqual((await h.look()).load, 'strained');
});

test('on this machine it says something, and quickly', async () => {
  const t = performance.now();
  const { load, space } = await createHost({ dir: __dirname }).look();
  assert.ok([null, 'normal', 'busy', 'strained'].includes(load) && ['plenty', 'short'].includes(space), `${load}, ${space}`);
  assert.ok(performance.now() - t < 5_000);
});
