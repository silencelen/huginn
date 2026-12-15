'use strict';
// lib/queueedit.js: the queued-message edit reads the screen before EVERY key
// it uses to clear the prompt.
//
// Up pulls the queued messages back into the prompt (or, with nothing typed
// queued, recalls a line of history), and the edit then clears the prompt with
// C-u and BSpace, never Escape. Each of those keys is pressed only on a fresh
// look that shows the input box itself (no dialog, a screen that reads) holding
// text the edit can account for: what the popAll records say Up pulled back, or
// the line Up recalled, or what clearing it from the end leaves. A dialog, an
// unreadable screen, or somebody else's words in the box: nothing more is
// pressed, the answer is `unknown`, and the popped messages not typed back are
// handed back as `unsent` (a delete's target never; an edit's in its original
// words). A line in the prompt equal to a message queued before Up is waited on
// (a read, no key) for its popAll record BEFORE anything is cleared: when the
// record lands, the edit goes on as any popped edit does, and nothing is lost.
//
// The pane script is driven against a fake Claude Code whose queue records go
// to a REAL transcript file read by a REAL QueueTracker (as in
// queueedit-gone.test.js), and every key is counted. The daemon's real path is
// driven at the end, with fixtures/fake-cc-history.js in tmux.
//
// SAFETY (the daemon part): tmux on a private `-L` socket; data, state and
// Claude dirs scratch; every HUGINN_* variable of the calling shell dropped;
// no-owner-contact blanks the relay, the push key and the memory host; the port
// comes out of this file's own block and the daemon answering on it is proven
// to be this one.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const cq = require('../lib/ccqueue');
const qe = require('../lib/queueedit');
const kit = require('./ccqueue-tail');
const { untilDrawn } = require('./until-drawn');
const { freePortInBlock, ownDaemon } = require('./daemon-port');

const SID = '00000000-0000-4000-8000-0000000000d4';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const NAME = 'work';
const RULE = '─'.repeat(60);
const HISTORY = 'a prompt from an hour ago';
const MSG = 'deploy the release';
const LINTER = 'and run the linter';
const DOCS = 'then update the docs';
const FAST = { popWaitMs: 200, popQuietMs: 20, pollMs: 2, paintWaitMs: 50, keyBeatMs: 0, confirmMs: 0, enqueueWaitMs: 50, keyEffectMs: 300 };
const GONE = 'This message isn\'t queued any more';
const CLEAR_KEYS = ['C-u', 'BSpace'];

const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
function scratchFile() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'queueedit-reads-'));
  dirs.push(d);
  return path.join(d, 'cc.jsonl');
}
const st = (file) => ({ transcript: file, sessionId: SID, state: 'running', stateSinceMs: T0 });

/**
 * Claude Code mid-turn: an input box, its queue and prompt history; queue
 * records appended to `file`. `modal`: a dialog is up and takes every key
 * (counted in `intoDialog`). `stalled`: the UI holds the keys and draws
 * nothing until resume(). `holdPops`: Up draws what it pops at once, and its
 * popAll records wait for release(), which notes RECORDS in the key log.
 */
