'use strict';
// Claude Sonnet 5 costs $2/$10 per million tokens, as it did at its launch: the rise to $3/$15 that was announced for 1 September 2026 never came.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { priceTokens, bucketKey, matchFamily } = require('../lib/pricing');

const M = 1_000_000;
const ALL = [[{ input: M }, 2], [{ output: M }, 10], [{ cacheRead: M }, 0.2], [{ cacheCreation5m: M }, 2.5], [{ cacheCreation1h: M }, 4], [{ cacheCreationUnsplit: M }, 2.5]];
const costs = (key, t) => priceTokens({ [key]: t }).usd;
const at = (iso) => Date.parse(iso) / 1000;

test('Sonnet 5 costs the same on every day, by every name that reaches a transcript', () => {
  for (const id of ['claude-sonnet-5', 'claude-sonnet-5[1m]', 'claude-sonnet-5-20260815', 'claude-sonnet-5@20260815', 'us.anthropic.claude-sonnet-5', 'CLAUDE-SONNET-5']) {
    for (const ts of [at('2026-08-30T12:00:00Z'), at('2026-09-01T00:00:00Z'), at('2026-12-31T20:00:00Z'), null]) {
      for (const [t, usd] of ALL) assert.equal(costs(bucketKey(id, ts), t), usd, `${id} at ${ts}: ${JSON.stringify(t)}`);
    }
  }
  assert.equal(matchFamily('claude-sonnet-5'), 'sonnet');
});

test('what was counted before is corrected with it: kept under the name alone since September, and under the name of the launch price until then', () => {
  const before = { 'claude-sonnet-5': { output: M }, 'claude-sonnet-5 sonnet-5-intro': { output: M } };
  assert.deepEqual(priceTokens(before), { usd: 20, byModel: [{ model: 'claude-sonnet-5', usd: 20 }], unpricedTokens: 0 });
});

test('the other sonnets cost what they did', () => {
  for (const [id, read, out] of [['claude-sonnet-4-6', 0.3, 15], ['claude-sonnet-4-5-20250929', 0.3, 15], ['claude-sonnet-5-5', 0.1, 10], ['claude-sonnet-5-6', 0.1, 10], ['claude-sonnet-5-fast', 0.3, 15]]) {
    assert.deepEqual([costs(id, { cacheRead: M }), costs(id, { output: M })], [read, out], id);
  }
});
