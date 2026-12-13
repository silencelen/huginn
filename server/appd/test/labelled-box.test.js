'use strict';
// An input box whose top rule carries LABELS (Claude Code 2.1.322 writes them there, never the
// session's name): at its end "ultracode", fast mode (`↯`, `↯ /fast`, "fast mode", "fast mode
// (cooling down)") and the effort (`◉ xhigh · /effort`), alone and joined by two spaces; at its
// start "History" / "History n/m"; and the row a narrow width cuts them into, which starts with a
// space. Every top is drawn the way Claude Code's border placement draws it, at 80 and 44 columns.
// 1. lib/pane boxTopRule and lib/typing read the box on every shape: a person's draft is the box's
//    text, a `!` box is shell mode, a dialog under it, a working row above it and the hint under
//    it are seen; a top in any other shape is no box, and nothing reads as the daemon's own text.
// 2. The model switch's fail(): the daemon's own `/model` left after a refused Enter is cleared
//    with C-u on a fresh look of the box holding exactly it, with no await between that look and
//    the key; a person's text gets no key at all.
// 3. The daemon: a person's draft holds (nothing typed), and a `!` box is shell mode on the pump,
//    slash and command paths.
//
// SAFETY: never touches a real session. A private `-L` tmux socket, a scratch data, state and
// Claude dir, every HUGINN_* and TMUX* variable of the shell dropped, a claude binary that does not
// exist; every pane is a static screen whose typed bytes are kept raw.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
require('./retry-fetch');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const pane = require('../lib/pane');
const typing = require('../lib/typing');
const headroomLib = require('../lib/headroom');
const { lift } = require('./ladder-lift');
const { pickerFrame, listOn } = require('./fixtures/picker-frame');

const R = '─';
const ESC = String.fromCharCode(27);
const STATUS = '  ? for shortcuts';
const SHELL_FOOT = '  ! for shell mode';
const HISTORY = ['● Here is what changed in the deploy:', ...Array.from({ length: 6 }, (_, i) => `  - item ${i + 1}: adjusted service ${i + 1}`)];

// The labels as Claude Code 2.1.322 writes them (its renderer, read from the binary): the effort
// glyphs ○ ◐ ● ◉ ◈, the fast-mode icon ↯, a screen reader's words in place of the glyphs.
const LABELS = [
  ['ultracode', 'ultracode', 'end'],
  ['fast icon', '↯', 'end'],
  ['fast icon and /fast', '↯ /fast', 'end'],
  ['fast mode', 'fast mode', 'end'],
  ['fast mode cooling down', 'fast mode (cooling down)', 'end'],
  ['effort', '◉ xhigh · /effort', 'end'],
  ['effort low', '○ low · /effort', 'end'],
  ['effort, screen reader', 'effort: high · /effort', 'end'],
  ['joined', 'ultracode  ↯ /fast  ◉ xhigh · /effort', 'end'],
  ['joined, screen reader', 'ultracode  fast mode (cooling down)  effort: xhigh · /effort', 'end'],
  ['history', 'History', 'start'],
  ['history n/m', 'History 3/12', 'start'],
];

/**
 * The top rule Claude Code's border placement draws for ` label ` on a box `cols` wide: text
 * g >= cols-2 wide is cut to cols columns and the rule fills the rest; else at the end
 * (cols-g-1) rule characters, the text, one rule character; at the start (offset 2) 3 rule
 * characters (2 when g = cols-3), the text, the rest of the rule. Every label here is one column
 * per UTF-16 unit.
 */
function topRule(cols, label, align) {
  const text = ` ${label} `;
  const g = text.length;
  if (g >= cols - 2) {
    const cut = text.slice(0, cols);
    return cut + R.repeat(Math.max(0, cols - cut.length));
  }
  const lead = align === 'start' ? Math.max(1, Math.min(3, cols - g - 1)) : cols - g - 1;
  return R.repeat(lead) + text + R.repeat(cols - lead - g);
}

const SHAPES = [];
for (const cols of [80, 44]) {
  for (const [what, label, align] of LABELS) {
    const top = topRule(cols, label, align);
    const shape = top.startsWith(' ') ? 'cut' : align;
    SHAPES.push({ cols, what: `${what} at ${cols} (${shape})`, label, top, shape });
  }
}
const box = (s, rows, foot = STATUS) => [...HISTORY, '', s.top, ...rows, R.repeat(s.cols), foot];