class FakeCC {
  constructor(file, { wrap = 0 } = {}) {
    this.file = file;
    this.wrap = wrap;     // draw the input wrapped at this many characters a row (0: never)
    this.t = kit.tail({ sid: SID, t0: T0 });
    this.written = 0;
    this.queue = [];
    this.input = [''];
    this.keyLog = [];
    this.typed = [];
    this.hooks = {};      // beforeKey(k, cc), afterKey(k, cc), afterType(text, cc)
    this.modal = false;
    this.intoDialog = 0;  // keys and messages that went into a dialog
    this.intoDraft = 0;   // messages typed in behind words already in the prompt
    this.stalled = false;
    this.held = [];
    this.holdPops = false;
    this.heldPops = [];
    this.history = HISTORY;
    this.t.prompt('start working');
    this.flush();
  }
  flush() {
    const add = this.t.lines.slice(this.written);
    this.written = this.t.lines.length;
    if (add.length) fs.appendFileSync(this.file, add.map((r) => `${JSON.stringify(r)}\n`).join(''));
  }
  enqueue(text) { this.queue.push(text); this.t.enqueue(text); this.flush(); }
  takeUnseen(text) { this.queue.splice(this.queue.indexOf(text), 1); }
  bare() { return this.input.length === 1 && this.input[0] === ''; }
  rows() {
    if (!this.wrap) return this.input;
    const out = [];
    for (const l of this.input) {
      if (!l) { out.push(''); continue; }
      for (let i = 0; i < l.length; i += this.wrap) out.push(l.slice(i, i + this.wrap));
    }
    return out;
  }
  lines() {
    if (this.modal) {
      return ['Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. Yes, and do not ask again', '  3. No', '',
        'Enter to select · Esc to cancel'];
    }
    const box = this.queue.length && this.bare() ? ['Press up to edit queued messages'] : this.rows();
    return ['● working on it', '', RULE, ...box.map((l, i) => (i ? `  ${l}` : `❯ ${l}`)), RULE,
      '  [x] Fable 5.2 · ctx 5%', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
  }
  key(k) {
    this.keyLog.push(k);
    if (this.hooks.beforeKey) this.hooks.beforeKey(k, this);
    if (this.modal) { this.intoDialog++; return; }
    if (this.stalled) { this.held.push(k); return; }
    this.apply(k);
    if (this.hooks.afterKey) this.hooks.afterKey(k, this);
  }
  resume() { this.stalled = false; const ks = this.held; this.held = []; for (const k of ks) this.apply(k); }
  release() {
    this.keyLog.push('RECORDS');
    for (const t of this.heldPops) this.t.popAll(t);
    this.heldPops = [];
    this.flush();
  }
  apply(k) {
    if (k === 'Up') {
      const typed = this.queue.filter((t) => !cq.isSystemText(t));
      if (typed.length) {
        this.queue = this.queue.filter((t) => cq.isSystemText(t));
        for (const t of typed) { if (this.holdPops) this.heldPops.push(t); else this.t.popAll(t); }
        this.flush();
        const lines = typed.join('\n').split('\n');
        this.input = this.bare() ? lines : [...this.input, ...lines];
      } else if (this.bare()) {
        this.input = this.history.split('\n');
      }
    } else if (k === 'C-u') {
      this.input[this.input.length - 1] = '';
    } else if (k === 'BSpace') {
      const last = this.input.length - 1;
      if (this.input[last] === '' && last > 0) this.input.pop();
      else this.input[last] = this.input[last].slice(0, -1);
    } else {
      throw new Error(`unexpected key ${k}`);
    }
  }
  // A paste goes wherever the pane is, as tmux would put it: into a dialog, or in behind words.
  sendText(text) {
    if (this.modal) { this.intoDialog++; this.keyLog.push(`TYPE-INTO-DIALOG:${text}`); return { ok: true, held: true, submitted: false }; }
    if (!this.bare()) { this.intoDraft++; this.keyLog.push(`TYPE-BEHIND:${this.input.join('|')}:${text}`); }
    else this.keyLog.push(`TYPE:${text}`);
    this.typed.push(text);
    this.input = [''];
    this.enqueue(text);
    if (this.hooks.afterType) this.hooks.afterType(text, this);
    return { ok: true, submitted: true };
  }
}

/** The job's io over the fake and a real tracker, as huginn-appd.js editCcQueueFor wires it. */
function ioFor(cc, tr, { onOps = null, onCapture = null } = {}) {
  const file = cc.file;
  return {
    sameSession: async () => true,
    queue: () => {
      const w = tr.poll(NAME, st(file));
      if (!w) return null;
      return { certain: w.certain, items: (tr.items(NAME) || []).map((i) => ({ id: i.id, system: !!i.system, text: i.text })) };
    },
    departed: (id) => tr.departed(NAME, id),
    // `onCapture`: the screen changes on a LOOK, not on a clock, so a starved machine cannot reorder it.
    capture: async () => { if (onCapture) onCapture(cc); return cc.lines(); },
    keys: async (...ks) => { for (const k of ks) cc.key(k); return true; },
    mark: () => fs.statSync(file).size,
    opsSince: (mark) => {
      if (onOps) onOps(cc);   // the screen may change while the transcript is scanned
      const size = fs.statSync(file).size;
      return size <= mark ? [] : cq.scanQueueOps(fs, file, mark, size).records;
    },
    emptied: (mark) => cc.file === file && tr.emptied(NAME, mark),
    sendText: async (t) => cc.sendText(t),
    sleep: (ms) => new Promise((r) => { setTimeout(r, ms); }),
    log: () => { },
  };
}

/** A session whose tracker lists `texts` (certain, editable), and the item for `target`. */
function listed(texts, target = texts[0], opts = {}) {
  const cc = new FakeCC(scratchFile(), opts);
  const tr = new cq.QueueTracker();
  for (const t of texts) cc.enqueue(t);
  const items = ioFor(cc, tr).queue();
  assert.equal(items.certain, true);
  const item = items.items.find((i) => i.text === target);
  assert.ok(item, 'the target is listed');
  return { cc, tr, target: item };
}
/** A session that lists `text`, which Claude Code no longer holds: Up recalls history. */
function stale(text = 'also run the tests') {
  const s = listed([text]);
  s.cc.takeUnseen(text);
  return s;
}
const textsListed = (cc, tr) => tr.poll(NAME, st(cc.file)).items.map((i) => i.text);
const del = (cc, tr, target) => qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
const clearKeys = (cc) => cc.keyLog.filter((k) => CLEAR_KEYS.includes(k)).length;

// ---- a dialog: no key reaches it -----------------------------------------------------------

test('a dialog opens between Up and the clear (Up popped): no key after Up, unknown, nothing offered twice (probe 6)', async () => {
  const { cc, tr, target } = listed([MSG, LINTER]);
  cc.hooks.afterKey = (k, c) => { if (k === 'Up') c.modal = true; };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up'], `no key after Up; the log: ${cc.keyLog.join(' ')}`);
  assert.equal(cc.intoDialog, 0, 'not one key into the dialog');
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', undefined], JSON.stringify(out));
  assert.match(out.error, /dialog/);
  assert.match(out.error, /in the prompt now/, 'it says where the messages are');
  assert.deepEqual(cc.input, [MSG, LINTER], 'what Up pulled back is in the prompt, untouched');
  assert.deepEqual(cc.typed, []);
});

test('a dialog opens between Up and the look (Up recalled history): no key after Up, unknown, still listed', async () => {
  const { cc, tr, target } = stale();
  cc.hooks.afterKey = (k, c) => { if (k === 'Up') c.modal = true; };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up'], `no key after Up; the log: ${cc.keyLog.join(' ')}`);
  assert.equal(cc.intoDialog, 0, 'not one key into the dialog');
  assert.deepEqual([out.ok, out.result], [false, 'unknown'], JSON.stringify(out));
  assert.match(out.error, /dialog/);
  assert.deepEqual(textsListed(cc, tr), [target.text], 'nothing proven: still listed');
});

test('a dialog opens mid-clear (Up popped): the clear stops at once, unknown, the others handed back', async () => {
  const { cc, tr, target } = listed([MSG, LINTER, DOCS]);
  cc.hooks.afterKey = (k, c) => { if (k === 'C-u') c.modal = true; };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u'], `the clear stopped at the dialog; the log: ${cc.keyLog.join(' ')}`);
  assert.equal(cc.intoDialog, 0, 'not one key into the dialog');
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [LINTER, DOCS]], JSON.stringify(out));
  assert.match(out.error, /dialog/);
  assert.deepEqual(cc.typed, []);
});

