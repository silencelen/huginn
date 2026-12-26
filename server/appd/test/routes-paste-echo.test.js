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
/** Once the message waits for the box, and for a while. */
const waitedFor = async (name) => {
  await until(`${name}: its message waits`, async () => (await api('GET', `${name}/typing`)).blockedBy === 'starting');
  await wait(1_000);
};
const RULE = '─'.repeat(78);
/** What an earlier run without a conversation has left on the screen that it shared with the shell. */
const OLD_BOX = `${RULE}\n❯ \n${RULE}\n  ? for shortcuts`;
/**
 * [text] sent to [run], the pane's own command or typed by hand at the bottom of a shell that has been used. That shell
 * is there afterwards, too, at its [prompt]. Without a [run] it is the stand-in, with its four times, and what its box
 * [holds]. Typed by a [short] name, it leaves nothing at the edge under the [oldBox] of an earlier run. [ps0]: what the shell
 * prints before it runs something. [meanwhile] is what the test does while the message is on its way; [by] is another way to send one.
 * [within]: what is typed to run the file with that command in it some other way.
 */
async function sent(suffix, { raw = 0, box = 'never', asks = '', ends = '', holds = '', byHand = false, short = false, within = null, oldBox = false, run = null, text = TEXT, prompt = '$', ps0 = '', by = post, meanwhile = async () => { } }) {
  const name = `${PFX}-${suffix}`;
  const out = path.join(tmp, `${suffix}.out`);
  const cmd = run ? run(out)
    : `env HG_ECHO_OUT=${out} HG_ECHO_RAW_MS=${raw} HG_ECHO_BOX_MS=${box} HG_ECHO_ASK_MS=${asks} HG_ECHO_END_MS=${ends} HG_ECHO_HOLDS='${holds}' ${tmp}/bin/claude ${path.join(__dirname, 'fixtures', 'echo-claude.js')}`;
  fs.writeFileSync(path.join(tmp, suffix), cmd);
  const shell = `exec env PS0='${ps0}' PS1='${prompt} ' bash --noprofile --norc`;
  const used = `seq 60; ${oldBox ? `echo '${OLD_BOX}'; ` : ''}${shell}`;
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', byHand ? '40' : '24', byHand ? used : `${cmd}; ${shell}`]);
  if (byHand) {
    await until('a prompt', () => lastRow(name) === prompt.split('\\n').pop());
    sh(['send-keys', '-t', `=${name}:`, '-l', within ? within(`./${suffix}`) : short ? `. ./${suffix}` : cmd]);
    sh(['send-keys', '-t', `=${name}:`, 'Enter']);
  }
  await until(`${suffix}: the program`, () => fs.existsSync(`${out}.up`));
  const begun = Date.now();
  const answer = by(name, text);
  fs.writeFileSync(`${out}.sent`, '');
  await meanwhile(name, out);
  return { name, out, ...await answer, took: Date.now() - begun, early: readOr(`${out}.early`),
    journal: () => readOr(path.join(tmp, 'daemon.log')).split('\n').filter((l) => l.includes(` ${name}: `)) };
}
const boxOf = (name) => typing.composerText(paneOf(name).split('\n'), { drawnOnly: true });
const lastRow = (name) => paneOf(name).trimEnd().split('\n').pop().trimEnd();
/** One line, or several: a file is there if a shell has run it. */
const runs = (n, file) => (n ? `look at this:\ntouch ${tmp}/${file}\nand that is all` : `touch ${tmp}/${file}`);

test('it is typed into the box, once that is there, and sent, however Claude Code was started', async () => {
  // Each time is long enough to find the terminal so on a busy machine.
  const starts = { echoes: [1_500, 1_800], quiet: [0, 1_500] };
  await Promise.all(Object.entries(starts).flatMap(([how, [raw, box]]) => [false, true].flatMap((byHand) => [0, 1].map(async (lines) => {
    const text = runs(lines, 'run');
    const s = await sent(`${how}${byHand ? '-hand' : ''}${lines ? '-lines' : ''}`, { raw, box, byHand, text });
    assert.deepEqual([s.early, s.delivered, s.submitted, readOr(s.out), boxOf(s.name), s.journal()], ['', true, true, `${text}\n`, '', []], s.name);
  }))));
});

