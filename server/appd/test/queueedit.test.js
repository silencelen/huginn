'use strict';
// lib/queueedit.js — deleting or rewording ONE message a person queued, in the
// three places a message can be waiting:
//
//   1. Claude Code's own input queue, through the pane: Up pulls every typed
//      message back into the prompt (one `popAll` record each), the prompt is
//      cleared WITHOUT Escape (C-u, BSpace, C-u, ...), and the survivors are
//      typed back one message at a time, in order, with the edit in its place.
//   2. appd's own send queue (an entry held behind a dialog, a question or a
//      draft): removed or replaced in place, nothing typed.
//
// The pane script is driven against a FAKE Claude Code: a model of the input
// box, the queue and the transcript records 2.1.322 writes (fixture
// cc-2.1.322-queue-operations.jsonl): Up pops the typed messages and writes one
// popAll each; a message typed mid-turn is queued with an enqueue record; with
// nothing typed queued, Up recalls the prompt history and writes nothing.

const { test } = require('node:test');
const assert = require('node:assert');
const cq = require('../lib/ccqueue');
const qe = require('../lib/queueedit');

const SID = '00000000-0000-4000-8000-000000000002';
const RULE = '─'.repeat(60);
const NOTE = '<task-notification>\n<task-id>t1</task-id>\n<status>completed</status>\n</task-notification>';
// No waiting in tests: the fake answers at once, and the bounds are small.
const FAST = { popWaitMs: 200, popQuietMs: 20, pollMs: 1, paintWaitMs: 50, keyBeatMs: 0, confirmMs: 0, enqueueWaitMs: 50 };

