'use strict';
// Hostile checks of QueueTracker.pollAsync (the session list's queue read off the event loop).
//
// The contract under test: the replay over the prefetched bytes answers what poll() answers over
// the file, and a look that ran while pollAsync waited (the /screen route's sync poll, or a second
// list call) is never undone: no queued message lost, no proven queue turned uncertain, the
// tracker never moved back. The race tests hold pollAsync at its stat or at its open with a gated
// fs (QueueTracker takes `fs`), so the interleaving is exact rather than hoped for.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');

const SID = '00000000-0000-4000-8000-0000000000f8';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const LOOKBACK = 2048;
const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
function scratchFile() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'ccq-race-'));
  dirs.push(d);
  return path.join(d, 't.jsonl');
}

let clock = T0;
const line = (o) => `${JSON.stringify(o)}\n`;
function rec(operation, content) {
  clock += 7;
  return { type: 'queue-operation', operation, timestamp: new Date(clock).toISOString(), sessionId: SID, ...(content === undefined ? {} : { content }) };
}
/** A transcript line that is no queue record, about `n` bytes of text. */
function pad(n) {
  clock += 3;
  return line({ type: 'assistant', timestamp: new Date(clock).toISOString(), message: { role: 'assistant', content: [{ type: 'text', text: 'p'.repeat(n) }] } });
}
const texts = (w) => (w && w.items ? w.items.map((i) => i.text) : null);

/** The real fs, with pollAsync's `promises.stat` or `promises.open` held until released. */
function gatedFs(on) {
  const held = [];
  const impl = {
    statSync: fs.statSync, openSync: fs.openSync, readSync: fs.readSync, closeSync: fs.closeSync,
    promises: {
      stat(p) {
        const snap = fs.statSync(p);   // the file as it is when the look asks
        return on === 'stat' ? new Promise((res) => held.push(() => res(snap))) : Promise.resolve(snap);
      },
      open(...a) {
        const p = fs.promises.open(...a);
        return on === 'open' ? new Promise((res) => held.push(() => res(p))) : p;
      },
    },
  };
  return { impl, held, release: () => { for (const r of held.splice(0)) r(); } };
}
async function untilHeld(g) {
  for (let i = 0; i < 2000 && !g.held.length; i++) await new Promise((r) => setImmediate(r));
  assert.ok(g.held.length, 'pollAsync never reached its gate');
}

/** A transcript holding one typed message Claude Code still has, past the cold lookback. */
function heldMessageFile(tracker, st) {
  fs.writeFileSync(st.transcript, line(rec('enqueue', 'keep me')));
  let w = tracker.poll('s', st);
  assert.deepStrictEqual(texts(w), ['keep me']);
  assert.equal(w.certain, true, 'read from the first byte: certain');
  fs.appendFileSync(st.transcript, pad(LOOKBACK + 1000));
  w = tracker.poll('s', st);
  assert.deepStrictEqual(texts(w), ['keep me'], 'precondition: still queued after the file passed the lookback');
  assert.equal(w.certain, true);
}

for (const gate of ['stat', 'open']) {
  test(`DEFECT race (list + /screen): a sync poll while pollAsync waits at its ${gate} is undone by the replay`, async () => {
    const g = gatedFs(gate);
    const tracker = new cq.QueueTracker({ fs: g.impl, coldLookback: LOOKBACK });
    const st = { transcript: scratchFile(), sessionId: SID, state: 'running', stateSinceMs: Date.now() };
    heldMessageFile(tracker, st);
    // At the open gate the check after the read only misses a move past when the file grew by more
    // than the lookback since the last look; at the stat gate it misses every one.
    fs.appendFileSync(st.transcript, pad(gate === 'open' ? LOOKBACK + 500 : 200));
    const listLook = tracker.pollAsync('s', st);   // the list's look: stat S1 ...
    await untilHeld(g);
    fs.appendFileSync(st.transcript, pad(200));     // ... Claude appends ...
    const screen = tracker.poll('s', st);            // ... and /screen's sync look reads to S2 > S1
    assert.deepStrictEqual(texts(screen), ['keep me']);
    g.release();
    const listed = await listLook;
    const next = tracker.poll('s', st);
    const problems = [];
    if (JSON.stringify(texts(listed)) !== JSON.stringify(['keep me'])) problems.push(`the list's answer lost the queued message: ${JSON.stringify(texts(listed))}`);
    if (!listed || listed.certain !== true) problems.push(`the list's answer turned uncertain (certain=${listed && listed.certain})`);
    if (JSON.stringify(texts(next)) !== JSON.stringify(['keep me'])) problems.push(`the next sync look lost it too: ${JSON.stringify(texts(next))} (the replay reset the tracker)`);
    if (!next || next.certain !== true) problems.push(`the next sync look is uncertain (certain=${next && next.certain})`);
    assert.deepStrictEqual(problems, [], 'a look that ran meanwhile was undone');
  });
}

