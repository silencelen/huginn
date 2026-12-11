'use strict';
// Checks of two Train L changes, read hostile:
//  - the pump's hold when a session's birth time is let go of during every gate read: it is
//    journaled once however many passes it lasts, the queue is armed to look again each time,
//    and once the birth stays, each send is typed once, on a gate read with no tmux ask between
//    it and the paste, nothing dropped and nothing typed twice;
//  - the person index parsed in pieces with yields between them: a file that grows, shrinks or is
//    replaced while a scan is yielded, a record longer than a piece, and a second caller during a
//    yield give the same messages, offsets and counts as one whole parse of what is on disk.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `pump-draft-confirm-${process.pid}-`));
const CLAUDE = path.join(ROOT, 'claude');   // a scratch Claude dir, never the real one
fs.mkdirSync(CLAUDE);
Object.assign(process.env, { HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE });
// The transcripts below are several MB each: on /dev/shm where there is one.
const BIG = fs.mkdtempSync(path.join(fs.existsSync('/dev/shm') ? '/dev/shm' : os.tmpdir(),
  `pump-draft-confirm-${process.pid}-`));

const { lift } = require('./appd-lift');
const typing = require('../lib/typing');
const PI = require('../lib/personindex');

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
after(() => {
  fs.rmSync(ROOT, { recursive: true, force: true });
  fs.rmSync(BIG, { recursive: true, force: true });
});

// ------------------------------------------------------------------ the pump

const GATE = {
  idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: null, paneSide: false, starting: false,
  composer: true, shell: false, shellMode: false, sessionState: { state: 'idle' }, transcript: null,
};
const T1 = 1700000000;   // tmux's birth time of the session the sends were queued for

/**
 * pumpQueue over one queue of automated sends to `name`, each queued for the session born T1. Every
 * tmux ask stamps the birth; `box.duringGate(box)` runs inside each gate read. Every paste records
 * how many tmux asks had been made when the gate read it was typed on began, and at the paste.
 */
