'use strict';
// Hostile check of the restated budget and page tests, before the budget's walk and the transcript route's inline
// page move their reads off the loop. Every test here is a GUARD: it passes on the released code and has to hold
// for any build that moves the reads, whatever calls that build makes.
//
// (1) A bad sector met by a read of ANY shape: the restated helper fails only a positional `fs.readSync` and a
//     positional `read()` on a handle from `fs.promises.open`; an options object, a sequential read, readv,
//     readFile, a read stream, or a handle from an `open` held since load would read straight through it. Here the
//     fault sits on the file's descriptor (/proc/self/fd, its place from /proc/self/fdinfo), so every shape meets it.
// (2) A stat fault met by any stat form: a Buffer or file: URL path, `fs.stat` with a callback, lstat, fstat and
//     `stat()` on a handle (the restated helper matches `String(path)`, so a URL path and a handle escape it).
// (3) "Not a byte read" counted by the kernel (/proc/self/io rchar), not by a spy on chosen calls: a spy that
//     misses the reader's call reads 0 and passes "not a byte read" whatever was read.
// (4) A live-tail poll well inside the last MiB of a big file stays off the reader threads (attack 5a checks only
//     the edges, and stops at the first).
// (5) Attack 5b restated: a page read while the file grows after the size check is the exact page of the file as
//     it was at the check or as it is after, and a poll from its nextOffset brings the growth, once.
// (6) A fractional live-tail offset in a big file: readPage answers, or fails, as the inline reader does (attack 1
//     tries a fractional offset only on a file under 1 MiB).
//
// Real files in a scratch folder; prices injected; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const util = require('node:util');
const { pathToFileURL, fileURLToPath } = require('node:url');

const b = require('../lib/projectbudget');
const { readTranscript } = require('../lib/transcript');
const { createTranscriptPool, pageOptions } = require('../lib/transcript-pool');
const { genTranscript, textOf, rng } = require('./transcript-pool-checks-gen');

// `open` as a module that takes it from node:fs/promises at load holds it: a swap of fs.promises.open never reaches it.
const heldOpen = require('node:fs/promises').open;
const realReadFileSync = fs.readFileSync;
const realStatSync = fs.statSync;
const realFstatSync = fs.fstatSync;
const PROC = fs.existsSync('/proc/self/fdinfo') && fs.existsSync('/proc/self/io');
const needsProc = { skip: !PROC && 'needs /proc/self/fd, /proc/self/fdinfo and /proc/self/io' };

const MiB = 1024 * 1024;
const T0 = 1_760_000_000_000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-heldreads-check-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

// ------------------------------------------------------------------ the budget (as projectbudget-chain.test.js)
// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (m) => Object.values(m).reduce((a, t) => a + (t.output || 0), 0) / 100;
const usage = (out) => ({ input_tokens: 0, output_tokens: out, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 });
const rec = (id, at, out = 100, text = 'x') => `${JSON.stringify({ type: 'assistant', requestId: id, uuid: `u-${id}`, timestamp: new Date(at).toISOString(),
  message: { model: 'claude-haiku-4-5', content: [{ type: 'text', text }], usage: usage(out) } })}\n`;
function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}
function restore(file, body) {
  fs.writeFileSync(`${file}.new`, body);
  fs.renameSync(`${file}.new`, file);
}
const len = (s) => Buffer.byteLength(s);
const begun = (at) => b.budgetStep(null, [], { now: at, weeklyUsd: 1000, price: cents }).ledger;
const entry = (ledger, key) => b.convOf(ledger, key).files['.'];
async function lookAll(ledger, members, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const c of members) {
    reads.push(await b.readConversation(b.convOf(carried, c.key), { key: c.key, file: c.file, weekStart, now }, { pause: async () => {} }));
  }
  return { ...b.budgetStep(carried, reads, { now, weeklyUsd: 1000, price: cents }), reads, read: reads[0] };
}
const lookAt = (ledger, c, now) => lookAll(ledger, [c], now);