class FakeCC {
  constructor({ queued = [], running = true, history = ['an earlier prompt'], input = '' } = {}) {
    this.records = [];
    this.tick = 0;
    this.queue = [];
    this.running = running;
    this.history = history.slice();
    this.input = input.split('\n');
    this.modal = false;
    this.born = 1;          // the session the job was queued for
    this.liveBorn = 1;      // the session that holds the name now
    this.keyLog = [];       // every key and every typed message, in order
    this.typed = [];        // messages typed (submitted)
    this.hooks = {};        // beforeKey(k), afterKey(k)
    this.pastedIntoText = 0;
    for (const t of queued) this.enqueue(t);
  }
  stamp() { return new Date(Date.UTC(2026, 10, 28, 3, 0, 0, ++this.tick)).toISOString(); }
  rec(operation, content, at = this.stamp()) {
    this.records.push({ type: 'queue-operation', operation, timestamp: at, sessionId: SID,
      ...(content === undefined ? {} : { content }) });
  }
  enqueue(text) { this.queue.push(text); this.rec('enqueue', text); }
  /** The turn takes `text` mid-turn (absorbed). */
  absorb(text) {
    const at = this.queue.indexOf(text);
    this.queue.splice(at, 1);
    this.records.push({ type: 'queue-operation', operation: 'remove', timestamp: this.stamp(), sessionId: SID,
      content: text, reason: 'absorbed_mid_turn' });
  }
  /** The turn ends and Claude Code takes everything queued, one dequeue each. */
  drain() { while (this.queue.length) { this.queue.shift(); this.rec('dequeue'); } }
  bare() { return this.input.length === 1 && this.input[0] === ''; }
  lines() {
    if (this.modal) {
      return ['Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. Yes, and do not ask again', '  3. No', '',
        'Enter to select · Esc to cancel'];
    }
    const queued = this.queue.length && this.bare() ? ['Press up to edit queued messages'] : this.input;
    return ['● working on it', '', RULE, ...queued.map((l, i) => (i ? `  ${l}` : `❯ ${l}`)), RULE,
      '  [x] Fable 5.2 · ctx 5%', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
  }
  key(k) {
    if (this.hooks.beforeKey) this.hooks.beforeKey(k, this);
    this.keyLog.push(k);
    if (k === 'Escape') throw new Error('Escape pressed: that interrupts the running turn');
    if (k === 'Up') {
      const typed = this.queue.filter((t) => !cq.isSystemText(t));
      if (typed.length) {
        this.queue = this.queue.filter((t) => cq.isSystemText(t));
        const at = this.stamp();
        for (const t of typed) this.rec('popAll', t, at);
        const lines = typed.join('\n').split('\n');
        if (this.bare()) this.input = lines;
        else this.input = [...this.input, ...lines];
      } else if (this.history.length && this.bare()) {
        this.input = this.history[this.history.length - 1].split('\n');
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
    if (this.hooks.afterKey) this.hooks.afterKey(k, this);
  }
  sendText(text) {
    this.keyLog.push(`TYPE:${text}`);
    if (!this.bare()) this.pastedIntoText++;
    if (/^!/.test(text) && this.bare()) throw new Error('a leading ! would have put the box in shell mode');
    this.typed.push(text);
    this.input = [''];
    if (this.running) this.enqueue(text);
    else this.history.push(text);
    return { ok: true, submitted: true };
  }
}

/** The job's I/O, over the fake (the appd side wires the same names to tmux). */
function ioFor(cc, extra = {}) {
  const aliases = new Map();
  const io = {
    aliases,
    sameSession: async () => cc.liveBorn === cc.born,
    queue: () => {
      const s = cc.records.reduce((st, r) => cq.apply(st, r), cq.empty());
      return { certain: s.certain, items: s.items.map((i) => ({ id: i.id, text: i.text, system: i.system })) };
    },
    departed: (id) => {
      let s = cq.empty();
      for (const r of cc.records) {
        const before = s.items;
        s = cq.apply(s, r);
        const gone = before.find((i) => i.id === id && !s.items.some((j) => j.id === id));
        if (gone) return r.operation === 'popAll' ? 'popped' : 'delivered';
      }
      return null;
    },
    alias: (id) => (aliases.has(id) ? aliases.get(id) : null),
    remember: (pairs) => { for (const [k, v] of pairs) aliases.set(k, v); },
    capture: async () => cc.lines(),
    keys: async (...ks) => { for (const k of ks) cc.key(k); return true; },
    mark: () => cc.records.length,
    opsSince: (mark) => cc.records.slice(mark),
    sendText: async (t) => cc.sendText(t),
    sleep: async () => { },
    log: () => { },
    ...extra,
  };
  return io;
}
const idOf = (cc, text, nth = 0) => ioFor(cc).queue().items.filter((i) => i.text === text)[nth].id;
const queuedTexts = (cc) => ioFor(cc).queue().items.map((i) => i.text);

// ---- the happy paths ------------------------------------------------------------

test('delete: Up, clear without Escape, the others typed back one message each, in order', async () => {
  const cc = new FakeCC({ queued: ['one', 'two', 'three'] });
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'two'), action: 'delete' }, FAST);
  assert.deepEqual(out, { ok: true, result: 'deleted' });
  assert.deepEqual(cc.typed, ['one', 'three']);
  assert.deepEqual(queuedTexts(cc), ['one', 'three']);
  assert.ok(!cc.keyLog.includes('Escape'));
  assert.equal(cc.pastedIntoText, 0, 'never typed into a box holding text');
  assert.equal(cc.keyLog[0], 'Up');
});

test('edit: the new text takes the target\'s place; system items stay queued, untouched', async () => {
  const cc = new FakeCC({ queued: ['one', NOTE, 'two', 'three'] });
  const io = ioFor(cc);
  const out = await qe.editCcQueue(io, { targetId: idOf(cc, 'two'), action: 'edit', newText: 'two, reworded' }, FAST);
  assert.deepEqual(out, { ok: true, result: 'edited' });
  assert.deepEqual(cc.typed, ['one', 'two, reworded', 'three']);
  assert.deepEqual(queuedTexts(cc), [NOTE, 'one', 'two, reworded', 'three']);
  assert.ok(!cc.typed.some((t) => t.includes('task-notification')), 'a system item is never retyped');
});

test('edit with empty text is a delete', async () => {
  const cc = new FakeCC({ queued: ['one', 'two'] });
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'one'), action: 'edit', newText: '   ' }, FAST);
  assert.deepEqual(out, { ok: true, result: 'deleted' });
  assert.deepEqual(cc.typed, ['two']);
});

