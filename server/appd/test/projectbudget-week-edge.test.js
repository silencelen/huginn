'use strict';
// Hostile check of G5 step 3 fix round 1 (be7b6f30), finding 1.
//
// checkBudget takes its clock (nowMs) and the week it files against
// (weekOf(ledger, nowMs)) BEFORE it reads; readConversation then reads every
// member up to the size its stat sees, so a record written after the clock was
// taken is read in this look too. When the week ends between the clock and the
// stat, that record's timestamp is in the NEW week, but readFile has no upper
// bound (only `at < weekStart` is history): it is added to the OLD week, the
// offset moves past it, and the next look's rollover empties the week and keeps
// the offset. The record never counts in the week its timestamp falls in.
//
// Real files in a scratch folder; prices injected; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const b = require('../lib/projectbudget');

const DAY = 24 * 3600 * 1000;
const W = b.WEEK_MS;
const T0 = 1_760_000_000_000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix1-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;

let n = 0;
function rec(at, { id = `r${++n}`, output = 100, model = 'claude-opus-5' } = {}) {
  return `${JSON.stringify({
    type: 'assistant', requestId: id, uuid: `u-${++n}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model, content: [{ type: 'text', text: 'x' }],
      usage: { input_tokens: 0, output_tokens: output, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}

function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}

/** One look as checkBudget makes it: clock and week first, then the reads, then the step. */
async function lookAt(ledger, members, now, { weeklyUsd = 10, price = cents } = {}) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const m of members) {
    reads.push(await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart, now }, { pause: async () => {} }));
  }
  return b.budgetStep(carried, reads, { now, weeklyUsd, price });
}

test('a record written just after the week ended, read by a look whose clock was taken just before, counts in the new week', async () => {
  const c = conv('edge');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);                    // the week begins at T0
  assert.equal(s.weekStart, T0);
  // The look's clock reads T0 + W - 1 (one ms before the week ends); by the time
  // it stats this member a call has been written at T0 + W + 500.
  fs.appendFileSync(c.file, rec(T0 + W + 500));
  s = await lookAt(s.ledger, [c], T0 + W - 1);
  // The next look, a minute into the new week.
  s = await lookAt(s.ledger, [c], T0 + W + 60_000);
  assert.equal(s.weekStart, T0 + W);
  assert.equal(s.spentUsd, 1, 'the call at T0+W+500 is the new week\'s spend: it was filed in the old week and lost');
});

// ---- fix round 2, item 3: each record in the week its own timestamp falls in

test('a call filed ahead is never the old week\'s; the view of the next week shows it, and the next week says its thresholds', async () => {
  const c = conv('ahead');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0, { weeklyUsd: 1 });
  fs.appendFileSync(c.file, rec(T0 + 1000, { output: 40 }) + rec(T0 + W + 500));
  s = await lookAt(s.ledger, [c], T0 + W - 1, { weeklyUsd: 1 });
  assert.equal(s.spentUsd, 0.4, 'only the call inside the week is the old week\'s');
  assert.deepEqual(s.crossed, [], '40% of the old week, not 140%');
  // The dashboard's view (no look, nothing written) a minute into the next week.
  const view = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + W + 60_000, weeklyUsd: 1, price: cents });
  assert.deepEqual([view.weekStart, view.spentUsd, view.percent], [T0 + W, 1, 100]);
  // The next look (through JSON, as a restart reads it) begins the week with that call, says it once.
  s = await lookAt(s.ledger, [c], T0 + W + 60_000, { weeklyUsd: 1 });
  assert.deepEqual([s.weekStart, s.spentUsd, s.crossed], [T0 + W, 1, [50, 80, 100]]);
  s = await lookAt(s.ledger, [c], T0 + W + 120_000, { weeklyUsd: 1 });
  assert.deepEqual([s.spentUsd, s.crossed], [1, []], 'once');
});

test('a call filed ahead is history when the next look comes weeks later', async () => {
  const c = conv('gap');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + W + 500));
  s = await lookAt(s.ledger, [c], T0 + W - 1);
  s = await lookAt(s.ledger, [c], T0 + 3 * W + 1);
  assert.equal(s.weekStart, T0 + 3 * W);
  assert.equal(s.spentUsd, 0, 'its week (T0+W) is long past: not this week\'s');
  const v = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + 3 * W + 2, weeklyUsd: 10, price: cents });
  assert.equal(v.spentUsd, 0);
});

// Fix round 3, item 3: a call stamped more than a day ahead of the look's clock (a host clock that
// jumped) is filed as of the look; it no longer waits in `later` for a far week.
test('a call two weeks ahead of the look is filed as of the look: this week, once', async () => {
  const c = conv('far');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 2 * W + 10));
  s = await lookAt(s.ledger, [c], T0 + 1000);
  assert.equal(s.spentUsd, 1, 'more than a day ahead of the look: as of the look');
  assert.deepEqual(Object.keys(b.convOf(s.ledger, c.key).later), [], 'nothing kept for a far week');
  s = await lookAt(s.ledger, [c], T0 + W + 1);
  assert.deepEqual([s.weekStart, s.spentUsd], [T0 + W, 0], 'the next week: it was the week before\'s');
  s = await lookAt(s.ledger, [c], T0 + 2 * W + 20);
  assert.deepEqual([s.weekStart, s.spentUsd], [T0 + 2 * W, 0], 'never again in the week its stamp names');
});

