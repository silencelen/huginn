'use strict';
// A message PULLED back out of Claude Code's queue: Edit and Delete press Up in
// the pane, which takes every waiting message the person typed back into the
// input (one `popAll` record each), and the ones that should stay are typed
// back as NEW enqueues. Selecting one queued message pulls only that one
// (`popOne`), and the queue's discard path (an interrupt clearing it, a rewind)
// writes `remove` with a reason that is not a delivery.
//
// ⚠ THE READER IGNORED THE PULL. The pulled message's copy stayed `queued` for
// good, the next `remove` or `dequeue` of the same words was credited to it (so
// the deleted message came back as SENT, and the one typed back stayed
// "queued" forever), and on a cold read a later send with the same words was
// swallowed as that copy's echo.
//
// Records are Claude Code 2.1.322's shapes (lib/ccqueue.js). A live reader is
// simulated as the clients do it (TranscriptMerge.kt): a cold read, then each
// poll from the last nextOffset, un-badging `deliveredQueued` and dropping one
// waiting copy per `pulledQueued` entry before appending the page.
//
// SAFETY: scratch files only; no daemon, no tmux.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript } = require('../lib/transcript');
const cc = require('../lib/ccqueue');

const SID = '00000000-0000-4000-8000-000000000001';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const S0 = T0 / 1000;
let n = 0;
const uuid = () => `00000000-0000-4000-8000-${String(++n).padStart(12, '0')}`;
const at = (s) => new Date(T0 + Math.round(s * 1000)).toISOString();
const q = (operation, s, content, extra = {}) => ({
  type: 'queue-operation', operation, timestamp: at(s), sessionId: SID,
  ...(content != null ? { content } : {}), ...extra,
});
const user = (s, text) => ({ type: 'user', uuid: uuid(), timestamp: at(s), sessionId: SID, message: { role: 'user', content: text } });
const asst = (s, text) => ({
  type: 'assistant', uuid: uuid(), timestamp: at(s), sessionId: SID,
  message: { role: 'assistant', model: 'claude-x', content: [{ type: 'text', text }] },
});
const line = (r) => `${JSON.stringify(r)}\n`;

function scratch() { return path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'pull-')), 's.jsonl'); }
function write(recs, file = scratch()) { fs.writeFileSync(file, recs.map(line).join('')); return file; }
/** Where record `i` begins, in bytes. */
function offsetOf(recs, i) { return Buffer.byteLength(recs.slice(0, i).map(line).join('')); }

/** TranscriptMerge.kt: clearDelivered, then the pulled copies leave, then the page is appended. */
function clearDelivered(events, delivered) {
  if (!delivered || !delivered.length) return events;
  const rest = delivered.slice();
  return events.map((ev) => {
    if (!ev.queued) return ev;
    const i = rest.indexOf(ev.text);
    if (i < 0) return ev;
    rest.splice(i, 1);
    const { queued, ...plain } = ev;
    return plain;
  });
}
function dropPulled(events, pulled) {
  if (!pulled || !pulled.length) return events;
  const rest = pulled.slice();
  return events.filter((ev) => {
    if (!ev.queued) return true;
    const i = rest.indexOf(ev.text);
    if (i < 0) return true;
    rest.splice(i, 1);
    return false;
  });
}
const merge = (view, page) => ({
  events: dropPulled(clearDelivered(view.events, page.deliveredQueued), page.pulledQueued).concat(page.events),
});
const prepend = (view, older) => ({ events: older.events.concat(view.events) });

/**
 * A live reader: the file grows to each cut in turn (records [0, cut)), the
 * first page is a cold read and every later one resumes from nextOffset.
 * Returns the view after each page, and the pages.
 */
function follow(recs, cuts) {
  const file = scratch();
  let view = null;
  let offset = null;
  const views = [];
  const pages = [];
  for (const cut of cuts) {
    write(recs.slice(0, cut), file);
    const page = readTranscript(file, offset == null ? {} : { offset });
    view = view == null ? { events: page.events } : merge(view, page);
    offset = page.nextOffset;
    views.push(view);
    pages.push(page);
  }
  return { views, pages, file };
}

const said = (events, text) => events.filter((e) => e.kind === 'user' && e.text === text);
const waiting = (events) => events.filter((e) => e.queued);
const texts = (events) => events.map((e) => e.text);

// ---- P1: Delete ----------------------------------------------------------------

