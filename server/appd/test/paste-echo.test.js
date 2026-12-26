'use strict';
// A message to a Claude Code that has just been started, before its box is drawn. Nobody has read what stands in the
// terminal then, and if that start ends again, the shell under it runs it: so nothing is typed there before the box. Nor is
// anything to a shell that is alone in the pane (bare-shell.test.js has how that is told).
// In memory: the daemon's own send (lifted out of huginn-appd.js) over a stand-in for tmux, /proc and `stty`, with a
// clock that goes on with each thing the daemon does. routes-paste-echo.test.js has a real terminal.

const { test } = require('node:test');
const assert = require('node:assert');
const os = require('node:os');
const path = require('node:path');
const { lift } = require('./appd-lift');
const queueEdit = require('../lib/queueedit');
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
/**
 * Claude Code 2.1.355: ms from its start until the echo goes off, and until it draws: its first screen of all, then its box.
 * It asks for marks around a paste and hides the cursor as it draws, or, where the screen is not its own, a little before that.
 */
const STARTS = {
  'its first of all, from memory': [30, 202], 'its first of all, from the disk': [133, 342], 'its first of all, at worst': [172, 553, 21],
  'from memory': [50, 360], 'at worst': [80, 520, 40], 'one that echoes until it draws': [1_500, 1_500], 'a slow one': [7_000, 7_600], 'one that is slow to draw': [80, 7_600],
};
const KILLED = 'the box of one that was killed, with the message in it';
const ROWS = 'the frame of one that was killed, with a draft of several rows in its box, which still has both its lines';
/** The shell has gone on in the frame of one that was killed, where its cursor was: the Enter puts it at the start of the frame's next row. It is still out of sight, and [shown] once the new one runs. */
const inFrame = (...frame) => Object.assign(frame, { frame: true });
const shown = (frame) => Object.assign([...frame], { frame: true, shown: true });
const FRAME = inFrame('● Two lists.', '', RULE, `❯ ${TEXT}Killed`, `$ claude${RULE.slice(8)}`, '  ? for shortcuts');
/** What the screen shows above it: nothing where the pane was made for it, else what was there when it was started by hand. */
const SCREENS = {
  'a new pane': [],
  'an earlier run': ['❯ What is in the notes?', '', '● Two lists.', '', '$ claude'],
  'the same message, from an earlier run': [`❯ ${TEXT}`, '', '● Done.', '', '$ claude'],
  'a shell whose prompt is a caret': ['~/garden-shed', '❯ claude'],
  'one with a line over it, too': ['● Two lists.', '', RULE, '❯ claude'],
  'the last frame of one that ended by /exit': [RULE, '❯ /exit', RULE, '  ❯ /exit       Exit the CLI', '    /context    Visualize current context usage', '', 'Resume this session with:', 'claude --resume 0b5c', '$ claude'],
  'an earlier run\'s box': ['● Two lists.', '', RULE, '❯ ', RULE, '  ? for shortcuts', '', 'Resume this session with:', 'claude --resume 0b5c', '$ claude'],
  [KILLED]: ['● Two lists.', '', RULE, `❯ ${TEXT}`, RULE, '  ? for shortcuts', 'Killed', '$ claude'],
  'the frame of one that was killed, with the message in its box': FRAME,
  'the same, the cursor in sight again': shown(FRAME),
  [ROWS]: inFrame('● Two lists.', '', RULE, '❯ oneKilled', '$ claude', '  three', RULE, '  ? for shortcuts'),
};
/** Other prompts it may be typed at, with nothing over them, or an earlier run's box: how each looks, and as an Enter leaves it. */
const PROMPTS = {
  'a prompt that begins with a space': [' $ ', [' $ claude']],
  'one of two rows, the second one with a space before it': ['~/garden-shed\n  > ', ['~/garden-shed', '  > claude']],
  'one of two rows, with a caret': ['~/garden-shed\n ❯ ', ['~/garden-shed', ' ❯ claude']],
  'one that is drawn as a bar': [' me@box \ue0b0 ~/garden-shed \ue0b0 ', [' me@box \ue0b0 ~/garden-shed \ue0b0 claude']],
  'a shell that prints a blank line before it runs something': ['$ ', ['$ claude', '']],
  'a command that wraps in front of a space': [' $ ', [` $ claude --resume 0b5c ${'x'.repeat(56)}`, ' --verbose']],
};
const OLD_BOX = ['● Two lists.', '', RULE, '❯ ', RULE, '  ? for shortcuts'];
const AT_PROMPTS = Object.fromEntries(Object.entries(PROMPTS).flatMap(([what, [, above]]) => [[what, above], [`${what}, under an earlier run's box`, [...OLD_BOX, ...above]]]));
const QUESTION = [RULE, ' Trust this folder?', '', ' │ /srv/garden-shed', '', ' Files here can run code without asking.', '', ' ❯ No, exit', '   Yes, I trust this folder', '',
  ' enter to confirm · esc to cancel'];
