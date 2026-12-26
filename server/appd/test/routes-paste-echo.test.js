'use strict';
// A message to a Claude Code that has just been started, before its box is drawn, and to a shell that is alone in the pane
// (paste-echo.test.js), against a real daemon, tmux, terminal, `stty` and shells.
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
  // The daemon's tmux writes each call down first, and does what a test wants [after] it.
  fs.mkdirSync(path.join(tmp, 'noting'));
  const tmux = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(path.join(tmp, 'noting', 'tmux'), `#!/bin/sh
printf '%s\\n' "$*" >> ${tmp}/order
[ -e ${tmp}/after ] || exec ${tmux} "$@"
${tmux} "$@"; code=$?
. ${tmp}/after
exit $code
`, { mode: 0o755 });
  const logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  PORT = await freePortInBlock(29680, PORT);
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env, PATH: `${tmp}/noting:${process.env.PATH}`,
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
  const left = () => { try { return execFileSync('pgrep', ['-f', `${tmp}/bin/claude`], { encoding: 'utf8' }).trim(); } catch { return ''; } };
  await until('each stand-in has ended with its terminal', () => !left());
});

const api = async (method, what, body) => {
  const res = await fetch(`${BASE}/v1/sessions/${what}`, {
    method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, body: body && JSON.stringify(body),
  });
  return { status: res.status, ...await res.json() };
};
const post = (name, text) => api('POST', `${name}/keys`, { text, keys: ['Enter'] });
/**
 * What happens to a pane, in that order: each time that the daemon looks at it or types there, and what the stand-in and these
 * tests note. That tells here what is done at once, and no clock does: on a busy machine a look takes longer, but there are no
 * more of them. The daemon needs 4 to 17 then, and takes about a hundred in the eight seconds for which a message waits.
 */
const order = (name) => readOr(path.join(tmp, 'order')).split('\n').filter((l) => l.includes(`=${name}:`));
const note = (name, what) => fs.appendFileSync(path.join(tmp, 'order'), `=${name}: ${what}\n`);
const AT_ONCE = 40;
/** How often the daemon had looked at the pane since something was noted, when the sender of [s] was told. 0: that was not noted by then. */
function looksSince(s, what) {
  const from = s.order.indexOf(`=${s.name}: ${what}`);
  return from < 0 ? 0 : s.order.slice(from).filter((l) => /display-message|capture-pane/.test(l)).length;
}
function toldAtOnce(s, what) {
  const n = looksSince(s, what);
  assert.ok(n > 0 && n <= AT_ONCE, `${s.name}: told ${n} looks at the pane after '${what}'`);
}
/** Three at a time: each look at a pane in which a message waits goes through all processes, and the daemon's own limits go by the clock. */
async function few(todo) {
  const done = [];
  const next = todo.entries();
  await Promise.all([1, 2, 3].map(async () => { for (const [i, one] of next) done[i] = await one(); }));
  return done;
}
const RULE = '─'.repeat(78);
/** What an earlier run without a conversation has left on the screen that it shared with the shell. */
const OLD_BOX = `${RULE}\n❯ \n${RULE}\n  ? for shortcuts`;
/** And one that was killed: its cursor is out of sight, and in its frame, where the shell goes on. */
const KILLED = `printf '\\033[?25l%s\\n\\033[2A' '${OLD_BOX}'`;
/**
 * [text] sent to [run], the pane's own command or typed by hand at the bottom of a shell that has been used. That shell
 * is there afterwards, too, at its [prompt]. Without a [run] it is the stand-in, with its four times, and what its box
 * [holds]. Typed by a [short] name, it leaves nothing at the edge under the [oldBox] of an earlier run, or in the frame of one
 * that was [killed]. [ps0]: what the shell prints before it runs something. [meanwhile] is what the test does once the message waits, or its sender has been told, and
 * `did` what came of that; [by] is another way to send one. [within]: what is typed to run the file with that command in it some other way.
 */