test('a dialog opens mid-clear (Up recalled history): the clear stops at once, unknown, still listed', async () => {
  const { cc, tr, target } = stale();
  cc.history = `${HISTORY}\nand a second line`;
  cc.hooks.afterKey = (k, c) => { if (k === 'C-u') c.modal = true; };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u'], `the clear stopped at the dialog; the log: ${cc.keyLog.join(' ')}`);
  assert.equal(cc.intoDialog, 0, 'not one key into the dialog');
  assert.deepEqual([out.ok, out.result], [false, 'unknown'], JSON.stringify(out));
  assert.match(out.error, /dialog/);
  assert.deepEqual(textsListed(cc, tr), [target.text], 'nothing proven: still listed');
});

// ---- text the edit cannot account for: never cleared ----------------------------------------

test('somebody types into the prompt mid-clear: the clear stops, their words stay, unknown, the others handed back', async () => {
  const { cc, tr, target } = listed([MSG, LINTER]);
  let typedIn = false;
  cc.hooks.afterKey = (k, c) => {
    if (k === 'BSpace' && !typedIn) { typedIn = true; c.input[c.input.length - 1] += ' and wait for me'; }
  };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u', 'BSpace'], `no key after their words showed; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(cc.input, [`${MSG} and wait for me`], 'their words are still in the prompt');
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [LINTER]], JSON.stringify(out));
  assert.deepEqual(cc.typed, []);
});