// ---- the attack list ------------------------------------------------------------

test('target absorbed between the check and Up: popped list lacks it, the rest retyped unchanged, already_delivered', async () => {
  const cc = new FakeCC({ queued: ['one', 'two', 'three'] });
  const target = idOf(cc, 'two');
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up' && c.queue.includes('two')) c.absorb('two'); };
  const out = await qe.editCcQueue(ioFor(cc), { targetId: target, action: 'edit', newText: 'never typed' }, FAST);
  assert.equal(out.ok, false);
  assert.equal(out.result, 'already_delivered');
  assert.deepEqual(cc.typed, ['one', 'three'], 'everything popped goes back, as it was');
  assert.ok(!cc.typed.includes('never typed'));
});

test('the queue empties before Up: Up recalls history, the prompt is cleared, nothing typed, unknown', async () => {
  const cc = new FakeCC({ queued: ['one'], history: ['a prompt from an hour ago'] });
  const target = idOf(cc, 'one');
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up' && c.queue.length) c.drain(); };
  const out = await qe.editCcQueue(ioFor(cc), { targetId: target, action: 'delete' }, FAST);
  assert.equal(out.ok, false);
  assert.equal(out.result, 'unknown');
  assert.deepEqual(cc.typed, []);
  assert.ok(cc.bare(), 'the recalled history line is cleared out of the prompt');
});

test('a draft in the prompt when the job starts: busy, no key pressed, the draft left alone', async () => {
  const cc = new FakeCC({ queued: ['one'], input: 'my half-written thought' });
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'one'), action: 'delete' }, FAST);
  assert.equal(out.ok, false);
  assert.equal(out.result, 'busy');
  assert.deepEqual(cc.keyLog, []);
  assert.deepEqual(cc.input, ['my half-written thought']);
});

test('a dialog on screen when the job starts: busy, nothing pressed or typed', async () => {
  const cc = new FakeCC({ queued: ['one'] });
  cc.modal = true;
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'one'), action: 'delete' }, FAST);
  assert.equal(out.result, 'busy');
  assert.deepEqual(cc.keyLog, []);
});

test('two edits one after the other: the second plans on the state the first left (ids follow the retype)', async () => {
  const cc = new FakeCC({ queued: ['one', 'two', 'three'] });
  const io = ioFor(cc);
  const idOne = idOf(cc, 'one');
  const idThree = idOf(cc, 'three');
  // Both asked for before either ran: the second id is from the first's "before".
  const a = await qe.editCcQueue(io, { targetId: idOne, action: 'delete' }, FAST);
  const b = await qe.editCcQueue(io, { targetId: idThree, action: 'edit', newText: 'THREE' }, FAST);
  assert.deepEqual([a.result, b.result], ['deleted', 'edited']);
  assert.deepEqual(queuedTexts(cc), ['two', 'THREE']);
  assert.deepEqual(cc.typed, ['two', 'three', 'two', 'THREE']);
});

test('the same text queued twice, delete one: exactly one is typed back', async () => {
  const cc = new FakeCC({ queued: ['same words', 'same words'] });
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'same words', 1), action: 'delete' }, FAST);
  assert.equal(out.result, 'deleted');
  assert.deepEqual(cc.typed, ['same words']);
  assert.deepEqual(queuedTexts(cc), ['same words']);
});

test('multi-line and 3 KB messages are typed back intact, each as ONE message', async () => {
  const multi = 'first line\nsecond line\n\nfourth after a blank';
  const big = `${'x'.repeat(1500)}\n${'y'.repeat(1500)}`;
  const cc = new FakeCC({ queued: [multi, 'drop me', big] });
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'drop me'), action: 'delete' }, FAST);
  assert.equal(out.result, 'deleted');
  assert.deepEqual(cc.typed, [multi, big]);
  assert.ok(cc.bare());
});