async function sentOnce(suffix, { raw = 0, box = 'never', asks = '', ends = '', holds = '', byHand = false, short = false, within = null, oldBox = false, killed = false, run = null, text = TEXT, prompt = '$', ps0 = '', by = post, meanwhile = async () => { } }) {
  const name = `${PFX}-${suffix}`;
  const out = path.join(tmp, `${name}.out`);
  const cmd = run ? run(out)
    : `env HG_ECHO_OUT=${out} HG_ECHO_RAW_MS=${raw} HG_ECHO_BOX_MS=${box} HG_ECHO_ASK_MS=${asks} HG_ECHO_END_MS=${ends} HG_ECHO_HOLDS='${holds}' ${tmp}/bin/claude ${path.join(__dirname, 'fixtures', 'echo-claude.js')}`;
  fs.writeFileSync(path.join(tmp, suffix), cmd);
  const shell = `exec env PS0='${ps0}' PS1='${prompt} ' bash --noprofile --norc`;
  const used = `seq 60; ${oldBox ? `echo '${OLD_BOX}'; ` : ''}${killed ? `${KILLED}; ` : ''}${shell}`;
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', byHand ? '40' : '24', byHand ? used : `${cmd}; ${shell}`]);
  if (byHand) {
    await until('a prompt', () => (killed ? paneOf(name).includes(`\n${prompt} ─`) : lastRow(name) === prompt.split('\\n').pop()));
    sh(['send-keys', '-t', `=${name}:`, '-l', within ? within(`./${suffix}`) : short ? `. ./${suffix}` : cmd]);
    sh(['send-keys', '-t', `=${name}:`, 'Enter']);
  }
  await until(`${suffix}: the program`, () => fs.existsSync(`${out}.up`));
  const begun = Date.now();
  let told = null;
  note(name, 'sent');
  const answer = by(name, text).finally(() => { told = order(name); });
  answer.catch(() => { });                                                    // it is awaited below
  await until(`${name}: its message waits, or its sender is told`, async () => told || (await api('GET', `${name}/typing`)).blockedBy === 'starting');
  fs.writeFileSync(`${out}.waits`, '');
  const did = await meanwhile(name, out);
  return { name, out, did, ...await answer, order: told, took: Date.now() - begun, early: readOr(`${out}.early`),
    journal: () => readOr(path.join(tmp, 'daemon.log')).split('\n').filter((l) => l.includes(` ${name}: `)) };
}
/**
 * sentOnce, and again, twice at most, where a busy machine has used up a limit of the daemon's own. Over an earlier run's box
 * it takes a start for one for five seconds: what is typed into one as old as that says nothing. Nor does "still starting" after
 * the eight seconds for which a message waits, if what ends the wait was not there yet, or not for as many looks as that may take.
 */
async function sent(suffix, how) {
  for (let n = 1; ; n++) {
    const s = await sentOnce(n > 1 ? `${suffix}-${n}` : suffix, how);
    const tooOld = how.oldBox && Number((/: reads after (\d+) ms/.exec(order(s.name).join('\n')) || [])[1]) > 4_000;
    const tooLate = s.took >= 8_000 && /still starting/.test(s.error) && ['draws', 'asks', 'ends'].every((what) => looksSince(s, what) <= AT_ONCE);
    if (n > 2 || !(tooOld || tooLate)) return s;
  }
}
/** Once these, and no others, are the messages that the stand-in has been sent: it writes them down last. */
const gets = (s, all) => until('', () => readOr(s.out) === all).catch(() => assert.equal(readOr(s.out), all, s.name));
/** What a sender is told whose message has waited for a Claude Code that ends. No `reason` comes with it: an app may give a shell what it finds one for. */
const OVER = /not running in this session any more.* not typed/;
/** Lets the stand-in end, a while after its message has begun to wait. */
const ends = async (name, out) => { await wait(1_000); fs.writeFileSync(`${out}.end`, ''); };
/** Once the shell in this pane has run a line of ours: by then it has run whatever it was given before, and nothing stood at its prompt. */
async function shellRuns(name, prompt) {
  await until(`${name}: its prompt`, () => lastRow(name) === prompt.split('\\n').pop());
  sh(['send-keys', '-t', `=${name}:`, '-l', `touch ${tmp}/${name}.ran`]);
  sh(['send-keys', '-t', `=${name}:`, 'Enter']);
  await until(`${name}: a line at its prompt, and nothing before that`, () => fs.existsSync(`${tmp}/${name}.ran`));
}
const boxOf = (name) => typing.composerText(paneOf(name).split('\n'), { drawnOnly: true });
const lastRow = (name) => paneOf(name).trimEnd().split('\n').pop().trimEnd();
/** Sends [text] once the box is there. */
const drawn = async (name, text) => { await until(`${name}: its box`, () => boxOf(name) === ''); return post(name, text); };
/** When the echo goes off, and when the box is there, or a question. */
const STARTS = { echoes: [300, 600], quiet: [0, 600] };
/** One line, or several: a file is there if a shell has run it. */
const runs = (n, file) => (n ? `look at this:\ntouch ${tmp}/${file}\nand that is all` : `touch ${tmp}/${file}`);

