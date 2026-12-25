'use strict';
// A message to a Claude Code that has just been started, in a terminal that still shows by itself what is typed
// (paste-echo.test.js), against a real daemon, tmux, terminal and `stty`.
//
// SAFETY: never touches a real session and never starts a real `claude`. The stand-in is fixtures/echo-claude.js, run
// under the name `claude`, in sessions named `echo-<pid>-*` on a PRIVATE `-L` socket.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const typing = require('../lib/typing');

let PORT = 29680 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const PFX = `echo-${process.pid}`;
const TMUX_SOCK = `huginn-echo-${process.pid}`;
const TEXT = 'the first thing I typed';

let tmp, token, daemon;
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const paneOf = (name) => sh(['capture-pane', '-p', '-t', `=${name}:`]);
const until = async (what, is, ms = 20_000) => {
  for (const by = Date.now() + ms; !(await is());) {
    if (Date.now() > by) throw new Error(`never: ${what}`);
    await wait(20);
  }
};

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-echo-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'bin']) fs.mkdirSync(path.join(tmp, d));
  fs.symlinkSync(process.execPath, path.join(tmp, 'bin', 'claude'));          // a program has the name it was started by
  const logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  PORT = await freePortInBlock(29680, PORT);
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'), HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'), HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'), HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK, HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',                                      // as after a start that outlasts it
    },
    stdio: ['ignore', logFd, logFd],
  });
  await ownDaemon(daemon, () => readOr(logFile), PORT);
});
after(async () => {
  try { sh(['kill-server']); } catch { /* none */ }
  await stopDaemon(daemon);
  fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** [TEXT] sent to [run], the pane's own command or typed by hand at the bottom of a shell that has been used. */
async function sent(suffix, { raw = 0, box = 0, byHand = false, run = null }) {
  const name = `${PFX}-${suffix}`;
  const out = path.join(tmp, `${suffix}.out`);
  const cmd = run ? run(out)
    : `env HG_ECHO_OUT=${out} HG_ECHO_RAW_MS=${raw} HG_ECHO_BOX_MS=${box} ${tmp}/bin/claude ${path.join(__dirname, 'fixtures', 'echo-claude.js')}`;
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', byHand ? '40' : '24', byHand ? "seq 60; exec env PS1='$ ' bash --noprofile --norc" : cmd]);
  if (byHand) {
    await until('a prompt', () => paneOf(name).trimEnd().endsWith('$'));
    sh(['send-keys', '-t', `=${name}:`, '-l', cmd]);
    sh(['send-keys', '-t', `=${name}:`, 'Enter']);
  }
  await until(`${suffix}: the program`, () => fs.existsSync(`${out}.up`));
  const res = await fetch(`${BASE}/v1/sessions/${name}/keys`, {
    method: 'POST', headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, body: JSON.stringify({ text: TEXT, keys: ['Enter'] }),
  });
  const { delivered, submitted } = await res.json();
  return { name, out, delivered, submitted, journal: () => readOr(path.join(tmp, 'daemon.log')).split('\n').filter((l) => l.includes(` ${name}: `)) };
}
const boxOf = (name) => typing.composerText(paneOf(name).split('\n'), { drawnOnly: true });

test('it is sent, and not left in the box, however Claude Code was started and as long as it takes', async () => {
  // As measured from the disk, in the middle and at worst; and echoing until it draws, later than any of them.
  const starts = { middle: [133, 206], worst: [172, 423], late: [800, 0] };
  await Promise.all(Object.entries(starts).flatMap(([how, [raw, box]]) => [false, true].map(async (byHand) => {
    const s = await sent(`${how}${byHand ? '-hand' : ''}`, { raw, box, byHand });
    assert.deepEqual([s.delivered, s.submitted, readOr(s.out), boxOf(s.name), s.journal()], [true, true, `${TEXT}\n`, '', []], s.name);
  })));
});

test('where the box is not there within three seconds the answer does not say that it was sent', async () => {
  const s = await sent('later', { raw: 'told' });
  assert.deepEqual([s.delivered, s.submitted, readOr(s.out)], [true, null, '']);
  assert.match(s.journal().join('\n'), /never appeared in the pane after \d+ms/);
  fs.writeFileSync(`${s.out}.go`, '');
  await until('the box', () => boxOf(s.name) !== null);
  assert.equal(boxOf(s.name), TEXT, 'and there it is');
});

test('a Claude Code that has turned the echo off, and another program with the echo on, get it without a box', async () => {
  const got = await Promise.all([
    sent('off', { raw: 0, box: 'never' }),
    sent('cat', { run: (out) => `touch ${out}.up; exec cat > ${out}` }),
  ]);
  for (const s of got) {
    await until(`${s.name}: its line`, () => readOr(s.out).endsWith('\n'));
    // A wait for a box would have ended after three seconds, with a line about it.
    assert.deepEqual([s.delivered, readOr(s.out), s.journal()], [true, `${TEXT}\n`, []], s.name);
  }
});
