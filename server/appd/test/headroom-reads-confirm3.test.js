'use strict';

// Hostile checks of the model switch's clean-up keys (Train M, the second fix round):
// 1. GUARD: every real `/model` picker capture still reads as the picker, and the real
//    `Switch model?` capture as that dialog; no drawn box is read in any of them, so the
//    clean-up's look reaches the picker or the dialog and not a box.
// 2. GUARD: each Escape and C-u (and every other key) goes on its own look, the Escape right after the
//    daemon's own `/model` was typed and tmux refused its Enter (escapeFirst) included.
// 3. FINDING: a box Claude Code draws that composerBox does not recognize (a named session's top
//    rule carries the name; a draft taller than the 20-row lookback) falls to the last-caret-row
//    reading, and a person's draft whose last row quotes an empty prompt reads as the daemon's
//    own text: C-u on the person's draft.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const pane = require('../lib/pane');
const typing = require('../lib/typing');
const headroomLib = require('../lib/headroom');
const { lift } = require('./ladder-lift');
const { pickerFrame, listOn } = require('./fixtures/picker-frame');

const RULE = '─'.repeat(80);
const NAMED_TOP = `${'─'.repeat(74)} dev ─`;
const STATUS = '  [dev] Fable 5.1 · ctx 4%';
const SID = 'sid-dev';
const FILE = '/nonexistent/projects/dev/sid-dev.jsonl';
const PROMPTS = path.join(__dirname, 'fixtures', 'prompts');
const fixture = (f) => fs.readFileSync(path.join(PROMPTS, `${f}.txt`), 'utf8').replace(/\n$/, '').split('\n');

/** A stand-in Claude Code that notes, for every key, whether the pane was captured since the key before it. */
class Pane {
  constructor({ rows = listOn('Fable 5.1'), closeOnKey = null, top = RULE, confirm = null } = {}) {
    this.rows = rows;
    this.cursor = Math.max(0, rows.findIndex((r) => r.current));
    this.picker = false;
    this.confirm = null;
    this.confirmLines = confirm;   // `s` opens this `Switch model?` capture instead of switching
    this.composer = '';
    this.top = top;                // the composer's top rule (a named session's carries the name)
    this.keys = [];
    this.log = [];
    this.looked = false;
    this.t = 0;
    this.switched = null;
    this.mark = null;
    this.closeOnKey = closeOnKey;
  }
  screen() {
    if (this.confirm) return this.confirm;
    if (this.picker) return [...pickerFrame(this.rows, this.cursor, { visible: 0 }), STATUS];
    const [first, ...rest] = this.composer.split('\n');
    return ['', this.top, `❯ ${first}`, ...rest.map((l) => `  ${l}`), RULE, STATUS];
  }
  press(k, extra = {}) {
    this.keys.push(k);
    this.log.push({ k, looked: this.looked, ...extra });
    this.looked = false;
  }
  type(text) {
    this.press(text);
    if (this.confirm) return;
    if (this.picker) {
      if (text === 's') {
        this.picker = false;
        if (this.confirmLines) this.confirm = this.confirmLines; else this.switched = this.rows[this.cursor].label;
      }
      return;
    }
    this.composer += text;
  }
  key(k) {
    this.press(k);
    if (this.confirm) { if (k === 'Escape') this.confirm = null; return; }
    if (this.picker) {
      if (k === 'Up') this.cursor = (this.cursor + this.rows.length - 1) % this.rows.length;
      if (k === 'Down') this.cursor = (this.cursor + 1) % this.rows.length;
      if (k === 'Escape') this.picker = false;
      if (k === this.closeOnKey && this.mark === null) { this.picker = false; this.mark = this.keys.length; }
      return;
    }
    if (k === 'C-u') this.composer = '';
    if (k === 'Enter') {
      if (this.composer.trim() === '/model') this.picker = true;
      this.composer = '';
    }
  }
  personTypes(text) {
    if (this.mark !== null) return;
    this.picker = false;
    this.composer = text;
    this.mark = this.keys.length;
  }
  keysAfter() { return this.mark === null ? null : this.keys.slice(this.mark); }
}

