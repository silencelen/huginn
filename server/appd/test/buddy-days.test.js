'use strict';
// The days of its life: each has a record from its first moment on, a flower that keeps its place, and once it is over
// a kind, which goes by the days before it.

const { test } = require('node:test');
const assert = require('node:assert');
const D = require('../lib/buddy/days');

/** Beds 0 to 4, the first that is free. */
const bed = (taken) => [0, 1, 2, 3, 4].find((n) => !taken.has(n)) ?? null;
const dayOf = (n) => new Date(Date.UTC(2026, 11, n)).toISOString().slice(0, 10);
/** Days that follow each other, each with its counts, and one more that has just begun. */
const lived = (all, o = { bed }) => [...all, {}].reduce((days, counts, i) => D.put(days, dayOf(i + 1), counts, o), []);

test('a day has its record and its bed from its first moment on, and its counts add up', () => {
  const days = D.put([], '2026-12-22', {}, { bed });
  assert.deepStrictEqual(days, [{ day: '2026-12-22', bed: 0, kind: null }]);
  assert.strictEqual(D.put(days, '2026-12-22', {}, { bed }), days, 'and nothing to save when nothing happened');
  assert.strictEqual(D.put(days, '2026-12-22', { turns: 0, secrets: 7 }, { bed }), days);
  let more = days;
  for (const counts of [{ turns: 2 }, { turns: 1, storm: 0.25 }, { storm: 0.25, pets: 1 }]) more = D.put(more, '2026-12-22', counts, { bed });
  assert.deepStrictEqual(more, [{ day: '2026-12-22', bed: 0, kind: null, turns: 3, storm: 0.6, pets: 1 }]);
  assert.deepStrictEqual(days, [{ day: '2026-12-22', bed: 0, kind: null }], 'what was there is not changed under anybody');
  // How often a stone hopped is no sum: it is the best one that counts.
  let thrown = days;
  for (const counts of [{ stones: 1, hops: 4 }, { stones: 2, hops: 6 }, { stones: 1, hops: 3 }, { roasts: 2, golden: 1, burnt: 1 }, { roasts: 1, golden: 1 }]) thrown = D.put(thrown, '2026-12-22', counts, { bed });
  assert.deepStrictEqual(thrown, [{ day: '2026-12-22', bed: 0, kind: null, stones: 4, hops: 6, roasts: 3, golden: 2, burnt: 1 }]);
  assert.deepStrictEqual([D.more('hops', undefined, 3), D.more('hops', 5, 3), D.more('kites', undefined), D.more('kites', 2)], [3, 5, 1, 3]);
});

test('what kind of day it was is said once it is over', () => {
  const kinds = (all) => lived(all).map((d) => d.kind);
  assert.deepStrictEqual(kinds([{ births: 1, turns: 500 }, { turns: 40 }, { turns: 60 }, { turns: 12 }, {}, { feasts: 1, storm: 300 }, { storm: 19, turns: 30 }, { storm: 20, turns: 900 }]),
    ['special', 'calm', 'busy', 'quiet', 'quiet', 'special', 'calm', 'stormy', null]);
  const later = D.put(lived([{ turns: 60 }]), dayOf(9), {}, { bed });
  assert.deepStrictEqual(later.map((d) => [d.day, d.kind]), [[dayOf(1), 'busy'], [dayOf(2), 'quiet'], [dayOf(9), null]], 'also after some days nobody saw');
});

test('what is much goes by what is usual here', () => {
  const after = (usual, turns) => lived([...Array(8).fill({ turns: usual }), { turns }]).at(-2).kind;
  assert.deepStrictEqual([after(4, 6), after(4, 4), after(4, 1)], ['busy', 'calm', 'quiet']);
  assert.deepStrictEqual([after(1000, 60), after(1000, 1000), after(1000, 1500)], ['quiet', 'calm', 'busy']);
  // Days off do not make a normal day a busy one.
  const days = lived([...Array(5).fill({ turns: 100 }), ...Array(5).fill({}), { turns: 100 }]);
  assert.strictEqual(days.at(-2).kind, 'calm');
  assert.deepStrictEqual([0, 1, 3, 4, 50].map((n) => D.hourOf(n, [])), ['slow', '', '', 'busy', 'busy']);
  const much = lived(Array(8).fill({ turns: 1000 }));
  assert.deepStrictEqual([0, 18, 40, 93, 94].map((n) => D.hourOf(n, much)), ['slow', 'slow', '', '', 'busy']);
  assert.deepStrictEqual([0, 1, 2, 3].map((n) => D.hourOf(n, lived(Array(8).fill({ turns: 2 })))), ['slow', '', '', 'busy'], 'and two are not much anywhere');
});