const DELETE = [
  user(0, 'start'),
  asst(1, 'working'),
  q('enqueue', 5.2, 'go'),
  q('popAll', 20, 'go'),
  asst(50, 'done'),
];

test('P1 a deleted waiting message is gone from a cold read', () => {
  const r = readTranscript(write(DELETE));
  assert.deepStrictEqual(texts(r.events), ['start', 'working', 'done']);
  assert.strictEqual(waiting(r.events).length, 0, 'nothing is waiting');
  assert.ok(!('pulledQueued' in r), 'a cold read has no earlier page to correct');
});

test('P1 a deleted waiting message leaves a live reader\'s view', () => {
  const { views, pages } = follow(DELETE, [3, 4, 5]);
  assert.strictEqual(said(views[0].events, 'go').length, 1, 'waiting before the delete');
  assert.deepStrictEqual(pages[1].events, []);
  assert.deepStrictEqual(pages[1].pulledQueued, ['go']);
  assert.deepStrictEqual(pages[1].deliveredQueued, [], 'a pulled message is not a delivered one');
  for (const v of views.slice(1)) assert.strictEqual(said(v.events, 'go').length, 0, `still drawn: ${JSON.stringify(v.events)}`);
});

/**
 * A long session whose cold tail begins BELOW a message queued at the start of
 * a tool-heavy turn: plenty of history, the enqueue, thirty 10 KB tool results,
 * then how the queue let go of it.
 */
function longSession(ending) {
  const recs = [];
  let s = 0;
  for (let i = 0; i < 150; i++) {
    recs.push(user(s += 1, `earlier message ${i}`));
    recs.push(asst(s += 1, `reply ${i} ${'x'.repeat(2000)}`));
  }
  recs.push(user(s += 1, 'start the long build'));
  recs.push(q('enqueue', s += 1, 'go'));
  for (let i = 0; i < 30; i++) {
    recs.push({ type: 'assistant', uuid: uuid(), timestamp: at(s += 1), sessionId: SID, message: { role: 'assistant', content: [{ type: 'tool_use', id: `tu${i}`, name: 'Bash', input: { command: `step ${i}` } }] } });
    recs.push({ type: 'user', uuid: uuid(), timestamp: at(s += 1), sessionId: SID, message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `tu${i}`, content: 'o'.repeat(10000) }] } });
  }
  recs.push(...ending(s));
  return recs;
}

test('P1 a cold tail that begins below the enqueue, and the page above it, both leave the pulled message out', () => {
  const recs = longSession((s) => [
    q('popAll', s + 1, 'go'),
    ...Array.from({ length: 6 }, (_, i) => asst(s + 2 + i, `final ${i}`)),
  ]);
  const file = write(recs);
  const tail = readTranscript(file);
  assert.ok(tail.windowStart >= offsetOf(recs, 302), 'the tail must begin below the enqueue for this to test anything');
  assert.strictEqual(said(tail.events, 'go').length, 0, 'the tail drew a pulled message');
  const older = readTranscript(file, { until: tail.windowStart });
  assert.strictEqual(said(older.events, 'go').length, 0, 'Load earlier drew a pulled message as still waiting');
  assert.strictEqual(said(prepend(tail, older).events, 'go').length, 0);
});

// ---- P2: Edit ------------------------------------------------------------------

const EDIT_ABSORBED = [
  user(0, 'start'),
  asst(1, 'working'),
  q('enqueue', 2.1, 'fix it'),
  q('popAll', 20, 'fix it'),
  q('enqueue', 21.5, 'fix the header too'),
  asst(30, 'still working'),
  q('remove', 40, 'fix the header too', { reason: 'absorbed_mid_turn' }),
  asst(50, 'done'),
];
const EDIT_DRAINED = [
  ...EDIT_ABSORBED.slice(0, 6),
  q('dequeue', 40),
  user(41, 'fix the header too'),
  asst(50, 'done'),
];

