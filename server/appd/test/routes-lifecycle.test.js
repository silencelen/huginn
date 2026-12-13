'use strict';
// Route-level tests for the session lifecycle: /keys text delivery, the DELETE
// hygiene (kill AND remove the orphaned state file), and the soft-end route
// including the auto-end-on-settle timing. Clones the throwaway-daemon harness
// from routes-answer.test.js.
//
// SAFETY: never touches a real session. Every tmux session it makes is named
// `life-<pid>-*`, runs an inert `cat >/dev/null` so any typed text cannot
// execute, and is killed in after(). State files are written into a scratch
// HUGINN_APPD_STATE_DIR, never the live daemon's /run directory.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION — every file here binds a real socket and `node --test` runs
// the files CONCURRENTLY, so these ranges must not overlap. They did: this file
// and routes-lifecycle both sat inside 9700-9949, and the suite passed four times
// before failing 16 tests on an unlucky pair of pids. The width is what makes a
// range, not the base, so both are fixed here:
//
//   routes-answer       8788 + pid%900   ->  8788-9687
//   routes-lifecycle    9700 + pid%100   ->  9700-9799   (this file)
//   routes-rounds       9800 + pid%60    ->  9800-9859
//   routes-devices      9870 + pid%50    ->  9870-9919
//   session-identity    9930 + pid%40    ->  9930-9969
//   breaker-fixes       9971 + pid%25    ->  9971-9995
//   routes-modelgate   10000 + pid%50    -> 10000-10049
//   routes-localmodels 10050 + pid%50   -> 10050-10099
//   routes-polish      10100 + pid%50    -> 10100-10149
//   routes-scratchpads 10150 + pid%50    -> 10150-10199
//   routes-overview    10200 + pid%50    -> 10200-10249
//   push-retire         10250 + pid%50   -> 10250-10299
//   routes-desktop      10300 + pid%50   -> 10300-10349
//   routes-agent-transcript  10400 + pid%50 -> 10400-10449
//   routes-resume       10450 + pid%10   -> 10450-10459
//   routes-refresh      10460 + pid%40   -> 10460-10499
//
// ⚠ 10450-10499 was ONE block in the wave-1 contract; it is SPLIT — resume keeps
// the bottom ten, refresh the upper forty. Widening either back re-collides.
//   routes-typing       10500 + pid%50   -> 10500-10549
//   routes-quick-actions 10600 + pid%50  -> 10600-10649
//   routes-session-state 10750 + pid%50  -> 10750-10799
//   routes-session-start 10800 + pid%50  -> 10800-10849
//   routes-paste-settle 10950 + pid%50   -> 10950-10999
//   routes-archive     11250 + pid%50   -> 11250-11299
//     (11000-11249 are spoken for by work in flight on sibling branches)
//   routes-files-image  11300 + pid%50   -> 11300-11349
//   routes-session-names 11700 + pid%25  -> 11700-11724
//   routes-projects-change 11725 + pid%25 -> 11725-11749
//   routes-tmux-health  11420 + pid%20   -> 11420-11439
//   routes-pane-lease   11450 + pid%50   -> 11450-11499
//   routes-apps-icons   11500 + pid%25   -> 11500-11524
//   routes-apps-reach   11525 + pid%12   -> 11525-11536
//   routes-draft-guard  11550 + pid%50   -> 11550-11599
//   routes-queue-boundary 11600 + pid%12 -> 11600-11611  (the w6 block, 11600-11649)
//   routes-projects-end 11612 + pid%12  -> 11612-11623
//   routes-projects-members 11624 + pid%12 -> 11624-11635
//   routes-into-draft   11636 + pid%12   -> 11636-11647  (the r2 block, 11636-11699)
//   routes-challenge    11650 + pid%25   -> 11650-11674
//   routes-paste-delivery 11675 + pid%25 -> 11675-11699
//   routes-outbox       11800 + pid%50   -> 11800-11849
//   routes-session-cwd  11900 + pid%50   -> 11900-11949
//   routes-session-request 11950 + pid%50 -> 11950-11999
//   routes-usage        11850 + pid%50   -> 11850-11899
//   children-daemon     13450 + pid%50   -> 13450-13499
//
// Also spoken for, outside this directory: scripts/test-llm-shim.js holds
// 18790-18799, and scripts/test-client.sh's stub daemons hold 18787 (headroom)
// and 18811 (archive).
//
// Adding a file? Take the next free block and extend this table, in every file.
let PORT = 9700 + (process.pid % 100);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget, holdFor, SOFT_END_FLOOR_MS } = require('./load-budget');
const PFX = `life-${process.pid}`;
// Private tmux socket shared with the daemon under test (HUGINN_APPD_TMUX_SOCKET),
// so a session leaked by a SIGKILL never appears in the operator's desktop as
// `life-<pid>-*` noise — the exact leak reported 2026-09-01. `-L`, not
// TMUX_TMPDIR: an inherited $TMUX from the launching pane overrides the latter
// but never the former.
const TMUX_SOCK = `huginn-test-${process.pid}`;

