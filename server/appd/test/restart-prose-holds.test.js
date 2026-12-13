'use strict';
// A restart is never held by conversation text (Train O, O3). Two reads that only ever ADD a hold
// took a row of a reply for Claude Code's own: the working-row read (typing.workingRowShows, its
// end-of-row branch for the rows Claude Code draws with no glyph, Train N's N4) and the mode-hint
// read of the background count (pane.parseBackgroundHint `anywhere`, read by backgroundCount). A
// false hold delays the restart for as long as the text stays on the screen. On the real
// lib/typing, lib/pane, lib/runtime and lib/sidequestion; tests 4 and 5 lift the daemon's own
// restart path (cycleSession, restartHold, backgroundCount, quitClaude, submitExit, awaitQuit,
// enterAfterLook, finishRestart, checkGates, startupGate, paneStartFacts) and feed it
// labelled-box-confirm's stand-in pane, tmux and transcript: no daemon, no tmux, no port, no disk
// but the fixtures.
//
//   1  reply prose word-wrapped right after "agents" and right after "conversation", and a reply
//      whose own lines end there, above an idle box: no work, at 80 and 44 columns, at any height;
//   2  every N4 layout still holds (the compacting row in each frame of its glyph and with the
//      glyph hidden, the agents row with its bullet drawn and blinked away, with and without the
//      agents' type), and so does each such row the terminal cuts right after its words, at the
//      width that cuts it there, its ellipsis starting the next row;
//   3  the background count's hint read: a reply row above a drawn box that begins with a mode
//      glyph and names background work counts nothing when the footer under the box counts
//      nothing; the real hint under the box still counts; with no box drawn (a dialog in its
//      place) the reply row is still read, so a monitor is still counted there;
//   4  the restart through the stand-in pane: the reply text of 1 above the box lets the /exit and
//      its Enter go; a compacting or agents row, whole or cut right after its words, at the look
//      that goes with the Enter holds that Enter;
//   5  the restart through the stand-in pane: the reply rows of 3 above a drawn box let the
//      restart go on; a real hint under the box that counts work holds it as background with no
//      key; the lifted backgroundCount counts 0 above a drawn box and still counts the reply row
//      with no box drawn.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./appd-lift');
const pane = require('../lib/pane');
const typing = require('../lib/typing');
const runtimeLib = require('../lib/runtime');
const sideLib = require('../lib/sidequestion');

const DIR = path.join(__dirname, 'fixtures', 'prompts');
const load = (name) => fs.readFileSync(path.join(DIR, name), 'utf8').split('\n');
const NBSP = String.fromCharCode(0xa0);
const rule = (w) => '─'.repeat(w);

// ---- 1 and 2: typing.workingRowShows -------------------------------------------------------

/** The composer box and its footer, `w` columns wide; under 40 columns a footer that fits. */
const boxAt = (w) => [rule(w), '❯' + NBSP, rule(w),
  ...(w >= 40 ? ['  [user] Opus 5 · main', '  ⏵⏵ auto mode on (shift+tab to cycle)'] : ['  ? for shortcuts'])];
const TOP = ['● Bash(npm test)', '  ⎿  Done', '', '● The tests pass.', ''];
const REPLY = '● A reply that names nothing';
const TIP = '  ⎿ ' + NBSP + 'Tip: Connect Claude to your IDE · /ide';
const TASKS = (n) => Array.from({ length: n }, (_, i) => `${i === 0 ? '  ⎿  ' : '     '}☐ Step ${i + 1} of the plan, run the tests…`);

