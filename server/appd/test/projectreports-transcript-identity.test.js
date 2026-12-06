'use strict';
// A run's "reported or messaged since" clock reads the member's transcript
// from `runOffset`, the size the watch saw at its previous look. Between two
// looks the transcript can become another file — `/clear` starts a new one, a
// relaunch in place another — or be rewritten smaller. An offset taken in one
// file says nothing about another: the member is then seen for the FIRST time
// again (not news), never measured with an offset into another file.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const rp = require('../lib/projectreports');
const projectsLib = require('../lib/projects');
const sessreg = require('../lib/session-registry');
const { lift } = require('./lift-appd');

const MIN = 60_000;
const OPTS = { quietMs: 10 * MIN, stallMs: 30 * MIN, waitingMs: 15 * MIN };
const m = (state, extra = {}) => ({ key: 'p\tapi', role: 'api', name: 'p-api', claudeName: 'p/api', state, workAt: null, ...extra });

/** The SendMessage sits at byte 40 of transcript B: counted only from an offset into B itself. */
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

test('another transcript between two looks: a first sighting, not a run measured with the old file\'s offset', () => {
  const said = run([
    [0, m('idle', { transcriptId: 'A', transcriptSize: 5000 })],
    [1 * MIN, m('running', { transcriptId: 'B', transcriptSize: 200 })],   // /clear: a new file, SendMessage at byte 40
    [2 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
    [13 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
  ]);
  assert.deepEqual([], said, 'told "has not reported or messaged" from an offset taken in another file');
});

test('the same file rewritten smaller between two looks is another file too', () => {
  const said = run([
    [0, m('idle', { transcriptId: 'B', transcriptSize: 5000 })],
    [1 * MIN, m('running', { transcriptId: 'B', transcriptSize: 200 })],
    [2 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
    [13 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
  ]);
  assert.deepEqual([], said);
});

test('a spawn seen from its start is not one any more once its transcript changed', () => {
  // D holds no message; the run in it began before the look that first saw D:
  // seen from its middle, so not news — not "since the spawn" (that was in A).
  const said = run([
    [0, m('running', { transcriptId: 'A', transcriptSize: 10, fromStart: true, startAt: 0 })],
    [1 * MIN, m('running', { transcriptId: 'D', transcriptSize: 200, fromStart: true, startAt: 0 })],
    [2 * MIN, m('idle', { transcriptId: 'D', transcriptSize: 300, fromStart: true, startAt: 0 })],
    [13 * MIN, m('idle', { transcriptId: 'D', transcriptSize: 300, fromStart: true, startAt: 0 })],
  ]);
  assert.deepEqual([], said);
});

test('the same file, growing: the watch still counts the run (control)', () => {
  const said = run([
    [0, m('idle', { transcriptId: 'B', transcriptSize: 30 })],
    [1 * MIN, m('running', { transcriptId: 'B', transcriptSize: 200 })],   // its SendMessage at byte 40: this run's
    [2 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
    [13 * MIN, m('idle', { transcriptId: 'B', transcriptSize: 300 })],
  ]);
  assert.deepEqual([], said, 'a run that messaged is not news');
  const quiet = run([
    [0, m('idle', { transcriptId: 'C', transcriptSize: 100 })],
    [1 * MIN, m('running', { transcriptId: 'C', transcriptSize: 200 })],
    [2 * MIN, m('idle', { transcriptId: 'C', transcriptSize: 300 })],
    [13 * MIN, m('idle', { transcriptId: 'C', transcriptSize: 300 })],
  ]);
  assert.deepEqual(['quiet'], quiet, 'a run in one file, with no message in it, is still news');
});

const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch',
  'watchProject'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

test('through the daemon: /clear between two looks — the SendMessage in the new transcript is not missed', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-tid-'));
  try {
    const a = path.join(dir, 'a.jsonl');
    const b = path.join(dir, 'b.jsonl');
    fs.writeFileSync(a, `${'{"type":"user","x":"old work"}\n'.repeat(200)}`);   // ~6 KB
    fs.writeFileSync(b, '{"type":"assistant","message":{"content":[{"type":"tool_use","name":"SendMessage"}]}}\n');
    const p = { id: crypto.randomUUID(), name: 'P', slug: 'p', status: 'active', lead: member('p', 'lead'), members: [member('p', 'api')] };
    const w = { state: 'idle', transcript: a };
    const leadNotices = new Map();
    const box = lift(FNS, {
      fs, path, crypto, reportsLib: rp, projectsLib, sessreg, Buffer, process,
      REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
      reportsCache: new Map(), leadNotices, lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
      WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN, WATCH_STARTED_S: 5000, WATCH_SPAWN_SLACK_S: 300,
      log: () => { }, readSessionState: (n) => (n === 'p-api' ? { state: w.state, transcript: w.transcript } : null),
      sessionBorn: new Map(), lastWorkAt: () => null, lastWorkAtAsync: async () => null,
      sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    });
    const t0 = Date.now() - 60 * MIN;
    await box.watchProject(p, t0, {});
    w.state = 'running'; w.transcript = b; await box.watchProject(p, t0 + MIN, {});
    w.state = 'idle'; await box.watchProject(p, t0 + 2 * MIN, {});
    await box.watchProject(p, t0 + 13 * MIN, {});
    assert.deepEqual([], (leadNotices.get(p.id) || []).map((n) => n.kind),
      'told the lead it "has not reported or messaged" — measured from an offset into the old transcript');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