const LIST = ['  Resume session', '', '  ⌕ type to search', '  ❯ What is in the notes?', '    2 days ago · 3.3KB', '', '  space to preview · enter to resume · ctrl+a to show all projects · esc to close'];
/** How a start can end again within seconds: with what was typed read, or, without a look at the terminal, not. */
const ENDS = {
  'a conversation that is not there': { echo: 133, ends: 900, says: 'No conversation found with session ID: 0b5c' },
  'nothing to go on with': { echo: 133, ends: 800, says: 'No conversation found to continue' },
  'a worktree that cannot be made': { echo: 133, ends: 1_000, says: 'Error creating worktree: not a trusted folder' },
  'its version': { echo: Infinity, ends: 60, says: '2.1.355 (Claude Code)' },
  'an option it does not know': { echo: Infinity, ends: 300, says: "error: unknown option '--no-such-option'" },
  'one that prints its answer and reads nothing': { echo: Infinity, ends: 6_000, says: 'Two lists.' },
  'the same with half of its answer there': { echo: Infinity, part: '  - the first of', ends: 6_000, says: 'Two lists.' },
  'one that is killed before it draws': { echo: 80, ends: 5_000, says: 'Killed' },
};

let p;                                                         // the pane at hand
const drawn = () => p.now >= p.box;
const marked = () => p.now >= p.box - p.marks;
function pass(ms) {
  p.now += ms;
  if (p.line === null && p.now >= p.ends) {
    // What nobody has read the shell reads: it runs each whole line at once, and the last one stands at its prompt.
    const left = p.ends < p.echo ? p.early.map((e) => e.text).join('').split(/[\r\n]/) : [''];
    p.ran.push(...left.slice(0, -1).filter(Boolean));
    p.line = left.at(-1);
  } else if (p.typed === null && !p.asks && drawn()) {
    // Typed while the terminal echoed, an Enter is lost. After that, and until a paste has marks, each line is a message of its own.
    const found = p.keeps ? p.early.map(({ text, when }) => ({ echo: text.replace(/\r/g, ''), quiet: text.replace(/\n/g, '\r'), marks: text })[when]).join('').split('\r') : [''];
    p.submitted.push(...found.slice(0, -1).filter(Boolean));
    p.typed = found.at(-1);
    p.marker = p.early.some(({ when }) => when === 'marks') ? markerOf(p.typed) : null;
  }
}
/** A long paste Claude Code shows as this in its box, or null. */
const markerOf = (text) => { const more = text.split('\n').length - 1; return text.length > 800 || more > 2 ? `[Pasted text #1${more ? ` +${more} lines` : ''}]` : null; };
function arrives(text) {
  const enters = (to, done, as = '', of = text) => { for (const part of of.split(/(\r)/)) if (part === '\r') { if (p[to]) done.push(as + p[to]); p[to] = ''; } else p[to] += part; };
  if (p.line !== null) enters('line', p.ran, '', text.replace(/\n/g, '\r'));                       // a shell that knows no marks around a paste
  else if (p.typed === '' && text === '!') p.caret = '!';
  else if (p.typed !== null) {
    enters('typed', p.submitted, p.caret === '!' ? '!' : '');
    p.marker = markerOf(text);
    if (text === '\r') p.caret = '❯';
  } else if (p.asks && drawn()) { if (text === '\r') p.answered += 1; } else {
    // Of a line that nobody reads yet a terminal keeps 4094 bytes.
    const when = p.now < p.echo ? 'echo' : marked() ? 'marks' : 'quiet';
    p.early.push({ when, text: when === 'echo' ? text.replace(/[^\r\n]+/g, (line) => line.slice(0, 4094)) : text });
    if (when === 'echo') p.shown += text.replace(/\r/g, '\n');
  }
}
const wrapped = (text, width) => text.split('\n').flatMap((l) => l.match(new RegExp(`.{1,${width}}`, 'g')) || ['']);
const written = () => [...(p.now < p.narrows ? p.above : wrapped(p.above.join('\n'), 60)), ...wrapped(p.shown, 80), ...(p.line !== null ? [p.says, ...wrapped(`${p.prompt}${p.line}`, 80)] : !drawn() ? []
  : p.asks || ['', p.rule, ...wrapped(p.marker || p.typed, 76).map((l, i) => `${i ? ' ' : p.caret} ${l}`), RULE, p.caret === '!' ? '  ! for shell mode' : p.status])];
/**
 * Behind the last thing that was written; once Claude Code has drawn something, out of sight, or as [p.cursor] has it: UNDER is
 * in sight at the edge under all that, or, where that fills the pane, in its last row, as CLAUDE_CODE_ACCESSIBILITY leaves it
 * under a dialog.
 */
const UNDER = { under: true };
const cursor = () => (p.line === null && drawn() ? (p.cursor.under ? { x: 0, y: Math.min(written().length, 29), shown: !p.cursor.hidden } : { x: 2, y: 5, shown: false, ...p.cursor })
  : p.above.frame && p.line === null ? { x: 0, y: p.above.findLastIndex((l) => l.startsWith('$ claude')) + 1, shown: !!p.above.shown }
    : { x: written().at(-1).length, y: Math.min(written().length, 30) - 1, shown: p.line !== null || !marked() });
