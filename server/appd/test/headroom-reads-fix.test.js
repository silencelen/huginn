'use strict';

// The fix round of the usage check's off-loop reads (Train M):
// 1. fail()'s C-u goes only after a fresh look: a draft begun after the picker closed under the
//    ladder keeps every letter; `/model` left in the box is still cleared; a look that does not
//    come back clears nothing.
// 2. After `s`, a switch-record read that does not come back, or that throws, gives back:
//    Escape only while the picker is drawn, never C-u. The size before `/model` that throws
//    types nothing at all.
// 3. An unchanged transcript is not read again (same size, mtime and inode, same claude session
//    id and path); a changed one is; a kept answer never crosses to another session or path;
//    bytes appended after one are seen on the next tick. Bytes per tick for 20 idle sessions.
// 4. ladderUnlessStalled lifted without the off-loop reader reads on the loop and sees the 429.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const pane = require('../lib/pane');
const typing = require('../lib/typing');
const headroomLib = require('../lib/headroom');
const resumeLib = require('../lib/resume');
const transcriptLib = require('../lib/transcript');
const { lift } = require('./ladder-lift');
const { pickerFrame, listOn } = require('./fixtures/picker-frame');

const RULE = '─'.repeat(80);
const SID = 'sid-dev';
const FILE = '/nonexistent/projects/dev/sid-dev.jsonl';
const SET_ASIDE = 50;
const DRAFT = 'please also check the logs';
const TARGET = 'Opus 5.5';