for (const [name, recs] of [['absorbed mid-turn', EDIT_ABSORBED], ['drained at the turn end', EDIT_DRAINED]]) {
  test(`P2 an edit (${name}): the old words leave, the new words show once waiting, then once sent`, () => {
    const mid = readTranscript(write(recs.slice(0, 5)));
    assert.strictEqual(said(mid.events, 'fix it').length, 0, 'the old words are still drawn');
    assert.deepStrictEqual(said(mid.events, 'fix the header too').map((e) => [e.queued, e.ts]), [[true, S0 + 21]],
      'the new words: once, waiting, stamped with their own enqueue');
    const end = readTranscript(write(recs));
    assert.strictEqual(said(end.events, 'fix it').length, 0, 'the old words came back once the new ones were delivered');
    assert.deepStrictEqual(said(end.events, 'fix the header too').map((e) => [!!e.queued, e.ts]), [[false, S0 + 40]],
      'the new words: once, sent, at their own delivery');

    const { views } = follow(recs, [3, 5, recs.length]);
    assert.strictEqual(said(views[1].events, 'fix it').length, 0);
    assert.strictEqual(waiting(said(views[1].events, 'fix the header too')).length, 1);
    assert.strictEqual(said(views[2].events, 'fix it').length, 0);
    assert.deepStrictEqual(said(views[2].events, 'fix the header too').map((e) => !!e.queued), [false]);
  });
}

// The checker's case (CheckQ12/13): "fix it" and "go" waiting, Delete on "go":
// Up pulls both, "fix it" is typed back with the same words under a new id.
const PULL_BOTH = [
  user(0, 'start'),
  asst(1, 'working'),
  q('enqueue', 2.1, 'fix it'),
  q('enqueue', 5.2, 'go'),
  q('popAll', 20, 'fix it'),
  q('popAll', 20, 'go'),
  q('enqueue', 21.5, 'fix it'),
  asst(30, 'still working'),
];
const PULL_BOTH_ABSORBED = [...PULL_BOTH, q('remove', 40, 'fix it'), asst(50, 'done')];
const PULL_BOTH_DRAINED = [...PULL_BOTH, q('dequeue', 40), user(41, 'fix it'), asst(50, 'done')];

test('P2 Delete with the survivor typed back in the same words: a cold read right after it', () => {
  const r = readTranscript(write(PULL_BOTH.slice(0, 7)));
  assert.deepStrictEqual(texts(r.events), ['start', 'working', 'fix it']);
  assert.strictEqual(r.events[2].queued, true);
  assert.strictEqual(r.events[2].ts, S0 + 21, 'the copy is the one typed back, which the queue item pairs with');
});

for (const [name, recs] of [['absorbed', PULL_BOTH_ABSORBED], ['drained', PULL_BOTH_DRAINED]]) {
  test(`P2 Delete with the survivor typed back in the same words (${name}): delivered once, the deleted one never`, () => {
    const r = readTranscript(write(recs));
    assert.deepStrictEqual(texts(r.events), ['start', 'working', 'still working', 'fix it', 'done'],
      `drawn: ${JSON.stringify(r.events)}`);
    assert.strictEqual(waiting(r.events).length, 0, 'a delivered message still says queued');
    assert.strictEqual(r.events[3].ts, S0 + 40, 'stamped with its own delivery');

    const { views, pages } = follow(recs, [4, 7, recs.length]);
    assert.deepStrictEqual(pages[1].pulledQueued, ['fix it', 'go']);
    assert.deepStrictEqual(said(views[1].events, 'fix it').map((e) => [e.queued, e.ts]), [[true, S0 + 21]],
      'a follower draws the pulled copy and the one typed back');
    assert.strictEqual(said(views[1].events, 'go').length, 0, 'a follower still draws the deleted message');
    assert.deepStrictEqual(said(views[2].events, 'fix it').map((e) => !!e.queued), [false]);
    assert.strictEqual(said(views[2].events, 'go').length, 0);
  });
}

// ---- P3: the same words sent again ------------------------------------------------

const RESEND = [
  user(0, 'start'),
  asst(1, 'working'),
  q('enqueue', 5.2, 'continue'),
  q('popAll', 20, 'continue'),
  asst(50, 'done'),
  user(300, 'continue'),
  asst(310, 'continuing as asked'),
];

