'use strict';
// Train J part 2, J4 check 3: a hostile look at the second J4 fix ("the usage
// sweep passes by a transcript whose given-up read is still out and counts the
// rest; an adopt that cannot read the session registry answers 503").
//
// A FINDING fails on the commit it checks and says what a user meets; a GUARD
// passes on it and pins what the fix must keep. Nothing is timed under 500 ms:
// the tests wait on events (log lines, records) with ceilings many seconds wide.
//
// Two tests stub fs.promises in this process only (the sweep, in process). The
// rest use one daemon with THIS FILE preloaded into it (NODE_OPTIONS --require;
// with J4C3_ROOT set, only the hooks at the bottom run, on the main thread).
// While a gate file exists, through fs.promises only:
//   - hold: every readFile of <claude>/sessions/adopt.json waits until the gate
//     `release` exists (a disk that hangs on Claude Code's session registry);
//   - dir: every readdir of the project folder <claude>/projects/-tmp-j4c3-dir
//     waits until the gate `dir-release` exists (a folder whose listing hangs).
// Scratch folders only; the daemon gets a scratch claude dir, data and state
// dirs and a private tmux socket.
if (process.env.J4C3_ROOT) {
  if (require('node:worker_threads').isMainThread) diskHooks();
  return;
}

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { stopDaemon } = require('./stop-daemon');
const ledgerLib = require('../lib/usageledger');

let PORT = 18400 + (process.pid % 20);   // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const TMUX_SOCK = `huginn-test-j4c3-${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const uuid = (n) => `0f4e0c30-0000-4000-80${String(n).padStart(2, '0')}-${HEX}`;
const S = {
  lead: { name: `j4c3-lead-${process.pid}`, id: uuid(1) },
  adopt: { name: `j4c3-adopt-${process.pid}`, id: uuid(2) },
};
const PROJECT = uuid(7);
const OLD = 'j4c3-name-before';    // the peer name the adopted session registered under first
const NEW = 'j4c3-name-after';     // and the one it registers under after a rename
const MEMO_STALE_MS = 2200;        // NATIVE_REGISTRY_MEMO_MS (2 s) and a margin

