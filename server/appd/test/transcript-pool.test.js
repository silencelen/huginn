'use strict';
// lib/transcript-pool: history pages are read on reader threads, never on the
// daemon's loop, by the very same readTranscript — and the pool stays bounded
// and recovers when a reader fails.
//
// Each page here is compared with readTranscript's own answer for the same file
// and the same arguments: off the loop is not allowed to mean different.
// Reads that must be held, crashed or stuck run on a steerable reader
// (fixtures/transcript-worker-steer.js) that reads with the same function.
//
// Fixtures are SYNTHETIC transcripts in temp dirs; no daemon is started.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { readTranscript } = require('../lib/transcript');
const { createTranscriptPool, INLINE_MAX_BYTES } = require('../lib/transcript-pool');
const { writeTranscript, block, payloadOf } = require('./synthetic-transcript');
const { budget } = require('./load-budget');

const STEER = path.join(__dirname, 'fixtures', 'transcript-worker-steer.js');

const scratchDirs = [];
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true }); });
const scratch = () => { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'tpool-')); scratchDirs.push(d); return d; };

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(cond, ms = 10_000) {
  const t0 = Date.now();
  while (!cond()) {
    if (Date.now() - t0 > ms) throw new Error('timed out waiting');
    await wait(5);
  }
}
const sab = () => new SharedArrayBuffer(4);
const isSet = (b) => Atomics.load(new Int32Array(b), 0) !== 0;
function say(b, v) { const a = new Int32Array(b); Atomics.store(a, 0, v); Atomics.notify(a, 0); }

// ~23 MB: a page near its start needs most of it. And a small one, under the
// size a read stays on the loop for.
const dir = scratch();
const BIG = path.join(dir, 'big.jsonl');
const big = writeTranscript(BIG, 26);
const SMALL = path.join(dir, 'small.jsonl');
writeTranscript(SMALL, 20, { resultBytes: 2_000, apiBytes: 3_000 });
assert.ok(fs.statSync(SMALL).size < INLINE_MAX_BYTES);

test('five reads at once through two readers: each is readTranscript\'s page for the same arguments', async () => {
  const pool = createTranscriptPool({ size: 2 });
  try {
    const args = [
      {}, { until: big.starts[6] }, { until: big.starts[20], limit: 800 },
      { offset: 0 }, { offset: big.starts[3], until: big.starts[9] },
    ];
    const pages = await Promise.all(args.map((a) => pool.read(BIG, a)));
    args.forEach((a, i) => assert.deepStrictEqual(pages[i], readTranscript(BIG, a), JSON.stringify(a)));
    assert.ok(pages[1].events.length > 20, 'a real page, not an empty one');
  } finally { await pool.close(); }
});

test('the third read waits for a free reader, then answers', async () => {
  const pool = createTranscriptPool({ size: 2, workerFile: STEER });
  try {
    const gates = [sab(), sab(), sab()];
    const started = [sab(), sab(), sab()];
    const reads = gates.map((g, i) => pool.read(SMALL, { gate: g, started: started[i] }));
    await until(() => isSet(started[0]) && isSet(started[1]));
    await wait(150);
    assert.strictEqual(isSet(started[2]), false, 'a third read must not start while two run');
    assert.deepStrictEqual(pool.stats(), { threads: 2, running: 2, queued: 1 });
    say(gates[0], 1);
    await reads[0];
    await until(() => isSet(started[2]));
    say(gates[1], 1); say(gates[2], 1);
    const want = readTranscript(SMALL, {});
    for (const page of await Promise.all(reads)) assert.deepStrictEqual(page, want);
    assert.deepStrictEqual(pool.stats(), { threads: 2, running: 0, queued: 0 });
  } finally { await pool.close(); }
});

test('past the queue\'s bound a read is refused at once with a 503, and the queue still drains', async () => {
  const pool = createTranscriptPool({ size: 1, queueMax: 2, workerFile: STEER });
  try {
    const gates = [sab(), sab(), sab()];
    const started = sab();
    const reads = [pool.read(SMALL, { gate: gates[0], started })];
    await until(() => isSet(started));
    reads.push(pool.read(SMALL, { gate: gates[1] }), pool.read(SMALL, { gate: gates[2] }));
    assert.deepStrictEqual(pool.stats(), { threads: 1, running: 1, queued: 2 });
    await assert.rejects(pool.read(SMALL, {}), (e) => e.code === 'READER_BUSY' && e.status === 503
      && /too many/i.test(e.message));
    for (const g of gates) say(g, 1);
    const want = readTranscript(SMALL, {});
    for (const page of await Promise.all(reads)) assert.deepStrictEqual(page, want);
    assert.deepStrictEqual(await pool.read(SMALL, {}), want);
  } finally { await pool.close(); }
});