test('Up shows nothing (the UI holds it): no clear key, unknown, and the held Up then pulls the message back unharmed', async () => {
  const { cc, tr, target } = listed([MSG]);
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up') c.stalled = true; };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up'], `no clear key into a prompt that showed nothing; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual([out.ok, out.result], [false, 'unknown'], JSON.stringify(out));
  assert.match(out.error, /showed nothing/);
  cc.resume();   // the held keys land now
  assert.deepEqual(cc.input, [MSG], 'no held clear key erases what Up pulled back');
});

// ---- a popped message drawn before its record: waited for, then the normal path ---------------

/** MSG and LINTER queued; Up draws both at once and their popAll records land 400 ms later. */
function drawnBeforeRecords(target) {
  const s = listed([MSG, LINTER], target);
  s.cc.hooks.beforeKey = (k, c) => {
    if (k !== 'Up' || c.holdPops) return;
    c.holdPops = true;
    setTimeout(() => c.release(), 400);
  };
  return s;
}

test('a stalled UI draws the popped messages before their records: no key until they land, then a normal delete', async () => {
  const { cc, tr, target } = drawnBeforeRecords(MSG);
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up', 'RECORDS', 'C-u', 'BSpace', 'C-u', `TYPE:${LINTER}`],
    `no clear key before the records landed; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(out, { ok: true, result: 'deleted' }, JSON.stringify(out));
  assert.deepEqual(cc.typed, [LINTER]);
  assert.deepEqual(textsListed(cc, tr), [LINTER]);
});

test('the same for an edit: the new words take the target\'s place, nothing lost', async () => {
  const { cc, tr, target } = drawnBeforeRecords(LINTER);
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'edit', newText: 'and run the linter twice' }, FAST);
  assert.deepEqual(cc.keyLog, ['Up', 'RECORDS', 'C-u', 'BSpace', 'C-u', `TYPE:${MSG}`, 'TYPE:and run the linter twice'],
    `no clear key before the records landed; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(out, { ok: true, result: 'edited' }, JSON.stringify(out));
  assert.deepEqual(textsListed(cc, tr), [MSG, 'and run the linter twice']);
});

// ---- what did not change ----------------------------------------------------------------------

test('Up recalls history: the line is cleared with one C-u, gone, and the tracker lets the message go', async () => {
  const { cc, tr, target } = stale();
  const out = await del(cc, tr, target);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE });
  assert.deepEqual(cc.keyLog, ['Up', 'C-u']);
  assert.ok(cc.bare(), 'the recalled line is cleared');
  assert.deepEqual(tr.poll(NAME, st(cc.file)).items, []);
});

test('the normal popped path: a delete and an edit, key for key as before', async () => {
  const a = listed([MSG, LINTER, DOCS], LINTER);
  const out = await del(a.cc, a.tr, a.target);
  assert.deepEqual(out, { ok: true, result: 'deleted' });
  assert.deepEqual(a.cc.keyLog, ['Up', 'C-u', 'BSpace', 'C-u', 'BSpace', 'C-u', `TYPE:${MSG}`, `TYPE:${DOCS}`]);
  assert.deepEqual(textsListed(a.cc, a.tr), [MSG, DOCS]);

  const b = listed([MSG, LINTER], LINTER);
  const ed = await qe.editCcQueue(ioFor(b.cc, b.tr), { targetId: b.target.id, action: 'edit', newText: 'and fix what it finds' }, FAST);
  assert.deepEqual(ed, { ok: true, result: 'edited' });
  assert.deepEqual(b.cc.keyLog, ['Up', 'C-u', 'BSpace', 'C-u', `TYPE:${MSG}`, 'TYPE:and fix what it finds']);
  assert.equal(clearKeys(b.cc), 3);
});

// ---- the hostile check's probes (zz-probe-clear 1, 2, 3a, 3b, 4a, 4b, 5, 7; 6 is the first test) ----

const LONG1 = 'please go through every file under the release folder and check the version strings agree with the tag';
const LONG2 = 'and after that write a short summary of anything that did not agree, with the file name and the line number';
const PROD = { ...FAST, popWaitMs: qe.DEFAULTS.popWaitMs, popQuietMs: qe.DEFAULTS.popQuietMs };

test('messages too long for one row, their records 3.5 s late: waited for, then a normal delete (probe 1)', async () => {
  const { cc, tr, target } = listed([LONG1, LONG2], LONG1, { wrap: 60 });
  cc.hooks.beforeKey = (k, c) => {
    if (k !== 'Up' || c.holdPops) return;
    c.holdPops = true;
    setTimeout(() => c.release(), 3500);   // inside popWaitMs + LATE_POP_EXTRA_MS
  };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, PROD);
  assert.deepEqual(cc.keyLog, ['Up', 'RECORDS', 'C-u', 'BSpace', 'C-u', `TYPE:${LONG2}`],
    `no clear key before the records landed; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(out, { ok: true, result: 'deleted' }, JSON.stringify(out));
});