/** A stand-in Claude Code: a composer and the `/model` picker (the whole list drawn). */
class Session {
  constructor({ keepOpen = false } = {}) {
    this.rows = listOn('Fable 5.1');
    this.cursor = Math.max(0, this.rows.findIndex((r) => r.current));
    this.picker = false;
    this.composer = '';
    this.keys = [];
    this.t = 0;
    this.switched = null;
    this.mark = null;
    this.keepOpen = keepOpen;
    this.onCapture = null;
    this.blind = false;
  }
  screen() {
    if (this.picker) return pickerFrame(this.rows, this.cursor, { visible: 0 });
    return ['', RULE, `❯ ${this.composer}`, RULE, '  [dev] Fable 5.1 · ctx 4%'];
  }
  type(text) {
    this.keys.push(text);
    if (this.picker) {
      if (text === 's') { this.switched = this.rows[this.cursor].label; if (!this.keepOpen) this.picker = false; }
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
    if (args[0] === 'capture-pane') {
      if (fake.onCapture) fake.onCapture();
      if (fake.blind) return { err: new Error('no server'), stdout: '', stderr: '' };
      return { err: null, stdout: `${fake.screen().join('\n')}\n`, stderr: '' };
    }
    if (args[0] === 'send-keys') {
      const rest = args.slice(3);
      if (rest[0] === '-l') fake.type(rest[rest.length - 1]); else for (const k of rest) fake.key(k);
    }
    return { err: null, stdout: '', stderr: '' };
  };
}

function ladderFor(fake, { stat, slice, enterAfterLook = null }) {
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
    enterAfterLook: enterAfterLook || (async (name) => { await run('tmux', ['send-keys', '-t', `=${name}:`, 'Enter']); return {}; }),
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
    modelswitch: { readSwitch: () => null },
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
  return { ...L, logs };
}

const never = () => new Promise(() => { });
const sized = async () => ({ size: 4096 });

test('fail() after the picker closed under the ladder: no C-u into the draft begun meanwhile', async () => {
  const fake = new Session();
  // The look that sees the cursor arrive on the target row is drawn; at the next look the
  // person has closed the picker (their Escape) and begun a message.
  let arrived = null;
  let looks = 0;
  fake.onCapture = () => {
    looks += 1;
    if (arrived === null && fake.picker && fake.rows[fake.cursor].label === TARGET) arrived = looks;
    else if (arrived !== null && looks > arrived) fake.personTypes(DRAFT);
  };
  const r = await ladderFor(fake, { stat: sized, slice: async () => null }).applyLadder('dev', 'opus');
  assert.ok(fake.mark !== null, 'the person acted under the ladder');
  assert.equal(r.ok, false);
  assert.match(r.reason, /picker closed before|vanished/);
  assert.equal(fake.switched, null, 's was never typed');
  assert.equal(fake.keysAfter().includes('C-u'), false, `no C-u (sent: ${JSON.stringify(fake.keysAfter())})`);
  assert.equal(fake.composer, DRAFT, 'the draft keeps every letter');
});

test('fail() with `/model` left in the box still clears it; a look that does not come back clears nothing', async () => {
  const left = new Session();
  const r1 = await ladderFor(left, { stat: sized, slice: async () => null, enterAfterLook: async () => ({ failed: true }) }).applyLadder('dev', 'opus');
  assert.equal(r1.ok, false);
  assert.ok(left.keys.includes('C-u'), `the daemon's own /model is cleared (keys: ${JSON.stringify(left.keys)})`);
  assert.equal(left.composer, '');

  const blind = new Session();
  const r2 = await ladderFor(blind, {
    stat: sized,
    slice: async () => null,
    enterAfterLook: async () => { blind.blind = true; return { failed: true }; },
  }).applyLadder('dev', 'opus');
  assert.equal(r2.ok, false);
  assert.equal(blind.keys.includes('C-u'), false, `no look, no C-u (keys: ${JSON.stringify(blind.keys)})`);
  assert.equal(blind.composer, '/model', 'left for whoever looks next');
});

test('after `s`: a record read that never comes back gives back, Escape only while the picker is drawn, never C-u', async () => {
  const fake = new Session({ keepOpen: true });
  const L = ladderFor(fake, { stat: sized, slice: () => never() });
  const r = await L.applyLadder('dev', 'opus');
  assert.equal(fake.switched, TARGET);
  assert.equal(r.ok, false);
  assert.equal(r.delivery, 'delivery_unconfirmed');
  assert.match(r.reason, /record of the switch was not read in time/);
  const afterS = fake.keys.slice(fake.keys.lastIndexOf('s') + 1);
  assert.deepEqual(afterS, ['Escape'], 'one Escape, on a picker the look saw drawn');
  assert.equal(fake.picker, false);
  assert.ok(L.logs.some((l) => /was not read in 0 s|not read in/.test(l)), 'said in the journal');
});

test('after `s`: a record read that throws gives back; no key reaches the draft begun after the switch', async () => {
  const fake = new Session();
  const r = await ladderFor(fake, {
    stat: sized,
    slice: async () => { fake.personTypes(DRAFT); throw new Error('EIO'); },
  }).applyLadder('dev', 'opus');
  assert.equal(fake.switched, TARGET);
  assert.equal(r.delivery === 'confirmed', false);
  assert.deepEqual(fake.keysAfter(), [], `no key after the read (sent: ${JSON.stringify(fake.keysAfter())})`);
  assert.equal(fake.composer, DRAFT);
});

test('a size read that throws before `/model` types nothing at all', async () => {
  const fake = new Session();
  const r = await ladderFor(fake, { stat: () => { throw new Error('EIO'); }, slice: async () => null }).applyLadder('dev', 'opus');
  assert.equal(r.ok, false);
  assert.match(r.reason, /not read in time; \/model was not typed/);
  assert.deepEqual(fake.keys, [], 'no key at all');
});

// ---- the kept answers of headroomSessionTail ---------------------------------------------------

const dir = fs.mkdtempSync(path.join(os.tmpdir(), `headroom-fix-${process.pid}-`));
after(() => fs.rmSync(dir, { recursive: true, force: true }));
const line = (r) => `${JSON.stringify(r)}\n`;
const TEXT = 'x'.repeat(1800);
function transcript(file, n = 700) {
  let s = '';
  for (let i = 0; i < n; i++) {
    s += i % 2
      ? line({ type: 'assistant', message: { model: 'claude-fable-5-1', content: [{ type: 'text', text: `${i} ${TEXT}` }] }, timestamp: new Date(1_789_500_000_000 + i).toISOString() })
      : line({ type: 'user', message: { content: `${i} ${TEXT}` }, timestamp: new Date(1_789_500_000_000 + i).toISOString() });
  }
  fs.writeFileSync(file, s);
}
const STALL = line({
  type: 'assistant', isApiErrorMessage: true, apiErrorStatus: 429, timestamp: new Date().toISOString(),
  message: { model: '<synthetic>', content: [{ type: 'text', text: "You're out of usage credits. Run /usage-credits to keep using Fable 5.1 or /model to switch models." }] },
});

function tailFor(state) {
  const count = { tails: 0 };
  const L = lift(['headroomSessionTail', 'headroomRead', 'transcriptSliceAsync', 'tailRecords'], {
    fs, path, Buffer, Date, setTimeout, clearTimeout, log: () => { },
    BG_SCAN_STUCK_MS: 60_000,
    transcriptPath: (name) => (state[name] || {}).transcript || null,
    readSessionState: (name) => state[name] || null,
    readTranscriptTailAsync: (...a) => { count.tails += 1; return transcriptLib.readTranscriptTailAsync(...a); },
  });
  return { ...L, count };
}
const rchar = () => {
  try { return Number(/rchar:\s*(\d+)/.exec(fs.readFileSync('/proc/self/io', 'utf8'))[1]); } catch { return null; }
};

test('an unchanged transcript is not read again; a changed size or mtime is; appended bytes are seen on the next tick', async () => {
  const file = path.join(dir, 'a.jsonl');
  transcript(file, 60);
  const state = { a: { sessionId: 'sid-a', transcript: file } };
  const L = tailFor(state);
  const s = { name: 'a', claudeSessionId: 'sid-a' };
  const first = await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 1);
  const again = await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 1, 'same size, mtime and inode: the kept answer, no read');
  assert.deepEqual(again.records, first.records);
  assert.equal(again.tail256.text, first.tail256.text);
  delete L.headroomSessionTail.kept;
  const fresh = await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 2);
  assert.deepEqual(again.records, fresh.records, 'the kept answer is what a fresh read gives');

  fs.appendFileSync(file, STALL);
  const stalled = await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 3, 'a grown transcript is read');
  assert.equal(stalled.records[stalled.records.length - 1].apiErrorStatus, 429, 'the new stall is seen');
  assert.ok(resumeLib.stallOf(stalled.records, {}), 'and reads as a stall');

  fs.appendFileSync(file, line({ type: 'user', message: { content: '<local-command-stdout>Set model to `Opus 5.5` for this session only</local-command-stdout>' } }));
  const switched = await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 4);
  assert.ok(switched.tail32.text.includes('Set model to `Opus 5.5`'), 'the switch is seen');

  const st = fs.statSync(file);
  fs.utimesSync(file, st.atime, new Date(st.mtimeMs + 7_000));
  await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 5, 'same size, another mtime: read');
});

