'use strict';
// lib/queueedit.js + lib/ccqueue.js: an edit that finds Claude Code's queue
// empty says so, and leaves no stale item behind; one that proves nothing says
// that instead.
//
// When Up pulls nothing back, there are two very different reasons. Up recalled
// the prompt history, which it does only when nothing typed is queued: the
// message the person picked is gone. Or Up never reached the prompt: a dialog
// took it, or the UI has not drawn it yet, and Claude Code may still hold the
// message. Only the pane tells them apart: the prompt, bare before Up, now holds
// a recalled line, no pop has arrived, and the prompt is then cleared (each
// clear key on a fresh look, queueedit-clear-reads.test.js). Only then is the answer `gone` and the
// session's queue tracker told (QueueTracker.emptied): the typed messages it
// listed from before the edit's mark are gone, what was enqueued after it
// stays, and so do the system items. Anything less is `unknown`, and the queue
// is left as it was.
//
// Claude Code here is a fake whose queue records go to a REAL transcript file,
// shaped by ccqueue-tail.js and read by a REAL QueueTracker, with the job's io
// wired the way huginn-appd.js editCcQueueFor wires it. The stale item is a
// message Claude Code took with no record the replay could pair (a stand-in for
// any such record; the real one, a peer message's hop-chain, is in
// ccqueue-hop-chain.test.js).

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');
const qe = require('../lib/queueedit');
const kit = require('./ccqueue-tail');

const SID = '00000000-0000-4000-8000-0000000000c9';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const NAME = 'work';
const RULE = '─'.repeat(60);
const HISTORY = 'a prompt from an hour ago';
const MSG = 'deploy the release';
const FAST = { popWaitMs: 200, popQuietMs: 20, pollMs: 2, paintWaitMs: 50, keyBeatMs: 0, confirmMs: 0, enqueueWaitMs: 50 };
const GONE = 'This message isn\'t queued any more';

const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
function scratchFile() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'queueedit-gone-'));
  dirs.push(d);
  return path.join(d, 'cc.jsonl');
}
const st = (file) => ({ transcript: file, sessionId: SID, state: 'running', stateSinceMs: T0 });