// ------------------------------------------------------------------ faults on the file, whatever the call
const asPath = (p) => {
  if (typeof p === 'string') return path.resolve(p);
  if (Buffer.isBuffer(p)) return path.resolve(p.toString());
  if (p instanceof URL) return fileURLToPath(p);
  return null;
};
const fdPath = (fd) => { try { return fs.readlinkSync(`/proc/self/fd/${fd}`); } catch { return null; } };
const fdPos = (fd) => {
  try { return Number(/^pos:\s*(\d+)/m.exec(realReadFileSync(`/proc/self/fdinfo/${fd}`, 'utf8'))[1]); } catch { return 0; }
};
const targetsOf = (file) => new Set([path.resolve(file), fs.realpathSync(file)]);
async function handleProto(file) {
  const fh = await fs.promises.open(file, 'r');
  try { return Object.getPrototypeOf(fh); } finally { await fh.close(); }
}
/** [length, position] of a read; position null for a sequential read (at the descriptor's place). */
function spanOf(buffer, a, l, p) {
  let offset = 0;
  let length;
  let position = null;
  if (a !== null && typeof a === 'object') ({ offset = 0, length, position = null } = a);
  else { offset = a == null ? 0 : a; length = l; position = p == null ? null : p; }
  if (length == null) length = (buffer ? buffer.byteLength : 16384) - offset;
  if (typeof position === 'bigint') position = Number(position);
  return [length, typeof position === 'number' && position >= 0 ? position : null];
}
/** The same for read() on a handle and fs.read: a buffer and its arguments, or one options object holding the buffer. */
const spanOfCall = (a, o, l, p) => (a == null ? [16384, null] : ArrayBuffer.isView(a) ? spanOf(a, o, l, p) : spanOf(a.buffer, a));
const vlen = (bufs) => bufs.reduce((n, x) => n + x.byteLength, 0);
const vpos = (p) => (typeof p === 'bigint' ? Number(p) : typeof p === 'number' && p >= 0 ? p : null);

/** Runs [run] with every read of [file] that covers byte [sector] failing with EIO, whatever shape the read takes. */
async function withAnyBadSector(file, sector, run) {
  const targets = targetsOf(file);
  const hit = (p) => p != null && targets.has(p);
  const eio = () => Object.assign(new Error('EIO: injected, read'), { code: 'EIO' });
  const covers = (fd, [n, at]) => { const from = at === null ? fdPos(fd) : at; return from <= sector && sector < from + n; };
  const whole = (p) => {   // a read of the rest of a file: from 0 for a path, from its place for a descriptor or handle
    if (typeof p === 'number' || (p && typeof p.fd === 'number' && !Buffer.isBuffer(p))) {
      const fd = typeof p === 'number' ? p : p.fd;
      return hit(fdPath(fd)) && fdPos(fd) <= sector && sector < realFstatSync(fd).size;
    }
    const at = asPath(p);
    return hit(at) && sector < realStatSync(at).size;
  };
  const FH = await handleProto(file);
  const real = {
    readSync: fs.readSync, read: fs.read, readvSync: fs.readvSync, readv: fs.readv, readFileSync: fs.readFileSync,
    readFile: fs.readFile, pReadFile: fs.promises.readFile, fhRead: FH.read, fhReadv: FH.readv, fhReadFile: FH.readFile,
  };
  fs.readSync = function readSync(fd, buffer, ...a) {
    if (hit(fdPath(fd)) && covers(fd, spanOf(buffer, ...a))) throw eio();
    return real.readSync.call(this, fd, buffer, ...a);
  };
  fs.read = function read(fd, ...a) {
    const cb = a[a.length - 1];
    if (typeof cb === 'function' && hit(fdPath(fd)) && covers(fd, spanOfCall(...a.slice(0, -1)))) { process.nextTick(cb, eio()); return undefined; }
    return real.read.call(this, fd, ...a);
  };
  fs.readvSync = function readvSync(fd, buffers, position) {
    if (hit(fdPath(fd)) && covers(fd, [vlen(buffers), vpos(position)])) throw eio();
    return real.readvSync.apply(this, arguments);
  };
  fs.readv = function readv(fd, buffers, ...a) {
    const cb = a[a.length - 1];
    if (typeof cb === 'function' && hit(fdPath(fd)) && covers(fd, [vlen(buffers), vpos(a.length > 1 ? a[0] : null)])) { process.nextTick(cb, eio()); return undefined; }
    return real.readv.call(this, fd, buffers, ...a);
  };
  fs.readFileSync = function readFileSync(p, ...a) {
    if (whole(p)) throw eio();
    return real.readFileSync.call(this, p, ...a);
  };
  fs.readFile = function readFile(p, ...a) {
    const cb = a[a.length - 1];
    if (typeof cb === 'function' && whole(p)) { process.nextTick(cb, eio()); return undefined; }
    return real.readFile.call(this, p, ...a);
  };
  fs.promises.readFile = function readFile(p, ...a) {
    if (whole(p)) return Promise.reject(eio());
    return real.pReadFile.call(this, p, ...a);
  };
  FH.read = function read(...a) {
    if (hit(fdPath(this.fd)) && covers(this.fd, spanOfCall(...a))) return Promise.reject(eio());
    return real.fhRead.apply(this, a);
  };
  FH.readv = function readv(buffers, position) {
    if (hit(fdPath(this.fd)) && covers(this.fd, [vlen(buffers), vpos(position)])) return Promise.reject(eio());
    return real.fhReadv.apply(this, arguments);
  };
  FH.readFile = function readFile(...a) {
    if (whole(this)) return Promise.reject(eio());
    return real.fhReadFile.apply(this, a);
  };
  try { return await run(); } finally {
    Object.assign(fs, { readSync: real.readSync, read: real.read, readvSync: real.readvSync, readv: real.readv, readFileSync: real.readFileSync, readFile: real.readFile });
    fs.promises.readFile = real.pReadFile;
    Object.assign(FH, { read: real.fhRead, readv: real.fhReadv, readFile: real.fhReadFile });
  }
}

