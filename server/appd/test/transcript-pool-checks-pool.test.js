'use strict';
// E8 hostile check (untracked): lib/transcript-pool against the inline reader.
//
// Attack 1 (parity, pool level): every option shape the four routes can hand
// readTranscript, plus peerIds, over generated transcripts (multibyte text, a
// record bigger than the 64 MiB window, CRLF, a partial last line): readPage and
// a forced reader-thread read must give readTranscript's page, or fail where it
// throws, with a 500 naming the same code.
// Attack 5 (the inline/threads split): the 1 MiB edge, offset past the end, and a
// file that grows between the pool's size check and the read.
//
// Synthetic files in a temp dir; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { performance } = require('node:perf_hooks');

const { readTranscript } = require('../lib/transcript');
const { createTranscriptPool, pageOptions, INLINE_MAX_BYTES } = require('../lib/transcript-pool');
const { genTranscript, textOf, rng } = require('./transcript-pool-checks-gen');

const MiB = 1024 * 1024;
const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
const scratch = () => { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'e8pool-')); dirs.push(d); return d; };

function inline(file, opts) {
  try { return { ok: JSON.stringify(readTranscript(file, pageOptions(opts))) }; } catch (e) { return { err: e }; }
}
async function viaPool(p) {
  try { return { ok: JSON.stringify(await p) }; } catch (e) { return { err: e }; }
}
const show = (o) => JSON.stringify(o, (k, v) => (v instanceof Map ? [...v] : v));

/**
 * Hooks the size check of [file] (`fs.statSync` or `fs.promises.stat`, whichever the reader makes) to run [act] once,
 * right after that stat and before the read it decides. (Restated 2026-12-09, when the inline page moved its read
 * off the loop and its check to `fs.promises.stat`: attacks 5b and 5c pinned "between the check and the read", not
 * the synchronous stat.)
 */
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

/** '' when the pool's outcome is the inline reader's; else what differs. */
function differs(want, got) {
  if (want.ok !== undefined) {
    if (got.err) return `inline answered, pool failed: ${got.err.status} ${got.err.message}`;
    return want.ok === got.ok ? '' : `page differs (${want.ok.length} vs ${got.ok.length} chars)`;
  }
  if (!got.err) return `inline threw ${want.err.code || want.err.name}, pool answered`;
  const word = String(want.err.code || want.err.name);
  if (got.err.status !== 500 || !got.err.message.includes(word)) {
    return `inline threw ${word}, pool said ${got.err.status} ${got.err.message}`;
  }
  return '';
}

function casesFor({ size: S, starts: R }) {
  const pick = (f) => R[Math.max(0, Math.min(R.length - 1, Math.floor(R.length * f)))];
  return [
    {}, { limit: 1 }, { limit: 800 }, { limit: 37 },
    { offset: pick(0.3) }, { offset: pick(0.3) + 7 }, { offset: Math.max(0, S - 2 * MiB) }, { offset: pick(0.95) },
    { until: pick(0.5) }, { until: pick(0.5) + 7 }, { until: pick(0.1), limit: 1 }, { until: pick(0.9), limit: 800 },
    { offset: pick(0.2), until: pick(0.6) }, { offset: pick(0.2), until: pick(0.2) + 300_000 },
    { offset: -1 }, { offset: S + 10 }, { offset: S }, { offset: 0 }, { offset: 0, until: S },
    { until: 0 }, { until: -1 }, { until: S + 100 },
    { peerIds: new Map([[4242, 'peer-session-id']]) }, { until: pick(0.5), peerIds: new Map([[4242, 'peer-session-id']]) },
    { offset: 0.5 }, { until: 12345.5 }, { offset: Number.MAX_SAFE_INTEGER },
  ];
}

