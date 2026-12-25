'use strict';
// A message to a Claude Code that has just been started, before its box is drawn. Nobody has read what stands in the
// terminal then, and if that start ends again, the shell under it runs it: so nothing is typed there before the box.
// In memory: the daemon's own send (lifted out of huginn-appd.js) over a stand-in for tmux, /proc and `stty`, with a
// clock that goes on with each thing the daemon does. routes-paste-echo.test.js has a real terminal.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { lift } = require('./appd-lift');
const typing = require('../lib/typing');
const runtimeLib = require('../lib/runtime');

const TEXT = 'the first thing I typed';
const RULE = '─'.repeat(78);
const rows = (n) => Array.from({ length: n }, (_, i) => `step ${i} of the build`).join('\n');
const MESSAGES = {
  'one line': TEXT,
  'several lines': `${TEXT}\nrm -r garden-shed\nand that is all`,
  'a line too long for a terminal that nobody reads': `${'w '.repeat(2_400)}THE END`,
  // Its box is too tall to be found, if it is shown in full: what is found is the caret in it.
  'a terminal\'s log that ends at a caret': `why does this fail?\n${rows(28)}\n~/x\n❯`,
  'one with a caret near its end': `${rows(30)}\n❯ npm test\nnpm ERR! code 1`,
};
/** Claude Code 2.1.355: ms from its start until the echo goes off, and until it draws: its first screen of all, then its box. */
const STARTS = {
  'its first of all, from memory': [30, 202], 'its first of all, from the disk': [133, 342], 'its first of all, at worst': [172, 553],
  'from memory': [50, 360], 'at worst': [80, 520], 'one that echoes until it draws': [1_500, 1_500], 'a slow one': [7_000, 7_600],
};
/** What the screen shows above it: nothing where the pane was made for it, else what was there when it was started by hand. */
const SCREENS = {
  'a new pane': [],
  'an earlier run': ['❯ What is in the notes?', '', '● Two lists.', '', '$ claude'],
  'the same message, from an earlier run': [`❯ ${TEXT}`, '', '● Done.', '', '$ claude'],
  'a shell whose prompt is a caret': ['~/garden-shed', '❯ claude'],
  'one with a line over it, too': ['● Two lists.', '', RULE, '❯ claude'],
  'an earlier run\'s box': ['● Two lists.', '', RULE, '❯ ', RULE, '  ? for shortcuts', '', 'Resume this session with:', 'claude --resume 0b5c', '$ claude'],
  'the box of one that was killed, with the message in it': ['● Two lists.', '', RULE, `❯ ${TEXT}`, RULE, '  ? for shortcuts', 'Killed', '$ claude'],
};
const QUESTION = [RULE, ' Trust this folder?', '', ' │ /srv/garden-shed', '', ' Files here can run code without asking.', '', ' ❯ No, exit', '   Yes, I trust this folder', '',
  ' enter to confirm · esc to cancel'];
/** How a start can end again within seconds: with what was typed read, or, without a look at the terminal, not. */
const ENDS = {
  'a folder that is not to be trusted': { echo: 133, box: 342, asks: QUESTION, ends: 1_300 },
  'a conversation that is not there': { echo: 133, ends: 900, says: 'No conversation found with session ID: 0b5c' },
  'nothing to go on with': { echo: 133, ends: 800, says: 'No conversation found to continue' },
  'a worktree that cannot be made': { echo: 133, ends: 1_000, says: 'Error creating worktree: not a trusted folder' },
  'its version': { echo: Infinity, ends: 60, says: '2.1.355 (Claude Code)' },
  'an option it does not know': { echo: Infinity, ends: 300, says: "error: unknown option '--no-such-option'" },
  'one that prints its answer and reads nothing': { echo: Infinity, ends: 6_000, says: 'Two lists.' },
};