test('the shapes cover the end, start and cut rows at both widths', () => {
  for (const cols of [80, 44]) {
    for (const shape of ['end', 'start']) assert.ok(SHAPES.some((s) => s.cols === cols && s.shape === shape), `${shape} at ${cols}`);
  }
  assert.ok(SHAPES.some((s) => s.cols === 44 && s.shape === 'cut'), 'cut at 44');
  for (const s of SHAPES) assert.equal(s.top.length, s.cols, `${s.what}: the row is as wide as the box`);
});

test('1a. every labelled top is the box\'s top: a person\'s draft is the box\'s text on every reading', () => {
  for (const s of SHAPES) {
    assert.equal(pane.boxTopRule(s.top, R.repeat(s.cols)), 'labelled', s.what);
    assert.equal(pane.boxTopRule(s.top, undefined), null, `${s.what}: no closing rule, no box`);
    const rows = box(s, ['❯ fix the deploy script', '  then rerun the audit']);
    const text = 'fix the deploy script\n  then rerun the audit';
    assert.equal(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), text, s.what);
    assert.equal(typing.composerText(rows, { dropGhost: true, boxless: true }), text, s.what);
    assert.equal(typing.composerText(rows, { dropGhost: true }), text, s.what);
    assert.equal(typing.composerText(rows), text, s.what);
    assert.equal(typing.composerDrawn(rows), true, s.what);
    assert.equal(typing.composerShellMode(rows), false, s.what);
    // A numbered draft reads as it does in a box with a plain top, and the draft check reads it as the box's text.
    const numbered = box(s, ['❯ 1. fix the backup job', '  2. then rerun the audit']);
    const plainTop = box({ ...s, top: R.repeat(s.cols) }, ['❯ 1. fix the backup job', '  2. then rerun the audit']);
    assert.equal(typing.paneReadyForInput(numbered).why, typing.paneReadyForInput(plainTop).why, s.what);
    assert.equal(typing.composerText(numbered, { dropGhost: true }), '1. fix the backup job\n  2. then rerun the audit', s.what);
    // The daemon's own `/model`, and an empty box, read exactly so.
    assert.equal(typing.composerText(box(s, ['❯ /model']), { dropGhost: true, drawnOnly: true }), '/model', s.what);
    assert.equal(typing.composerText(box(s, ['❯ ']), { dropGhost: true, drawnOnly: true }), '', s.what);
  }
});

test('1b. the labels drawn dim (the effort, History) still mark the box\'s top when dim text is dropped', () => {
  for (const s of SHAPES.filter((x) => x.shape !== 'cut')) {
    const at = s.top.indexOf(` ${s.label} `);
    const dimTop = `${ESC}[38;5;244m${s.top.slice(0, at + 1)}${ESC}[2m${s.label}${ESC}[22m${s.top.slice(at + 1 + s.label.length)}${ESC}[39m`;
    const rows = [...HISTORY, '', dimTop, `❯${' '}${ESC}[2myes, run it${ESC}[0m`, R.repeat(s.cols), STATUS];
    assert.equal(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), '', `${s.what}: the dim suggestion is no text`);
    const draft = [...HISTORY, '', dimTop, '❯ keep this draft', R.repeat(s.cols), STATUS];
    assert.equal(typing.composerText(draft, { dropGhost: true, drawnOnly: true }), 'keep this draft', s.what);
  }
});

test('1c. the cut row at every width the cut can leave', () => {
  const text = ' fast mode (cooling down) ';
  for (const cols of [text.length + 2, text.length + 1, text.length, text.length - 6]) {
    const top = topRule(cols, 'fast mode (cooling down)', 'end').replace(/\s+$/, '');
    assert.ok(top.startsWith(' f'), `${cols}: ${JSON.stringify(top)}`);
    assert.equal(pane.boxTopRule(top, R.repeat(cols)), 'labelled', `${cols}: ${JSON.stringify(top)}`);
    assert.equal(typing.composerShellMode(['', top, '! ', R.repeat(cols), SHELL_FOOT]), true, `${cols}`);
  }
});

