'use strict';
// The mark a running `huginn local on` leaves in the tier's folder (its process
// id and when that started), and what becomes of the server's token around it:
// an administrator's half beside the account's, two windows at once, a process
// ended the hard way, a computer started again in the middle, a version that
// left no mark, and the folder on Windows that no administrator has locked yet.
//
// Linux and root only, like huginn-local-token-review.test.js: root plays the
// elevated half, `nobody` the account. Windows is played by a preload that says
// `win32`, with stand-ins for PowerShell, net and tasklist.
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
const SHIM = path.join(CLIENT, 'huginn-llm-shim');
const TOKEN = 'stand-in-token-of-the-server';
const URL_ = ['--url', 'https://192.0.2.20:8787'];
const LINUX = process.platform === 'linux';
const idOf = (f) => Number(spawnSync('id', [f, 'nobody'], { encoding: 'utf8' }).stdout) || 0;
const UID = LINUX ? idOf('-u') : 0;
const GID = LINUX ? idOf('-g') : 0;
const SKIP = (!LINUX && 'Linux only') || (process.getuid() !== 0 && 'needs root') || (!UID && 'needs a `nobody` account');
const OLD = 11 * 60;   // seconds: past the ten minutes `status` spares

let tmp; let mgr; let win; let server; const waiting = []; const answers = [];
before(async () => {
  if (SKIP) return;
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'local-token-mark-'));
  fs.chmodSync(tmp, 0o711);
  mgr = buildKit(path.join(tmp, 'kit'), { manager: path.join(CLIENT, 'huginn-local'), shim: SHIM }).mgr;
  // A download that has begun and goes on: the server takes it and stays silent.
  server = http.createServer((req, res) => { answers.push(res); waiting.splice(0).forEach((f) => f()); req.on('error', () => {}); res.on('error', () => {}); });
  await new Promise((r) => { server.listen(0, '127.0.0.1', r); });
  fs.writeFileSync(mgr, fs.readFileSync(mgr, 'utf8').replaceAll('http://127.0.0.1:9/', `http://127.0.0.1:${server.address().port}/`), { mode: 0o755 });
  win = path.join(tmp, 'kit', 'win32.js');
  fs.writeFileSync(win, "Object.defineProperty(process, 'platform', { value: 'win32' });\n"
    // What Windows answers about a process of an administrator, by either name.
    + "const kill = process.kill; process.kill = (p, s) => { if (process.env.KILL_SAYS) throw Object.assign(new Error('no'), { code: process.env.KILL_SAYS }); return kill.call(process, p, s); };\n");
});
after(() => {
  if (server) { server.closeAllConnections(); server.close(); }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true });
});

