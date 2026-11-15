'use strict';
// G5 step 3 fix round 5 (1): a `partial` conversation that no look lists any
// more (its member removed from the project, its folder gone) gave up its mark
// only to a read that held nothing back, a read that never came: `incomplete`
// stayed true for good. At the week's turn the mark now goes on with a
// conversation only while the look still lists it; one no longer listed that
// holds nothing of the week that begins is let go, mark and all. One that holds
// some (filed ahead for that week) is kept for that spend, without the mark.
// A view (no look) lists nothing, so it lets nothing go.
//
// The first test is the re-check of 22be4c76, attack (d), as the checker wrote it.
//
// Real files in a scratch folder; prices injected; no daemon.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const b = require('../lib/projectbudget');

const T0 = 1_760_000_000_000;
const WEEK = 7 * 24 * 3600 * 1000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix4-1-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));
const cents = (m) => Object.values(m).reduce((a, t) => a + (t.output || 0), 0) / 100;

test('a partial conversation no longer listed does not hold `incomplete` over the turn', async () => {
  const dir = path.join(tmp, 'p');
  fs.mkdirSync(path.join(dir, 'sid-a'), { recursive: true });
  const file = path.join(dir, 'sid-a.jsonl');
  fs.writeFileSync(file, '');
  fs.symlinkSync('subagents', path.join(dir, 'sid-a', 'subagents')); // ELOOP: skipped
  const look = async (ledger, members, now) => {
    const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
    const weekStart = b.weekOf(carried, now);
    const reads = [];
    for (const m of members) reads.push(await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart }, { pause: async () => {} }));
    return b.budgetStep(carried, reads, { now, weeklyUsd: 10, price: cents });
  };
  let s = await look(null, [{ key: 'sid-a', file }], T0);
  assert.equal(s.incomplete, true);
  // the member is gone from the project: later looks list nobody
  s = await look(s.ledger, [], T0 + 1000);
  s = await look(s.ledger, [], T0 + WEEK + 5000);
  s = await look(s.ledger, [], T0 + 2 * WEEK + 5000);
  assert.equal(s.incomplete, false, 'two turns later nothing is listed, yet the figure is still flagged incomplete');
});

// ---------------------------------------------------------------- the builder's attacks

const rec = (id, at) => `${JSON.stringify({ type: 'assistant', requestId: id, uuid: `u-${id}`, timestamp: new Date(at).toISOString(),
  message: { model: 'claude-haiku-4-5', usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 } } })}\n`;

/** A conversation whose agents' folder never lists (a link to itself: ELOOP), with [body] as its transcript. */
function held(name, body) {
  const dir = path.join(tmp, name);
  const key = `sid-${name}`;
  fs.mkdirSync(path.join(dir, key), { recursive: true });
  fs.symlinkSync('subagents', path.join(dir, key, 'subagents'));
  const file = path.join(dir, `${key}.jsonl`);
  fs.writeFileSync(file, body);
  return { key, file };
}

async function lookAt(ledger, members, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const m of members) {
    reads.push(await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart, now }, { pause: async () => {} }));
  }
  return b.budgetStep(carried, reads, { now, weeklyUsd: 10, price: cents });
}
const begun = (at) => b.budgetStep(null, [], { now: at, weeklyUsd: 10, price: cents }).ledger;

test('in the week it was read, a conversation no longer listed keeps its mark: that week\'s figure may lack what it held back', async () => {
  const c = held('mid-week', rec('m1', T0 + 1000));
  let s = await lookAt(begun(T0), [c], T0 + 2000);
  assert.deepEqual([s.spentUsd, s.incomplete], [1, true]);
  s = await lookAt(s.ledger, [], T0 + 3000);
  assert.deepEqual([s.spentUsd, s.incomplete], [1, true]);
  s = await lookAt(s.ledger, [], T0 + WEEK + 10);
  assert.deepEqual([s.spentUsd, s.incomplete, b.convOf(s.ledger, c.key)], [0, false, null], 'let go at the turn, mark and all');
});

test('one no longer listed that holds spend of the week that begins is kept for that spend, without its mark', async () => {
  // a call stamped past the week's end, read before it: filed ahead, for the week that begins
  const c = held('ahead', rec('a1', T0 + WEEK + 1000));
  let s = await lookAt(begun(T0), [c], T0 + WEEK - 5000);
  assert.deepEqual([s.spentUsd, s.incomplete], [0, true]);
  const before = s.ledger;
  s = await lookAt(before, [], T0 + WEEK + 5000);
  assert.deepEqual([s.spentUsd, s.incomplete], [1, false], 'its spend counts in the week it falls in; no look lists it to tell its problem');
  assert.equal(b.convOf(s.ledger, c.key).partial, undefined);
  // A view at the same moment lists nothing, so it lets nothing go and keeps the mark.
  const view = b.budgetStep(JSON.parse(JSON.stringify(before)), null, { now: T0 + WEEK + 5000, weeklyUsd: 10, price: cents });
  assert.deepEqual([view.spentUsd, view.incomplete], [1, true]);
  // Next turn: nothing of that week is in it any more, and it is let go.
  s = await lookAt(s.ledger, [], T0 + 2 * WEEK + 5000);
  assert.deepEqual([s.spentUsd, s.incomplete, b.convOf(s.ledger, c.key)], [0, false, null]);
});

test('one the look lists but cannot read at the turn (its transcript not found) keeps nothing held back: listed, read as gone', async () => {
  const c = held('gone-at-turn', rec('g1', T0 + 1000));
  let s = await lookAt(begun(T0), [c], T0 + 2000);
  assert.equal(s.incomplete, true);
  fs.rmSync(c.file);
  s = await lookAt(s.ledger, [c], T0 + WEEK + 10);
  assert.equal(s.incomplete, false, 'its transcript gone at the turn: nothing of it can be read, nor held back');
});
