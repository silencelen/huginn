'use strict';
// huginn-sessions, the tool behind `huginn ls|show|send|answer|wait`, against a real
// daemon of its own: a private tmux socket, state files and transcripts written here, and
// a hook that is played (as in routes-questions.test.js). The tool is a copy whose token
// file is this daemon's.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 18900 + (process.pid % 300); // 18900-19199 (port-blocks.test.js checks for overlaps)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-test-sc-${process.pid}`;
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
/** The tool, which writes [file] as it asks the server for the second time: its first look has been answered then. */
function secondLook(file) {
  const f = path.join(tmp, 'second-look.js');
  fs.writeFileSync(f, `const http = require('http'), was = http.request; let n = 0;\n`
    + `http.request = (...a) => { if (++n === 2) require('fs').writeFileSync(${JSON.stringify(file)}, ''); return was(...a); };\n`);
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-sc-'));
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
  PORT = await freePortInBlock(18900, PORT, 300);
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

test('ls: who needs you first, longest wait on top; states in the words of the apps, 80 columns', async () => {
  session('la-ask1', 'attention');
  await wait(1100);
  session('la-work', 'running');
  session('la-idle', 'idle');
  session('la-ask2', 'attention');
  session('la-shell', null);
  talk('la-idle', [you('hello'), claude('hi'), { type: 'ai-title', aiTitle: `Wide \u{1F680}\u{1F680} \x1b[2K\r\u202Etitle\nof ${'three hundred letters '.repeat(14)}` }]);
  const r = await run(['list', '--term', '80'], '', later(7300));
  assert.equal(r.code, 0, r.err);
  const rows = r.out.split('\n').filter((l) => / la-/.test(l) && !/huginn show/.test(l));
  assert.deepEqual(rows.map((l) => l.trim().split(/\s+/).slice(0, 2).join(' ')), ['! la-ask1', '! la-ask2', '* la-work', 'o la-idle', '- la-shell']);
  assert.match(rows[0], /needs you {3}2h/);
  assert.match(rows[3], /waiting\s+2h {2}Wide .*\.\.\.$/);
  assert.match(r.out, /5 sessions, 2 need you: huginn show la-ask1/);
  // eslint-disable-next-line no-control-regex
  assert.doesNotMatch(r.out, /[\x00-\x09\x0b-\x1f\x7f-\x9f\u202e]/);
  assert.ok(rows.every((l) => [...l].length + (l.match(/\u{1F680}/gu) || []).length < 80), r.out);
  const col = await run(['list', '--term', '80', '--color']);
  assert.match(col.out, /\x1b\[93m {2}! la-ask1/);
});

test('ls into a pipe is what tmux ls prints, line for line; --plain has the state between tabs; --json has stable names', async () => {
  assert.equal((await run(['list'])).out, sh(['ls']));
  assert.deepEqual(await run(['list'], '', { HUGINN_APPD_URL: 'https://127.0.0.1:1' }), { code: 0, out: sh(['ls']), err: '' });
  const r = await run(['list', '--plain'], '', later(610));
  const rows = r.out.split('\n').slice(0, -1).map((x) => x.split('\t'));
  assert.deepEqual(rows[0], ['la-ask1', 'needs-you', '10m', '', '']);
  assert.ok(rows.every((x) => x.length === 5), r.out);
  assert.deepEqual(rows.map((x) => x[0]), ['la-ask1', 'la-ask2', 'la-work', 'la-idle', 'la-shell']);
  const j = JSON.parse((await run(['list', '--json'])).out).sessions;
  assert.deepEqual(j.map((s) => s.state), ['needs-you', 'needs-you', 'working', 'waiting', 'shell']);
  for (const k of ['name', 'state', 'title', 'since', 'createdAt', 'attached', 'queued', 'ending', 'project', 'role']) assert.ok(k in j[0], k);
});

test('show: the conversation as text, what others wrote without its controls, the last -n lines', async () => {
  session('sh-talk', 'idle');
  talk('sh-talk', [you('first question'), claude(Array.from({ length: 80 }, (_, i) => `line ${i + 1}`).join('\n')), you('and\u202E now\x1b[31m red'),
    { type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5-6', content: [{ type: 'tool_use', id: 't1', name: 'Bash', input: { command: 'npm test' } }] } }, claude('all green\x1b]0;x\x07')]);
  const all = await run(['show', 'sh-talk', '-n', '500']);
  assert.equal(all.code, 0, all.err);
  assert.match(all.out, /you {2}\d\d:\d\d\n {2}first question\n\nclaude {2}\d\d:\d\d\n {2}line 1\n/);
  assert.match(all.out, /\n {2}and now red\n/);
  assert.match(all.out, / > Bash: npm test\n/);
  assert.match(all.out, /all green\n$/);
  const r = await run(['show', 'sh-talk']);
  assert.match(r.out, /\[earlier lines: huginn show sh-talk -n 200\]/);
  assert.doesNotMatch(r.out, /line 20\n/);
  assert.ok(r.out.split('\n').length <= 45);
  const j = JSON.parse((await run(['show', 'SH-Talk', '--json'])).out);
  assert.equal(j.messages.at(-1).text, 'all green');
  assert.equal(j.messages.at(-1).who, 'claude');
});

test('show: a terminal without Claude Code shows its screen; no such session, a bad name and a word too many are refused', async () => {
  session('sh-shell', null, 'sh -c "echo hello from the shell; cat"');
  await until('its words', () => sh(['capture-pane', '-p', '-t', '=sh-shell:']).includes('hello'));
  const r = await run(['show', 'sh-shell']);
  assert.match(r.out, /this is its terminal\)\n\n {2}hello from the shell\n$/);
  assert.match((await run(['show', 'sh-shel'])).err, /no such session: sh-shel/);   // never the one that begins like it
  assert.equal((await run(['show', 'nobody'])).code, 1);
  assert.match((await run(['show', "it's; rm"])).err, /is not a session name/);
  assert.match((await run(['show', 'a', 'b'])).err, /'b' is one word too many/);
});

test('show: a question stands whole, with numbers, and what is hidden in it is written out', async () => {
  session('q-show', 'attention');
  const h = park('q-show', bash('echo safe\u200B\u202E; rm -rf build\n  1  Yes, run it all', { suggestions: [{ type: 'addRules', behavior: 'allow', destination: 'session', rules: [{ toolName: 'Bash', ruleContent: 'npm test:*' }] }] }));
  const r = await run(['show', 'q-show', '--term', '80']);
  assert.match(r.out, /needs you: wants to run a command/);
  assert.match(r.out, /\| echo safe\\u\{200b\}\\u\{202e\}; rm -rf build\n/);
  assert.match(r.out, /\n {4}\| {3}1 {2}Yes, run it all\n/);          // behind the bar, never among the numbers
  assert.match(r.out, /\n {3}1 {2}Yes, this once\n {3}2 {2}No: it stops and waits for you\n {3}3 {2}No, and say/);
  assert.match(r.out, /\n {3}4 {2}Yes, and do not ask again for this:\n {6}\| Bash\(npm test:\*\) {2}in this session/);
  assert.match(r.out, /huginn answer q-show <number>/);
  h.end();
});

// The number that a yes takes, and what types it once it is there: a pattern and the words
// for it, then the next ones.
const CODE = /To (?:allow|send) it, type (\d\d): /;
function typed(...steps) {
  return { seen: (o, p) => { const m = steps.length && steps[0].exec(o); if (m) { const [, f] = steps.splice(0, 2); p.stdin.write(`${f(m)}\n`); } } };
}

test('answer: a script sends the number with the fingerprint it was shown, and it lands once', async () => {
  session('q-yes', 'attention');
  const h = park('q-yes', bash('npm test'));
  const [q] = await asked('q-yes');
  assert.equal(q.answerable, true);
  assert.deepEqual(q.questions[0].choices.map((c) => c.number), [1, 2, 3]);
  const no = await run(['answer', 'q-yes', '2']);
  assert.equal(no.code, 1);
  assert.match(no.err, /needs a terminal, where the question is shown first/);
  assert.match((await run(['answer', 'q-yes', '2', '--yes'])).err, /--yes needs --fingerprint/);
  assert.match((await run(['answer', 'q-yes', '7', '--yes', '--fingerprint', q.fingerprint])).err, /there is no 7: the choices are 1 to 3/);
  assert.equal(h.got, null);
  const r = await run(['answer', 'q-yes', '2', '--yes', '--fingerprint', q.fingerprint]);
  assert.equal(r.code, 0, r.err);
  assert.match(r.out, /answered q-yes: 2 \(No: it stops and waits for you\) - refused/);
  assert.equal((await until('the answer', () => h.got)).hookSpecificOutput.decision.behavior, 'deny');
  h.end();
  const twice = await run(['answer', 'q-yes', '2', '--yes', '--fingerprint', q.fingerprint]);
  assert.equal(twice.code, 1);
  assert.match(twice.err, /not answered: that question is over/);
});

test('answer: the same command asked again is another question, and so is a changed one', async () => {
  session('q-again', 'attention');
  const one = park('q-again', bash('make deploy'));
  const [q] = await asked('q-again');
  one.end();
  const two = park('q-again', bash('make deploy'));
  const [q2] = await asked('q-again');
  assert.notEqual(q2.fingerprint, q.fingerprint);
  const r = await run(['answer', 'q-again', '1', '--yes', '--fingerprint', q.fingerprint]);
  assert.equal(r.code, 1);
  assert.match(r.err, /it is another one now/);
  await wait(200);
  assert.equal(two.got, null);
  two.end();
});

test('answer: at a terminal the question is shown and asked for; what was typed ahead answers nothing', async () => {
  session('q-ask', 'attention');
  const h = park('q-ask', bash('git push'));
  // "y" is there before the question is; then nothing but the end of the input.
  const early = await run(['answer', 'q-ask', '1', '--ask', '--term', '80'], (p) => {
    p.stdin.write('y\ny\n');
    until('the question', () => p.exitCode !== null || p.asked).then(() => p.stdin.end());
  }, { seen: (o, p) => { p.asked = CODE.test(o); } });
  assert.equal(early.code, 1, early.out);
  assert.match(early.out, /git push[\s\S]*typed before the question stood here does not count[\s\S]*Send 1 \(Yes, this once\)\?\n {2}To allow it, type \d\d: /);
  assert.equal(h.got, null);
  // A yes takes the number that stands there, and nothing else does.
  for (const say of ['y', '', '1', 'yes']) {
    const no = await run(['answer', 'q-ask', '1', '--ask', '--term', '80'], () => {}, typed(CODE, () => say));
    assert.equal(no.code, 1, `${say}: ${no.out}`);
    assert.match(no.err, /not answered/);
  }
  await wait(200);
  assert.equal(h.got, null);
  const r = await run(['answer', 'q-ask', '1', '--ask', '--term', '80'], () => {}, typed(CODE, (m) => ` ${m[1]} `));
  assert.equal(r.code, 0, r.err);
  assert.equal((await until('the answer', () => h.got)).hookSpecificOutput.decision.behavior, 'allow');
  h.end();
});

test('answer: at a terminal a no takes a y; a chosen answer and a yes for good take the number', async () => {
  session('q-no', 'attention');
  const no = park('q-no', bash('git push', { suggestions: [{ type: 'addRules', behavior: 'allow', destination: 'session', rules: [{ toolName: 'Bash', ruleContent: 'git push:*' }] }] }));
  const good = await run(['answer', 'q-no', '4', '--ask', '--term', '80'], () => {}, typed(CODE, () => 'y'));
  assert.equal(good.code, 1, good.out);
  assert.equal(no.got, null);
  const r = await run(['answer', 'q-no', '3', '--ask', '--term', '80'], () => {}, typed(/what to do instead: $/, () => 'ask me first', / \[y\/N\] $/, () => 'y'));
  assert.equal(r.code, 0, r.out + r.err);
  assert.match(JSON.stringify(await until('the no', () => no.got)), /deny.*ask me first/);
  no.end();
  session('q-pick', 'attention');
  const long = `Drop it ${'x'.repeat(90)}`;
  const input = { questions: [{ question: 'What about the table?', header: 'Table', multiSelect: false, options: [{ label: 'Keep it' }, { label: long }] }] };
  fs.mkdirSync(path.join(stateDir, '.ask'), { recursive: true });
  fs.writeFileSync(path.join(stateDir, '.ask', 'q-pick'), JSON.stringify({ v: 1, tool: 'AskUserQuestion', sessionId: 'sid-q-pick', ts: Math.floor(Date.now() / 1000), input }));
  const h = park('q-pick', { tool: 'AskUserQuestion', input });
  assert.equal((await run(['answer', 'q-pick', '2', '--ask', '--term', '60'], () => {}, typed(CODE, () => 'y'))).code, 1);
  assert.equal(h.got, null);
  const p = await run(['answer', 'q-pick', '2', '--ask', '--term', '60'], () => {}, typed(CODE, (m) => m[1]));
  assert.equal(p.code, 0, p.err);
  // What others wrote is cut there: never a row that the terminal breaks.
  assert.ok(p.out.slice(0, p.out.indexOf('answered')).split('\n').every((l) => l.length < 60), p.out);
  assert.match(JSON.stringify(await until('the answer', () => h.got)), new RegExp(long));
  h.end();
});

test('answer: a question that is replaced while a person thinks is refused by its id', async () => {
  session('q-race', 'attention');
  const h = park('q-race', bash('ls'));
  let next = null;
  const r = await run(['answer', 'q-race', '1', '--ask'], () => {}, {
    seen: (o, p) => { const m = CODE.exec(o); if (!next && m) { h.end(); next = park('q-race', bash('rm -rf /srv/x')); p.stdin.write(`${m[1]}\n`); } },
  });
  assert.equal(r.code, 1, r.out);
  assert.match(r.err, /not answered: .*\n\s+read it again: huginn show q-race/);
  await wait(200);
  assert.equal(next.got, null);
  next.end();
});

test('answer: several questions take a number each, several choices a list, and words come from standard input', async () => {
  session('q-two', 'attention');
  const input = { questions: [{ question: 'Which colour?', header: 'Colour', multiSelect: false, options: [{ label: 'Red', description: 'warm' }, { label: 'Blue', description: 'cold' }] },
    { question: 'Which fruits?', header: 'Fruit', multiSelect: true, options: [{ label: 'Apple' }, { label: 'Pear' }, { label: 'Plum' }] }] };
  // The daemon lists it only while the note of the question itself is there too.
  fs.mkdirSync(path.join(stateDir, '.ask'), { recursive: true });
  fs.writeFileSync(path.join(stateDir, '.ask', 'q-two'), JSON.stringify({ v: 1, tool: 'AskUserQuestion', sessionId: 'sid-q-two', ts: Math.floor(Date.now() / 1000), input }));
  const h = park('q-two', { tool: 'AskUserQuestion', input });
  const [q] = await asked('q-two');
  const f = ['--yes', '--fingerprint', q.fingerprint];
  assert.match((await run(['answer', 'q-two', '1', ...f])).err, /asks 2 questions: one number for each/);
  assert.match((await run(['answer', 'q-two', '1,2', '1', ...f])).err, /only one of them can be chosen/);
  assert.match((await run(['answer', 'q-two', '3', '1', ...f], '  \n')).err, /needs some words/);
  const r = await run(['answer', 'q-two', '3', '1,3', ...f], 'a warm grey\n');
  assert.equal(r.code, 0, r.err);
  assert.match(r.out, /3 \(a warm grey\) and 1,3 \(Apple, Plum\)/);
  assert.match(JSON.stringify(await until('the answer', () => h.got)), /a warm grey.*Apple.*Plum/);
  h.end();
});

const ECHO = path.join(__dirname, 'fixtures', 'echo-claude.js');
function box(name) {
  fs.mkdirSync(path.join(tmp, 'echo'), { recursive: true });
  const file = path.join(tmp, 'echo', `${name}.out`);
  session(name, 'idle', `env HG_ECHO_OUT=${file} HG_ECHO_RAW_MS=0 HG_ECHO_BOX_MS=0 ${process.execPath} ${ECHO}`);
  return { read: () => { try { return fs.readFileSync(file, 'utf8'); } catch { return ''; } } };
}

test('send: arrives once and whole; the same text a moment later is not sent again', async () => {
  const b = box('s-box');
  await until('its box', () => sh(['capture-pane', '-p', '-t', '=s-box:']).includes('[fake]'));
  const text = 'It\'s "quoted" $(touch pwned) `x` \u00fcber\nsecond line';
  const r = await run(['send', 's-box'], `${text}\n`);
  assert.equal(r.code, 0, r.err);
  assert.equal(r.out, 'sent to s-box\n');
  await until('the text', () => b.read().includes('second line'));
  assert.ok(b.read().includes('$(touch pwned) `x` \u00fcber'), b.read());
  const again = await run(['send', 's-box'], `${text}\n`);
  assert.match(again.out, /already sent to s-box a moment ago: not sent a second time/);
  assert.equal(b.read().split('second line').length, 2);
});

test('send: held back while a question waits, refused for a shell, an ended session, no text and what is not text', async () => {
  session('s-ask', 'attention');
  const h = park('s-ask', bash('ls'));
  const q = await run(['send', 's-ask'], 'please go on with it');
  assert.equal(q.code, 0, q.err);
  assert.match(q.out, /^queued for s-ask: a question .*huginn show s-ask/);
  h.end();
  session('s-shell', null, 'sh');
  await until('the prompt', () => sh(['capture-pane', '-p', '-t', '=s-shell:']).trim());
  const s = await run(['send', 's-shell'], 'touch pwned');
  assert.equal(s.code, 1, s.out);
  assert.match(s.err, /not sent to s-shell: /);
  assert.match((await run(['send', 's-gone'], 'hello')).err, /no such session: s-gone/);
  assert.match((await run(['send', 's-ask'], ' \n\n')).err, /there is no text: nothing was sent/);
  assert.match((await run(['send', 's-ask'], Buffer.from([0x50, 0x4b, 0, 1]))).err, /not text .*nothing was sent/);
  assert.match((await run(['send', 's-ask'], Buffer.from([0xff, 0xfe, 0x41]))).err, /not UTF-8 text: nothing was sent/);
  assert.match((await run(['send', 's-ask'], 'x'.repeat(100001))).err, /too long: a message to a session holds 100000 characters/);
  assert.match((await run(['send', 's-ask'], 'y'.repeat(900000))).err, /too long/);
});

test('send: nothing is typed where no Claude Code is known to run, whatever program is there; one that is just loading is waited for', async () => {
  // Such as an ssh with a shell at its other end: the daemon cannot see that one.
  session('s-other', null);
  const r = await run(['send', 's-other'], 'touch pwned', later(120));
  assert.equal(r.code, 1);
  assert.match(r.err, /not sent to s-other: no Claude Code runs there/);
  assert.ok(!sh(['capture-pane', '-p', '-t', '=s-other:']).includes('pwned'));
  box('s-load');
  await until('its box', () => sh(['capture-pane', '-p', '-t', '=s-load:']).includes('[fake]'));
  fs.rmSync(path.join(stateDir, 's-load'), { force: true });
  setTimeout(() => setState('s-load', 'idle'), 2000);
  const ok = await run(['send', 's-load'], 'after the start');
  assert.equal(ok.code, 0, ok.err);
  assert.match(sh(['capture-pane', '-p', '-t', '=s-load:']), /after the start/);
});

test('send and answer: of a text that did not come whole nothing is taken, whatever a shell has put around it', async () => {
  const b = box('s-part');
  await until('its box', () => sh(['capture-pane', '-p', '-t', '=s-part:']).includes('[fake]'));
  const text = 'delete everything under build/\nbut keep build/cache \u00fc', n = Buffer.byteLength(text);
  for (const [part, bytes] of [[text.slice(0, 31), n], ['', n], [`${text}x`, n], [`${text}\n\n`, n], [text, n + 1]]) {
    const r = await run(['send', 's-part', '--bytes', String(bytes)], part);
    assert.equal(r.code, 1, r.out);
    assert.match(r.err, /did not come whole \(\d+ of \d+ bytes\): nothing was sent/);
  }
  assert.equal(b.read(), '');
  assert.equal((await run(['send', 's-part', '--bytes', String(n)], `\ufeff${text}\r\n`)).out, 'sent to s-part\n');
  assert.equal(b.read(), `${text}\n`);
  session('q-part', 'attention');
  const h = park('q-part', bash('ls'));
  const [q] = await asked('q-part');
  const args = ['answer', 'q-part', '3', '--yes', '--fingerprint', q.fingerprint, '--bytes'];
  assert.match((await run([...args, '24'], 'do not touch ')).err, /did not come whole .*nothing was answered/);
  assert.match((await run([...args, '0'])).err, /needs some words/);
  assert.match((await run([...args, '4001'], 'x'.repeat(4001))).err, /too long: an answer holds 4000 characters, and these are 4001/);
  assert.equal(h.got, null);
  assert.equal((await run([...args, '4000'], 'x'.repeat(4000))).code, 0);
  assert.ok(JSON.stringify(await until('the answer', () => h.got)).includes('x'.repeat(4000)));
  h.end();
});

test('a server without huginn-appd: ls has the names, the others say what is missing', async () => {
  const bare = path.join(tmp, 'tools', 'bare');
  fs.writeFileSync(bare, fs.readFileSync(tool, 'utf8').replace(JSON.stringify(path.join(tmp, 'token')), JSON.stringify(path.join(tmp, 'no-token'))), { mode: 0o755 });
  const with_ = tool;
  try {
    for (const [t, more] of [[bare, {}], [with_, { HUGINN_APPD_TLS_CERT: path.join(tmp, 'no-cert') }]]) {
      tool = t;
      const r = await run(['list', '--term', '80'], '', more);
      assert.deepEqual([r.code, r.out], [0, sh(['ls'])]);
      assert.match(r.err, /huginn-appd is not set up on the server, so only the names are known/);
      for (const a of [['list', '--json'], ['list', '--plain'], ['show', 'la-idle'], ['wait', 'la-idle'], ['send', 'la-idle']]) {
        const x = await run(a, 'hello', more);
        assert.equal(x.code, 1, a.join(' '));
        assert.match(x.err, /^huginn: (no token at|cannot read huginn-appd's certificate) .*on the server/);
      }
    }
  } finally { tool = with_; }
});

test('wait: done takes two looks, so a message just sent is not taken for its end', async () => {
  session('w-done', 'idle');
  const t = Date.now();
  // The hook says "working" a moment after the wait began.
  setTimeout(() => setState('w-done', 'running'), 800);
  setTimeout(() => setState('w-done', 'idle'), 9000);
  const r = await run(['wait', 'w-done', '--timeout', '60']);
  assert.equal(r.code, 0, r.err);
  assert.equal(r.out, 'w-done: done\n');
  assert.ok(Date.now() - t > 9000, `${Date.now() - t} ms`);
});

test('wait: a question ends it with 10, or with 0 when it was waited for; with --for done it is said and waited out', async () => {
  session('w-ask', 'running');
  setTimeout(() => setState('w-ask', 'attention'), 1500);
  const r = await run(['wait', 'w-ask', 'la-idle']);
  assert.equal(r.code, 10, r.out);
  assert.match(r.out, /w-ask: needs you \(huginn show w-ask\)\n$/);
  assert.equal((await run(['wait', 'w-ask', '--for', 'needs-you'])).code, 0);
  setTimeout(() => setState('w-ask', 'idle'), 2500);
  const d = await run(['wait', 'w-ask', '--for', 'done', '--timeout', '1m']);
  assert.equal(d.code, 0, d.err);
  assert.match(d.err, /w-ask: needs you, and goes on after that/);
});

test('wait: one that ends is gone (11), also when another takes its name; the time over is 124; one that was never there is 1', async () => {
  session('w-gone', 'running');
  setTimeout(() => sh(['kill-session', '-t', '=w-gone']), 1500);
  const g = await run(['wait', 'w-gone']);
  assert.equal(g.code, 11, g.out + g.err);
  assert.match(g.out, /w-gone: gone/);
  session('w-same', 'running');
  setTimeout(() => { sh(['kill-session', '-t', '=w-same']); session('w-same', 'idle'); }, 1500);
  assert.equal((await run(['wait', 'w-same'])).code, 11);
  const t = await run(['wait', 'la-work', '--timeout', '4s']);
  assert.equal(t.code, 124);
  assert.equal(t.out, 'la-work: still working after 4 seconds\n');
  assert.equal((await run(['wait', 'la-work', 'never-there'])).code, 1);
});

test('wait: ends by itself when the login that started it is gone', async () => {
  const p = spawn('sh', ['-c', `'${tool}' wait la-work >/dev/null 2>&1 & echo $!; sleep 60`], { env, stdio: ['ignore', 'pipe', 'ignore'] });
  const pid = Number(await new Promise((r) => { p.stdout.once('data', (d) => r(String(d))); }));
  await wait(1500);
  process.kill(pid, 0);
  p.kill('SIGKILL');
  await until('its end', () => { try { process.kill(pid, 0); return false; } catch { return true; } }, 40000);
});

test('200 sessions, a reader that leaves early, and a daemon that is down or restarts', async () => {
  for (let i = 0; i < 200; i++) sh(['new-session', '-d', '-s', `many-${i}`, 'cat']);
  const t0 = Date.now(), r = await run(['list', '--term', '80']);
  assert.equal(r.out.split('\n').filter((l) => / many-/.test(l)).length, 200, `exit ${r.code} after ${Date.now() - t0} ms: ${r.err}`);
  const head = execFileSync('bash', ['-c', `'${tool}' show sh-talk -n 900 | head -1; '${tool}' list | head -1; echo "\${PIPESTATUS[0]}"`], { env, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
  assert.match(head, /^o sh-talk .*\nq?[a-z0-9-]+: .*\n0\n$/);
  // A wait lives through a restart of the daemon.
  const looked = path.join(tmp, 'looked');
  const w = run(['wait', 'la-work', '--timeout', '300'], '', secondLook(looked));
  // ⚠ Not after so many seconds: with a disk that stood still its first look had no answer by then, and a server that is away at that one ends it, as it should.
  await until('its first look', () => fs.existsSync(looked), 60000);
  await stopDaemon(daemon);
  const down = await run(['show', 'la-work']);
  assert.equal(down.code, 2);
  assert.match(down.err, /Huginn is not answering on the server/);
  assert.equal((await run(['list', '--plain'])).code, 2);
  const ls = await run(['list', '--term', '100']);
  assert.equal(ls.code, 0);
  assert.match(ls.out, /^la-work: 1 windows \(created [^)]+\)$/m);
  assert.match(ls.err, /only the names are known/);
  assert.equal((await run(['list', '--json'])).code, 2);
  assert.match((await run(['send', 'la-work'], 'hello')).err, /Huginn is not answering/);
  await start();
  setState('la-work', 'idle');
  assert.equal((await w).code, 0);
});