test('P3 deleted, then the same words sent while idle: drawn once, as sent, where it was sent', () => {
  const r = readTranscript(write(RESEND));
  assert.deepStrictEqual(texts(r.events), ['start', 'working', 'done', 'continue', 'continuing as asked'],
    `drawn: ${JSON.stringify(r.events)}`);
  assert.deepStrictEqual(said(r.events, 'continue').map((e) => [!!e.queued, e.ts]), [[false, S0 + 300]]);
  for (const cut of [[3, 7], [4, 7], [3, 4, 6, 7]]) {
    const { views } = follow(RESEND, cut);
    const last = views[views.length - 1].events;
    assert.deepStrictEqual(said(last, 'continue').map((e) => [!!e.queued, e.ts]), [[false, S0 + 300]],
      `polled at ${cut}: ${JSON.stringify(last)}`);
  }
  // A page of history that ends just above the pull: it holds the enqueue and
  // not the pull, which the page below it has.
  const file = write(RESEND);
  const tail = readTranscript(file, { offset: offsetOf(RESEND, 3) });
  const older = readTranscript(file, { until: offsetOf(RESEND, 3) });
  assert.strictEqual(said(older.events, 'continue').length, 0, 'the page above drew the pulled copy');
  assert.strictEqual(said(prepend(tail, older).events, 'continue').length, 1);
});

test('P3 a drain after the delete never delivers the pulled copy, nor eats the next send as its echo', () => {
  const note = '<task-notification>\n<task-id>b1</task-id>\n<status>completed</status>\n<summary>Background command "sleep" completed (exit code 0)</summary>\n</task-notification>';
  const recs = [
    user(0, 'start'),
    asst(1, 'working'),
    q('enqueue', 5.2, 'continue'),
    q('popAll', 20, 'continue'),
    q('enqueue', 25, note),
    asst(30, 'done'),
    q('dequeue', 40),
    { ...user(40.1, note), origin: { kind: 'task-notification' } },
    asst(41, 'the sleep finished'),
    user(300, 'continue'),
    asst(310, 'continuing as asked'),
  ];
  const r = readTranscript(write(recs));
  assert.deepStrictEqual(said(r.events, 'continue').map((e) => [!!e.queued, e.ts]), [[false, S0 + 300]],
    `drawn: ${JSON.stringify(r.events)}`);
});

// ---- P4: the other waiting message ---------------------------------------------------

test('P4 two waiting, one pulled: the other keeps its badge, its place and its enqueue second', () => {
  const recs = [
    user(0, 'start'),
    asst(1, 'working'),
    q('enqueue', 2.1, 'a'),
    q('enqueue', 5.2, 'b'),
    asst(10, 'still working'),
    q('popOne', 20, 'a'),
  ];
  const before = readTranscript(write(recs.slice(0, 5)));
  const after = readTranscript(write(recs));
  assert.deepStrictEqual(texts(after.events), ['start', 'working', 'still working', 'b']);
  const b0 = said(before.events, 'b')[0];
  const b1 = said(after.events, 'b')[0];
  assert.deepStrictEqual({ ...b1, seq: 0 }, { ...b0, seq: 0 }, 'the survivor changed');
  assert.strictEqual(b1.ts, S0 + 5);

  const { views, pages } = follow(recs, [5, 6]);
  assert.deepStrictEqual(pages[1].pulledQueued, ['a']);
  assert.deepStrictEqual(said(views[1].events, 'b').map((e) => [e.queued, e.ts]), [[true, S0 + 5]]);
  assert.strictEqual(said(views[1].events, 'a').length, 0);
});

test('P4 twins, one pulled: the copy left is the one the queue still holds, so it keeps its pairing', () => {
  const recs = [
    user(0, 'start'),
    q('enqueue', 2.1, 'ok'),
    q('enqueue', 5.2, 'ok'),
    q('popOne', 20, 'ok'),
  ];
  const r = readTranscript(write(recs));
  let s = null;
  for (const rec of recs) s = cc.apply(s, rec);
  const left = cc.wire(s, {}).items;
  assert.strictEqual(left.length, 1);
  assert.deepStrictEqual(said(r.events, 'ok').map((e) => [e.queued, e.ts]), [[true, Math.floor(left[0].at / 1000)]],
    'the copy drawn is not the message still waiting');
});

// ---- the other pulls ----------------------------------------------------------------

