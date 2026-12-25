'use strict';
// A message to a Claude Code that has just been started, before its box is drawn. For the first moments its terminal is
// as the shell left it, and shows by itself what is typed: that is no sign that anything has read it. Its Enter comes
// after the box all the same. In memory: the daemon's own send (lifted out of huginn-appd.js) over a stand-in for tmux,
// /proc and `stty`, with a clock that goes on with each thing the daemon does. routes-paste-echo.test.js has a real terminal.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { lift } = require('./appd-lift');
const typing = require('../lib/typing');
const runtimeLib = require('../lib/runtime');

const TEXT = 'the first thing I typed';
const RULE = '─'.repeat(78);
/** Claude Code 2.1.355: ms from its start until the echo goes off, and until it draws: its first screen of all, then its box. */
const STARTS = {
  'its first of all, from memory': [30, 202], 'its first of all, from the disk': [133, 342], 'its first of all, at worst': [172, 553],
  'from memory': [50, 360], 'at worst': [80, 520], 'one that echoes until it draws': [1_500, 1_500],
};
/** What the screen shows above it: nothing where the pane was made for it, else what was there when it was started by hand. */
const SCREENS = {
  'a new pane': [],
  'an earlier run': ['❯ What is in the notes?', '', '● Two lists.', '', '$ claude', ''],
  'the same message, from an earlier run': [`❯ ${TEXT}`, '', '● Done.', '', '$ claude', ''],
  'a shell whose prompt is a caret': ['~/garden-shed', '❯ claude', ''],
  'an earlier run\'s box': ['● Two lists.', '', RULE, '❯ ', RULE, '  ? for shortcuts', '', 'Resume this session with:', 'claude --resume 0b5c', '$ claude', ''],
  'the box of one that was killed, with the message in it': ['● Two lists.', '', RULE, `❯ ${TEXT}`, RULE, '  ? for shortcuts', 'Killed', '$ claude', ''],
};

/** How a start can end again within seconds: with what was typed read, or, without a look at the terminal, not. */
const ENDS = {
  'a folder that is not to be trusted': { echo: 133, ends: 1_300 },
  'a conversation that is not there': { echo: 133, ends: 900, says: 'No conversation found with session ID: 0b5c' },
  'nothing to go on with': { echo: 133, ends: 800, says: 'No conversation found to continue' },
  'a worktree that cannot be made': { echo: 133, ends: 1_000, says: 'Error creating worktree: not a trusted folder' },
  'its version': { echo: Infinity, ends: 60, says: '2.1.355 (Claude Code)' },
  'an option it does not know': { echo: Infinity, ends: 300, says: "error: unknown option '--no-such-option'" },
};

const QUESTION = [RULE, ' Trust this folder?', '', ' │ /srv/garden-shed', '', ' Files here can run code without asking.', '', ' ❯ No, exit', '   Yes, I trust this folder', '',
  ' enter to confirm · esc to cancel'];
const rows = (n) => Array.from({ length: n }, (_, i) => `step ${i} of the build`).join('\n');

