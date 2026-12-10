'use strict';
// G5 step 3 fix round 5: what tells a file given back (a restore, a copy, a
// move) from another one is a CHAIN over every record read before the entry's
// place, never one record.
//
// (2) Each entry keeps fp = H(fp before, H(record)) over every record its reads
// hand on before its `off`; the reads carry it, so a look reads nothing more for
// it. A file that is another one now (a new inode or path) is re-read over
// [0, off) once (`checked`), and reads on from `off` only when that gives the same
// chain, ending at `off`. Anything else (a file that differs before `off` in any
// record, a missing or damaged chain) is read again from byte 0 under its floor.
// (3) A file untouched since before the week began is read for its chain alone,
// nothing of it filed: its `off` never passes what its `fp` covers.
//
// The first test is the re-check of 22be4c76, attack (a). As the checker wrote it,
// the file was replaced by `rm` and a write in place; this filesystem hands the
// freed inode straight back (the same dev:ino and size: the same file to the
// ledger), so the print was never consulted. Here the new file is written beside
// it and renamed over it: a new inode, as the attack means.
//
// Real files in a scratch folder; prices injected; no daemon.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const b = require('../lib/projectbudget');

const T0 = 1_760_000_000_000;
const W = b.WEEK_MS;
const FAR = T0 + 30 * 24 * 3600 * 1000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix4-2-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));
// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (m) => Object.values(m).reduce((a, t) => a + (t.output || 0), 0) / 100;
const usage = (out) => ({ input_tokens: 0, output_tokens: out, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 });
const rec = (id, at, out = 100, text = 'x') => `${JSON.stringify({ type: 'assistant', requestId: id, uuid: `u-${id}`, timestamp: new Date(at).toISOString(),
  message: { model: 'claude-haiku-4-5', content: [{ type: 'text', text }], usage: usage(out) } })}\n`;
/** A call with no request id and no uuid: nothing to dedupe it by. */
const bare = (at, text = 'x') => `${JSON.stringify({ type: 'assistant', timestamp: new Date(at).toISOString(),
  message: { model: 'claude-haiku-4-5', content: [{ type: 'text', text }], usage: usage(100) } })}\n`;

function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}
/** [file] given back as another file (a new inode): written beside it and renamed over it, with [mtimeMs] if given. */
function restore(file, body, mtimeMs = null) {
  fs.writeFileSync(`${file}.new`, body);
  if (mtimeMs !== null) fs.utimesSync(`${file}.new`, new Date(mtimeMs), new Date(mtimeMs));
  fs.renameSync(`${file}.new`, file);
}
const inode = (file) => { const st = fs.statSync(file); return `${st.dev}:${st.ino}`; };
const len = (s) => Buffer.byteLength(s);

async function lookAt(ledger, c, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const r = await b.readConversation(b.convOf(carried, c.key), { key: c.key, file: c.file, weekStart, now }, { pause: async () => {} });
  return { ...b.budgetStep(carried, [r], { now, weeklyUsd: 1000, price: cents }), read: r };
}
const begun = (at) => b.budgetStep(null, [], { now: at, weeklyUsd: 1000, price: cents }).ledger;
const entry = (ledger, key) => b.convOf(ledger, key).files['.'];

/**
 * Runs [run] with every read that covers byte [sector] of a file failing with EIO (a bad sector), whichever way the
 * look reads: `fs.readSync` at a position, or `read(buffer, offset, length, position)` on a handle from
 * `fs.promises.open`. (Restated 2026-12-09, when the budget's walk moved its reads off the loop: this test pinned the
 * failing sector, not the synchronous call.)
 */
async function withBadSector(sector, run) {
  const covers = (at, n) => typeof at === 'number' && at <= sector && sector < at + n;
  const eio = () => Object.assign(new Error('EIO: injected, read'), { code: 'EIO' });
  const realRead = fs.readSync;
  fs.readSync = function read(fd, buf, off, n, at) {
    if (covers(at, n)) throw eio();
    return realRead.call(this, fd, buf, off, n, at);
  };
  const realOpen = fs.promises.open;
  fs.promises.open = async function open(...a) {
    const fh = await realOpen.apply(this, a);
    const realHandleRead = fh.read;
    fh.read = function read(buf, off, n, at) {
      if (covers(at, n)) return Promise.reject(eio());
      return realHandleRead.apply(fh, arguments);
    };
    return fh;
  };
  try { return await run(); } finally { fs.readSync = realRead; fs.promises.open = realOpen; }
}

