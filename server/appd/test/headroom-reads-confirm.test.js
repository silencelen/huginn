'use strict';

// Hostile checks of the usage check's off-loop transcript reads (Train M): applyLadder's two reads
// through headroomRead (the transcript's size before `s`, Claude Code's record of the switch after
// it), and the bound headroomRead keeps on a disk that never answers.
//
// 1. FINDING. The size read before `s` that does not come back ends in fail(), and fail() types
//    Escape and C-u with no look after the wait: a person who closed the picker during the wait
//    and began a message has it erased.
// 2. FINDING. After `s`, a record read that does not come back counts as "no record"; the move
//    ends in fail() all the same, and its Escape and C-u land in the composer the person is
//    typing in, although the switch landed (the synchronous read found its record).
// 3. GUARD. Reads that never come back keep their places: never more than 4 out, every other
//    read is unknown and not begun, one journal line per key, and a read that comes back hands
//    its place to the one waiting.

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
const SID = 'sid-dev';
const FILE = '/nonexistent/projects/dev/sid-dev.jsonl';
const SET_ASIDE = 50;    // BG_SCAN_STUCK_MS in the lifted context (5 s in the daemon)
const DRAFT = 'please also check the logs';

/** A stand-in Claude Code: a composer and the `/model` picker (the whole list drawn). */
class Session {
  constructor() {
    this.rows = listOn('Fable 5.1');
    this.cursor = Math.max(0, this.rows.findIndex((r) => r.current));
    this.picker = false;
    this.composer = '';
    this.keys = [];
    this.t = 0;
    this.switched = null;
    this.mark = null;      // keys.length when the person acted
  }
  screen() {
    if (this.picker) return pickerFrame(this.rows, this.cursor, { visible: 0 });
    return ['', RULE, `❯ ${this.composer}`, RULE, '  [dev] Fable 5.1 · ctx 4%'];
  }
  type(text) {
    this.keys.push(text);
    if (this.picker) {
      if (text === 's') { this.switched = this.rows[this.cursor].label; this.picker = false; }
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
      return;
    }
    if (k === 'C-u') this.composer = '';
    if (k === 'Enter') {
      if (this.composer.trim() === '/model') this.picker = true;
      this.composer = '';
    }
  }
  /** The person at the session: the picker closed (their Escape) and a message begun. */
  personTypes(text) {
    if (this.mark !== null) return;
    this.picker = false;
    this.composer = text;
    this.mark = this.keys.length;
  }
  /** Every key the daemon sent after the person acted. */
  keysAfter() { return this.mark === null ? null : this.keys.slice(this.mark); }
}

/** tmux as the daemon calls it, answered by the stand-in. Every call costs 5 ms. */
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

