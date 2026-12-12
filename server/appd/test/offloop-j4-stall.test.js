'use strict';
// Train J part 2, J4: auto-resume decides a stalled session only on a fresh
// registry read. noteStall asks Claude Code's session registry whether the
// session's own usage-limit wait is armed, and that answer is never revisited
// for the stall. While the registry reads hang, the memo still holds the rows
// of the last read that came back, however old; decided on one of them, a wrong
// "not armed" lets appd type into a session Claude Code resumes itself. Rule:
// rows within the memo's window or a read that came back for this ask; without
// one, nothing is noted, pushed or typed, and the next turn asks again.
//
// One daemon with THIS FILE preloaded (NODE_OPTIONS --require; with J4S_ROOT
// set, only the hooks at the bottom run, on the main thread):
//   - every readFile of <claude>/sessions/stall.json waits while the gate
//     `hold` exists, until the gate `release` exists (a registry that hangs);
//   - once the gate `armed` exists, a read of the stalled transcript made by
//     noteStall is logged (`tail`): the decision follows it without any I/O
//     while both registry reads are given up.
// Nothing is timed under 500 ms: the test waits on the daemon's log lines, the
// hooks' own and the headroom records. Scratch folders only; the daemon gets a
// scratch claude dir, data and state dirs and a private tmux socket.
if (process.env.J4S_ROOT) {
  if (require('node:worker_threads').isMainThread) stallHooks();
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

let PORT = 18480 + (process.pid % 20);   // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
const TMUX_SOCK = `huginn-test-j4s-${process.pid}`;
const NAME = `j4s-stall-${process.pid}`;
const SID = `0f4e0c30-0000-4000-8099-${String(process.pid).padStart(12, '0')}`;

const run = { child: null, tmp: null, token: '', out: '', log: '', gates: '', claude: '', transcript: '' };
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const said = (s) => run.out.split(s).length - 1;
const hookLines = (k) => fs.readFileSync(run.log, 'utf8').split('\n').filter((l) => l === k).length;
const gate = (n) => path.join(run.gates, n);
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { stdio: 'ignore' });
const rowOf = (b) => ((b && b.sessions) || []).find((r) => r.name === NAME) || null;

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
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'offloop-j4s-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['state', 'projects-home', 'data', 'gates', 'claude/sessions', 'claude/projects/-tmp-j4s']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  run.claude = path.join(tmp, 'claude');
  run.gates = path.join(tmp, 'gates');
  run.log = path.join(tmp, 'j4s.log');
  fs.writeFileSync(run.log, '');
  run.transcript = path.join(run.claude, 'projects', '-tmp-j4s', `${SID}.jsonl`);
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
  PORT = await freePortInBlock(18480, PORT);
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
      J4S_ROOT: run.claude,
      J4S_TRANSCRIPT: run.transcript,
      J4S_GATES: run.gates,
      J4S_LOG: run.log,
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
  try { fs.writeFileSync(gate('release'), ''); } catch { /* gone */ }
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a stall seen while the registry reads hang is not decided on the row the memo kept from before; the first read that comes back decides it, armed', { timeout: 300_000 }, async (t) => {
  // The memo holds the session's row (the listing read it). From now on every
  // read of it hangs; the daemon gives each read up after its bound, says so
  // once each, and never starts a third.
  fs.writeFileSync(gate('hold'), '');
  await until('both registry reads to be given up', async () => {
    await api('/v1/sessions');   // asks the registry once the memo is older than its window
    return said('the session registry read has not returned') >= 2;
  }, 150_000);
  // The 429, then the mark: a tail read noteStall logs from here on saw it.
  fs.writeFileSync(run.transcript, `${[FABLE, TURN, STALL(Date.now() - 5_000)].join('\n')}\n`);
  fs.writeFileSync(gate('armed'), '');
  await until('a headroom pass to read the stalled transcript', async () => { await nudge(); return hookLines('tail') >= 1; }, 120_000, 1000);
  const during = rowOf((await api('/v1/headroom')).body);
  const saidDuring = said(`headroom: ${NAME} stalled`);
  const held = hookLines('held');
  fs.writeFileSync(gate('release'), '');
  let decided = null;
  await until('the stall to be decided on a read that came back', async () => {
    await nudge();
    decided = rowOf((await api('/v1/headroom')).body);
    return !!(decided && decided.stalled);
  }, 120_000, 1000);
  t.diagnostic(`held ${held}; during: ${JSON.stringify(during && during.stall)} (said ${saidDuring}); after: ${JSON.stringify(decided.stall)}`);
  assert.ok(during, 'the headroom pass that read the 429 has the session');
  assert.equal(during.stalled, false, 'nothing is noted on a registry row older than the memo\'s window');
  assert.equal(saidDuring, 0, 'nothing is said (or pushed) for the stall while no read came back');
  assert.equal(decided.stall.nativeArmed, true, 'the row a read brought back: an interactive CLI session, its own wait armed');
});

// The daemon side of this file (see the top): installed only when J4S_ROOT is set.
function stallHooks() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const row = px.join(process.env.J4S_ROOT, 'sessions', 'stall.json');
  const transcript = process.env.J4S_TRANSCRIPT;
  const on = (n) => fsx.existsSync(px.join(process.env.J4S_GATES, n));
  const note = (line) => { try { fsx.appendFileSync(process.env.J4S_LOG, `${line}\n`); } catch { /* best effort */ } };
  const readFile = fsx.promises.readFile;
  fsx.promises.readFile = function heldReadFile(p, ...a) {
    if (String(p) === row && on('hold') && !on('release')) {
      note('held');
      return new Promise((ok, no) => {
        const tick = setInterval(() => {
          if (!on('release')) return;
          clearInterval(tick);
          readFile.call(fsx.promises, p, ...a).then(ok, no);
        }, 100);
      });
    }
    return readFile.call(fsx.promises, p, ...a);
  };
  for (const k of ['openSync', 'readFileSync']) {
    const real = fsx[k];
    fsx[k] = function seen(p, ...a) {
      if (String(p) === transcript && on('armed') && / at noteStall /.test(String(new Error().stack))) note('tail');
      return real.call(fsx, p, ...a);
    };
  }
  // The headroom reader reads the transcript off the main thread (Train M): its open counts too.
  const open = fsx.promises.open;
  fsx.promises.open = function seenOpen(p, ...a) {
    if (String(p) === transcript && on('armed') && / at (?:async )?readHeadroomTail /.test(String(new Error().stack))) note('tail');
    return open.call(fsx.promises, p, ...a);
  };
}
