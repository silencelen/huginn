'use strict';

// Hostile checks of the model switch's last fix round (Train M):
// 1. The last-caret-row reading is for a pane that draws no box. A person's draft in a box
//    composerBox does not recognize (a named session's top rule carries the name; a draft taller
//    than the 20-row lookback) whose last row quotes `❯`, `❯ s` or `❯ /model` gets no Escape and
//    no C-u, whichever way the ladder fails; a pane with no rule row reads as before.
// 2. After an unconfirmed `s` (no transcript, or a switch record that was not read), the
//    `Switch model?` the daemon's own `s` raised is cancelled with Escape on a look that shows it,
//    never answered with Enter, never left open; with no dialog the keys are as they were.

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
// The real `Switch model?` capture (escapes between its words), made to name the row the
// ladder chose, Yes highlighted.
const confirmFor = (word) => fixture('switch-model-confirm-80').map((l) => l.replace(/Sonnet/g, word));

/** A stand-in Claude Code that notes, for every key, whether the pane was captured since the key before it. */
class Pane {
  constructor({ rows = listOn('Fable 5.1'), top = RULE, confirm = null, onConfirmEscape = 'close', draftOnKey = null } = {}) {
    this.rows = rows;
    this.cursor = Math.max(0, rows.findIndex((r) => r.current));
    this.picker = false;
    this.confirm = null;
    this.confirmLines = confirm;          // `s` opens this `Switch model?` instead of switching
    this.onConfirmEscape = onConfirmEscape; // 'close' | 'back' (to the picker) | 'late' (closed, drawn 1 s more) | 'stuck'
    this.late = null;
    this.draftOnKey = draftOnKey;         // { key, draft }: on that picker key the person closes it and types
    this.composer = '';
    this.top = top;
    this.keys = [];
    this.log = [];
    this.looked = false;
    this.t = 0;
    this.switched = null;
    this.mark = null;
  }
  screen() {
    if (this.late && this.t < this.late.until) return this.late.lines;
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
    if (this.confirm) {
      if (k === 'Enter') { this.switched = this.rows[this.cursor].label; this.confirm = null; }
      if (k === 'Escape') {
        if (this.onConfirmEscape === 'back') { this.confirm = null; this.picker = true; } else if (this.onConfirmEscape === 'late') {
          this.late = { lines: this.confirm, until: this.t + 1000 };
          this.confirm = null;
        } else if (this.onConfirmEscape !== 'stuck') this.confirm = null;
      }
      return;
    }
    if (this.picker) {
      if (k === 'Up') this.cursor = (this.cursor + this.rows.length - 1) % this.rows.length;
      if (k === 'Down') this.cursor = (this.cursor + 1) % this.rows.length;
      if (k === 'Escape') this.picker = false;
      if (this.draftOnKey && k === this.draftOnKey.key && this.mark === null) this.personTypes(this.draftOnKey.draft);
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
  afterS() { const at = this.keys.lastIndexOf('s'); return at < 0 ? null : this.log.slice(at + 1); }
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

const sized = async () => ({ size: 4096 });
const enoent = async () => { const e = new Error('ENOENT: no such file or directory'); e.code = 'ENOENT'; throw e; };
const noRecord = async () => ({ buf: Buffer.alloc(0), size: 4096, start: 4096 });
const neverRead = () => new Promise(() => { });

/** applyLadder with its off-loop reads (headroomRead's bound is BG_SCAN_STUCK_MS, 50 ms here). */
function ladderFor(fake, { slice = noRecord, stat = sized } = {}) {
  const run = tmuxOf(fake);
  const enterAfterLook = async (name) => {
    await run('tmux', ['capture-pane', '-p', '-t', `=${name}:`]);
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
    fs: { promises: { stat } },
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

const LOG22 = ['here is the whole log:', ...Array.from({ length: 20 }, (_, i) => `line ${i + 1} of the log`)];
const DRAFTS = {
  'named session, last row `❯`': { top: NAMED_TOP, draft: 'it printed this and stopped:\n❯' },
  'named session, last row `❯ s`': { top: NAMED_TOP, draft: 'my terminal shows\n❯ s' },
  'named session, last row `❯ /model`': { top: NAMED_TOP, draft: 'then it asks for\n❯ /model' },
  'named session, last row `/model`': { top: NAMED_TOP, draft: 'type this next\n/model' },
  'unnamed session, 22 rows, last row `❯`': { top: RULE, draft: [...LOG22, '❯'].join('\n') },
  'unnamed session, 22 rows, last row `❯ s`': { top: RULE, draft: [...LOG22, '❯ s'].join('\n') },
  'unnamed session, 22 rows, last row `❯ /model`': { top: RULE, draft: [...LOG22, '❯ /model'].join('\n') },
};

test('1. the caret-row reading (boxless) reads only a pane that draws no box; composerBox reads as before', () => {
  for (const [what, { top, draft }] of Object.entries(DRAFTS)) {
    const screen = new Pane({ top });
    screen.composer = draft;
    const rows = screen.screen();
    assert.equal(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), top === NAMED_TOP ? draft.replace(/\n/g, '\n  ') : null, `${what}: the box's text (none for a box taller than the lookback)`);
    assert.equal(typing.composerText(rows, { dropGhost: true, boxless: true }), top === NAMED_TOP ? draft.replace(/\n/g, '\n  ') : null, `${what}: the box's text again, never the caret row's`);
  }
  // Without the option every caller reads as before (the quoted prompt is what the old reading took).
  const named = new Pane({ top: NAMED_TOP });
  named.composer = 'my terminal shows\n❯ s';
  assert.equal(typing.composerText(named.screen(), { dropGhost: true }), 'my terminal shows\n  ❯ s');
  // A pane that draws no rule row at all (an older build) still reads by its last caret row.
  assert.equal(typing.composerText(['● done', '', '❯ /model'], { dropGhost: true, boxless: true }), '/model');
  assert.equal(typing.composerText(['● done', '', '❯ '], { dropGhost: true, boxless: true }), '');
  assert.equal(typing.composerText(['● done', '', '❯ s'], { dropGhost: true, boxless: true }), 's');
  // A box composerBox recognizes is read by composerBox, the option or not.
  assert.equal(typing.composerText(['', RULE, '❯ /model', RULE, STATUS], { dropGhost: true, boxless: true }), '/model');
  // The top of the box above the lookback, the caret row not right under the nearest rule: nothing.
  const tall = ['', RULE, '❯ head', ...Array.from({ length: 24 }, (_, i) => `  row ${i}`), '  ❯ s'];
  assert.equal(typing.composerText(tall, { dropGhost: true, boxless: true }), null, 'top above the lookback');
  assert.equal(typing.composerText(['', NAMED_TOP, '❯ head', '  ❯'], { dropGhost: true, boxless: true }), null, 'a quoted caret row');
});

test('2. a person\'s draft in a box composerBox does not recognize gets no Escape and no C-u, whichever way the ladder fails', async () => {
  const hit = [];
  for (const [what, { top, draft }] of Object.entries(DRAFTS)) {
    // a. The switch lands, and the person begins the draft while the ladder waits for a record of it.
    const waits = new Pane({ top });
    const r1 = await ladderFor(waits, { slice: async () => { waits.personTypes(draft); return noRecord(); } }).applyLadder('dev', 'opus');
    assert.equal(waits.switched, 'Opus 5.5', what);
    assert.match(r1.reason, /recorded no switch/, `${what}: ${r1.reason}`);
    // b. The person closes the picker mid-walk and types the draft.
    const walks = new Pane({ top, draftOnKey: { key: 'Up', draft } });
    const r2 = await ladderFor(walks).applyLadder('dev', 'opus');
    assert.equal(r2.ok, false, `${what}: ${r2.reason}`);
    for (const [how, fake] of [['while waiting for the record', waits], ['mid-walk', walks]]) {
      if (fake.keysAfter() === null) hit.push(`${what} ${how}: the person never typed`);
      else if (fake.keysAfter().length || fake.composer !== draft) {
        hit.push(`${what} ${how}: sent ${JSON.stringify(fake.keysAfter())}, draft now ${JSON.stringify(fake.composer)}`);
      }
    }
  }
  assert.deepEqual(hit, [], 'no key into a person\'s draft');
});

test('3. after an unconfirmed `s`, the `Switch model?` the daemon raised is cancelled with Escape on a look, never answered with Enter, never left open', async () => {
  const opus = confirmFor('Opus');
  const dialog = pane.detectPrompt(opus);
  assert.equal(dialog.question, 'Switch model?', 'the stand-in dialog reads as `Switch model?`');
  const yes = dialog.options.find((o) => o.number === 1);
  assert.ok(yes && yes.selected && yes.label === 'Yes, switch to Opus 5.5', 'naming the chosen row, Yes highlighted');
  const unlooked = [];
  const go = async (what, fake, opts) => {
    const r = await ladderFor(fake, opts).applyLadder('dev', 'opus');
    const after = fake.afterS();
    assert.ok(after, `${what}: s was typed`);
    for (const e of after) if (!e.looked) unlooked.push(`${what}: ${e.k}`);
    assert.ok(!after.some((e) => e.k === 'Enter' || e.k === 'C-u'), `${what}: no Enter, no C-u (${JSON.stringify(after)})`);
    assert.equal(fake.switched, null, `${what}: the switch was not confirmed`);
    assert.equal(r.ok, false, what);
    return { r, keys: after.map((e) => e.k) };
  };
  // No transcript (ENOENT) and a switch record that was not read: one Escape, the dialog gone.
  for (const [what, opts, why] of [['ENOENT', { stat: enoent }, /no transcript/], ['unread', { slice: neverRead }, /not read in time/]]) {
    const fake = new Pane({ confirm: opus });
    const { r, keys } = await go(what, fake, opts);
    assert.deepEqual(keys, ['Escape'], what);
    assert.equal(fake.confirm, null, `${what}: not left open`);
    assert.match(r.reason, why, r.reason);
    assert.match(r.reason, /Switch model\? was cancelled with Escape/, r.reason);
  }
  // The Escape goes back to the picker: a look shows it, and closePicker's Escape closes it.
  const back = new Pane({ confirm: opus, onConfirmEscape: 'back' });
  const b = await go('back to the picker', back, { stat: enoent });
  assert.deepEqual(b.keys, ['Escape', 'Escape'], 'back to the picker');
  assert.equal(back.picker, false, 'the picker is closed');
  assert.equal(back.confirm, null);
  // A late redraw still shows the dialog after it closed: no second Escape into the composer.
  const late = new Pane({ confirm: opus, onConfirmEscape: 'late' });
  const l = await go('late redraw', late, { slice: neverRead });
  assert.deepEqual(l.keys, ['Escape'], 'one Escape for one dialog');
  // A dialog that never goes: PICKER_ESCAPES Escapes, each on a look, and the reason says it is open.
  const stuck = new Pane({ confirm: opus, onConfirmEscape: 'stuck' });
  const s = await go('stuck', stuck, { stat: enoent });
  assert.deepEqual(s.keys, ['Escape', 'Escape'], 'stuck');
  assert.match(s.r.reason, /Switch model\? is still open after Escape/, s.r.reason);
  assert.deepEqual(unlooked, [], 'every key after `s` goes on its own look');
  // No dialog (the switch lands without one): no key after `s`, as before.
  const cold = new Pane();
  const c = await ladderFor(cold, { stat: enoent }).applyLadder('dev', 'opus');
  assert.equal(cold.switched, 'Opus 5.5');
  assert.deepEqual(cold.afterS().map((e) => e.k), [], JSON.stringify(cold.log));
  assert.match(c.reason, /it closed before Escape was needed/, c.reason);
});