test('a message beginning with / is typed back verbatim; one beginning with ! is refused before anything is pressed', async () => {
  const slash = new FakeCC({ queued: ['/etc/hosts looks wrong', 'drop me'] });
  const a = await qe.editCcQueue(ioFor(slash), { targetId: idOf(slash, 'drop me'), action: 'delete' }, FAST);
  assert.equal(a.result, 'deleted');
  assert.deepEqual(slash.typed, ['/etc/hosts looks wrong']);

  const bang = new FakeCC({ queued: ['!rm -rf build', 'drop me'] });
  const b = await qe.editCcQueue(ioFor(bang), { targetId: idOf(bang, 'drop me'), action: 'delete' }, FAST);
  assert.equal(b.result, 'not_editable');
  assert.deepEqual(bang.keyLog, [], 'nothing pressed: typing it back would put the prompt in shell mode');

  const edit = new FakeCC({ queued: ['plain'] });
  const c = await qe.editCcQueue(ioFor(edit), { targetId: idOf(edit, 'plain'), action: 'edit', newText: '!ls' }, FAST);
  assert.equal(c.result, 'not_editable');
  assert.deepEqual(edit.keyLog, []);
});

test('a ! message that raced in after the check is typed back as text, never as a shell command', async () => {
  const cc = new FakeCC({ queued: ['one', 'two'] });
  const target = idOf(cc, 'two');
  cc.hooks.beforeKey = (k, c) => { if (k === 'Up' && !c.queue.includes('!date')) c.enqueue('!date'); };
  const out = await qe.editCcQueue(ioFor(cc), { targetId: target, action: 'delete' }, FAST);
  assert.equal(out.result, 'deleted');
  assert.equal(cc.typed.length, 2);
  assert.equal(cc.typed[0], 'one');
  assert.notEqual(cc.typed[1][0], '!');
  assert.equal(cc.typed[1].trim(), '!date');
});

test('a system item is never editable, never popped, never retyped', async () => {
  const cc = new FakeCC({ queued: [NOTE, 'one'] });
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, NOTE), action: 'delete' }, FAST);
  assert.equal(out.result, 'not_editable');
  assert.deepEqual(cc.keyLog, []);
  assert.deepEqual(queuedTexts(cc), [NOTE, 'one']);
});

test('the session is replaced mid-job: abort, nothing typed into the new one', async () => {
  const cc = new FakeCC({ queued: ['one', 'two'] });
  cc.hooks.afterKey = (k, c) => { if (k === 'Up') c.liveBorn = 2; };
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'one'), action: 'delete' }, FAST);
  assert.equal(out.ok, false);
  assert.equal(out.result, 'unknown');
  assert.deepEqual(cc.typed, []);
  assert.deepEqual(cc.keyLog, ['Up'], 'not one key after the session changed');

  const before = new FakeCC({ queued: ['one'] });
  before.liveBorn = 2;
  const b = await qe.editCcQueue(ioFor(before), { targetId: idOf(before, 'one'), action: 'delete' }, FAST);
  assert.equal(b.result, 'unknown');
  assert.deepEqual(before.keyLog, []);
});

test('an uncertain queue, an id never seen, an id that was delivered', async () => {
  const cc = new FakeCC({ queued: ['one'] });
  const io = ioFor(cc, { queue: () => ({ certain: false, items: [{ id: 'aaaaaaaaaaaa', text: 'one', system: false }] }) });
  assert.equal((await qe.editCcQueue(io, { targetId: 'aaaaaaaaaaaa', action: 'delete' }, FAST)).result, 'unknown');
  assert.deepEqual(cc.keyLog, []);

  const c2 = new FakeCC({ queued: ['one', 'two'] });
  assert.equal((await qe.editCcQueue(ioFor(c2), { targetId: 'bbbbbbbbbbbb', action: 'delete' }, FAST)).result, 'unknown');
  const gone = idOf(c2, 'one');
  c2.drain();
  assert.equal((await qe.editCcQueue(ioFor(c2), { targetId: gone, action: 'delete' }, FAST)).result, 'already_delivered');
  assert.deepEqual(c2.keyLog, []);
});