const run = { child: null, tmp: null, token: '', out: '', log: '', gates: '', claude: '', proj: '', dir: '', base: 0 };
const openAsks = new Set();
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const ticks = async (n = 10) => { for (let i = 0; i < n; i++) await new Promise((r) => setImmediate(r)); };
const iso = (ms) => new Date(ms).toISOString();
const L = (o) => `${JSON.stringify(o)}\n`;
const usage = (i, o) => ({ input_tokens: i, output_tokens: o, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 });
const user = (ms, content) => L({ type: 'user', timestamp: iso(ms), message: { role: 'user', content } });
const asst = (ms, id, text, u) => L({
  type: 'assistant', timestamp: iso(ms), requestId: `req_j4c3_${id}`,
  message: { id: `msg_j4c3_${id}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text }], usage: u },
});

/** One request on its own connection, never retried; past [ms] unanswered it is { status: 'no answer' }. */
function api(p, { ms = 60_000, method = 'GET', body = null } = {}) {
  return new Promise((resolve) => {
    const t0 = Date.now();
    const ask = { req: null, timer: null };
    const done = (v) => { clearTimeout(ask.timer); openAsks.delete(ask); resolve({ ...v, ms: Date.now() - t0 }); };
    ask.req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method, agent: false,
      headers: { Authorization: `Bearer ${run.token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { text += c; });
      res.on('end', () => { let b = text; try { b = JSON.parse(text); } catch { /* not JSON */ } done({ status: res.statusCode, body: b }); });
      res.on('error', (e) => done({ status: `error ${e.code || e.message}`, body: null }));
    });
    ask.timer = setTimeout(() => ask.req.destroy(new Error('j4c3: no answer')), ms);
    ask.req.on('error', (e) => done({ status: e.message === 'j4c3: no answer' ? 'no answer' : `error ${e.code || e.message}`, body: null }));
    openAsks.add(ask);
    ask.req.end(body ? JSON.stringify(body) : undefined);
  });
}

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }
const gate = (n) => path.join(run.gates, n);
const logLines = () => fs.readFileSync(run.log, 'utf8').split('\n').filter(Boolean);
const said = (s) => run.out.split(s).length - 1;
const rowsOf = (b) => (Array.isArray(b) ? b : ((b && (b.sessions || b.items)) || []));
const todayIn = (b) => (b && b.data && b.data.today ? b.data.today.inputTokens || 0 : 0);
function writeRow(file, sessionId, name) {
  fs.writeFileSync(path.join(run.claude, 'sessions', file), JSON.stringify({
    pid: process.pid, sessionId, name, nameSource: 'user', entrypoint: 'cli', kind: 'interactive', status: 'idle', cwd: '/tmp',
  }));
}
async function until(what, fn, ms = 60_000, every = 250) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`waited ${ms} ms for ${what}`);
    await wait(every);
  }
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4-check3-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude', 'gates', 'projects-home']) fs.mkdirSync(path.join(tmp, d));
  run.claude = path.join(tmp, 'claude');
  run.gates = path.join(tmp, 'gates');
  run.proj = path.join(run.claude, 'projects', '-tmp-j4c3-work');
  run.dir = path.join(run.claude, 'projects', '-tmp-j4c3-dir');
  fs.mkdirSync(run.proj, { recursive: true });
  fs.mkdirSync(run.dir, { recursive: true });
  const t0 = Date.now() - 30 * 60 * 1000;
  const leadFile = path.join(run.proj, `${S.lead.id}.jsonl`);
  fs.writeFileSync(leadFile, user(t0, 'Start.') + asst(t0 + 1000, 'l1', 'Started.', usage(40, 8)));
  fs.mkdirSync(path.join(run.claude, 'sessions'));
  writeRow(`${process.pid}.json`, S.lead.id, 'j4c3proj/lead');
  writeRow('adopt.json', S.adopt.id, OLD);

  fs.mkdirSync(path.join(tmp, 'data', 'projects'), { recursive: true });
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(path.join(tmp, 'data', 'projects', `${PROJECT}.json`), JSON.stringify({
    id: PROJECT, name: 'Check three', slug: 'jfourcheckthree', kind: 'software', status: 'active', cwd: tmp,
    lead: { role: 'lead', name: S.lead.name, claudeName: 'j4c3proj/lead', sessionId: S.lead.id },
    members: [], manifest: { tag: 'jfourcheckthree', rev: 1, sessions: [] },
    createdAt: now, updatedAt: now, rev: 1,
  }, null, 2));
  for (const k of Object.keys(S)) {
    tmux(['new-session', '-d', '-s', S[k].name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
    // Stamped after its session exists, as the hook does: a stamp older than the
    // session's birth is a previous session's state, which the daemon drops.
    fs.writeFileSync(path.join(tmp, 'state', S[k].name), JSON.stringify({
      state: 'idle', sessionId: S[k].id, transcript: k === 'lead' ? leadFile : null, cwd: tmp,
      ts: Math.floor(Date.now() / 1000),
    }));
  }

  run.log = path.join(tmp, 'j4c3.log');
  fs.writeFileSync(run.log, '');
  await startDaemon();
  await until('the sessions to show their state', async () => {
    const rows = rowsOf((await api('/v1/sessions')).body);
    return Object.values(S).every((s) => rows.some((r) => r.name === s.name && r.claudeSessionId === s.id));
  });
});

/** The test daemon on the scratch dirs with this file preloaded; resolves once it answers. */
async function startDaemon() {
  const tmp = run.tmp;
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(18400, PORT);
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: run.claude,
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects-home'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      NODE_OPTIONS: `--require ${__filename}`,
      J4C3_ROOT: run.claude,
      J4C3_LOG: run.log,
      J4C3_GATES: run.gates,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const from = run.out.length;   // nothing of this child is read yet: what it prints starts here
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 300; i++) {
    if ((await api('/v1/ping', { ms: 5000 })).status === 200) break;
    await wait(100);
  }
  await ownDaemon(child, () => run.out.slice(from), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
}