let p;                                                         // the pane at hand
const drawn = () => p.now >= p.box;
function pass(ms) {
  p.now += ms;
  if (p.line === null && p.now >= p.ends) {
    // What nobody has read the shell reads: it runs each whole line at once, and the last one stands at its prompt.
    const left = p.ends < p.echo ? p.early.map((e) => e.text).join('').split(/[\r\n]/) : [''];
    p.ran.push(...left.slice(0, -1).filter(Boolean));
    p.line = left.at(-1);
  } else if (p.typed === null && !p.asks && drawn()) {
    // Typed while the terminal echoed, an Enter is lost. After that each line is a message of its own, for a paste has no marks yet.
    const found = p.keeps ? p.early.map(({ text, echoed }) => (echoed ? text.replace(/\r/g, '') : text.replace(/\n/g, '\r'))).join('').split('\r') : [''];
    p.submitted.push(...found.slice(0, -1).filter(Boolean));
    p.typed = found.at(-1);
  }
}
function arrives(text) {
  const enters = (to, done) => { for (const part of text.split(/(\r)/)) if (part === '\r') { if (p[to]) done.push(p[to]); p[to] = ''; } else p[to] += part; };
  if (p.line !== null) enters('line', p.ran);
  else if (p.typed !== null) {
    enters('typed', p.submitted);
    // A long paste into its box Claude Code shows as this.
    const more = text.split('\n').length - 1;
    p.marker = text.length > 800 || more > 2 ? `[Pasted text #1${more ? ` +${more} lines` : ''}]` : null;
  } else if (p.asks && drawn()) { if (text === '\r') p.answered += 1; } else {
    // Of a line that nobody reads yet a terminal keeps 4094 bytes.
    const echoed = p.now < p.echo;
    p.early.push({ echoed, text: echoed ? text.replace(/[^\r\n]+/g, (line) => line.slice(0, 4094)) : text });
    if (echoed) p.shown += text.replace(/\r/g, '\n');
  }
}
const wrapped = (text, width) => text.split('\n').flatMap((l) => l.match(new RegExp(`.{1,${width}}`, 'g')) || ['']);
const written = () => [...p.above, ...wrapped(p.shown, 80), ...(p.line !== null ? [p.says, ...wrapped(`${p.prompt}${p.line}`, 80)] : !drawn() ? []
  : p.asks || ['', RULE, ...wrapped(p.marker || p.typed, 76).map((l, i) => `${i ? '  ' : '❯ '}${l}`), RULE, '  ? for shortcuts'])];
/** Behind the last thing that was written; once Claude Code has drawn something, out of sight, or as [p.cursor] has it. */
const cursor = () => (p.line === null && drawn() ? { x: 2, y: 5, shown: false, ...p.cursor }
  : { x: written().at(-1).length, y: Math.min(written().length, 30) - 1, shown: true });
const answer = (stdout) => ({ err: null, stdout, stderr: '' });
async function run(cmd, args, { timeout = 10_000 } = {}) {
  pass(2);
  if (cmd === 'stty') {
    p.reads += 1;
    if (p.stty === 'hangs') { pass(timeout); return { err: new Error('timed out'), stdout: '', stderr: '' }; }
    if (p.stty === 'fails') return { err: new Error('exit 1'), stdout: '', stderr: 'stty: No such file or directory' };
    return answer(`speed 38400 baud; rows 24; columns 80; line = 0;\nisig ${p.now < p.echo ? 'icanon iexten echo echoe' : '-icanon -iexten -echo -echoe'} echok -echonl\n`);
  }
  if (p.closes && p.line !== null) return { err: new Error('exit 1'), stdout: '', stderr: "can't find pane: s" };
  const picture = `${written().map((l) => l.trimEnd()).slice(-30).join('\n')}\n`;
  if (args[0] === 'capture-pane') { pass(3); return answer(picture); }
  if (args[0] === 'paste-buffer') { p.pasted.push(p.now); arrives(p.buffer); }
  if (args[0] === 'send-keys') { assert.equal(args.at(-1), 'Enter'); p.enters.push(p.now); arrives('\r'); }
  if (args[0] === 'display-message') {
    const { x, y, shown } = cursor();
    const facts = { session_name: 's', alternate_on: 0, session_created: 1_700_000_000, pane_pid: 100, cursor_x: x, cursor_y: y, cursor_flag: Number(shown) };
    return answer(`${args.find((a) => a.includes('#{')).replace(/#\{(\w+)\}/g, (_, k) => facts[k])}\n${args.includes('capture-pane') ? picture : ''}`);
  }
  return answer('');
}
// The login shell has the pane, and the program is its child, in front as long as it runs. A launcher starts the real one
// [again] ms after it, and for a moment before that nobody is in front.
const processes = () => ({ 100: ['bash', 1, 5000], ...(p.line !== null || (p.now < p.again && p.now > p.again - 20) ? {}
  : { 101: [p.now < p.born ? 'bash' : p.name, 100, p.now < p.again ? 5000 : 6000] }) });