const own = (f) => fs.lchownSync(f, UID, GID);
/** The account's home, with the token where its wrapper or the core put it `age` seconds ago (null: none). */
function home(name, age = OLD) {
  const h = fs.mkdtempSync(path.join(tmp, name));
  const tier = path.join(h, '.config', 'huginn-local');
  const bin = path.join(h, 'bin');
  fs.mkdirSync(path.join(tier, 'device'), { recursive: true, mode: 0o700 });
  fs.mkdirSync(path.join(h, '.huginn'));
  fs.mkdirSync(bin);
  fs.copyFileSync(SHIM, path.join(h, '.huginn', 'huginn-llm-shim'));
  for (const [n, body] of [['nvidia-smi', 'exit 9'], ['loginctl', 'echo Linger=no'], ['systemctl', 'exit 0'], ['pkexec', 'exit 127'],
    // The password prompt: it hands what it was to run to the test, which is root, and waits for it.
    ['sudo', 'for a; do printf "%s\\n" "$a"; done > "$HOME/w"; mv "$HOME/w" "$HOME/wanted"; while [ ! -s "$HOME/ended" ]; do sleep 0.05; done; exit "$(cat "$HOME/ended")"'],
    // PowerShell's answer about the folder: the account owns it, no administrator has locked it.
    ['powershell', 'echo REPARSE=False; echo OWNER=S-1-5-21-1-2-3-1001'], ['net', 'exit 2'], ['whoami', 'exit 1'],
    ['tasklist', 'printf "%s\\n" "$TASKLIST"']]) {
    fs.writeFileSync(path.join(bin, n), `#!/bin/sh\n${body}\n`, { mode: 0o755 });
  }
  const b = { h, tier, bin, token: path.join(tier, 'device', 'appd-token'), mark: path.join(tier, 'setting-up') };
  if (age !== null) leave(b.token, age);
  spawnSync('chown', ['-R', `${UID}:${GID}`, h]);
  return b;
}
function leave(f, age, text = TOKEN, mode = 0o600) {
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(f, text, { mode });
  own(path.dirname(f)); own(f);
  const at = Date.now() / 1000 - age;
  fs.utimesSync(f, at, at);
}
const env = (b, more = {}) => ({ PATH: `${b.bin}:/usr/sbin:/usr/bin:/sbin:/bin`, HOME: b.h, HUGINN_LOCAL_DIR: b.tier, HUGINN_SYSTEMD_SYSTEM_DIR: path.join(b.h, 'units'), ...more });
const account = (b, args, { input = '', more = {}, node = [] } = {}) => spawnSync(process.execPath, [...node, mgr, ...args],
  { env: env(b, more), cwd: b.h, uid: UID, gid: GID, input, encoding: 'utf8', timeout: 60000 });
const there = (b) => fs.existsSync(b.token);
const until = async (what, f) => {
  for (const end = Date.now() + 30000; !f();) {
    if (Date.now() > end) throw new Error(`waited 30 s for ${what}`);
    await new Promise((r) => { setTimeout(r, 20); });
  }
};
/** Starts `on` as [who]; `over` resolves with its exit code, `out()` is what it said. */
function start(b, argv, who, more = {}) {
  const p = spawn(argv[0], argv.slice(1), { env: env(b, more), cwd: b.h, stdio: ['ignore', 'pipe', 'pipe'], ...who });
  let out = '';
  p.stdout.on('data', (d) => { out += d; }); p.stderr.on('data', (d) => { out += d; });
  const r = { p, out: () => out, code: undefined };
  // 'exit', not 'close': the password prompt outlives a run that was killed, and holds its output.
  r.over = new Promise((res) => { p.on('exit', (c, sig) => { r.code = c ?? sig; res(r.code); }); });
  return r;
}
const NOBODY = { uid: UID, gid: GID };
const downloading = () => new Promise((r) => { waiting.push(() => r('downloading')); });
const onArgs = (...more) => [process.execPath, mgr, 'on', '--asked', '--yes', ...more, ...URL_];

/** `on --system` as the account up to the first download of its half that runs as root. */
async function elevated(b) {
  const parent = start(b, onArgs('--system'), NOBODY);
  await until('the password prompt', () => fs.existsSync(path.join(b.h, 'wanted')) || parent.code !== undefined);
  assert.equal(parent.code, undefined, parent.out());
  const began = downloading();
  const child = start(b, fs.readFileSync(path.join(b.h, 'wanted'), 'utf8').trim().split('\n'), {});
  child.over.then((c) => { fs.writeFileSync(path.join(b.h, 'ended'), typeof c === 'number' ? String(c) : '137'); });
  assert.equal(await Promise.race([began, child.over]), 'downloading', child.out());
  return { parent, child };
}

