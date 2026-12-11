'use strict';
// A session list that saved a description answers once that save is on disk.
// GET /v1/sessions?preview=1 keeps the person's /rename title on the session's
// registry entry (registryDescription), and the registry is saved off the main
// thread: the list could answer while active-sessions.json, which the host tools
// and the next start read, did not hold it yet. Such a list answers as a route
// that changes the registry does: once the save landed, or 503 after about 5 s
// with the change kept and written once the disk answers. A list that wrote
// nothing never waits, not even while a tick's registry save is slow: every
// polling list on a slow disk would hold, then 503.
//
// The slow disk: the preload state-offloop-slowdisk.js, narrowed to the
// registry's temporary file (its write and its rename) while the gate file
// exists. A read of the registry itself is never held.
//
// SAFETY: no real `claude` is ever started (a stand-in from
// test/fixtures/fake-claude.js); HOME, the state, data and projects directories
// are scratch; tmux is PRIVATE (`-L huginn-test-<pid>`) and dies in after().

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { budget } = require('./load-budget');
const { freePortInBlock, ownDaemon } = require('./daemon-port');

// PORT ALLOCATION: 19400 + pid%20 -> 19400-19419; before() moves to a free port of the block (./daemon-port).
let PORT = 19400 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const PFX = `rlh-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
// A held answer gives up at the save bound (lib/statefile SAVE_BOUND_MS, 5 s);
// a list that waits for nobody answers well inside it.
const HELD_MS = 4_000;
const AT_ONCE_MS = 3_500;

let tmp, home, stateDir, claudeDir, dataDir, gate, slowLog, token, daemon, sess;
let out = '';

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const rec = (o) => `${JSON.stringify(o)}\n`;
const now = () => new Date().toISOString();
const regFile = () => path.join(dataDir, 'active-sessions.json');
const registry = () => { try { return JSON.parse(readOr(regFile())).sessions || {}; } catch { return {}; } };
const onDisk = (name) => (registry()[name] || {}).description || null;
const mtime = () => { try { return fs.statSync(regFile()).mtimeMs; } catch { return 0; } };
/** Registry saves the gate held, counted as each began (SLOWDISK_ASYNC). */
const slowWrites = () => readOr(slowLog).split('\n').filter((l) => /^async writeFile active-sessions\.json\.tmp\b/.test(l)).length;
/** The registry's temporary file takes [ms] for its write and again for its rename, until the gate goes. */
const slow = (ms) => fs.writeFileSync(gate, String(ms));
const fast = () => fs.rmSync(gate, { force: true });

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

async function until(fn, ms = 10_000, step = 100) {
  const by = Date.now() + budget(ms);
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) return v;
    await wait(step);
  }
}

/** One GET /v1/sessions: its status, how long it took, the session's row, and the description the file held when it answered. */
async function list(name, { preview = true } = {}) {
  const t0 = Date.now();
  const r = await api(`/v1/sessions${preview ? '?preview=1' : ''}`);
  const ms = Date.now() - t0;
  const held = onDisk(name); // read the moment the answer came
  const row = ((r.body && r.body.sessions) || []).find((x) => x.name === name) || null;
  return { status: r.status, ms, title: row ? row.title || null : null, held, error: r.status === 200 ? null : r.body };
}
const shown = (rs) => JSON.stringify(rs.map((r) => ({ status: r.status, ms: r.ms, title: r.title, held: r.held, error: r.error })));

/** No registry save in flight: the gate is gone and the file has not changed for 1.5 s. */
async function quiet() {
  fast();
  let last = mtime();
  let since = Date.now();
  await until(() => {
    const m = mtime();
    if (m !== last) { last = m; since = Date.now(); }
    return Date.now() - since >= 1_500;
  }, 40_000, 100);
}

function finishedTurn(sid) {
  return rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: now() });
}
function newTranscript(sid, body) {
  const dir = path.join(claudeDir, 'projects', tmp.replace(/\//g, '-'));
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, body);
  return file;
}
function writeState(name, state, sid, transcript) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
}
/** The person's /rename title, as Claude Code records it in the conversation. */
const retitle = (s, text) => fs.appendFileSync(s.file, rec({ type: 'custom-title', customTitle: text, sessionId: s.sid }));

async function readySession(suffix) {
  const name = `${PFX}-${suffix}`;
  const r = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name, cwd: tmp }) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  const up = await until(() => /❯/.test(tmux(['capture-pane', '-p', '-t', `=${name}:`])), 8_000, 100);
  assert.ok(up, `${name}: the stand-in never drew its composer`);
  const sid = crypto.randomUUID();
  const file = newTranscript(sid, finishedTurn(sid));
  writeState(name, 'idle', sid, file);
  return { name, sid, file };
}

/** Lists until one notes [title]: the held answer (a 503) or the 200 that shows it. */
async function listUntilNoted(name, title, ms = 15_000) {
  const by = Date.now() + budget(ms);
  for (;;) {
    const r = await list(name);
    if (r.status !== 200 || r.title === title || Date.now() > by) return r;
    assert.ok(r.ms < AT_ONCE_MS, `a list that saw no new title waited ${r.ms} ms`);
    await wait(100);
  }
}

function reap(child, ms = 10_000) {
  if (child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    const done = () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); };
    child.once('exit', done);
    try { child.kill('SIGTERM'); } catch { done(); }
  });
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'rlh-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  claudeDir = path.join(home, '.claude');
  dataDir = path.join(tmp, 'data');
  gate = path.join(tmp, 'slow.gate');
  slowLog = path.join(tmp, 'slow.log');
  for (const d of [home, dataDir, stateDir, path.join(claudeDir, 'projects'), path.join(tmp, 'claude'), path.join(tmp, 'projects')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'pressure'), 'some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n');
  fs.writeFileSync(path.join(tmp, 'tg.sh'), `#!/bin/bash\nprintf '%s\\n' "$2" >> '${path.join(tmp, 'tg.log')}'\n`, { mode: 0o755 });
  fs.copyFileSync(path.join(__dirname, 'fixtures', 'fake-claude.js'), path.join(tmp, 'claude', 'cli.js'));
  const binDir = path.join(tmp, 'bin');
  fs.mkdirSync(binDir);
  fs.writeFileSync(path.join(binDir, 'claude'),
    '#!/bin/sh\n'
    + 'case "$1" in --version) printf "2.1.0 (Claude Code)\\n"; exit 0;; esac\n'
    + 'name=$(tmux display-message -p "#S" 2>/dev/null)\n'
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `exec ${process.execPath} ${path.join(tmp, 'claude', 'cli.js')} "$@"\n`, { mode: 0o755 });
  const base = { ...process.env, PATH: `${binDir}:${process.env.PATH}`, HOME: home };
  delete base.TMUX; delete base.TMUX_PANE; delete base.NODE_OPTIONS;
  execFileSync('tmux', ['-L', TMUX_SOCK, 'start-server', ';', 'set-option', '-g', 'exit-empty', 'off'], { env: base });
  PORT = await freePortInBlock(19400, PORT);
  BASE = `http://127.0.0.1:${PORT}`;
  out = '';
  daemon = spawn(process.execPath, [DAEMON], {
    env: {
      ...base,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: claudeDir,
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects'),
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'tg.sh'),
      HUGINN_APPD_PRESSURE_FILE: path.join(tmp, 'pressure'),
      HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
      HUGINN_APPD_RECONCILE_MS: '500',
      // No heartbeat write while a test runs: a tick saves only when what it sees changed.
      HUGINN_APPD_SIGHTING_MS: '300000',
      HG_FAKE_CLAUDE_BOOT_MS: '500',
      HG_FAKE_CLAUDE_BANNER_MS: '300',
      NODE_OPTIONS: `--require ${PRELOAD}`,
      SLOWDISK_ROOT: dataDir,
      SLOWDISK_GATE: gate,
      SLOWDISK_LOG: slowLog,
      SLOWDISK_ASYNC: '1',
      SLOWDISK_ONLY: '^active-sessions\\.json\\.tmp$',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (d) => { out += d; });
  daemon.stderr.on('data', (d) => { out += d; });
  await ownDaemon(daemon, () => out, PORT);
  if ((await api('/v1/sessions')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  sess = await readySession('a');
});

after(async () => {
  try { fast(); } catch { /* no gate */ }
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1: a list that saves a description answers once the file holds it, or 503 after about 5 s and it lands once the disk answers', async () => {
  for (const [delay, title] of [[600, 'Plan the spring release'], [9_000, 'Sort the photo archive']]) {
    await quiet();
    slow(delay);
    try {
      retitle(sess, title);
      const r = await listUntilNoted(sess.name, title);
      const said = `disk ${delay} ms: ${shown([r])}`;
      if (r.status === 200) {
        assert.equal(r.title, title, `the list never showed the new title: ${said}`);
        assert.equal(r.held, title, `the list answered with the title it saved while active-sessions.json did not hold it: ${said}`);
        assert.ok(r.ms < 8_000, `a held answer gives up at the save bound (about 5 s): ${said}`);
      } else {
        assert.equal(r.status, 503, said);
        assert.match(JSON.stringify(r.error), /not confirmed yet/, `a 503 that is not the save's: ${said}`);
        assert.ok(r.ms >= HELD_MS, `the 503 came before the save bound: ${said}`);
        fast();
        const landed = await until(() => onDisk(sess.name) === title, 30_000, 200);
        assert.ok(landed, `the description never reached the file once the disk answered (held ${JSON.stringify(onDisk(sess.name))}): ${said}`);
      }
    } finally {
      fast();
      await until(() => onDisk(sess.name) === title, 30_000, 200);
    }
  }
});

test("2: a list that writes nothing answers at once with 200 while a tick's registry save is held", async () => {
  await quiet();
  const began = slowWrites();
  slow(8_000);
  try {
    // A tmux session nobody asked the daemon for: the names the reconcile tick
    // sees change, and the tick saves the registry; the gate holds that save.
    tmux(['new-session', '-d', '-s', `${PFX}-tick`, 'sleep 600']);
    const held = await until(() => slowWrites() > began, 8_000, 50);
    assert.ok(held, `setup: the tick saved no registry (slow log: ${readOr(slowLog).slice(-400)})`);
    const rs = await Promise.all([list(sess.name), list(sess.name, { preview: false })]);
    for (const r of rs) {
      assert.equal(r.status, 200, `a list that wrote nothing answered ${r.status}: ${shown(rs)}`);
      assert.ok(r.ms < AT_ONCE_MS, `a list that wrote nothing waited on the tick's save: ${shown(rs)}`);
    }
  } finally {
    fast();
    const off = Date.now();
    await until(() => mtime() >= off, 20_000, 200);
  }
});

test('3: two lists racing, one of them saving a description: only that one waits', async () => {
  const title = 'Tidy the docs folder';
  await quiet();
  slow(9_000);
  try {
    retitle(sess, title);
    let pair = [];
    const by = Date.now() + budget(15_000);
    for (;;) {
      pair = await Promise.all([list(sess.name), list(sess.name)]);
      // The pair the description was saved in: a held answer, or one that shows the title.
      if (pair.some((r) => r.status !== 200 || r.title === title) || Date.now() > by) break;
      assert.ok(pair.every((r) => r.ms < AT_ONCE_MS), `lists that saw no new title waited: ${shown(pair)}`);
      await wait(100);
    }
    const waited = pair.filter((r) => r.ms >= HELD_MS);
    const quick = pair.filter((r) => r.ms < AT_ONCE_MS);
    assert.equal(waited.length, 1, `the list that saved the description must wait, the other not: ${shown(pair)}`);
    assert.equal(quick.length, 1, `the list that wrote nothing must answer at once: ${shown(pair)}`);
    assert.equal(quick[0].status, 200, `the list that wrote nothing: ${shown(pair)}`);
    const w = waited[0];
    assert.ok(w.status === 503 ? /not confirmed yet/.test(JSON.stringify(w.error)) : w.held === title,
      `the waiting list answers once the file holds it, or 503 at the bound: ${shown(pair)}`);
  } finally {
    fast();
    await until(() => onDisk(sess.name) === title, 30_000, 200);
  }
  assert.equal(onDisk(sess.name), title, 'the description reached the file once the disk answered');
});

// A route marks the registry's generation when its request arrives and its 2xx
// answer waits until its change is on disk. A tick's save that begins after the
// mark and before the route's change carries the registry WITHOUT that change:
// its landing is not the route's. Here the rename's headers go first (the mark),
// a tmux session nobody asked for makes the reconcile tick save while the gate
// holds that write, and only then the body goes, so the rename's own save queues
// behind the tick's.
const http = require('node:http');

/** A POST whose headers go now and whose body goes on send(); `file` is what active-sessions.json held the moment the answer came. */
function postLater(pathname, obj) {
  const data = Buffer.from(JSON.stringify(obj));
  const req = http.request(BASE + pathname, {
    method: 'POST',
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', 'content-length': data.length },
  });
  let t0 = Date.now();
  const answer = new Promise((resolve, reject) => {
    req.on('response', (res) => {
      const file = registry();
      const ms = Date.now() - t0;
      let s = '';
      res.setEncoding('utf8');
      res.on('data', (d) => { s += d; });
      res.on('end', () => {
        let body = null;
        try { body = JSON.parse(s); } catch { /* no body */ }
        resolve({ status: res.statusCode, body, file, ms });
      });
    });
    req.on('error', reject);
  });
  req.flushHeaders();
  return { send: () => { t0 = Date.now(); req.end(data); }, answer };
}

test("4: a route's change saved after a tick's save: the answer waits for its own change on disk (200 only once the file holds it, else 503)", async () => {
  const s = await readySession('r');
  const to = `${PFX}-r2`;
  await quiet();
  const began = slowWrites();
  slow(1_000);
  try {
    const post = postLater(`/v1/sessions/${s.name}/rename`, { name: to });
    await wait(300); // the headers arrived: the route marked the registry
    tmux(['new-session', '-d', '-s', `${PFX}-tick4`, 'sleep 600']);
    const ticked = await until(() => slowWrites() > began, 8_000, 20);
    assert.ok(ticked, `setup: the tick saved no registry after the mark (slow log: ${readOr(slowLog).slice(-400)})`);
    post.send();
    const r = await post.answer;
    const said = JSON.stringify({ status: r.status, ms: r.ms, error: r.status === 200 ? null : r.body, fileHeld: Object.keys(r.file) });
    if (r.status === 200) {
      assert.ok(r.file[to], `the rename answered 200 while active-sessions.json did not hold its change (the tick's save landed, its own did not): ${said}`);
    } else {
      assert.equal(r.status, 503, said);
      assert.match(JSON.stringify(r.body), /not confirmed yet/, `a 503 that is not the save's: ${said}`);
    }
  } finally {
    fast();
    await until(() => !!registry()[to], 30_000, 200);
  }
  assert.ok(registry()[to], 'the rename reached the file once the disk answered');
});
