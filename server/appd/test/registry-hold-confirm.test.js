'use strict';
// Hostile checks of the registry holds (Train L): a route that changes the
// session registry answers once that save is on disk, or 503 "not on disk yet"
// after about 5 s with the change kept.
//
// 1 (lifted, FINDING): the held answer waits for the NEWEST registry save, not
//   for the route's own one: a route whose own save already landed answers 503
//   "not on disk yet" when a newer registry save (a tick's, another route's) is
//   slow. The answer is untrue: the file holds the route's change.
// 2 (daemon, FINDING): a held answer at the stop. The stop flushes for at most
//   2 s and exits; a held request whose save is still out must be answered
//   (its 2xx or a 503), never dropped with the process.
//
// SAFETY: no real `claude` is ever started (a stand-in from
// test/fixtures/fake-claude.js); HOME, the state, data and projects directories
// are scratch; tmux is PRIVATE (`-L huginn-test-<pid>`) and dies in after().

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');
const { budget } = require('./load-budget');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const stateFileLib = require('../lib/statefile');

// PORT ALLOCATION: 16940 + pid%20 -> 16940-16959; the start moves to a free port of the block (./daemon-port).
let PORT = 16940 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const PFX = `rhc-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');

let tmp = null;
let daemon = null;
const scratch = [];

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };

async function until(fn, ms = 10_000, step = 50) {
  const by = Date.now() + budget(ms);
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) return v;
    await wait(step);
  }
}

async function reap(child) {
  if (child.exitCode !== null || child.signalCode !== null) return;
  const gone = new Promise((r) => child.once('exit', r));
  try { child.kill('SIGTERM'); } catch { /* gone */ }
  const t = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 5_000);
  await gone;
  clearTimeout(t);
}

after(async () => {
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  for (const d of scratch) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** The daemon's own sendJson, registryHold and registryAnswerHeld, over the real lib/statefile and [file]. */
function lifted(file) {
  const src = fs.readFileSync(DAEMON, 'utf8');
  const lift = (name) => {
    const at = src.indexOf(`\nfunction ${name}(`);
    assert.ok(at >= 0, `huginn-appd.js has no function ${name}`);
    return src.slice(at + 1, src.indexOf('\n}\n', at) + 2);
  };
  const ctx = vm.createContext({ stateFileLib, SESSION_REGISTRY_FILE: file, log: () => { }, JSON, Buffer });
  vm.runInContext(`${lift('sendJson')}\nfunction sendErr(res, code, error) { sendJson(res, code, { error }); }\n`
    + `${lift('registryHold')}\n${lift('registryAnswerHeld')}\nthis.api = { sendJson, registryHold };`, ctx);
  return ctx.api;
}

test('1: a route whose own registry save landed while a newer registry save is slow answers 200, or 503 saying the change is kept and its write is not confirmed yet; the file holds its change at the end', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rhc-lift-'));
  scratch.push(dir);
  const file = path.join(dir, 'active-sessions.json');
  const api = lifted(file);
  const ROUTE = JSON.stringify({ version: 1, sessions: { a: { renamedBy: 'the route' } } });
  const NEWER = JSON.stringify({ version: 1, sessions: { a: { renamedBy: 'the route' }, b: { addedBy: 'a tick' } } });
  const slowFsp = {
    writeFile: async (f, t, o) => { await wait(6_500); return fs.promises.writeFile(f, t, o); },
    rename: (a, b) => fs.promises.rename(a, b),
    mkdir: (d, o) => fs.promises.mkdir(d, o),
  };
  const res = {
    code: null, body: null, done: false, fileThen: null,
    writeHead(code) { this.code = code; },
    end(body) { this.body = body; this.done = true; this.fileThen = readOr(file); },
  };
  api.registryHold(res); // the route's mark: nothing queued yet
  stateFileLib.saveSoon(file, ROUTE, { fsp: fs.promises }); // the route's own change
  assert.equal(await stateFileLib.landed(file), true, 'the route\'s own save did not land on a fast disk');
  assert.equal(readOr(file), ROUTE);
  stateFileLib.saveSoon(file, NEWER, { fsp: slowFsp }); // a newer registry save, on a slow disk
  const t0 = Date.now();
  api.sendJson(res, 200, { ok: true }); // the route answers
  await until(() => res.done, 9_000);
  const ms = Date.now() - t0;
  await until(() => !stateFileLib.pending(file), 15_000); // the slow write ends before the scratch goes
  const said = `answered ${res.code} after ${ms} ms (${res.body})`;
  assert.ok(res.done, `no answer: ${said}`);
  assert.ok(res.code === 200 || res.code === 503, said);
  if (res.code === 503) {
    assert.match(String(res.body), /kept/, `a 503 that does not say the change is kept: ${said}`);
    assert.match(String(res.body), /not confirmed yet/, `a 503 that is not the registry hold's: ${said}`);
    // At the answer the daemon cannot tell its own change from a slower, newer save still out.
    assert.doesNotMatch(String(res.body), /not on disk/, `a 503 that says more than the daemon knows: ${said}`);
  }
  // Either way, the file holds the route's change at the end.
  let end = {};
  try { end = JSON.parse(readOr(file)).sessions || {}; } catch { /* unreadable: the check below says so */ }
  assert.equal((end.a || {}).renamedBy, 'the route', `the file does not hold the route's change at the end (${readOr(file)}): ${said}`);
});