const DRAFT = 'a sentence that somebody has not fin';
test('a phrase that ends the session waits for an empty box, also when that box has only just been drawn', async () => {
  const phrase = 'Commit your work and prepare to end.';
  const by = (name) => api('POST', `${name}/soft-end`, { force: true, auto: false, phrase });
  await Promise.all(Object.entries({ echoes: [1_500, 1_800], quiet: [0, 1_500] }).map(async ([how, [raw, box]]) => {
    const s = await sent(`end-${how}`, { raw, box, holds: DRAFT, by });
    assert.deepEqual([s.status, s.delivered, s.blockedBy, readOr(s.out), boxOf(s.name)], [200, false, 'draft', '', DRAFT], s.name);
    sh(['send-keys', '-t', `=${s.name}:`, 'Enter']);                         // somebody sends what they have written
    await until(`${s.name}: the phrase, on its own`, () => readOr(s.out) === `${DRAFT}\n${phrase}\n`);
  }));
});

test('a message goes in behind what stands in that box, as ever, and its sender is told', async () => {
  await Promise.all(Object.entries({ echoes: [1_500, 1_800], quiet: [0, 1_500] }).map(async ([how, [raw, box]]) => {
    const s = await sent(`into-${how}`, { raw, box, holds: DRAFT });
    assert.deepEqual([s.delivered, s.submitted, !!s.intoDraft, readOr(s.out)], [true, true, true, `${DRAFT}${TEXT}\n`], s.name);
  }));
});

test('where Claude Code ends again the shell under it is given nothing, whatever its prompt, and the sender is told at once', async () => {
  const starts = { echoes: 'never', quiet: 0 };
  await Promise.all(Object.entries(starts).flatMap(([how, raw]) => ['❯', '$'].flatMap((prompt) => [false, true].map(async (byHand) => {
    let ended = 0;
    const meanwhile = async (name, out) => { await waitedFor(name); fs.writeFileSync(`${out}.end`, ''); ended = Date.now(); };
    const s = await sent(`over-${how}-${prompt === '$' ? 'dollar' : 'caret'}${byHand ? '-hand' : ''}`,
      { raw, ends: 'told', byHand, prompt, text: runs(byHand === (prompt === '$'), 'run-over'), meanwhile });
    assert.deepEqual([s.status, /not running in this session any more.* not typed/.test(s.error)], [409, true], `${s.name}: ${s.error}`);
    assert.ok(Date.now() - ended < 4_000, `${s.name}: told ${Date.now() - ended} ms after that`);
    assert.deepEqual([lastRow(s.name), s.early], [prompt, ''], s.name);
  }))));
  assert.ok(!fs.existsSync(`${tmp}/run-over`), 'no shell has run it');
});

test('nor where its prompt begins with a space, or a blank line comes before what it runs, also under an earlier run\'s box', async () => {
  const starts = { echoes: 'never', quiet: 0 };
  const prompts = { space: { prompt: ' $' }, row: { prompt: 'notes\\n  >' }, bar: { prompt: ' me@box  notes' }, blank: { prompt: ' $', ps0: '\\n' } };
  const wrong = await Promise.all(Object.entries(starts).flatMap(([how, raw]) => Object.entries(prompts).flatMap(([what, at]) => [true, false].slice(0, what === 'space' ? 2 : 1).map(async (oldBox) => {
    const s = await sent(`${what}-${how}${oldBox ? '-old' : ''}`, { ...at, raw, ends: 'told', byHand: true, short: true, oldBox, text: runs(0, 'run-space'),
      meanwhile: async (name, out) => { await waitedFor(name); fs.writeFileSync(`${out}.end`, ''); } });
    const refused = s.status === 409 && /not running in this session any more.* not typed/.test(s.error);
    return refused && !s.early && lastRow(s.name) === at.prompt.split('\\n').pop() ? [] : [`${s.name}: ${s.status} ${s.error}, read by it ${s.early}, at the end ${lastRow(s.name)}`];
  }))));
  assert.deepEqual(wrong.flat(), []);
  assert.ok(!fs.existsSync(`${tmp}/run-space`), 'no shell has run it');
});

