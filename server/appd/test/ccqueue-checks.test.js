'use strict';
// Hostile checks on the queue change of appd 3.29 (lib/ccqueue.js): what the
// list shows as queued must be what Claude Code itself still holds. What
// Claude Code 2.1.322 does, read from its own queue manager (the bundled CLI):
//   - a `dequeue` record carries no content; the turn-end dequeue takes the
//     first item of the LOWEST rank {now: 0, next: 1, later: 2}, an item with
//     no priority being `next`;
//   - a typed message is `next`; a peer's <cross-session-message> is `next`
//     too (`priority ?? "next"`); a background task's <task-notification> is
//     `later` (`priority ?? "later"`);
//   - a poll event (`mode: "poll-event"`) is queued with its `<event nonce=...>`
//     envelope as the content, leaves by a dequeue filtered to poll events
//     (again no content), and is never shown as a queued message.
// Each test that fails on the change under review says DEFECT in its title;
// the others are guards. Pure: lib/ccqueue.js and scratch files only, no
// daemon, no tmux, no Claude Code directory.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');
const kit = require('./ccqueue-tail');

const SID = '00000000-0000-4000-8000-0000000000e7';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
function scratchFile() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'ccq-checks-'));
  dirs.push(d);
  return path.join(d, 't.jsonl');
}

let clock = T0;
function rec(operation, content) {
  clock += 7;
  return { type: 'queue-operation', operation, timestamp: new Date(clock).toISOString(), sessionId: SID, ...(content === undefined ? {} : { content }) };
}
const replay = (records, from = cq.empty()) => records.reduce((s, r) => cq.apply(s, r), from);
const listed = (s, look) => cq.wire(s, look).items.map((i) => i.text);
const dequeueLine = (ms) => JSON.stringify({ type: 'queue-operation', operation: 'dequeue', timestamp: new Date(ms).toISOString(), sessionId: SID }) + '\n';

/** Claude Code's own queue, kept the way its queue manager keeps it (see the header). */
function ccModel() {
  const q = [];
  const rank = (text) => (/^<task-notification[\s>]/.test(text) ? 2 : 1);
  return {
    enqueue(text) { q.push(text); },
    dequeue() {
      let at = -1;
      let best = Infinity;
      q.forEach((t, i) => { if (rank(t) < best) { best = rank(t); at = i; } });
      return at === -1 ? null : q.splice(at, 1)[0];
    },
    remove(text) { const i = q.indexOf(text); if (i !== -1) q.splice(i, 1); },
    typed() { return q.filter((t) => !cq.isSystemText(t)); },
    texts() { return q.slice(); },
    get size() { return q.length; },
  };
}

// ---- ordering (attack 3) -------------------------------------------------------

test('DEFECT ordering: a peer\'s message queued ahead of a typed one is the one Claude Code takes; the typed one is still listed', () => {
  const s = replay([rec('enqueue', kit.peer(1)), rec('enqueue', 'please also check the logs'), rec('dequeue')]);
  const w = cq.wire(s);
  assert.deepEqual(w.items.map((i) => i.text), ['please also check the logs'],
    `Claude Code still holds the typed message; the list says count=${w.count} certain=${w.certain}`);
  assert.equal(w.count, 1);
});

test('DEFECT ordering: typed, peer, typed, then two dequeues in a row: Claude Code still holds the second typed message', () => {
  const s = replay([rec('enqueue', 'first typed'), rec('enqueue', kit.peer(2)), rec('enqueue', 'second typed'), rec('dequeue'), rec('dequeue')]);
  assert.deepEqual(listed(s), ['second typed']);
});

test('DEFECT ordering, at random (seeded): whenever the list says certain, it is exactly the typed messages Claude Code still holds', () => {
  let seed = 0x5eed;
  const rnd = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const misses = [];
  for (let run = 0; run < 2000 && misses.length === 0; run++) {
    const cc = ccModel();
    let s = cq.empty();
    const ops = [];
    let n = 0;
    for (let step = 0; step < 24; step++) {
      const r = rnd();
      let record;
      if (r < 0.3) { const t = `typed ${run}.${n++}`; cc.enqueue(t); record = rec('enqueue', t); }
      else if (r < 0.45) { const t = kit.peer(`${run}.${n++}`); cc.enqueue(t); record = rec('enqueue', t); }
      else if (r < 0.65) { const t = kit.note(`${run}.${n++}`); cc.enqueue(t); record = rec('enqueue', t); }
      else if (r < 0.9) { if (!cc.size) continue; cc.dequeue(); record = rec('dequeue'); }
      else { if (!cc.size) continue; const all = cc.texts(); const t = all[Math.floor(rnd() * all.length)]; cc.remove(t); record = rec('remove', t); }
      ops.push(record.operation === 'dequeue' ? 'dequeue' : `${record.operation} ${String(record.content).slice(0, 30)}`);
      s = cq.apply(s, record);
      const w = cq.wire(s);
      if (w.certain && JSON.stringify(w.items.map((i) => i.text)) !== JSON.stringify(cc.typed())) {
        misses.push({ ops: ops.slice(), listed: w.items.map((i) => i.text), held: cc.typed() });
        break;
      }
    }
  }
  assert.deepEqual(misses, [], 'a list marked certain that is not what Claude Code holds');
});