/** Claude Code mid-turn: an input box, its queue and prompt history; queue records appended to `file`. */
class FakeCC {
  constructor(file) {
    this.file = file;
    this.t = kit.tail({ sid: SID, t0: T0 });
    this.written = 0;
    this.queue = [];
    this.input = [''];
    this.keyLog = [];     // every key and every typed message, in order
    this.typed = [];
    this.hooks = {};      // beforeKey(k, cc), afterKey(k, cc)
    this.modal = false;   // a dialog is up: it takes the keys
    this.stalled = false; // the UI holds the keys and draws nothing
    this.held = [];
    this.holdPops = false; // Up draws what it pops at once; its popAll records wait for release()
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
  /** The turn takes `text` with no record the replay can pair: the tracker still lists it. */
  takeUnseen(text) { this.queue.splice(this.queue.indexOf(text), 1); }
  /** The turn ends and Claude Code takes `text` as its next prompt: one dequeue record. */
  dequeue(text) { this.queue.splice(this.queue.indexOf(text), 1); this.t.dequeue(); this.flush(); }
  bare() { return this.input.length === 1 && this.input[0] === ''; }
  lines() {
    if (this.modal) {
      return ['Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. Yes, and do not ask again', '  3. No', '',
        'Enter to select · Esc to cancel'];
    }
    const box = this.queue.length && this.bare() ? ['Press up to edit queued messages'] : this.input;
    return ['● working on it', '', RULE, ...box.map((l, i) => (i ? `  ${l}` : `❯ ${l}`)), RULE,
      '  [x] Fable 5.2 · ctx 5%', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
  }
  key(k) {
    this.keyLog.push(k);
    if (this.hooks.beforeKey) this.hooks.beforeKey(k, this);
    if (this.modal) return;                              // the dialog takes it: nothing pops
    if (this.stalled) { this.held.push(k); return; }     // held, nothing drawn
    this.apply(k);
    if (this.hooks.afterKey) this.hooks.afterKey(k, this);
  }
  /** The UI catches up: the keys it held land now. */
  resume() { this.stalled = false; const ks = this.held; this.held = []; for (const k of ks) this.apply(k); }
  /** The popAll records of what Up already drew land now. */
  release() { for (const t of this.heldPops) this.t.popAll(t); this.heldPops = []; this.flush(); }
  /** Claude Code starts a new transcript; what it holds stays queued, and its records go there now. */
  rotate() { this.file = scratchFile(); this.t = kit.tail({ sid: SID, t0: T0 }); this.written = 0; this.t.prompt('go on'); this.flush(); }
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
        this.input = this.history.split('\n');   // nothing typed queued: Up recalls the history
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
  sendText(text) {
    this.keyLog.push(`TYPE:${text}`);
    this.typed.push(text);
    this.input = [''];
    this.enqueue(text);
    return { ok: true, submitted: true };
  }
}

/** The job's io over the fake and a real tracker, as huginn-appd.js editCcQueueFor wires it. */
function ioFor(cc, tr, { same = async () => true, onCapture = null } = {}) {
  const file = cc.file;   // as huginn-appd.js: the transcript is the one the edit started on
  let upSent = false;
  let looks = 0;   // captures since Up
  return {
    sameSession: same,
    queue: () => {
      const w = tr.poll(NAME, st(file));
      if (!w) return null;
      return { certain: w.certain, items: (tr.items(NAME) || []).map((i) => ({ id: i.id, system: !!i.system, text: i.text })) };
    },
    departed: (id) => tr.departed(NAME, id),
    capture: async () => { if (upSent && onCapture) onCapture(++looks, cc); return cc.lines(); },
    keys: async (...ks) => { for (const k of ks) { if (k === 'Up') upSent = true; cc.key(k); } return true; },
    mark: () => fs.statSync(file).size,
    opsSince: (mark) => {
      const size = fs.statSync(file).size;
      return size <= mark ? [] : cq.scanQueueOps(fs, file, mark, size).records;
    },
    // Refused, as huginn-appd.js refuses it, once the session writes another transcript.
    emptied: (mark) => cc.file === file && tr.emptied(NAME, mark),
    sendText: async (t) => cc.sendText(t),
    sleep: (ms) => new Promise((r) => { setTimeout(r, ms); }),
    log: () => { },
  };
}

/** A session whose tracker lists `text` (certain, editable); `unseen`: Claude Code no longer holds it. */
function listedSession(text = 'also run the linter', { unseen = true } = {}) {
  const cc = new FakeCC(scratchFile());
  const tr = new cq.QueueTracker();
  cc.enqueue(text);
  const listed = ioFor(cc, tr).queue();
  assert.equal(listed.certain, true);
  const target = listed.items.find((i) => i.text === text);
  assert.ok(target, 'the message is listed');
  if (unseen) cc.takeUnseen(text);
  return { cc, tr, target };
}
const staleSession = (text) => listedSession(text);
const textsListed = (cc, tr) => tr.poll(NAME, st(cc.file)).items.map((i) => i.text);

// ---- Up recalled history, the prompt was cleared: gone ----------------------------------

test('Up finds the queue empty: gone, the error says so, nothing typed, the recalled line cleared, no stale item in the answer\'s queue', async () => {
  const { cc, tr, target } = staleSession();
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE });
  assert.deepEqual(cc.typed, [], 'nothing typed');
  assert.deepEqual(cc.keyLog, ['Up', 'C-u'], 'Up, then the clear as before: no other key');
  assert.ok(cc.bare(), 'the recalled history line is cleared out of the prompt');
  const w = tr.poll(NAME, st(cc.file));   // what the route sends back as ccQueue
  assert.deepEqual(w.items, [], 'the stale message is not offered any more');
  assert.deepEqual([w.count, w.certain], [0, true]);
});

test('an edit of a message: the same answer, and the new text is never typed', async () => {
  const { cc, tr, target } = staleSession();
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'edit', newText: 'never typed' }, FAST);
  assert.deepEqual([out.ok, out.result, out.error], [false, 'gone', GONE]);
  assert.ok(!cc.keyLog.some((k) => k.startsWith('TYPE:')), 'nothing typed');
  assert.deepEqual(tr.poll(NAME, st(cc.file)).items, []);
});

test('a message enqueued after the mark survives: listed, certain and editable', async () => {
  const { cc, tr, target } = staleSession();
  cc.hooks.afterKey = (k, c) => {
    if (k === 'Up' && !c.queue.length) { c.enqueue('and update the docs'); c.enqueue(kit.note('late')); }
  };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE });
  const w = tr.poll(NAME, st(cc.file));
  assert.deepEqual(w.items.map((i) => i.text), ['and update the docs'], 'only the message queued after the mark');
  assert.equal(w.certain, true);
  assert.ok(w.items[0].editable);
  assert.deepEqual(tr.items(NAME).map((i) => i.text), ['and update the docs', kit.note('late')], 'its system item stays too');
  assert.deepEqual(cc.typed, []);
});

