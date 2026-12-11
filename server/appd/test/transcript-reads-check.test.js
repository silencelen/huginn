'use strict';

// Hostile check of the off-loop transcript reads (Train L): the pump's human rule now reads the
// transcript off the loop and BEFORE the gate (humanSpokeSince async, asked first in pumpQueue).
// A lifted pumpQueue over one automated send (the harness of loop-reads-fix4), with the real
// humanSpokeSince and its scan; the gate and tmux are stubs. No daemon, no tmux, no port.
//
// FINDING (red while the human rule can type over a person; green on the synchronous scan that
// ran after the gate):
//   F1: a pass whose scan saw the person (and moved its cursor past the record) and that then
//       ended before the drop rules (tmux did not answer the birth check) loses that answer:
//       the next pass scans only the bytes after it and types the send.
//   F2: a person's whole turn that lands while the gate is read (after the scan's read, before
//       the gate's) is seen by neither: the gate sees an idle session, the scan saw nothing.
//   S1: /suggestions on a transcript that grew between two polls: the older size's read that
//       comes back last overwrites the newer size's cache entry, and the next poll asks the API
//       for the newer size a second time (one API call per size no longer holds).
// GUARD (green): a scan whose read has not come back types nothing and drops nothing, and the
// person the read then finds drops the send.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const { SRC, lift } = require('./appd-lift');
const typing = require('../lib/typing');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `transcript-reads-check-${process.pid}-`));
after(() => fs.rmSync(ROOT, { recursive: true, force: true }));

const defined = (name) => [`\nfunction ${name}(`, `\nasync function ${name}(`, `\nconst ${name} = `].some((h) => SRC.includes(h));
const SID = '0e1a0000-0000-4000-8000-0000000000d1';
const ts = (i) => new Date(Date.UTC(2026, 11, 1, 1, 0, 0) + i * 1000).toISOString();
const human = (i, text) => ({ type: 'user', uuid: `h${i}`, timestamp: ts(i), sessionId: SID, origin: { kind: 'human' },
  promptSource: 'typed', message: { role: 'user', content: text } });