test('it is typed into the box, once that is there, and sent, however Claude Code was started', async () => {
  await few(Object.entries(STARTS).flatMap(([how, [raw, box]]) => [false, true].flatMap((byHand) => [0, 1].map((lines) => async () => {
    const text = runs(lines, 'run');
    const s = await sent(`${how}${byHand ? '-hand' : ''}${lines ? '-lines' : ''}`, { raw, box, byHand, text });
    assert.deepEqual([s.early, s.delivered, s.submitted, boxOf(s.name), s.journal()], ['', true, true, '', []], s.name);
    await gets(s, `${text}\n`);
  }))));
});

const DRAFT = 'a sentence that somebody has not fin';
test('a phrase that ends the session waits for an empty box, also when that box has only just been drawn', async () => {
  const phrase = 'Commit your work and prepare to end.';
  const by = (name) => api('POST', `${name}/soft-end`, { force: true, auto: false, phrase });
  await few(Object.entries(STARTS).map(([how, [raw, box]]) => async () => {
    const s = await sent(`end-${how}`, { raw, box, holds: DRAFT, by });
    assert.deepEqual([s.status, s.delivered, s.blockedBy, readOr(s.out), boxOf(s.name)], [200, false, 'draft', '', DRAFT], s.name);
    sh(['send-keys', '-t', `=${s.name}:`, 'Enter']);                         // somebody sends what they have written
    await gets(s, `${DRAFT}\n${phrase}\n`);                                  // on its own
  }));
});

test('a message goes in behind what stands in that box, as ever, and its sender is told', async () => {
  await few(Object.entries(STARTS).map(([how, [raw, box]]) => async () => {
    const s = await sent(`into-${how}`, { raw, box, holds: DRAFT });
    assert.deepEqual([s.delivered, s.submitted, !!s.intoDraft], [true, true, true], s.name);
    await gets(s, `${DRAFT}${TEXT}\n`);
  }));
});

test('where Claude Code ends again the shell under it is given nothing, whatever its prompt, and the sender is told at once', async () => {
  const starts = { echoes: 'never', quiet: 0 };
  await few(Object.entries(starts).flatMap(([how, raw]) => ['❯', '$'].flatMap((prompt) => [false, true].map((byHand) => async () => {
    const s = await sent(`over-${how}-${prompt === '$' ? 'dollar' : 'caret'}${byHand ? '-hand' : ''}`,
      { raw, ends: 'told', byHand, prompt, text: runs(byHand === (prompt === '$'), 'run-over'), meanwhile: ends });
    assert.deepEqual([s.status, OVER.test(s.error), s.reason, s.early], [409, true, undefined, ''], `${s.name}: ${s.error}`);
    toldAtOnce(s, 'ends');
    await shellRuns(s.name, prompt);
  }))));
  assert.ok(!fs.existsSync(`${tmp}/run-over`), 'no shell has run it');
});

