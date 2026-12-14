'use strict';
// The session list's preview pieces are remembered per row until the row changes (Train F, F-b).
//
// `GET /v1/sessions?preview=1` is polled by both apps every 5 s. It captured every pane with
// tmux on every call, and read the transcripts that had moved with SYNC reads on the event loop
// (the head for the title, the tail for the last work, the queue records): a read of a live
// transcript can wait in the kernel for the filesystem journal, and the whole daemon waits with
// it. A 20-session store, and three spies on the daemon: every tmux argv (a PATH shim), every
// open of a transcript with the daemon frame that asked (a preload, which can also make a sync
// read of a transcript slow), and the event loop's utilization (over IPC).
//
// Every answer is also compared with a COLD daemon's over the same store: a fresh process that
// has remembered nothing.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { performance } = require('node:perf_hooks');
const { untilDrawn } = require('./until-drawn');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
require('./retry-fetch');

const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `pm-${process.pid}`;
const SEP = String.fromCharCode(31);
const N = 20;
const FIXED_MTIME = 1_790_000_000;   // whole seconds, so a replacement can carry the very same mtime
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const L = (o) => `${JSON.stringify(o)}\n`;
// The list's own frames: a sync read of a transcript made for the list is slowed and must not
// happen. (Other ticks that read a moved transcript, the headroom and stall reads and the usage
// sweep, are not this piece's; they are neither slowed nor counted: reads() leaves them out by a
// frame of their own.)
const LIST_FRAMES = /listSessions|transcriptHead|lastWorkAt|ccQueueFor|knownBackgroundIds|backgroundWork|backgroundCount|pollAsync/;
const PIECES = ['title', 'preview', 'permissionMode', 'liveModel', 'liveMode', 'contextPercent', 'compacting', 'fast',
  'bgShells', 'bgAgents', 'bgMonitors', 'bgTask', 'activityAt', 'hasTranscript', 'state', 'ccQueue'];

let tmp, projDir, slowFlag, warm;
const names = [];
const files = {};
const sids = {};
const spawned = [];

const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
}
async function api(d, pathname) {
  const res = await fetch(d.base + pathname, { headers: { authorization: `Bearer ${d.token}` } });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
// The loop so far: its utilization (`active`, ms busy) and, where node can tell it, the main
// thread's own CPU time (`cpuMs`, null otherwise).
const elu = (d) => new Promise((resolve) => {
  d.proc.once('message', (m) => resolve({ ...m.elu, cpuMs: m.cpu ? (m.cpu.user + m.cpu.system) / 1000 : null }));
  d.proc.send({ elu: true });
});

function transcriptText(i, title, extra = []) {
  return [
    { type: 'permission-mode', permissionMode: 'default' },
    { type: 'user', timestamp: '2026-10-01T09:00:00.000Z', message: { role: 'user', content: `question ${i}` } },
    { type: 'assistant', timestamp: '2026-10-01T09:00:05.000Z', message: { role: 'assistant', model: 'm', content: [{ type: 'text', text: `answer ${i}` }] } },
    { type: 'ai-title', aiTitle: title },
    ...extra,
  ].map(L).join('');
}
function writeState(name, state) {
  fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({
    state, sessionId: sids[name], transcript: files[name], cwd: tmp, ts: Date.now(),
  }));
}
function mkSession(name, text) {
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', `sh -c 'printf "${text}\\n"; exec cat'`]);
  untilDrawn(TMUX_SOCK, name, new RegExp(text));
}