let tmp, stateDir, token, daemon;
const madeSessions = new Set();

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function capture(name) {
  try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; }
}
function mkSession(suffix) {
  const name = `${PFX}-${suffix}`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30', 'cat >/dev/null']);
  madeSessions.add(name);
  return name;
}
function sessionAlive(name) {
  try { sh('tmux', ['has-session', '-t', `=${name}`]); return true; } catch { return false; }
}
function writeState(name, state, ts = Math.floor(Date.now() / 1000)) {
  fs.writeFileSync(path.join(stateDir, name),
    JSON.stringify({ state, sessionId: null, transcript: null, cwd: tmp, ts }));
}
async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
/** Poll the pane until it shows `re`, rather than sleeping a fixed time for the paint. */
async function paneShows(name, re, ms = 15_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const text = capture(name);
    if (re.test(text)) return text;
    if (Date.now() > deadline) {
      throw new Error(`${name} never showed ${re} within ${ms}ms. Pane held: ${JSON.stringify(text).slice(0, 400)}`);
    }
    await wait(100);
  }
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-life-'));
  stateDir = path.join(tmp, 'state');
  fs.mkdirSync(stateDir);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.mkdirSync(path.join(tmp, 'data'));

  PORT = await freePortInBlock(9700, PORT, 100);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) { // 30s cap: parallel gradle load on this host has pushed daemon start past 10s
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
  // ⚠ IS THE DAEMON ON THIS PORT ACTUALLY OURS? The formula above gives few
  // slots, and a daemon leaked by an earlier run — a test process killed before
  // after() could fire — sits on one, answers /v1/ping happily because ping
  // needs no token, and rejects OURS. That surfaced once as twelve tests failing
  // with `401 unauthorized`, which reads like a code bug and is not one. So ask
  // an AUTHENTICATED question before trusting the port, and say plainly what is
  // wrong: `ss -ltnp | grep <port>` then kill it.
  const own = await api('/v1/rounds');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }
});

/**
 * SIGTERM, then SIGKILL if it will not go, and wait until the process is REAPED.
 *
 * ⚠ SIGTERM IS A REQUEST, AND THE SCRATCH TREE IS NOT OURS UNTIL IT IS ANSWERED.
 * The daemon still has writes in flight, and on a loaded host those land after
 * this hook has started walking the directory — rimraf deletes a file, the
 * daemon writes another, and the rmdir fails ENOTEMPTY. `node --test` reports
 * that as the whole FILE failing with every test inside it green, which reads
 * like a mystery and is a race in the teardown. Reproduced 2026-09-15.
 */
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