test('2: a request held for its registry save when the daemon stops is answered (its 2xx or a 503), not dropped', async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'rhc-'));
  scratch.push(tmp);
  const home = path.join(tmp, 'home');
  const stateDir = path.join(tmp, 'state');
  const claudeDir = path.join(home, '.claude');
  const dataDir = path.join(tmp, 'data');
  const gate = path.join(tmp, 'slow.gate');
  const slowLog = path.join(tmp, 'slow.log');
  for (const d of [home, dataDir, stateDir, path.join(claudeDir, 'projects'), path.join(tmp, 'claude'), path.join(tmp, 'projects')]) fs.mkdirSync(d, { recursive: true });
  const token = crypto.randomBytes(32).toString('hex');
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
  PORT = await freePortInBlock(16940, PORT);
  BASE = `http://127.0.0.1:${PORT}`;
  let out = '';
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
  const exited = new Promise((r) => daemon.once('exit', (code, sig) => r({ code, sig })));
  await ownDaemon(daemon, () => out, PORT);
  const slowWrites = () => readOr(slowLog).split('\n').filter((l) => /^async writeFile active-sessions\.json\.tmp\b/.test(l)).length;

  fs.writeFileSync(gate, '9000'); // the registry's temporary file takes 9 s to write, and 9 s to rename
  const began = slowWrites();
  let outcome = null;
  fetch(`${BASE}/v1/sessions`, {
    method: 'POST',
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
    body: JSON.stringify({ name: `${PFX}-stop`, cwd: tmp }),
  }).then(async (r) => { outcome = { status: r.status, body: await r.text().catch(() => '') }; },
    (e) => { outcome = { error: String((e && e.cause && (e.cause.code || e.cause.message)) || (e && e.message) || e) }; });
  assert.ok(await until(() => slowWrites() > began, 10_000), `the create's registry save never began: ${out.slice(-1500)}`);
  await wait(700);
  assert.equal(outcome, null, `the create answered before its save landed (it is not held): ${JSON.stringify(outcome)}`);
  daemon.kill('SIGTERM');
  const gone = await Promise.race([exited, wait(budget(20_000)).then(() => null)]);
  await until(() => outcome !== null, 3_000);
  const said = `daemon ${JSON.stringify(gone)}; the request: ${JSON.stringify(outcome)}; stop said NOT SAVED: ${/NOT SAVED at the stop/.test(out)}`;
  assert.ok(outcome && typeof outcome.status === 'number',
    `the held request was left without an answer when the daemon stopped (the stop does not wait on, or answer, held requests): ${said}`);
  assert.ok([200, 201, 503].includes(outcome.status), said);
});
