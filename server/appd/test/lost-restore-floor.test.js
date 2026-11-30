'use strict';
// R-restore hole 4 — the memory floor can never be met on a host with 4 GiB
// of memory or less, and the restore ROUTE waits on the same floor.
//
// memFloor = max(4 GiB, 20% of MemTotal). MemAvailable is always below
// MemTotal, so with MemTotal <= 4 GiB (a small VPS, a Pi, a container capped
// at 4 GiB) every run — the automatic one AND POST /v1/sessions/restore,
// which answers 202 "restoring" — waits its 30 minutes and gives up with
// nothing restored. On such a host no lost session can come back through the
// product at all, whatever is free.

const { test } = require('node:test');
const assert = require('node:assert');
const lr = require('../lib/lost-restore');

test('the memory floor is below MemTotal on a 2 GiB and a 4 GiB host', () => {
  for (const total of [2 * lr.GiB, 4 * lr.GiB]) {
    const floor = lr.memFloor(total);
    assert.ok(floor < total,
      `MemTotal ${total / lr.GiB} GiB: the floor is ${floor / lr.GiB} GiB — MemAvailable can never reach it, so nothing is ever restored`);
  }
});