after(async () => {
  for (const name of madeSessions) {
    try { sh('tmux', ['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
  }
  // Reap the private server outright (-L targets only OUR socket, never default).
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('/keys delivers literal text into the pane', async () => {
  const name = mkSession('keys');
  const { status } = await api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'HELLO-FROM-KEYS' }),
  });
  assert.equal(status, 200);
  // Polled, not slept: tmux delivering the keys and the shell echoing them are
  // two scheduler decisions, and both queue behind a loaded host.
  assert.match(await paneShows(name, /HELLO-FROM-KEYS/), /HELLO-FROM-KEYS/);
});

/** A pane that has fallen through to a login shell: a prompt drawn, no composer,
 *  and everything typed into it captured so the test can prove what arrived. */
function mkShellPane(suffix) {
  const name = `${PFX}-${suffix}`;
  const out = path.join(tmp, `${suffix}.txt`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'printf "root@huginn:~/projects/app# "; cat > ${out}'`]);
  madeSessions.add(name);
  return { name, out };
}

test('a message is NOT submitted into a pane that has dropped to a shell (#15)', async () => {
  // ⚠ WHAT THIS PREVENTS. `claude` exits — a broken install, a node upgrade, or
  // the owner's own /exit in a `cc` session — and the pane underneath is a root
  // login shell. The chat composer sends text+Enter, so bash RAN the owner's
  // message: `please rewrite > notes.txt tomorrow` truncated notes.txt to zero
  // bytes. The route answered 200 and /typing reported no error.
  const { name, out } = mkShellPane('shellfall');
  writeState(name, 'idle');
  await paneShows(name, /app#/);
  const { status, body } = await api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'please rewrite > notes.txt tomorrow', keys: ['Enter'] }),
  });
  assert.equal(status, 409, JSON.stringify(body));
  assert.match(body.error, /shell/i, 'the client can say WHY');
  await wait(600);
  const landed = fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '';
  assert.equal(landed, '', 'bash was never handed a line to run');
  assert.doesNotMatch(capture(name), /notes\.txt/, 'nothing was even typed at the prompt');
});

test('text WITHOUT Enter still reaches a shell pane (#15)', async () => {
  // The refusal is about the SUBMIT, not about the pane: the Screen tab types
  // into whatever is there and sends its Enter as a raw key, and a person
  // driving a shell deliberately must keep working.
  const { name, out } = mkShellPane('shellnoenter');
  writeState(name, 'idle');
  await paneShows(name, /app#/);
  const { status, body } = await api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'ls -la' }),
  });
  assert.equal(status, 200, JSON.stringify(body));
  assert.equal(body.delivered, true);
  // It is at the prompt, echoed, and NOT run: the tty hands `cat` a line only
  // when an Enter closes one, so the capture file staying empty is the proof.
  await paneShows(name, /ls -la/);
  await wait(300);
  assert.equal(fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '', '', 'typed, not submitted');
});

test('DELETE kills the session AND removes its state file', async () => {
  const name = mkSession('del');
  writeState(name, 'idle');
  assert.ok(fs.existsSync(path.join(stateDir, name)), 'precondition: state file exists');

  const { status } = await api(`/v1/sessions/${name}`, { method: 'DELETE' });
  assert.equal(status, 200);
  assert.equal(sessionAlive(name), false, 'session killed');
  assert.equal(fs.existsSync(path.join(stateDir, name)), false,
    'the orphaned state file must be removed (SessionEnd hook never fires on a kill)');
});

test('soft-end types the phrase and reports it', async () => {
  const name = mkSession('soft');
  writeState(name, 'idle');
  const { status, body } = await api(`/v1/sessions/${name}/soft-end`, {
    method: 'POST', body: JSON.stringify({ auto: false }),
  });
  assert.equal(status, 200);
  assert.equal(body.auto, false);
  assert.match(body.phrase, /finish/i);
  await wait(300);
  // The phrase (its first word is enough; the pane wraps) reached the pane.
  assert.match(capture(name), /Finish/);
});

test('soft-end refuses while a question is waiting', async () => {
  const name = mkSession('attn');
  writeState(name, 'attention');
  const { status } = await api(`/v1/sessions/${name}/soft-end`, {
    method: 'POST', body: JSON.stringify({}),
  });
  assert.equal(status, 409);
});

test('soft-end refuses a pane with no Claude state unless forced', async () => {
  const name = mkSession('shell');            // no state file written
  const refused = await api(`/v1/sessions/${name}/soft-end`, {
    method: 'POST', body: JSON.stringify({}),
  });
  assert.equal(refused.status, 409, 'a plain shell would EXECUTE the phrase');
  const forced = await api(`/v1/sessions/${name}/soft-end`, {
    method: 'POST', body: JSON.stringify({ force: true, auto: false }),
  });
  assert.equal(forced.status, 200);
});

test('soft-end 404s an unknown session', async () => {
  const { status } = await api(`/v1/sessions/${PFX}-nope/soft-end`, {
    method: 'POST', body: JSON.stringify({ force: true }),
  });
  assert.equal(status, 404);
});

test('compact types the /compact command when idle', async () => {
  const name = mkSession('cmpz');
  writeState(name, 'idle');
  const { status, body } = await api(`/v1/sessions/${name}/compact`, {
    method: 'POST', body: JSON.stringify({}),
  });
  assert.equal(status, 200);
  assert.equal(body.sent, '/compact');
  assert.equal(body.queued, false);
  await wait(300);
  assert.match(capture(name), /\/compact/);
});

test('compact reports queued mid-turn', async () => {
  const name = mkSession('cmpq');
  writeState(name, 'running');            // a turn is in flight
  const { status, body } = await api(`/v1/sessions/${name}/compact`, {
    method: 'POST', body: JSON.stringify({}),
  });
  assert.equal(status, 200);
  assert.equal(body.queued, true, 'mid-turn /compact queues until the turn ends');
});

test('compact refuses while a question is waiting', async () => {
  const name = mkSession('cmpa');
  writeState(name, 'attention');
  const { status } = await api(`/v1/sessions/${name}/compact`, {
    method: 'POST', body: JSON.stringify({}),
  });
  assert.equal(status, 409, 'a digit-prompt must not receive "/compact" as prose');
});

test('compact refuses a pane with no Claude state', async () => {
  const name = mkSession('cmps');           // no state file written
  const { status } = await api(`/v1/sessions/${name}/compact`, {
    method: 'POST', body: JSON.stringify({}),
  });
  assert.equal(status, 409, 'a plain shell would RUN "/compact" as a command');
});

test('a fresh compacting marker reads as compacting; a stale one does not', async () => {
  const name = mkSession('cmpk');
  writeState(name, 'idle');
  const dir = path.join(stateDir, '.compacting');
  fs.mkdirSync(dir, { recursive: true });
  const marker = path.join(dir, name);

  fs.writeFileSync(marker, '');             // PreCompact just fired
  let r = await api(`/v1/sessions/${name}/screen`);
  assert.equal(r.body.compacting, true);

  // If PostCompact never fires, the marker must not pin "Compacting…" forever.
  const old = Date.now() / 1000 - 10 * 60;  // 10 min ago; TTL is 5
  fs.utimesSync(marker, old, old);
  r = await api(`/v1/sessions/${name}/screen`);
  assert.equal(r.body.compacting, false, 'a marker older than the TTL is stale, not stuck');
});

test('auto soft-end kills the session once idle has held', async () => {
  const name = mkSession('auto');
  writeState(name, 'running');
  const { status, body } = await api(`/v1/sessions/${name}/soft-end`, {
    method: 'POST', body: JSON.stringify({ auto: true }),
  });
  assert.equal(status, 200);
  assert.equal(body.auto, true);
  assert.equal(body.queued, true, 'sent while running, so it queued');

  // Arm: a running observation. Rewriting the state file triggers the daemon's
  // fs.watch -> softEndTick — late on a loaded host, where a pass that ran after
  // the idle below never saw `running`, the end never armed, and the session
  // could only expire. Held past one floor tick, it is certainly seen.
  await holdFor(SOFT_END_FLOOR_MS, 500, () => writeState(name, 'running'));
  // Now settle: idle, and keep it idle past the stability gate (KILL_STABLE_MS
  // = 3s). Two idle observations >3s apart are needed; the rewrite drives a tick.
  writeState(name, 'idle');
  await wait(3400);
  writeState(name, 'idle');
  // Give the tick + tmux kill time to land. A late first idle pass leaves the
  // two observations under 3 s apart, and the kill then comes on the next floor
  // tick (≤ 10 s): a WAIT for a kill that is coming, so its budget is scaled.
  const by = Date.now() + budget(12_000);
  while (sessionAlive(name) && Date.now() < by) await wait(150);
  assert.equal(sessionAlive(name), false, 'a settled auto soft-end should have ended the session');
});

test('attention cancels a pending auto soft-end (the wrap-up asked a question)', async () => {
  const name = mkSession('cancel');
  writeState(name, 'running');
  await api(`/v1/sessions/${name}/soft-end`, { method: 'POST', body: JSON.stringify({ auto: true }) });
  writeState(name, 'running');
  await wait(300);
  writeState(name, 'attention');      // the wrap-up turned into a question
  await wait(600);
  writeState(name, 'attention');
  await wait(600);
  assert.equal(sessionAlive(name), true, 'a question must never be followed by a kill');
});

// --- uploads served back for chat-history thumbnails ------------------------

async function upload(bytes, contentType) {
  const res = await fetch(`${BASE}/v1/uploads`, {
    method: 'POST',
    headers: { authorization: `Bearer ${token}`, 'content-type': contentType },
    body: bytes,
  });
  return { status: res.status, body: await res.json().catch(() => null) };
}

test('an uploaded image is served back byte-identical with a safe type + nosniff', async () => {
  // A 1x1 PNG.
  const png = Buffer.from(
    '89504e470d0a1a0a0000000d494844520000000100000001080600000' +
    '01f15c4890000000d49444154789c6360000002000100' +
    '05fe02fea7c1b2c40000000049454e44ae426082', 'hex');
  const up = await upload(png, 'image/png');
  assert.equal(up.status, 200);
  const base = up.body.path.split('/').pop();

  const res = await fetch(`${BASE}/v1/uploads/${base}`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get('content-type'), 'image/png');
  assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
  const got = Buffer.from(await res.arrayBuffer());
  assert.ok(got.equals(png), 'served bytes must be identical to what was uploaded');
});

test('a non-image upload serves as octet-stream', async () => {
  const up = await upload(Buffer.from('id,name\n1,a\n'), 'text/csv');
  assert.equal(up.status, 200);
  const base = up.body.path.split('/').pop();
  const res = await fetch(`${BASE}/v1/uploads/${base}`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get('content-type'), 'application/octet-stream');
  res.body?.cancel?.();
});

test('uploads GET refuses a traversal name and 404s a missing one', async () => {
  const trav = await fetch(`${BASE}/v1/uploads/${encodeURIComponent('../token')}`,
    { headers: { authorization: `Bearer ${token}` } });
  assert.ok(trav.status === 400 || trav.status === 404, 'a separator in the name must not resolve');
  trav.body?.cancel?.();

  const missing = await fetch(`${BASE}/v1/uploads/up-does-not-exist.jpg`,
    { headers: { authorization: `Bearer ${token}` } });
  assert.equal(missing.status, 404);
  missing.body?.cancel?.();
});

test('uploads GET requires auth', async () => {
  const res = await fetch(`${BASE}/v1/uploads/whatever.jpg`);
  assert.equal(res.status, 401);
  res.body?.cancel?.();
});

test('a present but WRONG bearer is rejected (auth compares the token, not just the scheme)', async () => {
  // The test above sends NO header — it exercises the missing/malformed-scheme
  // branch. This one sends a well-formed Bearer carrying the wrong secret, pinning
  // the token-COMPARISON branch, which is the gate that actually protects the host.
  const wrong = await fetch(`${BASE}/v1/uploads/whatever.jpg`, {
    headers: { authorization: `Bearer ${'0'.repeat(64)}` },
  });
  assert.equal(wrong.status, 401, 'a valid-scheme wrong token must not authorize');
  wrong.body?.cancel?.();
  // Control: the SAME route with the correct token does not 401 (it 404s the
  // missing file), proving the 401 above is about the token, not the route.
  const right = await fetch(`${BASE}/v1/uploads/whatever.jpg`, {
    headers: { authorization: `Bearer ${token}` },
  });
  assert.notEqual(right.status, 401, 'the correct token authorizes this route');
  right.body?.cancel?.();
});

// --- ask-sidecar fusion at the route layer ---------------------------------

function writeAskSidecar(name, questions) {
  fs.mkdirSync(path.join(stateDir, '.ask'), { recursive: true });
  fs.writeFileSync(path.join(stateDir, '.ask', name),
    JSON.stringify({ v: 1, tool: 'AskUserQuestion', sessionId: 's', ts: Math.floor(Date.now() / 1000),
      input: { questions } }));
}
const COLOR_Q = [{
  question: 'Pick a color?', header: 'Color', multiSelect: false,
  options: [
    { label: 'Red', description: 'warm' },
    { label: 'Green', description: 'calm' },
    { label: 'Blue', description: 'cool' },
  ],
}];
const COLOR_PANE = [
  'Pick a color?', '',
  '❯ 1. Red', '  2. Green', '  3. Blue',
  '  4. Type something.', '  5. Chat about this', '',
  'Enter to select · Esc to cancel',
].join('\\n');

// A session whose pane already shows `paneText` (printf runs, then cat holds so
// the shell prompt never draws under it — a shell prompt reads as chrome and
// correctly makes detectPrompt call the run history).
function mkSessionWithPane(suffix, paneText) {
  const name = `${PFX}-${suffix}`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'printf "${paneText}\\n"; cat'`]);
  madeSessions.add(name);
  return name;
}