test('a kept answer never crosses to another session or path', async () => {
  const x = path.join(dir, 'x.jsonl');
  const y = path.join(dir, 'y.jsonl');
  transcript(x, 40);
  fs.writeFileSync(y, `${fs.readFileSync(x, 'utf8')}${STALL}`);
  const state = { a: { sessionId: 'sid-a', transcript: x }, b: { sessionId: 'sid-b', transcript: x } };
  const L = tailFor(state);
  await L.headroomSessionTail({ name: 'a', claudeSessionId: 'sid-a' });
  await L.headroomSessionTail({ name: 'b', claudeSessionId: 'sid-b' });
  assert.equal(L.count.tails, 2, 'another claude session on the same path is read for itself');
  state.a = { sessionId: 'sid-a', transcript: y };
  const moved = await L.headroomSessionTail({ name: 'a', claudeSessionId: 'sid-a' });
  assert.equal(L.count.tails, 3, 'the same session on another path is read');
  assert.equal(moved.file, y);
  assert.equal(moved.records[moved.records.length - 1].apiErrorStatus, 429, 'with that path\'s bytes');
  state.a = { sessionId: 'sid-a2', transcript: y };
  assert.equal(await L.headroomSessionTail({ name: 'a', claudeSessionId: 'sid-a' }), null, 'a session restarted onto another claude session gets nothing');
});

test('cost: 20 idle sessions, bytes read per tick before and after', async (t) => {
  const base = path.join(dir, 'idle.jsonl');
  transcript(base, 700);   // about 1.3 MiB: the 1 MiB read-ahead and the 256 KiB tail are read whole
  const state = {};
  const sessions = [];
  for (let i = 0; i < 20; i++) {
    const p = path.join(dir, `idle-${i}.jsonl`);
    try { fs.linkSync(base, p); } catch { fs.copyFileSync(base, p); }
    state[`s${i}`] = { sessionId: `sid-${i}`, transcript: p };
    sessions.push({ name: `s${i}`, claudeSessionId: `sid-${i}` });
  }
  const L = tailFor(state);
  // keep: false is the reader as it was before (every answer dropped after its tick).
  const tick = async ({ keep }) => {
    if (!keep) delete L.headroomSessionTail.kept;
    const r0 = rchar();
    const got = await Promise.all(sessions.map((s) => L.headroomSessionTail(s)));
    const r1 = rchar();
    if (!keep) delete L.headroomSessionTail.kept;
    assert.ok(got.every((g) => g && g.records.length > 0));
    return r0 === null || r1 === null ? null : r1 - r0;
  };
  const before = [await tick({ keep: false }), await tick({ keep: false })];
  const readsBefore = L.count.tails;
  const after_ = [await tick({ keep: true }), await tick({ keep: true }), await tick({ keep: true })];
  assert.equal(readsBefore, 40, 'every tick read every transcript');
  assert.equal(L.count.tails, 60, 'the first tick that keeps reads them once; the next two read none');
  t.diagnostic(`bytes per tick, 20 idle sessions: before ${JSON.stringify(before)}, after ${JSON.stringify(after_)}`);
  if (before[1] !== null) {
    assert.ok(before[1] > 20 * 1024 * 1024, `before: ${before[1]} bytes`);
    assert.ok(after_[1] < 256 * 1024 && after_[2] < 256 * 1024, `after: ${after_[1]}, ${after_[2]} bytes`);
  }
});

test('ladderUnlessStalled lifted without the off-loop reader reads on the loop and sees the 429', async () => {
  const file = path.join(dir, 'b.jsonl');
  fs.writeFileSync(file, line({ type: 'user', message: { content: 'refactor the backup job' }, timestamp: new Date().toISOString() }) + STALL);
  const typed = [];
  const L = lift(['ladderUnlessStalled', 'tailRecords', 'transcriptTail'], {
    fs, Buffer, Date, JSON, resumeLib, transcriptPath: () => file, log: () => { },
    applyLadder: async (name, to) => { typed.push(to); return { ok: true, delivery: 'confirmed', to }; },
  });
  const r = await L.ladderUnlessStalled('b', 'opus');
  assert.deepEqual(typed, []);
  assert.match(r.reason, /stalled on a usage limit/, `the 429 decides it, not a missing reader: ${r.reason}`);
});