let p;                                                         // the pane at hand
function pass(ms) {
  p.now += ms;
  if (p.line === null && p.now >= p.ends) {
    // What nobody has read the shell reads: it runs each whole line at once, and the last one stands at its prompt.
    const left = p.ends < p.echo ? p.early.split(/[\r\n]/) : [''];
    p.ran.push(...left.slice(0, -1).filter(Boolean));
    p.line = left.at(-1);
  } else if (p.typed === null && !p.asks && p.now >= p.box) p.typed = p.keeps ? p.early.replace(/\r/g, '') : '';
}
function arrives(text) {
  const enters = (to, done) => { for (const part of text.split(/(\r)/)) if (part === '\r') { if (p[to]) done.push(p[to]); p[to] = ''; } else p[to] += part; };
  if (p.line !== null) enters('line', p.ran);
  else if (p.typed !== null) {
    enters('typed', p.submitted);
    // A long paste into its box Claude Code shows as this.
    const more = text.split('\n').length - 1;
    p.marker = text.length > 800 || more > 2 ? `[Pasted text #1${more ? ` +${more} lines` : ''}]` : null;
  }
  else if (p.asks && p.now >= p.box) { if (text === '\r') p.answered += 1; }
  else {
    // Of a line that nobody reads yet a terminal keeps 4094 bytes.
    p.early += p.now < p.echo ? text.replace(/[^\r\n]+/g, (line) => line.slice(0, 4094)) : text;
    if (p.now < p.echo || p.shows) p.shown += text.replace(/\r/g, '\n');
  }
}
const wrapped = (text, width) => text.split('\n').flatMap((l) => l.match(new RegExp(`.{1,${width}}`, 'g')) || ['']);
const picture = () => [...p.above, ...wrapped(p.shown, 80), ...(p.line !== null ? [p.says, ...wrapped(`${p.prompt}${p.line}`, 80)] : p.now < p.box ? []
  : p.asks || ['', RULE, ...wrapped(p.marker || p.typed, 76).map((l, i) => `${i ? '  ' : '❯ '}${l}`), RULE, '  ? for shortcuts'])].map((l) => l.trimEnd()).slice(-30);
const answer = (stdout) => ({ err: null, stdout, stderr: '' });
async function run(cmd, args, { timeout = 10_000 } = {}) {
  pass(2);
  if (cmd === 'stty') {
    p.reads += 1;
    if (p.stty === 'hangs') { pass(timeout); return { err: new Error('timed out'), stdout: '', stderr: '' }; }
    if (p.stty === 'fails') return { err: new Error('exit 1'), stdout: '', stderr: 'stty: No such file or directory' };
    return answer(`speed 38400 baud; rows 24; columns 80; line = 0;\nisig ${p.now < p.echo ? 'icanon iexten echo echoe' : '-icanon -iexten -echo -echoe'} echok -echonl\n`);
  }
  if (args[0] === 'capture-pane') { const text = `${picture().join('\n')}\n`; pass(3); return answer(text); }
  if (args[0] === 'paste-buffer') { p.pasted.push(p.now); arrives(p.buffer); }
  if (args[0] === 'send-keys') { assert.equal(args.at(-1), 'Enter'); p.enters.push(p.now); arrives('\r'); }
  if (args[0] === 'display-message') {
    const facts = { session_name: 's', alternate_on: 0, session_created: 1_700_000_000, pane_pid: 100, cursor_x: 0, cursor_y: 0 };
    return answer(`${args.find((a) => a.includes('#{')).replace(/#\{(\w+)\}/g, (_, k) => facts[k])}\n`);
  }
  return answer('');
}
// The login shell has the pane, and the program is its child, in front as long as it runs.
const processes = () => ({ 100: ['bash', 1], ...(p.line === null ? { 101: [p.now < p.born ? 'bash' : p.name, 100] } : {}) });
const { fns } = lift(['sendTextToPane', 'pasteOnce', 'waitForPasteToLand', 'recoverLostPaste', 'enterAfterLook', 'heldResult', 'confirmSubmitted', 'capturePaneLines',
  'echoesForClaude', 'leftToShell', 'newBoxOn', 'paneNow', 'paneReader', 'readsTerminal', 'processNow', 'isLoginShell'], {
  typing, runtimeLib, path, process, run, sleep: async (ms) => { pass(ms); },
  runStdin: async (_, __, text) => { pass(2); p.buffer = text; return answer(''); },
  procParents: () => new Map(Object.entries(processes()).map(([pid, [, ppid]]) => [Number(pid), { ppid, start: '5000' }])),
  fs: {
    readlinkSync: () => '/dev/pts/7', readdirSync: () => ['0', '1', '2'],
    readFileSync: (file) => {
      const [, , pid, what] = file.split('/');
      const [comm, parent] = processes()[pid];
      const front = p.line === null ? 101 : 100;
      if (what === 'stat') return `${pid} (${comm}) S ${parent} ${front} 100 7 ${front} ${Array(13).fill(0).join(' ')} 5000 0`;
      return what === 'cmdline' ? `${comm}\0` : 'SHELL=/bin/bash\0';
    },
  },
  Date: class extends Date { static now() { return 1_700_000_000_000 + p.now; } },
  rememberPaste: () => { }, notePasteOutcome: () => { }, log: (l) => p.journal.push(l),
}, { constants: ['PASTE_BEAT_MS'] });