/** Runs [run] with every stat of [file] failing with [code], whatever form it takes (path, Buffer, URL, fd, handle). */
async function withAnyStatFault(file, code, run) {
  const targets = targetsOf(file);
  const hitP = (p) => targets.has(asPath(p));
  const hitFd = (fd) => targets.has(fdPath(fd));
  const fail = () => Object.assign(new Error(`${code}: injected, stat`), { code });
  const FH = await handleProto(file);
  const real = {
    statSync: fs.statSync, lstatSync: fs.lstatSync, fstatSync: fs.fstatSync, stat: fs.stat, lstat: fs.lstat, fstat: fs.fstat,
    pStat: fs.promises.stat, pLstat: fs.promises.lstat, fhStat: FH.stat,
  };
  const sync = (fn, hit) => function faulty(p, ...a) { if (hit(p)) throw fail(); return fn.call(this, p, ...a); };
  const callback = (fn, hit) => function faulty(p, ...a) {
    const cb = a[a.length - 1];
    if (typeof cb === 'function' && hit(p)) { process.nextTick(cb, fail()); return undefined; }
    return fn.call(this, p, ...a);
  };
  const promised = (fn) => function faulty(p, ...a) { if (hitP(p)) return Promise.reject(fail()); return fn.call(this, p, ...a); };
  Object.assign(fs, {
    statSync: sync(real.statSync, hitP), lstatSync: sync(real.lstatSync, hitP), fstatSync: sync(real.fstatSync, hitFd),
    stat: callback(real.stat, hitP), lstat: callback(real.lstat, hitP), fstat: callback(real.fstat, hitFd),
  });
  fs.promises.stat = promised(real.pStat);
  fs.promises.lstat = promised(real.pLstat);
  FH.stat = function stat(...a) { if (hitFd(this.fd)) return Promise.reject(fail()); return real.fhStat.apply(this, a); };
  try { return await run(); } finally {
    Object.assign(fs, { statSync: real.statSync, lstatSync: real.lstatSync, fstatSync: real.fstatSync, stat: real.stat, lstat: real.lstat, fstat: real.fstat });
    fs.promises.stat = real.pStat;
    fs.promises.lstat = real.pLstat;
    FH.stat = real.fhStat;
  }
}

const withFh = async (open, file, use) => { const fh = await open(file, 'r'); try { return await use(fh); } finally { await fh.close(); } };
const drain = async (stream) => { let n = 0; for await (const x of stream) n += x.length; return n; };
const rchar = () => Number(/^rchar:\s*(\d+)/m.exec(realReadFileSync('/proc/self/io', 'utf8'))[1]);