test('a replaced file with different earlier records but the same last record is read again from byte 0', async () => {
  const c = conv('same-last');
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, c, T0);
  fs.writeFileSync(c.file, rec('a', T0 + 1000, 100) + rec('z', T0 + 2000, 100));
  s = await lookAt(s.ledger, c, T0 + 5000);
  assert.equal(s.spentUsd, 2);
  const off = entry(s.ledger, c.key).off;
  // a different file: its first record is another call (new request id, 9 dollars), the last record is the same
  const other = rec('b', T0 + 3000, 900) + rec('z', T0 + 2000, 100);
  assert.equal(len(other), off, 'the same length: only the bytes before the place say it differs');
  restore(c.file, other);
  s = await lookAt(s.ledger, c, T0 + 9000);
  assert.equal(s.spentUsd, 11, 'new spend of 9 dollars before the old off was skipped');
  assert.deepEqual([s.read.checked, s.read.bytes], [off, len(other)], 'checked once to the place, then read whole');
});

test('a file that differs only in a record before the last one is another file', async () => {
  const c = conv('differs-in-middle');
  fs.writeFileSync(c.file, rec('m1', T0 + 1000) + rec('m2', T0 + 2000) + rec('m3', T0 + 3000));
  let s = await lookAt(begun(T0), c, T0 + 4000);
  assert.equal(s.spentUsd, 3);
  const other = rec('m1', T0 + 1000) + rec('n2', T0 + 5000, 900) + rec('m3', T0 + 3000);
  assert.equal(len(other), fs.statSync(c.file).size);
  restore(c.file, other);
  s = await lookAt(s.ledger, c, T0 + 6000);
  assert.equal(s.spentUsd, 12, 'the middle call is new: counted; the others are under the floor');
});

test('a chain carried over several looks and read steps is the one a re-read gives: a copy given back reads on', async () => {
  const c = conv('many-steps');
  const big = (id, at) => rec(id, at, 100, 'p'.repeat(1500 * 1024));   // three of them pass a read step
  fs.writeFileSync(c.file, big('s1', T0 + 1000) + big('s2', T0 + 2000) + big('s3', T0 + 3000));
  let s = await lookAt(begun(T0), c, T0 + 4000);
  // stamped far ahead with no id: only a match keeps a re-read from counting it again
  fs.appendFileSync(c.file, bare(FAR));
  s = await lookAt(s.ledger, c, T0 + 5000);
  fs.appendFileSync(c.file, rec('s5', T0 + 6000) + bare(FAR + 1));
  s = await lookAt(s.ledger, c, T0 + 7000);
  assert.equal(s.spentUsd, 6);
  const whole = fs.readFileSync(c.file);
  restore(c.file, whole);
  s = await lookAt(s.ledger, c, T0 + 3600e3);
  assert.deepEqual([s.spentUsd, s.read.bytes], [6, 0], 'nothing read on, nothing counted twice');
  // Checked once, in read steps: a record a step's end cuts is read again by the next step, and nothing more.
  assert.ok(s.read.checked >= whole.length && s.read.checked < whole.length + 3 * 2 * 1024 * 1024, String(s.read.checked));
  assert.equal(entry(s.ledger, c.key).node, inode(c.file));
  fs.appendFileSync(c.file, rec('s7', T0 + 3600e3 + 1000));
  s = await lookAt(s.ledger, c, T0 + 3600e3 + 2000);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [7, 0, len(rec('s7', T0 + 3600e3 + 1000))], 'the same file again: no check');
});

test('a missing or damaged chain is no match: another file is read again from byte 0 under its floor, which chains it again', async () => {
  const bads = [undefined, null, 'zz', 42, {}, ['x'], 'a'.repeat(31), 'A'.repeat(32)];
  for (const [i, bad] of bads.entries()) {
    const c = conv(`bad-chain-${i}`);
    const body = rec(`d${i}a`, T0 + 1000) + rec(`d${i}b`, T0 + 2000);
    fs.writeFileSync(c.file, body);
    const first = await lookAt(begun(T0), c, T0 + 3000);
    assert.equal(first.spentUsd, 2);
    const l = JSON.parse(JSON.stringify(first.ledger));
    if (bad === undefined) delete l.convs[c.key].files['.'].fp; else l.convs[c.key].files['.'].fp = bad;
    restore(c.file, body);
    let s = await lookAt(l, c, T0 + 4000);
    assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [2, 0, len(body)], `${JSON.stringify(bad)}: nothing to check against`);
    assert.match(entry(s.ledger, c.key).fp, /^[0-9a-f]{32}$/);
    restore(c.file, body);
    s = await lookAt(s.ledger, c, T0 + 5000);
    assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [2, len(body), 0], `${JSON.stringify(bad)}: chained again by that read`);
  }
  // A chain that is well formed but not this file's: checked, no match, read again under the floor.
  const c = conv('wrong-chain');
  const body = rec('w1', T0 + 1000) + rec('w2', T0 + 2000);
  fs.writeFileSync(c.file, body);
  const first = await lookAt(begun(T0), c, T0 + 3000);
  const l = JSON.parse(JSON.stringify(first.ledger));
  l.convs[c.key].files['.'].fp = 'f'.repeat(32);
  restore(c.file, body);
  const s = await lookAt(l, c, T0 + 4000);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [2, len(body), len(body)]);
});