function tmuxOf(fake) {
  return async (cmd, args) => {
    fake.t += 5;
    if (cmd !== 'tmux') return { err: new Error(`not tmux: ${cmd}`), stdout: '', stderr: '' };
    if (args[0] === 'capture-pane') { fake.looked = true; return { err: null, stdout: `${fake.screen().join('\n')}\n`, stderr: '' }; }
    if (args[0] === 'send-keys') {
      const rest = args.slice(3);
      if (rest[0] === '-l') fake.type(rest[rest.length - 1]); else for (const k of rest) fake.key(k);
    }
    return { err: null, stdout: '', stderr: '' };
  };
}

/** applyLadder with its off-loop reads. `refuseEnter`: the look before `/model`'s Enter, then tmux refuses the Enter. */
function ladderFor(fake, { slice, refuseEnter = false, atEnter = null }) {
  const run = tmuxOf(fake);
  const enterAfterLook = async (name) => {
    const seen = await run('tmux', ['capture-pane', '-p', '-t', `=${name}:`]);
    if (atEnter) atEnter.push(typing.composerText(seen.stdout.replace(/\n$/, '').split('\n'), { dropGhost: true }));
    if (refuseEnter) {
      fake.press('Enter', { refused: true });
      return { failed: { ok: false, code: 500, message: 'tmux: no server running' } };
    }
    await run('tmux', ['send-keys', '-t', `=${name}:`, 'Enter']);
    return {};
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
    readSessionState: () => ({ sessionId: SID, transcript: FILE }),
    transcriptPath: () => FILE,
    transcriptSize: () => 0,
    transcriptSlice: () => null,
    transcriptSliceAsync: slice,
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
const noRecord = async () => ({ buf: Buffer.alloc(0), size: 4096, start: 4096 });

test('1. GUARD: every real picker capture reads as the picker, the real confirm as `Switch model?`, and no drawn box is read in any', () => {
  const pickers = ['model-picker-80', 'model-picker-v2-80', 'model-picker-window-80x24', 'model-picker-window-frames-80',
    'model-picker-window-wrapped-80'];
  let frames = 0;
  for (const f of pickers) {
    // The frames file holds one capture per `== …` heading.
    const caps = [[]];
    for (const l of fixture(f)) { if (/^== /.test(l)) caps.push([]); else caps[caps.length - 1].push(l); }
    for (const [i, cap] of caps.filter((c) => c.some((l) => l.trim())).entries()) {
      frames += 1;
      const at = `${f} #${i}`;
      assert.equal(pane.modelPickerShown(cap), true, `${at}: the picker`);
      assert.ok(pane.parseModelPicker(cap), `${at}: and read (parseModelPicker asks modelPickerShown of a scrolled window)`);
      assert.equal(pane.modelPickerShown([...cap, STATUS]), true, `${at}: with a status line under it`);
      assert.equal(typing.composerText(cap, { dropGhost: true, drawnOnly: true }), null, `${at}: no drawn box decides first`);
    }
  }
  assert.ok(frames >= 17, `every frame was read (${frames})`);
  const confirm = fixture('switch-model-confirm-80');
  assert.equal(pane.modelPickerShown(confirm), false, 'the confirm is not the picker');
  assert.equal((pane.detectPrompt(confirm) || {}).question, 'Switch model?', 'it reads as `Switch model?`');
  assert.equal(typing.composerText(confirm, { dropGhost: true, drawnOnly: true }), null, 'and no drawn box decides first');
});

test('2. GUARD: every key goes on its own look, the Escape right after tmux refused the Enter of the daemon\'s own `/model` included', async () => {
  const unlooked = [];
  const runs = {};
  const go = async (what, fake, opts = {}) => {
    const r = await ladderFor(fake, { slice: noRecord, ...opts }).applyLadder('dev', 'opus');
    runs[what] = { r, fake };
    for (const e of fake.log) if (!e.looked && !e.refused) unlooked.push(`${what}: ${e.k}`);
    return r;
  };
  // escapeFirst: `/model` typed, the look before its Enter shows the box holding `/model`, tmux refuses the Enter.
  const atEnter = [];
  const refused = new Pane();
  const r1 = await go('Enter refused', refused, { refuseEnter: true, atEnter });
  assert.match(r1.reason, /could not submit \/model/, r1.reason);
  assert.deepEqual(atEnter, ['/model'], 'the last look before the Escape showed the box holding only `/model`');
  assert.deepEqual(refused.keys, ['/model', 'Enter', 'Escape', 'C-u'], JSON.stringify(refused.log));
  assert.equal(refused.composer, '', 'the `/model` left in the box is cleared');
  // The picker offers no opus row: Escape and C-u, each on a look that shows the picker / the box.
  const rows = listOn('Fable 5.1').filter((r) => headroomLib.familyOf(r.label) !== 'opus' && !/^Opus/.test(r.label));
  const none = new Pane({ rows });
  await go('no opus row', none);
  assert.deepEqual(none.keys.slice(-2), ['Escape', 'C-u'], JSON.stringify(none.log));
  // The person closes the picker mid-walk: C-u on the empty box only, no Escape.
  const closed = new Pane({ closeOnKey: 'Up' });
  await go('picker closed by the person', closed);
  assert.deepEqual(closed.keysAfter(), ['C-u'], JSON.stringify(closed.log));
  // `s` opens a real `Switch model?` naming another model: Escape on a look that shows it.
  const other = new Pane({ confirm: fixture('switch-model-confirm-80') });
  const r4 = await go('confirm names another model', other);
  assert.match(r4.reason, /names Sonnet 5\.5, not Opus 5\.5/, r4.reason);
  assert.deepEqual(other.keys.slice(-3), ['s', 'Escape', 'C-u'], JSON.stringify(other.log));
  assert.equal(other.confirm, null, 'the dialog is closed');
  assert.deepEqual(unlooked, [], 'every key goes on its own look, the Escape after the refused Enter included');
});

test('3. FINDING: a drawn box composerBox does not recognize falls to the last caret row, and a person\'s draft ending in a quoted empty prompt gets C-u', async () => {
  // `s` lands and the picker closes; the person begins a message while the ladder waits for a
  // record of the switch that never comes (fail(), 'Claude Code recorded no switch').
  const cases = {
    'unnamed session, two rows (control: the drawn box is read)': { top: RULE, draft: 'it printed this and stopped:\n❯' },
    'named session (its top rule carries the name), two rows': { top: NAMED_TOP, draft: 'it printed this and stopped:\n❯' },
    'named session, last row quotes `❯ s`': { top: NAMED_TOP, draft: 'my terminal shows\n❯ s' },
    'unnamed session, a draft of 22 rows': {
      top: RULE, draft: ['here is the whole log:', ...Array.from({ length: 20 }, (_, i) => `line ${i + 1} of the log`), '❯'].join('\n'),
    },
  };
  const hit = [];
  for (const [what, { top, draft }] of Object.entries(cases)) {
    const fake = new Pane({ top });
    const r = await ladderFor(fake, { slice: async () => { fake.personTypes(draft); return noRecord(); } }).applyLadder('dev', 'opus');
    assert.equal(fake.switched, 'Opus 5.5', what);
    assert.equal(r.ok, false, what);
    if (fake.keysAfter().length || fake.composer !== draft) hit.push(`${what}: sent ${JSON.stringify(fake.keysAfter())}, draft now ${JSON.stringify(fake.composer)}`);
  }
  assert.deepEqual(hit, [], 'no key into a person\'s draft, whatever box composerBox recognizes');
});
