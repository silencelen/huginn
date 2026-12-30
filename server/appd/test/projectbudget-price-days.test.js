'use strict';
// Hostile check of G5 step 3 fix round 1 (be7b6f30), finding 3.
//
// Item 2 of the order: "a price-table change re-prices only this week's
// tokens, consistently — no hidden spend, no spend that did not happen". The
// ledger keeps this week's tokens under pricing.bucketKey(model, ts) — a key
// whose RATE ERA was decided by the table in force when the record was READ.
// lib/pricing.js records a price change exactly that way: the card becomes the
// new price and an era (RATE_ERAS) keeps the old one for tokens spent before
// the change. So tokens read before the daemon learns of a change sit under the
// plain model key, and after the upgrade they are priced at the NEW card — not
// at the era the current table assigns them (which the dashboard, walking the
// transcript again, does use). Spend that did not happen (a rise), or hidden
// spend (a cut), for the rest of the week.
//
// The table before the change is simulated by taking the real sonnet-5 era out
// of RATE_ERAS for one look, then putting it back (the upgraded daemon). Real
// files in a scratch folder; no daemon, no network.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const pricing = require('../lib/pricing');
const b = require('../lib/projectbudget');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix3-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

const MODEL = 'claude-sonnet-5';
let n = 0;
function rec(at, output) {
  return `${JSON.stringify({
    type: 'assistant', requestId: `r${++n}`, uuid: `u-${n}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model: MODEL, content: [{ type: 'text', text: 'x' }],
      usage: { input_tokens: 0, output_tokens: output, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}

async function lookAt(ledger, c, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const r = await b.readConversation(b.convOf(carried, c.key), { key: c.key, file: c.file, weekStart }, { pause: async () => {} });
  return b.budgetStep(carried, [r], { now, weeklyUsd: 100 });   // the real price table
}

test('a price change the daemon learns mid-week prices the week\'s earlier tokens at the rate the current table gives them', async () => {
  const dir = path.join(tmp, 'p');
  fs.mkdirSync(dir, { recursive: true });
  const c = { key: 'sid-price', file: path.join(dir, 'sid-price.jsonl') };
  const W0 = Date.parse('2026-08-28T00:00:00Z');
  const spent = Date.parse('2026-08-30T12:00:00Z');   // before the sonnet-5 change of 2026-09-01
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, c, W0);
  fs.appendFileSync(c.file, rec(spent, 1_000_000));

  // The daemon before the change was in its table: no era for sonnet-5.
  const at = pricing.RATE_ERAS.findIndex((e) => e.era === 'sonnet-5-intro');
  assert.ok(at >= 0, 'the real era is in the table');
  const [era] = pricing.RATE_ERAS.splice(at, 1);
  try {
    s = await lookAt(s.ledger, c, spent + 3600_000);
  } finally {
    pricing.RATE_ERAS.splice(at, 0, era);   // upgraded: the change is in the table
  }
  s = await lookAt(s.ledger, c, spent + 7200_000);

  // What the table in force says those tokens cost (the dashboard's own keying).
  const want = pricing.priceTokens({ [pricing.bucketKey(MODEL, Math.floor(spent / 1000))]: { output: 1_000_000 } }).usd;
  assert.equal(want, 10, 'sonnet-5 output before 2026-09-01 is $10 per million');
  assert.equal(s.spentUsd, want, 'the week\'s spend at the current table');
});

// ---- fix round 2, item 2: tokens kept by model and UTC day; each day priced at READ time

const { sessionOverview, resetCache } = require('../lib/sessiongraph');