test('a reader that dies mid-read fails only that read, with a 500 that says so; the next read works', async () => {
  for (const how of [2, 3]) {   // 2: the thread exits; 3: an uncaught throw on the thread
    const pool = createTranscriptPool({ size: 1, workerFile: STEER });
    try {
      const gate = sab();
      const started = sab();
      const dying = pool.read(SMALL, { gate, started });
      const next = pool.read(SMALL, {});   // queued behind it
      await until(() => isSet(started));
      say(gate, how);
      await assert.rejects(dying, (e) => e.code === 'READER_CRASHED' && e.status === 500
        && /reader stopped/.test(e.message));
      assert.deepStrictEqual(await next, readTranscript(SMALL, {}));
      assert.deepStrictEqual(await pool.read(SMALL, { until: 4_000 }), readTranscript(SMALL, { until: 4_000 }));
    } finally { await pool.close(); }
  }
});

test('a read readTranscript throws on fails with a 500 naming the error; the reader lives on', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    // A directory: it stats and opens, and the read itself is refused (EISDIR).
    await assert.rejects(pool.read(scratch(), {}), (e) => e.code === 'READER_FAILED' && e.status === 500
      && /could not be read/.test(e.message) && /EISDIR/.test(e.message));
    assert.strictEqual(pool.stats().threads, 1, 'a throw is an answer, not a dead thread');
    assert.deepStrictEqual(await pool.read(SMALL, {}), readTranscript(SMALL, {}));
    // And on the loop (readPage keeps a small read there): the same refusal.
    await assert.rejects(pool.readPage(scratch(), {}), (e) => e.code === 'READER_FAILED' && e.status === 500);
    await assert.rejects(pool.readPage(path.join(scratch(), 'gone.jsonl'), {}),
      (e) => e.code === 'READER_FAILED' && /ENOENT/.test(e.message) && !e.message.includes(os.tmpdir()));
  } finally { await pool.close(); }
});

test('a stuck reader is given up on after its time; the read after it gets a fresh thread', async () => {
  // The pool has ONE give-up time, and the read after the stuck one runs under it too: on a
  // fresh thread, so its time includes that thread's start. On a loaded host the start alone
  // took longer than 300 ms and the next read was given up on as well ("took longer than
  // 0 s"). Nothing here asserts how long the give-up takes, only that it comes, so it is a
  // wait budget, scaled for load (test/load-budget.js); HUGINN_TEST_TIME_SCALE=1 is the old
  // 300 ms. The product's give-up rightly counts a thread's start: one that never starts must
  // not hold a read for ever.
  const pool = createTranscriptPool({ size: 1, timeoutMs: budget(300), workerFile: STEER });
  try {
    const stuck = pool.read(SMALL, { gate: sab() });   // never let go
    const next = pool.read(SMALL, {});
    await assert.rejects(stuck, (e) => e.code === 'READER_TIMEOUT' && e.status === 500);
    assert.deepStrictEqual(await next, readTranscript(SMALL, {}));
  } finally { await pool.close(); }
});

test('a live-tail read stays on the loop and never waits behind a history page; a history page queues', async () => {
  const pool = createTranscriptPool({ size: 1, workerFile: STEER });
  try {
    const gate = sab();
    const started = sab();
    const held = pool.read(BIG, { gate, started });
    await until(() => isSet(started));
    const tailAt = big.starts[25];
    assert.deepStrictEqual(await pool.readPage(BIG, { offset: tailAt }), readTranscript(BIG, { offset: tailAt }));
    assert.deepStrictEqual(await pool.readPage(SMALL, { until: 9_000 }), readTranscript(SMALL, { until: 9_000 }));
    let done = false;
    const far = pool.readPage(BIG, { until: big.starts[13] }).then((v) => { done = true; return v; });
    await wait(100);
    assert.strictEqual(done, false, 'a history page of a big file waits for a reader');
    assert.deepStrictEqual(pool.stats(), { threads: 1, running: 1, queued: 1 });
    say(gate, 1);
    await held;
    assert.deepStrictEqual(await far, readTranscript(BIG, { until: big.starts[13] }));
  } finally { await pool.close(); }
});

