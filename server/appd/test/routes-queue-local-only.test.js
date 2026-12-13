'use strict';
// A session whose transcript holds ONLY local commands (a /rename before any
// prompt) is between turns: an automated send goes out at once, and the restart
// hold does not read it as running.
//
// For a `/rename` typed before the first prompt, Claude Code 2.1.322 writes the
// title records, two system/local_command records and a meta note, and nothing
// conversational. The turn gate (lib/typing boundaryFromTail) could only say
// `unknown`; transcriptBoundary widened to the whole file and still got
// `unknown`; checkGates read that as mid-turn, so every automated send waited
// out the lane's ten minutes and dropped, and restartHold (which the restart
// sweep and the restart route share) said `running`. The reader now tells the
// rule when its window starts at byte 0.
//
// SAFETY: never touches a real session and never starts a real `claude`. The
// panes run test/fixtures/fake-claude.js, and the daemon's PATH (and the private
// tmux server's) finds a stand-in `claude` running the same fixture should a
// cycle ever start. The cpu.pressure file the daemon reads is a scratch file
// held outside the lull, so a restart asked for here is held and never cycles.
// Every tmux session lives on a PRIVATE `-L` server named for this pid, killed
// in after(); state files, data and the Claude folder are scratch.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION: 15270 + pid%10 -> 15270-15279 (test/port-blocks.test.js keeps the blocks apart).
let PORT = 15270 + (process.pid % 10);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const PFX = `qlo-${process.pid}`;
const TMUX_SOCK = `huginn-qlo-${process.pid}`;

const BOOT_MS = 400;
const BANNER_MS = 200;
const FAKE = path.join(__dirname, 'fixtures', 'fake-claude.js');
const typing = require('../lib/typing');

let tmp, stateDir, dataDir, token, daemon, daemonLog, env;
const madeSessions = new Set();

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', env });
const capture = (name, from = null) => {
  try { return tmux(['capture-pane', '-p', ...(from ? ['-S', from] : []), '-t', `=${name}:`]); } catch { return ''; }
};
const inPane = (name, marker) => capture(name, '-400').includes(marker);
const composerOf = (name) => typing.composerText(capture(name).replace(/\n$/, '').split('\n'));

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

async function until(fn, ms, what) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    if (fn()) return true;
    await wait(150);
  }
  throw new Error(`timed out waiting for ${what}`);
}

/** Start a stand-in `claude` and wait until its composer is painted. */
async function startPane(suffix) {
  const name = `${PFX}-${suffix}`;
  madeSessions.add(name);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${name}.submitted`)} `
    + `HG_FAKE_CLAUDE_BOOT_MS=${BOOT_MS} HG_FAKE_CLAUDE_BANNER_MS=${BANNER_MS} `
    + `${process.execPath} ${FAKE}`]);
  for (let i = 0; i < 60; i++) {
    if (composerOf(name) !== null) break;
    await wait(100);
  }
  return name;
}

/**
 * What the title hook leaves for such a session: SessionStart's `idle`, stamped
 * after the session was born (an older stamp is another incarnation's and is not
 * read) and before anything is queued, so it releases nothing by itself
 * (stateVerdict) and the transcript is the one that answers.
 */
async function writeState(name, transcript) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({
    state: 'idle', sessionId: crypto.randomUUID(), transcript, cwd: tmp, ts: Date.now(),
  }));
  await wait(50);
}

/**
 * A transcript holding only a /rename, in the order 2.1.322 writes it (the records
 * of names-replay-rename-boundary.test.js, less one bookkeeping line, no turn before).
 * `head`/`tail` put one large attachment record before or after them, in bytes.
 */
function renameOnlyTranscript(name, { head = 0, tail = 0 } = {}) {
  const sid = crypto.randomUUID();
  const big = (n) => ({ type: 'attachment', sessionId: sid, attachment: { type: 'file', content: 'x'.repeat(n) } });
  const recs = [
    ...(head ? [big(head)] : []),
    { type: 'custom-title', customTitle: 'worker', sessionId: sid },
    { type: 'agent-name', agentName: 'worker', sessionId: sid },
    { type: 'mode', mode: 'normal', sessionId: sid },
    { type: 'permission-mode', permissionMode: 'default', sessionId: sid },
    { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid,
      content: '<command-name>/rename</command-name>\n            <command-message>rename</command-message>\n            <command-args>worker</command-args>' },
    { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid,
      content: '<local-command-stdout>Session renamed to: worker</local-command-stdout>', commandRun: { command: 'rename', args: 'worker' } },
    { type: 'user', isMeta: true, promptId: 'p1', sessionId: sid,
      message: { role: 'user', content: '<system-reminder>\nThe user named this session "worker". This may indicate the session\'s focus or intent.\n</system-reminder>' } },
    ...(tail ? [big(tail)] : []),
  ];
  const file = path.join(tmp, `${name}.jsonl`);
  fs.writeFileSync(file, `${recs.map((r) => JSON.stringify(r)).join('\n')}\n`);
  return file;
}

/** A project record written straight into the store; `POST /message` needs only the recipient running. */
function seedProject(memberTmux) {
  const id = crypto.randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const slug = `qlo${madeSessions.size}`;
  const project = {
    id, name: 'Local Only', slug, kind: 'infra', status: 'active',
    brief: 'a seeded record; nothing here is spawned', cwd: tmp,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: null, spawnedAt: now, endedAt: null },
    members: [{
      role: 'worker', name: memberTmux, claudeName: `${slug}/worker`, sessionId: null, cwd: tmp, model: null,
      effort: null, mode: null, firstPrompt: null, spawnedAt: now, endedAt: null,
    }],
    manifest: { tag: 'seeded', rev: 1, receivedAt: now, type: 'cluster', scope: '', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  };
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify(project));
  return id;
}

