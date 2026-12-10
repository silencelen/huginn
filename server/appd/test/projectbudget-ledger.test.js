'use strict';
// The soft budget's ledger keeps TOKENS, read incrementally (lib/projectbudget.js,
// G5 step 3 fix round 1). Per conversation it holds where its transcripts were
// read to (offset and identity) and this week's tokens by model; every look
// reads only the bytes after the offset, files each record by its TIMESTAMP
// (before the week's start is history), and the week's spend is those tokens
// priced at read time with the price table in force.
//
// Real files in a scratch folder; prices injected (no network); no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const b = require('../lib/projectbudget');

const DAY = 24 * 3600 * 1000;
const W = b.WEEK_MS;
const T0 = 1_760_000_000_000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pbledger-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;

let n = 0;
/** One API call as a transcript line, written at [at] (ms); [id] shared means one call written twice. */
function rec(at, { id = `r${++n}`, output = 100, model = 'claude-opus-5', cacheRead = 0 } = {}) {
  return `${JSON.stringify({
    type: 'assistant', requestId: id, uuid: `u-${++n}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model, content: [{ type: 'text', text: 'x' }],
      usage: { input_tokens: 0, output_tokens: output, cache_read_input_tokens: cacheRead, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}
const userLine = (at) => `${JSON.stringify({ type: 'user', timestamp: new Date(at).toISOString(), message: { role: 'user', content: 'go' } })}\n`;

function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}

/** One look over [members] ({key, file}): read, then step; the ledger goes through JSON, as on disk. */
async function lookAt(ledger, members, now, { weeklyUsd = 10, price = cents } = {}) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  let bytes = 0;
  for (const m of members) {
    const r = await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart }, { pause: async () => {} });
    bytes += r.bytes;
    reads.push(r);
  }
  return { ...b.budgetStep(carried, reads, { now, weeklyUsd, price }), bytes };
}

test('records are filed by their timestamps: what was written before the week began is history', async () => {
  const c = conv('history');
  fs.writeFileSync(c.file, rec(T0 - 2 * DAY) + rec(T0 - DAY) + userLine(T0 - DAY) + rec(T0 - 1000));
  let s = await lookAt(null, [c], T0);
  assert.equal(s.weekStart, T0);
  assert.equal(s.spentUsd, 0, 'a long history is not this week\'s spend');
  fs.appendFileSync(c.file, rec(T0 + 3600_000) + rec(T0 + 7200_000));
  s = await lookAt(s.ledger, [c], T0 + 3 * 3600_000);
  assert.equal(s.spentUsd, 2);
  assert.equal(s.percent, 20);
});

test('spend while no look ran is filed by timestamp: a three-week gap does not fire 100% on the first look', async () => {
  const c = conv('gap');
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, [c], T0);
  s = await lookAt(s.ledger, [c], T0 + DAY);
  assert.equal(s.spentUsd, 0);
  // Nothing looked for three weeks; the member spent $30 then, and $4 this week.
  let lines = '';
  for (let i = 0; i < 10; i++) lines += rec(T0 + 2 * DAY + i * 1000) + rec(T0 + W + DAY + i * 1000) + rec(T0 + 2 * W + DAY + i * 1000);
  for (let i = 0; i < 4; i++) lines += rec(T0 + 3 * W + DAY + i * 1000);
  fs.appendFileSync(c.file, lines);
  s = await lookAt(s.ledger, [c], T0 + 3 * W + 2 * DAY);
  assert.equal(s.weekStart, T0 + 3 * W, 'the week keeps its cadence');
  assert.equal(s.spentUsd, 4, 'only this week\'s records count');
  assert.deepEqual(s.crossed, [], '40% is no threshold');
});

test('a rollover keeps each conversation\'s offset: the next week reads only what is new', async () => {
  const c = conv('roll');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + DAY) + rec(T0 + 2 * DAY));
  s = await lookAt(s.ledger, [c], T0 + 3 * DAY);
  assert.equal(s.spentUsd, 2);
  const size = fs.statSync(c.file).size;
  s = await lookAt(s.ledger, [c], T0 + W + 1);
  assert.equal(s.weekStart, T0 + W);
  assert.equal(s.spentUsd, 0, 'last week\'s records are not this week\'s');
  assert.equal(s.bytes, 0, 'nothing new, nothing read');
  assert.equal(b.convOf(s.ledger, c.key).files['.'].off, size, 'the offset went on past the rollover');
  fs.appendFileSync(c.file, rec(T0 + W + 3600_000));
  s = await lookAt(s.ledger, [c], T0 + W + 7200_000);
  assert.equal(s.spentUsd, 1);
  assert.equal(s.bytes, fs.statSync(c.file).size - size, 'only the new record was read');
});

