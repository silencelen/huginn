'use strict';
// The reverse read window never makes one allocation past WINDOW_MAX_BYTES, however
// large the file or whatever offsets a request carries.
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const tr = require('../lib/transcript');

const CAP = 64 * 1024 * 1024;
const T = '2026-07-27T08:00:00.000Z';

function sparse(sizeBytes, tailRecords) {
  const p = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'trcap-')), 's.jsonl');
  fs.writeFileSync(p, '');
  fs.truncateSync(p, sizeBytes);
  fs.appendFileSync(p, '\n' + tailRecords.map((r) => JSON.stringify(r)).join('\n') + '\n');
  return p;
}
const recs = (n) => Array.from({ length: n }, (_, i) => ({ type: 'user', message: { content: 'msg ' + i }, timestamp: T, isSidechain: false }));

function recordAllocs(fn) {
  const sizes = [];
  const a = Buffer.allocUnsafe, b = Buffer.alloc;
  Buffer.allocUnsafe = (n, ...r) => { sizes.push(n); return a.call(Buffer, n, ...r); };
  Buffer.alloc = (n, ...r) => { sizes.push(n); return b.call(Buffer, n, ...r); };
  try { return { result: fn(), sizes }; } finally { Buffer.allocUnsafe = a; Buffer.alloc = b; }
}

test('200 MB sparse file: tail returns the last lines, no allocation over the cap', () => {
  const p = sparse(200 * 1024 * 1024, recs(20));
  const { result, sizes } = recordAllocs(() => tr.readTranscript(p));
  assert.ok(result.events.length >= 12);
  assert.strictEqual(result.events[result.events.length - 1].text, 'msg 19');
  assert.ok(Math.max(...sizes) <= CAP, 'largest allocation ' + Math.max(...sizes));
});

test('one line longer than the cap: defined result, no allocation over the cap, no throw', () => {
  const p = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'trcap-')), 's.jsonl');
  fs.writeFileSync(p, '');
  fs.truncateSync(p, CAP + 5 * 1024 * 1024); // one unterminated giant line of NULs
  const { result, sizes } = recordAllocs(() => tr.readTranscript(p));
  assert.deepStrictEqual(result.events, []);
  assert.ok(result.truncated);
  assert.ok(Math.max(...sizes) <= CAP, 'largest allocation ' + Math.max(...sizes));
});

test('hostile offsets/until: past the end, negative, huge, offset 0 on a big file', () => {
  const p = sparse(200 * 1024 * 1024, recs(3));
  const size = fs.statSync(p).size;
  const cases = [
    { offset: size + 10 }, { offset: -5 }, { offset: Number.MAX_SAFE_INTEGER },
    { offset: 0 }, { offset: 1 }, { until: Number.MAX_SAFE_INTEGER }, { until: -1 },
    { offset: 0, until: size }, { until: size },
  ];
  for (const c of cases) {
    const { sizes } = recordAllocs(() => tr.readTranscript(p, c));
    assert.ok(!sizes.length || Math.max(...sizes) <= CAP, JSON.stringify(c) + ' allocated ' + Math.max(...sizes));
  }
});

test('resuming from offset 0 on a big file still returns the newest records', () => {
  const p = sparse(150 * 1024 * 1024, recs(5));
  const r = tr.readTranscript(p, { offset: 0 });
  assert.strictEqual(r.events[r.events.length - 1].text, 'msg 4');
  assert.strictEqual(r.nextOffset, fs.statSync(p).size);
});