/** One automated line, into the member's queue, through every gate. */
const relay = (id, text) => api(`/v1/projects/${id}/message`, {
  method: 'POST', body: JSON.stringify({ from: 'lead', to: 'worker', text }),
});

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qlo-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  const binDir = path.join(tmp, 'bin');
  for (const d of [stateDir, dataDir, binDir, path.join(tmp, 'claude')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  // Outside the lull for the whole file: what holds a restart once the turn gate
  // reads idle is the load, so it never cycles.
  fs.writeFileSync(path.join(tmp, 'pressure'),
    'some avg10=37.10 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n');
  // `claude` IS SHADOWED, for the daemon and for the tmux server it shares.
  fs.writeFileSync(path.join(binDir, 'claude'),
    '#!/bin/sh\n'
    + 'case "$1" in --version) echo "2.1.322 (Claude Code)"; exit 0;; esac\n'
    + `exec ${process.execPath} ${FAKE} "$@"\n`, { mode: 0o755 });

  PORT = await freePortInBlock(15270, PORT, 10);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  env = {
    ...process.env,
    PATH: `${binDir}:${process.env.PATH}`,
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: dataDir,
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: stateDir,
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PRESSURE_FILE: path.join(tmp, 'pressure'),
    HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
    // The panes are made outside the daemon and are up before any send.
    HUGINN_APPD_STARTUP_GRACE_MS: '0',
  };
  tmux(['start-server', ';', 'set-option', '-g', 'exit-empty', 'off']);

  daemonLog = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(daemonLog, 'a');
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(daemonLog).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/projects');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }
});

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
    try { tmux(['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
  }
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('an automated send to a session that has only run /rename goes out at once', async () => {
  const name = await startPane('rename');
  await writeState(name, renameOnlyTranscript(name));
  const id = seedProject(name);
  const r = await relay(id, 'MARKER-RENAME-ONLY');
  assert.equal(r.status, 202, JSON.stringify(r.body));
  assert.equal(r.body.blockedBy, null, `held as mid-turn: ${JSON.stringify(r.body)}`);
  assert.equal(r.body.delivered, true, JSON.stringify(r.body));
  await until(() => inPane(name, 'MARKER-RENAME-ONLY'), 10_000, 'the message to reach the pane');
});

test('the restart hold keeps answering as at eb2b894e for that session: running, so nothing is restarted that was not before', async () => {
  // restartHold is what the restart sweep asks of every candidate; the route
  // answers its word. A session that never ran a turn is idle for a SEND only:
  // whether `claude --resume` reopens a file with no message in it is unproven.
  const name = await startPane('restart');
  await writeState(name, renameOnlyTranscript(name));
  const r = await api(`/v1/sessions/${name}/restart`, { method: 'POST', body: '{}' });
  assert.equal(r.status, 202, JSON.stringify(r.body));
  assert.equal(r.body.blockedBy, 'running', JSON.stringify(r.body));
});

test('past the first 64 KB window (a large record after the /rename) the reader widens to byte 0 and the send goes out', async () => {
  const name = await startPane('wide');
  await writeState(name, renameOnlyTranscript(name, { tail: 100 * 1024 }));
  const id = seedProject(name);
  const r = await relay(id, 'MARKER-WIDENED');
  assert.equal(r.body.blockedBy, null, `held as mid-turn: ${JSON.stringify(r.body)}`);
  assert.equal(r.body.delivered, true, JSON.stringify(r.body));
  await until(() => inPane(name, 'MARKER-WIDENED'), 10_000, 'the message to reach the pane');
});

test('guard: once the first send is in, the next waits for the turn it started (one boundary, one message)', async () => {
  const name = await startPane('two');
  const file = renameOnlyTranscript(name);
  await writeState(name, file);
  const id = seedProject(name);
  const first = await relay(id, 'MARKER-FIRST');
  assert.equal(first.body.delivered, true, JSON.stringify(first.body));
  // Claude Code writes the delivered prompt: a turn has started on it.
  fs.appendFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: 'MARKER-FIRST' }, promptId: 'p2' })}\n`);
  const second = await relay(id, 'MARKER-SECOND');
  assert.equal(second.body.delivered, false, JSON.stringify(second.body));
  assert.equal(second.body.blockedBy, 'turn');
  // Past the delivery-show wait (typing.DELIVERY_SHOW_MAX_MS): the turn holds it, not that wait.
  await wait(typing.DELIVERY_SHOW_MAX_MS + 1_500);
  assert.equal(inPane(name, 'MARKER-SECOND'), false, 'never pasted into the turn the first one started');
  fs.appendFileSync(file, `${JSON.stringify({ type: 'system', subtype: 'turn_duration', durationMs: 900 })}\n`);
  await until(() => inPane(name, 'MARKER-SECOND'), 10_000, 'the end of that turn to release it');
});

test('guard: the same records behind a head too big to widen past (over the 4 MB cap) still hold the send', async () => {
  // The window never reaches byte 0, so the absence proves nothing: held on the
  // turn, as before (the ten-minute drop is not waited for here).
  const name = await startPane('capped');
  await writeState(name, renameOnlyTranscript(name, { head: Math.round(4.2 * 1024 * 1024) }));
  const id = seedProject(name);
  const r = await relay(id, 'MARKER-CAPPED');
  assert.equal(r.status, 202, JSON.stringify(r.body));
  assert.equal(r.body.delivered, false, JSON.stringify(r.body));
  assert.equal(r.body.blockedBy, 'turn');
  await wait(1_500);
  assert.equal(inPane(name, 'MARKER-CAPPED'), false, 'nothing was typed');
  // Stop the 4 MB reads now: the session goes, and its entry with it.
  try { tmux(['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
});
