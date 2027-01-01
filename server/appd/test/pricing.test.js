'use strict';
// The list-price table, and the one thing it is for: turning a pile of counted
// tokens into a dollar figure a person can read on the session overview.
//
// Everything here is arithmetic against a static table, so the tests are exact
// numbers rather than ranges — a rate that drifts should fail loudly, not shift
// a total by a few percent and keep rendering.
//
// The load-bearing cases are the two about HONESTY, because both fail silently:
// a model the table has never seen must not be priced at a neighbouring
// family's rate (a plausible wrong total is worse than a total that says what it
// could not price), and a cache write whose TTL nobody recorded must take the
// CHEAPER of the two candidate rates rather than the one that flatters the
// number.

const { test } = require('node:test');
const assert = require('node:assert');

const { matchFamily, priceTokens, bucketKey, ofPrompt, cardFor, RATES, ERA_RATES, CARD_RATES } = require('../lib/pricing');

/** One model's counted tokens, with everything the accumulator would have set. */
function tokens(t = {}) {
  return {
    input: t.input || 0,
    output: t.output || 0,
    cacheRead: t.cacheRead || 0,
    cacheCreation5m: t.cacheCreation5m || 0,
    cacheCreation1h: t.cacheCreation1h || 0,
    cacheCreationUnsplit: t.cacheCreationUnsplit || 0,
  };
}

const MILLION = 1_000_000;

// ---------------------------------------------------------------- the rates

test('each family prices a million tokens at its published list rate', () => {
  // USD per million, Anthropic first-party list prices as of 2026-09-22.
  const expected = [
    ['claude-fable-5', 10, 50],
    ['claude-opus-5', 5, 25],
    ['claude-sonnet-4-6', 3, 15],
    ['claude-haiku-4-5', 1, 5],
  ];
  for (const [model, inRate, outRate] of expected) {
    assert.equal(priceTokens({ [model]: tokens({ input: MILLION }) }).usd, inRate, `${model} input`);
    assert.equal(priceTokens({ [model]: tokens({ output: MILLION }) }).usd, outRate, `${model} output`);
  }
});

test('the cache rates are DERIVED from the input rate, never a second set of numbers', () => {
  // A base rate that gets corrected while a hand-typed cache rate stays behind
  // is the error that would actually matter here: on a long session cache reads
  // outnumber every other kind of token by an order of magnitude, so the wrong
  // read rate is most of the wrong bill.
  for (const [family, r] of Object.entries(RATES)) {
    assert.equal(r.cacheRead, r.input * 0.1, `${family} cache read is a tenth of input`);
    assert.equal(r.cacheWrite5m, r.input * 1.25, `${family} 5m write is 1.25x input`);
    assert.equal(r.cacheWrite1h, r.input * 2, `${family} 1h write is 2x input`);
  }
  // And through the pricing function, on the family whose arithmetic is easiest
  // to check by eye: opus input is $5/M.
  const opus = (t) => priceTokens({ 'claude-opus-5': tokens(t) }).usd;
  assert.equal(opus({ cacheRead: MILLION }), 0.5);
  assert.equal(opus({ cacheCreation5m: MILLION }), 6.25);
  assert.equal(opus({ cacheCreation1h: MILLION }), 10);
});

// -------------------------------------------------------------- the matching

test('a family is read out of the id, and an id nobody knows is null', () => {
  // Real ids carry date suffixes no table can enumerate, which is why this is a
  // substring match and not a lookup.
  assert.equal(matchFamily('claude-fable-5'), 'fable');
  assert.equal(matchFamily('claude-mythos-5'), 'fable', 'mythos bills as fable');
  assert.equal(matchFamily('claude-opus-5'), 'opus');
  assert.equal(matchFamily('CLAUDE-OPUS-5'), 'opus', 'case is not part of the id');
  assert.equal(matchFamily('claude-sonnet-5'), 'sonnet');
  assert.equal(matchFamily('claude-haiku-4-5-20251001'), 'haiku', 'a dated id is still a haiku');

  assert.equal(matchFamily('<synthetic>'), null, 'the CLI\'s own records are not a model anybody priced');
  assert.equal(matchFamily('qwen3-coder-30b'), null, 'the local tier is not on this table');
  assert.equal(matchFamily(''), null);
  assert.equal(matchFamily(null), null);
  assert.equal(matchFamily(undefined), null);
});