test('guard: a notification ahead of a typed message (the case 3.29 fixed), a middle remove and an edit; old clients get the same item fields', () => {
  let s = replay([rec('enqueue', kit.note(1)), rec('enqueue', 'typed A'), rec('dequeue')]);
  assert.deepEqual(listed(s), [], 'the typed one was taken, the later notification waits');
  s = replay([rec('enqueue', 'one'), rec('enqueue', kit.note(2)), rec('enqueue', 'two'), rec('enqueue', 'three'),
    rec('remove', 'two'),
    rec('popAll', 'one'), rec('popAll', 'three'),          // the editor's Up
    rec('enqueue', 'one'), rec('enqueue', 'three, reworded')], s);
  const w = cq.wire(s);
  assert.deepEqual(w.items.map((i) => i.text), ['one', 'three, reworded']);
  assert.equal(w.certain, true);
  assert.equal(w.count, 2);
  assert.deepEqual(Object.keys(w.items[0]).sort(), ['at', 'editable', 'id', 'system', 'text', 'truncated']);
  assert.ok(w.items.every((i) => i.system === false && i.editable === true));
});

// ---- drainedByIdle (attacks 1 and 2) ------------------------------------------

test('DEFECT drainedByIdle: a typed message behind a queued /compact is still pending while the compaction runs with the state idle', () => {
  const file = scratchFile();
  const t = kit.tail({ sid: SID, t0: T0, step: 40 });
  t.prompt('refactor the parser').toolRound(400).enqueue('/compact').enqueue('then run the linter').toolRound(400);
  kit.write(file, t);
  const stop = t.at() + 500;   // the Stop hook: the state file says idle from here
  // The turn ends; Claude Code takes the first queued item, the /compact, and
  // compacts; no prompt hook turns the state to running for it.
  fs.appendFileSync(file, dequeueLine(stop + 20));
  const tr = new cq.QueueTracker({ now: () => stop + 11_000 });
  const w = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: stop });
  assert.deepEqual(w.items.map((i) => i.text), ['then run the linter'], 'Claude Code sends it when the compaction ends');
  assert.ok((tr.items('s') || []).some((i) => i.text === 'then run the linter'), 'the editor can still find it');
});

test('DEFECT ordering + drainedByIdle: the peer\'s message is taken at the Stop; the typed one behind it stays listed and is never "delivered"', () => {
  const file = scratchFile();
  const t = kit.tail({ sid: SID, t0: T0, step: 40 });
  t.prompt('lead the round').toolRound(400).enqueue(kit.peer(7)).enqueue('please also check the logs').toolRound(400);
  kit.write(file, t);
  const stop = t.at() + 500;
  let now = stop - 100;
  const tr = new cq.QueueTracker({ now: () => now });
  const before = tr.poll('s', { transcript: file, sessionId: SID, state: 'running', stateSinceMs: T0 });
  assert.deepEqual(before.items.map((i) => i.text), ['please also check the logs']);
  const id = before.items[0].id;
  // The turn ends; Claude Code takes the PEER's, first in line of two `next`
  // items; the peer's turn runs on with the state still idle.
  fs.appendFileSync(file, dequeueLine(stop + 20));
  now = stop + 1_000;
  const w1 = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: stop });
  assert.deepEqual(w1.items.map((i) => i.text), ['please also check the logs'], 'one second after the turn ended');
  assert.equal(tr.departed('s', id), null, 'an edit of it must not be told it was delivered');
  now = stop + 11_000;
  const w2 = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: stop });
  assert.deepEqual(w2.items.map((i) => i.text), ['please also check the logs'], 'eleven seconds after');
});

test('DEFECT (restored assertion: ccqueue.test.js and routes-ccqueue.test.js before 3.29) idle over 10 s with an item never seen leaving: still listed, just not trusted', () => {
  const file = scratchFile();
  const r = rec('enqueue', 'queued while it worked');
  fs.writeFileSync(file, JSON.stringify(r) + '\n');
  const at = Date.parse(r.timestamp);
  const tr = new cq.QueueTracker({ now: () => at + 60_000 });
  const w = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: at + 1_000 });
  assert.equal(w.items.length, 1, 'still listed, just not trusted');
  assert.equal(w.certain, false);
  assert.ok(w.items.every((i) => i.editable === false));
});