test('while a message waits for the box it can be deleted or reworded, by the id that a second press of Send is told', async () => {
  const change = (action, body) => async (name) => {
    await waitedFor(name);
    const { duplicate, sendId } = await post(name, TEXT);
    const { ok, result } = await api('POST', `${name}/queued/${sendId}/${action}`, body);
    assert.deepEqual([duplicate, ok, result], [true, true, `${action}${action.endsWith('e') ? 'd' : 'ed'}`], name);
  };
  const [deleted, reworded] = await Promise.all([
    sent('change-delete', { raw: 1_000, box: 4_000, meanwhile: change('delete') }),
    sent('change-edit', { box: 4_000, meanwhile: change('edit', { text: 'the first thing, in other words' }) }),
  ]);
  assert.deepEqual([deleted.status, /deleted before it was typed/.test(deleted.error), readOr(deleted.out)], [410, true, ''], deleted.error);
  assert.deepEqual([reworded.delivered, readOr(reworded.out)], [true, 'the first thing, in other words\n'], reworded.error);
  assert.equal((await post(deleted.name, 'the next one')).delivered, true);
  assert.equal(readOr(deleted.out), 'the next one\n');
});

test('a shell command waits for the box, too, also under an earlier run\'s, and nothing of it is typed before that', async () => {
  const by = (name, text) => api('POST', `${name}/keys`, { text, shell: true });
  await Promise.all(Object.entries({ echoes: [1_500, 1_800], quiet: [0, 1_500] }).flatMap(([how, [raw, box]]) => [false, true].map(async (oldBox) => {
    const s = await sent(`shell-${how}${oldBox ? '-old' : ''}`, { raw, box, byHand: true, short: true, oldBox, prompt: oldBox ? ' $' : '$', text: 'touch notes', by });
    assert.deepEqual([s.status, s.delivered, s.submitted, s.early, readOr(s.out)], [200, true, true, '', '!touch notes\n'], `${s.name}: ${s.error}`);
    const next = await post(s.name, TEXT);
    assert.deepEqual([next.delivered, readOr(s.out)], [true, `!touch notes\n${TEXT}\n`], `${s.name}: the message after it`);
  })));
});

test('where a start asks something first, the message is held as soon as that is up, and goes in once it is answered', async () => {
  await Promise.all(Object.entries({ echoes: [1_500, 1_800], quiet: [0, 1_500] }).map(async ([how, [raw, asks]]) => {
    const s = await sent(`asks-${how}`, { raw, asks, byHand: how === 'quiet' });
    assert.deepEqual([s.status, s.delivered, s.queued, s.blockedBy, s.early, s.journal()], [200, false, 1, 'trust', '', []], `${s.name}: ${s.error}`);
    assert.ok(s.took < 6_000, `${s.name}: told after ${s.took} ms`);
    sh(['send-keys', '-t', `=${s.name}:`, 'Enter']);
    await until(`${s.name}: its message`, () => readOr(s.out));
    assert.deepEqual([s.early, readOr(s.out), boxOf(s.name)], ['', `${TEXT}\n`, ''], s.name);
  }));
});

test('with no box after eight seconds nothing is typed, and the sender is told, whoever waits behind; nor has the shell anything to run when that program ends', async () => {
  const starts = { echoes: 'never', quiet: 0 };
  await Promise.all(Object.entries(starts).map(async ([how, raw]) => {
    const behind = [];
    const meanwhile = async (name) => { await waitedFor(name); for (const n of [1, 0]) behind.push(await post(name, runs(n, 'run-late'))); };
    const s = await sent(`none-${how}`, { raw, ends: 'told', byHand: true, text: `${runs(1, 'run-late')}, first`, meanwhile });
    assert.deepEqual([s.status, /still starting in this session.* not typed/.test(s.error)], [409, true], `${s.name}: ${s.error}`);
    assert.ok(s.took >= 8_000 && s.took < 12_000, `${s.name}: told after ${s.took} ms`);
    assert.deepEqual(behind.map((b) => [b.status, b.delivered]), [[200, false], [200, false]], s.name);
    fs.writeFileSync(`${s.out}.end`, '');
    await until(`${s.name}: its prompt, and nobody waits`, async () => lastRow(s.name) === '$' && (await api('GET', `${s.name}/typing`)).queued === 0);
    assert.deepEqual([lastRow(s.name), s.early], ['$', ''], s.name);
  }));
  assert.ok(!fs.existsSync(`${tmp}/run-late`), 'no shell has run it');
});