test('nor where its prompt begins with a space, or a blank line comes before what it runs, also under an earlier run\'s box, nor in the frame of one that was killed', async () => {
  const starts = { echoes: 'never', quiet: 0 };
  const prompts = { space: { prompt: ' $' }, row: { prompt: 'notes\\n  >' }, bar: { prompt: ' me@box  notes' }, blank: { prompt: ' $', ps0: '\\n' }, frame: { prompt: '$', killed: true } };
  const wrong = await few(Object.entries(starts).flatMap(([how, raw]) => Object.entries(prompts).flatMap(([what, at]) => [true, false].slice(0, what === 'space' ? 2 : 1).map((oldBox) => async () => {
    const s = await sent(`${what}-${how}${oldBox ? '-old' : ''}`, { ...at, raw, ends: 'told', byHand: true, short: true, oldBox, text: runs(0, 'run-space'), meanwhile: ends });
    const refused = s.status === 409 && OVER.test(s.error) && !s.reason;
    if (!refused || s.early) return [`${s.name}: ${s.status} ${s.error} (${s.reason}), read by it ${s.early}, at the end ${lastRow(s.name)}`];
    await shellRuns(s.name, at.prompt);
    return [];
  }))));
  assert.deepEqual(wrong.flat(), []);
  assert.ok(!fs.existsSync(`${tmp}/run-space`), 'no shell has run it');
});

test('while a message waits for the box it can be deleted or reworded, by the id that a second press of Send is told', async () => {
  const change = (action, body) => async (name, out) => {
    await wait(1_000);
    const { duplicate, sendId } = await post(name, TEXT);
    const { ok, result } = await api('POST', `${name}/queued/${sendId}/${action}`, body);
    fs.writeFileSync(`${out}.box`, '');
    return [duplicate, ok, result];
  };
  const [deleted, reworded] = await Promise.all([
    sent('change-delete', { raw: 300, box: 'told', meanwhile: change('delete') }),
    sent('change-edit', { box: 'told', meanwhile: change('edit', { text: 'the first thing, in other words' }) }),
  ]);
  assert.deepEqual([deleted.did, reworded.did], [[true, true, 'deleted'], [true, true, 'edited']]);
  assert.deepEqual([deleted.status, /deleted before it was typed/.test(deleted.error)], [410, true], deleted.error);
  assert.equal(reworded.delivered, true, reworded.error);
  await gets(reworded, 'the first thing, in other words\n');
  assert.equal((await post(deleted.name, 'the next one')).delivered, true);
  await gets(deleted, 'the next one\n');
});

test('a shell command waits for the box, too, also under an earlier run\'s, and nothing of it is typed before that', async () => {
  const by = (name, text) => api('POST', `${name}/keys`, { text, shell: true });
  await few(Object.entries(STARTS).flatMap(([how, [raw, box]]) => [false, true].map((oldBox) => async () => {
    const s = await sent(`shell-${how}${oldBox ? '-old' : ''}`, { raw, box, byHand: true, short: true, oldBox, prompt: oldBox ? ' $' : '$', text: 'touch notes', by });
    assert.deepEqual([s.status, s.delivered, s.submitted, s.early], [200, true, true, ''], `${s.name}: ${s.error}`);
    await gets(s, '!touch notes\n');
    assert.equal((await post(s.name, TEXT)).delivered, true, `${s.name}: the message after it`);
    await gets(s, `!touch notes\n${TEXT}\n`);
  })));
});

test('where Claude Code ends while a message is being typed, the answer says that a shell is left, and that the message was typed; what is refused for shell mode says neither', async () => {
  const s = await sent('as-typed', { box: 0, ends: 'typed', byHand: true, prompt: '❯', text: runs(0, 'run-as-typed'), by: drawn });
  assert.deepEqual([s.status, /stopped running in this session/.test(s.error), s.reason, s.typed], [409, true, 'shell', true], `${s.name}: ${s.error}`);
  await shellRuns(s.name, '❯');
  assert.ok(!fs.existsSync(`${tmp}/run-as-typed`), 'no shell has run it');
  const mode = await sent('mode', { box: 0, by: drawn });
  const bang = await post(mode.name, '!touch notes');
  sh(['send-keys', '-t', `=${mode.name}:`, '-l', '!']);
  await until(`${mode.name}: shell mode`, () => paneOf(mode.name).includes('! for shell mode'));
  const inMode = await post(mode.name, `${TEXT} too`);
  assert.deepEqual([bang, inMode].map((r) => [r.status, /shell mode/.test(r.error), r.reason, r.typed]), [[409, true, undefined, undefined], [409, true, undefined, undefined]], JSON.stringify([bang, inMode]));
});