const { fns } = lift(['sendTextToPane', 'pasteOnce', 'waitForPasteToLand', 'recoverLostPaste', 'enterAfterLook', 'heldResult', 'confirmSubmitted', 'capturePaneLines',
  'startingIn', 'boxOfStart', 'leftToShell', 'paneNow', 'paneReader', 'stillReads', 'readsTerminal', 'processNow', 'isLoginShell'], {
  typing, runtimeLib, path, process, run, sleep: async (ms) => { pass(ms); },
  runStdin: async (_, __, text) => { pass(2); p.buffer = text; return answer(''); },
  procParents: () => new Map(Object.entries(processes()).map(([pid, [, ppid, start]]) => [Number(pid), { ppid, start }])),
  fs: {
    readlinkSync: () => '/dev/pts/7', readdirSync: () => ['0', '1', '2'],
    readFileSync: (file) => {
      const [, , pid, what] = file.split('/');
      const [comm, parent, start] = processes()[pid];
      const front = processes()[101] ? 101 : 100;
      if (what === 'stat') return `${pid} (${comm}) S ${parent} ${front} 100 7 ${front} ${Array(13).fill(0).join(' ')} ${start} 0`;
      return what === 'cmdline' ? `${comm}\0` : 'SHELL=/bin/bash\0';
    },
  },
  Date: class extends Date { static now() { return 1_700_000_000_000 + p.now; } },
  rememberPaste: () => { }, notePasteOutcome: () => { }, log: (l) => p.journal.push(l),
}, { constants: ['PASTE_BEAT_MS', 'BOX_WAIT_MS'] });

/**
 * [text] sent [at] ms after a program was started in the pane, and all that comes of it. The program's terminal echoes
 * until [echo], and its box is drawn at [box], or in its place what it [asks]. What came before the box stands in it then
 * without its Enter, or is lost ([keeps] false). [stty]: 'flags', 'fails' or 'hangs'. Until [born] it is a script that
 * only then becomes that program. At [ends] it is over: it [says] why, and the shell is at its [prompt], or the pane [closes].
 */
async function sent({ text = TEXT, at = 0, born = 0, again = 0, echo, box = Infinity, name = 'claude', keeps = true, above = [], stty = 'flags',
  asks = null, cursor: its = {}, ends = Infinity, says = '', prompt = '$ ', closes = false }) {
  p = { now: 0, born, again, echo, box, name, keeps, above, stty, asks, cursor: its, ends, says, prompt, closes,
    early: [], shown: '', typed: null, marker: null, line: null, buffer: '', submitted: [], ran: [], answered: 0, enters: [], pasted: [], journal: [], reads: 0 };
  pass(at);
  const said = await fns.sendTextToPane('s', text);
  const took = p.now - at;
  pass(60_000);
  return { ...p, said, took };
}
/** Whether it was typed into the box, once, whole, and sent, and the answer says so. */
const goes = (w, text) => w.submitted.join('|') === text && w.typed === '' && w.said.submitted === true && w.pasted.length === 1 && w.pasted[0] >= w.box;
/** Whether nothing of it was typed anywhere, and nothing run, and the answer says that for the reason [why]. */
const refused = (w, why) => w.said.code === 409 && why.test(w.said.message) && / not typed/.test(w.said.message)
  && !w.pasted.length && !w.enters.length && !w.ran.length && !w.line && !w.answered;
const GONE = /not running in this session any more/;
const STILL = /still starting in this session/;

test('whatever comes while the terminal echoes is typed into the box, once that is drawn, whole, and its sender is told that it was sent', async () => {
  for (const [how, [echo, box]] of Object.entries(STARTS)) {
    for (const [screen, above] of Object.entries(SCREENS)) {
      for (const [what, text] of Object.entries(MESSAGES)) {
        const wrong = [];
        for (let at = 0; at < echo - 10; at += what === 'one line' ? Math.max(7, echo / 20) : echo / 3) {
          const w = await sent({ text, at, echo, box, above });
          if (!goes(w, text)) wrong.push([at, ...w.pasted, w.submitted.length, w.said.code || w.said.submitted]);
        }
        assert.deepEqual(wrong, [], `${what}, ${how}, ${screen}: ms after the start, pasted at, submitted, answer`);
      }
    }
  }
});

test('where the start ends again nothing is typed for the shell to run, and the sender is told as soon as only that is left', async () => {
  // A prompt of two rows may look like a prompt box: a line over a caret.
  for (const [shell, above, prompt] of [['a caret', ['~/garden-shed', '❯ claude'], '~/garden-shed\n❯ '], ['a line over it', [RULE, '❯ claude'], `${RULE}\n❯ `], ['a dollar', ['$ claude'], '$ ']]) {
    for (const [how, start] of Object.entries(ENDS)) {
      for (const [what, text] of Object.entries(MESSAGES)) {
        const wrong = [];
        for (let at = 0; at < Math.min(start.echo, start.ends) - 12; at += start.ends > 1_000 && start.echo > 1_000 ? 700 : 17) {
          // Typed at that prompt, the pane's own command, or typed under an earlier run's box.
          for (const screen of [above, [], ...Object.values(SCREENS).slice(-2)]) {
            const w = await sent({ ...start, text, at, above: screen, prompt });
            if (!refused(w, GONE) || at + w.took > start.ends + 250) wrong.push([at, screen.length, w.took, w.pasted.length, w.ran.length, w.said.code || w.said.submitted]);
          }
        }
        assert.deepEqual(wrong, [], `${what}, ${how}, ${shell}: ms after the start, rows above, took, pasted, run, answer`);
      }
    }
  }
  const closed = await sent({ echo: 133, ends: 900, closes: true });
  assert.ok(refused(closed, GONE) && closed.took < 1_200, `a pane that closes with it: ${closed.said.message} after ${closed.took} ms`);
});

