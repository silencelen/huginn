'use strict';
// Somebody who looks at the buddy in a terminal is there as much as on a phone: its nights go by that, the day
// counts it, and its words may say so. It is not hatched there.

const { test } = require('node:test');
const assert = require('node:assert');
const { timed } = require('./fixtures/buddy-rig');

const LOOK = '/v1/buddy?client=terminal';
const evening = (hour, minute = 0) => Date.UTC(2026, 11, 22, hour, minute);

test('it stays up for somebody at a terminal, and goes to bed an hour after them', async () => {
  const w = await timed();
  const pose = async () => { await w.tick(); return (await w.call('GET', '/v1/buddy')).body.buddy.mood.pose; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.to(evening(20, 45));
    assert.strictEqual((await w.call('GET', LOOK)).status, 200);
    w.to(evening(21, 35));
    assert.notStrictEqual(await pose(), 'asleep', 'they were there fifty minutes ago');
    w.to(evening(21, 55));
    assert.strictEqual(await pose(), 'asleep', 'a look without a client is nobody');
  } finally { await w.close(); }
});

test('a look from a terminal is a visit of its own, and it goes on while they stay', async () => {
  const w = await timed();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.go(30);
    for (let m = 0; m < 12; m += 1) { await w.call('GET', LOOK); w.go(1); }
    w.go(30);
    await w.call('GET', LOOK);
    w.go(6); await w.tick();
    const [day] = (await w.call('GET', '/v1/garden')).body.days;
    assert.strictEqual(day.visits, 3, 'the hatch, those twelve minutes, and the one after half an hour');
    const { attention } = await w.knows();
    assert.deepStrictEqual([attention.client, attention.lastOpenedMinutes], ['terminal', 6]);
  } finally { await w.close(); }
});

test('an egg is hatched in the apps, not from a terminal', async () => {
  const w = await timed();
  try {
    const r = await w.call('POST', '/v1/buddy/hatch', { client: 'terminal' });
    assert.deepStrictEqual([r.status, r.body.error], [400, 'client must be desktop or android']);
    assert.strictEqual((await w.call('GET', LOOK)).body.hatched, false, 'and a look at the egg changes nothing');
  } finally { await w.close(); }
});