test('the UI stalls after drawing what Up pulled back: one clear key, no change, nothing more; the others handed back (probe 2)', async () => {
  const { cc, tr, target } = listed([MSG, LINTER, DOCS]);
  cc.hooks.afterKey = (k, c) => { if (k === 'Up') c.stalled = true; };
  const out = await del(cc, tr, target);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u'], `one key, then nothing into a screen that did not answer it; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [LINTER, DOCS]], JSON.stringify(out));
  assert.match(out.error, /may still be in the prompt/);
  cc.resume();   // the held key lands now
  for (const t of [LINTER, DOCS]) assert.ok(cc.input.join('\n').includes(t) || out.unsent.includes(t), `${t} lost`);
});

test('Up recalls a line and somebody types after it during the pop wait: nothing pressed, their words kept (probe 3a)', async () => {
  const { cc, tr, target } = stale();
  let upAt = 0;
  cc.hooks.afterKey = (k) => { if (k === 'Up') upAt = Date.now(); };
  // On the first look 400 ms or more after Up: long after the recall settled, inside the wait.
  const typeIn = (c) => {
    if (upAt && !c.typedIn && Date.now() - upAt >= 400) { c.typedIn = true; c.input[c.input.length - 1] += ' and my own words'; }
  };
  const out = await qe.editCcQueue(ioFor(cc, tr, { onCapture: typeIn }), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(cc.keyLog, ['Up'], `no clear key; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual([out.ok, out.result], [false, 'unknown'], JSON.stringify(out));
  assert.deepEqual(cc.input, [`${HISTORY} and my own words`]);
  assert.deepEqual(textsListed(cc, tr), [target.text], 'nothing proven: still listed');
});

test('Up shows nothing and somebody types during the pop wait: nothing pressed, their words kept (probe 3b)', async () => {
  const { cc, tr, target } = stale();
  cc.history = '';
  let upAt = 0;
  cc.hooks.afterKey = (k) => { if (k === 'Up') upAt = Date.now(); };
  // A whole line inside the paint wait (50 ms here) counts as what Up drew (S1). The words come
  // on the first look 500 ms or more after Up: the prompt was seen bare long before, and the
  // pop wait (1 s here) is still running, so the edit looks at them before it answers.
  const typeIn = (c) => {
    if (upAt && !c.typedIn && Date.now() - upAt >= 500) { c.typedIn = true; c.input = ['my own words']; }
  };
  const out = await qe.editCcQueue(ioFor(cc, tr, { onCapture: typeIn }), { targetId: target.id, action: 'delete' },
    { ...FAST, popWaitMs: 1000 });
  assert.deepEqual(cc.keyLog, ['Up'], `no clear key; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual([out.ok, out.result], [false, 'unknown'], JSON.stringify(out));
  assert.deepEqual(cc.input, ['my own words']);
});

test('a dialog opens between two retyped messages: nothing typed into it, the rest handed back (probe 4a)', async () => {
  const { cc, tr, target } = listed([MSG, LINTER, DOCS]);
  cc.hooks.afterType = (t, c) => { if (t === LINTER) c.modal = true; };
  const out = await del(cc, tr, target);
  assert.equal(cc.intoDialog, 0, `a retyped message went into the dialog; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(cc.typed, [LINTER]);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [DOCS]], JSON.stringify(out));
  assert.match(out.error, /dialog/);
});

test('somebody starts typing between two retyped messages: nothing typed in behind their words (probe 4b)', async () => {
  const { cc, tr, target } = listed([MSG, LINTER, DOCS]);
  cc.hooks.afterType = (t, c) => { if (t === LINTER) c.input = ['wait, one more']; };
  const out = await del(cc, tr, target);
  assert.equal(cc.intoDraft, 0, `a retyped message went in behind their words; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(cc.input, ['wait, one more']);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [DOCS]], JSON.stringify(out));
});

test('a dialog drawn while the pop records are scanned: the scan comes before the look, no key into it (probe 5)', async () => {
  const { cc, tr, target } = listed([MSG, LINTER]);
  let opened = false;
  const io = ioFor(cc, tr, { onOps: (c) => { if (!opened && c.keyLog.includes('C-u')) { opened = true; c.modal = true; } } });
  const out = await qe.editCcQueue(io, { targetId: target.id, action: 'delete' }, FAST);
  assert.equal(cc.intoDialog, 0, `a clear key reached the dialog; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u']);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [LINTER]], JSON.stringify(out));
});

test('somebody pastes (drawn as a marker) as the clear empties the box: no key into their paste (probe 7)', async () => {
  const FIVE = 'step one\nstep two\nstep three\nstep four\nstep five';
  const MARK = '[Pasted text #1 +40 lines]';
  const { cc, tr, target } = listed([MSG, FIVE]);
  let pasted = false;
  let intoPaste = 0;
  cc.hooks.beforeKey = (k, c) => { if (c.input.length === 1 && c.input[0] === MARK) intoPaste++; };
  cc.hooks.afterKey = (k, c) => { if (k === 'C-u' && c.bare() && !pasted) { pasted = true; c.input = [MARK]; } };
  const out = await del(cc, tr, target);
  assert.equal(intoPaste, 0, `a clear key went into their paste; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(cc.input, [MARK]);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [FIVE]], JSON.stringify(out));
  assert.equal(clearKeys(cc), 11, 'the six lines took eleven keys, then nothing more');
});