function pump(sends, { duringGate = () => { } } = {}) {
  const name = 'p';
  const box = {
    name, pane: { holds: '' }, sessionBorn: new Map(), typed: [], settled: [], logs: [],
    asks: 0, gates: 0, armed: 0, gateAsks: null, duringGate,
  };
  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  box.q = q;
  sends.forEach((s, i) => q.entries.push({
    id: `e${i}`, kind: 'text', at: Date.now(), automated: true, submit: true, born: T1,
    settle: (r) => box.settled.push({ text: s.text, ...r }), ...s,
  }));
  const { fns } = lift(['pumpQueue', 'failSend', 'failQueued'], {
    log: (l) => { box.logs.push(String(l)); }, typing, queueFor: () => q, sendQueues: new Map([[name, q]]),
    sessionBorn: box.sessionBorn,
    sessionExists: async () => {
      box.asks++;
      await new Promise((r) => setImmediate(r));
      box.sessionBorn.set(name, T1);
      return true;
    },
    checkGates: async () => {
      box.gates++;
      const asks = box.asks;
      const holds = box.pane.holds;   // the capture
      await new Promise((r) => setImmediate(r));
      box.duringGate(box);
      box.gateAsks = asks;
      return { ...GATE, composerHolds: holds, composerEmpty: holds === '', lines: [`> ${holds}`] };
    },
    armQueueTimer: () => { box.armed++; }, unmarkedHeld: new Map(), draftHeld: new Set(),
    humanSpokeSince: async () => false, familyProbe: null, queuedRenameOvertaken: async () => null,
    lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3000,
    EMPTY_BOX_WAIT_MS: 60000, EMPTY_BOX_GAVE_UP: 'gave up', EMPTY_BOX_RENAME_GAVE_UP: 'gave up',
    deliveryShownUp: () => true, noteOwnPrompt: () => { }, transcriptSize: () => null, noteTypedSend: () => { },
    noteIntoDraft: () => { }, clearIntoDraft: () => { }, unseenDelivery: new Map(),
    sendTextToPane: async (n, text) => {
      box.typed.push({ text, gateAsks: box.gateAsks, asks: box.asks });
      return { ok: true, submitted: true };
    },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  box.run = () => fns.pumpQueue(name).then(() => null, (e) => e);
  return box;
}
const heldLines = (box) => box.logs.filter((l) => /birth time was let go of while the gate was read, twice/.test(l)).length;

test('pump (guard): the birth let go of during every gate read for two passes: held, journaled once, armed each pass; then each send typed once on a gate read after its last tmux ask', async () => {
  const h = pump([{ text: 'a plain automated line' }, { text: '/soft-end', bareCaret: true }], {
    duringGate: (box) => { box.sessionBorn.delete(box.name); },
  });
  for (const pass of [1, 2]) {
    assert.equal(await h.run(), null);
    assert.deepEqual(h.typed, [], `pass ${pass}: typed on a gate read made before tmux was asked again`);
    assert.deepEqual(h.settled, [], `pass ${pass}: a held send was settled`);
    assert.deepEqual(h.q.entries.map((e) => e.text), ['a plain automated line', '/soft-end'], `pass ${pass}: a send went missing`);
    assert.equal(h.armed, pass, `pass ${pass}: the queue was not armed to look again`);
    assert.equal(heldLines(h), 1, `pass ${pass}: the hold is journaled once, not once a pass`);
  }
  assert.equal(h.gates, 4, 'one more round and then the hold, on each pass');
  // From now on the birth stays: the hold ends on the next pass.
  h.duringGate = () => { };
  assert.equal(await h.run(), null);
  assert.deepEqual(h.typed.map((t) => t.text), ['a plain automated line', '/soft-end'], 'not each typed once, in order');
  for (const t of h.typed) assert.equal(t.asks, t.gateAsks, `${t.text}: tmux was asked between its gate read and its paste`);
  assert.deepEqual(h.settled.map((s) => [s.text, s.delivered]), [['a plain automated line', true], ['/soft-end', true]]);
  assert.equal(h.q.entries.length, 0);
  await h.run();
  assert.equal(h.typed.length, 2, 'typed twice');
  assert.equal(heldLines(h), 1);
});

// ------------------------------------------------------------ the person index

let clock = Date.parse('2026-01-01T00:00:00.000Z');
const ts = () => new Date(clock += 1000).toISOString();
const rec = (o) => `${JSON.stringify({ parentUuid: 'p', isSidechain: false, ...o })}\n`;
const human = (text) => rec({ type: 'user', timestamp: ts(), message: { role: 'user', content: text }, origin: { kind: 'human' } });
const reply = (text) => rec({ type: 'assistant', timestamp: ts(), message: { role: 'assistant', content: [{ type: 'text', text }] } });

/**
 * About `mb` MB of the person's messages between replies (ASCII, so a character is a byte); the
 * 41st message is longer than a parse piece. `people`: each message's record start, end and preview;
 * `ends`: where every record ends.
 */
function body(tag, mb) {
  const parts = [];
  const people = [];
  const ends = [];
  let at = 0;
  for (let i = 0; at < mb * 1024 * 1024; i++) {
    const text = i === 40 ? `${tag} long ${i} ${'x'.repeat(300 * 1024)}` : `${tag} message ${i} ${'y'.repeat((i * 37) % 900)}`;
    const h = human(text);
    people.push({ at, end: at + h.length, text: PI.preview(text) });
    parts.push(h);
    at += h.length;
    ends.push(at);
    const r = reply(`${tag} reply ${i} ${'z'.repeat(500 + ((i * 53) % 2500))}`);
    parts.push(r);
    at += r.length;
    ends.push(at);
  }
  return { text: parts.join(''), people, ends };
}
const strip = (r) => r.messages.map(({ at, text }) => ({ at, text }));
const want = (people, upTo = Infinity, shift = 0) => people.filter((p) => p.end <= upTo).map((p) => ({ at: p.at + shift, text: p.text }));
const track = (p) => { let done = false; p.then(() => { done = true; }, () => { done = true; }); return () => done; };
/** Waits until the scan of `file` has begun its parse, and is still going. */
async function midParse(file, done) {
  for (let n = 0; n < 200000; n++) {
    const s = PI.personIndexStats(file);
    if (s && s.parsed > 0) break;
    await new Promise((r) => setImmediate(r));
  }
  assert.ok((PI.personIndexStats(file) || {}).parsed > 0, `${file}: the scan never began its parse`);
  assert.equal(done(), false, `${file}: the scan ended before anything changed`);
}
/** One whole parse of `text`, uninterrupted, in a file of its own. */
async function whole(name, text) {
  const f = path.join(BIG, name);
  fs.writeFileSync(f, text);
  return PI.personIndex(f);
}

test('person index (guard): grown, shrunk or replaced while a scan is yielded, a record past a piece, a second caller in a yield: the same messages, offsets and counts as one whole parse', async () => {
  const A = body('a', 5);
  const B = body('b', 1);
  const C = body('c', 5);

  // Grows during a yield, and a second caller comes in that yield.
  const g = path.join(BIG, 'grow.jsonl');
  fs.writeFileSync(g, A.text);
  const g1 = PI.personIndex(g);
  await midParse(g, track(g1));
  fs.appendFileSync(g, B.text);
  const g2 = PI.personIndex(g);
  const [rg1, rg2] = await Promise.all([g1, g2]);
  assert.deepStrictEqual(rg2, rg1, 'the caller in the yield got another answer');
  assert.equal(PI.personIndexStats(g).scans, 1, 'two scans of one file overlapped');
  assert.equal(rg1.size, A.text.length, 'the scan read past the size it began at');
  assert.deepStrictEqual(strip(rg1), want(A.people));
  const rg3 = await PI.personIndex(g);
  assert.equal(PI.personIndexStats(g).bytesScanned, B.text.length, 'the next scan did not read just the new bytes');
  assert.deepStrictEqual(rg3, await whole('grow-whole.jsonl', A.text + B.text), 'not one whole parse of the grown file');
  assert.deepStrictEqual(strip(rg3), [...want(A.people), ...want(B.people, Infinity, A.text.length)]);
  assert.equal(rg3.size, A.text.length + B.text.length);
  assert.ok(rg3.messages.some((m) => m.at === A.people[40].at && m.text === A.people[40].text), 'the long record is missing');

  // Shrinks during a yield (cut mid-record).
  const s = path.join(BIG, 'shrink.jsonl');
  fs.writeFileSync(s, A.text);
  const s1 = PI.personIndex(s);
  await midParse(s, track(s1));
  const cut = 3 * 1024 * 1024 + 17;
  fs.truncateSync(s, cut);
  const rs1 = await s1;
  assert.ok(A.ends.includes(rs1.size), `the scan stopped at ${rs1.size}, not at the end of a record`);
  assert.deepStrictEqual(strip(rs1), want(A.people, rs1.size), 'what was read before the cut is not whole records of the file');
  const rs2 = await PI.personIndex(s);
  assert.deepStrictEqual(rs2, await whole('shrink-whole.jsonl', A.text.slice(0, cut)), 'not one whole parse of the shrunk file');
  assert.deepStrictEqual(strip(rs2), want(A.people, cut));

  // Replaced during a yield.
  const x = path.join(BIG, 'replace.jsonl');
  fs.writeFileSync(x, A.text);
  const x1 = PI.personIndex(x);
  await midParse(x, track(x1));
  fs.writeFileSync(`${x}.new`, C.text);
  fs.renameSync(`${x}.new`, x);
  assert.deepStrictEqual(await x1, await whole('a-whole.jsonl', A.text), 'the scan begun on the old file is not its whole parse');
  const rx2 = await PI.personIndex(x);
  assert.deepStrictEqual(rx2, await whole('c-whole.jsonl', C.text), 'not one whole parse of the new file');
  assert.deepStrictEqual(strip(rx2), want(C.people));
});

test('guard: no unhandled rejection anywhere in this file', () => {
  assert.deepEqual(unhandled, []);
});