async function startDaemon(tag) {
  const dir = path.join(tmp, `d-${tag}`);
  fs.mkdirSync(path.join(dir, 'data'), { recursive: true });
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(dir, 'token'), token, { mode: 0o600 });
  const port = await freePort();
  const d = { base: `http://127.0.0.1:${port}`, token, tmuxLog: path.join(dir, 'tmux.log'), spyLog: path.join(dir, 'spy.log') };
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX|NODE_OPTIONS)/.test(k)));
  const guards = Object.fromEntries(['HUGINN_APPD_TELEGRAM_SCRIPT', 'HUGINN_APPD_MEMPALACE_HOST']
    .filter((k) => k in process.env).map((k) => [k, process.env[k]]));
  d.proc = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      ...guards,
      NODE_OPTIONS: `--require ${path.join(__dirname, 'list-preview-memo-spy.js')}`,
      MEMO_SPY_ROOT: projDir,
      MEMO_SPY_LOG: d.spyLog,
      MEMO_SPY_SLOW: slowFlag,
      MEMO_SPY_SLOW_MS: '300',
      MEMO_SPY_SLOW_FRAMES: LIST_FRAMES.source,
      PATH: `${path.join(tmp, 'shim')}:${process.env.PATH}`,
      HG_TMUX_LOG: d.tmuxLog,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(dir, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(dir, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
    },
    stdio: ['ignore', 'ignore', 'ignore', 'ipc'],
  });
  spawned.push(d.proc);
  d.proc.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api(d, '/v1/ping')).status === 200) break; } catch { /* not listening yet */ }
    await wait(100);
  }
  if ((await api(d, '/v1/rounds')).status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
  return d;
}
async function stopDaemon(d) {
  if (!d || d.proc.exitCode !== null) return;
  await new Promise((resolve) => {
    const hard = setTimeout(() => { try { d.proc.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    d.proc.once('exit', () => { clearTimeout(hard); resolve(); });
    d.proc.kill('SIGTERM');
  });
}

const clear = (d) => { fs.writeFileSync(d.tmuxLog, ''); fs.writeFileSync(d.spyLog, ''); };
/** The sessions whose panes the daemon captured since the logs were cleared. */
function captured(d) {
  const text = fs.existsSync(d.tmuxLog) ? fs.readFileSync(d.tmuxLog, 'utf8') : '';
  const out = [];
  for (const line of text.split('\n').filter(Boolean)) {
    const argv = line.split(SEP);
    for (let j = 0; j < argv.length; j++) {
      if (argv[j] === 'capture-pane' && argv[j + 2] === '-t') out.push(String(argv[j + 3]).replace(/^=|:$/g, ''));
    }
  }
  return out.sort();
}
/**
 * Every open of a transcript since the logs were cleared: {how, file, site}. The reads of the
 * daemon's two other ticks that open transcripts are left out, as the header says: the headroom
 * tick's (the session model and the stall check, every few seconds) and the usage sweep's (20 s
 * after the daemon starts, on GET /v1/usage, on its correlation timer). Neither is the list's, and
 * on a starved CPU both land inside measured list calls. Each is told by a frame that is in the
 * site of every open it makes and in none of the list's (LIST_FRAMES). The site of an async open
 * is its chain of awaits, which stops at a promise that nothing awaits yet, or that two await:
 * - readHeadroomTail: since appd 3.30.6 the headroom feature reads a transcript OFF the loop, every
 *   open inside the one read headroomSessionTail hands headroomRead (in readHeadroomTail or in what
 *   it awaits). The frames past it come and go: the tick asks for every session's tail at once and
 *   awaits them one by one, so most of its opens end at headroomSessionTail, with no headroomTick
 *   (CPUQuota=10%: tailBytesAsync<readTranscriptTailAsync<readHeadroomTail<...<headroomRead<
 *   headroomSessionTail, and transcriptSliceAsync<readHeadroomTail<...), and a read that two asks
 *   share, or one set aside after its ask answered, loses headroomRead too.
 * - headroomTick: kept; it is in the site of the opens of the tail the tick awaits at that moment
 *   (with readHeadroomTail) and of the reads of its own listSessions call, which reads a moved
 *   transcript as the list does (...<listSessions<headroomTickInner<headroomTick).
 * - sweepUsage: the sweep opens a transcript only in scanFile (lib/usageledger.js), which sweep
 *   awaits, which sweepUsage awaits, so its frame is in every site (scanFile<Object.sweep<sweepUsage).
 */
function reads(d) {
  const text = fs.existsSync(d.spyLog) ? fs.readFileSync(d.spyLog, 'utf8') : '';
  return text.split('\n').filter(Boolean).map((l) => { const [how, file, site] = l.split(' '); return { how, file, site }; })
    .filter((r) => !/(^|<)(sweepUsage|headroomTick|readHeadroomTail)(<|$)/.test(r.site));
}
const nameOf = (file) => names.find((n) => path.basename(files[n]) === file) || file;
const bySite = (rs) => {
  const h = {};
  for (const r of rs) {
    const k = `${r.how}@${r.site.split('<')[0]}`;
    h[k] = (h[k] || 0) + 1;
  }
  return JSON.stringify(h);
};
const rowsOf = (body) => Object.fromEntries(body.sessions.filter((s) => s.name.startsWith(PFX)).map((s) => [s.name, s]));
const picked = (rows) => Object.fromEntries(Object.keys(rows).sort().map((n) => [n, Object.fromEntries(PIECES.map((k) => [k, rows[n][k]]))]));

/** One preview list call: its answer, wall time, loop held, panes captured and transcripts opened. */
async function measured(d) {
  clear(d);
  const e0 = await elu(d);
  const t0 = performance.now();
  const r = await api(d, '/v1/sessions?preview=1');
  const ms = performance.now() - t0;
  const e1 = await elu(d);
  assert.equal(r.status, 200);
  const cpu = e0.cpuMs === null || e1.cpuMs === null ? null : e1.cpuMs - e0.cpuMs;
  return { rows: rowsOf(r.body), ms, held: e1.active - e0.active, cpu, captured: captured(d), reads: reads(d) };
}
const fmt = (m) => `${m.ms.toFixed(0)} ms, loop held ${m.held.toFixed(1)} ms`
  + `${m.cpu === null ? '' : ` (its CPU ${m.cpu.toFixed(1)} ms)`}, ${m.captured.length} panes captured, `
  + `${m.reads.length} transcript opens ${bySite(m.reads)}`;

/** The same list from a daemon that has remembered nothing. */
async function coldRows() {
  const d = await startDaemon(`cold-${crypto.randomBytes(3).toString('hex')}`);
  try {
    const r = await api(d, '/v1/sessions?preview=1');
    assert.equal(r.status, 200);
    return rowsOf(r.body);
  } finally { await stopDaemon(d); }
}
async function assertSameAsCold(rows, what) {
  assert.deepStrictEqual(picked(rows), picked(await coldRows()), `${what}: the remembered answer is not the cold one`);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pm-'));
  for (const d of ['state', 'claude', 'scratch', 'shim']) fs.mkdirSync(path.join(tmp, d));
  projDir = path.join(tmp, 'claude', 'projects', '-pm');
  fs.mkdirSync(projDir, { recursive: true });
  slowFlag = path.join(tmp, 'slow.on');
  const realTmux = execFileSync('/bin/sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(path.join(tmp, 'shim', 'tmux'),
    '#!/bin/sh\n'
    + `line=$(printf '%s\\037' "$@")\n`
    + `printf '%s\\n' "$line" >> "$HG_TMUX_LOG"\n`
    + `exec ${realTmux} "$@"\n`, { mode: 0o755 });
  for (let i = 0; i < N; i++) {
    const name = `${PFX}-s${String(i).padStart(2, '0')}`;
    names.push(name);
    mkSession(name, `pane s${String(i).padStart(2, '0')}`);
  }
  await wait(1100);   // state stamped after the sessions exist; every pane's last output a second old
  for (let i = 0; i < N; i++) {
    const name = names[i];
    sids[name] = `1c0ffee0-0000-4000-8000-${String(i).padStart(12, '0')}`;
    files[name] = path.join(projDir, `${sids[name]}.jsonl`);
    fs.writeFileSync(files[name], transcriptText(i, `Title s${String(i).padStart(2, '0')}-old`));
    fs.utimesSync(files[name], FIXED_MTIME, FIXED_MTIME);
    writeState(name, 'idle');
  }
  warm = await startDaemon('warm');
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* none left */ }
  for (const p of spawned) if (p.exitCode === null) { try { p.kill('SIGKILL'); } catch { /* gone */ } }
  await stopDaemon(warm);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('an unchanged store: the next list calls read no transcript, capture no pane and hold the loop about as long as the plain list', async (t) => {
  const first = await measured(warm);
  t.diagnostic(`first call: ${fmt(first)}`);
  assert.equal(Object.keys(first.rows).length, N);
  const byNumber = (a, b) => a - b;
  const once = async (route) => {
    const e0 = await elu(warm);
    assert.equal((await api(warm, route)).status, 200);
    const e1 = await elu(warm);
    return { held: e1.active - e0.active, cpu: e0.cpuMs === null || e1.cpuMs === null ? null : e1.cpuMs - e0.cpuMs };
  };
  // Five unchanged preview calls, each followed by a plain list call: measured in turn, so a host
  // that gets busier or quieter halfway weighs on both alike.
  const held = [];
  const cpu = [];
  const plain = { held: [], cpu: [] };
  for (let k = 0; k < 5; k++) {
    const m = await measured(warm);
    t.diagnostic(`unchanged call ${k + 1}: ${fmt(m)}`);
    assert.deepStrictEqual(m.captured, [], 'a pane was captured again');
    assert.deepStrictEqual(m.reads.map((r) => `${nameOf(r.file)} ${r.how}@${r.site}`), [], 'a transcript was read again');
    assert.deepStrictEqual(picked(m.rows), picked(first.rows));
    held.push(m.held);
    cpu.push(m.cpu);
    const p = await once('/v1/sessions');
    plain.held.push(p.held);
    plain.cpu.push(p.cpu);
  }
  // What the measuring itself holds (the two IPC asks and an HTTP round trip): a ping measured the same way.
  const ping = { held: [], cpu: [] };
  for (let k = 0; k < 3; k++) {
    const p = await once('/v1/ping');
    ping.held.push(p.held);
    ping.cpu.push(p.cpu);
  }
  const f = (xs) => xs.map((h) => (h === null ? '?' : h.toFixed(1))).join(', ');
  t.diagnostic(`loop held by the plain list: ${f(plain.held)} ms (its CPU ${f(plain.cpu)}); by a ping: ${f(ping.held)} ms (its CPU ${f(ping.cpu)})`);
  if (process.env.MEMO_PROFILE) {
    const ask = (prof) => new Promise((resolve) => { warm.proc.once('message', (msg) => resolve(msg.prof)); warm.proc.send({ prof }); });
    await ask('start');
    for (let k = 0; k < 5; k++) await api(warm, '/v1/sessions?preview=1');
    for (const line of await ask('stop')) t.diagnostic(`profile (5 unchanged calls): ${line}`);
  }
  // Relative to the plain list measured in the same run, not an absolute bound: under a loaded host
  // every hold grows (39-48 ms seen at load 72-84 with 0 captures and 0 opens). The exact checks
  // are the 0 captures and 0 opens above; this one says an unchanged preview list costs about
  // what the plain list does. It does a little more on the loop (the memo, the background
  // counts, the transcripts' stats): 1.2 to 1.5 times the plain list's hold seen, so the margin
  // scales with it (half of it) plus 10 ms for the noise between two medians.
  // Measured in turn, and compared as the loop's own CPU time where node can tell it. The loop's
  // busy time also counts every wait for a CPU the host imposes mid-call, and with a median of
  // three one such wait decided it (CPUQuota=25%: busy 107.8, 108.3, 281.4 ms against the plain
  // list's 15.9, 19.0, 92.1, with nothing read and nothing captured). And all the preview calls
  // first, then all the plain ones, let a change on the host in between weigh on one side only (an
  // idle host: CPU 48.5-55.3 ms against 12.2-28.2). The busy time stays in the diagnostics.
  const mid = (xs) => [...xs].sort(byNumber)[Math.floor(xs.length / 2)];
  if (cpu.every((x) => x !== null) && plain.cpu.every((x) => x !== null)) {
    assert.ok(mid(cpu) <= mid(plain.cpu) * 1.5 + 10,
      `the loop's CPU for the call was ${f(cpu)} ms (for the plain list: ${f(plain.cpu)} ms; busy ${f(held)} against ${f(plain.held)} ms)`);
  } else {
    assert.ok(mid(held) <= mid(plain.held) * 1.5 + 10,
      `the loop was held ${f(held)} ms (by the plain list: ${f(plain.held)} ms, by a ping: ${f(ping.held)} ms)`);
  }
  await assertSameAsCold(first.rows, 'unchanged');
});

test('each dependency moving alone refreshes only what depends on it, and the answer is the cold one', async () => {
  const [A, B, C, D] = [names[0], names[1], names[2], names[3]];
  await measured(warm);
  // An append (a new ai-title): A's transcript is read, no pane is captured.
  fs.appendFileSync(files[A], L({ type: 'ai-title', aiTitle: 'Title s00-appended' }));
  let m = await measured(warm);
  assert.deepStrictEqual(m.captured, []);
  assert.ok(m.reads.length > 0, 'the moved transcript was not read');
  assert.deepStrictEqual([...new Set(m.reads.map((r) => nameOf(r.file)))], [A], 'only the moved transcript is read');
  assert.match(String(m.rows[A].title), /appended/);
  await assertSameAsCold(m.rows, 'append');
  // A pane write: B's pane alone is captured, no transcript is read.
  tmux(['send-keys', '-t', `=${B}:`, 'bravo moved', 'Enter']);
  untilDrawn(TMUX_SOCK, B, /bravo moved/);
  await wait(1100);
  m = await measured(warm);
  assert.deepStrictEqual(m.captured, [B]);
  assert.deepStrictEqual(m.reads, []);
  assert.ok(m.rows[B].preview.join('\n').includes('bravo moved'), JSON.stringify(m.rows[B].preview));
  await assertSameAsCold(m.rows, 'pane write');
  // A state change: C's pane alone is captured again, no transcript is read.
  writeState(C, 'running');
  m = await measured(warm);
  assert.equal(m.rows[C].state, 'running');
  assert.deepStrictEqual(m.captured, [C]);
  assert.deepStrictEqual(m.reads, []);
  await assertSameAsCold(m.rows, 'state change');
  writeState(C, 'idle');
  await measured(warm);
  // A /rename (Claude Code's custom-title.json): D's title moves, nothing is captured or read.
  const before0 = (await measured(warm)).rows[D].title;
  fs.mkdirSync(path.join(projDir, sids[D]), { recursive: true });
  fs.writeFileSync(path.join(projDir, sids[D], 'custom-title.json'), JSON.stringify({ customTitle: 'Renamed s03' }));
  m = await measured(warm);
  assert.notEqual(m.rows[D].title, before0);
  assert.deepStrictEqual(m.captured, []);
  assert.deepStrictEqual(m.reads, []);
  await assertSameAsCold(m.rows, 'rename');
});

test('a transcript replaced (new inode, same size and mtime), truncated or removed, and a session that ends: nothing stale', async () => {
  const [E, F, G, H] = [names[4], names[5], names[6], names[7]];
  assert.match(String((await measured(warm)).rows[E].title), /s04-old/);
  // Replaced: the same size and the same mtime, another inode and another title.
  const st0 = fs.statSync(files[E]);
  const next = `${files[E]}.next`;
  fs.writeFileSync(next, transcriptText(4, 'Title s04-new'));
  fs.utimesSync(next, FIXED_MTIME, FIXED_MTIME);
  fs.renameSync(next, files[E]);
  const st1 = fs.statSync(files[E]);
  assert.equal(st1.size, st0.size);
  assert.equal(st1.mtimeMs, st0.mtimeMs);
  assert.notEqual(st1.ino, st0.ino);
  let m = await measured(warm);
  assert.match(String(m.rows[E].title), /s04-new/, 'the replaced transcript still answered with the old title');
  await assertSameAsCold(m.rows, 'replaced');
  // Truncated: the title record is gone.
  fs.writeFileSync(files[F], transcriptText(5, 'x').split('\n').slice(0, 2).join('\n') + '\n');
  m = await measured(warm);
  assert.doesNotMatch(String(m.rows[F].title), /s05-old/);
  await assertSameAsCold(m.rows, 'truncated');
  // Removed.
  fs.unlinkSync(files[G]);
  m = await measured(warm);
  assert.equal(m.rows[G].hasTranscript, false);
  assert.doesNotMatch(String(m.rows[G].title), /s06-old/);
  await assertSameAsCold(m.rows, 'removed');
  // A session that ends, and a new one under its name: its own pane, never the old one's.
  tmux(['kill-session', '-t', `=${H}`]);
  m = await measured(warm);
  assert.equal(m.rows[H], undefined);
  mkSession(H, 'hotel reborn');
  await wait(1100);
  m = await measured(warm);
  assert.ok(m.rows[H].preview.join('\n').includes('hotel reborn'), JSON.stringify(m.rows[H].preview));
  assert.ok(!m.rows[H].preview.join('\n').includes('pane s07'));
  await assertSameAsCold(m.rows, 'ended and reborn');
});

test('the memo is bounded: 1,000 sessions over time leave only the live ones, never more than its cap', () => {
  const { PreviewMemo, paneKey } = require('../lib/previewmemo');
  const memo = new PreviewMemo({ max: 64 });
  const live = [];
  for (let i = 0; i < 1000; i++) {
    const name = `s${i}`;
    live.push(name);
    if (live.length > 20) live.shift();
    const row = { createdAt: 1000 + i, panePid: 4000 + i, paneActivityAt: 1000 + i, cols: 80, rows: 24 };
    assert.equal(memo.keep(name, paneKey(row, 'idle'), [`pane ${i}`],
      { activityAt: row.paneActivityAt, capturedAtMs: (row.paneActivityAt + 2) * 1000 }), true);
    memo.prune(new Set(live));
    assert.ok(memo.size <= 20, `${memo.size} entries for 20 live sessions`);
  }
  // With no complete listing to prune by, the cap holds and the newest stay.
  const loose = new PreviewMemo({ max: 64 });
  for (let i = 0; i < 1000; i++) loose.keep(`n${i}`, 'k', ['x'], { activityAt: 1, capturedAtMs: 5000 });
  assert.equal(loose.size, 64);
  assert.deepStrictEqual(loose.lines('n999', 'k'), ['x']);
  assert.equal(loose.lines('n0', 'k'), null);
  // A capture taken inside its activity's second is never remembered, and drops the older one.
  assert.equal(loose.keep('n999', 'k2', ['y'], { activityAt: 10, capturedAtMs: 10_500 }), false);
  assert.equal(loose.lines('n999', 'k2'), null);
  assert.equal(loose.lines('n999', 'k'), null);
  // Every part of the key moves it.
  const row = { createdAt: 1, panePid: 2, paneActivityAt: 3, cols: 80, rows: 24 };
  const k = paneKey(row, 'idle');
  for (const [f, v] of [['createdAt', 9], ['panePid', 9], ['paneActivityAt', 9], ['cols', 81], ['rows', 25]]) {
    assert.notEqual(paneKey({ ...row, [f]: v }, 'idle'), k, f);
  }
  assert.notEqual(paneKey(row, 'running'), k);
  assert.notEqual(paneKey(row, null), k);
  // ... and so does every part of the pane's own look (the listing's strings, as tmux prints them).
  const pane = { width: '80', height: '24', cursorX: '0', cursorY: '3', dead: '0' };
  const kp = paneKey(row, 'idle', pane);
  for (const [f, v] of [['width', '40'], ['height', '12'], ['cursorX', '1'], ['cursorY', '0'], ['dead', '1']]) {
    assert.notEqual(paneKey(row, 'idle', { ...pane, [f]: v }), kp, f);
  }
  assert.equal(paneKey(row, 'idle', { ...pane }), kp, 'the same look, the same key');
});

test('with sync transcript reads slowed, a cheap route is never held behind a slowed read during a list call', async (t) => {
  await measured(warm);
  // Every transcript moves, so every row has something to read.
  for (const n of names) if (fs.existsSync(files[n])) fs.appendFileSync(files[n], L({ type: 'ai-title', aiTitle: `Title ${n.slice(-3)}-late` }));
  const lat = [];
  let going = true;
  let m;
  fs.writeFileSync(slowFlag, '');
  try {
    const pinger = (async () => {
      while (going) {
        const due = performance.now();
        await api(warm, '/v1/ping');
        lat.push(performance.now() - due);
        await wait(20);
      }
    })();
    try { m = await measured(warm); } finally { going = false; await pinger; }
  } finally { fs.rmSync(slowFlag, { force: true }); }
  t.diagnostic(`every transcript moved, sync reads slowed: ${fmt(m)}; worst ping ${Math.max(...lat).toFixed(0)} ms over ${lat.length}`);
  const syncForList = m.reads.filter((r) => /Sync$/.test(r.how) && LIST_FRAMES.test(r.site));
  assert.deepStrictEqual(syncForList.map((r) => `${nameOf(r.file)} ${r.how} ${r.site}`), [], 'the list read a transcript on the loop');
  assert.ok(m.reads.some((r) => /^promises\./.test(r.how) && LIST_FRAMES.test(r.site)), 'the list read nothing at all');
  // The ceiling sits under the 300 ms one slowed read holds the loop (MEMO_SPY_SLOW_MS), so one such
  // read on the loop still fails it, and above what a loaded host alone makes a ping wait with
  // nothing on the loop: 10 ms idle, 84 and 87 ms under CPUQuota=25%, a hair from the old 100 ms.
  // (Under CPUQuota=10% pings waited 301-383 ms with nothing on the loop: no ceiling under the
  // slowed read holds there.) The exact check, that the list made no slowed read, is the one above.
  assert.ok(Math.max(...lat) < 250, `a ping waited ${Math.max(...lat).toFixed(0)} ms during the list call`);
  for (const n of names) if (m.rows[n] && m.rows[n].hasTranscript) assert.match(String(m.rows[n].title), /late|Renamed/, n);
  await assertSameAsCold(m.rows, 'every transcript moved');
});
