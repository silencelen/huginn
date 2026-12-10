'use strict';
// Train J part 2, J4: fifth check of the off-loop reads, on the fourth fix.
//   - The port helper (./daemon-port ownDaemon) takes a child only while it
//     lives, and only on what it printed from its own spawn on: a listen line
//     in two chunks, or on stderr, is taken; the line a stopped child left in a
//     shared buffer, a child that printed it and exited, and one killed after
//     printing it are not.
//   - noteStall on a registry that answers: the stall is decided armed on the
//     row that is there, said once over many passes, and no forced re-read is
//     begun for it (that re-read is for a row that is absent).
//
// This file has two more roles, chosen by its environment:
//   - J4C5_CHILD: a stand-in for a daemon's output: prints the listen line,
//     then waits (or exits);
//   - J4C5_ROOT: preloaded into the test daemon (NODE_OPTIONS --require): on
//     the main thread, each readdir of <claude>/sessions begun from noteStall
//     is logged, `forced` for the re-read nativeRegistryEntry begins after its
//     first read came back, `asked` otherwise.
// Nothing is timed under 500 ms: the tests wait on records, log lines and the
// hooks' own lines. Scratch folders only; the daemon gets a scratch claude dir,
// data and state dirs and a private tmux socket.
if (process.env.J4C5_CHILD) {
  childSide();
  return;
}
if (process.env.J4C5_ROOT) {
  if (require('node:worker_threads').isMainThread) registryHooks();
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
const { freePortInBlock, ownDaemon } = require('./daemon-port');

let PORT = 18520 + (process.pid % 20);   // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
const TMUX_SOCK = `huginn-test-j4c5-${process.pid}`;
const NAME = `j4c5-stall-${process.pid}`;
const SID = `0f4e0c30-0000-4000-80c5-${String(process.pid).padStart(12, '0')}`;

const run = { child: null, tmp: null, token: '', out: '', log: '', claude: '', transcript: '' };
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const said = (s) => run.out.split(s).length - 1;
const hookLines = (k) => fs.readFileSync(run.log, 'utf8').split('\n').filter((l) => l === k).length;
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { stdio: 'ignore' });
const rowOf = (b) => ((b && b.sessions) || []).find((r) => r.name === NAME) || null;
const listens = (port) => `listening on 127.0.0.1:${port} `;

const TURN = JSON.stringify({ type: 'system', subtype: 'turn_duration', durationMs: 90 });
const FABLE = JSON.stringify({ type: 'assistant', message: { model: 'claude-fable-5-1', content: [{ type: 'text', text: 'working on it' }] } });
/** The 429 as the CLI writes it (routes-resume.test.js): an assistant record of model <synthetic>. */
const STALL = (at) => JSON.stringify({
  type: 'assistant',
  timestamp: new Date(at).toISOString(),
  message: { model: '<synthetic>', content: [{ type: 'text', text: "You've hit your session limit · resets 3:10am (America/Los_Angeles)" }] },
  isApiErrorMessage: true,
  apiErrorStatus: 429,
  error: 'rate_limit',
});

function api(p, { method = 'GET', body = null, ms = 30_000 } = {}) {
  return new Promise((ok) => {
    const req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method, agent: false,
      headers: { Authorization: `Bearer ${run.token}`, 'Content-Type': 'application/json' },
    }, (res) => {
      let b = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { b += c; });
      res.on('end', () => { let parsed = null; try { parsed = JSON.parse(b); } catch { /* not json */ } ok({ status: res.statusCode, body: parsed }); });
    });
    req.setTimeout(ms, () => req.destroy(new Error('no answer')));
    req.on('error', (e) => ok({ status: 0, error: e.message }));
    req.end(body === null ? undefined : body);
  });
}

async function until(what, fn, ms, every = 500) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`gave up waiting for ${what}`);
    await wait(every);
  }
}

/** A headroom pass now: the settings route runs one at once (routes-resume.test.js does the same). */
const nudge = () => api('/v1/headroom/settings', { method: 'PATCH', body: '{}' });

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4c5-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['state', 'projects-home', 'data', 'claude/sessions', 'claude/projects/-tmp-j4c5']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  run.claude = path.join(tmp, 'claude');
  run.log = path.join(tmp, 'j4c5.log');
  fs.writeFileSync(run.log, '');
  run.transcript = path.join(run.claude, 'projects', '-tmp-j4c5', `${SID}.jsonl`);
  fs.writeFileSync(run.transcript, `${[FABLE, TURN].join('\n')}\n`);   // no 429 yet
  // Claude Code's own row: an interactive CLI session, whose wait is armed.
  fs.writeFileSync(path.join(run.claude, 'sessions', 'stall.json'), JSON.stringify({
    pid: 1, sessionId: SID, entrypoint: 'cli', kind: 'interactive', version: '2.1.258',
  }));
  tmux(['new-session', '-d', '-s', NAME, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  // Stamped after its session exists, as the hook does: a stamp older than the
  // session's birth is a previous session's state, which the daemon drops.
  fs.writeFileSync(path.join(tmp, 'state', NAME), JSON.stringify({
    state: 'idle', sessionId: SID, transcript: run.transcript, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));
  await startDaemon();
  await until('the session to be listed with its id (the registry read once)', async () => {
    const rows = ((await api('/v1/sessions')).body || {}).sessions || [];
    return rows.some((r) => r.name === NAME && r.claudeSessionId === SID);
  }, 120_000);
});

/** The test daemon on the scratch dirs with this file preloaded; resolves once it answers. */
async function startDaemon() {
  const tmp = run.tmp;
  PORT = await freePortInBlock(18520, PORT);
  const from = run.out.length;   // what this daemon prints, from its own spawn on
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
      J4C5_ROOT: run.claude,
      J4C5_LOG: run.log,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 600; i++) {
    if ((await api('/v1/ping', { ms: 5000 })).status === 200) break;
    await wait(200);
  }
  await ownDaemon(child, () => run.out.slice(from), PORT);
}