test('the prompt will not clear: stop, type nothing, say so', async () => {
  const cc = new FakeCC({ queued: ['one', 'two'] });
  cc.key = ((orig) => function key(k) { if (k === 'C-u' || k === 'BSpace') { this.keyLog.push(k); return; } return orig.call(this, k); })(cc.key);
  const out = await qe.editCcQueue(ioFor(cc), { targetId: idOf(cc, 'one'), action: 'delete' }, FAST);
  assert.equal(out.ok, false);
  assert.equal(out.result, 'unknown');
  assert.deepEqual(cc.typed, []);
  assert.match(out.error, /prompt/);
});

test('a retype that is refused part-way: the messages not typed back are handed back', async () => {
  const cc = new FakeCC({ queued: ['one', 'two', 'three'] });
  let n = 0;
  const io = ioFor(cc, { sendText: async (t) => (++n === 2 ? { ok: false, message: 'tmux went away' } : cc.sendText(t)) });
  const out = await qe.editCcQueue(io, { targetId: idOf(cc, 'one'), action: 'delete' }, FAST);
  assert.equal(out.ok, false);
  assert.deepEqual(out.unsent, ['three']);
  assert.deepEqual(cc.typed, ['two']);
});

// ---- 2. appd's own queue ------------------------------------------------------

function heldQueue() {
  const settled = [];
  const mk = (id, text, extra = {}) => ({ id, text, run: null, automated: false, submit: true, settle: (v) => settled.push([id, v]), ...extra });
  return { q: { entries: [mk('a1', 'first'), mk('a2', 'second'), mk('a3', 'job', { run: async () => ({ ok: true }) })], inFlight: null, blockedBy: 'modal' }, settled, mk };
}

test('held by appd: delete removes it (its sender is told), edit replaces it in place', () => {
  const { q, settled } = heldQueue();
  const e = qe.editHeld(q, 'a2', { action: 'edit', newText: 'second, reworded' });
  assert.deepEqual([e.handled, e.ok, e.result], [true, true, 'edited']);
  assert.deepEqual(q.entries.map((x) => x.text), ['first', 'second, reworded', 'job']);
  const d = qe.editHeld(q, 'a1', { action: 'delete' });
  assert.deepEqual([d.handled, d.ok, d.result], [true, true, 'deleted']);
  assert.deepEqual(q.entries.map((x) => x.id), ['a2', 'a3']);
  assert.equal(settled.length, 1);
  assert.equal(settled[0][1].delivered, false);
  assert.equal(settled[0][1].dropped, 'deleted');
  const bang = qe.editHeld(q, 'a2', { action: 'edit', newText: '!rm -rf build' });
  assert.equal(bang.result, 'not_editable', 'never reworded into a shell command');
  assert.equal(q.entries[0].text, 'second, reworded');
  const empty = qe.editHeld(q, 'a2', { action: 'edit', newText: '' });
  assert.equal(empty.result, 'deleted', 'empty text is a delete');
});

test('held by appd: in flight or delivered is already_delivered; a job or appd\'s own line is not_editable; unknown falls through', () => {
  const { q, mk } = heldQueue();
  q.inFlight = mk('f1', 'being typed now');
  assert.equal(qe.editHeld(q, 'f1', { action: 'delete' }).result, 'already_delivered');
  assert.equal(qe.editHeld(q, 'a3', { action: 'delete' }).result, 'not_editable');
  q.entries.push(mk('a4', 'usage notice', { automated: true }));
  assert.equal(qe.editHeld(q, 'a4', { action: 'delete' }).result, 'not_editable');
  q.entries.push(mk('a5', 'typed before a dialog', { typedInBox: true }));
  assert.equal(qe.editHeld(q, 'a5', { action: 'delete' }).result, 'not_editable');
  assert.equal(qe.editHeld(q, 'zz', { action: 'delete' }, { delivered: new Set(['zz']) }).result, 'already_delivered');
  assert.equal(qe.editHeld(q, 'yy', { action: 'delete' }).handled, false);
  assert.equal(qe.editHeld(null, 'yy', { action: 'delete' }).handled, false);
  assert.equal(q.entries.length, 5, 'nothing removed by any refusal');
});