/**
 * [text] sent [at] ms after a program was started in the pane, and all that comes of it. The program's terminal echoes
 * until [echo], and its box is drawn at [box], or in its place what it [asks]. What came before the box stands in it then
 * without its Enter, or is lost ([keeps] false). [shows]: it shows what is typed itself, with the echo off. [stty]:
 * 'flags', 'fails' or 'hangs'. Until [born] it is a script that only then becomes that program. At [ends] it is over: it
 * [says] why, and the shell is at its [prompt].
 */
async function sent({ text = TEXT, at = 0, born = 0, echo, box = Infinity, name = 'claude', keeps = true, shows = false, above = [], stty = 'flags', asks = null, ends = Infinity, says = '', prompt = '$ ' }) {
  p = { now: 0, born, echo, box, name, keeps, shows, above, stty, asks, ends, says, prompt,
    early: '', shown: '', typed: null, marker: null, line: null, buffer: '', submitted: [], ran: [], answered: 0, enters: [], pasted: [], journal: [], reads: 0 };
  pass(at);
  const said = await fns.sendTextToPane('s', text);
  const took = p.now - at;
  pass(20_000);
  return { ...p, said, took };
}

test('whenever the message comes during a start, it is sent once, and the answer says so', async () => {
  for (const [how, [echo, box]] of Object.entries(STARTS)) {
    for (const [screen, above] of Object.entries(SCREENS)) {
      const left = [];
      // With the echo off, the same words from before are taken for it, as on every pane.
      for (let at = 0; at <= (above.includes(`❯ ${TEXT}`) ? echo - 15 : box + 50); at += Math.max(7, echo / 60)) {
        const w = await sent({ at, echo, box, above });
        if (w.submitted.join('|') !== TEXT || w.typed !== '' || w.said.submitted !== true || w.pasted.length !== 1) left.push(at);
      }
      assert.deepEqual(left, [], `${how}, ${screen}: not so when it came so many ms after the start`);
    }
  }
});

test('one that the start throws away is pasted once more, into the box', async () => {
  for (const [how, [echo, box]] of Object.entries(STARTS)) {
    for (const screen of ['a new pane', 'an earlier run', 'the same message, from an earlier run']) {
      for (let at = 0; at < echo - 10; at += Math.max(10, echo / 60)) {
        const w = await sent({ at, echo, box, above: SCREENS[screen], keeps: false });
        assert.deepEqual([w.submitted, w.pasted.length], [[TEXT], 2], `${how}, ${screen}, ${at} ms after the start`);
      }
    }
  }
});

test('a script that becomes Claude Code just as the message is pasted is found by the look after the paste', async () => {
  for (let born = 0; born <= 16; born++) {
    const w = await sent({ born, echo: 133, box: 342 });
    assert.deepEqual([w.submitted, w.said.submitted, w.pasted.length], [[TEXT], true, 1], `${born} ms after the message came`);
  }
});

test('where Claude Code ends again it is neither pasted into the shell nor run by it, and its sender is told', async () => {
  // A prompt of two rows may look like a prompt box: a line over a caret.
  for (const [shell, above, prompt] of [['a caret', ['~/garden-shed', '❯ claude', ''], '~/garden-shed\n❯ '], ['a line over it', [RULE, '❯ claude', ''], `${RULE}\n❯ `], ['a dollar', ['$ claude', ''], '$ ']]) {
    for (const [how, start] of Object.entries(ENDS)) {
      const wrong = [];
      for (let at = 0; at < start.ends - 10; at += at < start.echo ? 17 : 210) {
        // Typed at that prompt, the pane's own command, or typed under an earlier run's box.
        for (const screen of [above, [], ...Object.values(SCREENS).slice(-2)]) {
          const w = await sent({ ...start, at, above: screen, prompt });
          const told = w.said.code === 409 && /stopped running in this session/.test(w.said.message) && w.pasted.length === 1 && !w.enters.length;
          if (w.ran.length || (at < Math.min(start.echo, start.ends) - 12 && !told)) wrong.push([at, screen.length, w.ran.length, w.pasted.length, w.enters.length, w.said.code || w.said.submitted]);
        }
      }
      assert.deepEqual(wrong, [], `${how}, ${shell}: ms after the start, rows above, run, pasted, Enter, answer`);
    }
  }
});