test('an unknown model is REPORTED, never priced at a neighbour\'s rate', () => {
  // The failure this exists for: a new model id lands, gets quietly rounded to
  // the nearest family, and the overview shows a total that is confidently
  // wrong. Counting them separately keeps the estimate answerable — "this is
  // what I could price, and here is what I could not".
  const res = priceTokens({
    'claude-opus-5': tokens({ input: MILLION }),
    'some-new-model-9': tokens({
      input: 10, output: 20, cacheRead: 30, cacheCreation5m: 1, cacheCreation1h: 2, cacheCreationUnsplit: 3,
    }),
  });
  assert.equal(res.usd, 5, 'the unpriced model adds nothing to the dollars');
  assert.equal(res.unpricedTokens, 66, 'every bucket of it is counted, not just input');
  assert.deepEqual(res.byModel.map((r) => r.model), ['claude-opus-5'],
    'and it gets no row, because a row saying $0 would be a claim it was free');
});

// --------------------------------------------------------------- the caching

test('a cache write with no TTL split prices at the CHEAPER 5-minute rate', () => {
  // The two candidates are 1.25x input (5m) and 2x (1h). An estimate put in
  // front of a person should under-state what it cannot evidence, so the
  // unsplit remainder takes the low one — and 5 minutes is also the default
  // TTL, so it is the likelier of the two as well.
  const unsplit = priceTokens({ 'claude-opus-5': tokens({ cacheCreationUnsplit: MILLION }) }).usd;
  assert.equal(unsplit, 6.25, 'the 5-minute rate');
  assert.notEqual(unsplit, 10, 'not the 1-hour rate, which would invent spend nothing recorded');

  // And the split, when it IS recorded, is honoured per half rather than being
  // collapsed into one rate.
  const split = priceTokens({
    'claude-opus-5': tokens({ cacheCreation5m: MILLION, cacheCreation1h: MILLION }),
  }).usd;
  assert.equal(split, 16.25, '6.25 at the 5m rate plus 10 at the 1h rate');
});

// ------------------------------------------------------------- the rate eras
//
// A price is a fact about a MOMENT, and the table above only knows about today.
// CHANGED had an introductory rate — $2/$10 per MTok against the $3/$15
// sticker — and every token spent inside that window was spent at it, whether it
// is priced today or in a year. So a record carries its timestamp to the pricer
// and gets the card that was in force when it was written.
//
// The window is stated in UTC and closes at 2026-09-01T00:00:00Z, which is the
// first sticker-priced second: "through 2026-08-31" is a date, and a date ends
// where the next one begins.

/** A made-up model: no real one has had such a window (fixtures/price-that-changed.js). */
const { MODEL: CHANGED } = require('./fixtures/price-that-changed');

/** Epoch SECONDS, the unit a transcript's timestamps reach the pricer in. */
const at = (iso) => Date.parse(iso) / 1000;
const IN_WINDOW = at('2026-08-30T12:00:00Z');
const BOUNDARY = at('2026-09-01T00:00:00Z');

/** One model's tokens, priced as of a moment. */
function priceAt(model, ts, t) {
  return priceTokens({ [bucketKey(model, ts)]: tokens(t) });
}

test('a record inside the intro window prices at the rate that was in force', () => {
  // The whole point: not a four-day patch that expires with the window, but the
  // permanent answer for tokens that were spent while it was open. A session
  // from August priced next March still bills at what August cost.
  assert.equal(priceAt(CHANGED, IN_WINDOW, { input: MILLION }).usd, 2);
  assert.equal(priceAt(CHANGED, IN_WINDOW, { output: MILLION }).usd, 10);
  assert.notEqual(priceAt(CHANGED, IN_WINDOW, { output: MILLION }).usd, 15,
    'the sticker rate would overstate that model by a third');
  // And the cache rates ride the era's input rate, not the sticker one — on a
  // cache-heavy session that is most of the difference.
  assert.equal(priceAt(CHANGED, IN_WINDOW, { cacheRead: MILLION }).usd, 0.2);
  assert.equal(priceAt(CHANGED, IN_WINDOW, { cacheCreationUnsplit: MILLION }).usd, 2.5);
});

