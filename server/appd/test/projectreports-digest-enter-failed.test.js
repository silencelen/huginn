'use strict';
// The lead's digest is put back for another try ONLY on a settle that proves
// nothing was typed into the lead's live pane; every other failure is
// uncertain and goes the unconfirmed way (stamped, never typed again, still
// handed over by a plain pull).
//
// What the real queue settles, read off huginn-appd.js (failSend, pumpQueue,
// sendTextToPane, enterAfterLook, heldResult):
//   410  the session ended or was replaced (failSend): whatever was typed went with its pane
//   409  refused before typing (submitRefusal, EMPTY_BOX_GAVE_UP) — but a 409 that
//        carries `held` comes AFTER the paste: the text sits at a shell prompt
//   503  "could not reach the pane buffer": tmux refused the paste — but run()
//        kills a tmux call at 10 s, and a server that was only slow still runs it
//   500  the Enter after a paste that landed failed or timed out: typed
//   dropped  before it was typed, unless a dialog held it after its paste (`typedInBox`)
//
// The first test is a hostile check (G5 step 2, fix round 2): a paste
// held by a dialog (`typedInBox`), whose Enter then failed, was put back and
// typed a second time.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const reportsLib = require('../lib/projectreports');
const projectsLib = require('../lib/projects');
const sessreg = require('../lib/session-registry');
const { lift } = require('./lift-appd');

const MIN = 60_000;
const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch',
  'deliverDigests', 'watchProject'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });
const project = (slug, roles) => ({ id: crypto.randomUUID(), name: slug.toUpperCase(), slug, status: 'active', lead: member(slug, 'lead'), members: roles.map((r) => member(slug, r)) });
const flush = () => new Promise((r) => setImmediate(r));

/** One daemon over a scratch store, with a stand-in queue that keeps an entry per send as the real one does. */
function daemon(dir, w) {
  const sends = [];
  const sendQueues = new Map();
  const box = lift(FNS, {
    fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
    reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(),
    digestInFlight: new Map(), projectWatch: new Map(),
    DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN, WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN,
    WATCH_STARTED_S: 5000, log: () => { }, listProjects: () => w.projects, loadRegistry: () => w.reg,
    readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: null } : null), pendingSendCount: () => 0,
    sessionBorn: new Map(), lastWorkAt: () => null, lastWorkAtAsync: async () => null, sendQueues,
    sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    enqueueSend: (name, text, opts) => {
      const s = { name, text, opts, entry: { id: crypto.randomBytes(6).toString('hex'), typedInBox: false } };
      sends.push(s);
      if (!sendQueues.has(name)) sendQueues.set(name, { entries: [] });
      sendQueues.get(name).entries.push(s.entry);
      return Promise.resolve({ id: s.entry.id, position: sendQueues.get(name).entries.length, delivered: false });
    },
  });
  const settle = (s, v) => {
    const q = sendQueues.get(s.name);
    q.entries.splice(q.entries.indexOf(s.entry), 1);
    s.opts.onSettle(v);
  };
  return { box, sends, settle };
}

test('a digest typed into the box (held by a dialog) whose Enter then fails is not typed a second time', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-enterfail-'));
  try {
    const p = project('one', ['api']);
    const w = { projects: [p], reg: {}, state: { 'one-lead': 'idle' } };
    const { box, sends, settle } = daemon(dir, w);
    const t0 = Date.now();
    const file = (summary, at) => box.saveReports(p.id, reportsLib.addReport(box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary }, at)));

    file('first result', t0 - MIN);
    box.deliverDigests(t0);
    assert.equal(1, sends.length);
    await flush();
    // The paste went in; a dialog took the pane before the Enter (pumpQueue: `held`).
    sends[0].entry.typedInBox = true;
    // The dialog is answered; the queue presses Enter into the box and tmux fails
    // (or times out after the key went): enterAfterLook's `failed`, as the pump settles it.
    settle(sends[0], { delivered: false, submitted: null, result: { ok: false, code: 500, message: 'tmux: timed out' } });

    file('second result', t0 + MIN);
    box.deliverDigests(t0 + 2 * MIN);
    assert.equal(2, sends.length, 'the next digest goes');
    assert.equal(1, sends.filter((x) => x.text.includes('first result')).length,
      'a digest that was typed into the box is never typed again');
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

