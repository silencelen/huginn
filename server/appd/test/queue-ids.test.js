'use strict';
// A queued message stays the same one when an edit types it back.
//
// An edit takes everything a person typed out of Claude Code's queue and types it back, and with that each message
// gets a new id. The tracker (lib/ccqueue.js QueueTracker `since`, `renamed`) knows from the records of that one edit
// which is which, and says so with `first`: two messages that say the same are never taken for each other.
//
// Claude Code is a stand-in here, that writes its records to a file as the real one does.

require('./no-owner-contact');
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');
const qe = require('../lib/queueedit');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'queue-ids-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

const SID = '00000000-0000-4000-8000-00000000000d';
const RULE = '─'.repeat(60);
const FAST = { popWaitMs: 200, popQuietMs: 20, pollMs: 1, paintWaitMs: 50, keyBeatMs: 0, confirmMs: 0, enqueueWaitMs: 30 };

/** What Claude Code queues itself, and Up leaves where it is. */
const NOTE = /^<task-notification>/;

class Claude {
  constructor(file, queued) {
    Object.assign(this, { file, queue: [], box: [''], running: true, dialog: false, ms: Date.UTC(2026, 10, 28, 3), typing: () => { }, late: null });
    fs.writeFileSync(file, '');
    for (const t of queued) this.enqueue(t);
  }
  /** One more record. As long as [late] is a list it is kept back there. */
  write(record) {
    const line = `${JSON.stringify({ timestamp: new Date(this.ms += 10).toISOString(), sessionId: SID, ...record })}\n`;
    if (this.late) this.late.push(line); else fs.appendFileSync(this.file, line);
  }
  rec(operation, content) { this.write({ type: 'queue-operation', operation, content }); }
  enqueue(text) { this.queue.push(text); this.rec('enqueue', text); }
  /** The turn ended, and its next prompt is the first that waits. */
  take() { this.queue.shift(); this.rec('dequeue'); }
  lines() {
    if (this.dialog) return ['Do you want to create probe.txt?', '', '❯ 1. Yes', '  2. No', '', 'Enter to select · Esc to cancel'];
    return ['● working on it', '', RULE, ...this.box.map((l, i) => (i ? `  ${l}` : `❯ ${l}`)), RULE, '  ⏵⏵ auto mode on (shift+tab to cycle)'];
  }
  key(k) {
    const last = this.box.length - 1;
    if (k === 'Up') {
      const typed = this.queue.filter((t) => !NOTE.test(t));
      for (const t of typed) this.rec('popAll', t);
      this.box = typed.join('\n').split('\n');
      this.queue = this.queue.filter((t) => NOTE.test(t));
    } else if (k === 'C-u') this.box[last] = '';
    else if (this.box[last] === '' && last > 0) this.box.pop();
    else this.box[last] = this.box[last].slice(0, -1);
  }
  /** Nothing runs: it is the next prompt, and the queue never hears of it. */
  goesIn(text) {
    this.running = true;
    this.write({ type: 'user', promptSource: 'typed', message: { role: 'user', content: text } });
  }
  type(text) {
    this.typing(text);
    if (this.dialog) return { ok: false, message: 'a dialog is open' };
    if (this.running) this.enqueue(text); else this.goesIn(text);
    return { ok: true, submitted: true };
  }
}

let files = 0;
/** A session with [queued] waiting, its tracker, and an edit of the message that has or had that id. */
function rig(queued) {
  const cc = new Claude(path.join(tmp, `${++files}.jsonl`), queued);
  const tracker = new cq.QueueTracker();
  const wire = () => tracker.poll('s', { transcript: cc.file, sessionId: SID, state: 'running', stateSinceMs: 0 });
  const size = () => fs.statSync(cc.file).size;
  const io = {
    sameSession: async () => true,
    queue: () => ({ certain: wire().certain, items: tracker.items('s') }),
    departed: (id) => tracker.departed('s', id),
    capture: async () => cc.lines(),
    keys: async (k) => { cc.key(k); return true; },
    mark: size,
    opsSince: (mark) => cq.scanQueueOps(fs, cc.file, mark, size()).records,
    since: (mark) => tracker.since('s', mark),
    renamed: (pairs) => tracker.renamed('s', pairs),
    prompts: (mark) => cq.promptsIn(fs, cc.file, mark, size()),
    sendText: async (t) => cc.type(t),
    sleep: async () => { },
  };
  const edit = (id, newText, options = FAST) => tracker.whileChanging('s', () => qe.editCcQueue(io, { targetId: id, action: newText === undefined ? 'delete' : 'edit', newText }, options));
  return { cc, io, tracker, wire, edit, items: () => wire().items, says: () => wire().items.map((i) => [i.first, i.text]) };
}

