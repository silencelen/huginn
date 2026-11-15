'use strict';
// A budget whose figure changes mid-week (lib/projectbudget.js). First written
// by the hostile check of G5 step 3 (as check-s3-1): a PATCH to a new figure
// kept what was said of the OLD one, so the owner who raised $10 to $100 after
// the 100% alert was never told when the project reached $100.
//
// The rule: thresholds are judged against the figure in force. After a change,
// every threshold the spend has not crossed under the NEW figure is armed
// again; one the spend has already crossed under it stays as it was (said or
// not). A look that finds spend past thresholds not yet said says them in one
// line and one push (the daemon says once per look, with the higher).

const { test } = require('node:test');
const assert = require('node:assert');
const b = require('../lib/projectbudget');

const DAY = 24 * 3600 * 1000;
const T0 = 1_760_000_000_000;
// One output token is one cent, so the figures below read as dollars.
const price = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;

/** One look that adds [usd] of this week's spend to conversation [key]; the ledger goes through JSON, as on disk. */
function look(ledger, usd, now, weeklyUsd, key = 'c') {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const week = usd ? { 'claude-opus-5': { output: Math.round(usd * 100) } } : {};
  return b.budgetStep(carried, [{ key, weekStart, files: {}, week }], { now, weeklyUsd, price });
}

test('a budget raised mid-week says its own 50/80/100% (what was said of the old figure does not silence them)', () => {
  let s = look(null, 0, T0, 10);
  s = look(s.ledger, 10, T0 + DAY, 10);
  assert.deepEqual(s.crossed, [50, 80, 100], '$10 of $10: all three said');
  // The owner raises the budget to $100 (a new figure: the week is kept).
  s = look(s.ledger, 0, T0 + DAY + 60_000, 100);
  assert.equal(s.percent, 10);
  assert.deepEqual(s.crossed, []);
  s = look(s.ledger, 90, T0 + 3 * DAY, 100);
  assert.equal(s.percent, 100, '$100 of the new $100');
  assert.deepEqual(s.crossed, [50, 80, 100], 'the new budget reached: the owner and the lead are told');
});

test('a raise re-arms only what the spend has not crossed under the new figure', () => {
  let s = look(null, 0, T0, 10);
  s = look(s.ledger, 9, T0 + DAY, 10);
  assert.deepEqual(s.crossed, [50, 80]);
  s = look(s.ledger, 0, T0 + DAY + 1, 15);   // $9 of $15 is 60%: 50 still crossed, 80 armed again
  assert.equal(s.percent, 60);
  assert.deepEqual(s.crossed, [], '50% was said, and the spend is past it under the new figure too');
  s = look(s.ledger, 3, T0 + DAY + 2, 15);
  assert.deepEqual(s.crossed, [80], '$12 of $15');
  s = look(s.ledger, 3, T0 + DAY + 3, 15);
  assert.deepEqual(s.crossed, [100], '$15 of $15');
});

test('a raise in the same look as new spend is judged from the spend before it, so nothing is silenced', () => {
  let s = look(null, 0, T0, 10);
  s = look(s.ledger, 10, T0 + DAY, 10);
  assert.deepEqual(s.crossed, [50, 80, 100]);
  s = look(s.ledger, 50, T0 + DAY + 1, 100);   // raised to $100 while $50 more was spent
  assert.equal(s.percent, 60);
  assert.deepEqual(s.crossed, [50], '$60 of the new $100: its 50% is said');
});

test('a cut that puts the spend past thresholds not yet said says them in that one look', () => {
  let s = look(null, 0, T0, 100);
  s = look(s.ledger, 45, T0 + DAY, 100);
  assert.deepEqual(s.crossed, []);
  s = look(s.ledger, 0, T0 + DAY + 1, 50);   // $45 of $50
  assert.equal(s.percent, 90);
  assert.deepEqual(s.crossed, [50, 80], 'both in one look: one line and one push, with the higher');
  s = look(s.ledger, 0, T0 + DAY + 2, 50);
  assert.deepEqual(s.crossed, [], 'and never again that week');
  s = look(s.ledger, 5, T0 + DAY + 3, 50);
  assert.deepEqual(s.crossed, [100]);
});

test('a cut past thresholds already said says only the one not yet said', () => {
  let s = look(null, 0, T0, 100);
  s = look(s.ledger, 85, T0 + DAY, 100);
  assert.deepEqual(s.crossed, [50, 80]);
  s = look(s.ledger, 0, T0 + DAY + 1, 50);   // $85 of $50
  assert.equal(s.percent, 170);
  assert.deepEqual(s.crossed, [100]);
});

test('the same figure, looked at again, changes nothing; a figure set back is judged as a new one', () => {
  let s = look(null, 0, T0, 10);
  s = look(s.ledger, 10, T0 + DAY, 10);
  for (let i = 1; i <= 3; i++) {
    s = look(s.ledger, 0, T0 + DAY + i, 10);
    assert.deepEqual(s.crossed, [], 'the figure in force is the one it was judged against');
  }
  s = look(s.ledger, 0, T0 + DAY + 10, 100);   // raised: all three armed again ($10 is 10%)
  s = look(s.ledger, 0, T0 + DAY + 11, 10);    // set back: $10 of $10 again, not yet said under it
  assert.deepEqual(s.crossed, [50, 80, 100], 'said once more, in one line and one push');
});

test('the dashboard view never re-arms or says anything', () => {
  let s = look(null, 0, T0, 10);
  s = look(s.ledger, 10, T0 + DAY, 10);
  const v = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + DAY + 1, weeklyUsd: 100, price });
  assert.equal(v.percent, 10);
  assert.deepEqual(v.crossed, []);
  assert.deepEqual(v.ledger.said, [50, 80, 100], 'the view judges nothing');
});