// Every way the queue settles a send that did not deliver, and what the digest does with it.
const PUT_BACK = [
  ['dropped before it was ever typed', { delivered: false, dropped: 'timeout' }, false],
  ['the session ended (failSend 410)', { delivered: false, submitted: null, result: { ok: false, code: 410, message: 'the session it was sent to has ended, so it was not delivered' } }, false],
  ['the session was replaced while a dialog held the paste (410)', { delivered: false, submitted: null, result: { ok: false, code: 410, message: 'the session it was sent to was replaced' } }, true],
  ['refused before typing: a shell prompt (409)', { delivered: false, submitted: null, result: { ok: false, code: 409, message: 'claude is not running here' } }, false],
  ['tmux refused the paste and said why (503)', { delivered: false, submitted: null, result: { ok: false, code: 503, message: 'could not reach the pane buffer', stderr: "can't find pane: =one-lead:" } }, false],
];
const UNCERTAIN = [
  ['the paste landed and its Enter failed in the same pass (500)', { delivered: false, submitted: null, result: { ok: false, code: 500, message: 'tmux: timed out' } }, false],
  ['typed, the submit not confirmed', { delivered: false, submitted: false, result: { ok: true, submitted: false } }, false],
  ['dropped after a dialog held its paste', { delivered: false, dropped: 'timeout' }, true],
  ['typed, then a shell took the pane: it sits at the prompt (409 with held)', { delivered: false, submitted: null, result: { ok: false, code: 409, held: { blockedBy: 'shell' }, message: 'it is sitting at a shell prompt, and it was NOT run' } }, false],
  ['refused after a dialog held its paste (409)', { delivered: false, submitted: null, result: { ok: false, code: 409, message: 'claude is not running here' } }, true],
  ['the paste call timed out: tmux said nothing, and may still run it (503)', { delivered: false, submitted: null, result: { ok: false, code: 503, message: 'could not reach the pane buffer', stderr: '' } }, false],
  ['the send threw midway (no code)', { delivered: false, submitted: null, result: { ok: false, message: 'boom' } }, false],
  ['nothing said at all', { delivered: false }, false],
];

async function outcome(v, typedInBox) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rpd-outcome-'));
  try {
    const p = project('one', ['api']);
    const w = { projects: [p], reg: {}, state: { 'one-lead': 'idle' } };
    const { box, sends, settle } = daemon(dir, w);
    const t0 = Date.now();
    box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'first result' }, t0 - MIN)]);
    box.deliverDigests(t0);
    await flush();
    sends[0].entry.typedInBox = typedInBox;
    settle(sends[0], v);
    const stamped = box.loadReports(p.id)[0];
    box.saveReports(p.id, reportsLib.addReport(box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary: 'second result' }, t0 + MIN)));
    box.deliverDigests(t0 + 2 * MIN);
    return { stamped, second: sends[1] ? sends[1].text : null };
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
}

for (const [what, v, typedInBox] of PUT_BACK) {
  test(`put back, typed once more: ${what}`, async () => {
    const { stamped, second } = await outcome(v, typedInBox);
    assert.equal(null, stamped.deliveredAt, 'nothing reached the lead: still waiting');
    assert.match(second, /first result/, 'it goes in the next digest');
    assert.doesNotMatch(second, /may not have arrived/, 'nothing reached the lead: nothing to doubt');
  });
}

for (const [what, v, typedInBox] of UNCERTAIN) {
  test(`uncertain, never typed again: ${what}`, async () => {
    const { stamped, second } = await outcome(v, typedInBox);
    assert.ok(stamped.deliveredAt, 'counted delivered');
    assert.equal(true, stamped.unconfirmed, 'unconfirmed');
    assert.doesNotMatch(second, /first result/, 'never typed a second time');
    assert.match(second, /may not have arrived/, 'the next digest says so');
  });
}

test('sendTypedNothing: the pure rule, and a settle that delivered is never "nothing typed"', () => {
  assert.equal(false, reportsLib.sendTypedNothing({ delivered: true }, false));
  assert.equal(false, reportsLib.sendTypedNothing(null, false));
  for (const [what, v, typedInBox] of PUT_BACK) assert.equal(true, reportsLib.sendTypedNothing(v, typedInBox), what);
  for (const [what, v, typedInBox] of UNCERTAIN) assert.equal(false, reportsLib.sendTypedNothing(v, typedInBox), what);
});