test('the day that is there goes on, whatever a clock that was ahead has made of it', () => {
  // A journey west, over midnight and back again.
  const days = lived([{ turns: 60 }, { turns: 60 }]);
  const back = D.put(days, dayOf(2), { turns: 5 }, { bed });
  assert.deepStrictEqual(back.map((d) => [d.kind, d.turns]), [['busy', 60], [null, 65], [null, undefined]]);
  assert.strictEqual(D.put(back, dayOf(2), {}, { bed }), back);
  assert.deepStrictEqual(D.put(back, dayOf(3), { turns: 1 }, { bed }).map((d) => [d.kind, d.turns]), [['busy', 60], ['busy', 65], [null, 1]]);
  // One look at a clock that was a day ahead, or years.
  for (const wrong of [dayOf(4), '2040-05-05']) {
    const after = D.put(D.put(days, wrong, {}, { bed }), dayOf(3), { turns: 90 }, { bed });
    assert.deepStrictEqual(after.slice(0, 3).map((d) => [d.day, d.kind]), [[dayOf(1), 'busy'], [dayOf(2), 'busy'], [dayOf(3), null]], wrong);
    assert.deepStrictEqual(after.slice(3).map((d) => d.day), wrong === dayOf(4) ? [wrong] : [], 'and a bud that would never open is not left there');
    assert.deepStrictEqual(D.put(after, dayOf(4), {}, { bed }).map((d) => d.kind), ['busy', 'busy', 'busy', null], wrong);
  }
});

test('a day that has not come yet is kept, and is none of those there have been', () => {
  // A clock that was years ahead went past midnight there.
  const days = lived([{ turns: 60 }, { turns: 60 }]);
  const after = D.put(D.put(D.put(days, '2040-05-05', { turns: 3 }, { bed }), '2040-05-06', {}, { bed }), dayOf(3), { turns: 1 }, { bed });
  assert.deepStrictEqual(after.map((d) => [d.day, d.kind]), [[dayOf(1), 'busy'], [dayOf(2), 'busy'], [dayOf(3), null], ['2040-05-05', 'quiet']]);
  assert.deepStrictEqual(D.upTo(after, dayOf(3)).map((d) => d.day), [1, 2, 3].map(dayOf));
  assert.deepStrictEqual(D.upTo(after, dayOf(2)).map((d) => d.day), [1, 2, 3].map(dayOf), 'somebody who has travelled west keeps the day they had');
});

test('every flower keeps its place, and when there is none left the one of the longest ago gives its own up', () => {
  let days = lived(Array(4).fill({}));
  assert.deepStrictEqual(days.map((d) => d.bed), [0, 1, 2, 3, 4]);
  days = D.put(days, dayOf(6), {}, { bed });
  assert.deepStrictEqual(days.map((d) => d.bed), [0, 1, 2, 3, 4, 0]);
  assert.deepStrictEqual(D.blooming(days).map((d) => d.day), [2, 3, 4, 5, 6].map(dayOf));
  days = D.put(days, dayOf(7), {}, { bed });
  assert.deepStrictEqual([days.at(-1).bed, D.blooming(days)[0].day], [1, dayOf(3)]);
  assert.strictEqual(lived(Array(D.KEEP + 20).fill({})).length, D.KEEP);
});

test('of a day before the last ones only what is written in the diary is kept, until that is in a file of its own', () => {
  const written = [{ line: 'One.', by: 1 }, { line: '' }, { story: 'I was by the sea.' }, { goes: { to: 'sea', why: null } }, { turns: 3 }];
  const days = lived(Array(D.KEEP - 1).fill({})).map((d, i) => ({ ...d, ...written[i] }));
  let all = days;
  for (let n = 1; n <= 7; n++) all = D.put(all, dayOf(D.KEEP + n), {}, { bed });
  assert.deepStrictEqual(all.slice(0, 4).map((d) => d.day), [1, 3, 4, 8].map(dayOf));
  assert.strictEqual(all.length, D.KEEP + 3);
  assert.deepStrictEqual(D.before(all), [days[0], days[2], days[3]]);
  assert.deepStrictEqual(D.before(days), []);
  assert.deepStrictEqual(D.entryOf({ ...days[0], turns: 9, storm: 3 }), { day: dayOf(1), kind: 'quiet', line: 'One.', by: 1 });
  assert.deepStrictEqual([days[2], days[3]].map(D.entryOf), [{ day: dayOf(3), kind: 'quiet', story: 'I was by the sea.' }, { day: dayOf(4), kind: 'quiet', goes: { to: 'sea', why: null } }]);
});

test('a record is one only when all of it is', () => {
  const good = { day: '2026-12-22', bed: 3, kind: 'calm', turns: 3 };
  assert.ok(D.sound(good) && D.sound({ ...good, kind: null }));
  for (const bad of [null, 7, 'x', {}, { ...good, day: '22 Dec' }, { ...good, day: '2026-12-22T10:00' }, { ...good, day: '2026-99-99' }, { ...good, day: '2026-02-30' }, { ...good, bed: -1 }, { ...good, bed: '3' }, { ...good, kind: 'odd' }, { ...good, kind: undefined }]) assert.ok(!D.sound(bad), JSON.stringify(bad));
  assert.deepStrictEqual(D.clean({ ...good, pets: 'x', storm: -4, secret: 1, by: 'x' }), good);
  const told = { ...good, line: 'I counted the clouds.', by: 2 };
  assert.deepStrictEqual(D.clean(told), told);
});