test('GUARD (1): a bad sector met by a read of any shape holds the step back with EIO and keeps the place; given back, the file reads on', needsProc, async () => {
  // The fault itself first: every shape a reader could take fails at the sector, and a read short of it does not.
  const probe = path.join(tmp, 'probe-sector.bin');
  fs.writeFileSync(probe, Buffer.alloc(200_000, 0x61));
  const N = 100_000;
  const shapes = {
    'read(buffer, offset, length, position) on a handle': () => withFh(fs.promises.open, probe, (fh) => fh.read(Buffer.alloc(N), 0, N, N)),
    'read({ buffer, position }) on a handle': () => withFh(fs.promises.open, probe, (fh) => fh.read({ buffer: Buffer.alloc(N), position: N })),
    'read(buffer, { position }) on a handle': () => withFh(fs.promises.open, probe, (fh) => fh.read(Buffer.alloc(N), { position: N })),
    'two sequential reads on a handle': () => withFh(fs.promises.open, probe, async (fh) => { await fh.read(Buffer.alloc(N), 0, N, null); return fh.read(Buffer.alloc(N), 0, N, null); }),
    'a bigint position': () => withFh(fs.promises.open, probe, (fh) => fh.read(Buffer.alloc(N), 0, N, BigInt(N))),
    'readv on a handle': () => withFh(fs.promises.open, probe, (fh) => fh.readv([Buffer.alloc(N)], N)),
    'readFile on a handle': () => withFh(fs.promises.open, probe, (fh) => fh.readFile()),
    'a read stream on a handle, no start': () => withFh(fs.promises.open, probe, (fh) => drain(fh.createReadStream({ autoClose: false }))),
    'a handle from an open held since load': () => withFh(heldOpen, probe, (fh) => fh.read(Buffer.alloc(N), 0, N, N)),
    'fs.promises.readFile of a URL': () => fs.promises.readFile(pathToFileURL(probe)),
    'fs.read with a callback': () => { const fd = fs.openSync(probe, 'r'); return util.promisify(fs.read)(fd, Buffer.alloc(N), 0, N, N).finally(() => fs.closeSync(fd)); },
    'fs.createReadStream with a start': () => drain(fs.createReadStream(probe, { start: N })),
    'fs.readFileSync, utf8': async () => fs.readFileSync(probe, 'utf8'),
    'fs.readSync(fd, buffer, { position })': async () => { const fd = fs.openSync(probe, 'r'); try { return fs.readSync(fd, Buffer.alloc(N), { position: N }); } finally { fs.closeSync(fd); } },
  };
  await withAnyBadSector(probe, 150_000, async () => {
    for (const [name, run] of Object.entries(shapes)) await assert.rejects(run, { code: 'EIO' }, name);
    const short = await withFh(fs.promises.open, probe, (fh) => fh.read(Buffer.alloc(1000), 0, 1000, 0));
    assert.strictEqual(short.bytesRead, 1000, 'a read short of the sector is not failed');
  });
  // The case of projectbudget-chain's "a read that fails partway", with the fault on the file, not on two calls.
  const c = conv('any-shape-bad-sector');
  const p = rec('k0', T0 + 1000);
  fs.writeFileSync(c.file, p);
  let s = await lookAt(begun(T0), c, T0 + 2000);
  assert.equal(s.spentUsd, 1);
  const k1 = rec('k1', T0 + 3000, 100, 'p'.repeat(8 * MiB + 512 * 1024));
  const k2 = rec('k2', T0 + 3100);
  const k3 = rec('k3', T0 + 3200, 100, 'p'.repeat(5 * MiB));
  fs.appendFileSync(c.file, k1 + k2 + k3);
  const size = fs.statSync(c.file).size;
  const sector = size - 1024;
  s = await withAnyBadSector(c.file, sector, () => lookAt(s.ledger, c, T0 + 4000));
  assert.deepEqual([s.spentUsd, s.incomplete, s.read.skipped, entry(s.ledger, c.key).off], [1, true, 'EIO', len(p)]);
  restore(c.file, fs.readFileSync(c.file));
  s = await lookAt(s.ledger, c, T0 + 5000);
  assert.deepEqual([s.spentUsd, s.incomplete, s.read.checked, s.read.bytes], [4, false, len(p), size - len(p)],
    'checked to the place, read on from it');
});

