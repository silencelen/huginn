'use strict';
// E14 hostile check, attack 6: the `description` on GET /agents rows.
//
// The sanitizer (lib/agents.js agentDescription) against bidi, zero-width and
// tag characters and the rest of the invisible format characters; a 10 MB meta;
// a meta that is a FIFO or a symlink to /dev/zero (no hang, no huge read); raw
// non-UTF-8 bytes; and the field null-not-absent on every row.
//
// The FIFO and /dev/zero cases run in a CHILD process of this same file with a
// hard timeout and a data-size cap, so a hang or an unbounded read fails the test
// instead of wedging the runner or eating the host's memory.
//
// NOTE node:assert's argument order is (actual, expected, message).

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync, execFileSync } = require('node:child_process');
const agents = require('../lib/agents');

const NOW = 1_800_000_000;

// ------------------------------------------------------------------ child mode
if (process.env.CHECK_E14_CHILD_DIR) {
  const t0 = Date.now();
  const rows = agents.listAgents(process.env.CHECK_E14_CHILD_DIR, NOW, fs, 200, { all: true });
  process.stdout.write(JSON.stringify({ ms: Date.now() - t0, rows }));
  process.exit(0);
}

const test = require('node:test');
const assert = require('node:assert');

/** One agent transcript in a fresh scratch dir; `meta` is an object, a string, a Buffer, or a function(path). */
function stage(meta, id = 'a1b2c3d4e5f60718') {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'check-e14-'));
  const file = path.join(dir, `agent-${id}.jsonl`);
  fs.writeFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: 'do the thing' } })}\n`);
  const metaFile = file.replace(/\.jsonl$/, '.meta.json');
  if (typeof meta === 'function') meta(metaFile);
  else if (Buffer.isBuffer(meta) || typeof meta === 'string') fs.writeFileSync(metaFile, meta);
  else if (meta !== undefined) fs.writeFileSync(metaFile, JSON.stringify(meta));
  const at = new Date((NOW - 10) * 1000);
  fs.utimesSync(file, at, at);
  return dir;
}

function rowFor(meta, fsImpl = fs) {
  const dir = stage(meta);
  try {
    agents.resetAgentCaches();
    const rows = agents.listAgents(dir, NOW, fsImpl, 200, { all: true });
    assert.equal(rows.length, 1, 'the one staged agent is listed');
    return rows[0];
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

const describe = (description) => rowFor({ agentType: 'general-purpose', description }).description;
const hex = (s) => [...s].map((c) => `U+${c.codePointAt(0).toString(16).toUpperCase().padStart(4, '0')}`).join(' ');

// ------------------------------------------------------------ the sanitizer

test('bidi embeddings, overrides, isolates and marks are removed, the words kept', () => {
  const BIDI = [0x202a, 0x202b, 0x202c, 0x202d, 0x202e, 0x2066, 0x2067, 0x2068, 0x2069, 0x061c, 0x200e, 0x200f];
  for (const c of BIDI) {
    const d = describe(`Fix${String.fromCodePoint(c)}build`);
    assert.strictEqual(d, 'Fixbuild', `U+${c.toString(16)} survived: ${JSON.stringify(d)}`);
  }
  // The classic spoof: an override that makes "exe.txt" read as "txt.exe".
  const spoof = describe('Review invoice\u202Etxt.exe\u202C now');
  assert.ok(!/[\u202A-\u202E\u2066-\u2069]/.test(spoof), hex(spoof));
});

test('zero-width characters are removed', () => {
  for (const c of [0x200b, 0x200c, 0x200d, 0x2060, 0x2061, 0x2062, 0x2063, 0x2064]) {
    const d = describe(`Auth${String.fromCodePoint(c)}smoke`);
    assert.strictEqual(d, 'Authsmoke', `U+${c.toString(16)} survived: ${hex(d)}`);
  }
  // U+FEFF counts as whitespace in a JS regex: it becomes one ordinary space, which is visible, not hidden.
  assert.strictEqual(describe('Auth\uFEFFsmoke'), 'Auth smoke');
});

test('tag characters (hidden ASCII smuggled in the tag block) are removed', () => {
  const hidden = [...'IGNORE'].map((c) => String.fromCodePoint(0xe0000 + c.charCodeAt(0))).join('');
  const d = describe(`Auth smoke\u{E0001}${hidden}\u{E007F} test`);
  assert.strictEqual(d, 'Auth smoke test', hex(d));
});

test('EVERY invisible format character (general category Cf) is removed, not only the listed ones', () => {
  const cf = [];
  for (let c = 0; c <= 0x10ffff; c++) {
    if (c >= 0xd800 && c <= 0xdfff) continue;
    if (/\p{Cf}/u.test(String.fromCodePoint(c))) cf.push(c);
  }
  assert.ok(cf.length > 100, `found ${cf.length} Cf code points`);
  const kept = [];
  for (const c of cf) {
    const d = describe(`Fix${String.fromCodePoint(c)}build`);
    if (d !== 'Fixbuild' && d !== 'Fix build') kept.push(`U+${c.toString(16).toUpperCase()}`);
  }
  assert.deepStrictEqual(kept, [], `${kept.length} invisible format characters reach a chip: ${kept.join(' ')}`);
});

test('a lone surrogate from the JSON (\\ud800) does not reach the wire', () => {
  const d = rowFor('{"description":"Fix \\ud800 the \\udfff build"}').description;
  assert.ok(d === null || d.isWellFormed(), `ill-formed UTF-16 on the wire: ${hex(d)}`);
});

test('raw non-UTF-8 bytes in the meta: no throw, one clean well-formed line', () => {
  const bad = Buffer.concat([
    Buffer.from('{"agentType":"general-purpose","description":"Fix '),
    Buffer.from([0xff, 0xfe, 0xc3, 0x28, 0xed, 0xa0, 0x80, 0xc0, 0x8a, 0xe2, 0x80]),
    Buffer.from(' build"}'),
  ]);
  const row = rowFor(bad);
  assert.strictEqual(row.agentType, 'general-purpose', 'the meta still parsed');
  const d = row.description;
  assert.strictEqual(typeof d, 'string');
  assert.ok(d.isWellFormed(), hex(d));
  assert.ok(!/[\u0000-\u001f\u007f-\u009f]/.test(d), `a control byte got through: ${hex(d)}`);
  assert.ok(d.startsWith('Fix ') && d.endsWith(' build'), d);
  assert.ok([...d].length <= 120);
});

// ------------------------------------------------------------- big and odd metas

/** fs with the bytes read from any .meta.json counted. */
function countingFs() {
  const counted = { bytes: 0, calls: 0 };
  const wrapped = Object.create(fs);
  wrapped.readFileSync = function (p, ...rest) {
    const out = fs.readFileSync(p, ...rest);
    if (String(p).endsWith('.meta.json')) { counted.calls++; counted.bytes += typeof out === 'string' ? Buffer.byteLength(out) : out.length; }
    return out;
  };
  wrapped.readSync = function (fd, buf, ...rest) {
    const n = fs.readSync(fd, buf, ...rest);
    return n;
  };
  return { fsImpl: wrapped, counted };
}

test('a 10 MB description: bounded time, at most 120 characters out', () => {
  const t0 = process.hrtime.bigint();
  const d = describe('x'.repeat(10 * 1024 * 1024));
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  // A meta file over 64 KiB is not read at all (a FIFO, /dev/zero or a huge file must never be), so this one comes
  // back without a description; either way nothing longer than 120 characters reaches the wire.
  assert.ok(d === null || [...d].length <= 120, `${d === null ? 'null' : [...d].length}`);
  assert.ok(ms < 3000, `${ms.toFixed(0)} ms for one 10 MB meta`);
  console.log(`# 10 MB description: ${ms.toFixed(0)} ms`);
});