/**
 * `/screen`, once the daemon has DECIDED something about the pane.
 *
 * ⚠ The wait is for the PRECONDITION, never for the verdict. Every fixture here
 * forks a shell that printf's its pane and a sidecar file that has to be read
 * back; on a host running parallel gradle builds that paint lands well after the
 * fixed 400-500 ms these tests used to sleep, and a `/screen` taken before it
 * reads an EMPTY pane — no run, no fusion, no card — which failed as "it is
 * offered as a read-only ask card" and looked like a daemon bug.
 *
 * So this returns as soon as there is an answer of ANY kind, tappable prompt or
 * ask card, and the assertions at the call site still say which one it had to
 * be. A daemon that offers the wrong one fails on the assertion that names it,
 * exactly as before; only "the pane had not painted yet" is waited out.
 */
async function screenDecided(name, ms = 20_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const r = await api(`/v1/sessions/${name}/screen`);
    if (r.status === 200 && r.body && (r.body.prompt || r.body.ask)) return r;
    if (Date.now() > deadline) {
      throw new Error(`/screen detected neither a prompt nor an ask card on ${name} within ${ms}ms. `
        + `Last body: ${JSON.stringify(r.body).slice(0, 400)} — pane held: ${JSON.stringify(capture(name)).slice(0, 400)}`);
    }
    await wait(100);
  }
}