test('a sweep reads only new bytes, however many members (30, past the dashboard\'s cache of 24)', async () => {
  const members = [];
  for (let i = 0; i < 30; i++) {
    const c = conv(`many-${i}`);
    let lines = '';
    for (let j = 0; j < 40; j++) lines += rec(T0 - DAY + j * 1000, { cacheRead: 100_000 });
    fs.writeFileSync(c.file, lines);
    members.push(c);
  }
  const total = members.reduce((a, c) => a + fs.statSync(c.file).size, 0);
  // A spy on the reads themselves: every byte asked of the disk is counted, whatever the reader says, and whichever
  // way it reads: `fs.readSync`, or `read()` on a handle from `fs.promises.open`. (Restated 2026-12-09, when the
  // budget's walk moved its reads off the loop: this test pinned the bytes read, not the synchronous call.)
  const realRead = fs.readSync;
  const realOpen = fs.promises.open;
  let spied = 0;
  fs.readSync = function spy(fd, buf, off, len, pos) { const got = realRead.call(fs, fd, buf, off, len, pos); spied += got; return got; };
  fs.promises.open = async function spyOpen(...a) {
    const fh = await realOpen.apply(this, a);
    const realHandleRead = fh.read;
    fh.read = async function spyRead() { const r = await realHandleRead.apply(fh, arguments); spied += r.bytesRead; return r; };
    return fh;
  };
  try {
    let s = await lookAt(null, members, T0);
    assert.ok(s.bytes <= total && spied <= total, `the first sight reads each transcript at most once (${s.bytes}, ${spied} of ${total})`);
    spied = 0;
    s = await lookAt(s.ledger, members, T0 + 60_000);
    assert.equal(s.bytes, 0, 'a quiet minute costs no read');
    assert.equal(spied, 0, 'not a byte read from the disk');
    for (let i = 0; i < 3; i++) s = await lookAt(s.ledger, members, T0 + (i + 2) * 60_000);
    assert.equal(spied, 0, 'however many looks');
    let added = 0;
    for (const c of [members[0], members[17], members[29]]) {
      const line = rec(T0 + 3600_000);
      fs.appendFileSync(c.file, line);
      added += Buffer.byteLength(line);
    }
    spied = 0;
    s = await lookAt(s.ledger, members, T0 + 7200_000);
    assert.equal(s.bytes, added, 'the sweep\'s cost is the new bytes');
    assert.equal(spied, added, 'and the disk agrees');
    assert.equal(s.spentUsd, 3);
  } finally { fs.readSync = realRead; fs.promises.open = realOpen; }
});

test('a price-table change re-prices this week\'s tokens, all of them and only them', async () => {
  const c = conv('prices');
  fs.writeFileSync(c.file, rec(T0 - DAY, { output: 5000 }));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + DAY, { output: 100 }) + rec(T0 + DAY + 1, { output: 200 }));
  const seen = [];
  const priceA = (m) => { seen.push(JSON.parse(JSON.stringify(m))); return cents(m); };
  const priceB = (m) => cents(m) * 2.5;
  s = await lookAt(s.ledger, [c], T0 + 2 * DAY, { price: priceA });
  assert.equal(s.spentUsd, 3);
  const priced = Object.values(seen[seen.length - 1]).reduce((a, t) => a + t.output, 0);
  assert.equal(priced, 300, 'the price table sees this week\'s tokens, never the history');
  // The table changes; nothing new is spent: the same tokens at the new prices, not a mix.
  s = await lookAt(s.ledger, [c], T0 + 2 * DAY + 1, { price: priceB });
  assert.equal(s.spentUsd, 7.5, 'no spend hidden, none invented');
  assert.deepEqual(s.crossed, [50], 'the dearer table puts the same tokens past 50%');
  const view = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + 2 * DAY + 2, weeklyUsd: 10, price: priceB });
  assert.equal(view.spentUsd, 7.5, 'the dashboard prices the same tokens the same way');
  fs.appendFileSync(c.file, rec(T0 + 2 * DAY + 5, { output: 100 }));
  s = await lookAt(s.ledger, [c], T0 + 2 * DAY + 10, { price: priceB });
  assert.equal(s.spentUsd, 10);
  assert.deepEqual(s.crossed, [80, 100]);
  // Back to the first table: the same tokens, priced as they are now.
  s = await lookAt(s.ledger, [c], T0 + 2 * DAY + 11, { price: priceA });
  assert.equal(s.spentUsd, 4);
  // The real table: the units it prices are kept by model, and price as the dashboard's estimate.
  const real = await lookAt(s.ledger, [c], T0 + 2 * DAY + 12, { price: b.priceUsd });
  assert.ok(Math.abs(real.spentUsd - Math.round((400 * 25 / 1e6) * 100) / 100) < 1e-9, `${real.spentUsd}`);
});