test('GUARD (2): the transcript\'s stat failing in any form (Buffer or URL path, callback, lstat, fstat, a handle) holds it back with that code and keeps its entry', needsProc, async () => {
  const c = conv('any-form-stat');
  fs.writeFileSync(c.file, rec('s0', T0 + 1000));
  let s = await lookAt(begun(T0), c, T0 + 2000);
  assert.equal(s.spentUsd, 1);
  fs.appendFileSync(c.file, rec('s1', T0 + 2500));
  const kept = JSON.stringify(entry(s.ledger, c.key));
  const forms = {
    'fs.statSync(Buffer)': async () => fs.statSync(Buffer.from(c.file)),
    'fs.statSync(URL)': async () => fs.statSync(pathToFileURL(c.file)),
    'fs.promises.stat(Buffer)': () => fs.promises.stat(Buffer.from(c.file)),
    'fs.promises.stat(URL)': () => fs.promises.stat(pathToFileURL(c.file)),
    'fs.promises.lstat': () => fs.promises.lstat(c.file),
    'fs.stat with a callback': () => util.promisify(fs.stat)(c.file),
    'stat() on a handle': () => withFh(fs.promises.open, c.file, (fh) => fh.stat()),
    'fs.fstatSync': async () => { const fd = fs.openSync(c.file, 'r'); try { return fs.fstatSync(fd); } finally { fs.closeSync(fd); } },
  };
  s = await withAnyStatFault(c.file, 'EACCES', async () => {
    for (const [name, run] of Object.entries(forms)) await assert.rejects(run, { code: 'EACCES' }, name);
    assert.ok(fs.statSync(tmp).isDirectory(), 'another path is not failed');
    return lookAt(s.ledger, c, T0 + 3000);
  });
  assert.deepEqual([s.spentUsd, s.read.skipped, JSON.stringify(entry(s.ledger, c.key))], [1, 'EACCES', kept]);
  s = await lookAt(s.ledger, c, T0 + 4000);
  assert.equal(s.spentUsd, 2, 'the held-back call, once');
});

test('GUARD (3): quiet sweeps read no transcript bytes by any means (the kernel\'s count, /proc/self/io); a sweep after appends reads the new bytes alone', needsProc, async () => {
  const members = [];
  for (let i = 0; i < 12; i++) {
    const c = conv(`sweep-${i}`);
    let body = '';
    for (let j = 0; j < 40; j++) body += rec(`m${i}-${j}`, T0 + 1000 + j * 10);
    fs.writeFileSync(c.file, body);
    members.push(c);
  }
  const smallest = Math.min(...members.map((c) => fs.statSync(c.file).size));
  const slack = Math.min(4096, Math.floor(smallest / 2));
  let at = rchar();
  await fs.promises.readFile(members[0].file);
  assert.ok(rchar() - at >= smallest, 'the count sees a read made off the loop');
  let s = await lookAll(begun(T0), members, T0 + 60_000);
  assert.equal(s.spentUsd, 12 * 40);
  at = rchar();
  for (let i = 0; i < 4; i++) s = await lookAll(s.ledger, members, T0 + (i + 2) * 60_000);
  const quiet = rchar() - at;
  assert.ok(quiet < slack, `four quiet sweeps of ${members.length} members read ${quiet} bytes (a member is ${smallest})`);
  let added = 0;
  for (const c of [members[0], members[5], members[11]]) {
    const line = rec(`new-${c.key}`, T0 + 3600_000);
    fs.appendFileSync(c.file, line);
    added += len(line);
  }
  at = rchar();
  s = await lookAll(s.ledger, members, T0 + 7200_000);
  const moved = rchar() - at;
  assert.ok(moved >= added && moved < added + slack, `the sweep read ${moved} bytes for ${added} new`);
  assert.equal(s.spentUsd, 12 * 40 + 3);
});