test('a peer message queued before the mark stays (Up proves only that nothing typed was queued); the typed one leaves', async () => {
  const peer = '<cross-session-message from="uds:/tmp/cc-socks/1.sock" hop-chain="3f9a0c1d2e4b5a69" from-name="peer" '
    + 'from-mode="auto">\nthe build is green\n</cross-session-message>';
  const cc = new FakeCC(scratchFile());
  const tr = new cq.QueueTracker();
  cc.enqueue(peer);                         // still queued: Up never pulls a peer's message back
  cc.enqueue('also run the linter');
  const target = ioFor(cc, tr).queue().items.find((i) => i.text === 'also run the linter');
  cc.takeUnseen('also run the linter');
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE });
  assert.deepEqual(tr.items(NAME).map((i) => i.text), [peer], 'the typed message left, the peer message stays');
  const w0 = tr.poll(NAME, st(cc.file));
  assert.deepEqual([w0.count, w0.certain], [0, true], 'a system item alone never makes the queue uncertain');
  // The turn ends: Claude Code takes the peer's message first; a message queued since stays listed.
  cc.enqueue('and then the tests');
  cc.dequeue(peer);
  const w = tr.poll(NAME, st(cc.file));
  assert.deepEqual(w.items.map((i) => i.text), ['and then the tests'], 'not shown as delivered a turn early');
  assert.equal(w.certain, true);
  assert.deepEqual(cc.typed, []);
});

// ---- no evidence, no `gone`: unknown, and the queue left as it was ---------------------------

test('the recalled line would not clear: unknown, saying so, and the queue is left as it was', async () => {
  const { cc, tr, target } = staleSession();
  cc.hooks.afterKey = (k, c) => { if (k === 'C-u') c.input = [HISTORY]; };   // the line comes back
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.ok, out.result], [false, 'unknown']);
  assert.match(out.error, /could not be cleared/);
  assert.deepEqual(cc.typed, []);
  assert.ok(cc.keyLog.every((k) => ['Up', 'C-u', 'BSpace'].includes(k)), 'only Up and the clear\'s own keys');
  assert.equal(cc.keyLog.filter((k) => k === 'Up').length, 1);
  assert.deepEqual(textsListed(cc, tr), [target.text], 'still listed: nothing was proven');
});

test('a dialog opens between the bare check and Up: Up goes to it, nothing pops; unknown, the message still listed', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up') c.modal = true; };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(cc.queue, [MSG], 'Claude Code still holds it');
  assert.deepEqual([out.ok, out.result], [false, 'unknown']);
  assert.match(out.error, /dialog/);
  assert.deepEqual(textsListed(cc, tr), [MSG], 'still listed');
  assert.equal(tr.poll(NAME, st(cc.file)).certain, true);
  assert.deepEqual(cc.typed, []);
});

test('the UI holds Up past the pop wait and draws nothing: unknown, and the late pop is replayed as usual', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up') c.stalled = true; };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.ok, out.result], [false, 'unknown']);
  assert.match(out.error, /showed nothing/);
  assert.deepEqual(textsListed(cc, tr), [MSG], 'not dropped on a guess');
  cc.resume();   // the held Up lands now and pops the message
  const w = tr.poll(NAME, st(cc.file));
  assert.deepEqual([w.items, w.certain], [[], true], 'the popAll record takes it, as any pop does');
});

test('the session changes during the clear: unknown, and the queue is left as it was', async () => {
  const { cc, tr, target } = staleSession();
  let n = 0;
  const same = async () => (++n <= 1);   // the check before Up passes; the clear finds another session
  const out = await qe.editCcQueue(ioFor(cc, tr, { same }), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.ok, out.result], [false, 'unknown']);
  assert.match(out.error, /session changed/);
  assert.deepEqual(textsListed(cc, tr), [target.text]);
  assert.deepEqual(cc.typed, []);
});

// ---- late pops: never gone, and what the clear removed comes back as unsent ---------------

const LATE = /came back into the prompt.*cleared with it.*send again/;

// A line in the prompt that equals a message queued before Up decides nothing by itself: a pop
// whose record is late draws it, and so does Up recalling the newest history entry when that is
// the very message a stale list still shows. Its popAll record decides, waited for (a read, no
// key) until popWaitMs + LATE_POP_EXTRA_MS after Up, BEFORE anything is cleared: a record that
// lands in time makes it a pop, and the edit goes on as any popped edit does (nothing lost). A
// record later than that, or for a line not on the list, finds the line cleared: what the clear
// removed is handed back as `unsent`, never the target of a delete; an edit's target in its
// original words, since the edit did not happen.