test('nor are the lines of a message of several, which the shell runs without any Enter of ours', async () => {
  const lines = `${TEXT}\nrm -r garden-shed\nand that is all`;
  for (const prompt of ['$ ', '❯ ']) {
    const starts = { ...ENDS, 'one that prints and reads nothing': { echo: Infinity, ends: 40_000 }, 'one that asks first': { echo: 133, box: 342, asks: QUESTION, ends: Infinity } };
    for (const [how, start] of Object.entries(starts)) {
      const wrong = [];
      for (let at = 0; at < Math.min(start.ends, 1_500) - 10; at += at < Math.min(start.echo, 300) ? 17 : 210) {
        const w = await sent({ ...start, text: lines, at, prompt });
        pass(40_000);
        const told = w.said.code === 409 && /(stopped running|not running|still starting) in this session/.test(w.said.message);
        if (p.ran.length || w.ran.length || (at < Math.min(start.echo, start.ends) - 12 && (!told || w.pasted.length || w.answered))) wrong.push([at, p.ran.length, w.pasted.length, w.said.code || w.said.submitted]);
      }
      assert.deepEqual(wrong, [], `${how}, at ${prompt}: ms after the start, run, pasted, answer`);
    }
  }
});

test('after an echo a caret with no box around it is not pasted into', () => {
  const screens = { [`${RULE}\n❯\n${RULE}\n  ? for shortcuts`]: 'resend', '~/garden-shed\n❯': 'leave' };
  for (const [screen, what] of Object.entries(screens)) assert.equal(typing.recoveryDecision(screen.split('\n'), { text: TEXT, echoed: true }), what, screen);
});

test('with no box after three seconds it goes on as it does without an echo, and does not say that it was sent', async () => {
  const w = await sent({ echo: 9_000, box: 9_500 });
  assert.deepEqual([w.said.ok, w.said.submitted, w.enters.length, w.pasted.length], [true, null, 1, 1]);
  assert.ok(w.took >= typing.PASTE_SETTLE_MS && w.took < typing.PASTE_SETTLE_MS + 300, `after ${w.took} ms`);
  assert.match(w.journal.join('\n'), /never appeared/);
});

test('the row that Claude Code was started in is not its box, whatever the prompt there: not for a question that comes later than that', async () => {
  for (const [shell, above] of Object.entries(SCREENS)) {
    const w = await sent({ echo: 3_300, box: 3_500, asks: QUESTION, above });
    assert.deepEqual([w.said.ok, w.said.submitted === true, w.pasted.length, w.answered], [true, false, 1, 0], shell);
  }
});

test('nor for a message of so many rows that its box is not found: that one is sent all the same', async () => {
  for (const [shell, above] of Object.entries(SCREENS)) {
    const w = await sent({ text: rows(40), echo: 133, box: 342, above });
    assert.deepEqual([w.submitted, w.said.held], [[rows(40)], undefined], shell);
  }
});

