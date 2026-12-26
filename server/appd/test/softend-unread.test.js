'use strict';
// What a wind-down does while the transcript of its session cannot be read.
//
// Whether an idle session has finished, or was stopped over its account, is in its transcript alone (accountWait). On
// a disk that does not answer that is not known: such a session is not ended, it holds up no other wind-down, and
// there is one look at it out, however many ticks go by. The pool's threads serve the daemon's saves as well.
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