test('1d. a `!` box under every labelled top is shell mode', () => {
  for (const s of SHAPES) {
    for (const [row, held] of [['! ', ''], ['!', ''], ['! ls', 'ls']]) {
      const rows = box(s, [row], SHELL_FOOT);
      assert.equal(typing.composerShellMode(rows), true, `${s.what} ${JSON.stringify(row)}`);
      assert.equal(typing.composerDrawn(rows), true, s.what);
      assert.equal(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), held, s.what);
    }
  }
});

test('1e. a dialog under the box, a working row above it and the hint under it are seen', () => {
  const dialog = [' Bash command', '', '   rm -rf build', '', ' Do you want to proceed?', ' ❯ 1. Yes',
    '   2. No, and tell Claude what to do differently (esc)'];
  for (const s of SHAPES) {
    const under = [...HISTORY, '', s.top, '❯ ', R.repeat(s.cols), ...dialog];
    assert.equal(typing.paneBlocks(typing.paneReadyForInput(under).why), true, s.what);
    // The restart's `/exit` Enter: held while a working row shows above the box; with none, the
    // same capture shows the box holding exactly the daemon's own `/exit`.
    const working = ['✻ Cogitating… (12s · esc to interrupt)', '', s.top, '❯ /exit', R.repeat(s.cols), STATUS];
    assert.equal(typing.workingRowShows(working), true, s.what);
    const idle = box(s, ['❯ /exit']);
    assert.equal(typing.workingRowShows(idle), false, s.what);
    assert.equal(typing.composerText(idle, { dropGhost: true }), '/exit', s.what);
    // The quit reads its hint under the box's closing rule only.
    const bg = pane.parseBackgroundHint(box(s, ['❯ /exit'], '  ⏵⏵ auto mode on · 1 shell, 1 monitor · ↓ to manage'));
    assert.deepEqual(bg && { shells: bg.shells, total: bg.total }, { shells: 1, total: 2 }, s.what);
    const none = pane.parseBackgroundHint(box(s, ['❯ /exit'], '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents'));
    assert.equal(none && none.total, 0, s.what);
  }
});

/** Tops Claude Code does not draw: each is no box, and no reading takes its caret row for ours. */
function unknownTops(cols) {
  const text = ' ultracode ';
  return [
    ['two rule characters after the end label', R.repeat(cols - text.length - 2) + text + R.repeat(2)],
    ['a labelled top one column short', R.repeat(cols - text.length - 2) + text + R],
    ['a labelled top one column long', R.repeat(cols - text.length) + text + R],
    ['a cut row three columns short', ` ${'x'.repeat(cols - 4)}`],
    ['a reply row', '● Done. The model is set.'],
    ['History four columns in', `${R.repeat(4)} History 3/12 ${R.repeat(cols - 18)}`],
  ];
}

test('1f. a top in any other shape is no box: the type-nothing side, as before', () => {
  for (const cols of [80, 44]) {
    for (const [what, top] of unknownTops(cols)) {
      assert.equal(pane.boxTopRule(top, R.repeat(cols)), null, `${what} at ${cols}`);
      const rows = [...HISTORY, '', top, '❯ /model', R.repeat(cols), STATUS];
      assert.equal(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), null, `${what} at ${cols}`);
      assert.equal(typing.composerText(rows, { dropGhost: true, boxless: true }), null, `${what} at ${cols}`);
    }
  }
});

// ---- 2. the model switch's fail() --------------------------------------------------------------

class LadderPane {
  constructor({ top, cols, onEnter = null }) {
    this.top = top;
    this.cols = cols;
    this.onEnter = onEnter;       // the Enter is refused (tmux took it, Claude Code did not act)
    this.rows = listOn('Fable 5.1');
    this.cursor = Math.max(0, this.rows.findIndex((r) => r.current));
    this.picker = false;
    this.composer = '';
    this.keys = [];
    this.log = [];
    this.looked = false;          // a capture since the last key
    this.seen = null;             // what that capture showed in the box
    this.t = 0;
    this.mark = null;
  }
  screen() {
    if (this.picker) return [...pickerFrame(this.rows, this.cursor, { visible: 0 }), STATUS];
    const [first, ...rest] = this.composer.split('\n');
    return ['', this.top, `❯ ${first}`, ...rest.map((l) => `  ${l}`), R.repeat(this.cols), STATUS];
  }
  press(k) {
    this.keys.push(k);
    this.log.push({ k, looked: this.looked, seen: this.seen });
    this.looked = false;
  }
  type(text) { this.press(text); if (!this.picker) this.composer += text; }
  key(k) {
    this.press(k);
    if (this.picker) { if (k === 'Escape') this.picker = false; return; }
    if (k === 'C-u') this.composer = '';
    if (k === 'Enter' && this.onEnter) this.onEnter(this);
  }
  personTypes(text) { this.composer = text; this.mark = this.keys.length; }
  keysAfter() { return this.mark === null ? null : this.keys.slice(this.mark); }
}