test('the half that runs as root goes on beside the account’s own mark, and both windows see it', { skip: SKIP }, async () => {
  const b = home('both-');
  const { parent, child } = await elevated(b);
  assert.equal(parseInt(fs.readFileSync(b.mark, 'utf8'), 10), child.p.pid, 'the mark is the one of the half that works');
  account(b, ['status', '--json']);
  const off = account(b, ['off']);
  assert.match(off.stderr, /at work on this computer/);
  assert.notEqual(off.status, 0);
  assert.match(account(b, ['on', ...URL_], { input: 'n\n' }).stderr, /another .*at work/);
  assert.ok(there(b));

  // The account's half is killed; the other one goes on with the download.
  parent.p.kill('SIGKILL'); await parent.over;
  account(b, ['status', '--json']);
  account(b, ['off']);
  assert.ok(there(b), 'the half that runs as root still needs it');

  // And that one too: now it is a leftover, and nothing is locked out.
  child.p.kill('SIGKILL'); await child.over;
  assert.ok(fs.existsSync(b.mark), 'a killed process takes nothing with it');
  assert.match(account(b, ['on', ...URL_], { input: 'n\n' }).stdout, /Install all of the above\?/);
  assert.equal(there(b), false, 'a No takes it');
  assert.equal(fs.existsSync(b.mark), false);
});

test('the root half is killed while the account’s half waits for it: the token goes with the end', { skip: SKIP }, async () => {
  const b = home('child-', 5);
  const { parent, child } = await elevated(b);
  child.p.kill('SIGKILL');
  assert.notEqual(await parent.over, 0);
  assert.equal(there(b), false, parent.out());
  assert.equal(fs.existsSync(b.mark), false);
});

test('killed in the middle of a download: status takes the token, once ten minutes have passed', { skip: SKIP }, async () => {
  const b = home('killed-', 5);
  const began = downloading();
  const on = start(b, onArgs(), NOBODY);
  assert.equal(await Promise.race([began, on.over]), 'downloading', on.out());
  on.p.kill('SIGKILL'); await on.over;
  account(b, ['status']);
  assert.ok(there(b), 'the person may start again at once');
  const at = Date.now() / 1000 - OLD;
  fs.utimesSync(b.token, at, at);
  for (const d of [path.join(b.tier, 'runtime', '.dl'), path.join(b.tier, 'models')]) {
    if (fs.existsSync(d)) for (const n of fs.readdirSync(d)) fs.utimesSync(path.join(d, n), at, at);
  }
  account(b, ['status']);
  assert.equal(there(b), false);
});

test('two windows at once: one sets up, the other is refused, over a mark that was left behind too', { skip: SKIP }, async () => {
  const gone = spawnSync('sh', ['-c', 'echo $$'], { encoding: 'utf8' }).stdout.trim();
  for (const left of [null, `${gone} 1\n`, '']) {
    const b = home('two-', 5);
    if (left !== null) leave(b.mark, 3600, left, 0o644);
    const all = [0, 1, 2, 3].map(() => start(b, onArgs(), NOBODY));
    await until('three of four to be refused', () => all.filter((o) => o.code !== undefined).length >= 3);
    const at = all.filter((o) => o.code === undefined);
    try {
      assert.equal(at.length, 1, all.map((o) => o.out()).join('\n---\n'));
      for (const o of all) if (o !== at[0]) assert.match(o.out(), /another .*at work/);
      assert.ok(there(b), 'the refused ones left it');
      assert.equal(parseInt(fs.readFileSync(b.mark, 'utf8'), 10), at[0].p.pid);
      assert.deepEqual(fs.readdirSync(b.tier).filter((n) => n.startsWith('setting-up')), ['setting-up']);
    } finally { at.forEach((o) => o.p.kill('SIGTERM')); await Promise.all(all.map((o) => o.over)); }
    assert.equal(there(b), false, 'ended before anything was installed');
  }
});