test('a Claude Code with something else on its screen, and another program with the echo on, get it at once', async () => {
  const got = await Promise.all([
    sent('other', { box: 'other' }),
    sent('cat', { run: (out) => `touch ${out}.up; exec cat > ${out}` }),
  ]);
  for (const s of got) {
    await until(`${s.name}: its line`, () => readOr(s.out).endsWith('\n'));
    assert.deepEqual([s.delivered, readOr(s.out), s.journal()], [true, `${TEXT}\n`, []], s.name);
    assert.ok(s.took < 4_000, `${s.name}: after ${s.took} ms`);
  }
});

test('to a shell that is alone in the pane nothing is typed, whatever its prompt looks like; what the Screen tab types there still runs', async () => {
  const installed = (shell) => { try { return !!execFileSync('sh', ['-c', `command -v ${shell}`]); } catch { return false; } };
  const shells = Object.entries({ bash: '--noprofile --norc', dash: '', zsh: '-f', ksh: '' }).filter(([shell]) => installed(shell));
  const wrong = await Promise.all(shells.flatMap(([shell, args]) => ['$', '❯', '~ ❯', '➜', ' me@box  notes'].map(async (prompt, i) => {
    const name = `${PFX}-bare-${shell}-${i}`;
    sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', `${i % 2 ? `seq 60; echo '${OLD_BOX}'; ` : ''}exec env PS1='${prompt} ' ${shell} ${args}`]);
    await until(`${name}: its prompt`, () => lastRow(name) === prompt);
    const file = `run-bare-${shell}-${i}`;
    const said = [];
    for (const how of [{ text: runs(0, file), keys: ['Enter'] }, { text: runs(1, file), keys: ['Enter'] }, { text: `touch ${tmp}/${file} now`, shell: true }]) {
      const s = await api('POST', `${name}/keys`, how);
      if (s.status !== 409 || s.error !== typing.submitRefusal({ shell: true }) || lastRow(name) !== prompt) said.push(`${name}: ${s.status} ${s.error}, at the end ${lastRow(name)}`);
    }
    const journal = readOr(path.join(tmp, 'daemon.log')).split('\n').filter((l) => l.includes(` ${name}: refusing to submit into a shell prompt`)).length;
    if (journal !== 3) said.push(`${name}: ${journal} lines in the journal`);
    await wait(300);
    if (fs.existsSync(`${tmp}/${file}`)) said.push(`${name}: a shell has run it`);
    if (said.length) return said;
    await api('POST', `${name}/keys`, { text: `touch ${tmp}/${file}-screen` });
    await api('POST', `${name}/keys`, { keys: ['Enter'] });
    await until(`${name}: what the Screen tab typed`, () => fs.existsSync(`${tmp}/${file}-screen`));
    return said;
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
  const drawn = async (name, text) => { await until(`${name}: its box`, () => boxOf(name) === ''); return post(name, text); };
  await Promise.all(Object.entries(ways).flatMap(([way, within]) => [true, false].slice(0, way === 'ssh' ? 1 : 2).map(async (up) => {
    const s = await sent(`${way.replaceAll(' ', '-')}${up ? '' : '-starts'}`, { byHand: true, prompt: '❯', within, ...(up ? { box: 1, by: drawn } : { raw: 1_500, box: 1_800 }) });
    assert.deepEqual([s.status, s.delivered, s.early, readOr(s.out), s.journal()], [200, true, '', `${TEXT}\n`, []], `${s.name}: ${s.error}`);
  })));
});
