'use strict';
// The copy an archived session keeps: what one is believed for, and that a copy which fails leaves the one that was there.
const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const zlib = require('node:zlib');
const { holdsAll, keepCopy } = require('../lib/archive-copy');

const CAP = 32 * 1024 * 1024;
function dir(t) {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'archive-copy-'));
  t.after(() => fs.rmSync(d, { recursive: true, force: true }));
  return (name, body) => { const f = path.join(d, name); if (body !== undefined) fs.writeFileSync(f, body); return f; };
}
const lines = (n, from = 1) => Array.from({ length: n }, (_, i) => `{"n":${from + i},"text":"word ${from + i}"}\n`).join('');
/** node:fs, with another open() for its promises. */
const fsOpening = (open) => Object.create(fs, { promises: { value: Object.create(fs.promises, { open: { value: open } }) } });
/** node:fs, with every file that is opened for writing given to [spoil] first. */
const fsWith = (spoil) => fsOpening(async (...a) => { const h = await fs.promises.open(...a); if (/w/.test(String(a[1]))) spoil(h, a[0]); return h; });

test('a copy holds the original when it is the same, or goes on after it, and for nothing else', async (t) => {
  const f = dir(t);
  const big = crypto.randomBytes(3 * 1024 * 1024 + 17);   // more than one piece
  const other = Buffer.from(big); other[2 * 1024 * 1024 + 5] ^= 1;
  const orig = f('o', big);
  const cases = { same: [big, true], longer: [Buffer.concat([big, Buffer.from('more')]), true], shorter: [big.subarray(0, big.length - 1), false],
    'one byte is another': [other, false], empty: ['', false], 'one zero byte': ['\0', false] };
  for (const [what, [body, yes]] of Object.entries(cases)) {
    const got = await holdsAll(f('c', body), orig);
    assert.equal(!!got, yes, what);
    if (yes) assert.deepEqual([got.size, got.ino], [big.length, fs.statSync(orig).ino], 'the stat of what was read');
    assert.equal(!!await holdsAll(f('c'), f('o.gz', zlib.gzipSync(big)), { packed: true }), yes, `${what}, the original packed`);
  }
  assert.equal(await holdsAll(f('nowhere'), orig), null);
  assert.equal(await holdsAll(orig, f('nowhere')), null);
  fs.symlinkSync(orig, f('link'));
  assert.equal(await holdsAll(f('link'), orig), null, 'a link is not followed');
  const gz = zlib.gzipSync(big);
  assert.equal(await holdsAll(orig, f('cut.gz', gz.subarray(0, gz.length - 9)), { packed: true }), null, 'a damaged packed one is not held');
  assert.ok(await holdsAll(f('c', 'x'), f('nothing', '')), 'nothing is held by anything');
});

test('an original that is written while it is compared is not held', async (t) => {
  const f = dir(t);
  const body = lines(1000);
  const orig = f('o', body); const copy = f('c', body);
  const open = async (...a) => { const h = await fs.promises.open(...a); if (a[0] === orig) { const { read } = h; h.read = (...b) => { h.read = read; fs.appendFileSync(orig, 'a word more\n'); return read.apply(h, b); }; } return h; };
  assert.equal(await holdsAll(copy, orig, { fs: fsOpening(open) }), null);
});