test('the computer is started again in the middle: its mark names no live program, or another one', { skip: SKIP }, () => {
  const stat = fs.readFileSync(`/proc/${process.pid}/stat`, 'latin1');
  const start_ = stat.slice(stat.lastIndexOf(')') + 2).split(' ')[19];
  for (const [text, age, stays] of [
    [`${process.pid} ${start_}\n`, 60, true],                      // the control: this very program
    [`${process.pid} ${start_}\n`, 13 * 3600, true],               // and a download of half a day is one still
    [`${process.pid} ${Number(start_) + 1}\n`, 60, false],         // its number went to another program
    ['', 3600, false],                                             // what a power cut leaves of a file just written
    ['', 0, true],                                                 // which is being written at this moment
  ]) {
    const b = home('again-');
    leave(b.mark, age, text, 0o644);
    account(b, ['status']);
    assert.equal(there(b), stays, `${JSON.stringify(text)}, ${age} s old`);
    const r = account(b, ['on', ...URL_], { input: 'n\n' });
    (stays ? assert.match : assert.doesNotMatch)(r.stderr, /at work on this computer/);
  }
});

test('a mark that cannot be read means that one is at work, for half a day at most', { skip: SKIP }, () => {
  for (const [age, stays] of [[60, true], [13 * 3600, false]]) {
    const b = home('unread-');
    leave(b.mark, age, '1 1\n', 0o600);
    fs.chownSync(b.mark, 0, 0);
    account(b, ['status']);
    assert.equal(there(b), stays, `${age} s old`);
  }
});

test('an on of a version that leaves no mark, still downloading: status leaves its token', { skip: SKIP }, () => {
  const b = home('nomark-');
  const part = path.join(b.tier, 'models', 'tiny-chat.gguf.dl.tmp');
  leave(part, 2, 'half of it');
  own(b.tier);
  account(b, ['status']);
  assert.ok(there(b));
  const at = Date.now() / 1000 - OLD;
  fs.utimesSync(part, at, at);
  account(b, ['status']);
  assert.equal(there(b), false, 'nothing has come in for ten minutes');
});

test('the token goes while the models come in: the next download does not begin', { skip: SKIP }, async () => {
  const b = home('gone-', 5);
  const began = downloading();
  const on = start(b, onArgs(), NOBODY);
  assert.equal(await Promise.race([began, on.over]), 'downloading', on.out());
  fs.unlinkSync(b.token);
  answers.slice(-1).forEach((res) => res.end(fs.readFileSync(path.join(tmp, 'kit', 'llama-b1-bin-ubuntu-x64.tar.gz'))));
  assert.equal(await on.over, 1, on.out());
  assert.match(on.out(), /token is not on this computer/);
  assert.equal(fs.existsSync(b.mark), false);
});

test('a copy that the account may not remove is named with its place, and it is no success', { skip: SKIP }, () => {
  const b = home('stuck-');
  fs.chmodSync(path.dirname(b.token), 0o500);
  const r = account(b, ['off']);
  assert.match(r.stderr, /could not be removed: delete .*appd-token/);
  assert.notEqual(r.status, 0);
  // Half set up and killed there: `on` with a No says it too.
  assert.match(account(b, ['on', ...URL_], { input: 'n\n' }).stderr, /delete .*appd-token/);
});

const onWindows = (b, args, more = {}) => account(b, args, { node: ['-r', win], more });

test('Windows, declined administrator window: status and off take the core’s token out of the unlocked folder', { skip: SKIP }, () => {
  for (const [verb, n] of [[['status', '--json'], 'appd-token'], [['off'], 'appd-token'], [['off'], '.appd-token-123']]) {
    const b = home('win-', null);
    const f = path.join(b.tier, 'device', n);
    leave(f, OLD);
    const r = onWindows(b, verb);
    assert.equal(r.status, 0, r.stderr);
    assert.equal(fs.existsSync(f), false, `${verb[0]}, ${n}`);
    assert.equal(fs.existsSync(b.tier), false, 'and the empty folder');
  }
});