/** One call of [model] (none at all when null) at [at], [output] tokens out. */
function call(at, output, model = MODEL) {
  const message = {
    role: 'assistant', content: [{ type: 'text', text: 'x' }],
    usage: { input_tokens: 0, output_tokens: output, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
  };
  if (model !== null) message.model = model;
  return `${JSON.stringify({ type: 'assistant', requestId: `r${++n}`, uuid: `u-${n}`, timestamp: new Date(at).toISOString(), message })}\n`;
}

function fresh(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  const c = { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
  fs.writeFileSync(c.file, '');
  return c;
}

test('an era taken out of the table after the read is not kept by the ledger: the day prices as the dashboard prices it now', async () => {
  const c = fresh('era-gone');
  const W0 = Date.parse('2026-08-28T00:00:00Z');
  const spent = Date.parse('2026-08-30T12:00:00Z');
  let s = await lookAt(null, c, W0);
  fs.appendFileSync(c.file, call(spent, 1_000_000));
  s = await lookAt(s.ledger, c, spent + 3600_000);   // read with the era in the table
  assert.equal(s.spentUsd, 10);
  const at = pricing.RATE_ERAS.findIndex((e) => e.era === 'sonnet-5-intro');
  const [era] = pricing.RATE_ERAS.splice(at, 1);
  try {
    s = await lookAt(s.ledger, c, spent + 7200_000);
    const want = pricing.priceTokens({ [pricing.bucketKey(MODEL, Math.floor(spent / 1000))]: { output: 1_000_000 } }).usd;
    assert.equal(want, 15, 'with no era, sonnet-5 output is the card\'s $15 per million');
    assert.equal(s.spentUsd, want);
  } finally {
    pricing.RATE_ERAS.splice(at, 0, era);
  }
});

test('a week across an era\'s end is priced exactly as the dashboard prices the same records', async () => {
  const c = fresh('boundary');
  const W0 = Date.parse('2026-08-29T00:00:00Z');
  let s = await lookAt(null, c, W0);
  fs.appendFileSync(c.file, call(Date.parse('2026-08-31T23:59:59Z'), 1_000_000)
    + call(Date.parse('2026-09-01T00:00:01Z'), 1_000_000)
    + call(Date.parse('2026-09-02T08:00:00Z'), 300_000, 'claude-opus-5'));
  s = await lookAt(s.ledger, c, Date.parse('2026-09-03T00:00:00Z'));
  resetCache();
  const dash = sessionOverview(c.file, c.key).totals.estCost.usd;
  assert.equal(dash, 10 + 15 + 7.5, 'the dashboard: the era\'s day, the card\'s day, and opus');
  assert.equal(s.spentUsd, dash);
});

test('a key that names no day (a ledger written before this round) is priced as it stands', () => {
  const T = Date.parse('2026-10-01T00:00:00Z');
  const l = { v: 2, start: T, figure: null, said: [], seq: 1, convs: { c: { files: {}, week: { 'claude-opus-5': { output: 1_000_000 } } } } };
  const v = b.budgetStep(l, null, { now: T + 1, weeklyUsd: 100 });
  assert.equal(v.spentUsd, 25);
});

// ---- fix round 2, item 7: use the table cannot price is said, never silently $0

test('a model the table does not price makes the week `unpriced`: its tokens cost $0 and the week says so', async () => {
  const c = fresh('unpriced');
  const W0 = Date.parse('2026-10-05T00:00:00Z');
  let s = await lookAt(null, c, W0);
  assert.equal(s.unpriced, false, 'nothing spent: nothing unpriced');
  fs.appendFileSync(c.file, call(W0 + 1000, 1_000_000, 'claude-opus-5'));
  s = await lookAt(s.ledger, c, W0 + 2000);
  assert.deepEqual([s.spentUsd, s.unpriced], [25, false]);
  fs.appendFileSync(c.file, call(W0 + 3000, 1_000_000, 'mystery-model-9'));
  s = await lookAt(s.ledger, c, W0 + 4000);
  assert.deepEqual([s.spentUsd, s.unpriced], [25, true], 'counted as nothing, and said');
  const view = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: W0 + 5000, weeklyUsd: 100 });
  assert.deepEqual([view.spentUsd, view.unpriced], [25, true], 'the dashboard\'s view says it too');
  // A call with no model at all is the dashboard's `unknown`: unpriced as well.
  const d = fresh('no-model');
  let t = await lookAt(null, d, W0);
  fs.appendFileSync(d.file, call(W0 + 1000, 500, null));
  t = await lookAt(t.ledger, d, W0 + 2000);
  assert.deepEqual([t.spentUsd, t.unpriced], [0, true]);
  // Next week the unpriced call is history: nothing of this week is unpriced.
  s = await lookAt(s.ledger, c, W0 + b.WEEK_MS + 1);
  assert.deepEqual([s.spentUsd, s.unpriced], [0, false]);
});

test('Haiku 5.5: each request at the rate of its own prompt; one kept before that was told apart, at the lower one', async () => {
  const c = { key: 'sid-long', file: path.join(tmp, 'sid-long.jsonl') };
  const at = Date.parse('2026-12-08T12:00:00Z');
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, c, at);
  const haiku = (read) => rec(at + 1000, 1_000_000).replace(MODEL, 'claude-haiku-5-5').replace('"cache_read_input_tokens":0', `"cache_read_input_tokens":${read}`);
  fs.appendFileSync(c.file, haiku(100_000) + haiku(100_001));
  s = await lookAt(s.ledger, c, at + 2000);
  assert.equal(s.spentUsd, 3.01, '0.50 and 2.50, and a cent of cache');
  const old = JSON.parse(JSON.stringify(s.ledger));
  old.convs['sid-long'].week = { 'claude-haiku-5-5 2026-12-08': { output: 2_000_000 } };
  assert.equal((await lookAt(old, c, at + 3000)).spentUsd, 1);
});