test('the file grows while a page is read: the page is readTranscript\'s page for one size the file had', async () => {
  const d = scratch();
  const file = path.join(d, 'grow.jsonl');
  writeTranscript(file, 26);
  const pool = createTranscriptPool({ size: 1 });
  try {
    await pool.read(file, { offset: fs.statSync(file).size });   // the thread is up before the race
    const sizes = [fs.statSync(file).size];
    let settled = false;
    const reading = pool.read(file, { offset: 0 });
    reading.then(() => { settled = true; }, () => { settled = true; });
    const small = payloadOf(500);
    let appended = 0;
    for (let i = 100; !settled && i < 600; i++) {
      const rec = block(i, small, small);
      if (i % 3 === 1) {
        // A writer caught mid-line: half a record, then the rest of it.
        const cut = rec.indexOf('\n') + 40;
        fs.appendFileSync(file, rec.slice(0, cut));
        sizes.push(fs.statSync(file).size);
        fs.appendFileSync(file, rec.slice(cut));
      } else {
        fs.appendFileSync(file, rec);
      }
      sizes.push(fs.statSync(file).size);
      appended++;
      await wait(2);
    }
    const page = await reading;
    assert.ok(appended > 0, 'the file grew while the page was read');
    // Which size did the reader see? One whose last whole line ends at nextOffset.
    const bytes = fs.readFileSync(file);
    const lastLineEnd = (n) => bytes.lastIndexOf(0x0a, n - 1) + 1;
    const seen = sizes.filter((n) => lastLineEnd(n) === page.nextOffset);
    assert.ok(seen.length, `nextOffset ${page.nextOffset} is no size the file had`);
    const matches = seen.some((n) => {
      const copy = path.join(d, `at-${n}.jsonl`);
      fs.writeFileSync(copy, bytes.subarray(0, n));
      try { assert.deepStrictEqual(page, readTranscript(copy, { offset: 0 })); return true; } catch { return false; } finally { fs.rmSync(copy); }
    });
    assert.ok(matches, 'the page is the synchronous reader\'s page for the file at the size it saw');
  } finally { await pool.close(); }
});

test('the file is truncated or replaced while a page is read: a clean page or a clean error, never a hang', async () => {
  for (const how of ['truncate', 'empty', 'replace']) {
    const d = scratch();
    const file = path.join(d, 'cut.jsonl');
    writeTranscript(file, 26);
    const pool = createTranscriptPool({ size: 1 });
    try {
      await pool.read(file, { offset: fs.statSync(file).size });
      const reading = pool.read(file, { offset: 0 });
      await wait(15);
      if (how === 'truncate') fs.truncateSync(file, 3_000_000);
      else if (how === 'empty') fs.truncateSync(file, 0);
      else {
        const other = path.join(d, 'other.jsonl');
        writeTranscript(other, 3, { resultBytes: 1_000, apiBytes: 1_000, from: 900 });
        fs.renameSync(other, file);
      }
      let guard;
      const out = await Promise.race([
        reading.then((page) => ({ page }), (err) => ({ err })),
        new Promise((r) => { guard = setTimeout(() => r({ hang: true }), 30_000); }),
      ]);
      clearTimeout(guard);
      assert.ok(!out.hang, `${how}: the read hung`);
      if (out.err) assert.ok(out.err.status >= 500 && /^READER_/.test(out.err.code), `${how}: ${out.err.stack}`);
      else assert.ok(Array.isArray(out.page.events) && Number.isFinite(out.page.nextOffset), how);
      assert.deepStrictEqual(await pool.read(file, {}), readTranscript(file, {}), `${how}: the next read`);
    } finally { await pool.close(); }
  }
});

test('idle readers are let go, and the next read starts a new one', async () => {
  const pool = createTranscriptPool({ size: 2, idleMs: 100 });
  try {
    await Promise.all([pool.read(SMALL, {}), pool.read(SMALL, { until: 5_000 })]);
    assert.strictEqual(pool.stats().threads, 2);
    await until(() => pool.stats().threads === 0, 5_000);
    assert.deepStrictEqual(await pool.read(SMALL, {}), readTranscript(SMALL, {}));
  } finally { await pool.close(); }
});