test('where a start asks something first, the message is held as soon as that is up, and goes in once it is answered', async () => {
  await few(Object.entries(STARTS).map(([how, [raw, asks]]) => async () => {
    const s = await sent(`asks-${how}`, { raw, asks, byHand: how === 'quiet' });
    assert.deepEqual([s.status, s.delivered, s.queued, s.blockedBy, s.journal()], [200, false, 1, 'trust', []], `${s.name}: ${s.error}`);
    toldAtOnce(s, 'asks');
    sh(['send-keys', '-t', `=${s.name}:`, 'Enter']);
    await gets(s, `${TEXT}\n`);
    assert.deepEqual([readOr(`${s.out}.early`), boxOf(s.name)], ['', ''], s.name);
  }));
});

test('a question that comes up right after the queue has looked at the pane holds the message, too', async () => {
  for (let n = 1, looks = ''; !looks.startsWith('queue asks send queue'); n++) {
    assert.ok(n < 4, `who has looked at the pane, and when that asked: ${looks}`);
    const name = `${PFX}-between-${n}`;
    const out = path.join(tmp, `${name}.out`);
    // The first picture of that pane comes back once the question is up, and does not show it.
    fs.writeFileSync(path.join(tmp, 'after'), `case "$*" in *capture-pane*=${name}:*) [ -e ${out}.ask ] || { touch ${out}.ask; until [ -e ${out}.asked ]; do sleep 0.05; done; };; esac\n`);
    const s = await sentOnce(`between-${n}`, { asks: 'told', byHand: true });
    fs.rmSync(path.join(tmp, 'after'));
    assert.deepEqual([s.status, s.delivered, s.queued, s.blockedBy, s.early], [200, false, 1, 'trust', ''], `${name}: ${s.error}`);
    sh(['send-keys', '-t', `=${name}:`, 'Enter']);
    await gets(s, `${TEXT}\n`);
    // Now and then the daemon looks at each pane for something else.
    looks = s.order.filter((l) => /capture-pane|: asks$/.test(l)).map((l) => (/: asks$/.test(l) ? 'asks' : /display-message/.test(l) ? 'send' : 'queue')).join(' ');
  }
});

test('a question that ended with Claude Code holds nothing back where a shell is left, neither what has waited for its answer nor what is sent then', async () => {
  await few(['❯', '➜', '$'].map((prompt, i) => async () => {
    const s = await sent(`asked-${i}`, { asks: 300, ends: 'told', byHand: true, prompt, text: runs(0, 'run-asked') });
    assert.deepEqual([s.status, s.delivered, s.queued, s.blockedBy], [200, false, 1, 'trust'], `${s.name}: ${s.error}`);
    fs.writeFileSync(`${s.out}.end`, '');
    await until(`${s.name}: nobody waits`, async () => (await api('GET', `${s.name}/typing`)).queued === 0);
    const { lastError } = await api('GET', `${s.name}/typing`);
    const next = await post(s.name, runs(1, 'run-asked'));
    assert.deepEqual([lastError, next.status, next.error, next.reason], [next.error, 409, typing.submitRefusal({ shell: true }), 'shell'], s.name);
    await shellRuns(s.name, prompt);
  }));
  assert.ok(!fs.existsSync(`${tmp}/run-asked`), 'no shell has run it');
});

test('with no box after eight seconds nothing is typed, and the sender is told, whoever waits behind; nor has the shell anything to run when that program ends', async () => {
  const starts = { echoes: 'never', quiet: 0 };
  await few(Object.entries(starts).map(([how, raw]) => async () => {
    const meanwhile = async (name) => [await post(name, runs(1, 'run-late')), await post(name, runs(0, 'run-late'))];
    const s = await sentOnce(`none-${how}`, { raw, ends: 'told', byHand: true, text: `${runs(1, 'run-late')}, first`, meanwhile });
    assert.deepEqual([s.status, /still starting in this session.* not typed/.test(s.error), s.reason], [409, true, undefined], `${s.name}: ${s.error}`);
    // It looks at the pane every 50 ms: more often than this it cannot in eight seconds.
    assert.ok(s.took >= 8_000 && looksSince(s, 'sent') < 165, `${s.name}: told after ${s.took} ms, and ${looksSince(s, 'sent')} looks at the pane`);
    assert.deepEqual(s.did.map((b) => [b.status, b.delivered]), [[200, false], [200, false]], s.name);
    fs.writeFileSync(`${s.out}.end`, '');
    await until(`${s.name}: nobody waits`, async () => (await api('GET', `${s.name}/typing`)).queued === 0);
    await shellRuns(s.name, '$');
    assert.equal(readOr(`${s.out}.early`), '', s.name);
  }));
  assert.ok(!fs.existsSync(`${tmp}/run-late`), 'no shell has run it');
});