test('guard: a question or a permission prompt left open a minute (state attention, or running) never drops a queued message', () => {
  const s = replay([rec('enqueue', 'after the question, do this')]);
  for (const st of ['attention', 'running', null]) {
    const d = cq.drainedByIdle(s, { sessionState: st, stateSinceMs: clock + 1_000, now: clock + 60_000 });
    assert.deepEqual(listed(d), ['after the question, do this'], String(st));
  }
});

// ---- system items and certainty ---------------------------------------------------

test('DEFECT (low) system items decide certainty after all: 65 notifications taken one by one leave the next typed message uncertain', () => {
  const recs = [];
  for (let k = 0; k <= cq.SYSTEM_KEEP_MAX; k++) recs.push(rec('enqueue', kit.note(`cap${k}`)));
  for (let k = 0; k <= cq.SYSTEM_KEEP_MAX; k++) recs.push(rec('dequeue'));
  recs.push(rec('enqueue', 'typed after the burst'));
  const w = cq.wire(replay(recs));
  assert.deepEqual(w.items.map((i) => i.text), ['typed after the burst']);
  assert.equal(w.certain, true, 'Claude Code took every notification and holds one typed message');
});

test('DEFECT (phantom, not new in 3.29) a poll event\'s envelope is never listed as a queued message', () => {
  const json = '<event nonce="Q2hlY2tzMg" kind="repl-eval">{"eval":4,"log":[],"result":"ok"}</event nonce="Q2hlY2tzMg">';
  const element = '<event nonce="Q2hlY2tzMQ" kind="repl-eval" eval="3">{"eval":3,"result":"ok"}</event>';
  const s = replay([rec('enqueue', json), rec('enqueue', element), rec('enqueue', 'typed one')]);
  assert.deepEqual(listed(s), ['typed one']);
});

// ---- the hash (attack 4) ------------------------------------------------------------

test('guard: wireHash over 10,000 random queues: no collision, the same queue the same hash, any change a new one', () => {
  let seed = 7;
  const rnd = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const words = ['a', 'b', 'ab', 'ba', '', ' ', 'a\nb', '<x>', '"'];
  const pick = () => words[Math.floor(rnd() * words.length)];
  const seen = new Map();
  for (let k = 0; k < 10_000; k++) {
    const items = [];
    const len = Math.floor(rnd() * 5);
    for (let j = 0; j < len; j++) {
      items.push({ id: Math.floor(rnd() * 4096).toString(16).padStart(12, '0'), text: pick() + pick(), at: T0 + Math.floor(rnd() * 3), system: false });
    }
    const certain = rnd() < 0.5;
    const w = cq.wire({ items, certain });
    const h = cq.wireHash(w);
    assert.match(h, /^[0-9a-f]{16}$/);
    assert.equal(cq.wireHash(cq.wire({ items: items.map((i) => ({ ...i })), certain })), h, 'stable');
    const key = JSON.stringify(w);
    if (seen.has(h)) assert.equal(seen.get(h), key, 'two different queues, one hash');
    else seen.set(h, key);
  }
  const base = [{ id: '000000000001', text: 'one', at: T0, system: false }, { id: '000000000002', text: 'two', at: T0 + 1, system: false }];
  const h0 = cq.wireHash(cq.wire({ items: base, certain: true }));
  assert.notEqual(cq.wireHash(cq.wire({ items: [base[1], base[0]], certain: true })), h0, 'order');
  assert.notEqual(cq.wireHash(cq.wire({ items: [{ ...base[0], text: 'one!' }, base[1]], certain: true })), h0, 'text');
  assert.notEqual(cq.wireHash(cq.wire({ items: base, certain: false })), h0, 'certainty');
  // Frame after frame on an unchanged transcript: one hash (no churn).
  const file = scratchFile();
  kit.write(file, kit.tail({ sid: SID, t0: T0 }).prompt('go').toolRound(300).enqueue('held one').enqueue(kit.note(9)));
  let now = T0 + 5_000;
  const tr = new cq.QueueTracker({ now: () => now });
  const hashes = [];
  for (let k = 0; k < 4; k++, now += 2_000) hashes.push(cq.wireHash(tr.poll('s', { transcript: file, sessionId: SID, state: 'running', stateSinceMs: T0 })));
  assert.equal(new Set(hashes).size, 1, hashes.join(' '));
});