/** A greedy word wrap at `w` columns; `indent` leads each next row (N4's). */
function wordWrap(row, w, indent = '') {
  if (row.length <= w) return [row];
  const out = [];
  let cur = row.match(/^\s*/)[0];
  let fresh = true;
  for (const word of row.trim().split(/\s+/)) {
    const next = fresh ? cur + word : `${cur} ${word}`;
    if (next.length > w && !fresh) { out.push(cur); cur = indent + word; } else cur = next;
    fresh = false;
  }
  out.push(cur);
  return out;
}
/** The terminal's own wrap: the row cut at exactly `w` columns (N4's). */
function hardCut(row, w) {
  const out = [];
  for (let i = 0; i === 0 || i < row.length; i += w) out.push(row.slice(i, i + w));
  return out;
}
/** `rows` at `w` columns: word-wrapped with each row's indent carried on, and cut by the terminal. */
const layouts = (rows, w) => [
  ['word', rows.flatMap((r) => wordWrap(r, w, r.match(/^\s*/)[0]))],
  ['cut', rows.flatMap((r) => hardCut(r, w))],
];
/** Where above the box the rows show (N4's heights). */
const HEIGHTS = {
  'under a blank row': (rows) => [...TOP, ...rows, ''],
  'right under a reply': (rows) => [REPLY, ...rows, ''],
  'the first row': (rows) => [...rows, ''],
  'a tip, 14 tasks and a rule under it': (rows, w) => [...TOP, ...rows, TIP, ...TASKS(14), '', rule(Math.min(40, w)), ''],
  '40 transcript rows over it': (rows) => [...Array.from({ length: 8 }, () => TOP).flat(), ...rows, ''],
};
/** The laid-out `rows` at every height over a box `w` columns wide, as [height, screen]. */
const everyHeight = (laid, w) => Object.entries(HEIGHTS).map(([h, at]) => [h, [...at(laid, w), ...boxAt(w)]]);
/** Is `rows` a greedy word wrap at `w` columns: every row fits, and the next row's first word did not? */
const greedy = (rows, w) => rows.every((r, i) => r.length <= w
  && (i === rows.length - 1 || r.length + 1 + rows[i + 1].trim().split(/\s+/)[0].length > w));

/** Reply prose as Claude Code word-wraps it, `w` columns wide: a row starts with the words and ends right after them. */
const PROSE = {
  80: [
    ['● I sent one agent into each folder, as the docs describe, and the screen shows',
      '  Running 3 Explore agents',
      '  https://docs.example.com/claude-code/sub-agents/running-several-at-once'],
    ['● When the context fills up, Claude Code summarises it and the screen shows',
      '  Compacting conversation',
      '  https://docs.example.com/claude-code/costs#reduce-token-usage-with-compact'],
  ],
  44: [
    ['● Each folder got its own agent, so it shows', '  Running 3 Explore agents', '  server/appd/lib/typing.js'],
    ['● When the context fills up, the screen says', '  Compacting conversation', '  server/appd/lib/pane.js'],
  ],
};
/** A reply whose own lines end right after the words (headings, a list with no marks). */
const HEADINGS = ['● Two rows have no spinner glyph:', '', '  Compacting conversation', '', '  Running 3 Explore agents', '',
  '  Running 2 agents', '', '  Neither is on the screen now.'];

test('1: reply prose wrapped right after "agents" or "conversation", and reply lines that end there, above an idle box: no work, at 80 and 44 columns, at any height', () => {
  const held = [];
  for (const [cols, paragraphs] of Object.entries(PROSE)) {
    const w = Number(cols);
    for (const rows of paragraphs) {
      assert.ok(greedy(rows, w), `a word wrap at ${w} columns: ${JSON.stringify(rows)}`);
      for (const [h, screen] of everyHeight(rows, w)) if (typing.workingRowShows(screen)) held.push(`${rows[1].trim()} at ${w}, ${h}`);
    }
  }
  for (const w of [80, 44]) {
    assert.strictEqual(typing.workingRowShows([...TOP, ...boxAt(w)]), false, `the box is read at ${w} columns`);
    for (const [h, screen] of everyHeight(HEADINGS, w)) if (typing.workingRowShows(screen)) held.push(`headings at ${w}, ${h}`);
  }
  assert.deepStrictEqual(held, [], `${held.length} screens of reply text held the restart as a working row`);
});

/** The live notice row's frames (∴ ∷ ∵ ∷); the compacting row is drawn in place of the spinner. */
const FRAMES = ['∴', '∷', '∵'];
const COMPACTING = 'Compacting conversation…';
const TREE = ['   ├─ Explore · 3 tool uses · 1.2k tokens', '   └─ Explore · 1 tool use · 0.4k tokens'];
const AGENTS = ['● Running 2 agents…', '  Running 2 agents…', '● Running 3 Explore agents…', '  Running 3 Explore agents…'];

