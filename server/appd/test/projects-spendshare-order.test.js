'use strict';
// Hostile check of G5 step 3 fix round 1 (be7b6f30), finding 4 (LOW).
//
// dashboardMemberRows promises "NEVER PAST 1, IN FLOATING POINT, IN WHATEVER
// ORDER THEY ARE ADDED" (api.md: "the shares never add up to more than 1"), but
// it only checks the forward and the reverse sums. Three members whose forward
// and reverse sums are 1 can still add up past 1 in another order (a client
// that sorts the members by spend first), and then nothing is taken down.

const { test } = require('node:test');
const assert = require('node:assert');
const projects = require('../lib/projects');

test('the shares add up to at most 1 in every order', () => {
  const usds = [2.900692, 1.709612, 7.619206];
  const totalUsd = usds.reduce((a, x) => a + x, 0);
  const rows = usds.map((usd, i) => ({ role: `r${i}`, overview: { totals: { estCost: { usd } } } }));
  const s = projects.dashboardMemberRows(rows, { totalUsd }).map((m) => m.spendShare);
  for (const order of [[0, 1, 2], [0, 2, 1], [1, 0, 2], [1, 2, 0], [2, 0, 1], [2, 1, 0]]) {
    const sum = order.reduce((a, i) => a + s[i], 0);
    assert.ok(sum <= 1, `order ${order}: ${sum}`);
  }
});

// ---- fix round 2, item 4: whole units, so every order adds up exactly

/** Every order of [xs] (up to 6 of them: 720 orders). */
function* orders(xs) {
  if (xs.length <= 1) { yield xs; return; }
  for (let i = 0; i < xs.length; i++) {
    for (const rest of orders([...xs.slice(0, i), ...xs.slice(i + 1)])) yield [xs[i], ...rest];
  }
}

const shareRows = (usds) => usds.map((usd, i) => ({ role: `r${i}`, overview: { totals: { estCost: { usd } } } }));

test('in every order, for many sets of spenders, the shares never add up past 1, and a spender never reads 0', () => {
  let seed = 42;
  const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  for (let k = 0; k < 400; k++) {
    const count = 2 + (k % 5);
    const usds = Array.from({ length: count }, (_, j) => (j === 0 && k % 7 === 0 ? 0 : Math.round(rand() * 10 ** (1 + (k % 6))) / 1e6));
    const total = usds.reduce((a, x) => a + x, 0);
    const s = projects.dashboardMemberRows(shareRows(usds), { totalUsd: total }).map((m) => m.spendShare);
    for (const order of orders(s)) {
      const sum = order.reduce((a, x) => a + x, 0);
      assert.ok(sum <= 1, `${usds} in the order ${order}: ${sum}`);
    }
    usds.forEach((u, j) => {
      if (total > 0 && u > 0) {
        assert.ok(s[j] > 0, `${usds}: member ${j} spent, so its share is more than 0`);
        assert.ok(Math.abs(s[j] - u / total) <= 1e-9, `${usds}: ${s[j]} is about ${u}/${total}`);
      } else assert.equal(s[j], 0);
    });
  }
});

test('a total under the sum of its parts, or a sliver beside a whole, still never adds up past 1', () => {
  for (const [usds, totalUsd] of [
    [[3, 3, 3], 6],                       // a total that says less than its members (a member counted twice)
    [[1e-300, 5, 5], 10],                 // a sliver: more than 0, and the rest still fits
    [[0.1, 0.2, 0.7], 1],
    [[1, 1, 1, 1, 1, 1], 6],
  ]) {
    const s = projects.dashboardMemberRows(shareRows(usds), { totalUsd }).map((m) => m.spendShare);
    for (const order of orders(s)) {
      const sum = order.reduce((a, x) => a + x, 0);
      assert.ok(sum <= 1, `${usds} of ${totalUsd} in the order ${order}: ${sum}`);
    }
    usds.forEach((u, j) => assert.ok(s[j] > 0 && s[j] <= 1, `${usds}: ${s[j]}`));
  }
});