test('the boundary second is the FIRST one at sticker, not the last one at intro', () => {
  // An off-by-one here is a whole day priced wrong and nothing on screen looks
  // different, so both sides of the instant are pinned rather than "a date in
  // September".
  const out = { output: MILLION };
  assert.equal(priceAt(CHANGED, BOUNDARY - 1, out).usd, 10, 'the last intro second');
  assert.equal(priceAt(CHANGED, BOUNDARY, out).usd, 15, 'the first sticker second');
  assert.equal(priceAt(CHANGED, BOUNDARY + 86_400, out).usd, 15, 'and every one after it');
});

test('the era is one model\'s alone — its family sibling was never on it', () => {
  // ⚠ THE FAILURE THIS EXISTS FOR. `matchFamily` matches a family on a LOOSE
  // substring ('sonnet'), which is safe because families are disjoint out there.
  // An era sits INSIDE a family, so it cannot borrow that looseness: sonnet-4-6
  // has been $3/$15 its whole life, and an era that leaked onto it would
  // understate every 4-6 session by a third with a perfectly plausible number.
  const out = { output: MILLION };
  assert.equal(priceAt('claude-sonnet-4-6', IN_WINDOW, out).usd, 15, 'inside the window');
  assert.equal(priceAt('claude-sonnet-4-6', BOUNDARY, out).usd, 15, 'and outside it');

  // The dated variants of the model itself DO belong to it — those are the ids
  // that actually reach a transcript.
  assert.equal(priceAt(`${CHANGED}-20260815`, IN_WINDOW, out).usd, 10);
  assert.equal(priceAt(`anthropic.${CHANGED}`, IN_WINDOW, out).usd, 10, 'and the Bedrock form');

  // Nothing else in the table moved.
  assert.equal(priceAt('claude-opus-5', IN_WINDOW, out).usd, 25);
  assert.equal(priceAt('claude-haiku-4-5', IN_WINDOW, out).usd, 5);
});

test('a record with no timestamp takes the CHEAPER of the two cards it might have been', () => {
  // The same rule the unsplit cache write follows, for the same reason: an
  // estimate put in front of a person should under-state what it cannot
  // evidence rather than invent spend it has no record of. An undated
  // record of it was written either side of the boundary and nothing says which, so it
  // takes the intro card.
  const out = { output: MILLION };
  assert.equal(priceAt(CHANGED, null, out).usd, 10, 'the intro rate');
  assert.equal(priceAt(CHANGED, undefined, out).usd, 10, 'however the absence arrives');
  assert.notEqual(priceAt(CHANGED, null, out).usd, 15);
  assert.equal(bucketKey(CHANGED, null), bucketKey(CHANGED, IN_WINDOW),
    'and it lands in the same bucket as a record that says it was in the window');
});

test('a model priced on both sides of a boundary is ONE row, summed at the right rates', () => {
  // The wire shape does not change: `byModel` is one row per model NAME, and a
  // session that ran across the boundary shows a single row of it
  // whose dollars are the era-correct sum. Two rows for one model would be a
  // client rendering the same model twice and a total nobody can check.
  const res = priceTokens({
    [bucketKey(CHANGED, IN_WINDOW)]: tokens({ output: MILLION }),  // $10
    [bucketKey(CHANGED, BOUNDARY)]: tokens({ output: MILLION }),   // $15
  });
  assert.deepEqual(res.byModel, [{ model: CHANGED, usd: 25 }]);
  assert.equal(res.usd, 25);
  assert.equal(res.unpricedTokens, 0);
});