test('a Claude Code with something else on its screen, and another program with the echo on, get it at once', async () => {
  const got = await Promise.all([
    sent('other', { box: 'other' }),
    sent('cat', { run: (out) => `touch ${out}.up; exec cat > ${out}` }),
  ]);
  for (const s of got) {
    assert.deepEqual([s.delivered, s.journal()], [true, []], s.name);
    await gets(s, `${TEXT}\n`);
    toldAtOnce(s, 'sent');
  }
});

test('to a shell that is alone in the pane nothing is typed, whatever its prompt looks like; what the Screen tab types there still runs', async () => {
  const installed = (shell) => { try { return !!execFileSync('sh', ['-c', `command -v ${shell}`]); } catch { return false; } };
  const shells = Object.entries({ bash: '--noprofile --norc', dash: '', zsh: '-f', ksh: '' }).filter(([shell]) => installed(shell));
  const wrong = await few(shells.flatMap(([shell, args]) => ['$', '❯', '~ ❯', '➜', ' me@box  notes'].map((prompt, i) => async () => {
    const name = `${PFX}-bare-${shell}-${i}`;
    sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', `${i % 2 ? `seq 60; echo '${OLD_BOX}'; ` : ''}exec env PS1='${prompt} ' ${shell} ${args}`]);
    await until(`${name}: its prompt`, () => lastRow(name) === prompt);
    const file = `run-bare-${shell}-${i}`;
    const said = [];
    for (const how of [{ text: runs(0, file), keys: ['Enter'] }, { text: runs(1, file), keys: ['Enter'] }, { text: `touch ${tmp}/${file} now`, shell: true }]) {
      const s = await api('POST', `${name}/keys`, how);
      const refused = s.status === 409 && s.error === typing.submitRefusal({ shell: true }) && s.reason === 'shell' && !('typed' in s);
      if (!refused || lastRow(name) !== prompt) said.push(`${name}: ${JSON.stringify(s)}, at the end ${lastRow(name)}`);
    }
    const journal = readOr(path.join(tmp, 'daemon.log')).split('\n').filter((l) => l.includes(` ${name}: refusing to submit into a shell prompt`)).length;
    if (journal !== 3) said.push(`${name}: ${journal} lines in the journal`);
    if (said.length) return said;
    await api('POST', `${name}/keys`, { text: `touch ${tmp}/${file}-screen` });
    await api('POST', `${name}/keys`, { keys: ['Enter'] });
    await until(`${name}: what the Screen tab typed`, () => fs.existsSync(`${tmp}/${file}-screen`));
    // By then the shell has run whatever was typed before that.
    return fs.existsSync(`${tmp}/${file}`) ? [`${name}: a shell has run it`] : [];
  })));
  assert.deepEqual(wrong.flat(), []);
});

test('a Claude Code that a shell waits for gets its message, starting or not', async () => {
  const ways = {
    'a wrapper': (file) => `bash ${file}`,
    npx: (file) => `node -e "require('child_process').spawnSync('sh', ['${file}'], { stdio: 'inherit' })"`,
    'a subshell': (file) => `(. ${file}; true)`,
    'no job control': (file) => `set +m; . ${file}`,
    ssh: (file) => `(exec -a ssh script -qec 'sh ${file}' /dev/null)`,
  };
  await few(Object.entries(ways).flatMap(([way, within]) => [true, false].slice(0, way === 'ssh' ? 1 : 2).map((up) => async () => {
    const s = await sent(`${way.replaceAll(' ', '-')}${up ? '' : '-starts'}`, { byHand: true, prompt: '❯', within, ...(up ? { box: 0, by: drawn } : { raw: 300, box: 600 }) });
    assert.deepEqual([s.status, s.delivered, s.early, s.journal()], [200, true, '', []], `${s.name}: ${s.error}`);
    await gets(s, `${TEXT}\n`);
  })));
});