/**
 * The COLOR_PANE dialog, with every keystroke sent into the pane captured RAW:
 * an answer is the digit alone, with no Enter to end a line for a cooked tty.
 */
function mkAnswerable(suffix) {
  const name = `${PFX}-${suffix}`;
  const out = path.join(tmp, `${suffix}.keys`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'printf "${COLOR_PANE}\\n"; stty raw -echo; cat > ${out}'`]);
  madeSessions.add(name);
  return { name, out };
}

test('two answers to the same question type ONE digit (#11)', async () => {
  // ⚠ CHECK-AND-ACT WITH NOTHING BETWEEN THE CHECK AND THE ACT. The route
  // captures the pane, validates the fingerprint, then types — four awaits
  // apart, with no per-session lock — so two answers for the SAME question both
  // passed the guard before either typed. Measured window 10-15 ms idle, ~90 ms
  // with a modelled repaint lag. Against a real TUI the first digit answers the
  // dialog and the second lands in the composer, where its Enter submits a bare
  // digit as a new prompt into a working conversation. The realistic trigger is
  // one push answered on two devices, or the desktop's toast activation firing
  // twice (Main.kt bypasses SessionController's in-flight guard).
  const { name, out } = mkAnswerable('race');
  writeAskSidecar(name, COLOR_Q);
  const { body } = await screenDecided(name);
  const fingerprint = body.prompt.fingerprint;

  const answer = () => api(`/v1/sessions/${name}/answer`, {
    method: 'POST', body: JSON.stringify({ option: 1, fingerprint }),
  });
  const [a, b] = await Promise.all([answer(), answer()]);
  const codes = [a.status, b.status].sort();
  assert.deepEqual([200, 409], codes, `${JSON.stringify(a.body)} / ${JSON.stringify(b.body)}`);

  await wait(500);
  const typed = fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '';
  assert.equal('1', typed, 'one digit reached the pane, not two, and no Enter after it');
});

test('the same answer sent twice is refused the second time (#11)', async () => {
  // The lock serialises them; this is what the loser then sees. Without the memo
  // the second request re-reads the SAME dialog — a pane does not repaint
  // instantly, and a fixture pane never does — validates the same fingerprint
  // and types the digit again.
  const { name, out } = mkAnswerable('twice');
  writeAskSidecar(name, COLOR_Q);
  const { body } = await screenDecided(name);
  const send = () => api(`/v1/sessions/${name}/answer`, {
    method: 'POST', body: JSON.stringify({ option: 1, fingerprint: body.prompt.fingerprint }),
  });
  assert.equal(200, (await send()).status);
  const second = await send();
  assert.equal(409, second.status, JSON.stringify(second.body));
  assert.equal(false, second.body.ok);
  await wait(400);
  assert.equal('1', fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '');
});

test('/soft-end and /compact refuse a pane with a dialog on it (#9)', async () => {
  // ⚠ WHAT THE STATE FILE CANNOT SEE. Both routes were guarded only by
  // `st.state === 'attention'`, and `running` is the NORMAL reading while a
  // dialog is up: a plain tool-permission dialog gets no sidecar at all, and a
  // background agent's PreToolUse rewrites the flat file to `running` while the
  // main thread sits on the question. So both pasted their text into a live
  // selector while the send queue, on the same pane in the same second,
  // correctly held a person's message with blockedBy:"modal".
  //
  // The destructive half is the auto-end: /soft-end answered 200
  // {"auto":true}, the phrase sat unsubmitted inside the dialog, and
  // `stepSoftEnd` armed on the same `running` — so at the next stable idle the
  // daemon killed the session with no wrap-up turn and reported success.
  const { name, out } = mkAnswerable('dialogguard');
  writeState(name, 'running');
  await screenDecided(name);

  const soft = await api(`/v1/sessions/${name}/soft-end`, {
    method: 'POST', body: JSON.stringify({ auto: true }),
  });
  assert.equal(409, soft.status, JSON.stringify(soft.body));
  const comp = await api(`/v1/sessions/${name}/compact`, { method: 'POST' });
  assert.equal(409, comp.status, JSON.stringify(comp.body));

  await wait(400);
  assert.equal('', fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '',
    'nothing was typed at the question');
  const row = (await api('/v1/sessions')).body.sessions.find((x) => x.name === name);
  assert.equal(false, row.softEnding, 'and no auto-end is armed for a phrase that never landed');
});

test('screen fuses the hook sidecar: hook labels + descriptions, TUI extras flagged', async () => {
  const name = mkSessionWithPane('fuse', COLOR_PANE);
  writeAskSidecar(name, COLOR_Q);
  const { status, body } = await screenDecided(name);
  assert.equal(status, 200);
  assert.ok(body.prompt, 'a prompt should be detected');
  assert.equal(body.prompt.source, 'hook', 'the sidecar should have been fused in');
  assert.deepEqual(body.prompt.options.slice(0, 3).map((o) => o.label), ['Red', 'Green', 'Blue']);
  assert.equal(body.prompt.options[0].description, 'warm', 'hook descriptions come through');
  assert.ok(body.prompt.options.slice(3).every((o) => o.extra === true), 'Type something / Chat about this flagged');
  assert.match(body.prompt.fingerprint, /^[0-9a-f]{12}$/);
});

test('a multi-part AskUserQuestion is NOT tappable — served as a Screen-tab card', async () => {
  // Three questions in one call. The pane shows question 1; the sidecar carries
  // all three. Fusion detects questionCount>1 and must NOT offer buttons (the
  // digit path over-answers), instead a read-only ask card that /answer refuses
  // so the client routes to the Screen tab.
  const name = mkSessionWithPane('mq', [
    '←  ☐ Fruit  ☐ Color  ☐ Size  ✔ Submit  →', '',
    'Pick a fruit?', '',
    '❯ 1. Apple', '  2. Banana',
    '  3. Type something.', '  4. Chat about this', '',
    'Enter to select · Esc to cancel',
  ].join('\\n'));
  writeAskSidecar(name, [
    { question: 'Pick a fruit?', header: 'Fruit', multiSelect: false,
      options: [{ label: 'Apple' }, { label: 'Banana' }] },
    { question: 'Pick a color?', header: 'Color', multiSelect: false,
      options: [{ label: 'Red' }, { label: 'Green' }] },
    { question: 'Pick a size?', header: 'Size', multiSelect: false,
      options: [{ label: 'Small' }, { label: 'Large' }] },
  ]);
  const { body } = await screenDecided(name);
  assert.equal(body.prompt, null, 'a multi-part question must not be a tappable prompt');
  assert.ok(body.ask, 'it is offered as a read-only ask card');
  assert.equal(body.ask.multiPart, true);

  // A tap reaches /answer and is refused as undetected → client opens Screen tab.
  const ans = await api(`/v1/sessions/${name}/answer`, {
    method: 'POST', body: JSON.stringify({ option: 1, fingerprint: body.ask.fingerprint }),
  });
  assert.equal(ans.status, 409);
  assert.equal(ans.body.reason, 'undetected');
});

test('a sidecar with no readable pane run and attention state yields a degraded card', async () => {
  const name = mkSession('degraded');
  // A pane the detector cannot read as a run (just prose), so fusion has no run.
  sh('tmux', ['send-keys', '-t', `=${name}:`, 'printf "thinking about it...\\n"', 'Enter']);
  writeState(name, 'attention');
  writeAskSidecar(name, COLOR_Q);
  const { body } = await screenDecided(name);
  assert.equal(body.prompt, null, 'no live run to answer directly');
  assert.ok(body.ask, 'the degraded card should be present');
  assert.equal(body.ask.answerable, false);
  assert.equal(body.ask.question, 'Pick a color?');

  // Answering it with no live run is refused distinctly so the client deep-links.
  const ans = await api(`/v1/sessions/${name}/answer`, {
    method: 'POST', body: JSON.stringify({ option: 1, fingerprint: body.ask.fingerprint }),
  });
  assert.equal(ans.status, 409);
  assert.equal(ans.body.reason, 'undetected');
});
