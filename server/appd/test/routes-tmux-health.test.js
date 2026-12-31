'use strict';
// What the daemon says when tmux is ALIVE but not answering.
//
// ⚠ THE TWO ANSWERS THAT LOOKED IDENTICAL. `sessionExists` collapsed any `run()`
// failure — a 10 s timeout, a fork hitting EAGAIN, the tmux server restarting —
// into `found !== name`, i.e. "no such session", so every session-gated route
// 404'd a session that was running and unkilled, DELETE reported 404 without
// killing anything, and GET /screen's 404 made the Android poller set
// `_sessionGone` and eject the viewer with "Session <name> ended" (#14). A
// failure to OBSERVE is not an observation — listSessions had already learned
// that lesson one function over, and its comment says so.
//
// SAFETY: never touches a real session. Every tmux session is named
// `hlth-<pid>-*` on a PRIVATE `-L` socket, runs an inert `cat >/dev/null`, and
// is killed in after(). The tmux the DAEMON sees is a shim that can be told to
// misbehave for one subcommand at a time; the test's own tmux calls go straight
// to the real binary, so the assertions can always see the truth.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION — every file here binds a real socket and `node --test` runs
// the files CONCURRENTLY, so ranges must not overlap. The full table lives in
// routes-typing.test.js; this file's block is the w3 edge-hunt reservation:
//
//   routes-session-names 11700 + pid%25  -> 11700-11724
//   routes-tmux-health   11420 + pid%20  -> 11420-11439   (this file)
//   …plus 11440 + pid%9 -> 11440-11448 for this file's throwaway daemons.
let PORT = 11420 + (process.pid % 20);
let SPARE_PORT = 11440 + (process.pid % 9);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget } = require('./load-budget');
const { stopDaemon } = require('./stop-daemon');
// Every daemon below is handed to it: a file timeout or a kill must not leave
// one running, nor this file's tmux server (see tmux-cleanup.js).
const { endWithThisProcess } = require('./tmux-cleanup');
const PFX = `hlth-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;

let tmp, stateDir, token, daemon, hangFile;
const madeSessions = new Set();

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function mkSession(suffix) {
  const name = `${PFX}-${suffix}`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  madeSessions.add(name);
  return name;
}
function sessionAlive(name) {
  try { sh('tmux', ['has-session', '-t', `=${name}`]); return true; } catch { return false; }
}
function writeState(name) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({
    state: 'idle', sessionId: `sid-${name}`, transcript: null, cwd: tmp, ts: Date.now(),
  }));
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

/** Make the daemon's tmux fail the named subcommands the way a loaded host does. */
function breakTmux(...subs) { fs.writeFileSync(hangFile, subs.join('\n')); }
function fixTmux() { fs.rmSync(hangFile, { force: true }); }

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-health-'));
  stateDir = path.join(tmp, 'state');
  fs.mkdirSync(stateDir);
  fs.mkdirSync(path.join(tmp, 'data'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  hangFile = path.join(tmp, 'break-tmux');

  // The shim. When $HG_TMUX_BREAK lists one of this call's arguments, it fails
  // the way a fork that hit EAGAIN fails: a non-zero exit with tmux's own
  // resource message on stderr — a shape that is NOT "no such session", which is
  // the whole point. Otherwise it execs the real tmux.
  const realTmux = execFileSync('/bin/sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  const shimDir = path.join(tmp, 'shim');
  fs.mkdirSync(shimDir);
  fs.writeFileSync(path.join(shimDir, 'tmux'),
    '#!/bin/sh\n'
    + 'if [ -f "$HG_TMUX_BREAK" ]; then\n'
    + '  for a in "$@"; do\n'
    + '    if grep -qx -- "$a" "$HG_TMUX_BREAK" 2>/dev/null; then\n'
    + '      echo "resource temporarily unavailable" >&2\n'
    + '      exit 1\n'
    + '    fi\n'
    + '  done\n'
    + 'fi\n'
    + `exec ${realTmux} "$@"\n`, { mode: 0o755 });
  // `claude` is shadowed for the same reason as everywhere else: the create
  // route runs the literal `claude; exec "$SHELL" -l`.
  fs.writeFileSync(path.join(shimDir, 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });

  PORT = await freePortInBlock(11420, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${shimDir}:${process.env.PATH}`,
      HG_TMUX_BREAK: hangFile,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      // A scratch Claude folder: with the real one this daemon read the host's
      // transcripts and stalled in disk reads for minutes under load.
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  endWithThisProcess(daemon);
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < budget(300); i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/sessions');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }
});

