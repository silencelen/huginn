'use strict';

// Hostile checks of the usage check's fix round (Train M):
// 1. FINDING: the size before `/model`, read the way fs.promises.stat really fails (a rejected
//    promise, EIO; not a synchronous throw), types nothing at all.
// 2. FINDING: fail()'s C-u after a fresh look: a draft that holds the picker's own words (a pasted
//    capture of it) keeps every letter.
// 3. GUARD: a kept tail is not reused for a replaced transcript of the same size and mtime (a new
//    inode), and a read that failed is not kept.
// 4. GUARD: with the off-loop reader present, as in the daemon, ladderUnlessStalled reads its
//    transcript only off the loop: what headroom-reads-offloop test 1 greps for, by behaviour.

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
const { lift, SRC_FILE } = require('./ladder-lift');
const { pickerFrame, listOn } = require('./fixtures/picker-frame');

const RULE = '─'.repeat(80);
const SID = 'sid-dev';
const FILE = '/nonexistent/projects/dev/sid-dev.jsonl';
const SET_ASIDE = 50;
const TARGET = 'Opus 5.5';

/** A stand-in Claude Code: a composer (a draft's later lines drawn two columns in) and the `/model` picker. */
class Session {
  constructor() {
    this.rows = listOn('Fable 5.1');
    this.cursor = Math.max(0, this.rows.findIndex((r) => r.current));
    this.picker = false;
    this.composer = '';
    this.keys = [];
    this.t = 0;
    this.switched = null;
    this.mark = null;
  }
  screen() {
    if (this.picker) return pickerFrame(this.rows, this.cursor, { visible: 0 });
    const [first, ...rest] = this.composer.split('\n');
    return ['', RULE, `❯ ${first}`, ...rest.map((l) => `  ${l}`), RULE, '  [dev] Fable 5.1 · ctx 4%'];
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

function ladderFor(fake, { stat, slice }) {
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
    BG_SCAN_STUCK_MS: SET_ASIDE,
    modelswitch: { readSwitch: () => null },
    STATE_DIR: '/nonexistent',
  }, {
    helpers: ['PICKER_LATE_MS', 'PICKER_MOVE_MS', 'PICKER_CLOSE_MS', 'PICKER_ESCAPES',
      'headroomRead', 'ladderSwitchRecorded', 'localCommandOutput', 'LADDER_FEEDBACK_RE'],
  });
}
const noRecord = async () => ({ buf: Buffer.alloc(0), size: 4096, start: 4096 });

test('FINDING: a size read that fails as fs.promises.stat fails (a rejected promise, EIO) types nothing at all', async () => {
  const fake = new Session();
  const eio = async () => { throw Object.assign(new Error('EIO: i/o error, stat'), { code: 'EIO' }); };
  const r = await ladderFor(fake, { stat: eio, slice: noRecord }).applyLadder('dev', 'opus');
  assert.equal(r.ok, false);
  assert.deepEqual(fake.keys, [], `the size was not read, so no key at all (sent: ${JSON.stringify(fake.keys)}; ${r.reason})`);
});

test('FINDING: fail()\'s C-u on a draft that holds the picker\'s own words: the draft keeps every letter', async () => {
  const fake = new Session();
  const draft = ['it showed me this, what does it mean?', 'Select model', 'Enter to confirm · Esc to cancel'].join('\n');
  // `s` lands and the picker closes; the person begins a message (a pasted capture of the picker)
  // while the ladder waits for Claude Code's record of the switch, which never comes.
  const r = await ladderFor(fake, {
    stat: async () => ({ size: 4096 }),
    slice: async () => { fake.personTypes(draft); return noRecord(); },
  }).applyLadder('dev', 'opus');
  assert.equal(fake.switched, TARGET);
  assert.equal(r.ok, false);
  assert.equal(fake.keysAfter().includes('C-u'), false, `no C-u into the person's text (sent after it: ${JSON.stringify(fake.keysAfter())}; ${r.reason})`);
  assert.equal(fake.composer, draft, 'the draft keeps every letter');
});

// ---- headroomSessionTail's kept answers and ladderUnlessStalled's reads ------------------------

const dir = fs.mkdtempSync(path.join(os.tmpdir(), `headroom-confirm2-${process.pid}-`));
after(() => fs.rmSync(dir, { recursive: true, force: true }));
const line = (r) => `${JSON.stringify(r)}\n`;
const STALL = line({
  type: 'assistant', isApiErrorMessage: true, apiErrorStatus: 429, timestamp: new Date().toISOString(),
  message: { model: '<synthetic>', content: [{ type: 'text', text: "You're out of usage credits. Run /usage-credits to keep using Fable 5.1 or /model to switch models." }] },
});
const ASKED = line({ type: 'user', message: { content: 'refactor the backup job' }, timestamp: new Date().toISOString() });
/** A user line of exactly `len` bytes. */
const filler = (len) => line({ type: 'user', message: { content: 'y'.repeat(len - line({ type: 'user', message: { content: '' } }).length) } });

function tailFor(state, readTail = null) {
  const count = { tails: 0 };
  const L = lift(['headroomSessionTail', 'headroomRead', 'transcriptSliceAsync', 'tailRecords'], {
    fs, path, Buffer, Date, setTimeout, clearTimeout, log: () => { },
    BG_SCAN_STUCK_MS: 60_000,
    transcriptPath: (name) => (state[name] || {}).transcript || null,
    readSessionState: (name) => state[name] || null,
    readTranscriptTailAsync: (...a) => { count.tails += 1; return (readTail || transcriptLib.readTranscriptTailAsync)(...a); },
  });
  return { ...L, count };
}