after(async () => {
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GUARD: the port helper takes a live child on its own lines only: split in two chunks or on stderr it is taken; a stopped child\'s line in the shared buffer, a child that exited, a child killed after printing it are not', { timeout: 120_000 }, async () => {
  const port = PORT;
  const buf = { s: '' };   // one buffer for every child, as a setup that restarts its daemon keeps
  const kids = [];
  const start = (how) => {
    const from = buf.s.length;   // what this child prints starts here
    const child = spawn(process.execPath, [__filename], {
      env: { ...process.env, J4C5_CHILD: how, J4C5_PORT: String(port) },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    kids.push(child);
    child.stdout.on('data', (b) => { buf.s += b; });
    child.stderr.on('data', (b) => { buf.s += b; });
    return { child, mine: () => buf.s.slice(from) };
  };
  try {
    for (const how of ['split', 'stderr']) {
      const k = start(how);
      await ownDaemon(k.child, k.mine, port);   // taken
      await stopDaemon(k.child);
    }
    const quiet = start('silent');
    assert.ok(buf.s.includes(listens(port)), 'the shared buffer holds the stopped children\'s listen lines');
    await assert.rejects(ownDaemon(quiet.child, quiet.mine, port, 2_000), /did not listen/,
      'a live child that said nothing is not taken on the line a stopped one left');
    const gone = start('exit');
    await new Promise((ok) => { gone.child.once('close', ok); });
    assert.ok(gone.mine().includes(listens(port)), 'the child that exited had printed its listen line');
    await assert.rejects(ownDaemon(gone.child, gone.mine, port), /did not listen/, 'a child that exited is not taken');
    const shot = start('whole');
    await until('the child to print its listen line', async () => shot.mine().includes(listens(port)), 60_000, 100);
    shot.child.kill('SIGTERM');
    await assert.rejects(ownDaemon(shot.child, shot.mine, port), /did not listen/, 'a child killed after printing it is not taken');
  } finally {
    for (const c of kids) await stopDaemon(c);
  }
});

test('GUARD: a stall on a registry that answers is decided armed on the row that is there, said once over many passes, with no forced re-read begun for it', { timeout: 300_000 }, async (t) => {
  fs.writeFileSync(run.transcript, `${[FABLE, TURN, STALL(Date.now() - 5_000)].join('\n')}\n`);
  let decided = null;
  await until('the stall to be decided', async () => {
    await nudge();
    decided = rowOf((await api('/v1/headroom')).body);
    return !!(decided && decided.stalled);
  }, 120_000, 1000);
  // More passes after the decision: a nudge each second, and the ten-second poll at least once.
  const end = Date.now() + 15_000;
  while (Date.now() < end) { await nudge(); await wait(1000); }
  const line = `headroom: ${NAME} stalled on the `;
  t.diagnostic(`registry reads ${hookLines('read')} (begun from noteStall: asked ${hookLines('asked')}, forced ${hookLines('forced')}), said ${said(line)}; stall ${JSON.stringify(decided.stall)}`);
  assert.ok(hookLines('read') > 0, 'the hook saw the registry reads, so its counts from noteStall are real');
  assert.equal(decided.stall.nativeArmed, true, 'decided on the row that is there: an interactive CLI session, its own wait armed');
  assert.equal(said(line), 1, 'said (and pushed) once for the stall, over every pass after it');
  assert.equal(hookLines('forced'), 0, 'no forced re-read is begun for a row that is there');
});

// The stand-in child (see the top): installed only when J4C5_CHILD is set.
function childSide() {
  const line = `huginn-appd 0.0.0 listening on 127.0.0.1:${process.env.J4C5_PORT} (https + http; tls sha256 00)\n`;
  const how = process.env.J4C5_CHILD;
  const half = line.indexOf('127.0.0.1:') + 5;   // inside the address
  if (how === 'split') {
    process.stdout.write(line.slice(0, half));
    setTimeout(() => { process.stdout.write(line.slice(half)); }, 600);
  } else if (how === 'stderr') {
    process.stderr.write(line);
  } else if (how === 'exit') {
    process.stdout.write(line);
    setTimeout(() => { process.exit(0); }, 600);
    return;
  } else if (how === 'whole') {
    process.stdout.write(line);
  }
  setInterval(() => { }, 1000);   // 'silent' prints nothing; every kind but 'exit' waits to be stopped
}

// The daemon side (see the top): installed only when J4C5_ROOT is set.
function registryHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const dir = px.join(process.env.J4C5_ROOT, 'sessions');
  const note = (l) => { try { fsx.appendFileSync(process.env.J4C5_LOG, `${l}\n`); } catch { /* best effort */ } };
  const readdir = fsx.promises.readdir;
  fsx.promises.readdir = function seenReaddir(p, ...a) {
    if (String(p) === dir) {
      note('read');   // every registry read, whoever begins it: proves the hook is in place
      const limit = Error.stackTraceLimit;
      Error.stackTraceLimit = 40;
      const stack = String(new Error().stack);
      Error.stackTraceLimit = limit;
      if (/ at nativeRegistryEntry [^\n]*\n\s+at async noteStall /.test(stack)) note('forced');
      else if (/ at (async )?noteStall /.test(stack)) note('asked');
    }
    return readdir.call(fsx.promises, p, ...a);
  };
}