/** As [FAST], and with all the time there is for the records of what was typed back. */
const PATIENT = { ...FAST, enqueueWaitMs: 60_000 };
/** The records from here on are kept back, and come one at a time with every look after the last message was typed. */
function lagging(r, looks = 1) {
  let n = 0;
  r.cc.late = [];
  r.io.sleep = async () => {
    if (++n > 2_000) throw new Error('it waits for something that does not come');
    if (n % looks === 0 && r.cc.late.length) fs.appendFileSync(r.cc.file, r.cc.late.shift());
  };
}

test('an edit gives every message a new id, and each says the first one it had', async () => {
  const r = rig(['one', 'go on', 'go on', 'four\nin two lines']);
  const [one, twin, other, four] = r.items().map((i) => i.id);
  assert.ok(r.items().every((i) => !('first' in i)), 'nobody has touched them yet');
  assert.strictEqual((await r.edit(one, 'one, reworded')).result, 'edited');
  assert.deepStrictEqual(r.says(), [[one, 'one, reworded'], [twin, 'go on'], [other, 'go on'], [four, 'four\nin two lines']]);
  assert.ok(r.items().every((i) => ![one, twin, other, four].includes(i.id)));
  // And so for as long as it waits.
  assert.strictEqual((await r.edit(r.items()[3].id, 'five')).result, 'edited');
  assert.strictEqual((await r.edit(r.items()[0].id)).result, 'deleted');
  assert.deepStrictEqual(r.says(), [[twin, 'go on'], [other, 'go on'], [four, 'five']]);
  r.cc.enqueue('a new one');
  assert.deepStrictEqual(r.items().at(-1).first, undefined);
});

test('of two that say the same it is the one that was meant, also by an id from before', async () => {
  const r = rig(['go on', 'first this', 'go on']);
  const [twin, , other] = r.items().map((i) => i.id);
  assert.strictEqual((await r.edit(other, 'stop')).result, 'edited');
  assert.deepStrictEqual(r.items().map((i) => i.text), ['go on', 'first this', 'stop'], 'the second stays the second');
  const s = rig(['go on', 'first this', 'go on']);
  const ids = s.items().map((i) => i.id);
  await s.edit(ids[1], 'first that');
  const between = s.items()[2].id;
  await s.edit(ids[1], 'first those');
  assert.strictEqual((await s.edit(between, 'stop')).result, 'edited');
  assert.strictEqual((await s.edit(ids[2], 'halt')).result, 'edited');
  assert.deepStrictEqual(s.says(), [[ids[0], 'go on'], [ids[1], 'first those'], [ids[2], 'halt']]);
  // The one that was meant has gone, and the other is still there: that is left alone.
  const t = rig(['go on', 'go on']);
  const [head] = t.items().map((i) => i.id);
  await t.edit(t.items()[1].id, 'go on');
  t.cc.take();
  assert.strictEqual((await t.edit(head, 'stop')).result, 'already_delivered');
  assert.deepStrictEqual(t.items().map((i) => i.text), ['go on']);
  assert.notStrictEqual(twin, other);
});

test('one that has gone is never looked for by its words: another one that says the same stays as it is', async () => {
  const r = rig(['yes', 'yes', 'x', 'yes']);
  // As the daemon would answer by the words, if it were asked to.
  const said = new Map(r.items().map((i) => [i.id, i.text]));
  r.io.alias = (id) => said.get(id) ?? null;
  const [head, , x, last] = r.items().map((i) => i.id);
  assert.strictEqual((await r.edit(x, 'X')).result, 'edited');
  assert.strictEqual((await r.edit(last)).result, 'deleted');
  assert.strictEqual((await r.edit(last)).result, 'unknown', 'Delete, pressed twice');
  r.cc.take();
  assert.strictEqual((await r.edit(head, 'no')).result, 'already_delivered');
  r.cc.enqueue('yes');
  assert.strictEqual((await r.edit(head)).result, 'already_delivered');
  assert.deepStrictEqual(r.cc.queue, ['yes', 'X', 'yes']);
});

