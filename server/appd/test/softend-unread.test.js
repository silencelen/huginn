'use strict';
// What a wind-down goes by where the hook's words do not say it all.
//
// Whether an idle session has finished, or was stopped over its account, is in its transcript alone (accountWait). One
// that was stopped has not finished, and is not ended. On a disk that does not answer nobody knows: such a session is
// not ended either, it holds up no other wind-down, and there is one look at it out, however many ticks go by. The
// pool's threads serve the daemon's saves as well.
//
// The daemon's own tick, lifted, on a clock of the test's own.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { lift } = require('./lift-appd');
const { createPending, stepSoftEnd, KILL_STABLE_MS } = require('../lib/softend');

/** The daemon's tick over sessions that wind down. [look] stands in for its look at a transcript, if they have one. */
function daemon(names, look, { transcript = true } = {}) {
  const world = { now: 1_000_000, state: 'running', ended: [], looks: [], logs: [] };
  const softEnds = new Map(names.map((name) => [name, createPending(world.now)]));
  const box = lift(['softEndTick', 'headroomRead'], {
    softEnds, stepSoftEnd, path, setTimeout, clearTimeout,
    archiveIntents: new Map(), sessionBorn: new Map(), BG_SCAN_STUCK_MS: 100,
    Date: { now: () => world.now },
    log: (line) => { world.logs.push(line); },
    sessionExists: async (name, seen) => { if (seen) seen.paneAt = 1; return true; },
    readSessionState: (name) => ({ state: world.state, sessionId: `id-${name}`, transcript: transcript ? `/t/${name}.jsonl` : null }),
    accountWait: (name) => { world.looks.push(name); return look(name); },
    hardEndSession: async (name) => { world.ended.push(name); softEnds.delete(name); return { err: null }; },
  });
  /** One tick, [ms] later; one that never comes back is left behind after a second. */
  world.tick = async (state, ms = 0) => {
    world.state = state;
    world.now += ms;
    let timer;
    await Promise.race([box.softEndTick(), new Promise((ok) => { timer = setTimeout(ok, 1_000); })]);
    clearTimeout(timer);
  };
  world.waiting = () => [...softEnds.keys()];
  return world;
}

test('a session is ended once it has finished, and not where it was stopped over its account: it has not', async () => {
  const stop = { at: 1, moved: true };
  // What each of them waits for over its account, by the time of the look. All were asked to wrap up at 1,000,000.
  const waits = {
    finished: () => null,
    'stopped-then': (now) => (now > 1_001_000 ? { since: 1_001_000, stop } : null),
    'stopped-before': () => ({ since: 900_000, stop }),
    // The message to wrap up has brought the question up, or was answered: the stop before it is over.
    asks: (now) => (now > 1_001_000 ? { since: 1_001_000, stop: null } : { since: 900_000, stop }),
    'goes-on': (now) => (now > 1_002_000 ? null : { since: 900_000, stop }),
  };
  const w = daemon(Object.keys(waits), async (name) => waits[name](w.now));
  const cancelled = () => w.logs.map((line) => /soft-end: (\S+) needs its person, auto-end cancelled/.exec(line)).filter(Boolean).map((m) => m[1]);
  await w.tick('running', 500);
  await w.tick('idle', 500);
  assert.deepEqual([w.ended, cancelled()], [[], []]);
  await w.tick('idle', 1_000);
  assert.deepEqual([w.ended, cancelled()], [[], ['stopped-then', 'asks']], 'these two at once');
  await w.tick('idle', KILL_STABLE_MS - 1_001);
  assert.deepEqual([w.ended, w.waiting()], [[], ['finished', 'stopped-before', 'goes-on']]);
  await w.tick('idle', 1);
  assert.deepEqual([w.ended, cancelled(), w.waiting()], [['finished', 'goes-on'], ['stopped-then', 'asks', 'stopped-before'], []]);
});

test('a session whose transcript cannot be read is not ended, and holds up no other', async () => {
  let stuck = true;
  const w = daemon(['unread', 'read'], (name) => (stuck && name === 'unread' ? new Promise((ok) => { w.back = ok; }) : Promise.resolve(null)));
  await w.tick('running');
  await w.tick('idle');
  for (let i = 0; i < 4; i++) await w.tick('idle', KILL_STABLE_MS);
  assert.deepEqual([w.ended, w.waiting()], [['read'], ['unread']]);
  assert.equal(w.looks.filter((name) => name === 'unread').length, 1, 'one look out, over six ticks');
  assert.equal(w.logs.filter((line) => line.includes('was not read')).length, 1, 'and that is said once');

  stuck = false;
  w.back(null);
  await w.tick('idle', KILL_STABLE_MS);
  assert.deepEqual([w.ended, w.waiting()], [['read', 'unread'], []], 'the disk answers: it had finished');
});

test('one that has no transcript is ended by its state alone', async () => {
  const w = daemon(['bare'], () => { throw new Error('nothing to look at'); }, { transcript: false });
  await w.tick('running');
  await w.tick('idle');
  await w.tick('idle', KILL_STABLE_MS);
  assert.deepEqual([w.ended, w.looks], [['bare'], []]);
});
