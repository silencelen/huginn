'use strict';
// `huginn local on` as root (one administrator prompt, then gigabytes to
// download), and what other windows do to it meanwhile. The mark of a running
// `on` is root's own file, so the account cannot read it: that must not count
// as "nothing is running", or `status` (the desktop app and `huginn doctor`
// ask for it too) takes the token away under the set-up.
//
// Linux and root only: root plays the elevated half, `nobody` the account.
// Ports are the kernel's own choice, so no range in the port table.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');
const { buildKit } = require('./local-tier-kit.js');

const CLIENT = path.join(__dirname, '..', '..', '..', 'client');
const MGR = path.join(CLIENT, 'huginn-local');
const SHIM = path.join(CLIENT, 'huginn-llm-shim');
const TOKEN = 'stand-in-token-of-the-server';
const idOf = (f) => Number(spawnSync('id', [f, 'nobody'], { encoding: 'utf8' }).stdout) || 0;
const LINUX = process.platform === 'linux';
const UID = LINUX ? idOf('-u') : 0;
const GID = LINUX ? idOf('-g') : 0;
const SKIP = (!LINUX && 'Linux only') || (process.getuid() !== 0 && 'needs root') || (!UID && 'needs a `nobody` account');

let tmp; let mgr; let server; let asked = 0;
const waiting = [];
before(async () => {
  if (SKIP) return;
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'local-token-review-'));
  fs.chmodSync(tmp, 0o711);
  const kit = buildKit(path.join(tmp, 'kit'), { manager: MGR, shim: SHIM });
  // A download that has begun and goes on: the server takes it and stays silent.
  server = http.createServer((req, res) => { asked += 1; waiting.splice(0).forEach((f) => f()); req.on('error', () => {}); res.on('error', () => {}); });
  await new Promise((r) => { server.listen(0, '127.0.0.1', r); });
  mgr = kit.mgr;
  fs.writeFileSync(mgr, fs.readFileSync(mgr, 'utf8').replaceAll('http://127.0.0.1:9/', `http://127.0.0.1:${server.address().port}/`), { mode: 0o755 });
});
after(() => {
  if (server) { server.closeAllConnections(); server.close(); }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true });
});

/** The account's home, with the token where its wrapper put it `age` seconds ago. */
function home(name, age) {
  const h = fs.mkdtempSync(path.join(tmp, name));
  const tier = path.join(h, '.config', 'huginn-local');
  const bin = path.join(h, 'bin');
  fs.mkdirSync(path.join(tier, 'device'), { recursive: true, mode: 0o700 });
  fs.mkdirSync(path.join(h, '.huginn'));
  fs.mkdirSync(bin);
  fs.copyFileSync(SHIM, path.join(h, '.huginn', 'huginn-llm-shim'));
  for (const [n, body] of [['nvidia-smi', 'exit 9'], ['loginctl', 'echo Linger=no'], ['systemctl', 'exit 0'], ['pkexec', 'exit 127'],
    // The password prompt: open until the test ends it.
    ['sudo', 'echo prompt >> "$HOME/prompted"; while [ ! -e "$HOME/answered" ]; do sleep 0.1; done; exit 1']]) {
    fs.writeFileSync(path.join(bin, n), `#!/bin/sh\n${body}\n`, { mode: 0o755 });
  }
  const token = path.join(tier, 'device', 'appd-token');
  if (age !== null) {
    fs.writeFileSync(token, TOKEN, { mode: 0o600 });
    const at = Date.now() / 1000 - age;
    fs.utimesSync(token, at, at);
  }
  spawnSync('chown', ['-R', `${UID}:${GID}`, h]);
  return { h, tier, bin, token };
}
const env = (b, more = {}) => ({ PATH: `${b.bin}:/usr/sbin:/usr/bin:/sbin:/bin`, HOME: b.h, HUGINN_LOCAL_DIR: b.tier, HUGINN_SYSTEMD_SYSTEM_DIR: path.join(b.h, 'units'), ...more });
const account = (b, args, input = '') => spawnSync(process.execPath, [mgr, ...args], { env: env(b), cwd: b.h, uid: UID, gid: GID, input, encoding: 'utf8', timeout: 60000 });

/** `on` as root, up to its first download. Returns how to end it. */
async function elevatedOn(b) {
  const began = new Promise((r) => { waiting.push(r); });
  const p = spawn(process.execPath, [mgr, 'on', '--asked', '--yes', '--system', '--url', 'https://192.0.2.20:8787'],
    { env: env(b, { HUGINN_LOCAL_USER: 'nobody' }), cwd: b.h, stdio: ['ignore', 'pipe', 'pipe'] });
  let out = '';
  p.stdout.on('data', (d) => { out += d; }); p.stderr.on('data', (d) => { out += d; });
  const over = new Promise((r) => { p.on('close', r); });
  await Promise.race([began, over.then(() => { throw new Error(`it ended before a download: ${out}`); })]);
  return async () => { p.kill('SIGTERM'); await over; return out; };
}