test('records that come late, and what others queue meanwhile: each is known again, and none looks delivered', async () => {
  const r = rig(['one', 'go on', 'go on', 'four']);
  const ids = r.items().map((i) => i.id);
  const seen = [];
  r.cc.typing = (t) => {
    if (t !== 'one, reworded') return;
    lagging(r, 5);
    r.cc.enqueue('<task-notification>\n<task-id>7</task-id>\n</task-notification>');
  };
  const look = r.io.opsSince;
  const before = r.wire();
  r.io.opsSince = (mark) => { seen.push(r.wire()); return look(mark); };
  assert.strictEqual((await r.edit(ids[0], 'one, reworded', PATIENT)).result, 'edited');
  assert.deepStrictEqual(r.says(), [[ids[0], 'one, reworded'], [ids[1], 'go on'], [ids[2], 'go on'], [ids[3], 'four']]);
  // For as long as it lasts they are all said to wait as they did before, and that somebody is changing one.
  assert.ok(seen.length > 5);
  for (const w of seen) assert.deepStrictEqual(w, { ...before, changing: true });
  assert.deepStrictEqual([r.wire().changing, r.wire().count, cq.countOnly(r.wire())], [undefined, 4, { certain: true, count: 4 }]);
});

test('one that went straight in as the next prompt is not waited for, and the others are known', async () => {
  const r = rig(['go on', 'go on', 'three']);
  const ids = r.items().map((i) => i.id);
  r.cc.typing = (t) => { if (t === '3') { r.cc.running = false; lagging(r, 3); } };
  assert.strictEqual((await r.edit(ids[2], '3', PATIENT)).result, 'edited');
  assert.deepStrictEqual(r.says(), [[ids[0], 'go on'], [ids[1], 'go on']]);
  // Somebody says the same just then: theirs is another message.
  const t = rig(['go on', 'two', 'three']);
  const had = t.items().map((i) => i.id);
  t.cc.typing = (text) => { if (text === 'two') t.cc.running = false; else if (text === '3') t.cc.enqueue('two'); };
  assert.strictEqual((await t.edit(had[2], '3')).result, 'edited');
  assert.deepStrictEqual(t.says(), [[had[0], 'go on'], [undefined, 'two'], [had[2], '3']]);
  // It has been queued and was taken at once: that is another matter, and its twin is still to come.
  const s = rig(['go on', 'go on']);
  const was = s.items().map((i) => i.id);
  let typed = 0;
  s.cc.typing = () => {
    if (++typed !== 2) return;
    s.cc.take();
    s.cc.write({ type: 'user', promptSource: 'queued', message: { role: 'user', content: 'go on' } });
    lagging(s, 3);
  };
  assert.strictEqual((await s.edit(was[1], 'go on', PATIENT)).result, 'edited');
  assert.deepStrictEqual(s.says(), [[was[1], 'go on']]);
});

test('markup that somebody pasted is typed back like any other message, and what names another as its writer never is', async () => {
  const svg = '<svg viewBox="0 0 8 8">\n<path d="M0 0h8v8z"/>\n</svg>';
  const r = rig(['one', svg, 'three']);
  assert.strictEqual(r.wire().count, 2);
  const ids = r.tracker.items('s').map((i) => i.id);
  assert.strictEqual((await r.edit(ids[0], 'ONE')).result, 'edited');
  assert.deepStrictEqual(r.cc.queue, ['ONE', svg, 'three']);
  assert.deepStrictEqual(r.tracker.items('s').map((i) => i.ids), ids.map((id) => [id]));
  const report = '<agent-message from="a1">\nall done\n</agent-message>';
  const s = rig(['one', report, 'three']);
  const out = await s.edit(s.items()[1].id);
  assert.deepStrictEqual([out, s.cc.queue], [{ ok: true, result: 'deleted', unsent: [report] }, ['one']]);
});

