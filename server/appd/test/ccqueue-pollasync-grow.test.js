'use strict';
// QueueTracker.pollAsync when the transcript grows by more than the cold lookback while the
// list's look is reading it: with another look moving the name meanwhile (nothing it read is
// undone), without one (the replay answers as of its stat and the next look reads on), and a
// file rewritten smaller under the look (answered as poll() answers it). pollAsync's open is held
// with a gated fs (QueueTracker takes `fs`), as in ccqueue-pollasync-race.test.js.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');

const SID = '00000000-0000-4000-8000-0000000000f9';
const LOOKBACK = 2048;
const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
function scratchFile() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'ccq-grow-'));
  dirs.push(d);
  return path.join(d, 't.jsonl');
}

let clock = Date.parse('2026-12-01T10:00:00.000Z');
const now = () => clock;
const line = (o) => `${JSON.stringify(o)}\n`;
function rec(operation, content) {
  clock += 7;
  return line({ type: 'queue-operation', operation, timestamp: new Date(clock).toISOString(), sessionId: SID, ...(content === undefined ? {} : { content }) });
}
function pad(n) {
  clock += 3;
  return line({ type: 'assistant', timestamp: new Date(clock).toISOString(), message: { role: 'assistant', content: [{ type: 'text', text: 'p'.repeat(n) }] } });
}
const look = (w) => [w && w.items ? w.items.map((i) => i.text) : null, w && w.certain];

/** The real fs, with pollAsync's `promises.open` held until released. */
function gatedOpen() {
  const held = [];
  return {
    held,
    release: () => { for (const r of held.splice(0)) r(); },
    impl: {
      statSync: fs.statSync, openSync: fs.openSync, readSync: fs.readSync, closeSync: fs.closeSync,
      promises: {
        stat: (p) => fs.promises.stat(p),
        open: (...a) => new Promise((res) => held.push(() => res(fs.promises.open(...a)))),
      },
    },
  };
}
async function untilHeld(g) {
  for (let i = 0; i < 2000 && !g.held.length; i++) await new Promise((r) => setImmediate(r));
  assert.ok(g.held.length, 'pollAsync never reached its open');
}

/** Trackers that each read one queued message from the first byte, the file then grown past the lookback. */
function started(trackers) {
  const st = { transcript: scratchFile(), sessionId: SID, state: 'running', stateSinceMs: clock };
  fs.writeFileSync(st.transcript, rec('enqueue', 'keep me'));
  for (const t of trackers) assert.deepStrictEqual(look(t.poll('s', st)), [['keep me'], true]);
  fs.appendFileSync(st.transcript, pad(LOOKBACK + 1000));
  for (const t of trackers) assert.deepStrictEqual(look(t.poll('s', st)), [['keep me'], true], 'precondition');
  return st;
}

test('a file grown by more than the lookback before and during the read, a sync look meanwhile: nothing it read is undone', async () => {
  const g = gatedOpen();
  const tracker = new cq.QueueTracker({ fs: g.impl, coldLookback: LOOKBACK, now });
  const st = started([tracker]);
  fs.appendFileSync(st.transcript, pad(LOOKBACK + 300));   // past the lookback since the last look
  const listed = tracker.pollAsync('s', st);                // stat S1, held at its open
  await untilHeld(g);
  fs.appendFileSync(st.transcript, pad(LOOKBACK + 700));   // past the lookback again, during the read
  assert.deepStrictEqual(look(tracker.poll('s', st)), [['keep me'], true], "/screen's sync look");
  g.release();
  assert.deepStrictEqual([look(await listed), look(tracker.poll('s', st))], [[['keep me'], true], [['keep me'], true]],
    'the list look over the older stat reset the queue the sync look had read');
});

test('guard: grown by more than the lookback during the read, no other look: answered as of its stat, the next look reads on', async () => {
  const g = gatedOpen();
  const a = new cq.QueueTracker({ fs: g.impl, coldLookback: LOOKBACK, now });
  const b = new cq.QueueTracker({ coldLookback: LOOKBACK, now });
  const st = started([a, b]);
  fs.appendFileSync(st.transcript, rec('enqueue', 'second') + pad(200));
  const listed = a.pollAsync('s', st);
  await untilHeld(g);
  const wb = b.poll('s', st);   // the sync answer over the same bytes
  fs.appendFileSync(st.transcript, pad(LOOKBACK + 900) + rec('dequeue') + pad(LOOKBACK + 100));
  g.release();
  const wa = await listed;
  assert.deepStrictEqual(wa, wb);
  assert.deepStrictEqual(look(wa), [['keep me', 'second'], true]);
  assert.deepStrictEqual([a.poll('s', st), look(a.poll('s', st))], [b.poll('s', st), [['second'], true]]);
});

test('guard: a file rewritten smaller under the look (same file, same session) is answered as poll() answers it', async () => {
  const a = new cq.QueueTracker({ coldLookback: LOOKBACK, now });
  const b = new cq.QueueTracker({ coldLookback: LOOKBACK, now });
  const st = started([a, b]);
  fs.writeFileSync(st.transcript, rec('enqueue', 'after'));
  const wa = await a.pollAsync('s', st);
  const wb = b.poll('s', st);
  assert.deepStrictEqual(wa, wb);
  assert.deepStrictEqual(look(wa), [['after'], true]);
  assert.deepStrictEqual(a.poll('s', st), b.poll('s', st));
});