test('2: every N4 layout still holds, and so does each such row the terminal cuts right after its words, its ellipsis starting the next row', () => {
  const lost = [];
  const n4 = [...FRAMES.map((g) => [`${g} ${COMPACTING}`]), [`  ${COMPACTING}`], ...AGENTS.map((r) => [r, ...TREE])];
  for (const rows of n4) {
    for (const w of [80, 44]) {
      for (const [how, laid] of layouts(rows, w)) {
        for (const [h, screen] of everyHeight(laid, w)) if (!typing.workingRowShows(screen)) lost.push(`${rows[0]}, ${how} at ${w}, ${h}`);
      }
    }
  }
  assert.deepStrictEqual(lost.slice(0, 10), [], `${lost.length} N4 layouts lost their hold`);
  const cut = [];
  for (const whole of [`  ${COMPACTING}`, `∴ ${COMPACTING}`, ...AGENTS, '⏺ Running 2 agents…']) {
    const w = whole.length - 1;   // the width that cuts the row right before its ellipsis
    assert.strictEqual(typing.workingRowShows([...TOP, ...boxAt(w)]), false, `the box is read at ${w} columns`);
    const under = whole.includes('agents') ? TREE.flatMap((r) => hardCut(r, w)) : [];
    // The terminal's cut (the ellipsis at column 0 of the next row), and the ellipsis moved down alone, indented.
    for (const laid of [hardCut(whole, w), [whole.slice(0, w), '  …']]) {
      assert.strictEqual(laid[0], whole.slice(0, w));
      assert.ok(laid[1].trim().startsWith('…'), `the next row starts with the ellipsis: ${JSON.stringify(laid)}`);
      for (const [h, screen] of everyHeight([...laid, ...under], w)) if (!typing.workingRowShows(screen)) cut.push(`${JSON.stringify(laid)} at ${w}, ${h}`);
    }
  }
  assert.deepStrictEqual(cut, [], `${cut.length} working rows cut right after their words lost their hold`);
});

// ---- 3: pane.parseBackgroundHint `anywhere` ------------------------------------------------

const FOOTER_NONE = '  ? for shortcuts';   // the default mode: no mode-glyph row under the box
const NO_WORK = '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents';
const WORK = '  ⏵⏵ auto mode on · 1 shell, 1 monitor · ↓ to manage';
/** Reply rows that begin with a mode glyph and name background work: a quoted footer, a `▶` row. */
const HINTLIKE = [
  ['● While a shell runs, the footer reads:', '', '  ⏵⏵ accept edits on · 1 shell · ↓ to manage', ''],
  ['● Left over from the last run:', '', '  ▶ 2 shells and 1 monitor', ''],
];
const boxed = (above, footer) => [...TOP, ...above, rule(80), '❯' + NBSP, rule(80), footer];
/** A permission dialog in place of the box: no closed box is drawn. */
const DIALOG = [rule(80), ' Bash command', '', '   sleep 900', '', ' Do you want to proceed?', ' ❯ 1. Yes', '   2. No', '', ' Esc to cancel'];
const dialogUnder = (above) => [...TOP, ...above, ...DIALOG];
const total = (h) => (h ? h.total : 0);

test('3: the background count\'s hint read: a reply row like the hint above a drawn box counts nothing; the real hint under the box counts; with no box drawn the reply row is still read', () => {
  const [quoted, played] = HINTLIKE;
  for (const above of HINTLIKE) {
    const said = JSON.stringify(above);
    assert.strictEqual(total(pane.parseBackgroundHint(boxed(above, FOOTER_NONE), { anywhere: true })), 0,
      `a reply row above a drawn box whose footer counts nothing is no hint: ${said}`);
    assert.strictEqual(total(pane.parseBackgroundHint(boxed(above, NO_WORK), { anywhere: true })), 0, `the real hint counts nothing: ${said}`);
    assert.deepStrictEqual(pane.parseBackgroundHint(boxed(above, WORK), { anywhere: true }), { shells: 1, monitors: 1, agents: 0, total: 2 },
      `the real hint under the box counts its shell and monitor: ${said}`);
  }
  // No box drawn (a dialog took its place): the older read of the last ten rows, as before.
  assert.deepStrictEqual(pane.parseBackgroundHint(dialogUnder(quoted), { anywhere: true }), { shells: 1, monitors: 0, agents: 0, total: 1 });
  assert.deepStrictEqual(pane.parseBackgroundHint(dialogUnder(played), { anywhere: true }), { shells: 2, monitors: 1, agents: 0, total: 3 });
  assert.deepStrictEqual(pane.parseBackgroundHint(dialogUnder([]).concat(['  ⏵⏵ auto mode on · 1 monitor · ↓ to manage']), { anywhere: true }),
    { shells: 0, monitors: 1, agents: 0, total: 1 }, 'a monitor under a dialog is still counted');
  // The default read is unchanged: under a drawn box only, nothing with none.
  assert.strictEqual(pane.parseBackgroundHint(boxed(quoted, FOOTER_NONE)), null);
  assert.strictEqual(pane.parseBackgroundHint(dialogUnder(quoted)), null);
});