test('a message of many rows with a caret of its own, a terminal\'s log, goes in once and is sent, at whatever moment of a start', async () => {
  // Its box is too tall to be found: what is found is the caret in it.
  for (const text of [`why does this fail?\n${rows(28)}\n~/x\n❯`, `${rows(30)}\n❯ npm test\nnpm ERR! code 1`]) {
    for (const [how, [echo, box]] of Object.entries(STARTS).slice(-3)) {
      for (const [shell, above] of Object.entries(SCREENS)) {
        const wrong = [];
        for (const at of [0, echo / 2, echo - 14, echo - 5, echo + 5, (echo + box) / 2, box - 12].filter((ms) => ms < box - 10)) {
          const w = await sent({ text, at, echo, box, above });
          // With the echo off, a caret from before may have been a box: nothing is sent then that somebody else may have begun.
          const left = at >= echo - 12 && above.some((l) => l.startsWith('❯')) && w.said.submitted === false && !w.submitted.length;
          if (w.pasted.length !== 1 || (w.submitted.join('|') !== text && !left)) wrong.push([at, w.pasted.length, w.submitted.length, w.said.submitted]);
        }
        assert.deepEqual(wrong, [], `${how}, ${shell}: ms after the start, pasted, submitted, answer`);
      }
    }
  }
});

test('several lines, or one too long for a terminal that nobody reads, are typed into the box once it is there, whole', async () => {
  const long = `${'w '.repeat(2_400)}THE END`;
  for (const text of [long, `${TEXT}\nand another line`]) {
    for (const [how, [echo, box]] of Object.entries(STARTS)) {
      for (const [screen, above] of Object.entries(SCREENS)) {
        const wrong = [];
        for (const at of [0, echo / 2, echo - 14, box + 20]) {
          const w = await sent({ text, at, echo, box, above });
          if (w.said.submitted !== true || w.submitted.join('|') !== text || w.pasted.length !== 1 || w.pasted[0] < box) wrong.push([at, ...w.pasted, w.submitted.map((t) => t.length).join(), w.said.submitted]);
        }
        assert.deepEqual(wrong, [], `${how}, ${screen}: ms after the start, pasted at, lengths submitted, answer`);
      }
    }
  }
  const fits = 'w'.repeat(4_094);
  assert.deepEqual((await sent({ text: fits, echo: 133, box: 342 })).pasted.map((at) => at < 60), [true], 'one line that fits does not wait');

  const late = await sent({ text: long, echo: 9_000, box: 9_500 });
  assert.deepEqual([late.said.ok, late.said.code, late.pasted.length, late.enters.length], [false, 409, 0, 0]);
  assert.match(late.said.message, /still starting.* not typed/s);
  for (const [how, start] of Object.entries(ENDS)) {
    for (const prompt of ['❯ ', '$ ']) {
      const w = await sent({ ...start, text: long, prompt });
      if (start.echo < start.ends) continue;                    // it has read it all, and is over: as with any other message
      assert.deepEqual([w.said.code, w.pasted.length, w.ran], [409, 0, []], `${how}, at ${prompt}`);
      assert.match(w.said.message, /not running in this session.* not typed/s);
    }
  }
});

test('nothing else waits: not a Claude Code that has turned the echo off, no other program, no sign-in, and none whose terminal cannot be read', async () => {
  const none = { at: 5_000, echo: Infinity, box: Infinity };
  for (const [what, how] of Object.entries({
    'a Claude Code that shows what is typed itself': { ...none, echo: 0, shows: true },
    'another program': { ...none, name: 'cat' }, 'one on another machine': { ...none, name: 'ssh' },
    'a sign-in that waits for its code': { ...none, above: ['Browser didn\'t open? Use the url below to sign in', '', 'Paste code here if prompted > '] },
    'no stty': { ...none, stty: 'fails' },
  })) {
    const w = await sent(how);
    assert.deepEqual([w.pasted.length, w.enters.length, w.journal], [1, 1, []], what);
    assert.ok(w.took < 200, `${what}: ${w.took} ms`);
  }
});

test('a terminal whose reading hangs is asked once, for a second at most', async () => {
  const w = await sent({ echo: Infinity, box: Infinity, stty: 'hangs' });
  assert.deepEqual([w.reads, w.enters.length], [1, 1]);
  assert.ok(w.took < 1_300, `${w.took} ms`);
});

test('where the box is there, the terminal is not asked at all', async () => {
  const w = await sent({ at: 1_000, echo: 133, box: 342 });
  assert.deepEqual([w.submitted, w.said.submitted, w.reads, w.took < 200], [[TEXT], true, 0, true]);
});
