'use strict';
// D13 fix b, daemon level: every launch path gives a session the address its
// card and its relaunches name, and no name reaches a shell as syntax.
//   - the create route and the revive launch a project member as
//     `<slug>/<role>` (launchHit), like the restore and the relaunch;
//   - an adopted member holding only the `<slug>/<role>` label (no name was
//     registered: claudeNameNative false) launches with its TMUX name, since
//     the label may be a dropped holder's live address;
//   - hand-made tmux names the registry restores (spaces, non-ASCII, `+`, `@`,
//     a quote, a leading dash, `$(…)`) and an adopted member's registered name
//     (through the project launch command and the plain resume) arrive as
//     claude's argv exactly, and nothing in them runs.
//
// SAFETY: no real `claude`: the stand-in on the daemon's PATH records its argv
// and the pane it runs in, then holds the pane open. HOME, the Claude config,
// state, data and projects directories are scratch; tmux is a PRIVATE `-L`
// socket that does not exist until the daemon starts it (the state a reboot
// leaves) and dies in after().

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION: 13360 + pid%20 -> 13360-13379 (free in port-blocks).
let PORT = 13360 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget } = require('./load-budget');
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const PROJECT_ID = crypto.randomUUID();

let tmp, dataDir, claudeDir, token, daemon;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim();

// Registry rows a reboot brings back, by tmux name -> the name claude must get.
const UX = 'its $(touch canary-ux) "ux"';
const IX = '-ix; touch canary-ix';
// null: the quoting rule (D13 fix c) holds the name out, the launch goes without --name.
const RESTORED = {
  'my notes': 'my notes',
  'café+@x': 'café+@x',
  '-dash': '-dash',
  '$(touch canary-r) "r"': '$(touch canary-r) "r"',
  // (no backslash here: tmux doubles one in its format output, so argvOf could not find the pane)
  "q'; touch canary-q; 'q": null,
  'nl-lead': 'nl/lead',
  'nl-doc': 'nl-doc', // adopted, label only, re-roled: the project launch command
  'nl-ux': UX, // adopted, a registered name full of shell: the project launch command
  'nl-ix': IX, // adopted, a registered name with a leading dash, never launched by appd: the plain resume
};

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

/** claude's argv in the session called `name`, read through the pane it recorded. */
function argvOf(name) {
  let panes;
  try { panes = tmux(['list-panes', '-a', '-F', '#{pane_id}\t#{session_name}']); } catch { return null; }
  const pane = panes.split('\n').map((l) => l.split('\t')).find(([, s]) => s === name);
  if (!pane) return null;
  for (const f of fs.readdirSync(path.join(tmp, 'argv'))) {
    const rec = JSON.parse(fs.readFileSync(path.join(tmp, 'argv', f), 'utf8'));
    if (rec.pane === pane[0]) return rec.argv;
  }
  return null;
}
async function argvSoon(name, ms = 20_000) {
  const by = Date.now() + budget(ms);
  for (;;) {
    const a = argvOf(name);
    if (a || Date.now() > by) return a;
    await wait(150);
  }
}
const want = (n) => (n.startsWith('-') ? [`--name=${n}`] : ['--name', n]);
const nameWords = (argv) => argv.filter((a) => a === '--name' || a.startsWith('--name=') || a === '-n');
const canaries = () => fs.readdirSync(tmp).filter((f) => f.startsWith('canary'));

function seed() {
  const now = Math.floor(Date.now() / 1000);
  const member = (role, extra) => ({
    role, name: `nl-${role}`, claudeName: `nl/${role}`, sessionId: null, cwd: tmp, model: null, effort: null, mode: null,
    firstPrompt: `the ${role} part`, spawnedAt: now - 500, endedAt: null, ...extra,
  });
  const project = {
    id: PROJECT_ID, name: 'Names', slug: 'nl', kind: 'software', status: 'active', brief: 'names', cwd: tmp,
    lead: { role: 'lead', name: 'nl-lead', claudeName: 'nl/lead', sessionId: null, spawnedAt: now - 600, endedAt: null },
    members: [
      member('api'), // spawned, not running: the create route makes it
      member('qa'), // spawned, archived: the revive brings it back
      member('ops', { claudeNameNative: false, firstPrompt: null }), // adopted, label only: the create route
      member('doc', { claudeNameNative: false }), // adopted, label only, re-roled: restored
      member('ux', { claudeName: UX, claudeNameNative: true }), // adopted, re-roled: restored
      member('ix', { claudeName: IX, claudeNameNative: true, firstPrompt: null }), // adopted: restored
    ],
    manifest: { tag: 'a1b2c3d4e5', rev: 1, receivedAt: now - 550, type: 'software', scope: 'names', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now - 600, updatedAt: now - 500, rev: 3,
  };
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'projects', `${PROJECT_ID}.json`), JSON.stringify(project, null, 2));
  const sessions = {};
  let at = now - 900;
  for (const name of Object.keys(RESTORED)) sessions[name] = { name, createdAt: at++, claudeSessionId: null, cwd: tmp, updatedAt: now - 60 };
  fs.writeFileSync(path.join(dataDir, 'active-sessions.json'), JSON.stringify({ version: 1, sessions }, null, 2));
}