test('an era card derives its cache rates the same way a family card does', () => {
  // The invariant the family table is built on, held on the second table too: a
  // corrected base rate can never leave a stale cache rate sitting beside it.
  for (const [era, r] of Object.entries(ERA_RATES)) {
    assert.equal(r.cacheRead, r.input * 0.1, `${era} cache read`);
    assert.equal(r.cacheWrite5m, r.input * 1.25, `${era} 5m write`);
    assert.equal(r.cacheWrite1h, r.input * 2, `${era} 1h write`);
  }
});

// ------------------------------------------------------------------ the edges

test('no tokens is zero dollars, which is a number — not null and not missing', () => {
  const empty = priceTokens({});
  assert.deepEqual(empty, { usd: 0, byModel: [], unpricedTokens: 0 });
  assert.deepEqual(priceTokens(null), { usd: 0, byModel: [], unpricedTokens: 0 });

  const idle = priceTokens({ 'claude-opus-5': tokens() });
  assert.equal(idle.usd, 0);
  assert.deepEqual(idle.byModel, [{ model: 'claude-opus-5', usd: 0 }],
    'a model that ran and spent nothing still ran');
});

test('the per-model rows add up to the total a client renders beside them', () => {
  // Rounding happens once, per row, and the total is the sum of the ROUNDED
  // rows. A total rounded separately from raw dollars drifts from the breakdown
  // under it — here by a third of a cent per row, which is exactly the kind of
  // arithmetic a reader checks and then stops trusting the screen over.
  const each = tokens({ cacheRead: 26 }); // 26 x $0.10/M = $0.0000026, rounding up
  const res = priceTokens({
    'claude-haiku-4-5': each,
    'claude-haiku-4-5-20251001': each,
    'claude-haiku-3': each,
  });
  assert.equal(res.byModel.length, 3);
  for (const r of res.byModel) assert.equal(r.usd, 0.000003, r.model);
  assert.equal(res.usd, 0.000009, 'three rows of $0.000003');
  const summed = res.byModel.reduce((s, r) => s + r.usd, 0);
  assert.equal(Math.round(summed * 1e6) / 1e6, res.usd, 'the parts are the whole');
});

test('a session that ran two models is priced per model, biggest spender first', () => {
  // The case the whole per-model split exists for: an opus parent that fanned
  // out to a haiku agent. One blended rate over both is a number about nothing.
  const res = priceTokens({
    'claude-haiku-4-5': tokens({ output: MILLION }),   // $5
    'claude-opus-5': tokens({ output: MILLION }),      // $25
  });
  assert.equal(res.usd, 30);
  assert.deepEqual(res.byModel, [
    { model: 'claude-opus-5', usd: 25 },
    { model: 'claude-haiku-4-5', usd: 5 },
  ], 'sorted by spend, so a client with room for one line names the model it ran on');
  assert.equal(res.unpricedTokens, 0);
});

// ---------------------------------------------------------- per-model cards

test('Opus 5.5 prices at its own card, not the opus family\'s', () => {
  // Shipped 2026-09-22 at $4/$20 against the family's $5/$25 — a quarter high on
  // fresh tokens, and DOUBLE on cache reads, which on a long session are most of
  // the bill: this model reads cache at 5 % of input where the family reads 10 %.
  const m = 'claude-opus-5-5';
  assert.equal(priceTokens({ [m]: tokens({ input: MILLION }) }).usd, 4);
  assert.equal(priceTokens({ [m]: tokens({ output: MILLION }) }).usd, 20);
  assert.equal(priceTokens({ [m]: tokens({ cacheRead: MILLION }) }).usd, 0.2, '5 % read, not 10 %');
  assert.equal(priceTokens({ [m]: tokens({ cacheCreation5m: MILLION }) }).usd, 5, 'writes derive as a family\'s do');
  assert.equal(priceTokens({ [m]: tokens({ cacheCreation1h: MILLION }) }).usd, 8);
  // The forms that actually reach a transcript all find the card.
  for (const id of ['claude-opus-5-5[1m]', 'anthropic.claude-opus-5-5', 'claude-opus-5-5-20260922', 'claude-opus-5-5@20260922', 'CLAUDE-OPUS-5-5']) {
    assert.equal(priceTokens({ [id]: tokens({ output: MILLION }) }).usd, 20, id);
  }
  // ⚠ THE FAILURE THIS EXISTS FOR: the siblings on the family card are untouched.
  assert.equal(priceTokens({ 'claude-opus-5': tokens({ output: MILLION }) }).usd, 25, 'Opus 5 is not Opus 5.5');
  assert.equal(priceTokens({ 'claude-opus-5': tokens({ cacheRead: MILLION }) }).usd, 0.5);
  assert.equal(priceTokens({ 'claude-opus-4-8': tokens({ input: MILLION }) }).usd, 5);
  assert.equal(cardFor('claude-opus-5'), null, 'no card, the family card applies');
  assert.equal(cardFor('claude-opus-5-5-fast'), null, 'a variant this file has not been taught falls through');
});