test('a changed transcript identity restarts the offset at 0; what it held up to the newest record seen is not new', async () => {
  const c = conv('ident');
  const first = rec(T0 - DAY);
  const base = first + rec(T0 + 1000) + rec(T0 + 2000);
  fs.writeFileSync(c.file, first);
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, base.slice(first.length));
  s = await lookAt(s.ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  // Another file at the path (a copy, a restore): the same records and one more.
  const tmpFile = `${c.file}.new`;
  fs.writeFileSync(tmpFile, base + rec(T0 + 5000));
  fs.renameSync(tmpFile, c.file);
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.equal(s.spentUsd, 3, 'the copy\'s old records are not counted twice; its new one is');
  assert.equal(b.convOf(s.ledger, c.key).files['.'].off, fs.statSync(c.file).size);
  // A file that SHRANK: its old records are history, nothing this week's is lost, and what follows counts.
  fs.writeFileSync(c.file, rec(T0 - DAY));
  s = await lookAt(s.ledger, [c], T0 + 7000);
  assert.equal(s.spentUsd, 3, 'no spend taken back');
  fs.appendFileSync(c.file, rec(T0 + 8000));
  s = await lookAt(s.ledger, [c], T0 + 9000);
  assert.equal(s.spentUsd, 4);
});

test('one API call written across two looks is counted once; a half-written line waits for its end', async () => {
  const c = conv('straddle');
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 1000, { id: 'req-split' }));
  s = await lookAt(s.ledger, [c], T0 + 2000);
  assert.equal(s.spentUsd, 1);
  fs.appendFileSync(c.file, userLine(T0 + 2500) + rec(T0 + 3000, { id: 'req-split' }));
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 1, 'the same requestId, the same call');
  const line = rec(T0 + 5000);
  fs.appendFileSync(c.file, line.slice(0, 40));
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.equal(s.spentUsd, 1, 'half a record is not read as one, nor skipped');
  fs.appendFileSync(c.file, line.slice(40));
  s = await lookAt(s.ledger, [c], T0 + 7000);
  assert.equal(s.spentUsd, 2);
});

test('an agent\'s transcript counts for its conversation, read from its own offset', async () => {
  const c = conv('agents');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  const agent = path.join(dir, 'agent-a1.jsonl');
  fs.writeFileSync(agent, rec(T0 + 1000, { model: 'claude-haiku-4-5' }) + rec(T0 + 2000, { model: 'claude-haiku-4-5' }));
  s = await lookAt(s.ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  const size = fs.statSync(agent).size;
  fs.appendFileSync(agent, rec(T0 + 4000, { model: 'claude-haiku-4-5' }));
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.equal(s.spentUsd, 3);
  assert.equal(s.bytes, fs.statSync(agent).size - size);
});

test('a member that left keeps its spend for the week; back, it reads on from its offset', async () => {
  const a = conv('stay');
  const w = conv('leave');
  fs.writeFileSync(a.file, '');
  fs.writeFileSync(w.file, '');
  let s = await lookAt(null, [a, w], T0);
  fs.appendFileSync(w.file, rec(T0 + 1000) + rec(T0 + 2000));
  s = await lookAt(s.ledger, [a, w], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  fs.appendFileSync(w.file, rec(T0 + 4000));   // spent while it was out of the record
  s = await lookAt(s.ledger, [a], T0 + 5000);
  assert.equal(s.spentUsd, 2, 'still counted while it is gone');
  s = await lookAt(s.ledger, [a, w], T0 + 6000);   // a reopen or a restore on its own conversation
  assert.equal(s.spentUsd, 3, 'one entry: what it spent meanwhile counts once');
  s = await lookAt(s.ledger, [a], T0 + W + 1);
  assert.equal(b.convOf(s.ledger, w.key), null, 'gone when a new week begins without it');
});

test('a damaged ledger is mended or read as none, never as spend, and never counts a record twice', async () => {
  const c = conv('damaged');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 1000) + rec(T0 + 2000));
  s = await lookAt(s.ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  const bad = JSON.parse(JSON.stringify(s.ledger));
  const entry = b.convOf(bad, c.key);
  assert.ok(entry, 'the conversation is in the ledger');
  // Its offset is junk: the whole entry goes, and the transcript is read again by timestamp.
  const raw = bad.convs[c.key];
  raw.files['.'].off = 'far';
  s = await lookAt(bad, [c], T0 + 4000);
  assert.equal(s.spentUsd, 2, 'read again from the start, each record once');
  for (const junk of [{}, { v: 2 }, { v: 2, start: 'x' }, [], 'x', 7, { v: 2, start: T0, convs: [], said: null },
    { v: 1, start: T0, base: { c: 1 }, last: { c: 9 }, said: [] }]) {
    const j = b.budgetStep(junk, [], { now: T0 + 5000, weeklyUsd: 10, price: cents });
    assert.equal(j.spentUsd, 0, JSON.stringify(junk));
    assert.deepEqual(j.crossed, [], JSON.stringify(junk));
  }
  const tokens = JSON.parse(JSON.stringify(s.ledger));
  tokens.convs[c.key].week = { 'claude-opus-5': { output: -5, input: 'lots' }, __proto__x: 4 };
  tokens.said = ['50', 999, 80];
  const m = b.budgetStep(tokens, null, { now: T0 + 6000, weeklyUsd: 10, price: cents });
  assert.equal(m.spentUsd, 0, 'junk tokens are no spend');
  assert.deepEqual(m.ledger.said, [80], 'only real thresholds are kept');
});