test('whole, or the last whole lines over the cap; what is left behind of an earlier try does not matter', async (t) => {
  const f = dir(t);
  const src = f('src', lines(1000)); const dst = f('dst');
  f('dst.tmp', 'x'.repeat(90_000));   // a kill in the middle
  const size = fs.statSync(src).size;
  assert.deepEqual(await keepCopy(src, dst, { cap: CAP }), { bytes: size, truncated: false, srcSize: size });
  assert.equal(fs.readFileSync(dst, 'utf8'), lines(1000));
  const cut = await keepCopy(src, dst, { cap: 5000 });
  const got = fs.readFileSync(dst, 'utf8');
  assert.deepEqual([cut.truncated, cut.bytes, cut.srcSize], [true, got.length, size]);
  assert.ok(got.length <= 5000 && got.startsWith('{"n":') && lines(1000).endsWith(got), got.slice(0, 40));
  assert.deepEqual(await keepCopy(f('none', ''), f('dst2'), { cap: CAP }), { bytes: 0, truncated: false, srcSize: 0 });
  const packed = f('src.gz', zlib.gzipSync(fs.readFileSync(src)));
  assert.equal((await keepCopy(packed, f('dst3'), { cap: CAP, packed: true })).bytes, size);
  assert.equal(fs.readFileSync(f('dst3'), 'utf8'), lines(1000));
  assert.deepEqual(fs.readdirSync(path.dirname(dst)).filter((n) => /tmp|unpacked/.test(n)), []);
});

test('a copy that fails leaves the one that was there: full disk, a disk that forgets, an original that is gone or shorter', async (t) => {
  const f = dir(t);
  const src = f('src', lines(2000)); const dst = f('dst', lines(500));
  const enospc = () => Object.assign(new Error('ENOSPC: no space left on device, write'), { code: 'ENOSPC' });
  const spoils = {
    'full after a part of it': [(h) => { let n = 0; const { write } = h; h.write = (b, off, len, at) => { if (n++) throw enospc(); return write.call(h, b, off, Math.min(len, 1000), at); }; }, /ENOSPC/],
    'full when it is put to the disk': [(h) => { h.sync = async () => { throw enospc(); }; }, /ENOSPC/],
    'it says that it wrote more than it did': [(h) => { const { write } = h; h.write = async (b, off, len, at) => { await write.call(h, b, off, len - 7, at); return { bytesWritten: len }; }; }, /not what was read/],
  };
  for (const [what, [spoil, why]] of Object.entries(spoils)) {
    await assert.rejects(keepCopy(src, dst, { cap: CAP, fs: fsWith(spoil) }), why, what);
    assert.equal(fs.readFileSync(dst, 'utf8'), lines(500), what);
    assert.ok(!fs.existsSync(`${dst}.tmp`), what);
  }
  await assert.rejects(keepCopy(f('gone'), dst, { cap: CAP }), /ENOENT/);
  const gz = zlib.gzipSync(lines(2000));
  await assert.rejects(keepCopy(f('cut.gz', gz.subarray(0, 900)), dst, { cap: CAP, packed: true }), /unexpected end/);
  const less = await keepCopy(f('less', lines(400)), dst, { cap: CAP });
  assert.deepEqual([less.kept, less.bytes], [true, lines(500).length]);
  assert.equal(fs.readFileSync(dst, 'utf8'), lines(500));
  // A write that takes a part of it at a time is no failure.
  await keepCopy(src, dst, { cap: CAP, fs: fsWith((h) => { const { write } = h; h.write = (b, off, len, at) => write.call(h, b, off, Math.min(len, 777), at); }) });
  assert.equal(fs.readFileSync(dst, 'utf8'), lines(2000));
});

test('a session that goes on writing: the copy is the beginning of the original, and the next one has the rest', async (t) => {
  const f = dir(t);
  const src = f('src', lines(5000)); const dst = f('dst');
  let n = 5000;
  const going = setInterval(() => fs.appendFileSync(src, lines(1, ++n)), 1);
  const first = await keepCopy(src, dst, { cap: CAP });
  clearInterval(going);
  fs.appendFileSync(src, lines(3, n + 1));
  assert.ok(fs.readFileSync(src).subarray(0, first.bytes).equals(fs.readFileSync(dst)));
  assert.equal(await holdsAll(dst, src), null);
  assert.ok(fs.statSync(src).size > first.srcSize, 'which is how one sees that there is more');
  await keepCopy(src, dst, { cap: CAP });
  assert.ok(await holdsAll(dst, src));
});
