'use strict';
// CHECK (R-kids): the weekly correlation's failure log says whether Sunday has a
// try left by asking correlationDue at the END of the failed run plus two hours,
// while the rule itself spaces the tries from the START (the attempt's `at`).
// A try that starts before 22:00 and ends after it is logged "no more tries this
// Sunday" although the second try is due at start + 2 h, still on that Sunday.
//
// SAFETY: a STUB ccusage first on PATH (checked before the daemon starts) under a
// private lock file; a stub claude that executes nothing; a scratch HOME, data
// dir and Claude dir; a private tmux socket. The only pids killed are the
// daemon this file started and a stub pid it wrote down, checked against the
// /proc start time and this file's case dir in its environment.
//
// PORT: 13500 + pid%50 -> 13500-13549 (free in routes-lifecycle.test.js's table).

const { test, before, after } = require('node:test');
require('./no-owner-contact');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const L = require('../lib/usageledger');

let PORT = 13500 + (process.pid % 50);
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const TMUX_SOCK = `huginn-test-chk-kids-${process.pid}`;
const APPD = path.join(__dirname, '..', 'huginn-appd.js');
const HOUR = 3_600_000;
const has = (cmd) => { try { execFileSync('sh', ['-c', `command -v ${cmd}`], { stdio: 'ignore' }); return true; } catch { return false; } };
const SKIP = !(has('flock') && has('nice') && has('ionice')) && 'flock/nice/ionice not installed';

// Fails after 20 s, the way a ccusage that read for a while and then gave up does.
const CCUSAGE_STUB = `#!/bin/sh
echo $$ > "$HUGINN_TEST_DIR/ccusage.pid"
echo "$$ $*" >> "$HUGINN_TEST_DIR/ccusage-calls.log"
sleep 20
echo 'the stub failed on purpose' >&2
exit 3
`;
const CLAUDE_STUB = '#!/bin/sh\nexec cat >/dev/null\n';

let tmp; let bin; let daemon = null; let logs = '';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
function stat(pid) {
  try {
    const s = fs.readFileSync(`/proc/${pid}/stat`, 'utf8');
    return { start: s.slice(s.lastIndexOf(')') + 2).split(' ')[19] };
  } catch { return null; }
}

before(() => {
  tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'appd-chk-kids-')));
  bin = path.join(tmp, 'bin');
  for (const d of [bin, path.join(tmp, 'home'), path.join(tmp, 'claude', 'projects'), path.join(tmp, 'state'), path.join(tmp, 'data')]) {
    fs.mkdirSync(d, { recursive: true });
  }
  fs.writeFileSync(path.join(bin, 'ccusage'), CCUSAGE_STUB, { mode: 0o755 });
  fs.writeFileSync(path.join(bin, 'claude'), CLAUDE_STUB, { mode: 0o755 });
  fs.writeFileSync(path.join(tmp, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  if (!SKIP) {
    const found = execFileSync('sh', ['-c', 'command -v ccusage'], { env: { ...process.env, PATH: `${bin}:${process.env.PATH}` }, encoding: 'utf8' }).trim();
    assert.equal(found, path.join(bin, 'ccusage'), 'a daemon here would reach a real ccusage');
  }
});

after(async () => {
  if (daemon && daemon.exitCode === null && daemon.signalCode === null) {
    const gone = new Promise((r) => daemon.once('exit', r));
    daemon.kill('SIGTERM');
    await Promise.race([gone, wait(10_000)]);
    if (daemon.exitCode === null && daemon.signalCode === null) { daemon.kill('SIGKILL'); await gone; }
  }
  let pid; try { pid = Number(fs.readFileSync(path.join(tmp, 'ccusage.pid'), 'utf8').trim()); } catch { /* never ran */ }
  if (pid) {
    let env = ''; try { env = fs.readFileSync(`/proc/${pid}/environ`, 'utf8'); } catch { /* gone */ }
    if (env.split('\0').includes(`HUGINN_TEST_DIR=${tmp}`)) { try { process.kill(pid, 'SIGKILL'); } catch { /* gone */ } }
  }
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* none */ }
  fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a failed try that starts before 22:00 and ends after it: the log must not say "no more tries this Sunday" while the rule still has one due that Sunday', { skip: SKIP }, async () => {
  PORT = await freePortInBlock(13500, PORT, 50);   // another run of this file may hold the block's pick
  // This week's Sunday 21:59:45 on the job's clock when the daemon starts; the
  // try begins within a few seconds and the stub fails 20 s later, after 22:00.
  const now = new Date();
  const sunday2159 = new Date(now.getFullYear(), now.getMonth(), now.getDate() - now.getDay(), 21, 59, 45).getTime();
  daemon = spawn(process.execPath, [APPD], {
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      ...process.env,
      PATH: `${bin}:${process.env.PATH}`,
      HOME: path.join(tmp, 'home'),
      HUGINN_TEST_DIR: tmp,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_CLEANUP: '',
      HUGINN_USAGE_CCUSAGE: '1',
      HUGINN_CCUSAGE_MEMORY_MAX: 'off',
      HUGINN_APPD_USAGE_TICK_MS: '300',
      HUGINN_APPD_USAGE_CLOCK_OFFSET_MS: String(sunday2159 - Date.now()),
      HUGINN_APPD_CCUSAGE_LOCK_FILE: path.join(tmp, 'ccusage.lock'),
    },
  });
  daemon.stdout.on('data', (b) => { logs += b; });
  daemon.stderr.on('data', (b) => { logs += b; });
  const end = Date.now() + 60_000;
  let line = null;
  while (Date.now() < end && !line) {
    const m = logs.match(/usage: weekly ccusage correlation failed:[^\n]*/);
    if (m) line = m[0];
    else await wait(200);
  }
  await ownDaemon(daemon, () => logs, PORT);   // what answered is this daemon, or the error says what it printed
  assert.ok(line, `no failure line within 60 s; log tail:\n${logs.slice(-2000)}`);
  const attempts = JSON.parse(fs.readFileSync(path.join(tmp, 'data', 'usage', 'correlation-attempts.json'), 'utf8')).attempts;
  assert.equal(attempts.length, 1, JSON.stringify(attempts));
  const at = Number(attempts[0].at);
  // Preconditions: the try began on Sunday before 22:00, so the daemon's own
  // rule has the second try due at start + 2 h, before Sunday ends.
  assert.equal(new Date(at).getDay(), 0, 'precondition: the try began on a Sunday');
  assert.ok(new Date(at).getHours() === 21, `precondition: the try began before 22:00 (it began at ${new Date(at).toTimeString()}; host too slow?)`);
  assert.equal(L.correlationDue(at + 2 * HOUR, 0, attempts), true, 'precondition: the rule has the second try due this Sunday');
  assert.equal(new Date(at + 2 * HOUR).getDay(), 0, 'precondition: start + 2 h is still Sunday');
  // The finding: the log contradicts the rule the next tick will follow.
  assert.doesNotMatch(line, /no more tries this Sunday/,
    `the log says there is no try left, yet correlationDue(start + 2 h) is true, so the retry runs at ${new Date(at + 2 * HOUR).toTimeString()} that Sunday: ${line}`);
});
