'use strict';
// The wait after a question that can end Claude Code, in memory: the daemon's own queue pump, gate and mark
// (lifted out of huginn-appd.js), over stand-ins for tmux, /proc, the clock and the paste. A test says what
// the programs in the pane have written and which of them run, and sees what is typed there.
//
// Not a test file (no `.test.js`), so `node --test test/*.test.js` skips it.

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { lift } = require('./appd-lift');
const typing = require('../lib/typing');
const paneLib = require('../lib/pane');
const runtimeLib = require('../lib/runtime');
const sideLib = require('../lib/sidequestion');

const ROWS = 24;
const NAME = 'p';
const PANE_PID = 100;

/** The account question of 2.1.355 as it is drawn, from its frame down. */
const QUESTION = (() => {
  const real = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'account-dialog-80.txt'), 'utf8').trimEnd().split('\n');
  return real.slice(real.findIndex((l) => l.includes('▔▔▔'))).join('\n');
})();
/** Claude Code's prompt box, and an earlier run's, which looks the same. */
const BOX = [`${'─'.repeat(80)}`, '❯ ', `${'─'.repeat(80)}`, '  ? for shortcuts', ''].join('\n');

function world() {
  const born = 1_700_000_000;
  const w = { typed: [], over: [] };
  let now = (born + 3600) * 1000;
  let written = '';
  let alternate = false;
  let hook = null;
  let keysAt = null;
  let processes = new Map();

  /** What the pane's 24 rows show of it, and where the cursor is: behind the last thing written. */
  const pane = () => {
    const rows = written.split('\n');
    const seen = rows.slice(-ROWS);
    return {
      picture: [...seen, ...Array(ROWS - seen.length).fill('')].map((r) => r.replace(/ +$/, '')).join('\n'),
      x: [...paneLib.stripAnsi(seen.at(-1))].length,
      y: seen.length - 1,
    };
  };
  const run = async (cmd, args) => {
    await null;
    const { picture, x, y } = pane();
    const facts = { session_name: NAME, alternate_on: Number(alternate), session_created: born, pane_pid: PANE_PID, cursor_x: x, cursor_y: y };
    const said = args[0] === 'display-message' ? `${args[4].replace(/#\{(\w+)\}/g, (_, k) => facts[k] ?? '')}\n` : '';
    return { err: null, stdout: said + (args.includes('capture-pane') ? `${picture}\n` : '') };
  };

  const proc = (pid) => {
    const p = processes.get(Number(pid));
    if (!p) throw Object.assign(new Error('ENOENT'), { code: 'ENOENT' });
    return p;
  };
  const procFs = {
    statSync: fs.statSync,
    readdirSync: (dir) => (dir === '/proc' ? [...processes.keys()].map(String) : ['0', '1', '2']),
    readlinkSync: (file) => { proc(file.split('/')[2]); return '/dev/pts/7'; },
    readFileSync: (file) => {
      const [, , pid, what] = file.split('/');
      const p = proc(pid);
      if (what === 'stat') return `${pid} (${p.name}) S ${p.parent} 100 100 7 100 ${Array(13).fill(0).join(' ')} ${p.started} 0`;
      if (what === 'cmdline') return `${p.name}\0`;
      if (what === 'comm') return `${p.name}\n`;
      if (what === 'status') return 'SigIgn:\t0000000000384004\nSigCgt:\t000000004b813efb\n';                 // as a shell at its prompt has them
      if (what === 'environ') return `SHELL=/bin/${processes.get(PANE_PID).name}\0`;
      throw new Error(`no stand-in for ${file}`);
    },
  };

  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  const { fns } = lift(['pumpQueue', 'failSend', 'failQueued', 'checkGates', 'startupGate', 'promptSettling', 'noteAsker', 'noteExitAsked',
    'exitQuestionUp', 'paneNow', 'paneReader', 'stillReads', 'isLoginShell', 'readsTerminal', 'onTerminal', 'parentsLately', 'processNow', 'procParents', 'capturePaneLines',
    'shellAlone', 'onlyShell', 'refusedByShell'], {
    typing, paneLib, runtimeLib, sideLib, os, path, fs: procFs, run, process, log: () => { }, sleep: async (ms) => { now += ms; },
    Date: class extends Date { static now() { return now; } },
    detectPrompt: paneLib.detectPrompt, accountDialogUp: paneLib.accountDialogUp, parentsRead: { at: 0, parents: new Map() },
    queueFor: () => q, sendQueues: new Map([[NAME, q]]), sessionBorn: new Map([[NAME, born]]), panePids: new Map([[NAME, PANE_PID]]), sessionExists: async () => true,
    readSessionState: () => hook, transcriptPath: () => null, launchAgeMs: () => null, STARTUP_GRACE_MS: 60_000,
    paneStartFacts: async () => ({ ageMs: 3_600_000, startCommand: 'claude; exec "$SHELL" -l' }), launchingAt: new Map(),
    armQueueTimer: () => { }, unmarkedHeld: new Set(), draftHeld: new Set(), humanSpokeSince: async () => false, familyProbe: null,
    lastPastedText: () => null, liveKeysAgoMs: () => (keysAt === null ? null : now - keysAt), LIVE_KEYS_WINDOW_MS: 60_000, EMPTY_BOX_WAIT_MS: 600_000,
    deliveryShownUp: () => true, noteOwnPrompt: () => { }, transcriptSize: () => null, noteTypedSend: () => { }, noteIntoDraft: () => { },
    clearIntoDraft: () => { }, unseenDelivery: new Map(),
    sendTextToPane: async (_, text) => { w.typed.push(`${text} -> ${[...processes.values()].at(-1).name}`); return { ok: true, submitted: null }; },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED', 'exitAsked', 'PROMPT_BACK_MAX_MS', 'PROMPT_GAVE_UP', 'PASTE_BEAT_MS'] });

  return Object.assign(w, {
    /** The terminal is cleared and `text` written to it, on its alternate screen or not. */
    shows(text, { alt = false } = {}) { written = text; alternate = alt; },
    writes(text) { written += text; },
    later(ms) { now += ms; },
    /** Somebody types in the Screen tab, or an app does, for a line at a shell: the text, and then its Enter. */
    keys() { keysAt = now; },
    /** The word that Claude Code's hook has written last. */
    hookSays(state) { hook = { state, ts: now }; },
    /** What runs in the pane, each started by the one before it; the last has the terminal. */
    runs(...names) { processes = new Map(names.map((name, i) => [PANE_PID + i, { name, parent: i ? PANE_PID + i - 1 : 1, started: now }])); },
    /** A person's message, or with no [submit] what the Screen tab types, and what became of it: `w.over` has the ones that were given back, and why. */
    send(text, { submit = true } = {}) {
      q.entries.push({ id: text, text, at: now, automated: false, submit, born, settle: (r) => { if (r.result && !r.result.ok) w.over.push([text, r.result.message]); } });
    },
    waiting: () => q.entries.map((e) => e.text),
    blockedBy: () => q.blockedBy,
    pump: () => fns.pumpQueue(NAME),
    /** A look at the pane, as every poll of an app's is one. */
    look: () => fns.promptSettling(NAME, pane().picture.split('\n')),
  });
}

module.exports = { world, QUESTION, BOX };