const shows = () => written().map((l) => l.trimEnd()).slice(-30);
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
  const picture = `${shows().join('\n')}\n`;
  if (args[0] === 'capture-pane') { pass(3); return answer(picture); }
  if (args[0] === 'paste-buffer') { p.pasted.push(p.now); arrives(p.buffer); }
  if (args[0] === 'send-keys' && args.at(-1) === '!') { p.bangs.push(p.now); arrives('!'); } else if (args[0] === 'send-keys') { assert.equal(args.at(-1), 'Enter'); p.enters.push(p.now); arrives('\r'); }
  if (args[0] === 'display-message') {
    const { x, y, shown } = cursor();
    const facts = { session_name: 's', alternate_on: 0, session_created: 1_700_000_000, pane_pid: 100, cursor_x: x, cursor_y: y, cursor_flag: Number(shown) };
    return answer(`${args.find((a) => a.includes('#{')).replace(/#\{(\w+)\}/g, (_, k) => facts[k])}\n${args.includes('capture-pane') ? picture : ''}`);
  }
  return answer('');
}
// The login shell has the pane, and the program is its child, in front as long as it runs, in a group of its own, or in that of
// the shell where the pane was made to run it. A launcher starts the real one [again] ms after it, and for a moment before that
// nobody is in front. With the group and the hundredths of a second at which each has begun; this daemon runs as long as the program.
const processes = () => ({ 1: ['node', 0, 1, 5000], 100: ['bash', 1, 100, 4000], ...(p.line !== null || (p.now < p.again && p.now > p.again - 20) ? {}
  : { 101: [p.name, 100, p.own ? 100 : 101, 5000 + (p.now < p.again ? 0 : p.again / 10)] }) });
const { fns } = lift(['sendTextToPane', 'pasteOnce', 'waitForPasteToLand', 'recoverLostPaste', 'enterAfterLook', 'heldResult', 'confirmSubmitted', 'capturePaneLines',
  'startingIn', 'boxOfStart', 'leftToShell', 'onlyShell', 'refusedByShell', 'paneNow', 'paneReader', 'stillReads', 'readsTerminal', 'onTerminal', 'processNow', 'isLoginShell', 'ageMs'], {
  typing, runtimeLib, os, path, process: { pid: 1, uptime: () => p.now / 1_000, env: {} }, run, sleep: async (ms) => { pass(ms); },
  runStdin: async (_, __, text) => { pass(2); p.buffer = text; return answer(''); },
  procParents: () => { p.lists += 1; return new Map(Object.entries(processes()).map(([pid, [, ppid, , start]]) => [Number(pid), { ppid, start: String(start) }])); },
  fs: {
    readlinkSync: () => '/dev/pts/7', readdirSync: () => ['0', '1', '2'],
    readFileSync: (file) => {
      const [, , pid, what] = file.split('/');
      const [comm, parent, group, start] = processes()[pid];
      const front = (processes()[101] || processes()[100])[2];
      if (what === 'stat') return `${pid} (${comm}) S ${parent} ${group} 100 7 ${front} ${Array(13).fill(0).join(' ')} ${start} 0`;
      // The login shell takes its commands from the pane; what it was made to run is a script's until that is over.
      if (what === 'status') return `SigIgn:\t${comm === 'bash' && !(p.own && processes()[101]) ? '0000000000384004' : '0000000000300004'}\nSigCgt:\t0000000000010000\n`;
      if (what === 'comm') return `${comm}\n`;
      return what === 'cmdline' ? `${comm}\0` : 'SHELL=/bin/bash\0';
    },
  },
  Date: class extends Date { static now() { return 1_700_000_000_000 + p.now; } },
  rememberPaste: () => { }, notePasteOutcome: () => { }, log: (l) => p.journal.push(l),
}, { constants: ['PASTE_BEAT_MS', 'BOX_WAIT_MS', 'SHELL_MODE_WAIT_MS', 'notTyped', 'STILL_STARTING', 'START_OVER', 'ASKS_FIRST', 'SHELL_READS'] });

/**
 * [text], or a [shell] command, sent [at] ms after a program was started in the pane, and all that comes of it. Its terminal echoes
 * until [echo], and its box is drawn at [box], with this [rule] over it and [status] under it, or in its place what it [asks]; [marks] ms before that it asks for marks
 * around a paste. What came before the box stands in it then without its Enter, or is lost ([keeps] false). [stty]: 'flags',
 * 'fails' or 'hangs'. At [narrows] the pane gets narrower. It has printed a [part] of what it says already; at [ends] it is
 * over: it [says] why, and the shell is at its [prompt], or the pane [closes]. With nothing above it the pane was made for it,
 * and it is the pane's [own]; else it was typed at a prompt. Without [submit] it is the Screen tab's typing.
 */
async function sent({ text = TEXT, shell = false, submit = true, at = 0, again = 0, echo, box = Infinity, marks = 0, name = 'claude', keeps = true, above = [], own = !above.length, narrows = Infinity,
  stty = 'flags', asks = null, rule = RULE, status = '  ? for shortcuts', cursor: its = {}, part = '', ends = Infinity, says = '', prompt = '$ ', closes = false }) {
  p = { now: 0, again, echo, box, marks, name, keeps, above, own, narrows, stty, asks, rule, status, cursor: its, ends, says, prompt, closes,
    early: [], shown: part, typed: null, marker: null, caret: '❯', line: null, buffer: '', submitted: [], ran: [], answered: 0, bangs: [], enters: [], pasted: [], journal: [], reads: 0, lists: 0 };
  pass(at);
  const send = () => fns.sendTextToPane('s', text, { shell, submit, boxHolds: typing.composerText(shows(), { dropGhost: true }) });     // as checkGates reads it
  let said = await send();
  let held = null;
  if (said.start) {                                            // as the queue has it (pumpQueue, checkGates)
    const none = await said.start();
    if (!none) pass(5);
    const why = none || typing.exitLinesShown(shows()) ? null : typing.paneReadyForInput(shows()).why;
    if (typing.paneBlocks(why)) held = why; else said = none || await send();
  }
  const took = p.now - at;
  pass(60_000);
  return { ...p, said, held, took };
}
/** Whether it was typed into the box, once, whole, and sent, and the answer says so. */
const goes = (w, text) => w.submitted.join('|') === text && w.typed === '' && w.said.submitted === true && w.pasted.length === 1 && w.pasted[0] >= w.box - w.marks;
/** Whether nothing of it was typed anywhere, and nothing run, and the answer says that for the reason [why]. */
const refused = (w, why) => w.said.code === 409 && why.test(w.said.message) && / not typed/.test(w.said.message)
  && !w.pasted.length && !w.bangs.length && !w.enters.length && !w.ran.length && !w.line && !w.answered;