test('status in another window leaves the token of an `on` that downloads as root', { skip: SKIP }, async () => {
  const b = home('root-', 11 * 60);   // eleven minutes into the download
  const end = await elevatedOn(b);
  try {
    const r = account(b, ['status', '--json']);
    assert.equal(r.status, 0, r.stderr);
    assert.ok(fs.existsSync(b.token), 'the set-up is still at work and needs its token');
  } finally { await end(); }
});

test('off, and a second on that is answered No, leave it too', { skip: SKIP }, async () => {
  for (const [args, input] of [[['off'], ''], [['on', '--url', 'https://192.0.2.20:8787'], 'n\n']]) {
    const b = home('root2-', 5);
    const end = await elevatedOn(b);
    try {
      account(b, args, input);
      assert.ok(fs.existsSync(b.token), `${args[0]} took the token of the set-up at work`);
    } finally { await end(); }
  }
});

test('status leaves the token while `on` waits at the password prompt', { skip: SKIP }, async () => {
  const b = home('prompt-', 11 * 60);
  const p = spawn(process.execPath, [mgr, 'on', '--asked', '--yes', '--system', '--url', 'https://192.0.2.20:8787'],
    { env: env(b), cwd: b.h, uid: UID, gid: GID, stdio: 'ignore' });
  const over = new Promise((r) => { p.on('close', r); });
  try {
    while (!fs.existsSync(path.join(b.h, 'prompted'))) await new Promise((r) => { setTimeout(r, 20); });
    account(b, ['status', '--json']);
    assert.ok(fs.existsSync(b.token), 'the answer to the prompt is still to come');
  } finally { p.kill('SIGKILL'); fs.writeFileSync(path.join(b.h, 'answered'), ''); await over; }
});

test('on without a token says so before it downloads anything', { skip: SKIP }, async () => {
  const b = home('none-', null);
  asked = 0;
  const p = spawn(process.execPath, [mgr, 'on', '--asked', '--yes', '--url', 'https://192.0.2.20:8787'],
    { env: env(b), cwd: b.h, uid: UID, gid: GID, stdio: 'ignore' });
  const over = new Promise((r) => { p.on('close', () => r('ended')); });
  const first = await Promise.race([over, new Promise((r) => { waiting.push(() => r('downloading')); })]);
  p.kill('SIGTERM'); await over;
  assert.equal(first, 'ended', 'gigabytes first, and "no appd token" after them');
});

test('a mark whose number belongs to another program now does not lock the set-up out', { skip: SKIP }, async () => {
  const b = home('reused-', null);
  // Left by an `on` that a power cut ended; after the start its number is this program's.
  const other = spawn('sleep', ['60'], { stdio: 'ignore' });
  try {
    fs.writeFileSync(path.join(b.tier, 'setting-up'), `${other.pid}\n`);
    fs.chownSync(path.join(b.tier, 'setting-up'), UID, GID);
    const r = account(b, ['on', '--url', 'https://192.0.2.20:8787'], 'n\n');
    assert.doesNotMatch(r.stderr, /at work on this computer/, 'nothing is at work, and nothing says how to go on');
  } finally { other.kill(); }
});

test('what the core, the desktop app or PowerShell left half written is found too', { skip: SKIP }, () => {
  // core: os.CreateTemp(".appd-token-*"); desktop: ".appd-token-<uuid>.tmp"; huginn.ps1: ".appd-token.<random>".
  for (const n of ['.appd-token-1234567', '.appd-token-0b6c.tmp', '.appd-token.k3v5.q1z']) {
    const b = home('half-', null);
    const f = path.join(b.tier, 'device', n);
    fs.writeFileSync(f, TOKEN, { mode: 0o600 });
    fs.chownSync(f, UID, GID);
    account(b, ['off']);
    assert.ok(!fs.existsSync(f), n);
  }
});

test('a yes on an input that stays open goes on to the set-up', { skip: SKIP }, async () => {
  // `ssh computer huginn local on`, `yes | huginn local on`, a program that asks for the person:
  // `ask` has its answer and must end, or the token is never fetched and nothing is installed.
  const b = home('open-', null);
  const p = spawn(process.execPath, [mgr, 'ask', '--url', 'https://192.0.2.20:8787'], { env: env(b), cwd: b.h, uid: UID, gid: GID, stdio: ['pipe', 'pipe', 'ignore'] });
  let out = ''; let code = 'still there five seconds after the yes';
  const over = new Promise((r) => { p.on('close', (c) => { if (c !== null) code = c; r(); }); });
  p.stdout.on('data', (d) => { out += d; if (/Install all of the above\?/.test(out)) p.stdin.write('y\n'); });
  const t = setTimeout(() => p.kill('SIGKILL'), 6000);
  await over; clearTimeout(t);
  assert.equal(code, 0);
});
