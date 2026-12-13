'use strict';
// E8 hostile check (untracked), attack 3: the reader thread's 512 MB heap cap.
//
// A record inside one 64 MiB window whose parse needs more than 512 MB of heap:
// 60 MB of `[],` (twenty million empty arrays) in a `user` record. A history
// page whose window takes it in has to parse it. The claim: that request fails
// cleanly (a 5xx), the daemon and the next request survive, and RSS comes back
// near its baseline once the idle reader threads are gone.
//
// SAFETY: scratch daemons (transcript-pool-checks-harness: scratch dirs, a scratch Claude
// folder, HUGINN_USAGE_CCUSAGE '0', a private tmux socket). The child in the
// first test runs only lib/transcript-pool on a temp file.
require('./no-owner-contact');
require('./tmux-cleanup');

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { startDaemon, wait, rssOf } = require('./transcript-pool-checks-harness');
const { genTranscript } = require('./transcript-pool-checks-gen');

let PORT = 14400 + (process.pid % 40);
const { freePortInBlock } = require('./daemon-port');   // each start moves PORT to a free port of its block
const MiB = 1024 * 1024;
const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });

/** Small turns, the 60 MB record, small turns. Returns where the page after it starts. */
function writeBomb(file, arrays = 20_000_000) {
  genTranscript(file, { blocks: 5, seed: 11, bigEvery: 0, apiBytes: 20_000, resultBytes: 20_000 });
  const head = '{"type":"user","uuid":"bomb","timestamp":"2026-11-20T11:00:00.000Z","message":{"role":"user","content":"a record with a big structured field"},"junk":[';
  const fd = fs.openSync(file, 'a');
  try {
    fs.writeSync(fd, head);
    const chunk = '[],'.repeat(1_000_000);
    for (let i = 0; i < arrays / 1_000_000 - 1; i++) fs.writeSync(fd, chunk);
    fs.writeSync(fd, `${'[],'.repeat(999_999)}[]]}\n`);
  } finally { fs.closeSync(fd); }
  const after = fs.statSync(file).size;
  const tail = path.join(path.dirname(file), 'tail.part');
  genTranscript(tail, { blocks: 3, seed: 12, bigEvery: 0, apiBytes: 20_000, resultBytes: 20_000 });
  fs.appendFileSync(file, fs.readFileSync(tail));
  fs.rmSync(tail);
  return { after, size: fs.statSync(file).size };
}

test('attack 3a (pool, in a child process): a page whose parse needs more than the 512 MB heap fails as one page; the process lives', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'e8heap-')); dirs.push(dir);
  const file = path.join(dir, 'bomb.jsonl');
  const { after: until } = writeBomb(file);
  const code = `
    const { createTranscriptPool } = require(${JSON.stringify(path.join(__dirname, '..', 'lib', 'transcript-pool.js'))});
    const pool = createTranscriptPool({ size: 1 });
    pool.readPage(${JSON.stringify(file)}, { until: ${until}, limit: 800 }).then(
      (p) => console.log('ANSWERED ' + p.events.length + ' events'),
      (e) => console.log('REFUSED ' + e.status + ' ' + e.message),
    ).then(() => new Promise((r) => setTimeout(r, 2000)))
      .then(() => { console.log('ALIVE'); return pool.close(); })
      .then(() => process.exit(0));`;
  const r = spawnSync(process.execPath, ['-e', code], { encoding: 'utf8', timeout: 300_000 });
  const said = `${r.stdout}\n${(r.stderr || '').split('\n').filter((l) => /FATAL|heap|Aborted|ERR_/.test(l)).join('\n')}`;
  assert.strictEqual(r.signal, null, `the process died of ${r.signal}: ${said}`);
  assert.strictEqual(r.status, 0, `the process exited ${r.status}: ${said}`);
  assert.match(r.stdout, /REFUSED 5\d\d|ANSWERED/, said);
  assert.match(r.stdout, /ALIVE/, said);
});

// The thread reads with the main isolate's whole heap (a worker's OOM is process-fatal in Node, so a smaller cap
// protected nothing: it turned a page the inline reader answered into a crash). So this page is ANSWERED, as it was
// inline before the reader moved to threads, or, on a host with less memory, refused cleanly; never a dead daemon.
test('attack 3b (daemon): that page is answered (or refused with a clean 5xx), the daemon and the next request survive, RSS comes back near baseline', async (t) => {
  PORT = await freePortInBlock(14400, PORT, 40);   // another run of this file may hold the block's pick
  const d = await startDaemon({ port: PORT, tag: 'h' });
  try {
    const projects = path.join(d.tmp, 'projects');
    const bombFile = path.join(projects, 'bomb.jsonl');
    const { after: until } = writeBomb(bombFile);
    const plainFile = path.join(projects, 'plain.jsonl');
    const plain = genTranscript(plainFile, { blocks: 30, seed: 13 });
    d.session(`hb_${process.pid}`, bombFile, 'heap-bomb-0000');
    d.session(`hp_${process.pid}`, plainFile, 'heap-plain-0000');
    // Warm the reader threads once, so the baseline holds them as they idle.
    const warm = await d.api(`/v1/sessions/hp_${process.pid}/transcript?until=${plain.starts[200]}`);
    assert.strictEqual(warm.status, 200, warm.text.slice(0, 200));
    await wait(1000);
    const base = rssOf(d.child.pid);
    let page = null;
    let thrown = null;
    try { page = await d.api(`/v1/sessions/hb_${process.pid}/transcript?until=${until}&limit=800`); } catch (e) { thrown = e; }
    await wait(1500);
    const fatal = d.stderr().split('\n').filter((l) => /FATAL|out of memory/.test(l)).join(' | ');
    t.diagnostic(`bomb page: ${page ? `${page.status} ${page.text.slice(0, 160)}` : `no answer (${thrown && thrown.message})`}; `
      + `daemon ${d.alive() ? 'alive' : `GONE (exit ${d.child.exitCode}, signal ${d.child.signalCode})`}; ${fatal}`);
    assert.ok(d.alive(), `the daemon died: exit ${d.child.exitCode}, signal ${d.child.signalCode}; ${fatal}`);
    const answered = page && page.status === 200 && Array.isArray(JSON.parse(page.text).events) && JSON.parse(page.text).events.length > 0;
    const refused = page && page.status >= 500 && page.status < 600;
    assert.ok(answered || refused, `answered with events or a clean 5xx: ${page && page.status} ${page && page.text.slice(0, 120)}`);
    const ping = await d.api('/v1/ping');
    assert.strictEqual(ping.status, 200);
    const next = await d.api(`/v1/sessions/hp_${process.pid}/transcript?until=${plain.starts[150]}`);
    assert.strictEqual(next.status, 200, next.text.slice(0, 200));
    await wait(35_000);   // the idle threads are let go after 30 s
    const settled = rssOf(d.child.pid);
    t.diagnostic(`RSS ${Math.round(base / MiB)} MiB before, ${Math.round(settled / MiB)} MiB once idle`);
    // No more than the old inline reader left behind: measured on this page (12-04), the inline reader settled at
    // +1070 MiB once collected, the reader thread at +273 MiB after it exits (the allocator keeps some pages), so a
    // leak that keeps the thread's heap alive still trips this bound.
    assert.ok(settled <= base + 512 * MiB, `RSS ${Math.round(settled / MiB)} MiB against ${Math.round(base / MiB)} MiB before`);
  } finally {
    await d.stop();
  }
});