test('(a) the newest history entry is the stale message itself, and no pop ever comes: gone, nothing unsent', async () => {
  const { cc, tr, target } = staleSession();
  cc.history = target.text;   // the person's last send: Up recalls exactly the listed text
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE });
  assert.deepEqual(cc.keyLog, ['Up', 'C-u'], 'Up, then the clear as before: no other key');
  assert.deepEqual(tr.poll(NAME, st(cc.file)).items, []);
});

/** MSG queued; a message typed meanwhile (not on the list read before Up) queued behind it; Up draws
 *  both at once and their popAll records land 400 ms later: after the pop wait, within the bound. */
function poppedLate() {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.hooks.beforeKey = (k, c) => {
    if (k !== 'Up' || c.holdPops) return;
    c.enqueue('typed meanwhile');
    c.holdPops = true;
    setTimeout(() => c.release(), 400);
  };
  return { cc, tr, target };
}

test('(b, d) a delete: the records land within the bound, before any clear key, so it was a pop: the other message typed back', async () => {
  const { cc, tr, target } = poppedLate();
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: true, result: 'deleted' }, JSON.stringify(out));
  assert.deepEqual(cc.keyLog, ['Up', 'C-u', 'BSpace', 'C-u', 'TYPE:typed meanwhile']);
  assert.deepEqual(textsListed(cc, tr), ['typed meanwhile']);
});

test('(b) an edit: the same, and the new words take the target\'s place', async () => {
  const { cc, tr, target } = poppedLate();
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'edit', newText: 'reworded' }, FAST);
  assert.deepEqual(out, { ok: true, result: 'edited' }, JSON.stringify(out));
  assert.deepEqual(cc.typed, ['reworded', 'typed meanwhile']);
  assert.deepEqual(textsListed(cc, tr), ['reworded', 'typed meanwhile']);
});

test('(c) the residual: a record that comes only after the bound is taken for a recall: gone, and it then leaves the queue uncertain', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.holdPops = true;   // Up draws MSG; its record waits past the edit
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: false, result: 'gone', error: GONE });
  cc.release();
  const w = tr.poll(NAME, st(cc.file));
  assert.deepEqual([w.count, w.certain], [0, false], 'a pop naming a message the tracker let go of: not trusted');
});

test('(d) the pops land after the pop wait, before the look at the prompt: a normal delete, the other message typed back', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.enqueue('and run the linter');
  cc.holdPops = true;
  const out = await qe.editCcQueue(ioFor(cc, tr, { onCapture: (n, c) => { if (n === 1) c.release(); } }),
    { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: true, result: 'deleted' }, JSON.stringify(out));
  assert.deepEqual(cc.keyLog, ['Up', 'C-u', 'BSpace', 'C-u', 'TYPE:and run the linter']);
  assert.deepEqual(textsListed(cc, tr), ['and run the linter']);
});

test('(d) the record lands during the clear and only the target was popped: unknown, nothing unsent, and it says so', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.holdPops = true;
  cc.hooks.afterKey = (k, c) => { if (k === 'C-u') c.release(); };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.result, out.unsent], ['unknown', undefined], JSON.stringify(out));
  assert.match(out.error, /was cleared with it: it is no longer queued/);
  assert.deepEqual(cc.typed, []);
});

test('the session starts a new transcript just before Up: the tracker cannot confirm the queue, so unknown, never gone', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.enqueue('and run the linter');
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up' && !c.rotated) { c.rotated = true; c.rotate(); } };   // the pops go to the new file
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', ['and run the linter']], JSON.stringify(out));
  assert.match(out.error, /could not be confirmed/);
  assert.deepEqual(cc.typed, []);
});

test('a late pop lands during the clear of a line not on the list: the clear stops at the record, what it erased is still offered', async () => {
  const three = 'step one of the plan\nstep two of the plan\nstep three of the plan';
  const { cc, tr, target } = staleSession();
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up' && !c.holdPops) { c.enqueue(three); c.holdPops = true; } };
  cc.hooks.afterKey = (k, c) => { if (k === 'C-u') c.release(); };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.result, out.unsent], ['unknown', [three]], JSON.stringify(out));
  assert.match(out.error, /part may still be in the prompt/);
  assert.deepEqual(cc.keyLog, ['Up', 'C-u'], 'not one key after the record landed');
  assert.deepEqual(cc.input, ['step one of the plan', 'step two of the plan', ''], 'the rest is still there');
  assert.deepEqual(cc.typed, []);
});