// ---- 4 and 5: the daemon's restart path over a stand-in pane --------------------------------

const HOLD_RECHECK_MS = 3000;
const POLL_MS = HOLD_RECHECK_MS + 400;
const QUEUE_MS = 10 * 60_000;
const WENT = 'relaunched: the quit went on';
const KEYS = new Set(['/exit', 'C-u', 'Enter']);
const sid = (n) => `00000000-0000-4000-8000-00000000000${n}`;

/**
 * labelled-box-confirm's stand-in Claude Code (quit-enter-rules-fix's pane, tmux and transcript),
 * its box's top rule plain, with `above` drawn over the box and `footer` in the fixture's hint row
 * under it. `spinRows` are drawn over the box from the last look (read 5) of the first poll that
 * has the /exit in the box until the next poll. An Enter on /exit draws the exit prompt when the
 * footer counts work, else Claude Code quits.
 */
function world({ above = [], footer = NO_WORK, spinRows = null } = {}) {
  const base = load('statusline-background-80.txt');
  let caret = -1;
  let hint = -1;
  base.forEach((l, i) => {
    const t = pane.stripAnsi(l);
    if (t.startsWith('❯')) caret = i;
    if (/^\s*⏵⏵/.test(t)) hint = i;
  });
  assert.ok(caret >= 2 && hint > caret, 'the box row and the hint row');
  const asks = load('exit-background-work-80.txt');
  const clock = { skew: 0 };
  class StandInDate extends Date { static now() { return Date.now() + clock.skew; } }
  const s = { text: '', prompt: false, gone: false, keys: [], enters: [], clears: [], logs: [], n: 0, poll: -1, spin: false, did: false };
  const works = total(pane.parseBackgroundHint([footer], { anywhere: true })) > 0;
  const screen = () => {
    if (s.gone) return ['$ '];
    if (s.prompt) return asks.slice();
    const out = base.slice();
    out[caret] = base[caret] + s.text;
    out[hint] = footer;
    const over = [...above, ...(s.spin ? spinRows : [])];
    if (over.length) out.splice(caret - 1, 0, ...over, '');
    return out;
  };
  const seen = () => ({ box: s.text, prompt: s.prompt, spin: s.spin });
  const read = () => {
    s.n += 1;
    if (spinRows && !s.did && s.poll === 0 && s.n === 5 && s.text === '/exit') { s.did = true; s.spin = true; }
    return screen();
  };
  const run = async (cmd, args) => {
    if (args[0] === 'capture-pane') return { err: null, stdout: `${read().join('\n')}\n`, stderr: '' };
    if (args[0] === 'display-message') {
      return { err: null, stdout: `tk\t${Math.floor((Date.now() + clock.skew) / 1000) - 3600}\tclaude\n`, stderr: '' };
    }
    if (args[0] !== 'send-keys') return { err: null, stdout: '/tmp\n', stderr: '' };
    const k = args.slice(3);
    const key = k[k.length - 1];
    s.keys.push(key);
    if (key === 'Enter') s.enters.push(seen());
    if (key === 'C-u') s.clears.push(seen());
    if (s.prompt) {
      if (key === 'Escape') s.prompt = false;
    } else if (k[0] === '-l' && key === '/exit') {
      s.text += '/exit';
    } else if (key === 'Enter' && s.text.trim() === '/exit') {
      s.text = '';
      if (works) s.prompt = true; else s.gone = true;
    } else if (key === 'C-u') {
      s.text = '';
    }
    return { err: null, stdout: '', stderr: '' };
  };
  const capturePaneLines = async (name, { escapes = false } = {}) => {
    const now = read();
    return escapes ? now : now.map((l) => pane.stripAnsi(l));
  };
  const transcriptBoundaryAsync = async () => ({ idle: true, lastKind: 'assistant', unknown: false, bytes: 64 * 1024 });
  const readSessionState = () => ({ state: 'idle', sessionId: sid(1), transcript: '/nonexistent/1.jsonl', cwd: '/tmp' });
  const restarts = new Map();
  const { fns } = lift(['cycleSession', 'restartHold', 'backgroundCount', 'quitClaude', 'submitExit', 'awaitQuit',
    'backOutOfExitDialog', 'enterAfterLook', 'finishRestart', 'checkGates', 'startupGate', 'paneStartFacts'], {
    Date: StandInDate,
    HOLD_RECHECK_MS, EXIT_DIALOG_HOLD_MS: 60_000, typing, runtimeLib, sideLib,
    transcriptBoundaryAsync, readSessionState, transcriptPath: () => null,
    launchAgeMs: () => null, launchingAt: new Map(), unmarkedHeld: new Set(), STARTUP_GRACE_MS: 60_000, rememberBorn: () => {},
    attachedCount: async () => 0, cycleBusy: null, loadLull: () => true,
    backgroundWorkBounded: async () => ({ shells: [], agents: 0 }), parseBackgroundHint: pane.parseBackgroundHint,
    sessionExists: async (name, out) => { out.panePid = 4242; return true; },
    fs: { existsSync: () => true },
    sessreg: { UUID_RE: /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i },
    ensureTranscriptFile: async () => null,
    claudeProcessOf: () => ({ pid: 4243, start: 1, argv: ['claude'] }),
    registryCached: () => ({}), WORKDIR: '/tmp',
    relaunchCommandFor: () => ({ command: 'claude', how: 'stand-in', ceiling: null }),
    runtimeOf: () => ({ gen: 1 }), sessionBorn: new Map(),
    relaunchInPane: async () => { throw new Error(WENT); },
    RESTART_RETRY_MS: 10,
    capturePaneLines, run, exitDialog: pane.exitDialog,
    sleep: (ms) => new Promise((r) => setTimeout(r, Math.min(ms, 10))),
    pidLive: () => !s.gone,
    signalClaude: async () => { s.keys.push('SIGTERM'); return { ok: true }; },
    log: (line) => { s.logs.push(String(line)); },
    QUIT_WAIT_MS: 400, QUIT_LOOK_MS: 50, SUBMIT_BEAT_MS: 0,
    restarts, restartGaveUp: new Map(), restartBackoff: new Map(), sweepStats: { cycled: 0, backedOff: 0 },
    SWEEP_QUEUE_WAIT_MS: 60_000, SWEEP_BACKOFF_MS: 600_000, durationWords: (ms) => `${Math.round(ms / 1000)}s`,
  });
  const rec = { phase: 'queued', since: Date.now(), force: false, by: 'route', early: false, blockedBy: null, oldGen: null, lastHold: null, exitDialogAt: null, onDone: null };
  restarts.set('tk', rec);
  const poll = async () => {
    s.poll += 1;
    if (s.spin && clock.skew >= POLL_MS) s.spin = false;   // the row is gone by the next poll
    s.n = 0;
    const t = Math.round(clock.skew / 100) / 10;
    const before = s.keys.length;
    let went = false;
    let r = null;
    try { r = await fns.cycleSession('tk', rec); } catch (e) { if (e.message !== WENT) throw e; went = true; }
    clock.skew += POLL_MS;
    return { at: t, went, held: r && r.held ? r.held.blockedBy : null, keys: s.keys.slice(before) };
  };
  /** The queue's polls, POLL_MS apart, until the restart goes, Claude Code is gone, `polls` ran or the queue drops it. */
  const request = async ({ polls = Infinity } = {}) => {
    const per = [];
    while (clock.skew < QUEUE_MS - POLL_MS && per.length < polls) {
      const p = await poll();
      per.push(p);
      if (p.went || s.gone) break;
    }
    const last = per[per.length - 1];
    if (!last.went) fns.finishRestart('tk', rec, { delivered: false, dropped: 'timeout' });
    return {
      went: last.went, box: s.text, keys: s.keys, enters: s.enters, clears: s.clears, held: per.map((p) => p.held),
      typedAt: per.filter((p) => p.keys.length).map((p) => `${p.at}s:${p.keys.join('+')}`),
      clearOwn: per.every((p) => !p.keys.includes('C-u') || (p.keys.includes('/exit') && p.keys.indexOf('/exit') < p.keys.indexOf('C-u'))),
    };
  };
  return { request };
}