test('with no box after eight seconds nothing is typed, and the sender is told that it still starts', async () => {
  for (const [how, start] of Object.entries({
    'one that prints its answer and reads nothing': { echo: Infinity, ends: 40_000 }, 'one that is slower than that': { echo: 9_000, box: 9_500 },
    'one that asks first': { echo: 133, box: 342, asks: QUESTION, ends: 40_000 },
  })) {
    for (const [screen, above] of Object.entries(SCREENS)) {
      for (const [what, text] of Object.entries(MESSAGES)) {
        const w = await sent({ ...start, text, above, prompt: '❯ ' });
        assert.ok(refused(w, STILL), `${how}, ${screen}, ${what}: ${w.said.message}, pasted ${w.pasted.length}, run ${w.ran.length}`);
        assert.ok(w.took >= 8_000 && w.took < 8_200, `${how}, ${screen}, ${what}: after ${w.took} ms`);
      }
    }
  }
});

test('a launcher that makes room for the real one is waited for, too', async () => {
  for (let again = 40; again < 300; again += 9) {
    const w = await sent({ again, echo: 300, box: 500 });
    assert.ok(goes(w, TEXT), `${again} ms after the start: ${w.said.message}, pasted at ${w.pasted}`);
  }
});

test('nothing else waits: not a Claude Code that has turned the echo off, no other program, no sign-in, and none whose terminal cannot be read', async () => {
  const none = { at: 5_000, echo: Infinity };
  for (const [what, how] of Object.entries({
    'a Claude Code with something on the screen that is not known here': { at: 5_000, echo: 133, box: 342, asks: ['  Fast mode', '', '  esc to cancel'] },
    'another program': { ...none, name: 'cat' }, 'one on another machine': { ...none, name: 'ssh' },
    'a sign-in that waits for its code': { ...none, above: ['Browser didn\'t open? Use the url below to sign in', '', 'Paste code here if prompted > '] },
    'no stty': { ...none, stty: 'fails' },
  })) {
    const w = await sent(how);
    assert.deepEqual([w.pasted.length, w.enters.length], [1, 1], what);
    assert.ok(w.pasted[0] - w.now + 60_000 + w.took < 100, `${what}: typed after ${w.pasted[0] - w.now + 60_000 + w.took} ms`);
  }
});

test('a terminal whose reading hangs is asked once, for a second at most', async () => {
  const w = await sent({ echo: Infinity, stty: 'hangs' });
  assert.deepEqual([w.reads, w.enters.length], [1, 1]);
  assert.ok(w.took < 1_300, `${w.took} ms`);
});

test('where the box is there, the terminal is not asked at all', async () => {
  const w = await sent({ at: 1_000, echo: 133, box: 342 });
  assert.deepEqual([w.submitted, w.said.submitted, w.reads, w.took < 200], [[TEXT], true, 0, true]);
});

test('behind ssh, where no start is known for one, a terminal\'s log that ends at a caret goes in once', async () => {
  const text = MESSAGES['a terminal\'s log that ends at a caret'];
  for (const at of [0, 40, 100]) {
    const w = await sent({ text, at, name: 'ssh', echo: 133, box: 342 });
    assert.deepEqual([w.pasted.length, w.submitted], [1, [text]], `${at} ms after the start`);
  }
});

test('what never came up is pasted once more, into a box, but not into a shell that has the pane by then', async () => {
  const lost = { name: 'ssh', echo: 0, keeps: false };
  const w = await sent({ ...lost, box: 2_000 });
  assert.deepEqual([w.pasted.length, w.submitted, w.said.submitted], [2, [TEXT], true]);
  for (const prompt of ['❯ ', `${RULE}\n❯ `]) {
    const over = await sent({ ...lost, ends: 1_500, prompt });
    assert.deepEqual([over.pasted.length, over.enters.length, over.ran, over.said.code], [1, 0, [], 409], prompt);
    assert.match(over.said.message, /stopped running in this session/);
  }
});