test('more than a day ahead is filed as of the look; a day ahead or less, by its own time', async () => {
  const c = conv('day-ahead');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  const look = T0 + W - 1;
  fs.appendFileSync(c.file, rec(look + DAY) + rec(look + DAY + 1, { output: 40 }));
  s = await lookAt(s.ledger, [c], look);
  assert.equal(s.spentUsd, 0.4, 'the one past a day ahead, as of the look: this week');
  assert.ok(b.convOf(s.ledger, c.key).files['.'].hw <= look, 'hw is never past the look\'s time');
  s = await lookAt(s.ledger, [c], T0 + W + 1000);
  assert.equal(s.spentUsd, 1, 'the one a day ahead, in the week it falls in');
});

test('a jumped stamp sets no floor past the look: a call written after the clock came back counts, also read again from byte 0', async () => {
  const c = conv('jump-floor');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 365 * DAY));
  s = await lookAt(s.ledger, [c], T0 + 1000);
  assert.equal(s.spentUsd, 1);
  assert.ok(b.convOf(s.ledger, c.key).files['.'].hw <= T0 + 1000, 'hw is never past the look\'s time');
  // The clock is back: a call at T0 + 2000; then the file is another one (restored by the cleanup: a new inode).
  fs.appendFileSync(c.file, rec(T0 + 2000));
  s = await lookAt(s.ledger, [c], T0 + 2500);
  assert.equal(s.spentUsd, 2, 'not hidden behind the jumped stamp');
  fs.appendFileSync(c.file, rec(T0 + 3000));
  fs.writeFileSync(`${c.file}.new`, fs.readFileSync(c.file));
  fs.renameSync(`${c.file}.new`, c.file);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 3, 'read again from byte 0: the new call counts, and nothing counts twice');
  s = await lookAt(s.ledger, [c], T0 + W + 1);
  assert.equal(s.spentUsd, 0, 'and the next week holds none of it');
});

test('a floor a clock jump left in a ledger is brought back to the look\'s time', async () => {
  const c = conv('old-hw');
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 1000));
  s = await lookAt(s.ledger, [c], T0 + 2000);
  const l = JSON.parse(JSON.stringify(s.ledger));
  l.convs[c.key].files['.'].hw = T0 + 300 * DAY;   // as a jumped stamp left it before this rule
  s = await lookAt(l, [c], T0 + 3000);
  assert.ok(b.convOf(s.ledger, c.key).files['.'].hw <= T0 + 3000);
  fs.appendFileSync(c.file, rec(T0 + 4000));
  fs.writeFileSync(`${c.file}.new`, fs.readFileSync(c.file));
  fs.renameSync(`${c.file}.new`, c.file);
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.equal(s.spentUsd, 2, 'the call after the look is not skipped');
});

test('a far week a ledger holds (filed before this rule) does not keep a conversation forever', () => {
  const l = b.emptyLedger(T0);
  l.convs['sid-old'] = {
    files: { '.': { path: '/claude/projects/s/sid-old.jsonl', node: '1:2', off: 10, hw: T0 + 1000, recent: [] } },
    week: {},
    later: { [String(T0 + W)]: { 'claude-opus-5 2025-10-16': { output: 40 } }, [String(T0 + 40 * W)]: { 'claude-opus-5 2026-07-16': { output: 100 } } },
  };
  assert.deepEqual(Object.keys(b.convOf(l, 'sid-old').later), [String(T0 + W)], 'only the next week is one a look files into');
  let s = b.budgetStep(JSON.parse(JSON.stringify(l)), [], { now: T0 + W + 1, weeklyUsd: 10, price: cents });
  assert.equal(s.spentUsd, 0.4);
  s = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), [], { now: T0 + 2 * W + 1, weeklyUsd: 10, price: cents });
  assert.equal(b.convOf(s.ledger, 'sid-old'), null, 'not seen, nothing of this week or later: let go');
});

test('a gone agent whose entry never saw a timestamp (hw null) is let go like the others', async () => {
  const c = conv('null-hw');
  fs.writeFileSync(c.file, rec(T0 + 1000));
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  const agent = path.join(dir, 'agent-a1.jsonl');
  fs.writeFileSync(agent, '{"type":"user","message":{"role":"user","content":"go"}}\n');
  let s = await lookAt(null, [c], T0);
  assert.equal(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'].hw, null);
  fs.unlinkSync(agent);
  s = await lookAt(s.ledger, [c], T0 + 2000);
  assert.equal(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'], undefined, 'nothing it held is this week\'s');
  // Nor does such an entry keep an ended conversation in a ledger pruned to its cap.
  const l = b.emptyLedger(T0);
  l.convs.blank = { files: { '.': { path: '/claude/projects/s/blank.jsonl', node: '1:1', off: 5, hw: null, recent: [] } }, week: {}, later: {} };
  l.convs.live = { files: { '.': { path: '/claude/projects/s/live.jsonl', node: '1:3', off: 5, hw: T0 + 1, recent: [] } }, week: { 'claude-opus-5 2025-10-09': { output: 1 } }, later: {} };
  const text = b.ledgerText(l, Buffer.byteLength(JSON.stringify(l)) - 1);
  assert.deepEqual(Object.keys(JSON.parse(text).convs), ['live']);
});

test('a member that leaves at the boundary keeps the next week\'s call it was read with', async () => {
  const a = conv('stays');
  const g = conv('goes');
  fs.writeFileSync(a.file, '');
  fs.writeFileSync(g.file, '');
  let s = await lookAt(null, [a, g], T0);
  fs.appendFileSync(g.file, rec(T0 + W + 100));
  s = await lookAt(s.ledger, [a, g], T0 + W - 1);
  s = await lookAt(s.ledger, [a], T0 + W + 60_000);   // g left the record before the rollover look
  assert.equal(s.spentUsd, 1, 'never lost with the old week');
  s = await lookAt(s.ledger, [a, g], T0 + W + 120_000);   // back on its own conversation
  assert.equal(s.spentUsd, 1, 'and never counted twice');
});