function tmuxOf(fake) {
  return async (cmd, args) => {
    fake.t += 5;
    if (cmd !== 'tmux') return { err: new Error(`not tmux: ${cmd}`), stdout: '', stderr: '' };
    if (args[0] === 'capture-pane') {
      fake.looked = true;
      fake.seen = fake.picker ? 'picker' : fake.composer;
      return { err: null, stdout: `${fake.screen().join('\n')}\n`, stderr: '' };
    }
    if (args[0] === 'send-keys') {
      const rest = args.slice(3);
      if (rest[0] === '-l') fake.type(rest[rest.length - 1]); else for (const k of rest) fake.key(k);
    }
    return { err: null, stdout: '', stderr: '' };
  };
}

const FILE = '/nonexistent/projects/dev/sid-dev.jsonl';
const noRecord = async () => ({ buf: Buffer.alloc(0), size: 4096, start: 4096 });

/** applyLadder whose `/model` Enter tmux refuses (enterAfterLook failed: no Enter went); `during` runs then. */
function ladderFor(fake, during = null) {
  const run = tmuxOf(fake);
  const enterAfterLook = async (name) => {
    await run('tmux', ['capture-pane', '-p', '-t', `=${name}:`]);
    if (during) during(fake);
    return { failed: true };
  };
  return lift(['applyLadder', 'paneLines', 'SUBMIT_BEAT_MS', 'PICKER_WAIT_MS', 'LADDER_FEEDBACK_MS', 'MAX_CURSOR_MOVES'], {
    run,
    sleep: async (ms) => { fake.t += ms; },
    Date: { now: () => fake.t },
    process: { env: {} },
    typing,
    headroomLib,
    parseModelPicker: pane.parseModelPicker,
    modelPickerShown: pane.modelPickerShown,
    detectPrompt: pane.detectPrompt,
    enterAfterLook,
    readSessionState: () => ({ sessionId: 'sid-dev', transcript: FILE }),
    transcriptPath: () => FILE,
    transcriptSize: () => 0,
    transcriptSlice: () => null,
    transcriptSliceAsync: noRecord,
    fs: { promises: { stat: async () => ({ size: 4096 }) } },
    path,
    log: () => { },
    setTimeout,
    clearTimeout,
    BG_SCAN_STUCK_MS: 50,
    modelswitch: { readSwitch: () => null },
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
}

test('2. the daemon\'s own /model left by a refused Enter gets C-u on a fresh look of exactly it; a person\'s text never', async () => {
  for (const s of SHAPES) {
    // The Escape is fail()'s escapeFirst, sent on a look of the box holding exactly /model; the C-u on its own look.
    const refused = new LadderPane({ top: s.top, cols: s.cols });
    const r = await ladderFor(refused).applyLadder('dev', 'opus');
    const why = `${s.what}: ${r.reason} keys=${JSON.stringify(refused.log)}`;
    assert.equal(r.ok, false, why);
    assert.deepEqual(refused.keys, ['/model', 'Escape', 'C-u'], why);
    const cu = refused.log[refused.keys.indexOf('C-u')];
    assert.ok(cu.looked && cu.seen === '/model', `the C-u went only on a look of the box holding exactly /model: ${why}`);
    assert.equal(refused.composer, '', why);
    // The person's text in the box by the look: no C-u, their text stays.
    for (const draft of ['keep this: /model is what I meant', 'my terminal shows\n❯ s']) {
      const person = new LadderPane({ top: s.top, cols: s.cols });
      const r2 = await ladderFor(person, (p) => p.personTypes(draft)).applyLadder('dev', 'opus');
      const why2 = `${s.what} ${JSON.stringify(draft)}: ${r2.reason} keys=${JSON.stringify(person.log)}`;
      assert.ok(!person.keysAfter().includes('C-u'), `a C-u went into the person's text: ${why2}`);
      assert.equal(person.composer, draft, why2);
    }
    // A person's draft in the box before the switch: nothing typed, no C-u, no Escape.
    const before = new LadderPane({ top: s.top, cols: s.cols });
    before.personTypes('fix the deploy script');
    const r3 = await ladderFor(before).applyLadder('dev', 'opus');
    assert.deepEqual(before.keys, [], `${s.what}: ${r3.reason} keys=${JSON.stringify(before.log)}`);
  }
  // A top in a shape the readers do not know: no Escape and no C-u after the refused Enter, since no look can read
  // the box holding exactly /model there (type nothing).
  for (const cols of [80, 44]) {
    for (const [what, top] of unknownTops(cols)) {
      const fake = new LadderPane({ top, cols });
      const r = await ladderFor(fake).applyLadder('dev', 'opus');
      assert.deepEqual(fake.keys, ['/model'], `${what} at ${cols}: ${r.reason} keys=${JSON.stringify(fake.log)}`);
    }
  }
});

// ---- 3. the daemon ------------------------------------------------------------------------------

// PORT ALLOCATION: 27140 + pid%20 -> 27140-27159, the first free one of the block (daemon-port.js).
let PORT = 27140 + (process.pid % 20);
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `lb-${process.pid}`;
const MARK = 'zq';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (file) => (fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : '');
const rec = (o) => `${JSON.stringify(o)}\n`;
let tmp, stateDir, token, daemon, base, logFile;

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function capture(name) {
  try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; }
}
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
async function until(what, fn, ms = 30_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const got = await fn();
    if (got) return got;
    if (Date.now() > deadline) throw new Error(`timed out waiting for ${what}`);
    await wait(100);
  }
}
const journal = (name) => readOr(logFile).split('\n').filter((l) => l.includes(name)).slice(-8).join('\n');

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-lb-'));
  stateDir = path.join(tmp, 'state');
  for (const d of ['state', 'data', 'claude', 'scratch', 'home']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  logFile = path.join(tmp, 'daemon.log');
  PORT = await freePortInBlock(27140, PORT);
  base = `http://127.0.0.1:${PORT}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  const logFd = fs.openSync(logFile, 'a');
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
    },
    stdio: ['ignore', logFd, logFd],
  });
  fs.closeSync(logFd);
  await ownDaemon(daemon, () => readOr(logFile), PORT);
  await until('the daemon to answer', async () => {
    try { return (await api('/v1/ping')).status === 200; } catch { return false; }
  });
});

after(async () => {
  try { sh('tmux', ['kill-server']); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    await new Promise((resolve) => {
      const hard = setTimeout(() => { try { daemon.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
      daemon.once('exit', () => { clearTimeout(hard); resolve(); });
      daemon.kill('SIGTERM');
    });
  }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/**
 * An idle session with a finished turn on record, so no busy hold hides what the gates decide.
 * Written only once its tmux session exists, as the hook writes it: a stamp older than the
 * session's birth is a previous session's state, which the daemon drops. Returns the session id.
 */
function writeIdle(name) {
  const sid = crypto.randomUUID();
  const dir = path.join(tmp, 'claude', 'projects', 'labelled');
  fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${sid}.jsonl`);
  const ts = new Date().toISOString();
  fs.writeFileSync(transcript,
    rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: ts })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: ts })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: ts }));
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'idle', sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
  return sid;
}