/** The daemon's applyLadder with its off-loop reads, wired to the stand-in and to `stat`/`slice`. */
function ladderFor(fake, { stat, slice }) {
  const run = tmuxOf(fake);
  const logs = [];
  const L = lift(['applyLadder', 'paneLines', 'SUBMIT_BEAT_MS', 'PICKER_WAIT_MS', 'LADDER_FEEDBACK_MS', 'MAX_CURSOR_MOVES'], {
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
    log: (...a) => logs.push(a.join(' ')),
    setTimeout,
    clearTimeout,
    BG_SCAN_STUCK_MS: SET_ASIDE,
    modelswitch: { readSwitch: () => null },     // no PostModelSwitch hook record: the transcript is the proof
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
  return { ...L, logs };
}

const never = () => new Promise(() => { });

test('1. FINDING: an unread size before `s` types no Escape or C-u into a draft begun during the wait', async () => {
  const fake = new Session();
  const L = ladderFor(fake, {
    // The size read begins (the walk is done, the picker is open on Opus 5.5) and the disk never
    // answers; meanwhile the person closes the picker and starts a message.
    stat: () => { fake.personTypes(DRAFT); return never(); },
    slice: async () => null,
  });
  const r = await L.applyLadder('dev', 'opus');
  assert.ok(fake.mark !== null, 'the size is read off the loop at this version (headroomRead)');
  assert.equal(r.ok, false, 'nothing is set on an unread size');
  assert.equal(fake.switched, null, 's was never typed');
  assert.deepEqual(fake.keysAfter(), [],
    `no key after a read that did not come back, without a fresh look (sent: ${JSON.stringify(fake.keysAfter())})`);
  assert.equal(fake.composer, DRAFT, 'the draft typed during the wait is never erased');
});

test('2. FINDING: after `s`, an unread switch record types no Escape or C-u into the draft begun after the switch', async () => {
  const fake = new Session();
  const L = ladderFor(fake, {
    stat: async () => ({ size: 4096 }),
    // `s` landed (the picker closed); Claude Code's record of it sits past byte 4096, but the
    // read of it never comes back. The person, back at an idle session, starts a message.
    slice: () => { fake.personTypes(DRAFT); return never(); },
  });
  const r = await L.applyLadder('dev', 'opus');
  assert.equal(fake.switched, 'Opus 5.5', 'the switch landed on `s`');
  assert.ok(fake.mark !== null, 'the switch record is read off the loop at this version');
  assert.equal(r.delivery === 'confirmed', false, 'an unread record confirms nothing');
  assert.deepEqual(fake.keysAfter(), [],
    `an unknown record read is not "no record": no key goes into the composer (sent: ${JSON.stringify(fake.keysAfter())})`);
  assert.equal(fake.composer, DRAFT, 'the draft typed after the switch is never erased');
});

test('3. GUARD: reads that never come back keep their places; the rest are unknown, not begun, said once; a return frees a place', async () => {
  const logs = [];
  const { headroomRead } = lift(['headroomRead'], {
    BG_SCAN_STUCK_MS: SET_ASIDE, log: (...a) => logs.push(a.join(' ')), path, setTimeout, clearTimeout, Date,
  });
  assert.ok(headroomRead, 'headroomRead at this version');
  let out = 0;
  let most = 0;
  const begun = new Map();
  const hung = [];
  const counted = (key, body) => async () => {
    begun.set(key, (begun.get(key) || 0) + 1);
    out += 1;
    most = Math.max(most, out);
    try { return await body(); } finally { out -= 1; }
  };
  const stuck = (key) => counted(key, () => new Promise((ok) => hung.push(ok)));
  const quick = (key) => counted(key, async () => `${key} read`);

  // Four transcripts on a disk that never answers: each ask is unknown at its set-aside.
  const first = await Promise.all([1, 2, 3, 4].map((i) => headroomRead(`k${i}`, stuck(`k${i}`), `s${i}`)));
  assert.deepEqual(first, [null, null, null, null]);
  assert.equal(out, 4, 'the four reads are still out after their set-aside: they keep their places');
  // A fifth session's read finds no place: unknown, and never begun (the bound holds).
  assert.equal(await headroomRead('k5', quick('k5'), 's5'), null);
  assert.equal(begun.get('k5') || 0, 0, 'the fifth read waits for a place');
  // The next tick: a hung key is joined, not read twice; the fifth is unknown again, said once.
  assert.equal(await headroomRead('k1', stuck('k1'), 's1'), null);
  assert.equal(begun.get('k1'), 1, 'no second read of a key whose read is out');
  assert.equal(await headroomRead('k5', quick('k5'), 's5'), null);
  assert.equal(logs.length, 5, `one journal line per key: ${JSON.stringify(logs)}`);
  assert.ok(most <= 4, `${most} reads were out at once`);
  // One hung read comes back: its place goes to the waiting read, and the next ask is answered.
  hung[0]('late');
  const v = await headroomRead('k5', quick('k5'), 's5');
  assert.equal(v && v.value, 'k5 read', 'answered by a read begun after the ask');
  assert.ok(most <= 4, `${most} reads were out at once`);
  assert.equal(out, 3, 'three still hung');
});
