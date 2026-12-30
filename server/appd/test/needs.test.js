'use strict';
// When a session needed a person (lib/needs.js): from the daemon's looks, over
// restarts, and never more than a little.

const { test } = require('node:test');
const assert = require('node:assert');
const { create, PER, SESSIONS } = require('../lib/needs');

const T = 1_790_000_000;
const H = 3600;
const asks = (since, asked = null, id = 'a') => ({ id, needs: true, since, asked });
const works = (since, id = 'a') => ({ id, needs: false, since });
/** Looks every ten seconds from [a] to [b] (seconds after T) at the same rows. */
const looks = (n, a, b, ...rows) => { for (let t = a; t <= b; t += 10) n.look(rows, T + t); };

test('a prompt that stood for eight hours, and one that was answered at once', () => {
  const n = create();
  looks(n, 0, 100, works(T));
  assert.deepStrictEqual(n.of('a'), []);
  looks(n, 110, 8 * H, asks(T + 106));
  assert.deepStrictEqual(n.of('a'), [[T + 106, null]]);
  n.look([works(T + 50)], T + 8 * H + 10);               // the word is older than the prompt: a helper wrote it meanwhile
  assert.deepStrictEqual(n.of('a'), [[T + 106, T + 8 * H + 10]]);
  n.look([asks(T + 9 * H)], T + 9 * H + 5);
  n.look([works(T + 9 * H + 8)], T + 9 * H + 15);
  assert.strictEqual(n.of('a').length, 1, 'too short to be seen');
  assert.deepStrictEqual(n.of('other'), []);
});

test('answered, and the tool runs on for hours: the need is over with its request', () => {
  const n = create();
  looks(n, 0, 1200, asks(T, T));
  looks(n, 1210, 5 * H, asks(T));                        // the session's word stays until the tool is done
  assert.deepStrictEqual(n.of('a'), [[T, T + 1210]]);
  looks(n, 5 * H + 10, 6 * H, asks(T + 5 * H));          // and it asks again
  assert.deepStrictEqual(n.of('a'), [[T, T + 1210], [T + 5 * H, null]]);
  const b = create();
  looks(b, 0, H, asks(T, T));
  looks(b, H + 10, 8 * H, asks(T));                      // its hook gave up after an hour, and the prompt stands
  assert.deepStrictEqual(b.of('a'), [[T, null]]);
});

test('over a restart of the daemon, and of the host', () => {
  const n = create();
  looks(n, 0, 1000, asks(T));
  const disk = JSON.stringify(n.saved());
  const on = create(JSON.parse(disk));
  assert.deepStrictEqual(on.of('a'), [[T, null]], 'told before the first look');
  on.look([asks(T)], T + 5000);
  on.look([works(T + 5003)], T + 5010);
  assert.deepStrictEqual(on.of('a'), [[T, T + 5010]]);
  const late = create(JSON.parse(disk));
  late.look([works(T + 3 * H)], T + 9 * H);              // the daemon was not there when it was answered
  assert.deepStrictEqual(late.of('a'), [[T, T + 3 * H]]);
  const boot = create(JSON.parse(disk), { booted: T + 20 * H });
  assert.deepStrictEqual(boot.of('a'), [[T, T + 1000]]);
  boot.look([asks(T + 21 * H)], T + 21 * H);
  assert.deepStrictEqual(boot.of('a'), [[T, T + 1000], [T + 21 * H, null]]);
  const gone = create(JSON.parse(disk));
  gone.look([], T + 9 * H);
  assert.deepStrictEqual(gone.of('a'), [[T, T + 1000]], 'the session is no more');
});

test('says when there is something to save, and seldom', () => {
  const n = create();
  let saves = 0;
  for (let t = 0; t < 8 * H; t += 10) if (n.look([asks(T), works(T, 'b')], T + t)) saves += 1;
  assert.ok(saves > 50 && saves < 100, `${saves} in eight hours`);
  assert.deepStrictEqual(Object.keys(n.saved().sessions), ['a']);
});

test('small whatever happens, and whatever the disk says', () => {
  const n = create();
  let t = 0;
  for (let i = 0; i < PER + 60; i++) {
    n.look([asks(T + t)], T + t);
    t += i === 3 ? 9 * H : 60 + i;
    looks(n, t - 10, t, asks(T + t));
    n.look([works(T + t)], T + t);
    t += 100;
  }
  assert.strictEqual(n.of('a').length, PER);
  assert.ok(n.of('a').some(([a, b]) => b - a >= 9 * H), 'the long one is kept');
  for (let i = 0; i < SESSIONS + 50; i++) { n.look([asks(T + t, null, `s${i}`)], T + t); n.look([works(T + t + 60, `s${i}`)], T + t + 60); t += 60; }
  assert.strictEqual(Object.keys(n.saved().sessions).length, SESSIONS);
  assert.ok(n.of(`s${SESSIONS + 49}`).length === 1 && n.of('a').length === 0);
  assert.ok(JSON.stringify(n.saved()).length < 40_000);
  for (const bad of [null, 5, [], {}, { sessions: 3 }, { sessions: { a: null, b: { list: 5 }, c: { list: [[5, 1], [null, 2], 'x', [1, 2]], open: { from: 'x' } } } }]) {
    const b = create(bad);
    b.look([asks(null), { id: null, needs: true }, { id: 'z', needs: true, since: T + 99_999 }], T);
    assert.deepStrictEqual([b.of('a'), b.of('z')], [[[T, null]], [[T, null]]]);
  }
});
