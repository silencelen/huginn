'use strict';
// E7 hostile check (untracked), attack 5: a fresh, never-prompted session whose
// transcript now reads idle from byte 0, with a DRAFT in its composer. The
// restart route (restartHold, which the restart sweep shares) and an automated
// send must both be held by the draft, never restart or type over it.
//
// SAFETY: the harness of routes-queue-local-only.test.js: panes run
// test/fixtures/fake-claude.js on a PRIVATE tmux server named for this pid, a
// shadowed `claude`, scratch state/data/Claude folder, and a pressure file held
// outside the lull so nothing ever cycles.
require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 16900 + (process.pid % 10);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const PFX = `ce7-${process.pid}`;
const TMUX_SOCK = `huginn-ce7-${process.pid}`;
const FAKE = path.join(__dirname, 'fixtures', 'fake-claude.js');
const typing = require('../lib/typing');

let daemon; let tmp; let stateDir; let dataDir; let token; let env;
const madeSessions = new Set();
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', env });
const capture = (name) => tmux(['capture-pane', '-p', '-t', `=${name}:`, '-S', '-400']);
const composerOf = (name) => typing.composerText(tmux(['capture-pane', '-p', '-t', `=${name}:`]).replace(/\n$/, '').split('\n'));

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

async function startPane(suffix, typed = '') {
  const name = `${PFX}-${suffix}`;
  madeSessions.add(name);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${name}.submitted`)} HG_FAKE_CLAUDE_TYPED='${typed}' `
    + `HG_FAKE_CLAUDE_BOOT_MS=400 HG_FAKE_CLAUDE_BANNER_MS=200 ${process.execPath} ${FAKE}`]);
  for (let i = 0; i < 60; i++) {
    if (composerOf(name) !== null) break;
    await wait(100);
  }
  return name;
}

async function writeState(name, transcript) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({
    state: 'idle', sessionId: crypto.randomUUID(), transcript, cwd: tmp, ts: Date.now(),
  }));
  await wait(50);
}

/** A never-prompted file: the `--name` title records, and with `rename` a /rename (2.1.322 shape). */
function freshTranscript(name, { rename = true } = {}) {
  const sid = crypto.randomUUID();
  const recs = [
    { type: 'custom-title', customTitle: 'worker', sessionId: sid },
    { type: 'agent-name', agentName: 'worker', sessionId: sid },
    ...(rename ? [
      { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid,
        content: '<command-name>/rename</command-name>\n            <command-message>rename</command-message>\n            <command-args>worker</command-args>' },
      { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid,
        content: '<local-command-stdout>Session renamed to: worker</local-command-stdout>', commandRun: { command: 'rename', args: 'worker' } },
      { type: 'user', isMeta: true, promptId: 'p1', sessionId: sid,
        message: { role: 'user', content: '<system-reminder>\nThe user named this session "worker".\n</system-reminder>' } },
    ] : []),
  ];
  const file = path.join(tmp, `${name}.jsonl`);
  fs.writeFileSync(file, `${recs.map((r) => JSON.stringify(r)).join('\n')}\n`);
  return file;
}

function seedProject(memberTmux) {
  const id = crypto.randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const slug = `ce7${madeSessions.size}`;
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify({
    id, name: 'E7 check', slug, kind: 'infra', status: 'active', brief: 'seeded', cwd: tmp,
    lead: { role: 'lead', name: `${slug}-lead`, claudeName: `${slug}/lead`, sessionId: null, spawnedAt: now, endedAt: null },
    members: [{ role: 'worker', name: memberTmux, claudeName: `${slug}/worker`, sessionId: null, cwd: tmp, model: null,
      effort: null, mode: null, firstPrompt: null, spawnedAt: now, endedAt: null }],
    manifest: { tag: 'seeded', rev: 1, receivedAt: now, type: 'cluster', scope: '', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  }));
  return id;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-ce7-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  const binDir = path.join(tmp, 'bin');
  for (const d of [stateDir, dataDir, binDir, path.join(tmp, 'claude')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'pressure'),
    'some avg10=37.10 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n');
  fs.writeFileSync(path.join(binDir, 'claude'), '#!/bin/sh\n'
    + 'case "$1" in --version) echo "2.1.322 (Claude Code)"; exit 0;; esac\n'
    + `exec ${process.execPath} ${FAKE} "$@"\n`, { mode: 0o755 });
  PORT = await freePortInBlock(16900, PORT, 10);   // another run of this file may hold the block's pick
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
    HUGINN_APPD_STARTUP_GRACE_MS: '0',
  };
  tmux(['start-server', ';', 'set-option', '-g', 'exit-empty', 'off']);
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env, stdio: ['ignore', logFd, logFd] });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/projects')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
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
  for (const name of madeSessions) { try { tmux(['kill-session', '-t', `=${name}`]); } catch { /* gone */ } }
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