after(async () => {
  for (const g of ['release', 'dir-release']) { try { fs.writeFileSync(gate(g), ''); } catch { /* gone */ } }
  for (const a of openAsks) { clearTimeout(a.timer); a.req.destroy(); }
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD 1 (sweep, a disk that hangs for every file): never more than two reads out at once; a file deleted and one replaced while their given-up reads are out; after the late answers every file is counted once', { timeout: 180_000 }, async (t) => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4c3-every-'));
  const realStat = fs.promises.stat;
  const held = [];
  let out = 0;
  let most = 0;
  let hang = true;
  const answer = (h) => realStat.call(fs.promises, h.p, ...h.a).then((v) => { out -= 1; h.ok(v); }, (e) => { out -= 1; h.no(e); });
  try {
    const proj = path.join(root, '-tmp-j4c3-every');
    fs.mkdirSync(proj, { recursive: true });
    ['a', 'b', 'c', 'd', 'e'].forEach((n, i) => {
      fs.writeFileSync(path.join(proj, `${n}.jsonl`), user(Date.now() - 90_000, 'Every.') + asst(Date.now() - 60_000, `ev${n}`, 'Every.', usage(200 + i, 1)));
    });
    // Every stat of a transcript (the listing's and the scan's) waits until answered here.
    fs.promises.stat = function stat(p, ...a) {
      if (hang && typeof p === 'string' && p.startsWith(root + path.sep) && p.endsWith('.jsonl')) {
        out += 1;
        most = Math.max(most, out);
        return new Promise((ok, no) => { held.push({ p, a, ok, no }); });
      }
      return realStat.call(this, p, ...a);
    };
    const ledger = ledgerLib.emptyLedger();
    const passes = [];
    for (let round = 0; round < 5; round++) {
      const h = round ? held.shift() : null;   // the oldest held read answers, late
      if (h) { await answer(h); await ticks(); }
      // As sweepUsage: no pass starts while two given-up reads are out.
      if (ledgerLib.stuckReads() < ledgerLib.STUCK_OUT_MAX) {
        const r = await ledgerLib.sweep(ledger, [root], { readMs: 1000 });
        passes.push(`${(r.gaveUp || []).length}/${(r.skipped || []).length}${r.ended ? '/ended' : ''}`);
      } else passes.push('none');
    }
    // While reads are still out: one file is deleted, one replaced by a new file (a new inode).
    const [gone, swapped] = held.map((h) => h.p);
    if (gone) fs.rmSync(gone);
    if (swapped) {
      fs.writeFileSync(`${swapped}.part`, asst(Date.now() - 30_000, 'swapped', 'Swapped.', usage(777, 1)));
      fs.renameSync(`${swapped}.part`, swapped);
    }
    hang = false;
    for (const h of held.splice(0)) await answer(h);
    await until('every given-up read to settle', async () => { await ticks(); return ledgerLib.stuckReads() === 0; }, 20_000, 100);
    const r = await ledgerLib.sweep(ledger, [root], { readMs: 1000 });
    const again = await ledgerLib.sweep(ledger, [root], { readMs: 1000 });
    const clean = ledgerLib.emptyLedger();
    await ledgerLib.sweep(clean, [root], {});
    t.diagnostic(`passes ${passes.join(' ')}; most out at once ${most}; deleted ${gone && path.basename(gone)}, replaced ${swapped && path.basename(swapped)}`);
    assert.ok(most <= ledgerLib.STUCK_OUT_MAX, `at most ${ledgerLib.STUCK_OUT_MAX} reads out at once, saw ${most}`);
    assert.deepEqual([r.gaveUp, r.skipped, again.gaveUp, again.skipped], [undefined, undefined, undefined, undefined], 'nothing left out once the reads answered');
    assert.deepEqual(ledgerLib.summarize(ledger), ledgerLib.summarize(clean), 'every file counted once');
    for (const f of Object.keys(clean.files)) assert.equal(ledger.files[f] && ledger.files[f].offset, clean.files[f].offset, f);
  } finally {
    hang = false;
    fs.promises.stat = realStat;
    for (const h of held.splice(0)) await answer(h);
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('FINDING 2 (sweep, ended): a pass that stops at two given-up reads names fewer transcripts than it leaves out, so "N transcripts are left out" counts too few', { timeout: 120_000 }, async (t) => {
  // sweep's own contract: gaveUp names "every file or folder given up: a read
  // unanswered past [readMs], or none started once STUCK_OUT_MAX given-up reads
  // were out". It names the first file not started and none after it, and
  // sweepUsage words its length as how many transcripts are left out.
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4c3-ended-'));
  const realOpen = fs.promises.open;
  const held = [];
  try {
    const proj = path.join(root, '-tmp-j4c3-ended');
    fs.mkdirSync(proj, { recursive: true });
    const files = ['a', 'b', 'c', 'd', 'e'].map((n, i) => {
      const f = path.join(proj, `${n}.jsonl`);
      fs.writeFileSync(f, asst(Date.now() - 60_000, `en${n}`, 'Ended.', usage(100 + i, 1)));
      return f;
    });
    // Every open of a transcript never answers here (its stat does): a disk that hangs on reads.
    fs.promises.open = function open(p, ...a) {
      if (typeof p === 'string' && p.startsWith(root + path.sep)) return new Promise((ok, no) => { held.push({ p, a, ok, no }); });
      return realOpen.call(this, p, ...a);
    };
    const ledger = ledgerLib.emptyLedger();
    const r = await ledgerLib.sweep(ledger, [root], { readMs: 1000 });
    fs.promises.open = realOpen;
    const leftOut = files.filter((f) => !ledger.files[f]).sort();
    const named = [...(r.gaveUp || []), ...(r.skipped || [])].sort();
    t.diagnostic(`ended ${r.ended}; named ${JSON.stringify(named.map((f) => path.basename(f)))}; left out ${JSON.stringify(leftOut.map((f) => path.basename(f)))}`);
    assert.equal(r.ended, true, 'the pass stopped at two given-up reads');
    assert.deepEqual(named, leftOut, `the pass names ${named.length} transcripts as left out; ${leftOut.length} are`);
  } finally {
    fs.promises.open = realOpen;
    for (const h of held.splice(0)) realOpen.call(fs.promises, h.p, ...h.a).then(h.ok, h.no);
    await until('the late opens to settle', async () => { await ticks(); return ledgerLib.stuckReads() === 0; }, 20_000, 100);
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('FINDING 3 (adopt, stale registry row): a session renamed just before the registry reads hang is adopted under the name it gave up, answered 201', async (t) => {
  // nativeRegistryEntry answers a row from the last registry read it had, however
  // old, when no fresh read can be had (readNativeRegistryAsync gives its memo
  // back past the bound), and the adopt route records that row's name as the
  // member's Claude name (claudeNameNative true): the 503 covers only a row that
  // is missing. The member carries an address its session no longer holds.
  await wait(MEMO_STALE_MS);
  const listed = rowsOf((await api('/v1/sessions')).body).find((x) => x.name === S.adopt.name);   // a fresh read: the row says OLD
  fs.writeFileSync(gate('hold'), '');           // the disk hangs on the registry from here
  writeRow('adopt.json', S.adopt.id, NEW);      // the session renames itself: the row on disk says NEW
  await wait(MEMO_STALE_MS);
  const r = await api(`/v1/projects/${PROJECT}/members`, { method: 'POST', body: { role: 'firmware', name: S.adopt.name } });
  const m = r.body && r.body.member;
  t.diagnostic(`listed peerName ${listed && listed.peerName}; adopt ${r.status}: ${JSON.stringify(m || r.body)}; holds ${logLines().filter((l) => l === 'hold').length}`);
  fs.writeFileSync(gate('release'), '');
  assert.ok(r.status === 503 || (m && m.claudeName === NEW),
    `adopted as ${m && m.claudeName} (claudeNameNative ${m && m.claudeNameNative}) though the registry could not be read and its row says ${NEW}`);
});

test('FINDING 4 (usage, a folder that never lists): /v1/usage says "a transcript is left out" while every transcript in the folder is', { timeout: 300_000 }, async (t) => {
  // A folder whose listing was given up (or passed by) is one entry of gaveUp or
  // skipped, and sweepUsage words every entry as a transcript.
  run.base = said('sweep gave up at');
  fs.writeFileSync(gate('dir'), '');
  const now = Date.now();
  [1111, 2222, 3333].forEach((n, i) => {
    fs.writeFileSync(path.join(run.dir, `${uuid(20 + i)}.jsonl`), user(now - 60_000, 'Folder.') + asst(now - 50_000 + i, `dir${i}`, 'Folder.', usage(n, 1)));
  });
  await until('a sweep to give the folder up', async () => { await api('/v1/usage'); return said('sweep gave up at') > run.base; }, 150_000, 500);
  let r;
  await until('the error to be set', async () => { r = await api('/v1/usage'); return !!(r.body && r.body.error); }, 30_000, 250);
  const e = String(r.body.error);
  const m = /^(a|\d+) transcripts? (?:is|are) left out/.exec(e);
  const n = m ? (m[1] === 'a' ? 1 : Number(m[1])) : NaN;
  t.diagnostic(`/v1/usage: stale ${r.body.stale}, error ${JSON.stringify(e)}; dir holds ${logLines().filter((l) => l === 'dir-held').length}`);
  assert.ok(/folder/i.test(e) || n >= 3, `the error says ${JSON.stringify(e)} while all 3 transcripts of the folder are left out`);
});

test('GUARD 5 (usage, the folder comes back): while it is out the rest are counted and the log names it twice, not per pass; after the late answer the next pass counts its transcripts once and /v1/usage is fresh', { timeout: 300_000 }, async (t) => {
  if (!fs.existsSync(gate('dir'))) {
    run.base = said('sweep gave up at');
    fs.writeFileSync(gate('dir'), '');
    await until('a sweep to give the folder up', async () => { await api('/v1/usage'); return said('sweep gave up at') > run.base; }, 150_000, 500);
  }
  const before0 = todayIn((await api('/v1/usage')).body);
  fs.writeFileSync(path.join(run.proj, `${uuid(30)}.jsonl`), user(Date.now() - 20_000, 'Rest.') + asst(Date.now() - 10_000, 'rest1', 'Rest.', usage(4242, 2)));
  let r;
  await until('the transcript outside the folder to be counted', async () => { r = await api('/v1/usage'); return todayIn(r.body) >= before0 + 4242; }, 60_000, 500);
  for (let i = 0; i < 5; i++) { r = await api('/v1/usage'); await wait(1000); }
  const outStale = r.body.stale;
  const outError = r.body.error;
  const lines = said('sweep gave up at') - run.base;
  const counted = todayIn(r.body);
  fs.writeFileSync(gate('dir-release'), '');
  await until('/v1/usage to be fresh', async () => { r = await api('/v1/usage'); return r.body && r.body.stale === false && r.body.error === null; }, 60_000, 500);
  t.diagnostic(`while out: stale ${outStale}, error ${JSON.stringify(outError)}, "gave up at" lines ${lines}; after: today ${todayIn(r.body)} (was ${counted})`);
  assert.equal(outStale, true, 'stale while the folder is left out');
  assert.ok(lines >= 1 && lines <= 2, `"gave up at" said ${lines} times over the passes`);
  assert.equal(counted - before0, 4242, 'the rest counted, once');
  assert.equal(todayIn(r.body) - counted, 1111 + 2222 + 3333, 'the folder counted once when it came back');
});

// The daemon side of this file (see the top): installed only when J4C3_ROOT is set.
function diskHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const root = process.env.J4C3_ROOT;
  const regFile = px.join(root, 'sessions', 'adopt.json');
  const dirOut = px.join(root, 'projects', '-tmp-j4c3-dir');
  const logFile = process.env.J4C3_LOG;
  const gateOn = (n) => fsx.existsSync(px.join(process.env.J4C3_GATES, n));
  const real = { appendFileSync: fsx.appendFileSync };
  const preal = { readFile: fsx.promises.readFile, readdir: fsx.promises.readdir };
  const str = (p) => (typeof p === 'string' ? p : (Buffer.isBuffer(p) ? p.toString() : '')).replace(/[\\/]+$/, '');
  const note = (line) => { try { real.appendFileSync(logFile, `${line}\n`); } catch { /* best effort */ } };
  let held = [];
  setInterval(() => {
    const go = held.filter((h) => gateOn(h.until));
    if (!go.length) return;
    held = held.filter((h) => !go.includes(h));
    for (const h of go) h.run().then(h.ok, h.no);
  }, 200).unref();
  const hold = (until, run) => new Promise((ok, no) => { held.push({ until, run, ok, no }); });
  fsx.promises.readFile = function readFile(p, ...a) {
    if (str(p) === regFile && gateOn('hold') && !gateOn('release')) {
      note('hold');
      return hold('release', () => preal.readFile(p, ...a));
    }
    return preal.readFile(p, ...a);
  };
  fsx.promises.readdir = function readdir(p, ...a) {
    if (str(p) === dirOut && gateOn('dir') && !gateOn('dir-release')) {
      note('dir-held');
      return hold('dir-release', () => preal.readdir(p, ...a));
    }
    return preal.readdir(p, ...a);
  };
}