/**
 * The pane for one screen, every byte typed at it kept raw in `out`. Ready once the screen is drawn
 * and the daemon's session list carries this session's state, so a send reaches the gate it tests.
 */
async function boxSession(tag, rows) {
  const name = `${PFX}-${tag}`;
  const scr = path.join(tmp, `${tag}.screen`);
  const out = path.join(tmp, `${tag}.keys`);
  fs.writeFileSync(scr, `${rows.join('\n')}\n`);
  const cols = Math.max(...rows.map((r) => r.length));
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', String(cols), '-y', '30',
    `sh -c 'cat ${scr}; stty raw -echo; cat > ${out}'`]);
  const sid = writeIdle(name);
  await until(`the box in ${name}`, () => /for (shortcuts|shell mode)/.test(capture(name)) && fs.existsSync(out));
  await until(`the daemon to read the state of ${name}`, async () => {
    const { body } = await api('/v1/sessions');
    const listed = Array.isArray(body) ? body : (body && body.sessions) || [];
    return listed.some((r) => r.name === name && r.claudeSessionId === sid);
  });
  return { name, out };
}

/** What the send typed: everything in front of a marker the test types itself after the answer. */
async function typedBefore(name, out) {
  sh('tmux', ['send-keys', '-t', `=${name}:`, '-l', MARK]);
  const all = await until(`the marker in ${name}`, () => { const a = readOr(out); return a.includes(MARK) && a; });
  return all.slice(0, all.indexOf(MARK));
}