// ------------------------------------------------------------------ the inline page (as transcript-pool-checks-pool.test.js)
const scratch = () => fs.mkdtempSync(path.join(tmp, 'pool-'));
function inline(file, opts) {
  try { return { ok: JSON.stringify(readTranscript(file, pageOptions(opts))) }; } catch (e) { return { err: e }; }
}
async function viaPool(p) {
  try { return { ok: JSON.stringify(await p) }; } catch (e) { return { err: e }; }
}
/** '' when the pool's outcome is the inline reader's; else what differs. */
function differs(want, got) {
  if (want.ok !== undefined) {
    if (got.err) return `inline answered, pool failed: ${got.err.status} ${got.err.message}`;
    return want.ok === got.ok ? '' : `page differs (${want.ok.length} vs ${got.ok.length} chars)`;
  }
  if (!got.err) return `inline threw ${want.err.code || want.err.name}, pool answered`;
  const word = String(want.err.code || want.err.name);
  if (got.err.status !== 500 || !got.err.message.includes(word)) return `inline threw ${word}, pool said ${got.err.status} ${got.err.message}`;
  return '';
}
/** The restated hook of attack 5b: [act] runs once, right after the first stat of [file] (sync or fs.promises). */
function afterSizeCheck(file, act) {
  let fired = false;
  const realStat = fs.statSync;
  const realAsync = fs.promises.stat;
  fs.statSync = function statOnce(p, ...rest) {
    const st = realStat.call(this, p, ...rest);
    if (!fired && p === file) { fired = true; act(); }
    return st;
  };
  fs.promises.stat = async function statOnceAsync(p, ...rest) {
    const st = await realAsync.call(this, p, ...rest);
    if (!fired && p === file) { fired = true; act(); }
    return st;
  };
  return { fired: () => fired, restore: () => { fs.statSync = realStat; fs.promises.stat = realAsync; } };
}

test('GUARD (4): a live-tail poll well inside the last MiB of a big file is not sent to a reader thread, and is the inline page', async () => {
  const file = path.join(scratch(), 'tail.jsonl');
  const { size: S } = genTranscript(file, { blocks: 40, seed: 5 });
  assert.ok(S > 3 * MiB);
  for (const back of [300_000, 600_000]) {
    const pool = createTranscriptPool({ size: 1 });
    try {
      const got = JSON.stringify(await pool.readPage(file, { offset: S - back, limit: 400 }));
      assert.strictEqual(pool.stats().threads > 0, false, `${back} bytes from the end of ${S}: on a thread?`);
      assert.strictEqual(got, JSON.stringify(readTranscript(file, { offset: S - back, limit: 400 })), `${back} bytes from the end`);
    } finally { await pool.close(); }
  }
});

test('GUARD (5, attack 5b restated): a page read while the file grows after the size check is the page of the file as it was or as it is, and the next poll brings the growth once', async () => {
  const dir = scratch();
  const r = rng(9);
  for (const [label, opts, grow] of [
    ['cold open of a small file', {}, 3 * MiB],
    ['live-tail poll', null, 3 * MiB],
    ['live-tail poll, grows by more than a window', null, 70 * MiB],
  ]) {
    const file = path.join(dir, `grow-${label.length}-${grow}.jsonl`);
    const { size } = genTranscript(file, { blocks: 6, seed: 6, bigEvery: 0, apiBytes: 30_000, resultBytes: 20_000 });
    const o = opts || { offset: size - 2000 };
    const before = JSON.stringify(readTranscript(file, o));
    const pool = createTranscriptPool({ size: 1 });
    const hook = afterSizeCheck(file, () => {
      fs.appendFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ tool_use_id: 'g', type: 'tool_result', content: textOf(grow, r) }] } })}\n`);
      fs.appendFileSync(file, `${JSON.stringify({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'after the growth' }] } })}\n`);
    });
    let got;
    let next;
    try {
      got = await pool.readPage(file, o);
      hook.restore();
      next = await pool.readPage(file, { offset: got.nextOffset });
    } finally {
      hook.restore();
      await pool.close();
    }
    assert.ok(hook.fired(), 'the growth happened between the check and the read');
    const page = JSON.stringify(got);
    assert.ok(page === before || page === JSON.stringify(readTranscript(file, o)), `${label}: the page of the file as it was or as it is`);
    const marks = [...got.events, ...next.events].filter((e) => String(e.text).includes('after the growth')).length;
    assert.strictEqual(marks, 1, `${label}: the growth comes once, on this page or the next poll`);
  }
});

test('GUARD (6): a fractional live-tail offset in a big file: readPage answers, or fails, as the inline reader does', async () => {
  const file = path.join(scratch(), 'fraction.jsonl');
  const { size: S } = genTranscript(file, { blocks: 40, seed: 5 });
  const pool = createTranscriptPool({ size: 1 });
  const bad = [];
  try {
    for (const o of [{ offset: S - 1000.5 }, { offset: S - 300_000.5 }, { offset: S - 0.5 }]) {
      const d = differs(inline(file, o), await viaPool(pool.readPage(file, o)));
      if (d) bad.push(`${JSON.stringify(o)}: ${d}`);
    }
  } finally { await pool.close(); }
  assert.deepEqual(bad, []);
});