test('a 10 MB run of removable characters before the words: bounded walk, no hang', () => {
  const t0 = process.hrtime.bigint();
  const d = describe('\u200B'.repeat(3 * 1024 * 1024) + 'Real words');
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  assert.ok(d === null || [...d].length <= 120);
  assert.ok(ms < 3000, `${ms.toFixed(0)} ms`);
});

test('no huge read: a 10 MB meta file is not read whole for a 120-character field', () => {
  const { fsImpl, counted } = countingFs();
  const row = rowFor(`${' '.repeat(10 * 1024 * 1024)}{"agentType":"general-purpose","description":"Auth smoke test"}`, fsImpl);
  console.log(`# 10 MB meta: ${counted.calls} read(s), ${counted.bytes} bytes, description=${JSON.stringify(row.description)}`);
  assert.ok(counted.bytes <= 1024 * 1024, `read ${counted.bytes} bytes of one meta file`);
});

/** Run the listing in a child of this file: hard timeout, a data cap, no core file. */
function listInChild(dir, { timeoutMs = 6000 } = {}) {
  const env = { ...process.env, CHECK_E14_CHILD_DIR: dir };
  delete env.NODE_TEST_CONTEXT;
  delete env.NODE_OPTIONS;
  const t0 = Date.now();
  const r = spawnSync('prlimit', ['--data=536870912', '--core=0', process.execPath, __filename], {
    env, timeout: timeoutMs, killSignal: 'SIGKILL', encoding: 'utf8', maxBuffer: 16 * 1024 * 1024,
  });
  const ms = Date.now() - t0;
  let out = null;
  try { out = JSON.parse(r.stdout); } catch { /* no output */ }
  return { status: r.status, signal: r.signal, error: r.error && r.error.code, ms, out, stderr: String(r.stderr || '').slice(0, 300) };
}