test('DEFECT race (two list calls): the later stat answered first, then the earlier one replays over a smaller file', async () => {
  const g = gatedFs('stat');
  const tracker = new cq.QueueTracker({ fs: g.impl, coldLookback: LOOKBACK });
  const st = { transcript: scratchFile(), sessionId: SID, state: 'running', stateSinceMs: Date.now() };
  heldMessageFile(tracker, st);
  fs.appendFileSync(st.transcript, pad(200));
  const a = tracker.pollAsync('s', st);            // client A's list: stat S1, held
  await untilHeld(g);
  const releaseA = g.held.splice(0);
  fs.appendFileSync(st.transcript, pad(200));
  const b = tracker.pollAsync('s', st);            // client B's list: stat S2 > S1
  await untilHeld(g);
  g.release();
  assert.deepStrictEqual(texts(await b), ['keep me']);
  for (const r of releaseA) r();
  const wa = await a;
  const next = tracker.poll('s', st);
  assert.deepStrictEqual([texts(wa), wa && wa.certain, texts(next), next && next.certain],
    [['keep me'], true, ['keep me'], true], 'the earlier list call reset the queue the later one had read');
});

test('guard: with no race, pollAsync answers what poll answers, look after look (seeded; mid-file starts, torn lines, idle looks)', async () => {
  let seed = 20261205;
  const rnd = () => ((seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648);
  const diffs = [];
  for (let round = 0; round < 40; round++) {
    const file = scratchFile();
    fs.writeFileSync(file, '');
    const lookback = 200 + Math.floor(rnd() * 1500);
    const now = () => clock;
    const a = new cq.QueueTracker({ coldLookback: lookback, now });
    const b = new cq.QueueTracker({ coldLookback: lookback, now });
    let torn = '';
    const firstLookAt = Math.floor(rnd() * 6);   // a first look that lands past the lookback: a blind start
    for (let step = 0; step < 30; step++) {
      const r = rnd();
      let chunk;
      if (r < 0.35) chunk = line(rec('enqueue', rnd() < 0.3 ? `<task-notification>n${round}.${step}</task-notification>` : `typed ${round}.${step}`));
      else if (r < 0.5) chunk = line(rec('dequeue'));
      else if (r < 0.55) chunk = line(rec('popAll'));
      else chunk = pad(Math.floor(rnd() * 400));
      chunk = torn + chunk;
      torn = '';
      if (rnd() < 0.2) { const k = 1 + Math.floor(rnd() * (chunk.length - 1)); torn = chunk.slice(k); chunk = chunk.slice(0, k); }
      fs.appendFileSync(file, chunk);
      if (step < firstLookAt) continue;
      const idle = rnd() < 0.3;
      clock += Math.floor(rnd() * 15_000);
      const st = { transcript: file, sessionId: SID, state: idle ? 'idle' : 'running', stateSinceMs: clock - Math.floor(rnd() * 20_000) };
      const wa = await a.pollAsync('s', st);
      const wb = b.poll('s', st);
      if (JSON.stringify(wa) !== JSON.stringify(wb)) diffs.push(`round ${round} step ${step}: async ${JSON.stringify(wa)} sync ${JSON.stringify(wb)}`);
    }
  }
  assert.deepStrictEqual(diffs.slice(0, 5), [], 'the replay answered differently from the sync poll');
});