test('attack 1: readPage and a reader thread give the inline page for every option shape, on four generated transcripts', async (t) => {
  const dir = scratch();
  const files = [
    ['lf', genTranscript(path.join(dir, 'lf.jsonl'), { blocks: 50, seed: 1 })],
    ['crlf+partial', genTranscript(path.join(dir, 'crlf.jsonl'), { blocks: 30, seed: 2, crlf: true, partialTail: true })],
    ['huge-record', genTranscript(path.join(dir, 'huge.jsonl'), { blocks: 12, seed: 3, hugeAt: 6, hugeBytes: 70 * MiB })],
    ['small', genTranscript(path.join(dir, 'small.jsonl'), { blocks: 6, seed: 4, bigEvery: 0, apiBytes: 20_000, resultBytes: 10_000 })],
  ];
  const names = { lf: 'lf.jsonl', 'crlf+partial': 'crlf.jsonl', 'huge-record': 'huge.jsonl', small: 'small.jsonl' };
  const pool = createTranscriptPool({ size: 2 });
  const bad = [];
  let compared = 0;
  try {
    for (const [name, layout] of files) {
      const file = path.join(dir, names[name]);
      const cases = casesFor(layout);
      for (let i = 0; i < cases.length; i += 6) {
        const group = cases.slice(i, i + 6);
        const got = await Promise.all(group.map(async (c) => {
          const [page, thread] = await Promise.all([viaPool(pool.readPage(file, c)), viaPool(pool.read(file, c))]);
          return { c, page, thread };
        }));
        for (const { c, page, thread } of got) {
          const want = inline(file, c);
          const d1 = differs(want, page);
          const d2 = differs(want, thread);
          compared += 2;
          if (d1) bad.push(`${name} readPage ${show(c)}: ${d1}`);
          if (d2) bad.push(`${name} thread ${show(c)}: ${d2}`);
        }
      }
      t.diagnostic(`${name}: ${layout.size} bytes, ${cases.length} option shapes`);
    }
  } finally { await pool.close(); }
  t.diagnostic(`${compared} pool answers compared`);
  assert.deepEqual(bad, []);
});

test('attack 5a: a live-tail poll exactly at the 1 MiB edge stays on the loop, one byte past it goes to a thread; both are the inline page', async () => {
  const dir = scratch();
  const file = path.join(dir, 'edge.jsonl');
  const { size: S } = genTranscript(file, { blocks: 40, seed: 5 });
  assert.ok(S > 3 * MiB);
  for (const [offset, onThread] of [[S - INLINE_MAX_BYTES, false], [S - INLINE_MAX_BYTES - 1, true], [S, false], [S + 1, true], [S - 1, false]]) {
    const pool = createTranscriptPool({ size: 1 });
    try {
      const got = JSON.stringify(await pool.readPage(file, { offset, limit: 400 }));
      assert.strictEqual(pool.stats().threads > 0, onThread, `offset ${offset} (size ${S}): on a thread?`);
      assert.strictEqual(got, JSON.stringify(readTranscript(file, { offset, limit: 400 })), `offset ${offset}`);
    } finally { await pool.close(); }
  }
});

test('attack 5b: the file grows past 1 MiB between the size check and the inline read: the answer is the inline reader\'s on the grown file', async (t) => {
  const dir = scratch();
  const r = rng(9);
  for (const [label, opts, grow] of [
    ['cold open of a small file', {}, 3 * MiB],
    ['live-tail poll', null, 3 * MiB],
    ['live-tail poll, grows by more than a window', null, 70 * MiB],
  ]) {
    const file = path.join(dir, `grow-${label.length}-${grow}.jsonl`);
    const { size } = genTranscript(file, { blocks: 6, seed: 6, bigEvery: 0, apiBytes: 30_000, resultBytes: 20_000 });
    assert.ok(size < INLINE_MAX_BYTES, `starts small: ${size}`);
    const o = opts || { offset: size - 2000 };
    const pool = createTranscriptPool({ size: 1 });
    const hook = afterSizeCheck(file, () => {
      const line = `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ tool_use_id: 'g', type: 'tool_result', content: textOf(grow, r) }] } })}\n`;
      fs.appendFileSync(file, line);
      fs.appendFileSync(file, `${JSON.stringify({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'after the growth' }] } })}\n`);
    });
    let got;
    const t0 = performance.now();
    try {
      got = JSON.stringify(await pool.readPage(file, o));
    } finally {
      hook.restore();
      await pool.close();
    }
    const took = performance.now() - t0;
    assert.ok(hook.fired(), 'the growth happened between the check and the read');
    t.diagnostic(`${label}: ${Math.round(took)} ms on the loop for a read the check judged small`);
    assert.strictEqual(got, JSON.stringify(readTranscript(file, o)), label);
  }
});

test('attack 5c: the file is replaced by a directory or removed between the check and the read: a clean 500, never a throw of another kind', async () => {
  const dir = scratch();
  for (const how of ['unlink', 'dir']) {
    const file = path.join(dir, `gone-${how}.jsonl`);
    genTranscript(file, { blocks: 4, seed: 7, bigEvery: 0, apiBytes: 10_000, resultBytes: 10_000 });
    const pool = createTranscriptPool({ size: 1 });
    const hook = afterSizeCheck(file, () => {
      fs.unlinkSync(file);
      if (how === 'dir') fs.mkdirSync(file);
    });
    let err = null;
    try { await pool.readPage(file, {}); } catch (e) { err = e; } finally {
      hook.restore();
      await pool.close();
    }
    assert.ok(hook.fired());
    assert.ok(err, `${how}: the read failed`);
    assert.strictEqual(err.status, 500, `${how}: ${err && err.message}`);
    assert.ok(!err.message.includes(dir), `${how}: no path in "${err.message}"`);
  }
});