test('Fable 5.1 and Mythos 5.1 read cache at 2.5 %; Fable 5 stays on the family card', () => {
  // The model most sessions run. Its fresh tokens ARE the family card ($10/$50),
  // so the only thing the card changes is the read discount — and that was four
  // times the published rate, on the token kind that dominates every session.
  for (const m of ['claude-fable-5-1', 'claude-mythos-5-1', 'claude-fable-5-1[1m]']) {
    assert.equal(priceTokens({ [m]: tokens({ input: MILLION }) }).usd, 10, m);
    assert.equal(priceTokens({ [m]: tokens({ output: MILLION }) }).usd, 50, m);
    assert.equal(priceTokens({ [m]: tokens({ cacheRead: MILLION }) }).usd, 0.25, `${m} reads at 2.5 %`);
    assert.equal(priceTokens({ [m]: tokens({ cacheCreation5m: MILLION }) }).usd, 12.5, m);
  }
  assert.equal(priceTokens({ 'claude-fable-5': tokens({ cacheRead: MILLION }) }).usd, 1, 'Fable 5 is not Fable 5.1');
  assert.equal(priceTokens({ 'claude-fable-5-mythos-5': tokens({ cacheRead: MILLION }) }).usd, 1, 'nor is the Mythos 5 variant');
});

test('Fable 5.2 and Mythos 5.2 price at $8/$40 and read cache at 2.5 %', () => {
  for (const m of ['claude-fable-5-2', 'claude-mythos-5-2', 'claude-fable-5-2[1m]', 'claude-fable-5-2@20261109']) {
    assert.equal(priceTokens({ [m]: tokens({ input: MILLION }) }).usd, 8, m);
    assert.equal(priceTokens({ [m]: tokens({ output: MILLION }) }).usd, 40, m);
    assert.equal(priceTokens({ [m]: tokens({ cacheRead: MILLION }) }).usd, 0.2, `${m} reads at 2.5 %`);
    assert.equal(priceTokens({ [m]: tokens({ cacheCreation5m: MILLION }) }).usd, 10, m);
  }
  assert.equal(priceTokens({ 'claude-fable-5-1': tokens({ output: MILLION }) }).usd, 50, 'Fable 5.1 keeps its own card');
});

test('a card derives its writes from its input rate like a family does; only the read is its own', () => {
  for (const [card, r] of Object.entries(CARD_RATES)) {
    assert.equal(r.cacheWrite5m, r.input * 1.25, `${card} 5m write`);
    assert.equal(r.cacheWrite1h, r.input * 2, `${card} 1h write`);
    // Sonnet 5 has a card for its price alone.
    if (card === 'sonnet-5') assert.equal(r.cacheRead, r.input * 0.1, `${card} reads at the family's tenth`);
    else assert.ok(r.cacheRead < r.input * 0.1, `${card} read discount is deeper than the family's tenth`);
  }
});

