'use strict';

// The model switch's second fix round (Train M):
// 1. A size stat that rejects (how fs.promises.stat fails) with any code but ENOENT: no key at all.
// 2. ENOENT: no size, so no record to confirm by; the move ends in giveBack, whose Escape (if any)
//    follows a look that shows the picker, and never C-u. The PostModelSwitch hook still confirms.
// 3. A drawn box holding a person's text gets no C-u and no Escape, whatever else is on screen.
// 4. fail()'s Escape only after a look shows the picker or `Switch model?`; where the picker is
//    shown the keys are as before (Escape, then C-u).
// 5. modelPickerShown: a footer with the composer's rule under it is a draft, not the picker.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const pane = require('../lib/pane');
const typing = require('../lib/typing');
const headroomLib = require('../lib/headroom');
const { lift } = require('./ladder-lift');
const { pickerFrame, listOn } = require('./fixtures/picker-frame');

const RULE = '─'.repeat(80);
const STATUS = '  [dev] Fable 5.1 · ctx 4%';
const SID = 'sid-dev';
const FILE = '/nonexistent/projects/dev/sid-dev.jsonl';
const TARGET = 'Opus 5.5';

/** A stand-in Claude Code: a composer (a draft's later lines drawn two columns in) and the `/model` picker. */
class Session {
  constructor({ rows = listOn('Fable 5.1'), closeOnKey = null, sIgnored = false } = {}) {
    this.rows = rows;
    this.cursor = Math.max(0, this.rows.findIndex((r) => r.current));
    this.picker = false;
    this.composer = '';
    this.keys = [];
    this.t = 0;
    this.switched = null;
    this.mark = null;
    this.closeOnKey = closeOnKey;   // the person presses Escape on the picker right after this key lands
    this.sIgnored = sIgnored;       // `s` does nothing: the picker stays drawn
  }
  screen() {
    if (this.picker) return [...pickerFrame(this.rows, this.cursor, { visible: 0 }), STATUS];
    const [first, ...rest] = this.composer.split('\n');
    return ['', RULE, `❯ ${first}`, ...rest.map((l) => `  ${l}`), RULE, STATUS];
  }
  type(text) {
    this.keys.push(text);
    if (this.picker) {
      if (text === 's' && !this.sIgnored) { this.switched = this.rows[this.cursor].label; this.picker = false; }
      return;
    }
    this.composer += text;
  }
  key(k) {
    this.keys.push(k);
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
    if (args[0] === 'capture-pane') return { err: null, stdout: `${fake.screen().join('\n')}\n`, stderr: '' };
    if (args[0] === 'send-keys') {
      const rest = args.slice(3);
      if (rest[0] === '-l') fake.type(rest[rest.length - 1]); else for (const k of rest) fake.key(k);
    }
    return { err: null, stdout: '', stderr: '' };
  };
}

/** The daemon's applyLadder with its off-loop reads, wired to the stand-in, `stat`, `slice` and the hook. */
function ladderFor(fake, { stat, slice, readSwitch = () => null }) {
  const run = tmuxOf(fake);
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
    enterAfterLook: async (name) => { await run('tmux', ['send-keys', '-t', `=${name}:`, 'Enter']); return {}; },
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
    modelswitch: { readSwitch },
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
}
const sized = async () => ({ size: 4096 });
const noRecord = async () => ({ buf: Buffer.alloc(0), size: 4096, start: 4096 });
const rejectsWith = (code) => async () => { throw Object.assign(new Error(`${code || 'no code'}: stat`), code ? { code } : {}); };

test('1. a size stat that rejects with any code but ENOENT types no key at all', async () => {
  for (const code of ['EIO', 'EACCES', 'EBUSY', 'ETIMEDOUT', null]) {
    const fake = new Session();
    let slices = 0;
    const r = await ladderFor(fake, { stat: rejectsWith(code), slice: async () => { slices += 1; return noRecord(); } }).applyLadder('dev', 'opus');
    assert.equal(r.ok, false, String(code));
    assert.deepEqual(fake.keys, [], `${code}: the size is unknown, so no key at all (sent: ${JSON.stringify(fake.keys)}; ${r.reason})`);
    assert.match(r.reason, /not read in time; \/model was not typed/, String(code));
    assert.equal(slices, 0, `${code}: nothing else is read`);
  }
});