test('Windows: by name only, never through a link, never beside a tier, and out of a folder moved aside', { skip: SKIP }, () => {
  const b = home('winlink-', null);
  const other = path.join(b.h, 'elsewhere');
  leave(path.join(other, 'appd-token'), OLD);
  fs.rmdirSync(path.join(b.tier, 'device'));
  fs.symlinkSync(other, path.join(b.tier, 'device'));
  own(path.join(b.tier, 'device'));
  onWindows(b, ['off']);
  assert.ok(fs.existsSync(path.join(other, 'appd-token')), 'a link in that folder is not followed');

  const c = home('wintier-');
  leave(path.join(c.tier, 'device', 'notes.txt'), OLD, 'mine');
  const aside = `${c.tier}.untrusted-20260102-030405`;
  leave(path.join(aside, 'device', 'appd-token'), OLD);
  const kept = `${c.tier}.untrusted-20260102-030406`;
  leave(path.join(kept, 'device', 'appd-token'), OLD);
  leave(path.join(kept, 'local.json'), OLD, '{}');
  leave(path.join(c.tier, 'local.json'), OLD, '{}');
  onWindows(c, ['status']);
  assert.ok(there(c), 'a folder that holds a tier keeps its token');
  fs.unlinkSync(path.join(c.tier, 'local.json'));
  onWindows(c, ['status']);
  assert.equal(there(c), false);
  assert.ok(fs.existsSync(path.join(c.tier, 'device', 'notes.txt')), 'and nothing else goes');
  assert.equal(fs.existsSync(path.join(aside, 'device', 'appd-token')), false);
  assert.ok(fs.existsSync(path.join(kept, 'device', 'appd-token')));
});

test('Windows: a process of an administrator that may not be touched is alive, unless it is no node', { skip: SKIP }, () => {
  const pid = 4242;
  for (const [kill, tasklist, stays] of [
    ['EPERM', `"node.exe","${pid}","Console","1","50,000 K"`, true],
    ['EACCES', `"node.exe","${pid}","Console","1","50,000 K"`, true],
    ['EACCES', '', true],                                              // tasklist could not say
    ['EACCES', `"svchost.exe","${pid}","Services","0","9,000 K"`, false],
    ['ESRCH', '', false],
  ]) {
    const b = home('winpid-');
    leave(b.mark, 60, `${pid} \n`, 0o644);
    onWindows(b, ['status'], { KILL_SAYS: kill, TASKLIST: tasklist });
    assert.equal(there(b), stays, `${kill}, ${tasklist}`);
  }
});

test('yes | huginn local on: the first line is the answer, and the token is fetched after it', { skip: SKIP }, async () => {
  const b = home('yes-', null);
  for (const f of [mgr, path.join(CLIENT, 'huginn-device'), path.join(CLIENT, 'huginn.sh')]) fs.copyFileSync(f, path.join(b.h, '.huginn', path.basename(f)));
  fs.writeFileSync(path.join(b.bin, 'ssh'), `#!/bin/sh\nfor a; do c=$a; done\ncase "$c" in *huginn-appd/token*) echo '${TOKEN}' ;; *SSH_CONNECTION*) echo '192.0.2.50 5000 192.0.2.20 22' ;; esac\n`, { mode: 0o755 });
  spawnSync('chown', ['-R', `${UID}:${GID}`, b.h]);
  const began = downloading();
  const on = start(b, ['bash', '-c', `. "$HOME/.huginn/huginn.sh"; yes | huginn local on; exit "\${PIPESTATUS[1]}"`], { ...NOBODY, detached: true },
    { PATH: `${b.bin}:${path.dirname(process.execPath)}:/usr/sbin:/usr/bin:/sbin:/bin`, HUGINN_HOST: 'huginn' });
  const t = setTimeout(() => process.kill(-on.p.pid, 'SIGKILL'), 40000);
  assert.equal(await Promise.race([began, on.over]), 'downloading', on.out());
  assert.ok(there(b));
  process.kill(-on.p.pid, 'SIGTERM');
  await on.over; clearTimeout(t);
  await until('the token to go', () => !there(b));   // the shell in front ends before what it started
});