test('a re-read that gives the same records but ends elsewhere than the place is no match', async () => {
  const c = conv('ends-elsewhere');
  const request = (n) => `${JSON.stringify({ type: 'api-request', timestamp: new Date(T0).toISOString(), body: 'q'.repeat(n) })}\n`;
  fs.writeFileSync(c.file, rec('e1', T0 + 1000) + request(100));
  let s = await lookAt(begun(T0), c, T0 + 2000);
  const off = entry(s.ledger, c.key).off;
  // the same record, then a longer request line (stepped over, never chained) that runs past the place
  const other = rec('e1', T0 + 1000) + request(300) + rec('e2', T0 + 3000);
  restore(c.file, other);
  s = await lookAt(s.ledger, c, T0 + 4000);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [2, off, len(other)], 'read again from byte 0, never from inside a line');
});

test('a read that fails partway keeps the chain of what it read through: a copy given back then reads on', async () => {
  const c = conv('chain-bad-sector');
  const p = rec('k0', T0 + 1000);
  fs.writeFileSync(c.file, p);
  let s = await lookAt(begun(T0), c, T0 + 2000);
  assert.equal(s.spentUsd, 1);
  // A first line longer than a read step widens the step past one read chunk, so the records after it in the
  // same chunk are handed on before a later chunk of that step fails: the chain must go back with the place.
  const k1 = rec('k1', T0 + 3000, 100, 'p'.repeat(8 * 1024 * 1024 + 512 * 1024));
  const k2 = rec('k2', T0 + 3100);
  const k3 = rec('k3', T0 + 3200, 100, 'p'.repeat(5 * 1024 * 1024));
  fs.appendFileSync(c.file, k1 + k2 + k3);
  const size = fs.statSync(c.file).size;
  const sector = size - 1024;   // in k3, in the last chunk of the widened step
  s = await withBadSector(sector, () => lookAt(s.ledger, c, T0 + 4000));
  assert.deepEqual([s.spentUsd, s.incomplete, s.read.skipped, entry(s.ledger, c.key).off], [1, true, 'EIO', len(p)]);
  restore(c.file, fs.readFileSync(c.file));
  s = await lookAt(s.ledger, c, T0 + 5000);
  assert.deepEqual([s.spentUsd, s.incomplete, s.read.checked, s.read.bytes], [4, false, len(p), size - len(p)],
    'checked to the place, read on from it');
});

// ------------------------------------------------- (3) a file untouched since before the week

test('a file untouched since before the week began is read for its chain alone: given back later, it reads on and counts nothing', async () => {
  const c = conv('cold-new');
  // written before the week began, its calls stamped far ahead (a clock that jumped)
  const body = Array.from({ length: 6 }, (_, i) => rec(`f${i}`, FAR + i)).join('');
  restore(c.file, body, T0 - 3600e3);
  let s = await lookAt(begun(T0), c, T0 + 1000);
  assert.deepEqual([s.spentUsd, s.read.bytes, entry(s.ledger, c.key).off], [0, len(body), len(body)], 'history: read for its chain, nothing filed');
  restore(c.file, body);   // given back with a time of now
  s = await lookAt(s.ledger, c, T0 + 2000);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [0, len(body), 0], 'the same bytes: reads on, nothing counted');
  fs.appendFileSync(c.file, rec('f6', T0 + 3000));
  s = await lookAt(s.ledger, c, T0 + 4000);
  assert.equal(s.spentUsd, 1);
  // Another file, untouched since before the week: checked, no match, read for its chain alone, nothing filed.
  const other = Array.from({ length: 7 }, (_, i) => rec(`x${i}`, FAR + i)).join('');
  restore(c.file, other, T0 - 3600e3);
  s = await lookAt(s.ledger, c, T0 + 5000);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [1, len(body + rec('f6', T0 + 3000)), len(other)]);
});

test('a copy given back while untouched since before the week, grown past the place, is read on for its chain: a later copy reads on', async () => {
  const c = conv('cold-copy');
  const head = rec('h1', T0 + 1000) + rec('h2', T0 + 2000);
  fs.writeFileSync(c.file, head);
  let s = await lookAt(begun(T0), c, T0 + 3000);
  assert.equal(s.spentUsd, 2);
  // written on after that look, never looked at in that week: two calls with no id, stamped far ahead
  const tail = bare(FAR) + bare(FAR + 1);
  // the week turns; the file comes back (a restore) with its old time
  restore(c.file, head + tail, T0 + 4000);
  s = await lookAt(s.ledger, c, T0 + W + 10);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [0, len(head), len(tail)], 'checked to the place, read on for the chain, nothing filed');
  assert.equal(entry(s.ledger, c.key).off, len(head + tail));
  restore(c.file, head + tail);   // given back again, with a time of now
  s = await lookAt(s.ledger, c, T0 + W + 20);
  assert.deepEqual([s.spentUsd, s.read.checked, s.read.bytes], [0, len(head + tail), 0], 'the chain covers the place: reads on');
});