const GONE = /not running in this session any more/;
const STILL = /still starting in this session/;

test('whatever comes during a start is typed into the box, once that is drawn, whole, and its sender is told that it was sent', async () => {
  for (const [how, [echo, box, marks = 0]] of Object.entries(STARTS)) {
    const slow = box > 2_000;                                  // a hundred looks at the pane for each message
    for (const [screen, above] of Object.entries({ ...SCREENS, ...AT_PROMPTS })) {
      if (screen === ROWS && slow) continue;                   // with a box there the cursor says it for five seconds only
      for (const [what, text] of Object.entries(MESSAGES).slice(0, screen in AT_PROMPTS ? 1 : slow ? 2 : undefined)) {
        const wrong = [];
        const few = slow ? [0, echo + 4, box - 400].slice(0, screen in AT_PROMPTS ? 1 : 3) : [0, echo - 14, echo + 4, (echo + box) / 2, box - 30, box - 12, box + 20];
        for (const at of what === 'one line' && !slow && screen in SCREENS ? Array.from({ length: 24 }, (_, i) => (i * (box + 50)) / 24) : few) {
          // Drawn between the queue's look and the one before it is typed: the queue has read that box, and not its own.
          if (screen === KILLED && at > box - 3 && at < box) continue;
          const w = await sent({ text, at, echo, box, marks, above });
          if (!goes(w, text)) wrong.push([at, ...w.pasted, w.submitted.length, w.said.code || w.said.submitted]);
        }
        assert.deepEqual(wrong, [], `${what}, ${how}, ${screen}: ms after the start, pasted at, submitted, answer`);
      }
    }
  }
});