const count = (keys, k) => keys.filter((x) => x === k).length;
/** At most two /exit and two C-u, no other key, every Enter and clear on exactly the /exit, no Enter at a look with a working row. */
const keeps = (o) => count(o.keys, '/exit') <= 2 && count(o.keys, 'C-u') <= 2 && o.keys.every((k) => KEYS.has(k)) && o.clearOwn
  && o.enters.every((e) => e.box.trim() === '/exit' && !e.prompt && !e.spin)
  && o.clears.every((c) => c.box.trim() === '/exit' && !c.prompt);
const brief = (o) => JSON.stringify({ went: o.went, keys: o.keys, typedAt: o.typedAt, held: [...new Set(o.held)] });

test('4: the restart through the stand-in pane: reply text that ends right after the words above the box lets the /exit and its Enter go; a working row at the look that goes with the Enter holds that Enter', async (t) => {
  const out = {};
  for (const [what, above] of Object.entries({ agents: PROSE[80][0], conversation: PROSE[80][1], headings: HEADINGS })) {
    const o = await world({ above }).request();
    out[what] = o.typedAt;
    assert.ok(keeps(o), `${what}: ${brief(o)}`);
    assert.ok(o.went && JSON.stringify(o.keys) === '["/exit","Enter"]', `the restart goes on under reply text (${what}): ${brief(o)}`);
  }
  const rows = {
    'compacting, whole': [`  ${COMPACTING}`],
    'compacting, cut right after its words': ['  Compacting conversation', '…'],
    'agents, whole': ['● Running 2 agents…', ...TREE],
    'agents, cut right after its words': ['  Running 3 Explore agents', '…', ...TREE],
  };
  for (const [what, spinRows] of Object.entries(rows)) {
    const o = await world({ spinRows }).request();
    out[what] = o.typedAt;
    assert.ok(keeps(o), `${what}: ${brief(o)}`);
    assert.ok(o.went && o.typedAt.length >= 2 && !o.typedAt[0].includes('Enter') && o.enters.length === 1,
      `no Enter at the look that shows the ${what} row; the Enter at a later look: ${brief(o)}`);
  }
  t.diagnostic(JSON.stringify(out));
});

