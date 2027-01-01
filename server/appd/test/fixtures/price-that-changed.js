'use strict';
// A sonnet that does not exist, and whose price changed: $2/$10 until 1 September 2026 and the family's $3/$15 since. No model in the price table has had that (lib/pricing.js RATE_ERAS is empty), so what
// has to hold for one is tried on this. It is in the table of this process only.
const pricing = require('../../lib/pricing');

const MODEL = 'claude-sonnet-8';
const ERA = 'sonnet-8-intro';
pricing.RATE_ERAS.push({ era: ERA, match: /sonnet-8(?:[-@]\d{8})?$/, endsBefore: Date.parse('2026-09-01T00:00:00Z') / 1000, input: 2, output: 10 });
pricing.ERA_RATES[ERA] = pricing.rateCard(2, 10);

module.exports = { MODEL, ERA };