test('2. ENOENT: the move ends in giveBack, which presses Escape only on a look that shows the picker, never C-u; the hook still confirms', async () => {
  // The switch lands and the picker closes: no record to read, so unconfirmed, and no key after `s`.
  let slices = 0;
  const landed = new Session();
  const r1 = await ladderFor(landed, { stat: rejectsWith('ENOENT'), slice: async () => { slices += 1; return noRecord(); } }).applyLadder('dev', 'opus');
  assert.equal(landed.switched, TARGET);
  assert.equal(r1.ok, false);
  assert.equal(r1.delivery, 'delivery_unconfirmed');
  assert.match(r1.reason, /no transcript .*could not be confirmed; it closed before Escape was needed/, r1.reason);
  assert.deepEqual(landed.keys, ['/model', 'Enter', 'Up', 's'], 'nothing after `s`');
  assert.equal(slices, 0, 'no record is read from a transcript that is not there');

  // `s` does not take: the picker is still drawn after the patience, so giveBack's look sees it
  // and closes it with Escape. No C-u.
  const stuck = new Session({ sIgnored: true });
  const r2 = await ladderFor(stuck, { stat: rejectsWith('ENOENT'), slice: noRecord }).applyLadder('dev', 'opus');
  assert.equal(r2.ok, false);
  assert.match(r2.reason, /it was closed with Escape/, r2.reason);
  assert.deepEqual(stuck.keys, ['/model', 'Enter', 'Up', 's', 'Escape'], 'one Escape, on the picker a look showed');
  assert.equal(stuck.picker, false);

  // The PostModelSwitch hook's record after `s` still confirms a move with no transcript.
  const hooked = new Session();
  const r3 = await ladderFor(hooked, {
    stat: rejectsWith('ENOENT'),
    slice: noRecord,
    readSwitch: () => (hooked.switched ? { ts: hooked.t, to: 'claude-opus-5-5', sessionId: SID } : null),
  }).applyLadder('dev', 'opus');
  assert.equal(r3.ok, true, JSON.stringify(r3));
  assert.equal(r3.via, 'hook');
  assert.deepEqual(hooked.keys, ['/model', 'Enter', 'Up', 's']);
});

test('3. a drawn box holding a person\'s text gets no C-u and no Escape, whatever else is on screen', async () => {
  const drafts = {
    'the picker\'s words': ['it showed me this, what does it mean?', 'Select model', '❯ 2. Opus 5.5', 'Enter to set as default · s to use this session only · Esc to cancel'],
    'Switch model?': ['what is this one?', 'Switch model?', '❯ 1. Yes, switch to Opus 5.5', '  2. No, go back', 'Enter to confirm · Esc to cancel'],
    'plain words': ['refactor the backup job, then run the tests'],
  };
  for (const [what, rows] of Object.entries(drafts)) {
    const draft = rows.join('\n');
    const fake = new Session();
    // `s` lands and the picker closes; the person begins a message while the ladder waits for a
    // record of the switch that never comes (fail(), 'Claude Code recorded no switch').
    const r = await ladderFor(fake, {
      stat: sized,
      slice: async () => { fake.personTypes(draft); return noRecord(); },
    }).applyLadder('dev', 'opus');
    assert.equal(fake.switched, TARGET, what);
    assert.equal(r.ok, false, what);
    assert.deepEqual(fake.keysAfter(), [], `${what}: no key into the person's text (sent after it: ${JSON.stringify(fake.keysAfter())}; ${r.reason})`);
    assert.equal(fake.composer, draft, `${what}: the draft keeps every letter`);
  }
});

test('4. fail()\'s Escape only after a look shows the picker; where it is shown, Escape then C-u as before', async () => {
  // The person closes the picker mid-walk: the next look shows an empty box, not the picker.
  // No Escape (on a turn the person starts it would interrupt it); C-u only on the empty box.
  const closed = new Session({ closeOnKey: 'Up' });
  const r1 = await ladderFor(closed, { stat: sized, slice: noRecord }).applyLadder('dev', 'opus');
  assert.equal(r1.ok, false);
  assert.match(r1.reason, /vanished|closed/, r1.reason);
  assert.equal(closed.keysAfter().includes('Escape'), false, `no Escape on a screen without the picker (sent: ${JSON.stringify(closed.keysAfter())})`);
  assert.deepEqual(closed.keysAfter(), ['C-u'], 'C-u on the empty box only');

  // The picker offers no opus row: fail() with the picker drawn. The look shows it: Escape,
  // then C-u, the keys the ladder always pressed here.
  const rows = listOn('Fable 5.1').filter((r) => headroomLib.familyOf(r.label) !== 'opus' && !/^Opus/.test(r.label));
  const none = new Session({ rows });
  const r2 = await ladderFor(none, { stat: sized, slice: noRecord }).applyLadder('dev', 'opus');
  assert.equal(r2.ok, false);
  assert.match(r2.reason, /offers no opus row/, r2.reason);
  assert.deepEqual(none.keys.slice(-2), ['Escape', 'C-u'], `Escape on the picker a look showed, then C-u (${JSON.stringify(none.keys)})`);
  assert.equal(none.picker, false);
});

test('5. modelPickerShown: the composer\'s rule under the footer is a draft; a status line, even with a bar in it, is not', () => {
  const picker = pickerFrame(listOn('Fable 5.1'), 2, { visible: 0 });
  assert.equal(pane.modelPickerShown([...picker, STATUS]), true, 'the picker with a status line under its footer');
  assert.equal(pane.modelPickerShown([...picker, '  ctx ━━━━━━━━━━────── 43%']), true, 'a status line whose bar sits inside its text');
  assert.equal(pane.modelPickerShown(['', RULE, '❯ look:', ...picker.map((l) => `  ${l}`), RULE, STATUS]), false,
    'the same picker pasted into a box: the box\'s closing rule is under the footer');
  assert.equal(pane.modelPickerShown(['', RULE, '❯ look:', '  Select model', '  Enter to confirm · Esc to cancel', RULE]), false,
    'and with no status line');
});