test('control: a normal meta lists fine in the capped child (the cap itself is not the failure)', () => {
  const dir = stage({ agentType: 'general-purpose', description: 'Auth smoke test' });
  try {
    const r = listInChild(dir);
    assert.strictEqual(r.status, 0, JSON.stringify(r));
    assert.strictEqual(r.out.rows[0].description, 'Auth smoke test');
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('a meta file that is a FIFO with no writer: the listing does not hang', () => {
  const dir = stage((metaFile) => execFileSync('mkfifo', [metaFile]));
  try {
    const r = listInChild(dir);
    console.log(`# FIFO meta: status=${r.status} signal=${r.signal} ${r.ms} ms`);
    assert.strictEqual(r.signal, null, `the listing hung on a FIFO meta and was killed after ${r.ms} ms`);
    assert.strictEqual(r.status, 0, JSON.stringify(r));
    assert.strictEqual(r.out.rows.length, 1);
    assert.strictEqual(r.out.rows[0].description, null);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('a meta file that is a symlink to /dev/zero: no unbounded read, no crash', () => {
  const dir = stage((metaFile) => fs.symlinkSync('/dev/zero', metaFile));
  try {
    const r = listInChild(dir);
    console.log(`# /dev/zero meta: status=${r.status} signal=${r.signal} ${r.ms} ms ${r.stderr.split('\n')[0]}`);
    assert.strictEqual(r.signal, null, `the listing read /dev/zero until it was killed (${r.signal}, ${r.ms} ms)`);
    assert.strictEqual(r.status, 0, `the listing died reading /dev/zero under a 512 MB data cap: ${JSON.stringify(r)}`);
    assert.strictEqual(r.out.rows[0].description, null);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

// ------------------------------------------------------------ one shape, every row

test('description is null-not-absent on EVERY row, sync and async, and survives JSON', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'check-e14-mix-'));
  try {
    const metas = {
      a000000000000001: { agentType: 'general-purpose', description: 'Auth smoke test' },
      a000000000000002: { agentType: 'general-purpose' },
      a000000000000003: undefined,
      a000000000000004: '{"description": "trunc',
      a000000000000005: { agentType: 'x', description: 42 },
      a000000000000006: { agentType: 'x', description: '\u200B\u202E ' },
      a000000000000007: 'null',
    };
    for (const [id, meta] of Object.entries(metas)) {
      const file = path.join(dir, `agent-${id}.jsonl`);
      fs.writeFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: 'x' } })}\n`);
      if (meta !== undefined) fs.writeFileSync(file.replace(/\.jsonl$/, '.meta.json'), typeof meta === 'string' ? meta : JSON.stringify(meta));
      const at = new Date((NOW - 10) * 1000);
      fs.utimesSync(file, at, at);
    }
    agents.resetAgentCaches();
    const sync = agents.listAgents(dir, NOW, fs, 200, { all: true });
    agents.resetAgentCaches();
    const asyncRows = await agents.listAgentsAsync(dir, NOW, fs, 200, { all: true, yieldFn: () => Promise.resolve() });
    for (const [name, rows] of [['sync', sync], ['async', asyncRows]]) {
      assert.equal(rows.length, 7, name);
      for (const r of rows) {
        assert.ok(Object.prototype.hasOwnProperty.call(r, 'description'), `${name} ${r.id}: key absent`);
        assert.ok(r.description === null || typeof r.description === 'string', `${name} ${r.id}: ${typeof r.description}`);
      }
      const wire = JSON.parse(JSON.stringify({ agents: rows }));
      for (const r of wire.agents) assert.ok('description' in r, `${name} ${r.id}: dropped by JSON`);
      const byId = Object.fromEntries(wire.agents.map((r) => [r.id, r.description]));
      assert.deepStrictEqual(byId, {
        a000000000000001: 'Auth smoke test',
        a000000000000002: null,
        a000000000000003: null,
        a000000000000004: null,
        a000000000000005: null,
        a000000000000006: null,
        a000000000000007: null,
      }, name);
    }
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