const assistant = (i, text) => ({ type: 'assistant', uuid: `a${i}`, timestamp: ts(i), sessionId: SID, requestId: `r${i}`,
  message: { id: `m${i}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text }], stop_reason: 'end_turn',
    usage: { input_tokens: 10, output_tokens: 5, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 } } });
const jl = (recs) => recs.map((r) => `${JSON.stringify(r)}\n`).join('');
/** A person's whole turn: what they typed, and the answer that ended it. */
const personTurn = (i) => jl([human(i, 'wait, do not send anything yet'), assistant(i + 1, 'ok, holding')]);

const GATE = {
  idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: null, paneSide: false, starting: false, composerEmpty: true,
  composerHolds: '', composer: true, shell: false, shellMode: false, sessionState: { state: 'idle' }, transcript: null, lines: ['> '],
};
const T1 = 1700000000;   // tmux's birth time of the session the send was queued for

let files = 0;
/** A transcript that ends on a finished turn. */
function transcript() {
  const file = path.join(ROOT, `t${files++}.jsonl`);
  fs.writeFileSync(file, jl([human(0, 'start the build'), assistant(1, 'started')]));
  return file;
}

/**
 * pumpQueue over one automated send queued at the end of `file`, with the real humanSpokeSince
 * and its scan. `ask(n, box, stamp)` answers the pump's n-th sessionExists (by default tmux says
 * the session is there and its birth is stamped); `duringGate(box)` runs inside each gate read,
 * whose idle is stamped after it; `stubs` replace lifted names.
 */
function pump(file, { ask = null, duringGate = () => { }, stubs = {} } = {}) {
  const name = 'p';
  const box = { name, tmux: { born: T1 }, sessionBorn: new Map(), typed: [], settled: [], asks: 0, gates: 0 };
  const stamp = () => { box.sessionBorn.set(name, box.tmux.born); return true; };
  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  box.q = q;
  q.entries.push({
    id: 'e0', kind: 'text', text: 'automated: the nightly report is ready', at: Date.now() - 2000, automated: true,
    submit: true, born: T1, transcript: file, transcriptAt: fs.statSync(file).size, settle: (r) => box.settled.push(r),
  });
  const names = ['pumpQueue', 'failSend', 'failQueued', 'humanSpokeSince', 'scanOffLoop', 'transcriptSliceAsync', 'transcriptSlice']
    .filter((n) => defined(n) && !(n in stubs));
  const { fns } = lift(names, {
    fs, log: () => { }, typing, queueFor: () => q, sendQueues: new Map([[name, q]]), sessionBorn: box.sessionBorn,
    BG_SCAN_STUCK_MS: 5000, ownPromptTest: () => null, transcriptPath: () => file,
    sessionExists: async () => {
      const n = box.asks++;
      await new Promise((r) => setImmediate(r));
      return ask ? ask(n, box, stamp) : stamp();
    },
    checkGates: async () => {
      box.gates++;
      await new Promise((r) => setImmediate(r));
      duringGate(box);
      return { ...GATE, sessionState: { state: 'idle', ts: Date.now() } };
    },
    armQueueTimer: () => { }, unmarkedHeld: new Map(), draftHeld: new Set(), familyProbe: null,
    queuedRenameOvertaken: () => null, lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3000,
    EMPTY_BOX_WAIT_MS: 60000, EMPTY_BOX_GAVE_UP: 'gave up', EMPTY_BOX_RENAME_GAVE_UP: 'gave up', deliveryShownUp: () => true,
    noteOwnPrompt: () => { }, transcriptSize: () => null, noteTypedSend: () => { }, noteIntoDraft: () => { }, clearIntoDraft: () => { },
    unseenDelivery: new Map(),
    sendTextToPane: async (n, text) => { box.typed.push(text); return { ok: true, submitted: true }; },
    ...stubs,
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  box.run = () => fns.pumpQueue(name).then(() => null, (e) => e);
  return box;
}
const outcomes = (box) => box.settled.map((s) => s.dropped || (s.delivered ? 'delivered' : 'other'));

test('F1 (FINDING when red): a pass that saw the person and then ended before the drop rules (tmux did not answer the birth check) must not lose that; the send is dropped, never typed', async () => {
  const file = transcript();
  const box = pump(file, {
    // 0: the first pass, before its gate; 1: the birth check after its gate let the birth go (tmux silent).
    ask: (n, b, stamp) => (n === 1 ? null : stamp()),
    duringGate: (b) => { if (b.gates === 1) b.sessionBorn.delete(b.name); },
  });
  fs.appendFileSync(file, personTurn(2));   // a person spoke after the send was queued; their turn is over
  assert.equal(await box.run(), null);
  assert.deepEqual(box.typed, [], 'pass 1: tmux did not answer, nothing typed');
  assert.equal(box.q.entries.length, 1, 'pass 1: held, still queued');
  assert.equal(await box.run(), null);
  assert.deepEqual(box.typed, [], 'pass 2 typed the automated send over a person who spoke after it was queued');
  assert.deepEqual(outcomes(box), ['human']);
});

test('F2 (FINDING when red): a person\'s whole turn that lands while the gate is read, after the human rule\'s read, is never typed over; the send is dropped', async () => {
  const file = transcript();
  const box = pump(file, { duringGate: (b) => { if (b.gates === 1) fs.appendFileSync(file, personTurn(2)); } });
  assert.equal(await box.run(), null);
  assert.deepEqual(box.typed, [], 'typed over a person whose turn landed while the gate was read');
  if (box.q.entries.length) assert.equal(await box.run(), null);   // a fix may go round again first
  assert.deepEqual(box.typed, []);
  assert.deepEqual(outcomes(box), ['human']);
});

test('G1 (GUARD): a human scan whose read has not come back types nothing and drops nothing; the person the read then finds drops the send',
  { skip: !defined('scanOffLoop') && 'the scan is synchronous here' }, async () => {
    const file = transcript();
    let release;
    const stuck = new Promise((ok) => { release = ok; });
    let reads = 0;
    const box = pump(file, {
      stubs: {
        BG_SCAN_STUCK_MS: 150,
        transcriptSliceAsync: async (f, from, max) => {
          if (reads++ === 0) await stuck;
          const all = fs.readFileSync(f);
          return { buf: all.subarray(from, from + max), size: all.length, start: from };
        },
      },
    });
    fs.appendFileSync(file, personTurn(2));   // a person spoke after the send was queued; their turn is over
    assert.equal(await box.run(), null);
    assert.deepEqual(box.typed, [], 'typed on an unread human scan');
    assert.deepEqual(box.settled, [], 'settled on an unread human scan');
    assert.equal(box.q.entries.length, 1);
    release();
    await new Promise((r) => setImmediate(r));
    assert.equal(await box.run(), null);
    assert.deepEqual(box.typed, [], 'typed after the late read found the person');
    assert.deepEqual(outcomes(box), ['human']);
    assert.equal(reads, 2, 'the stuck read was waited on, not started again, until it came back');
  });

test('S1 (FINDING when red): /suggestions on a transcript that grew: the older size, read back last, must not take the cache from the newer one, which the API is asked once', async () => {
  const file = path.join(ROOT, 'suggest.jsonl');
  fs.writeFileSync(file, jl([human(0, 'start the build'), assistant(1, 'started')]));
  let release;
  const held = new Promise((ok) => { release = ok; });
  let reads = 0;
  const asked = [];
  const events = (size) => ({ events: [{ size }] });
  const { fns } = lift(['suggestionsFor'], {
    fs, suggestCache: new Map(), log: () => { }, DATA_DIR: ROOT, runStdin: async () => ({ err: new Error('no CLI here') }),
    readTranscript: (p) => events(fs.statSync(p).size),
    readTranscriptTailAsync: async (p, st) => { if (reads++ === 0) await held; return events(st.size); },
    suggestionContext: (evs) => `size ${evs[0].size}`, buildPrompt: (c) => c, parseSuggestions: (s) => [s],
    apiLane: { complete: async (prompt) => { asked.push(prompt); return prompt; } },
  });
  const a = fns.suggestionsFor('s', file);          // a poll whose read is slow
  for (let i = 0; i < 300 && reads + asked.length === 0; i++) await new Promise((r) => setTimeout(r, 10));
  fs.appendFileSync(file, jl([human(2, 'and the tests'), assistant(3, 'running')]));
  const grown = fs.statSync(file).size;
  const b = await fns.suggestionsFor('s', file);    // a poll after the transcript grew, read at once
  release();
  await a;
  const c = await fns.suggestionsFor('s', file);    // a later poll at the same size
  assert.equal(b.forSize, grown);
  assert.equal(c.forSize, grown);
  assert.deepEqual(asked.filter((p) => p === `size ${grown}`), [`size ${grown}`], `asked: ${JSON.stringify(asked)}`);
});
