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
/** Claude Code 2.1.355, 40 starts: ms until the echo goes off, and until the box is drawn. */
const STARTS = {
  'from memory': [30, 202], 'from memory, at worst': [58, 286], 'from the disk': [133, 342], 'from the disk, at worst': [172, 553],
  'one that echoes until it draws': [1_500, 1_500],
};
/** What the screen shows above it: nothing where the pane was made for it, else what was there when it was started by hand. */
const SCREENS = {
  'a new pane': [],
  'an earlier run': ['❯ What is in the notes?', '', '● Two lists.', '', '$ claude', ''],
  'the same message, from an earlier run': [`❯ ${TEXT}`, '', '● Done.', '', '$ claude', ''],
  'an earlier run\'s box': ['● Two lists.', '', RULE, '❯ ', RULE, '  ? for shortcuts', '', 'Resume this session with:', 'claude --resume 0b5c', '$ claude', ''],
};

let p;                                                         // the pane at hand
const pass = (ms) => { p.now += ms; if (p.typed === null && p.now >= p.box) p.typed = p.keeps ? p.early.replace(/\r/g, '') : ''; };
function arrives(text) {
  if (p.typed === null) { p.early += text; if (p.now < p.echo || p.shows) p.shown += text.replace(/\r/g, '\n'); return; }
  for (const part of text.split(/(\r)/)) if (part === '\r') { if (p.typed) p.submitted.push(p.typed); p.typed = ''; } else p.typed += part;
}
const picture = () => [...p.above, ...p.shown.split('\n'), ...(p.typed === null ? [] : ['', RULE, `❯ ${p.typed}`, RULE, '  ? for shortcuts'])];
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
// The login shell has the pane, and the program is its child, in front.
const processes = () => ({ 100: ['bash', 1], 101: [p.now < p.born ? 'bash' : p.name, 100] });
const { fns } = lift(['sendTextToPane', 'pasteOnce', 'waitForPasteToLand', 'recoverLostPaste', 'enterAfterLook', 'confirmSubmitted', 'capturePaneLines',
  'echoesForClaude', 'paneNow', 'paneReader', 'readsTerminal', 'processNow', 'isLoginShell'], {
  typing, runtimeLib, path, process, run, sleep: async (ms) => { pass(ms); },
  runStdin: async (_, __, text) => { pass(2); p.buffer = text; return answer(''); },
  procParents: () => new Map(Object.entries(processes()).map(([pid, [, ppid]]) => [Number(pid), { ppid, start: '5000' }])),
  fs: {
    readlinkSync: () => '/dev/pts/7', readdirSync: () => ['0', '1', '2'],
    readFileSync: (file) => {
      const [, , pid, what] = file.split('/');
      const [comm, parent] = processes()[pid];
      if (what === 'stat') return `${pid} (${comm}) S ${parent} 101 100 7 101 ${Array(13).fill(0).join(' ')} 5000 0`;
      return what === 'cmdline' ? `${comm}\0` : 'SHELL=/bin/bash\0';
    },
  },
  Date: class extends Date { static now() { return 1_700_000_000_000 + p.now; } },
  rememberPaste: () => { }, notePasteOutcome: () => { }, log: (l) => p.journal.push(l),
}, { constants: ['PASTE_BEAT_MS'] });

/**
 * [TEXT] sent [at] ms after a program was started in the pane, and all that comes of it. The program's terminal echoes
 * until [echo], and its box is drawn at [box]. What came before the box stands in it then without its Enter, or is lost
 * ([keeps] false). [shows]: it shows what is typed itself, with the echo off. [stty]: 'flags', 'fails' or 'hangs'.
 * Until [born] it is a script that only then becomes that program.
 */
async function sent({ at = 0, born = 0, echo, box, name = 'claude', keeps = true, shows = false, above = [], stty = 'flags' }) {
  p = { now: 0, born, echo, box, name, keeps, shows, above, stty, early: '', shown: '', typed: null, buffer: '', submitted: [], enters: [], pasted: [], journal: [], reads: 0 };
  pass(at);
  const said = await fns.sendTextToPane('s', TEXT);
  const took = p.now - at;
  pass(20_000);
  return { ...p, said, took };
}

test('whenever the message comes during a start, it is sent once, and the answer says so', async () => {
  for (const [how, [echo, box]] of Object.entries(STARTS)) {
    for (const [screen, above] of Object.entries(SCREENS)) {
      const left = [];
      // With the echo off, the same words from before are taken for it, as on every pane.
      for (let at = 0; at <= (above.includes(`❯ ${TEXT}`) ? echo - 12 : box + 50); at += 3) {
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
      for (let at = 0; at < echo - 10; at += 10) {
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

test('with no box after three seconds it goes on as it does without an echo, and does not say that it was sent', async () => {
  const w = await sent({ echo: 9_000, box: 9_500 });
  assert.deepEqual([w.said.ok, w.said.submitted, w.enters.length, w.pasted.length], [true, null, 1, 1]);
  assert.ok(w.took >= typing.PASTE_SETTLE_MS && w.took < typing.PASTE_SETTLE_MS + 300, `after ${w.took} ms`);
  assert.match(w.journal.join('\n'), /never appeared/);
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