test('a message too tall to read after Up, its records late: nothing pressed, nothing erased, unknown', async () => {
  const tall = Array.from({ length: 60 }, (_, k) => `step ${k} of the plan`).join('\n');
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.enqueue(tall);
  cc.holdPops = true;
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.ok, out.result, out.unsent], [false, 'unknown', undefined], JSON.stringify(out));
  assert.match(out.error, /could not be seen/);
  assert.deepEqual(cc.keyLog, ['Up'], 'no key into a prompt that does not read');
  assert.equal(cc.input.length, 61, 'everything Up pulled back is still in the prompt');
  assert.deepEqual(cc.typed, []);
});

test('with the production pop wait, a record 3.5 s after Up is inside the bound (popWaitMs + LATE_POP_EXTRA_MS): a normal delete', async () => {
  const { cc, tr, target } = listedSession(MSG, { unseen: false });
  cc.enqueue('and run the linter');
  cc.holdPops = true;
  cc.hooks.afterKey = (k, c) => { if (k === 'Up') setTimeout(() => c.release(), 3500); };
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' },
    { ...FAST, popWaitMs: qe.DEFAULTS.popWaitMs });
  assert.deepEqual(out, { ok: true, result: 'deleted' }, JSON.stringify(out));
  assert.deepEqual(cc.typed, ['and run the linter']);
});

test('a record that lands just after the clear, within popQuietMs, still stops gone', async () => {
  const { cc, tr, target } = staleSession();
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up' && !c.holdPops) { c.enqueue('typed meanwhile'); c.holdPops = true; } };
  const late = (n, c) => { if (n === 3) setTimeout(() => c.release(), 5); };   // after the clear's last look
  const out = await qe.editCcQueue(ioFor(cc, tr, { onCapture: late }), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.result, out.unsent], ['unknown', ['typed meanwhile']], JSON.stringify(out));
  assert.deepEqual(textsListed(cc, tr), [target.text], 'the tracker is left alone');
});

test('a 60-line recalled prompt that will not clear: unknown, and it says an earlier prompt may still be in the prompt', async () => {
  const { cc, tr, target } = staleSession();
  cc.history = Array.from({ length: 60 }, (_, k) => `line ${k}`).join('\n');
  const out = await qe.editCcQueue(ioFor(cc, tr), { targetId: target.id, action: 'delete' }, FAST);
  assert.deepEqual([out.ok, out.result], [false, 'unknown']);
  assert.match(out.error, /earlier prompt may still be in it/);
  assert.deepEqual(textsListed(cc, tr), [target.text], 'the tracker is left alone');
  assert.deepEqual(cc.typed, []);
});

// ---- the tracker ---------------------------------------------------------------------

test('QueueTracker.emptied: a typed message enqueued before the mark is gone; system items and what came at or after it stay', () => {
  const file = scratchFile();
  const t = kit.tail({ sid: SID, t0: T0 }).prompt('go').enqueue('one').enqueue(kit.note(1)).enqueue('two');
  kit.write(file, t);
  const tr = new cq.QueueTracker();
  assert.equal(tr.poll(NAME, st(file)).count, 2);
  const mark = fs.statSync(file).size;
  t.enqueue('three').enqueue(kit.note(2));
  kit.write(file, t);   // not read yet: emptied reads on first
  assert.equal(tr.emptied(NAME, mark), true);
  assert.deepEqual(tr.items(NAME).map((i) => i.text), [kit.note(1), 'three', kit.note(2)]);
  const w = tr.poll(NAME, st(file));
  assert.deepEqual(w.items.map((i) => i.text), ['three']);
  assert.equal(w.certain, true);
  t.dequeue();
  kit.write(file, t);
  assert.deepEqual(tr.poll(NAME, st(file)).items, [], 'later records replay over it as usual');
});

test('QueueTracker.emptied changes nothing without a replay for the name or a mark of this run', () => {
  const file = scratchFile();
  const t = kit.tail({ sid: SID, t0: T0 }).prompt('go').enqueue('one');
  kit.write(file, t);
  const tr = new cq.QueueTracker();
  tr.poll(NAME, st(file));
  const size = fs.statSync(file).size;
  for (const mark of [null, -1, 1.5, size + 1]) assert.equal(tr.emptied(NAME, mark), false, `mark ${mark}`);
  assert.equal(tr.emptied('nobody', size), false);
  assert.deepEqual(tr.items(NAME).map((i) => i.text), ['one'], 'still listed');
});