test('popOne and a remove that discards (cancel, rewind) take the copy out; a delivering remove does not', () => {
  for (const [op, extra] of [['popOne', {}], ['remove', { reason: 'cleared_on_cancel' }], ['remove', { reason: 'rewound' }]]) {
    const recs = [user(0, 'start'), q('enqueue', 2, 'x'), q(op, 10, 'x', extra), asst(12, 'ok')];
    const r = readTranscript(write(recs));
    assert.strictEqual(said(r.events, 'x').length, 0, `${op} ${JSON.stringify(extra)} left the message drawn`);
    const { pages, views } = follow(recs, [2, 4]);
    assert.deepStrictEqual(pages[1].pulledQueued, ['x'], `${op} ${JSON.stringify(extra)}`);
    assert.deepStrictEqual(pages[1].deliveredQueued, []);
    assert.strictEqual(said(views[1].events, 'x').length, 0);
    // A cold read that never saw the enqueue draws nothing for it either.
    assert.strictEqual(said(readTranscript(write(recs.slice(2))).events, 'x').length, 0);
  }
  for (const extra of [{}, { reason: 'absorbed_mid_turn' }, { reason: 'delivered_as_tool_result' }]) {
    const recs = [user(0, 'start'), q('enqueue', 2, 'x'), q('remove', 10, 'x', extra), asst(12, 'ok')];
    const r = readTranscript(write(recs));
    assert.deepStrictEqual(said(r.events, 'x').map((e) => !!e.queued), [false], `remove ${JSON.stringify(extra)} is a delivery`);
    const { pages } = follow(recs, [2, 4]);
    assert.deepStrictEqual(pages[1].deliveredQueued, ['x']);
    assert.ok(!('pulledQueued' in pages[1]));
    assert.strictEqual(said(readTranscript(write(recs.slice(2))).events, 'x').length, 1, 'an orphaned delivery is still drawn');
  }
});

test('a resumed page reports only the person\'s own messages as pulled, and nothing when nothing was pulled', () => {
  const note = '<task-notification>\n<task-id>b2</task-id>\n<status>completed</status>\n</task-notification>';
  const recs = [user(0, 'start'), q('enqueue', 2, note), q('enqueue', 3, 'mine'), q('remove', 9, note, { reason: 'cleared_on_cancel' }), q('popAll', 10, 'mine')];
  const { pages } = follow(recs, [3, 5]);
  assert.deepStrictEqual(pages[1].pulledQueued, ['mine']);
  const quiet = follow([user(0, 'start'), asst(1, 'hi'), user(5, 'more'), asst(6, 'sure')], [2, 4]);
  assert.ok(!('pulledQueued' in quiet.pages[1]), 'a page with no pull grew a field');
});

// ---- P5: the real 2.1.322 records ------------------------------------------------------

test('P5 the real 2.1.322 queue records: the two messages Up pulled are never drawn, the drained one is', () => {
  const fixture = path.join(__dirname, 'fixtures', 'transcripts', 'queue-operations-2.1.322.jsonl');
  const r = readTranscript(fixture);
  const users = r.events.filter((e) => e.kind === 'user');
  assert.deepStrictEqual(users.map((e) => [e.text, !!e.queued]), [['queued two: say banana', false]],
    `drawn: ${JSON.stringify(r.events)}`);
  assert.strictEqual(r.events.filter((e) => e.kind === 'system').length, 1, 'the notification is one note');
});

// ---- P6: what a pull costs ------------------------------------------------------------

test('P6 a pull costs no read a delivery at the same place does not', () => {
  // `popAll` and `remove` are the same length, so the two files are byte for
  // byte the same size and every window lands on the same records.
  const pulled = longSession((s) => [q('popAll', s + 1, 'go'), ...Array.from({ length: 6 }, (_, i) => asst(s + 2 + i, `final ${i}`))]);
  const removed = longSession((s) => [q('remove', s + 1, 'go'), ...Array.from({ length: 6 }, (_, i) => asst(s + 2 + i, `final ${i}`))]);
  const fp = write(pulled);
  const fr = write(removed);
  assert.strictEqual(fs.statSync(fp).size, fs.statSync(fr).size);
  const realRead = fs.readSync;
  let bytes = 0;
  fs.readSync = function counted(...args) { const got = realRead.apply(this, args); bytes += got; return got; };
  const cost = (fn) => { bytes = 0; fn(); return bytes; };
  try {
    for (const [name, read] of [
      ['a cold tail', (f) => readTranscript(f)],
      ['a resumed poll', (f) => readTranscript(f, { offset: offsetOf(pulled, 303) })],
      ['a page of history above the pull', (f) => readTranscript(f, { until: offsetOf(pulled, 310) })],
    ]) {
      const p = cost(() => read(fp));
      const d = cost(() => read(fr));
      assert.ok(p <= d, `${name}: ${p} bytes read for a pull against ${d} for a delivery`);
    }
  } finally {
    fs.readSync = realRead;
  }
});