after(async () => {
  fixTmux();
  await stopDaemon(daemon);
  for (const s of madeSessions) { try { sh('tmux', ['kill-session', '-t', `=${s}`]); } catch { /* gone */ } }
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('a session that is genuinely absent still 404s', async () => {
  // The control. tmux answering "there is no such session" is an OBSERVATION,
  // and nothing below may blur it into an error.
  const r = await api(`/v1/sessions/${PFX}-never/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'hello', keys: ['Enter'] }),
  });
  assert.equal(404, r.status, JSON.stringify(r.body));
  assert.match(r.body.error, /no such session/);
});

test('tmux refusing to answer is 503, not "no such session" (#14)', async () => {
  const name = mkSession('keys');
  writeState(name);
  breakTmux('display-message');
  try {
    const r = await api(`/v1/sessions/${name}/keys`, {
      method: 'POST', body: JSON.stringify({ text: 'hello', keys: ['Enter'] }),
    });
    assert.equal(503, r.status, JSON.stringify(r.body));
    assert.match(r.body.error, /the sessions on the server do not answer right now/i);
  } finally { fixTmux(); }
  assert.equal(true, sessionAlive(name), 'the session was alive the whole time');
});

test('GET /screen does not report a live session as ended (#14)', async () => {
  // ⚠ THE ONE 404 THAT IS IRREVERSIBLE. Both clients hand a failed send back to
  // the composer, but the screen poller reads a 404 as `_sessionGone` and ejects
  // the viewer with "Session <name> ended" — a transient blip in the small-hours
  // backup window threw the reader out of a running session.
  const name = mkSession('screen');
  writeState(name);
  breakTmux('display-message', 'capture-pane');
  try {
    const r = await api(`/v1/sessions/${name}/screen`);
    assert.equal(503, r.status, JSON.stringify(r.body));
  } finally { fixTmux(); }
  assert.equal(true, sessionAlive(name));
  assert.equal(200, (await api(`/v1/sessions/${name}/screen`)).status, 'and it comes back by itself');
});

test('DELETE does not report 404 for a kill it never attempted (#14)', async () => {
  const name = mkSession('del');
  writeState(name);
  breakTmux('kill-session');
  try {
    const r = await api(`/v1/sessions/${name}`, { method: 'DELETE' });
    assert.equal(503, r.status, JSON.stringify(r.body));
  } finally { fixTmux(); }
  assert.equal(true, sessionAlive(name), 'the session is alive, and the answer said so');

  const ok = await api(`/v1/sessions/${name}`, { method: 'DELETE' });
  assert.equal(200, ok.status, JSON.stringify(ok.body));
  assert.equal(false, sessionAlive(name));
});

test('DELETE of an absent session is 404 and still tidies up after it', async () => {
  // ⚠ A KILL THAT SUCCEEDED AND WHOSE CLIENT WENT AWAY used to leave the state
  // file and the restore-registry row behind, because hardEndSession skipped its
  // bookkeeping on ANY error — and the registry row resurrects the session at the
  // next reboot. "Already gone" is the end state this route is asking for.
  const name = `${PFX}-ghost`;
  writeState(name);
  const r = await api(`/v1/sessions/${name}`, { method: 'DELETE' });
  assert.equal(404, r.status, JSON.stringify(r.body));
  assert.equal(false, fs.existsSync(path.join(stateDir, name)),
    'the orphaned state file goes with it');
});

// ------------------------------------------- the daemon's own wiring at startup

test('a gate bound to a different sentinel directory is called out at startup (#28)', async () => {
  // ⚠ A PAUSE BUTTON WIRED TO NOTHING, WITH NO SYMPTOM. HUGINN_APPD_DATA is a
  // documented knob and it moves the daemon's sentinel directory to
  // <dataDir>/headroom, while the bash gate has its own compiled-in
  // /var/lib/huginn-appd/headroom. install-hooks binds the two together now
  // (the appd-libs half of this finding), but a hook installed by an older
  // deploy still points somewhere else: the gate releases every held spawn at
  // waited=0, writes no held row, drops its log into the abandoned directory,
  // and /v1/headroom cheerfully reports the sentinel armed. One line at startup
  // is all this side can do; the repair is a re-run of deploy.sh.
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-gatedir-'));
  // ⚠⚠ EVERY PATH IN THIS TEST IS SCRATCH, AND THAT IS NOT TIDINESS. Both halves
  // used to name the REAL /var/lib/huginn-appd/headroom — the installed gate's
  // compiled-in default — and the second spawn set no HUGINN_APPD_DATA at all,
  // so DATA_DIR fell through to /var/lib/huginn-appd: the live daemon's own
  // store. On this host that meant a test writing into production state; on a
  // hosted runner, where /var/lib is root-owned and node is not root, it meant
  // `EACCES: mkdir '/var/lib/huginn-appd/chats'` at module load, the daemon
  // never reaching "listening on", and THIS TEST — and only this test — failing
  // in GitHub Actions while passing locally. What is under test is whether the
  // daemon NOTICES a gate bound somewhere it does not arm, which is a comparison
  // between two paths; neither of them has to be a real one.
  const gateDir = path.join(scratch, 'installed-gate', 'headroom');
  const settings = path.join(scratch, 'settings.json');
  fs.writeFileSync(settings, JSON.stringify({
    hooks: {
      SubagentStart: [{
        matcher: '*',
        hooks: [{
          type: 'command',
          command: `env HUGINN_HEADROOM_DIR=${gateDir} /opt/huginn-appd/hooks/huginn-headroom-gate`,
          timeout: 1800,
        }],
      }],
    },
  }, null, 2));
  const out = path.join(scratch, 'out.log');

  const spawnWith = async (env) => {
    SPARE_PORT = await freePortInBlock(11440, SPARE_PORT, 9);   // another run of this file may hold the block's pick
    fs.writeFileSync(out, '');
    const fd = fs.openSync(out, 'a');
    const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
      env: {
        ...process.env,
        HUGINN_APPD_PORT: String(SPARE_PORT),
        HUGINN_APPD_BIND: '127.0.0.1',
        HUGINN_APPD_DATA: path.join(scratch, 'data'),
        HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
        HUGINN_APPD_STATE_DIR: path.join(scratch, 'state'),
        HUGINN_APPD_CLAUDE_DIR: path.join(scratch, 'claude'),
        HUGINN_USAGE_CCUSAGE: '0',
        HUGINN_APPD_WORKDIR: scratch,
        HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
        HUGINN_APPD_TELEGRAM_SCRIPT: '',
        HUGINN_CLAUDE_SETTINGS: settings,
        ...env,
      },
      stdio: ['ignore', fd, fd],
    });
    endWithThisProcess(child);
    fs.closeSync(fd);
    for (let i = 0; i < budget(200); i++) {
      if (/listening on/.test(fs.readFileSync(out, 'utf8'))) break;
      await wait(100);
    }
    await ownDaemon(child, () => fs.readFileSync(out, 'utf8'), SPARE_PORT);   // what answered is this daemon, or the error says what it printed
    const text = fs.readFileSync(out, 'utf8');
    child.kill('SIGKILL');
    await wait(200);
    return text;
  };

  // The daemon arms sentinels in <dataDir>/headroom; the installed gate watches
  // `gateDir`. Two different directories, which is the whole finding.
  const moved = await spawnWith({});
  assert.match(moved, /pause button is wired to nothing/,
    `the mismatch must be said out loud. Log: ${moved.slice(0, 600)}`);
  assert.ok(moved.includes(gateDir), `and it names where the gate IS watching. Log: ${moved.slice(0, 600)}`);
  assert.match(moved, /listening on/, 'precondition: this daemon came up');

  // …and when they agree, it says nothing at all.
  const matched = await spawnWith({ HUGINN_HEADROOM_DIR: gateDir });
  assert.doesNotMatch(matched, /pause button is wired to nothing/);
  assert.match(matched, /listening on/, 'precondition: this daemon came up');

  fs.rmSync(scratch, { recursive: true, force: true });
});

// ------------------------------------- who the daemon thinks is still listening

test('a BUSY watch stream keeps stamping its own client (#32/#41/#44)', async () => {
  // ⚠ THE EVIDENCE INVERSION. The SSE stream stamped its client at connect and
  // then only in the KEEPALIVE branch — and a state frame resets the keepalive
  // clock, so a stream whose digest changes at least once every 25 s never
  // reaches it. Three ordinary interactive sessions on normal turn cycles are
  // enough (measured: 51 state frames, 0 keepalives over seven minutes), and
  // after FRESH_STREAM_MS the most-connected client on the host was recorded as
  // GONE: /v1/clients says so and `appOnline` goes false, which is what gates
  // the Telegram fallback and the Round reports when push reached nobody. The
  // clean victim is Compose Desktop, whose only /v1/watch caller is this stream.
  const id = `streamer-${process.pid}`;
  const name = mkSession('watched');
  writeState(name);
  const ac = new AbortController();
  const res = await fetch(`${BASE}/v1/watch?stream=1`, {
    headers: { authorization: `Bearer ${token}`, 'x-huginn-client': id },
    signal: ac.signal,
  });
  assert.equal(200, res.status);
  const reader = res.body.getReader();
  const frames = [];
  (async () => {
    try {
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        frames.push(Buffer.from(value).toString('utf8'));
      }
    } catch { /* aborted */ }
  })();

  const row = async () => (await api('/v1/clients')).body.clients.find((c) => c.id === id);
  const atConnect = (await row()).checkIns;

  // Churn the digest well inside the keepalive window, the way a session going
  // running→idle→running does.
  for (let i = 0; i < 6; i++) {
    fs.writeFileSync(path.join(stateDir, name), JSON.stringify({
      state: i % 2 ? 'running' : 'idle', sessionId: `sid-${name}`, transcript: null, cwd: tmp, ts: Date.now(),
    }));
    await wait(1600);
  }

  const after = await row();
  ac.abort();
  assert.ok(frames.join('').includes('event: state'),
    `precondition: the stream sent state frames. Got: ${frames.join('').slice(0, 300)}`);
  assert.ok(after.checkIns > atConnect,
    `a streaming client must be stamped by its own frames (${atConnect} -> ${after.checkIns})`);
  assert.equal(true, after.fresh, 'and must not read as a client that stopped checking in');
});

// ---------------------------------------- how a client proves this is a daemon

test('every response carries X-Huginn-Appd, the 401 included (contract 2)', async () => {
  // ⚠ WHAT THE HEADER IS FOR. The phone and desktop probe an address before
  // handing it a root-equivalent bearer token, and `probe()` accepted "something
  // answered" — so any HTTP responder on the LAN address the built-in route
  // names was called huginn and auto-switch leaked the token to it (kcore
  // #59/#78). The client side becomes an unauthenticated GET that must answer
  // 401 with the daemon's own error shape; this header is the stronger marker it
  // prefers when it is there, so it has to be on the UNAUTHENTICATED answer too.
  // /v1/ping needs the bearer like everything else, so the UNAUTHENTICATED
  // probe's whole answer is this 401 — which is exactly why the marker has to
  // ride on it.
  const unauth = await fetch(`${BASE}/v1/ping`);
  assert.equal(401, unauth.status);
  assert.match(unauth.headers.get('x-huginn-appd') || '', /^\d+\.\d+\.\d+$/,
    'the refusal is the one response an un-enrolled client can see');
  assert.deepEqual({ error: 'unauthorized' }, await unauth.json());

  const ping = await fetch(`${BASE}/v1/ping`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(200, ping.status);
  assert.equal((await ping.json()).version, ping.headers.get('x-huginn-appd'),
    'and it agrees with the version in the body');

  const authed = await fetch(`${BASE}/v1/sessions`, { headers: { authorization: `Bearer ${token}` } });
  assert.equal(200, authed.status);
  assert.ok(authed.headers.get('x-huginn-appd'));
});

test('a malformed JSON body is a 400, not a 500 quoting the parser (#31)', async () => {
  // ⚠ 35 CALL SITES, ONE CATCH. Every route parsed the body inline, so
  // complete-but-invalid JSON reached the router's catch and came back as a 500
  // carrying the raw V8 message — and that same catch echoed ANY thrown message
  // verbatim, so an fs failure in a save path answered with the absolute host
  // path. Neither shipped client can emit invalid JSON, which is why this sat
  // unnoticed; a hand-rolled script or a client bug is all it takes.
  for (const p of ['/v1/quick-actions', '/v1/headroom/settings']) {
    const r = await api(p, { method: 'PATCH', body: '{"stopPct": 70,}' });
    assert.equal(400, r.status, `${p}: ${JSON.stringify(r.body)}`);
    assert.equal('body must be JSON', r.body.error, p);
    assert.doesNotMatch(r.body.error, /JSON\.parse|position|token/i,
      'and it must not quote the parser at the caller');
  }
  // An EMPTY body is still the empty object every optional-body route expects.
  const empty = await api('/v1/headroom/settings', { method: 'PATCH', body: '' });
  assert.equal(200, empty.status, JSON.stringify(empty.body));
});

test('an unwritable upload store is not reported as "too large" (#42)', async (t) => {
  // ⚠ THREE FAILURES WEARING ONE ANSWER. `stop()` is shared by the size cap, the
  // write stream's error and the request's, and the catch assumed the cap — so a
  // 26-byte note onto a read-only or full store came back as "that file is too
  // large (max 128MB)", which the Android client (which has no local size check,
  // by design) renders verbatim. It names a remedy that cannot work, and the log
  // line said only "aborted after N bytes" — never the errno, which for the
  // mid-stream case is the only surface there is, because `stop()` destroys the
  // request before any response can be written.
  //
  // The condition is a REAL read-only filesystem, because that is the shape of
  // the bug; a host that cannot mount one skips rather than pretending.
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-rostore-'));
  const mount = (args) => {
    try { execFileSync('mount', args, { stdio: 'ignore' }); return true; } catch { return false; }
  };
  // ⚠ ONLY THE UPLOAD STORE IS READ-ONLY. A read-only DATA ROOT is a different
  // (and uninteresting) bug: the daemon mkdirs `chats` at load and exits FATAL
  // before it can answer anything.
  const store = path.join(dir, 'uploads');
  fs.mkdirSync(store, { recursive: true });
  if (!mount(['-t', 'tmpfs', '-o', 'size=1m', 'tmpfs', store])) {
    fs.rmSync(dir, { recursive: true, force: true });
    t.skip('this host cannot mount a tmpfs, so the read-only store cannot be built');
    return;
  }
  try {
    // The FULL form: a bare `-o remount,ro <dir>` is refused here ("mount point
    // not mounted or bad option") because the util looks the device up in mtab,
    // which a mount this process made is not in.
    assert.ok(mount(['-o', 'remount,ro', '-t', 'tmpfs', 'tmpfs', store]),
      'the store must actually be read-only');
    assert.throws(() => fs.writeFileSync(path.join(store, 'probe'), 'x'),
      /EROFS/, 'precondition: writes into the store really do fail');

    SPARE_PORT = await freePortInBlock(11440, SPARE_PORT, 9);   // another run of this file may hold the block's pick
    const fd = fs.openSync(path.join(tmp, 'ro.log'), 'a');
    const saidFrom = fs.fstatSync(fd).size;   // this daemon's lines start here in its log
    const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
      env: {
        ...process.env,
        HUGINN_APPD_PORT: String(SPARE_PORT),
        HUGINN_APPD_BIND: '127.0.0.1',
        HUGINN_APPD_DATA: dir,
        HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
        HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
        HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
        HUGINN_USAGE_CCUSAGE: '0',
        HUGINN_APPD_WORKDIR: tmp,
        HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      },
      stdio: ['ignore', fd, fd],
    });
    endWithThisProcess(child);
    fs.closeSync(fd);
    try {
      const base = `http://127.0.0.1:${SPARE_PORT}`;
      for (let i = 0; i < budget(200); i++) {
        try {
          const ping = await fetch(`${base}/v1/ping`, { headers: { authorization: `Bearer ${token}` } });
          if (ping.status === 200) break;
        } catch { /* not up */ }
        await wait(100);
      }
      await ownDaemon(child, () => fs.readFileSync(path.join(tmp, 'ro.log')).subarray(saidFrom).toString(), SPARE_PORT);   // what answered is this daemon, or the error says what it printed
      const res = await fetch(`${base}/v1/uploads?name=note.txt`, {
        method: 'POST',
        headers: { authorization: `Bearer ${token}`, 'content-type': 'text/plain' },
        body: 'twenty six bytes of note!!',
      });
      const body = await res.json().catch(() => ({}));
      assert.notEqual(413, res.status, `a 26-byte file is not too large: ${JSON.stringify(body)}`);
      assert.ok(res.status === 507 || res.status === 500, `got ${res.status} ${JSON.stringify(body)}`);
      assert.match(body.error || '', /could not save the file/);
      assert.match(body.error || '', /EROFS|EACCES|ENOSPC/, 'the errno travels, so the owner can act on it');
    } finally {
      child.kill('SIGKILL');
      await wait(200);
    }
  } finally {
    try { execFileSync('umount', [store], { stdio: 'ignore' }); } catch { /* never mounted */ }
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('an upload over the cap is still a 413 (#42 control)', async () => {
  // The answer that WAS right stays right: only the size cap says "too large".
  const res = await fetch(`${BASE}/v1/uploads?name=big.bin`, {
    method: 'POST',
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/octet-stream' },
    body: Buffer.alloc(200 * 1024 * 1024),
  }).catch(() => null);
  if (!res) return;                       // the socket was cut mid-stream: also correct
  assert.equal(413, res.status);
  assert.match((await res.json()).error, /too large/);
});

test('a claude that cannot be started says so, not "claude exited -13" (#43)', async (t) => {
  // ⚠ A NEGATIVE NUMBER IS NOT AN EXIT STATUS. Node reports a SPAWN failure as a
  // 'close' with a negative code — -2 for ENOENT, -13 for EACCES, -24 for EMFILE
  // — and emits no 'exit' event at all, so a fix hooked there would miss it. The
  // close handler rendered that as "claude exited -13", which reaches the chat
  // list subtitle, the chat_finished push and its Telegram body; for a ROUND run
  // it becomes the Round's whole verdict, the one surface where that number is
  // all the owner sees. The actionable sentence was one line above it the whole
  // time, in the 'error' handler that records WHY.
  //
  // ⚠ THE DAEMON'S PATH IS EXACTLY ONE DIRECTORY, holding one unexecutable
  // `claude`. Anything wider and execvp walks on to the REAL Claude Code and
  // spends the owner's quota, which is what a first draft of this test did.
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-spawnfail-'));
  const onlyBin = path.join(scratch, 'bin');
  fs.mkdirSync(onlyBin);
  fs.writeFileSync(path.join(onlyBin, 'claude'), '#!/bin/sh\nexit 0\n', { mode: 0o644 });
  // The daemon mints its own TLS pair with `openssl` from ITS path, and that path is the one directory above, so it
  // would die at start. Mint the pair here, with this process's own path, and hand it over.
  const certFile = path.join(scratch, 'cert.pem');
  const keyFile = path.join(scratch, 'key.pem');
  try {
    execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes',
      '-days', '2', '-subj', '/CN=huginn-appd-test', '-keyout', keyFile, '-out', certFile],
    { stdio: ['ignore', 'ignore', 'pipe'], timeout: 30_000 });
  } catch (e) {
    fs.rmSync(scratch, { recursive: true, force: true });
    t.skip(`this host cannot mint a test TLS pair (${String(e.code || e.message).slice(0, 60)})`);
    return;
  }
  SPARE_PORT = await freePortInBlock(11440, SPARE_PORT, 9);   // another run of this file may hold the block's pick
  const fd = fs.openSync(path.join(scratch, 'daemon.log'), 'a');
  const saidFrom = fs.fstatSync(fd).size;   // this daemon's lines start here in its log
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      PATH: onlyBin,
      HOME: scratch,
      HUGINN_APPD_TLS_CERT: certFile,
      HUGINN_APPD_TLS_KEY: keyFile,
      HUGINN_APPD_PORT: String(SPARE_PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: path.join(scratch, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(scratch, 'state'),
      HUGINN_APPD_CLAUDE_DIR: path.join(scratch, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_WORKDIR: scratch,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', fd, fd],
  });
  endWithThisProcess(child);
  fs.closeSync(fd);
  const base = `http://127.0.0.1:${SPARE_PORT}`;
  const call = async (p, init = {}) => {
    const r = await fetch(base + p, {
      ...init,
      headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
    });
    return { status: r.status, body: await r.json().catch(() => null) };
  };
  try {
    let up = false;
    for (let i = 0; i < budget(200); i++) {
      try { if ((await call('/v1/ping')).status === 200) { up = true; break; } } catch { /* not up */ }
      // A daemon that already exited will never answer. Without this, every refused ping is retried by
      // retry-fetch (about 2 s each), so a daemon that dies at once (no openssl on its one-directory
      // PATH) kept this test polling for minutes before it skipped.
      if (child.exitCode !== null || child.signalCode !== null) break;
      await wait(100);
    }
    if (!up) { t.skip('the daemon would not start with a one-directory PATH'); return; }
    await ownDaemon(child, () => fs.readFileSync(path.join(scratch, 'daemon.log')).subarray(saidFrom).toString(), SPARE_PORT);   // what answered is this daemon, or the error says what it printed

    const made = await call('/v1/chats', { method: 'POST', body: JSON.stringify({ mode: 'ask' }) });
    const chatId = made.body.id;
    await call(`/v1/chats/${chatId}/messages`, { method: 'POST', body: JSON.stringify({ text: 'anything' }) });
    let msgs = [];
    const deadline = Date.now() + budget(25_000);
    while (Date.now() < deadline) {
      msgs = (await call(`/v1/chats/${chatId}`)).body.messages || [];
      if (msgs.some((m) => m.type === 'error')) break;
      await wait(200);
    }
    const errors = msgs.filter((m) => m.type === 'error').map((m) => m.text || '');
    assert.ok(errors.length, `the run must record an error: ${JSON.stringify(msgs).slice(0, 300)}`);
    for (const text of errors) {
      assert.doesNotMatch(text, /exited -\d/, `a spawn failure is not an exit status: ${text}`);
      assert.match(text, /could not start claude|never started/, text);
    }
    const row = (await call('/v1/chats')).body.chats.find((c) => c.id === chatId);
    assert.doesNotMatch(row.snippet || '', /exited -\d/, 'and the list row says something usable too');
  } finally {
    child.kill('SIGKILL');
    await wait(200);
    fs.rmSync(scratch, { recursive: true, force: true });
  }
});

test('a restart does not seal a Round chat over its queued messages (#38)', async () => {
  // ⚠ A 202 THAT MEANT NOTHING. A message queued into a Round's run in flight
  // was drained by `settleRun` — and `reconcileInterruptedRound`, the path a
  // huginn-appd RESTART takes (which deploy.sh does routinely), does not go
  // through settleRun. So the chat was sealed and `meta.pending` stayed on disk
  // forever: never delivered, never dropped, no note in the conversation, and
  // POST /messages answers 409 "this run has finished". Round chats are filtered
  // out of /v1/chats and skipped by `deliverOrphanedQueues` and `chatStates`, so
  // no notification path could ever surface it. The drain belongs inside
  // `finishRoundRun`, before its deleted-Round early return.
  //
  // The restart is real: the state is written to disk and a daemon is started
  // against it, which is exactly what the reconcile sees.
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-roundq-'));
  const data = path.join(scratch, 'data');
  const roundId = crypto.randomUUID();
  const chatId = crypto.randomUUID();
  fs.mkdirSync(path.join(data, 'rounds'), { recursive: true });
  fs.mkdirSync(path.join(data, 'chats', chatId), { recursive: true });
  fs.writeFileSync(path.join(data, 'rounds', `${roundId}.json`), JSON.stringify({
    id: roundId, title: 'nightly check', prompt: 'Check things.', mode: 'ask', host: 'local',
    schedule: { kind: 'weekly', days: [0], at: '19:00', tz: 'America/Los_Angeles' },
    notifyWhen: 'never', runs: [], currentChatId: chatId, createdAt: 1,
  }, null, 2));
  const ts = Math.floor(Date.now() / 1000);
  fs.writeFileSync(path.join(data, 'chats', chatId, 'meta.json'), JSON.stringify({
    id: chatId, mode: 'ask', host: 'local', createdAt: ts, updatedAt: ts,
    roundId, roundStartedAt: ts, runStartedAt: ts, running: true,
    pending: [{ text: 'while you are in there, check the disk too', ts }],
  }, null, 2));
  fs.writeFileSync(path.join(data, 'chats', chatId, 'messages.jsonl'),
    `${JSON.stringify({ type: 'user', text: 'Check things.', ts })}\n`);

  SPARE_PORT = await freePortInBlock(11440, SPARE_PORT, 9);   // another run of this file may hold the block's pick
  const fd = fs.openSync(path.join(scratch, 'daemon.log'), 'a');
  const saidFrom = fs.fstatSync(fd).size;   // this daemon's lines start here in its log
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(SPARE_PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: data,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(scratch, 'state'),
      HUGINN_APPD_CLAUDE_DIR: path.join(scratch, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_WORKDIR: scratch,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', fd, fd],
  });
  endWithThisProcess(child);
  fs.closeSync(fd);
  try {
    for (let i = 0; i < budget(200); i++) {
      try {
        const r = await fetch(`http://127.0.0.1:${SPARE_PORT}/v1/ping`, {
          headers: { authorization: `Bearer ${token}` },
        });
        if (r.status === 200) break;
      } catch { /* not up */ }
      await wait(100);
    }
    await ownDaemon(child, () => fs.readFileSync(path.join(scratch, 'daemon.log')).subarray(saidFrom).toString(), SPARE_PORT);   // what answered is this daemon, or the error says what it printed
    // Give the startup reconcile a moment to land on disk.
    let meta = null;
    const deadline = Date.now() + budget(15_000);
    while (Date.now() < deadline) {
      meta = JSON.parse(fs.readFileSync(path.join(data, 'chats', chatId, 'meta.json'), 'utf8'));
      if (meta.sealed) break;
      await wait(200);
    }
    assert.equal(true, meta.sealed, 'precondition: the interrupted round run was sealed');
    assert.deepEqual([], meta.pending || [],
      'the queue must not be sealed in with the run that will never read it');
    const msgs = fs.readFileSync(path.join(data, 'chats', chatId, 'messages.jsonl'), 'utf8')
      .split('\n').filter(Boolean).map((l) => JSON.parse(l));
    assert.ok(msgs.some((m) => m.type === 'system' && /was not delivered/.test(m.text || '')
      && /check the disk too/.test(m.text || '')),
    `the conversation has to SAY so: ${JSON.stringify(msgs).slice(0, 400)}`);
  } finally {
    child.kill('SIGKILL');
    await wait(200);
    fs.rmSync(scratch, { recursive: true, force: true });
  }
});