// ---- the re-check's probes (zz-probe-mend S1, S3, A1) ------------------------------------------

test('a recall Claude Code draws late, after the pop wait (a held Up): still cleared, gone (S1)', async () => {
  const { cc, tr, target } = stale();
  let upAt = 0;
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up') { upAt = Date.now(); c.stalled = true; } };
  // The held Up lands on the first look 300 ms or more after it: past FAST's pop wait (200 ms),
  // inside the production paint wait (1 s), however late a starved machine takes its looks.
  const draw = (c) => { if (c.stalled && upAt && Date.now() - upAt >= 300) c.resume(); };
  const out = await qe.editCcQueue(ioFor(cc, tr, { onCapture: draw }), { targetId: target.id, action: 'delete' },
    { ...FAST, keyBeatMs: 60, pollMs: 50, paintWaitMs: qe.DEFAULTS.paintWaitMs });
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE }, `left in the prompt: ${JSON.stringify(cc.input)}`);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u']);
  assert.ok(cc.bare(), 'nothing left in the prompt');
});

test('a two-line recall drawn in two frames: taken once it reads the same twice, gone (S3)', async () => {
  const { cc, tr, target } = stale();
  cc.history = `${HISTORY}\nand its second line`;
  let full = null;
  cc.hooks.afterKey = (k, c) => { if (k === 'Up') { full = c.input.slice(); c.input = [full[0]]; } };
  let looks = 0;
  const frame = (c) => { if (full && ++looks === 2) c.input = full; };   // the second frame, on the second look
  const out = await qe.editCcQueue(ioFor(cc, tr, { onCapture: frame }), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE }, `left in the prompt: ${JSON.stringify(cc.input)}`);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u', 'BSpace', 'C-u']);
});