test('GUARD: a kept tail is not reused for a replaced transcript of the same size and mtime, nor kept from a failed read', async () => {
  const file = path.join(dir, 'r.jsonl');
  const next = path.join(dir, 'r.next');
  fs.writeFileSync(file, ASKED + filler(STALL.length));
  fs.writeFileSync(next, ASKED + STALL);
  fs.utimesSync(file, 1_789_000_000, 1_789_000_000);
  fs.utimesSync(next, 1_789_000_000, 1_789_000_000);
  const state = { r: { sessionId: 'sid-r', transcript: file } };
  const s = { name: 'r', claudeSessionId: 'sid-r' };
  const L = tailFor(state);
  const first = await L.headroomSessionTail(s);
  assert.ok(!resumeLib.stallOf(first.records, {}), 'no stall in the first file');
  await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 1, 'unchanged: the kept answer');

  const was = fs.statSync(file);
  fs.renameSync(next, file);
  const now = fs.statSync(file);
  assert.ok(now.size === was.size && now.mtimeMs === was.mtimeMs && now.ino !== was.ino, 'the same size and mtime, another inode');
  const replaced = await L.headroomSessionTail(s);
  assert.equal(L.count.tails, 2, 'a replaced file is read, though its size and mtime match');
  assert.ok(resumeLib.stallOf(replaced.records, {}), 'and its stall is seen');

  let failOnce = true;
  const F = tailFor(state, (...a) => {
    if (failOnce) { failOnce = false; return Promise.reject(Object.assign(new Error('EIO'), { code: 'EIO' })); }
    return transcriptLib.readTranscriptTailAsync(...a);
  });
  const failed = await F.headroomSessionTail(s);
  assert.equal(failed.t, null, 'the failed read answers no events');
  const again = await F.headroomSessionTail(s);
  assert.equal(F.count.tails, 2, 'a failed read is not kept: the unchanged file is read again');
  assert.ok(again.t, 'and that read answers');
});

test('GUARD: with the off-loop reader present, as in the daemon, ladderUnlessStalled reads its transcript only off the loop', async () => {
  // The daemon declares the reader at the top level: the branch for a lift without it never runs there.
  assert.ok(fs.readFileSync(SRC_FILE, 'utf8').includes('\nasync function headroomRead('), 'headroomRead is a top-level declaration');
  const stalled = path.join(dir, 'stalled.jsonl');
  const calm = path.join(dir, 'calm.jsonl');
  fs.writeFileSync(stalled, ASKED + STALL);
  fs.writeFileSync(calm, ASKED + line({ type: 'assistant', message: { model: 'claude-fable-5-1', content: [{ type: 'text', text: 'done' }] }, timestamp: new Date().toISOString() }));
  const files = new Set([stalled, calm]);
  const sync = [];
  const seen = (how, p) => { if (files.has(String(p))) sync.push(`${how} ${path.basename(String(p))}`); };
  const tripFs = {
    ...fs,
    openSync: (p, ...a) => { seen('openSync', p); return fs.openSync(p, ...a); },
    readFileSync: (p, ...a) => { seen('readFileSync', p); return fs.readFileSync(p, ...a); },
    statSync: (p, ...a) => { seen('statSync', p); return fs.statSync(p, ...a); },
  };
  const state = { s1: { sessionId: 'sid-1', transcript: stalled }, s2: { sessionId: 'sid-2', transcript: calm }, s3: { sessionId: 'sid-3', transcript: calm } };
  const typed = [];
  let readTail = transcriptLib.readTranscriptTailAsync;
  const L = lift(['ladderUnlessStalled', 'headroomSessionTail', 'headroomRead', 'transcriptSliceAsync', 'tailRecords'], {
    fs: tripFs, path, Buffer, Date, JSON, setTimeout, clearTimeout, log: () => { }, resumeLib,
    BG_SCAN_STUCK_MS: 1_500,
    transcriptPath: (name) => (state[name] || {}).transcript || null,
    readSessionState: (name) => state[name] || null,
    readTranscriptTailAsync: (...a) => readTail(...a),
    transcriptTail: (file) => { sync.push(`transcriptTail ${path.basename(String(file))}`); return null; },
    applyLadder: async (name, to) => { typed.push(name); return { ok: true, delivery: 'confirmed', to }; },
  });
  const r1 = await L.ladderUnlessStalled('s1', 'opus');
  assert.match(r1.reason || '', /stalled on a usage limit/, `the stall decides it: ${JSON.stringify(r1)}`);
  const r2 = await L.ladderUnlessStalled('s2', 'opus');
  assert.equal(r2.ok, true, `a calm session goes on to the move: ${JSON.stringify(r2)}`);
  readTail = () => new Promise(() => { });
  const r3 = await L.ladderUnlessStalled('s3', 'opus');
  assert.match(r3.reason || '', /not read in time; nothing was typed/, `an unread decides nothing: ${JSON.stringify(r3)}`);
  assert.deepEqual(typed, ['s2'], 'only the calm session reaches applyLadder');
  assert.deepEqual(sync, [], 'no synchronous read of a transcript, on any of the three');
});