function archiveRecord(tmuxName) {
  const id = crypto.randomUUID();
  const dir = path.join(dataDir, 'archive', id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify({
    id, claudeSessionId: id, tmuxName, title: null, cwd: tmp, model: null, effort: null, permissionMode: null, gitBranch: null,
    resumeCommand: null, archivedAt: Math.floor(Date.now() / 1000) - 60, endedAt: Math.floor(Date.now() / 1000) - 59,
    lastMessage: null, transcriptPath: null, transcriptBytes: 0, transcriptTruncated: false, note: null,
  }));
  return id;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'huginn-nl-'));
  dataDir = path.join(tmp, 'data');
  claudeDir = path.join(tmp, 'claude');
  for (const d of [dataDir, claudeDir, path.join(tmp, 'state'), path.join(tmp, 'home'), path.join(tmp, 'argv'), path.join(tmp, 'bin')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  seed();
  fs.writeFileSync(path.join(tmp, 'bin', 'claude'), `#!${process.execPath}\n`
    + "if (process.argv[2] === '--version') { console.log('2.1.322 (Claude Code)'); process.exit(0); }\n"
    + `require('fs').writeFileSync(${JSON.stringify(path.join(tmp, 'argv'))} + '/' + process.pid + '.json', JSON.stringify({ pane: process.env.TMUX_PANE, argv: process.argv.slice(2) }));\n`
    + 'process.stdin.resume();\n', { mode: 0o755 });
  fs.writeFileSync(path.join(tmp, 'bin', 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: '2.1.322' }));
  // The restore waits for the host's free memory (a floor of a fifth of it) and spaces its sessions: on a loaded host
  // that held "-dash" past every bound, and the 55 s absence rule then wrote the project members off before the
  // create/revive tests ran. This file is about names, so the memory it sees is plenty and the spacing is short.
  fs.writeFileSync(path.join(tmp, 'meminfo'), 'MemTotal:       50331648 kB\nMemAvailable:   40265318 kB\n');
  PORT = await freePortInBlock(13360, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const env = {
    ...process.env,
    HUGINN_APPD_MEMINFO: path.join(tmp, 'meminfo'),
    HUGINN_APPD_RESTORE_SETTLE_MS: '100',
    HUGINN_APPD_RESTORE_GAP_MS: '50',
    PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
    HOME: path.join(tmp, 'home'),
    SHELL: '/bin/sh',
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: claudeDir,
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: dataDir,
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects'),
    HUGINN_APPD_TELEGRAM_SCRIPT: '/bin/true',
    HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
  };
  delete env.TMUX; delete env.TMUX_PANE;
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [DAEMON], { env, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/sessions');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd (ss -ltnp | grep ${PORT})`);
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
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('the reboot restore: hand-made names and project members get exactly their address, and nothing in a name runs', async () => {
  for (const [name, address] of Object.entries(RESTORED)) {
    const argv = await argvSoon(name, 60_000);
    assert.ok(argv, `${JSON.stringify(name)} was never restored\n${fs.readFileSync(path.join(tmp, 'daemon.log'), 'utf8').slice(-1500)}`);
    if (address === null) { assert.equal(nameWords(argv).length, 0, `${JSON.stringify(name)}: ${JSON.stringify(argv)}`); continue; }
    assert.equal(nameWords(argv).length, 1, `${JSON.stringify(name)}: ${JSON.stringify(argv)}`);
    const at = argv.findIndex((a) => a === '--name' || a.startsWith('--name='));
    assert.deepStrictEqual(argv.slice(at, at + want(address).length), want(address), `${JSON.stringify(name)}: ${JSON.stringify(argv)}`);
  }
  assert.deepStrictEqual(canaries(), [], 'a name ran as a command');
});

test('the create route launches a project member as <slug>/<role>, and an adopted label-only member as its tmux name', async () => {
  const a = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name: 'nl-api', cwd: tmp }) });
  assert.equal(a.status, 201, JSON.stringify(a.body));
  assert.deepStrictEqual(await argvSoon('nl-api'), ['--name', 'nl/api'], 'a recreated member keeps its address');
  const o = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name: 'nl-ops', cwd: tmp }) });
  assert.equal(o.status, 201, JSON.stringify(o.body));
  assert.deepStrictEqual(await argvSoon('nl-ops'), ['--name', 'nl-ops'], 'never the label a dropped holder may still answer to');
  const p = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name: 'nl-plain', cwd: tmp }) });
  assert.equal(p.status, 201, JSON.stringify(p.body));
  assert.deepStrictEqual(await argvSoon('nl-plain'), ['--name', 'nl-plain']);
});

test('the revive brings a project member back as <slug>/<role>, and a hand-made name back exactly, running nothing', async () => {
  const qa = await api(`/v1/archive/${archiveRecord('nl-qa')}/revive`, { method: 'POST', body: '{}' });
  assert.equal(qa.status, 201, JSON.stringify(qa.body));
  assert.equal(qa.body.name, 'nl-qa');
  assert.deepStrictEqual(await argvSoon('nl-qa'), ['--name', 'nl/qa'], 'the address its card and relaunches name');
  const odd = '$(touch canary-v) "v"';
  const v = await api(`/v1/archive/${archiveRecord(odd)}/revive`, { method: 'POST', body: '{}' });
  assert.equal(v.status, 201, JSON.stringify(v.body));
  assert.equal(v.body.name, odd);
  assert.deepStrictEqual(await argvSoon(odd), ['--name', odd]);
  assert.deepStrictEqual(canaries(), [], 'a name ran as a command');
});