test('where the start ends again nothing is typed for the shell to run, and the sender is told as soon as only that is left', async () => {
  // A prompt of two rows may look like a prompt box: a line over a caret.
  for (const [shell, above, prompt] of [['a caret', ['~/garden-shed', '❯ claude'], '~/garden-shed\n❯ '], ['a line over it', [RULE, '❯ claude'], `${RULE}\n❯ `], ['a dollar', ['$ claude'], '$ '],
    ...Object.entries(PROMPTS).map(([what, [its, rows]]) => [what, rows, its])]) {
    for (const [how, start] of Object.entries(ENDS)) {
      const slow = start.ends > 2_000;                         // up to a hundred looks at the pane for each message
      for (const [what, text] of Object.entries(MESSAGES).slice(0, slow ? 1 : 2)) {
        const wrong = [];
        const by = start.ends - 12;
        // Typed at that prompt, or there under an earlier run's box; the pane's own command, or typed under the box of one that said more.
        const screens = [above, [...OLD_BOX, ...above], ...(shell in PROMPTS ? [] : [[], ...Object.values(SCREENS).slice(-5)])];
        for (let at = 0; at < by; at += Math.max(9, by / (slow ? 2 : shell in PROMPTS ? 5 : 9))) {
          for (const screen of screens) {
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

test('where a start asks something first, the message is held as soon as that is up, and nothing is typed into it', async () => {
  for (const [what, [asks, why]] of Object.entries({ 'whether a folder is trusted': [QUESTION, 'trust'], 'which conversation to go on with': [LIST, 'modal'] })) {
    for (const [screen, above] of Object.entries({ ...SCREENS, ...AT_PROMPTS })) {
      for (const text of Object.values(MESSAGES).slice(0, 2)) {
        // Up to the moment in which it comes up: the queue has seen nothing of it yet then.
        for (const at of [0, 50, 100, 150, 200, 250, 300, 310, 320, 330, 335, 338, 339, 340, 341]) {
          for (const cursor of at % 50 ? [{}] : [{}, UNDER]) {
            const w = await sent({ text, at, echo: 133, box: 342, marks: 40, asks, above, cursor, ends: 20_000 });
            assert.deepEqual([w.held, w.pasted.length, w.enters.length, w.answered, w.ran, at + w.took < 700], [why, 0, 0, 0, [], true],
              `${what}, ${screen}, ${text.split('\n').length} lines, ${at} ms after the start${cursor === UNDER ? ', the cursor in sight under it' : ''}: ${w.said.message}, after ${w.took} ms`);
          }
        }
      }
    }
  }
});

test('a shell command waits for the box, too, and so does the `!` in front of it', async () => {
  for (const [screen, above] of Object.entries({ ...SCREENS, ...AT_PROMPTS })) {
    for (const at of [0, 60, 250]) {
      const how = `${screen}, ${at} ms after the start`;
      const w = await sent({ text: 'touch notes', shell: true, at, echo: 50, box: 360, above });
      assert.deepEqual([w.submitted, w.caret, w.typed, w.said.submitted, w.bangs.length], [['!touch notes'], '❯', '', true, 1], how);
      assert.ok(w.bangs[0] >= w.box, `${how}: typed ${w.bangs[0]} ms after it`);
      for (const [end, why] of [[900, GONE], [40_000, STILL]].slice(0, at || screen === ROWS ? 1 : 2)) {
        const none = await sent({ text: 'touch notes', shell: true, at, echo: 50, ends: end, above });
        assert.ok(refused(none, why), `${how}, over after ${end} ms: ${none.said.message}, typed ${none.bangs}`);
      }
    }
  }
});

test('with no box after eight seconds nothing is typed, and the sender is told that it still starts', async () => {
  for (const [how, start] of Object.entries({
    'one that prints its answer and reads nothing': { echo: Infinity, ends: 40_000 }, 'one that is slower than that': { echo: 9_000, box: 9_500 },
    'one that never draws': { echo: 133, ends: 40_000 },
  })) {
    for (const [screen, above] of Object.entries({ ...SCREENS, ...AT_PROMPTS })) {
      if (screen === ROWS && start.echo < 5_000) continue;
      for (const [what, text] of Object.entries(MESSAGES).slice(0, screen in AT_PROMPTS ? 1 : 2)) {
        const w = await sent({ ...start, text, above, prompt: '❯ ' });
        assert.ok(refused(w, STILL), `${how}, ${screen}, ${what}: ${w.said.message}, pasted ${w.pasted.length}, run ${w.ran.length}`);
        assert.ok(w.took >= 8_000 && w.took < 8_200, `${how}, ${screen}, ${what}: after ${w.took} ms`);
      }
    }
  }
});

test('an earlier run\'s box is none, either, when the pane gets narrower meanwhile and its rows are drawn anew', async () => {
  for (const [screen, above] of Object.entries({ ...SCREENS, ...AT_PROMPTS })) {
    for (const narrows of [40, 200, 1_000]) {
      const w = await sent({ echo: 133, box: 1_500, above, narrows });
      assert.ok(goes(w, TEXT), `${screen}, narrower after ${narrows} ms: ${w.said.message}, pasted at ${w.pasted}`);
    }
  }
});

test('a launcher that makes room for the real one is waited for, too, also by a message that comes in between', async () => {
  for (let again = 40; again < 300; again += 9) {
    for (const at of [0, again - 18, again - 9]) {
      const w = await sent({ at, again, echo: 300, box: 500, above: at ? ['$ claude'] : [] });
      assert.ok(goes(w, TEXT), `${again} ms after the start, message after ${at} ms: ${w.said.message}, pasted at ${w.pasted}`);
    }
  }
});

test('on a busy machine, where the box takes its time, a start is found under an earlier run\'s, also where no row names it', async () => {
  for (const [at, above] of [900, 2_000, 2_900].flatMap((ms) => [' $ cc', ' me@box  cc', '$ cc', ' $ claude'].map((row) => [ms, [...OLD_BOX, row]]))) {
    const w = await sent({ at, echo: 700, box: 3_000, above });
    assert.ok(goes(w, TEXT), `${at} ms after it began, under ${above.at(-1)}: ${w.said.message}, pasted at ${w.pasted}`);
  }
});

test('nothing else waits: not a Claude Code that has drawn something, no other program, and no sign-in', async () => {
  const none = { at: 5_000, echo: Infinity };
  const has = (asks, x, y, shown) => ({ at: 5_000, echo: 133, box: 342, asks, cursor: { x, y, shown } });
  for (const [what, how] of Object.entries({
    'one with a screen that is not known here': { ...has(['  Fast mode', '', '  esc to cancel'], 0, 4, false), at: 30_000 },
    'one with a field to type in': has(['  Add directory', '', '  > ', '  esc to cancel'], 4, 3, false),
    'one with a box that is not known here, and the cursor in sight in that': has(['╭──────╮', '│ >    │', '╰──────╯'], 4, 2, true),
    'one that has opened an editor': { ...has(['', '~', '~', '"notes" [New]'], 0, 1, true), at: 30_000 },
    'one with a last row like a shell\'s, the cursor out of sight': { ...has(['Press any key'], 0, 2, false), at: 30_000 },
    'another program': { ...none, name: 'cat' }, 'one on another machine': { ...none, name: 'ssh' },
    'a sign-in that waits for its code': { ...none, above: ['Browser didn\'t open? Use the url below to sign in', '', 'Paste code here if prompted > '] },
    'one with a screen that is not known here, and no stty': { ...has(['  Fast mode', '', '  esc to cancel'], 0, 4, false), at: 30_000, stty: 'fails' },
  })) {
    const w = await sent(how);
    assert.deepEqual([w.pasted.length, w.enters.length], [1, 1], what);
    assert.ok(w.pasted[0] - w.now + 60_000 + w.took < 100, `${what}: typed after ${w.pasted[0] - w.now + 60_000 + w.took} ms`);
  }
});

test('for a while a screen that is not known here, the cursor at the edge, may be a start: it gets no message before that is over', async () => {
  // Half a minute, and five seconds with a box there, as one would leave it that parks its cursor.
  for (const [what, over, asks, cursor] of [
    ['a dialog', 30_000, ['  Fast mode', '', '  esc to cancel'], { under: true, hidden: true }],
    ['an editor', 30_000, ['', '~', '~', '"notes" [New]'], { x: 0, y: 2, shown: true }],
    ['a box', 5_000, [RULE, '❯ ', RULE, '  ? for shortcuts'], { under: true, hidden: true }],
  ]) {
    for (const at of [400, 3_000, over - 7_000, over - 100].filter((ms) => ms > 0)) {
      const w = await sent({ at, echo: 133, box: 342, asks, cursor, above: ['$ claude'] });
      const right = over - at > 8_000 ? refused(w, STILL) : w.pasted.length === 1 && w.enters.length === 1 && w.pasted[0] > over && w.pasted[0] < over + 200;
      assert.ok(right, `${what}, ${at} ms after its start: ${w.said.message}, typed at ${w.pasted}`);
    }
  }
});

test('a dialog that takes no message, the cursor in sight under it, is taken for a start: nothing is typed, and the sender is told', async () => {
  // With CLAUDE_CODE_ACCESSIBILITY. Typed there the message is lost, and its Enter answers the dialog.
  for (const [what, blank] of [['inline', 1], ['on a screen of its own, which it fills', 28]]) {
    const w = await sent({ at: 50_000, echo: 133, box: 342, asks: ['  Fast mode', ...Array(blank).fill(''), '  esc to cancel'], cursor: UNDER });
    assert.ok(refused(w, STILL) && w.took < 8_200, `${what}: ${w.said.message || w.said.submitted} after ${w.took} ms, typed ${w.pasted.length} times`);
  }
});

test('a terminal whose reading hangs is asked once, for three seconds at most', async () => {
  const w = await sent({ at: 5_000, echo: 133, box: 342, asks: ['  Fast mode'], stty: 'hangs' });
  assert.deepEqual([w.reads, w.pasted.length], [1, 1]);
  assert.ok(w.pasted[0] < 8_100, `typed after ${w.pasted[0] - 5_000} ms`);
});

test('a start is found by its cursor where the terminal cannot be asked', async () => {
  for (const stty of ['fails', 'hangs']) {
    for (const at of [0, 40, 200]) {
      const w = await sent({ at, echo: 133, box: 342, stty });
      assert.ok(goes(w, TEXT), `${at} ms after the start, stty ${stty}: pasted at ${w.pasted}`);
    }
  }
});

test('where the box is there it goes in at once, and the terminal and the processes are asked only when the cursor is in sight and not in the box', async () => {
  // Typed at a prompt, its caret is in the fifth row there; a search in what was typed is under it.
  for (const [cursor, reads] of [[{}, 0], [{ x: 2, y: 4, shown: true }, 0], [{ x: 40, y: 4, shown: true }, 0], [{ x: 18, y: 6, shown: true }, 1]]) {
    const w = await sent({ at: 1_000, echo: 133, box: 342, cursor, above: ['$ claude'] });
    assert.deepEqual([w.submitted, w.said.submitted, w.reads, w.lists, w.took < 200], [[TEXT], true, reads, reads, true], JSON.stringify(cursor));
  }
});

test('a box is its own, wherever the cursor stands, where the pane was made for it, and where there was time enough to draw it', async () => {
  // As a Claude Code that never hides its cursor would leave it: at the start of the row under everything. No 2.1.355 does.
  const cursor = { x: 0, y: 9, shown: true };
  const own = { echo: 133, box: 342, cursor, above: ['some text of the shell\'s'], own: true };
  const typed = { ...own, own: false, above: [' $ claude'] };
  // A status line of somebody's own may begin at the edge, and a box may have a top that no reading knows.
  const [edge, unread] = [{ status: 'main, 12 files' }, { rule: `${'─'.repeat(60)} \u5099\u4efd ${'─'.repeat(10)}` }];
  for (const [what, how] of Object.entries({
    'just drawn, in a pane of its own': { ...own, at: 400 }, 'the same later': { ...own, at: 100_000 },
    'the same, its top not known': { ...own, ...unread, at: 2_000 },
    'typed at a prompt two seconds ago': { ...typed, at: 2_000 }, 'the same, its top not known': { ...typed, ...unread, at: 2_000 },
    'typed at a prompt half a minute ago, a row at the edge under its box': { ...typed, ...edge, at: 31_000 },
  })) {
    const w = await sent(how);
    assert.deepEqual([w.submitted, w.said.code, w.took < 4_000], [[TEXT], undefined, true], `${what}: ${w.said.message} after ${w.took} ms`);
  }
  // But one that only prints keeps the echo on, however long it runs, and an earlier run's box says nothing about it.
  const prints = await sent({ echo: Infinity, ends: 200_000, at: 100_000, above: [...OLD_BOX, ' $ claude -p'] });
  assert.ok(refused(prints, STILL), prints.said.message);
});

const LEFT = { at: 5_000, echo: 133, box: 342, ends: 4_000 };       // it was over a while ago
test('to a shell that is alone in the pane nothing is typed, whatever its prompt looks like, and the answer is the one that it has at `$`', async () => {
  const said = [409, typing.submitRefusal({ shell: true }), 'shell', undefined, ['typing: s: refusing to submit into a shell prompt — claude is not running here']];
  for (const prompt of ['$ ', '% ', '❯ ', '~ ❯ ', '➜  garden-shed ', `${RULE}\n❯ `, '❯ git sta', '$ git sta', ...Object.values(PROMPTS).map(([its]) => its)]) {
    for (const above of [[], ['$ claude'], [...OLD_BOX, '$ claude'], [...OLD_BOX, ' $ claude']]) {
      for (const how of [{}, { text: MESSAGES['several lines'] }, { text: 'touch notes', shell: true }]) {
        const w = await sent({ ...LEFT, ...how, prompt, above });
        assert.deepEqual([w.said.code, w.said.message, w.said.reason, w.said.typed, w.journal, w.pasted, w.bangs, w.enters, w.ran, w.line], [...said, [], [], [], [], ''],
          `${JSON.stringify(prompt)}, ${above.length} rows above, ${JSON.stringify(how)}: ${w.said.message}`);
        assert.equal(w.lists, 2, 'each of the two looks reads the list of all processes once: that holds up the daemon');
      }
    }
  }
});

test('what the Screen tab types goes to a shell as ever: text with no Enter', async () => {
  for (const prompt of ['$ ', '❯ ']) {
    const w = await sent({ ...LEFT, submit: false, prompt });
    assert.deepEqual([w.said.ok, w.line, w.pasted.length, w.ran], [true, TEXT, 1, []], prompt);
  }
});

test('where Claude Code ends while a message is on its way no shell runs that, and no answer says that it was sent', async () => {
  for (const prompt of ['$ ', '❯ ', '~ ❯ ', ' me@box \ue0b0 ']) {
    for (const how of [{}, { text: MESSAGES['several lines'] }, { text: 'touch notes', shell: true }]) {
      const wrong = [];
      const left = new Set();                                  // of the answers that name a shell: whether they say that it was typed, and what of it was run; and whether it was
      for (let ms = 0; ms < 420; ms += 2) {
        const w = await sent({ ...how, at: 5_000, echo: 133, box: 342, ends: 5_000 + ms, prompt, above: ['$ claude'] });
        // In the very call that pastes it, or presses the Enter, it may end unseen.
        const unseen = [...w.pasted, ...w.enters].some((at) => w.ends > at - 3 && w.ends <= at);
        if (!unseen && (w.ran.length || (w.said.submitted === true && !w.submitted.length))) wrong.push([ms, w.ran.length, w.said.code || w.said.submitted]);
        const run = /Its last line was NOT run; those above it may have been/.test(w.said.message) ? 'not the last line' : /it was NOT run/.test(w.said.message) ? 'nothing' : '';
        if (w.said.reason) left.add([w.said.code, w.said.reason, w.said.typed, run, w.pasted.length > 0].join());
      }
      assert.deepEqual(wrong, [], `${JSON.stringify(prompt)}, ${JSON.stringify(how)}: ended after ms, run, answer`);
      assert.deepEqual([...left].sort(), ['409,shell,,,false', `409,shell,true,${/\n/.test(how.text) ? 'not the last line' : 'nothing'},true`], `${JSON.stringify(prompt)}, ${JSON.stringify(how)}`);
    }
  }
});

/**
 * One pass of the queue over [texts], two by default: how the wait for a box went at each send (null: there was none; 'shell':
 * a shell was found there), what holds the pane at each look, and what else that has [seen]. [meanwhile] is what happens to
 * the queue during such a wait, or [early], while the send has its first look.
 */
async function passOver(waits, { holds = [], seen = [], alone = () => false, texts = ['first', 'second'], meanwhile = () => { }, early = false } = {}) {
  const did = [], settled = [];
  const q = { pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0,
    entries: texts.map((text) => ({ id: text, text, kind: 'text', at: Date.now(), submit: true, settle: (v) => settled.push([text, v.delivered, v.dropped || (v.result && v.result.message) || null, ...(v.result && v.result.reason ? [v.result.reason] : [])]) })) };
  const sendQueues = new Map([['s', q]]);
  const { fns } = lift(['pumpQueue', 'failQueued', 'failSend', 'refusedByShell'], {
    log: () => { }, typing, queueFor: () => q, sendQueues, sessionBorn: new Map(), sessionExists: async () => sendQueues.has('s'), armQueueTimer: () => { if (did.at(-1) !== 'later') did.push('later'); },
    checkGates: async () => { did.push('look'); return { idle: true, composer: true, composerEmpty: true, composerHolds: '', sessionState: { state: 'idle' }, paneWhy: holds.shift() || null, ...seen.shift() }; },
    shellAlone: async () => alone(q),
    sendTextToPane: async (_, text) => {
      const wait = waits.shift();
      if (!wait) { did.push(text); return { ok: true, submitted: true }; }
      if (wait === 'shell') return { ok: false, code: 409, message: 'a shell', reason: 'shell' };
      if (early) meanwhile(q, fns);
      return { ok: false, code: 409, message: 'still starting', start: async () => {
        did.push(`${text} waits`);
        if (!early) meanwhile(q, fns);
        return wait === 'box' ? null : { ok: false, code: 409, message: `no box: ${wait}` };
      } };
    },
    draftHeld: new Set(), unmarkedHeld: new Map(), lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3_000, EMPTY_BOX_WAIT_MS: 60_000, deliveryShownUp: () => true, transcriptSize: () => null,
    noteTypedSend: () => { }, noteIntoDraft: () => { }, clearIntoDraft: () => { }, unseenDelivery: new Map(),
  }, { constants: ['notTyped', 'START_OVER'] });
  await fns.pumpQueue('s');
  return { did, settled, left: q.entries.map((e) => e.text) };
}
test('after that wait the queue looks at the pane again before it types, once; without a box its pass is over', async () => {
  assert.deepEqual(await passOver(['box']), { did: ['look', 'first waits', 'look', 'first', 'look', 'second'], settled: [['first', true, null], ['second', true, null]], left: [] });
  assert.deepEqual(await passOver(['box'], { holds: [null, 'modal'] }), { did: ['look', 'first waits', 'look', 'later'], settled: [], left: ['first', 'second'] });
  assert.deepEqual(await passOver(['box', 'box'], { texts: ['first'] }), { did: ['look', 'first waits', 'look', 'first waits'], settled: [['first', false, 'still starting']], left: [] });
  for (const start of ['none', 'over']) {
    assert.deepEqual(await passOver([start]), { did: ['look', 'first waits', 'later'], settled: [['first', false, `no box: ${start}`]], left: ['second'] }, start);
  }
});

test('the queue, too, says in a word that a shell is left, where that is why; but not of a message that has waited for a start', async () => {
  const shell = { composer: false, shell: true };              // at a prompt that it knows for a shell's
  const said = async (waits, how, text = 'first') => (await passOver(waits, { ...how, texts: [text] })).settled.map(([, ...answer]) => answer);
  const alone = () => true;                                    // under a question that nobody asks any more
  for (const how of [{ seen: [shell] }, { holds: ['modal'], alone }, { holds: ['trust'], alone }]) {
    assert.deepEqual(await said([], how), [[false, typing.submitRefusal({ shell: true }), 'shell']], JSON.stringify(how));
  }
  assert.deepEqual(await said(['shell'], {}), [[false, 'a shell', 'shell']]);
  // What an app then gives that shell by itself was meant for a Claude Code.
  for (const [waits, how] of [[['box'], { seen: [{}, shell] }], [['box'], { holds: [null, 'trust'], alone }], [['box', 'shell'], {}]]) {
    const [[delivered, message, reason]] = await said(waits, how);
    assert.ok(!delivered && GONE.test(message) && !reason, `${message} (${reason})`);
  }
  for (const [seen, text] of [[{ shellMode: true }, 'first'], [{}, '!first']]) {
    const [[delivered, message, reason]] = await said([], { seen: [seen] }, text);
    assert.ok(!delivered && /shell mode/.test(message) && !reason, `${message} (${reason})`);
  }
});

test('during that wait a message is in the queue, where it can be deleted and reworded, and goes with it when the session ends', async () => {
  const seen = [];
  const change = (action, newText = null) => (q) => {
    const { queued, delivering, blockedBy } = typing.typingSnapshot(q);
    const { result } = queueEdit.editHeld(q, 'first', { action, newText }, { delivered: new Set() });
    seen.push([queued, delivering, blockedBy, result]);
  };
  assert.deepEqual(await passOver(['box'], { meanwhile: change('delete') }), { did: ['look', 'first waits', 'look', 'second'], settled: [['first', false, 'deleted'], ['second', true, null]], left: [] });
  assert.deepEqual(await passOver(['none'], { meanwhile: change('delete') }), { did: ['look', 'first waits', 'later'], settled: [['first', false, 'deleted']], left: ['second'] });
  assert.deepEqual((await passOver(['box'], { meanwhile: change('edit', 'other words') })).did, ['look', 'first waits', 'look', 'other words', 'look', 'second']);
  assert.deepEqual(seen, [[2, false, 'starting', 'deleted'], [2, false, 'starting', 'deleted'], [2, false, 'starting', 'edited']]);
  // The same while the queue looks who reads a pane that shows a question.
  const alone = (q) => { if (q.entries[0].text === 'first') change('delete')(q); return true; };
  assert.deepEqual((await passOver([], { holds: ['modal', null], alone })).settled, [['first', false, 'deleted'], ['second', true, null]]);
  // Its session ends, or has just been let go of when the wait begins: each sender is told, once, and nothing is typed.
  const ends = (_, { failQueued }) => failQueued('s', 'it has ended');
  for (const start of ['box', 'none']) {
    assert.deepEqual(await passOver([start], { meanwhile: ends }), { did: ['look', 'first waits'], settled: [['first', false, 'it has ended'], ['second', false, 'it has ended']], left: [] }, start);
    assert.deepEqual(await passOver([start], { meanwhile: ends, early: true }),
      { did: ['look', 'first waits'], settled: [['second', false, 'it has ended'], ['first', false, start === 'box' ? 'still starting' : 'no box: none']], left: [] }, `${start}, before the wait`);
  }
});

test('when the queue has held messages for a start for long enough, the journal says that, and not that they are typed', async () => {
  const journal = [];
  const { fns: { startupGate } } = lift(['startupGate'], { typing, STARTUP_GRACE_MS: 60_000, log: (l) => journal.push(l), launchingAt: new Map(), unmarkedHeld: new Set(['theirs']),
    launchAgeMs: (name) => (name === 'ours' ? 62_000 : null), paneStartFacts: async () => ({ ageMs: 62_000, startCommand: 'claude; exec "$SHELL" -l' }) });
  for (const name of ['ours', 'theirs']) assert.equal(await startupGate(name, ['$ claude']), false);
  assert.deepEqual(journal.map((l) => [/: no composer 62s after/.test(l), /messages are no longer held for that/.test(l), /sending into/.test(l)]), [[true, true, false], [true, true, false]], journal.join('\n'));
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
    assert.deepEqual([over.pasted.length, over.enters.length, over.ran, over.said.code, over.said.reason, over.said.typed], [1, 0, [], 409, 'shell', true], prompt);
    assert.match(over.said.message, /stopped running in this session/);
  }
});