test('it is known by its first id and by its last ones, however often they are changed, and so is one that has gone', async () => {
  const r = rig(Array.from({ length: 12 }, (_, i) => `message ${i}`));
  const first = r.items().map((i) => i.id);
  const last = [];
  for (let k = 0; k < 30; k++) {
    last.push(r.items()[0].id);
    assert.strictEqual((await r.edit(first[5], `message 5, take ${k}`)).result, 'edited', `${k}`);
  }
  assert.ok(r.tracker.items('s').every((i) => i.ids.length <= 8));
  r.cc.take();
  for (const id of [first[0], last.at(-1), last.at(-6)]) assert.strictEqual((await r.edit(id, 'no')).result, 'already_delivered');
  assert.deepStrictEqual(r.says().map(([id]) => id), first.slice(1));
});

test('what is known of them goes with the session when it gets another name', async () => {
  const r = rig(['go on', 'go on']);
  const [, other] = r.items().map((i) => i.id);
  await r.edit(other, 'stop');
  r.tracker.move('s', 's');
  r.tracker.move('nobody', 's');
  r.tracker.move('s', 't');
  assert.strictEqual(r.tracker.items('s'), null);
  assert.deepStrictEqual(r.tracker.items('t').map((i) => i.ids[0] === other), [false, true]);
});

test('what Claude takes on the way is not taken for another one', async () => {
  const r = rig(['go on', 'go on', 'three']);
  const [head, next, three] = r.items().map((i) => i.id);
  r.cc.typing = (t) => { if (t === '3') r.cc.take(); };
  assert.strictEqual((await r.edit(three, '3')).result, 'edited');
  assert.deepStrictEqual(r.says(), [[next, 'go on'], [three, '3']]);
  assert.strictEqual((await r.edit(head, 'stop')).result, 'already_delivered');
  // The turn ended, and one went straight in: of the two it cannot be told which that was.
  const s = rig(['go on', 'go on', 'three', 'four']);
  const ids = s.items().map((i) => i.id);
  s.cc.typing = () => { s.cc.running = false; s.cc.typing = () => { }; };
  await s.edit(ids[3], '4');
  assert.deepStrictEqual(s.says(), [[undefined, 'go on'], [ids[2], 'three'], [ids[3], '4']]);
  // Somebody typed one of their own in between.
  const t = rig(['go on', 'two']);
  const was = t.items().map((i) => i.id);
  t.cc.typing = (text) => { if (text === '2') t.cc.enqueue('go on'); };
  await t.edit(was[1], '2');
  assert.deepStrictEqual(t.says(), [[undefined, 'go on'], [undefined, 'go on'], [was[1], '2']]);
});

test('an edit that stops half way says so of those that are back', async () => {
  const r = rig(['one', 'two', 'three']);
  const ids = r.items().map((i) => i.id);
  r.cc.typing = (t) => { r.cc.dialog = t === 'three'; };
  const out = await r.edit(ids[1], '2');
  assert.deepStrictEqual([out.result, out.unsent, r.says()], ['unknown', ['three'], [[ids[0], 'one'], [ids[1], '2']]]);
});

test('whoever holds the queue is told when it says something new', () => {
  const r = rig(['one', 'two']);
  const w = r.wire();
  const known = { ...w, items: w.items.map((i) => ({ ...i, first: 'aaaaaaaaaaaa' })) };
  assert.strictEqual(new Set([w, known, { ...w, changing: true }].map(cq.wireHash)).size, 3);
  assert.strictEqual(cq.wireHash({ ...w, changing: false }), cq.wireHash(w));
  // Another transcript is another queue: nothing of this one is known there.
  assert.strictEqual(r.tracker.since('nobody', 0), null);
  assert.strictEqual(r.tracker.since('s', fs.statSync(r.cc.file).size + 1), null);
  // What was said is kept for as long as an edit runs, and no longer.
  assert.deepStrictEqual(r.tracker.since('s', 0), { typed: [], popped: [] });
});

test('an edit that fails leaves no sign that one is at work', async () => {
  const r = rig(['one']);
  await assert.rejects(r.tracker.whileChanging('s', async () => { assert.strictEqual(r.wire().changing, true); throw new Error('no such pane'); }), /no such pane/);
  assert.ok(!('changing' in r.wire()));
});