for (const rename of [true, false]) {
  const what = rename ? 'a /rename-only' : 'a title-only (--name, nothing else)';
  test(`A5 restart route: ${what} never-prompted session with a draft is held (as at eb2b894e), never restarted`, async () => {
    const name = await startPane(rename ? 'rdraft' : 'tdraft', 'half a thought');
    assert.equal(composerOf(name), 'half a thought', 'precondition: the draft is in the box');
    await writeState(name, freshTranscript(name, { rename }));
    const r = await api(`/v1/sessions/${name}/restart`, { method: 'POST', body: '{}' });
    assert.equal(r.status, 202, JSON.stringify(r.body));
    // The restart hold answers as at eb2b894e (a never-prompted session holds as running, which
    // outranks the draft): nothing is restarted that was not restarted before.
    assert.equal(r.body.blockedBy, 'running', JSON.stringify(r.body));
    await wait(1500);
    assert.equal(composerOf(name), 'half a thought', 'the draft is untouched');
  });

  test(`A5 control: ${what} never-prompted session with an empty box is held as running by the restart hold, as at eb2b894e`, async () => {
    const name = await startPane(rename ? 'rbare' : 'tbare');
    await writeState(name, freshTranscript(name, { rename }));
    const r = await api(`/v1/sessions/${name}/restart`, { method: 'POST', body: '{}' });
    assert.equal(r.status, 202, JSON.stringify(r.body));
    assert.equal(r.body.blockedBy, 'running', JSON.stringify(r.body));
  });
}

const relay = (id, text) => api(`/v1/projects/${id}/message`, {
  method: 'POST', body: JSON.stringify({ from: 'lead', to: 'worker', text }),
});

test('A5 send side: a draft typed through the live view holds an automated send to a /rename-only session', async () => {
  const name = await startPane('send');
  await writeState(name, freshTranscript(name));
  const typed = await api(`/v1/sessions/${name}/keys`, { method: 'POST', body: JSON.stringify({ text: 'half a thought' }) });
  assert.equal(typed.body && typed.body.delivered, true, JSON.stringify(typed.body));
  for (let i = 0; i < 30 && composerOf(name) !== 'half a thought'; i++) await wait(100);
  assert.equal(composerOf(name), 'half a thought', 'precondition: the live-view draft is in the box');
  const r = await relay(seedProject(name), 'MARKER-E7-DRAFT');
  assert.equal(r.status, 202, JSON.stringify(r.body));
  assert.notEqual(r.body.delivered, true, JSON.stringify(r.body));
  assert.equal(r.body.blockedBy, 'draft', JSON.stringify(r.body));
  await wait(1500);
  assert.ok(!capture(name).includes('MARKER-E7-DRAFT'), 'nothing typed into the draft');
});

test('A5 note: a draft typed at the terminal (no live-view keys) does not hold an automated send, fresh or after a turn alike', async () => {
  // 3.5.1's rule (typing.draftHold): a capture alone is not a draft. On
  // eb2b894e a fresh session was held by 'turn' instead; now it reads as a
  // session after a finished turn always has. Recorded, not asserted red.
  const out = {};
  for (const fresh of [true, false]) {
    const name = await startPane(fresh ? 'tfresh' : 'tpost', 'half a thought');
    let file = freshTranscript(name);
    if (!fresh) {
      const turn = [{ type: 'user', message: { role: 'user', content: 'hello' } },
        { type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' } },
        { type: 'system', subtype: 'turn_duration', durationMs: 5 }];
      file = path.join(tmp, `${name}.jsonl`);
      fs.writeFileSync(file, `${turn.map((x) => JSON.stringify(x)).join('\n')}\n`);
    }
    await writeState(name, file);
    const r = await relay(seedProject(name), `MARKER-E7-${fresh ? 'FRESH' : 'POST'}`);
    out[fresh ? 'fresh' : 'postTurn'] = { delivered: r.body && r.body.delivered, blockedBy: r.body && r.body.blockedBy };
  }
  assert.deepEqual(out.fresh, out.postTurn, JSON.stringify(out));
});