test('a card changes the dollars and nothing a client reads: family, row, key', () => {
  // The ladder and the picker ask `matchFamily`; the overview renders one row per
  // model name. A card must move neither.
  assert.equal(matchFamily('claude-opus-5-5'), 'opus');
  assert.equal(matchFamily('claude-fable-5-1'), 'fable');
  assert.equal(bucketKey('claude-opus-5-5', IN_WINDOW), 'claude-opus-5-5', 'no era rides an opus key');
  const res = priceTokens({ 'claude-opus-5-5': tokens({ output: MILLION }), 'claude-opus-5': tokens({ output: MILLION }) });
  assert.deepEqual(res.byModel, [{ model: 'claude-opus-5', usd: 25 }, { model: 'claude-opus-5-5', usd: 20 }]);
  assert.equal(res.usd, 45);
  assert.equal(res.unpricedTokens, 0);
});

test('Opus 5.6, Sonnet 5.5 and Sonnet 5.6 bill at their own cards', () => {
  for (const [model, input, output, read] of [['claude-opus-5-6', 4, 20, 0.2], ['claude-sonnet-5-5', 2, 10, 0.1], ['claude-sonnet-5-6', 2, 10, 0.1]]) {
    for (const id of [model, `${model}[1m]`, `${model}-20261201`, `us.anthropic.${model}`]) {
      assert.equal(priceTokens({ [id]: tokens({ input: MILLION }) }).usd, input, id);
      assert.equal(priceTokens({ [id]: tokens({ output: MILLION }) }).usd, output, id);
      assert.equal(priceTokens({ [id]: tokens({ cacheRead: MILLION }) }).usd, read, id);
      assert.equal(priceTokens({ [id]: tokens({ cacheCreation1h: MILLION }) }).usd, input * 2, id);
    }
    assert.equal(cardFor(`${model}-fast`), null);
  }
  assert.equal(priceTokens({ 'claude-sonnet-4-6': tokens({ input: MILLION }) }).usd, 3, 'its older sister keeps the family card');
});

/** One request with [prompt] tokens of input, priced as the walks price it. */
const request = (model, prompt, t) => priceTokens({ [bucketKey(ofPrompt(model, prompt), IN_WINDOW)]: tokens(t) }).usd;

test('Haiku 5.5 has two rates, by the length of the prompt, and each by the family rule', () => {
  for (const id of ['claude-haiku-5-5', 'claude-haiku-5-5[1m]', 'claude-haiku-5-5-20261007', 'claude-haiku-5-5@20261007', 'us.anthropic.claude-haiku-5-5']) {
    for (const [prompt, input, output] of [[1, 0.1, 0.5], [100_000, 0.1, 0.5], [100_001, 0.5, 2.5], [900_000, 0.5, 2.5]]) {
      const costs = { input, output, cacheRead: input / 10, cacheCreation5m: input * 1.25, cacheCreation1h: input * 2, cacheCreationUnsplit: input * 1.25 };
      for (const [what, usd] of Object.entries(costs)) assert.equal(request(id, prompt, { [what]: MILLION }), usd, `${id}, a prompt of ${prompt}: ${what}`);
    }
  }
  // Tokens added up before the prompts were looked at: the lower rate.
  assert.equal(priceTokens({ 'claude-haiku-5-5': tokens({ output: MILLION }) }).usd, 0.5);
  const both = priceTokens({ 'claude-haiku-5-5': tokens({ output: MILLION }), [ofPrompt('claude-haiku-5-5', 200_000)]: tokens({ output: MILLION }) });
  assert.deepEqual(both, { usd: 3, byModel: [{ model: 'claude-haiku-5-5', usd: 3 }], unpricedTokens: 0 }, 'one row, by the model\'s name');
});

test('a long prompt changes nothing for any other model, the older Haiku among them', () => {
  for (const [id, input] of [['claude-haiku-4-5', 1], ['claude-haiku-4-5-20251001', 1], ['claude-3-5-haiku-20241022', 1], ['claude-opus-5-5', 4], ['claude-fable-5-2', 8]]) {
    assert.equal(ofPrompt(id, 900_000), id);
    assert.equal(request(id, 900_000, { input: MILLION }), input, id);
  }
  assert.equal(request('claude-sonnet-5', 900_000, { input: MILLION }), 2, 'and an era stays one');
  for (const id of [null, undefined, '', 'some-new-model-9', '__proto__', 'constructor']) assert.equal(ofPrompt(id, 900_000), id);
});
