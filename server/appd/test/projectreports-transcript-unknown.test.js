'use strict';
// A look that cannot stat the transcript knows nothing new about it: the watch
// keeps the last known identity and size, and compares the next look that can
// against those (unknown is not "unchanged"). A hostile check of G5 step 2, fix
// round 2, as it was found:
//
// watchProject sets transcriptId (and transcriptSize) to null whenever the
// transcript cannot be stat'd — the state file names a file that is not there
// (right after `/clear` the hook already carries the NEW transcript_path), or a
// bare-word state file names none. watchStep then stores `row.transcriptId =
// null` and `row.seenSize = null`, so transcriptChanged() is false at the next
// look whatever file it is: A, (unknown), B is never "another transcript". The
// run that begins in B is then measured from `m.transcriptSize` at the look
// AFTER it began (the seenSize fallback), and a SendMessage written in its first
// minute is missed: a false "has not reported or messaged since it started".

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const rp = require('../lib/projectreports');

const MIN = 60_000;
const OPTS = { quietMs: 10 * MIN, stallMs: 30 * MIN, waitingMs: 15 * MIN };
const m = (state, extra = {}) => ({ key: 'p\tapi', role: 'api', name: 'p-api', claudeName: 'p/api', state, workAt: null, ...extra });

/** As projectreports-transcript-identity: the SendMessage sits at byte 40 of transcript B. */
const contactSince = (mm, row) => mm.transcriptId === 'B' && Number.isFinite(row.runOffset) && row.runOffset <= 40;

function run(looks) {
  let rows = new Map();
  const said = [];
  for (const [t, mm] of looks) {
    const w = rp.watchStep(rows, [mm], { now: t, ...OPTS, contactSince });
    rows = w.rows;
    said.push(...w.notices.map((n) => n.kind));
  }
  return said;
}

test('A, a look that could not stat the transcript, then B: still another transcript, never a run measured past its start', () => {
  const said = run([
    [0, m('idle', { transcriptId: 'A', transcriptSize: 5000 })],
    [1 * MIN, m('idle', { transcriptId: null, transcriptSize: null })],   // `/clear`: the state names B, not written yet
    [2 * MIN, m('running', { transcriptId: 'B', transcriptSize: 200 })],  // its first prompt; SendMessage at byte 40
    [3 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
    [14 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
  ]);
  assert.deepEqual([], said, 'told "has not reported or messaged" about a run whose SendMessage the watch skipped');
});

// ---------------------------------------------------------------- fix round 3

/** The member's SendMessage sits at byte 5100 of transcript A. */
const sentInA = (mm, row) => mm.transcriptId === 'A' && Number.isFinite(row.runOffset) && row.runOffset <= 5100;

test('A, unknown, A again: a run that began after the unknown look is measured from the LAST KNOWN size', () => {
  let rows = new Map();
  const said = [];
  for (const [t, mm] of [
    [0, m('idle', { transcriptId: 'A', transcriptSize: 5000 })],
    [1 * MIN, m('idle', { transcriptId: null, transcriptSize: null })],    // the stat failed
    [2 * MIN, m('running', { transcriptId: 'A', transcriptSize: 5200 })],  // the run began before this look; SendMessage at 5100
    [3 * MIN, m('idle', { transcriptId: 'A', transcriptSize: 5300 })],
    [14 * MIN, m('idle', { transcriptId: 'A', transcriptSize: 5300 })],
  ]) {
    const w = rp.watchStep(rows, [mm], { now: t, ...OPTS, contactSince: sentInA });
    rows = w.rows;
    said.push(...w.notices.map((n) => n.kind));
    if (t === 1 * MIN) {
      const row = rows.get('p\tapi');
      assert.equal(row.transcriptId, 'A', 'the failed look keeps the last known identity');
      assert.equal(row.seenSize, 5000, 'and the last known size');
    }
  }
  assert.deepEqual([], said, 'the SendMessage at 5100 is the run\'s own: no "has not messaged" line');
});

test('A, unknown, A smaller than it was last seen: another transcript, a first sight', () => {
  let rows = new Map();
  for (const [t, mm] of [
    [0, m('idle', { transcriptId: 'A', transcriptSize: 5000 })],
    [1 * MIN, m('running', { transcriptId: 'A', transcriptSize: 5100 })],
    [2 * MIN, m('idle', { transcriptId: null, transcriptSize: null })],
    [3 * MIN, m('idle', { transcriptId: 'A', transcriptSize: 100 })],     // rewritten smaller
  ]) rows = rp.watchStep(rows, [mm], { now: t, ...OPTS }).rows;
  assert.equal(rows.get('p\tapi').fresh, true, 'compared with the last known size (5100), not with nothing');
  assert.equal(rows.get('p\tapi').runAt, null, 'and no run carried over from the old file');
});