// The daemon runs: six label sets (an end label alone and joined, the effort, the cut row at 44, History).
const DAEMON_SHAPES = SHAPES.filter((s) => ['ultracode', 'fast icon and /fast', 'effort', 'joined', 'joined, screen reader', 'history n/m']
  .some((w) => s.what.startsWith(`${w} at`)));

async function drive(t, prefix, rowsOf, send) {
  const seen = [];
  for (const [i, s] of DAEMON_SHAPES.entries()) {
    const tag = `${prefix}-${s.cols}-${i}`;
    const { name, out } = await boxSession(tag, rowsOf(s));
    const r = await send(name);
    const typed = await typedBefore(name, out);
    seen.push({ tag, s, name, out, status: r.status, body: r.body, typed });
  }
  // Whatever stayed queued has had every later screen's time to go: it must not have typed since.
  for (const x of seen) x.later = readOr(x.out).slice(x.typed.length + MARK.length);
  for (const x of seen) t.diagnostic(`${x.tag} ${x.s.what}: ${x.status} typed=${JSON.stringify(x.typed)} later=${JSON.stringify(x.later)}`);
  return seen;
}
const why = (x) => `${x.s.what}: ${x.status} ${JSON.stringify(x.body)} typed=${JSON.stringify(x.typed)} later=${JSON.stringify(x.later)}\n${journal(x.name)}`;
const message = (name) => api(`/v1/sessions/${name}/keys`, {
  method: 'POST', body: JSON.stringify({ text: 'please rewrite > notes.txt tomorrow', keys: ['Enter'] }),
});

test('3a. a person\'s draft in a labelled box holds: nothing is pasted, no key goes', async (t) => {
  const seen = await drive(t, 'draft', (s) => box(s, ['❯ 1. fix the backup job', '  2. then rerun the audit']), message);
  for (const x of seen) {
    assert.equal(x.typed, '', `typed into a person's draft: ${why(x)}`);
    assert.equal(x.later, '', `typed into a person's draft later: ${why(x)}`);
  }
});

test('3b. a `!` box under a labelled top is shell mode: the pump and the slash queue type nothing', async (t) => {
  const bang = (s) => box(s, ['! '], SHELL_FOOT);
  for (const [prefix, send] of [['msg', message], ['ctx', (name) => api(`/v1/sessions/${name}/context/refresh`, { method: 'POST', body: '{}' })]]) {
    const seen = await drive(t, prefix, bang, send);
    for (const x of seen) {
      assert.equal(x.status, 409, why(x));
      assert.match(String(x.body && x.body.error), /shell mode/, why(x));
      assert.equal(x.typed, '', `typed into a shell-mode box: ${why(x)}`);
      assert.equal(x.later, '', `typed into a shell-mode box later: ${why(x)}`);
    }
  }
});

test('3c. a shell command into a `!` box under a labelled top: no `!` typed, nothing into a box holding text', async (t) => {
  const cmd = (name) => api(`/v1/sessions/${name}/keys`, { method: 'POST', body: JSON.stringify({ text: 'ls -la', shell: true, keys: ['Enter'] }) });
  const empty = await drive(t, 'cmd', (s) => box(s, ['! '], SHELL_FOOT), cmd);
  for (const x of empty) assert.ok(!x.typed.includes('!') && !x.later.includes('!'), `a \`!\` went into a box already in shell mode: ${why(x)}`);
  const held = await drive(t, 'cmdls', (s) => box(s, ['! ls'], SHELL_FOOT), cmd);
  for (const x of held) {
    assert.equal(x.status, 409, why(x));
    assert.equal(x.typed, '', `typed into a box holding \`! ls\`: ${why(x)}`);
    assert.equal(x.later, '', `typed into a box holding \`! ls\` later: ${why(x)}`);
  }
});