test('5: the restart through the stand-in pane: a reply row like the hint above a drawn box lets the restart go on; a real hint that counts work holds it; backgroundCount still reads the reply row with no box drawn', async (t) => {
  const out = {};
  for (const [i, above] of HINTLIKE.entries()) {
    const o = await world({ above, footer: FOOTER_NONE }).request();
    out[`reply ${i}`] = brief(o);
    assert.ok(keeps(o), `reply row ${i}: ${brief(o)}`);
    assert.ok(o.went && JSON.stringify(o.keys) === '["/exit","Enter"]', `the restart goes on under the reply row ${JSON.stringify(above[2])}: ${brief(o)}`);
    const held = await world({ above, footer: WORK }).request({ polls: 4 });
    out[`work ${i}`] = brief(held);
    assert.ok(!held.went && held.keys.length === 0 && held.held.every((w) => w === 'background'),
      `a real hint under the box that counts work holds the restart as background, no key: ${brief(held)}`);
  }
  const { fns } = lift(['backgroundCount'], {
    backgroundWorkBounded: async () => ({ shells: [], agents: 0 }), parseBackgroundHint: pane.parseBackgroundHint,
  });
  const [quoted, played] = HINTLIKE;
  for (const above of HINTLIKE) {
    const drawn = await fns.backgroundCount('tk', 4242, { lines: boxed(above, FOOTER_NONE), fresh: true });
    assert.strictEqual(drawn.total, 0, `no count from a reply row above a drawn box: ${JSON.stringify(drawn)}`);
  }
  const q = await fns.backgroundCount('tk', 4242, { lines: dialogUnder(quoted), fresh: true });
  const p = await fns.backgroundCount('tk', 4242, { lines: dialogUnder(played), fresh: true });
  // Plain copies: the lifted function's objects come from its sandbox.
  assert.deepStrictEqual([{ ...q.counts }, { ...p.counts }], [{ shells: 1, agents: 0, monitors: 0 }, { shells: 2, agents: 0, monitors: 1 }],
    'with no box drawn the reply row is still read');
  t.diagnostic(JSON.stringify(out));
});