test('a slow UI that answers each clear key 1.2 s late is no stall: the edit completes (A1)', async () => {
  const { cc, tr, target } = listed([MSG, LINTER, DOCS]);
  cc.hooks.beforeKey = (k, c) => {
    if ((k === 'C-u' || k === 'BSpace') && !c.stalled) { c.stalled = true; setTimeout(() => c.resume(), 1200); }
  };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' },
    { ...FAST, keyEffectMs: qe.DEFAULTS.keyEffectMs });
  assert.deepEqual(cc.keyLog, ['Up', 'C-u', 'BSpace', 'C-u', 'BSpace', 'C-u', `TYPE:${LINTER}`, `TYPE:${DOCS}`],
    `the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual(out, { ok: true, result: 'deleted' }, JSON.stringify(out));
});

test('a clear that runs out of rounds after keys: stops, says part may still be in the prompt, the others handed back', async () => {
  // No spaces: a deleted space at a row's end is not drawn, and would read as a key the screen did not answer.
  const LONG = 'a-long-line-that-the-clear-only-ever-takes-one-character-off-at-a-time-however-hard-it-presses';
  const { cc, tr, target } = listed([MSG, LONG]);
  const apply0 = cc.apply.bind(cc);
  cc.apply = (k) => apply0(k === 'C-u' ? 'BSpace' : k);   // a C-u that takes one character, like BSpace
  const out = await del(cc, tr, target);
  assert.equal(clearKeys(cc), 24, `12 rounds of C-u and BSpace; the log: ${cc.keyLog.join(' ')}`);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', [LONG]], JSON.stringify(out));
  assert.match(out.error, /would not clear.*may still be in the prompt/);
  assert.deepEqual(cc.typed, []);
});

// ---- the daemon's real path: fixtures/fake-cc-history.js in tmux -------------------------------

let PORT = 29660 + (process.pid % 20);
const TMUX_SOCK = `huginn-qreads-${process.pid}`;
const DSID = '00000000-0000-4000-8000-0000000000d5';
const ESC = String.fromCharCode(27);
const C_U = String.fromCharCode(21);
const DEL = String.fromCharCode(127);
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
let tmp, token, daemon, base;
let saidByDaemon = '';
const panes = {};

const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const readOr = (f) => { try { return fs.readFileSync(f, 'latin1'); } catch { return ''; } };
const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
async function until(fn, ms, what) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    if (await fn()) return;
    await wait(50);
  }
  throw new Error(`timed out waiting for ${what}\n--- daemon ---\n${saidByDaemon.slice(-2000)}`);
}

/** A session whose pane runs fake-cc-history.js (with `dialog` as HG_CCH_DIALOG), listing `stale`. */
function session(suffix, dialog, stale) {
  const name = `qr-${suffix}-${process.pid}`;
  const keys = path.join(tmp, `${suffix}.keys`);
  const env = `HG_CCH_KEYS=${q(keys)} HG_CCH_HISTORY=${q(HISTORY)}${dialog ? ` HG_CCH_DIALOG=${dialog}` : ''}`;
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env ${env} ${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'fake-cc-history.js'))}`]);
  untilDrawn(TMUX_SOCK, name, /Fable 5\.2/);
  const transcript = path.join(tmp, `${suffix}.jsonl`);
  const at = Date.now() - 5000;
  fs.writeFileSync(transcript, [
    JSON.stringify({ type: 'user', message: { content: 'start working' }, timestamp: new Date(at).toISOString(), sessionId: DSID }),
    JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(at + 1000).toISOString(), sessionId: DSID, content: stale }),
  ].join('\n') + '\n');
  return { name, keys, transcript, stale };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qreads-'));
  for (const d of ['state', 'data', 'claude', 'scratch', 'shim']) fs.mkdirSync(path.join(tmp, d));
  const shim = path.join(tmp, 'shim', 'claude');
  fs.writeFileSync(shim, '#!/bin/sh\nexit 0\n', { mode: 0o755 });
  panes.dialogUp = session('dlgup', 'up', 'also run the linter');
  panes.dialogClear = session('dlgclr', 'clear', 'and update the docs');
  panes.recall = session('recall', '', 'then tag the release');
  await wait(1100); // a state stamp must be after the sessions' creation second
  for (const p of Object.values(panes)) {
    fs.writeFileSync(path.join(tmp, 'state', p.name), JSON.stringify({
      state: 'running', sessionId: DSID, transcript: p.transcript, cwd: tmp, ts: Date.now(),
    }));
  }
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  PORT = await freePortInBlock(29660, PORT);
  base = `http://127.0.0.1:${PORT}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      PATH: `${path.join(tmp, 'shim')}:${process.env.PATH}`,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
      HUGINN_APPD_QUEUE_EDIT_WAIT_MS: '8000',
      HUGINN_CLAUDE_BIN: shim,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);
});

after(async () => {
  if (daemon && daemon.exitCode === null && daemon.signalCode === null) {
    const gone = new Promise((r) => { daemon.once('exit', r); });
    daemon.kill('SIGTERM');
    await Promise.race([gone, wait(5_000)]);
  }
  try { tmux(['kill-server']); } catch { /* none left */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** Delete the listed stale message through the route. */
async function deleteStale(p) {
  const scr = await api(`/v1/sessions/${p.name}/screen`);
  assert.equal(scr.status, 200);
  assert.deepEqual(scr.body.ccQueue.items.map((i) => [i.text, i.editable]), [[p.stale, true]], 'listed, and offered for editing');
  const res = await api(`/v1/sessions/${p.name}/queued/${scr.body.ccQueue.items[0].id}/delete`, { method: 'POST', body: '{}' });
  assert.equal(res.status, 200);
  return res.body;
}
/** Every byte that reached the pane before a marker typed now: the marker landing proves nothing else is on its way. */
async function bytesBeforeMarker(p) {
  tmux(['send-keys', '-t', `=${p.name}:`, '-l', 'Z']);
  await until(() => readOr(p.keys).includes('Z'), 10_000, 'the marker to reach the pane');
  const keys = readOr(p.keys);
  return keys.slice(0, keys.indexOf('Z'));
}
const UP = [`${ESC}[A`, `${ESC}OA`];

test('daemon: a dialog opens right after Up: only Up reached the pane, unknown, still listed', async () => {
  const p = panes.dialogUp;
  const body = await deleteStale(p);
  assert.deepEqual([body.ok, body.result], [false, 'unknown'], JSON.stringify(body));
  assert.match(body.error, /dialog/);
  assert.deepEqual(body.ccQueue.items.map((i) => i.text), [p.stale], 'still listed');
  const got = await bytesBeforeMarker(p);
  assert.ok(UP.includes(got), `one Up and nothing else; got ${JSON.stringify(got)}`);
});

test('daemon: a dialog opens at the first clear key: nothing more reached the pane, unknown, still listed', async () => {
  const p = panes.dialogClear;
  const body = await deleteStale(p);
  assert.deepEqual([body.ok, body.result], [false, 'unknown'], JSON.stringify(body));
  assert.match(body.error, /dialog/);
  assert.deepEqual(body.ccQueue.items.map((i) => i.text), [p.stale], 'still listed');
  const got = await bytesBeforeMarker(p);
  assert.ok(UP.map((u) => u + C_U).includes(got), `one Up and one C-u, nothing else; got ${JSON.stringify(got)}`);
});

test('daemon, popped path (fixtures/fake-cc-queue.js): each clear key on a real look, the others typed back, keys counted', async () => {
  const name = `qr-pop-${process.pid}`;
  const transcript = path.join(tmp, 'pop.jsonl');
  const submitted = path.join(tmp, 'pop.submitted');
  const keys = path.join(tmp, 'pop.keys');
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', message: { content: 'start working' } })}\n`);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_CCQ_TRANSCRIPT=${q(transcript)} HG_CCQ_LOG=${q(submitted)} HG_CCQ_KEYS=${q(keys)} `
    + `HG_CCQ_QUEUED=${q(JSON.stringify([MSG, LINTER, DOCS]))} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'fake-cc-queue.js'))}`]);
  untilDrawn(TMUX_SOCK, name, /Press up to edit queued messages/);
  await wait(1100); // a state stamp must be after the session's creation second
  fs.writeFileSync(path.join(tmp, 'state', name), JSON.stringify({
    state: 'running', sessionId: '00000000-0000-4000-8000-000000000002', transcript, cwd: tmp, ts: Date.now(),
  }));
  const scr = await api(`/v1/sessions/${name}/screen`);
  assert.deepEqual(scr.body.ccQueue.items.map((i) => i.text), [MSG, LINTER, DOCS]);
  const target = scr.body.ccQueue.items[1];
  const res = await api(`/v1/sessions/${name}/queued/${target.id}/delete`, { method: 'POST', body: '{}' });
  assert.deepEqual([res.status, res.body.ok, res.body.result], [200, true, 'deleted'], JSON.stringify(res.body));
  assert.deepEqual(res.body.ccQueue.items.map((i) => i.text), [MSG, DOCS]);
  const sent = readOr(submitted).split('\n').filter(Boolean).map((l) => JSON.parse(l));
  assert.deepEqual(sent, [MSG, DOCS], 'the others typed back, one message each, in order');
  const got = await bytesBeforeMarker({ name, keys });
  const up = UP.find((u) => got.startsWith(u));
  assert.ok(up, `Up first; got ${JSON.stringify(got.slice(0, 20))}`);
  const clear = /^[\x15\x7f\x08]*/.exec(got.slice(up.length))[0].replace(/\x08/g, DEL);
  assert.equal(clear, `${C_U}${DEL}${C_U}${DEL}${C_U}`, 'three lines: C-u BSpace C-u BSpace C-u, nothing more');
});

test('daemon: Up recalls history: one C-u clears it, gone, the stale message no longer listed', async () => {
  const p = panes.recall;
  const body = await deleteStale(p);
  assert.deepEqual([body.ok, body.result, body.error], [false, 'gone', GONE], JSON.stringify(body));
  assert.deepEqual(body.ccQueue.items, []);
  const got = await bytesBeforeMarker(p);
  assert.ok(UP.map((u) => u + C_U).includes(got), `one Up and one C-u, nothing else; got ${JSON.stringify(got)}`);
});
