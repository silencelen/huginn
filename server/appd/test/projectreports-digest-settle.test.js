'use strict';
// The lead's digest on every way its send can settle — landed, typed but not
// confirmed (the submit, or a dialog that took the pane after the paste),
// certainly not typed — and after a project DELETE; the waiting notices across
// a daemon restart; and a member lost while a digest is in flight.
//
// The real functions are lifted out of huginn-appd.js (lift-appd.js) and run
// against a scratch store with the world stubbed, as projectreports-daemon
// does. The send queue is a stand-in that records what would be typed and
// keeps an entry per send the way the real one does (`id`, `typedInBox`).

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

/** One daemon process over the store in [dir]; a second call over the same dir is a restart. */
function daemon(dir, w) {
  const sends = [];
  const sendQueues = new Map();
  const box = lift(FNS, {
    fs, path, crypto, reportsLib, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
    // As the daemon starts: the waiting notices read back from beside the store.
    reportsCache: new Map(), leadNotices: reportsLib.loadNotices(path.join(dir, 'reports')), lastNoticeDigest: new Map(),
    digestInFlight: new Map(), projectWatch: new Map(),
    DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN, WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN,
    WATCH_STARTED_S: 5000, log: () => { }, listProjects: () => w.projects, loadRegistry: () => w.reg,
    readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: null } : null), pendingSendCount: () => 0,
    sessionBorn: w.born, lastWorkAt: () => null, lastWorkAtAsync: async () => null, sendQueues,
    sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    enqueueSend: (name, text, opts) => {
      const s = { name, text, opts, entry: { id: crypto.randomBytes(6).toString('hex'), typedInBox: false } };
      sends.push(s);
      if (!sendQueues.has(name)) sendQueues.set(name, { entries: [] });
      sendQueues.get(name).entries.push(s.entry);
      // Queued behind the lead's turn: the first pass leaves it waiting.
      return Promise.resolve({ id: s.entry.id, position: sendQueues.get(name).entries.length, delivered: false });
    },
  });
  /** The queue lets go of the send and settles it with [v]. */
  const settle = (s, v) => {
    const q = sendQueues.get(s.name);
    q.entries.splice(q.entries.indexOf(s.entry), 1);
    s.opts.onSettle(v);
  };
  return { box, sends, settle };
}

function scratch(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), `rpd-settle-${t}-`));
  return { dir, done: () => fs.rmSync(dir, { recursive: true, force: true }) };
}

test('typed but not confirmed, or held by a dialog after the paste: never typed again; the next digest says it may not have arrived', async () => {
  const s = scratch('unsure');
  try {
    const p = project('one', ['api']);
    const w = { projects: [p], reg: {}, state: { 'one-lead': 'idle' }, born: new Map() };
    const d = daemon(s.dir, w);
    const t0 = Date.now();
    const file = (summary, at) => d.box.saveReports(p.id, reportsLib.addReport(d.box.loadReports(p.id), reportsLib.newReport(p.members[0], { summary }, at)));
    const typed = (word) => d.sends.filter((x) => x.text.includes(word)).length;

    // 1. A dialog took the pane after the paste; the queue later dropped it, still in the box.
    file('first result', t0 - MIN);
    d.box.deliverDigests(t0);
    await flush();
    d.sends[0].entry.typedInBox = true;
    d.settle(d.sends[0], { delivered: false, dropped: 'timeout' });
    d.box.deliverDigests(t0 + MIN);
    assert.equal(1, d.sends.length, 'the line about the previous digest does not send a digest on its own');
    const first = d.box.loadReports(p.id)[0];
    assert.ok(first.deliveredAt && first.unconfirmed === true, 'counted delivered, unconfirmed');
    assert.equal(true, reportsLib.reportRow(first).unconfirmed, 'and a pull or the API says so');

    // 2. The next digest opens with that line, and does not repeat the report.
    file('second result', t0 + MIN);
    d.box.deliverDigests(t0 + 2 * MIN);
    assert.equal(2, d.sends.length);
    const lines = d.sends[1].text.split('\n');
    assert.match(lines[0], /^\[Huginn\] The previous digest may not have arrived/);
    // Exactly what is true: a plain pull hands that digest's reports over (unread).
    assert.match(lines[0], /`reports` lists what you have not read yet, that digest's reports included/);
    assert.match(lines[1], /^\[Huginn\] Project digest: 1 report since the last one/);
    assert.equal(1, typed('first result'), 'never typed twice');

    // 3. Pasted, submit not confirmed (the queue's {delivered:false, submitted:false}): the same.
    await flush();
    d.settle(d.sends[1], { delivered: false, submitted: false, result: { ok: true, submitted: false } });
    file('third result', t0 + 3 * MIN);
    d.box.deliverDigests(t0 + 4 * MIN);
    assert.equal(3, d.sends.length);
    assert.equal(1, typed('second result'), 'never typed twice');
    assert.match(d.sends[2].text, /^\[Huginn\] The previous digest may not have arrived/);
    await flush();
    d.settle(d.sends[2], { delivered: true, submitted: true });

    // 4. Landed: the line is said once and gone.
    file('fourth result', t0 + 5 * MIN);
    d.box.deliverDigests(t0 + 6 * MIN);
    assert.equal(4, d.sends.length);
    assert.doesNotMatch(d.sends[3].text, /may not have arrived/);
    assert.equal(null, d.box.loadReports(p.id).find((r) => r.summary === 'third result').unconfirmed ?? null, 'landed: confirmed');
  } finally { s.done(); }
});

test('a send that certainly typed nothing is put back and goes once more, never twice', async () => {
  const s = scratch('putback');
  try {
    const p = project('one', ['api']);
    const w = { projects: [p], reg: {}, state: { 'one-lead': 'idle' }, born: new Map() };
    const d = daemon(s.dir, w);
    const t0 = Date.now();
    d.box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: 'only result' }, t0 - MIN)]);
    d.box.deliverDigests(t0);
    await flush();
    d.settle(d.sends[0], { delivered: false, dropped: 'timeout' });   // dropped before it was ever typed
    d.box.deliverDigests(t0 + MIN);
    assert.equal(2, d.sends.length, 'put back: goes once more');
    assert.doesNotMatch(d.sends[1].text, /may not have arrived/, 'nothing reached the lead: nothing to doubt');
    await flush();
    d.settle(d.sends[1], { delivered: false, submitted: null, result: { ok: false, code: 410, message: 'the session it was sent to has ended' } });
    d.box.deliverDigests(t0 + 2 * MIN);
    assert.equal(3, d.sends.length, 'a failed paste is put back too');
    await flush();
    d.settle(d.sends[2], { delivered: true, submitted: true });
    d.box.deliverDigests(t0 + 30 * MIN);
    assert.equal(3, d.sends.length, 'never again once landed');
  } finally { s.done(); }
});

test('a digest that settles after its project was deleted remakes no store and no notices', async () => {
  const s = scratch('deleted');
  try {
    const ps = [project('aa', ['api']), project('bb', ['api']), project('cc', ['api'])];
    const w = { projects: [...ps], reg: {}, state: { 'aa-lead': 'idle', 'bb-lead': 'idle', 'cc-lead': 'idle' }, born: new Map() };
    const d = daemon(s.dir, w);
    const t0 = Date.now();
    for (const p of ps) {
      d.box.saveReports(p.id, [reportsLib.newReport(p.members[0], { summary: `${p.slug} result` }, t0 - MIN)]);
      d.box.addLeadNotices(p.id, [reportsLib.endedNotice({ role: 'web', name: `${p.slug}-web`, claudeName: `${p.slug}/web` }, `${p.id}\tweb`, t0 - MIN)]);
    }
    d.box.deliverDigests(t0);
    assert.equal(3, d.sends.length);
    await flush();
    // DELETE, as the route does it: the store, the watch, the notices, the record.
    for (const p of ps) {
      fs.unlinkSync(d.box.reportsPath(p.id));
      d.box.reportsCache.delete(p.id);
      d.box.forgetWatch(p.id);
      reportsLib.saveNotices(path.join(s.dir, 'reports'), p.id, []);
    }
    w.projects = [];
    d.settle(d.sends[0], { delivered: true, submitted: true });
    d.settle(d.sends[1], { delivered: false, dropped: 'timeout' });
    d.settle(d.sends[2], { delivered: false, submitted: false, result: { ok: true, submitted: false } });
    assert.deepEqual([], fs.readdirSync(path.join(s.dir, 'reports')), 'nothing written for a deleted project');
    assert.equal(0, d.box.leadNotices.size);
    assert.equal(0, d.box.digestInFlight.size);
  } finally { s.done(); }
});

test('waiting notices survive a daemon restart, and "N min" is counted when the digest goes', async () => {
  const s = scratch('restart');
  try {
    const p = project('one', ['api']);
    const w = { projects: [p], reg: {}, state: { 'one-lead': 'running', 'one-api': 'idle' }, born: new Map([['one-api', 4000]]) };
    const a = daemon(s.dir, w);
    const t0 = Date.now() - 60 * MIN;
    const look = (d, t) => d.box.watchProject(p, t, w.reg);
    await look(a, t0);
    w.state['one-api'] = 'running'; await look(a, t0 + MIN);
    w.state['one-api'] = 'idle'; await look(a, t0 + 2 * MIN);
    await look(a, t0 + 13 * MIN);                    // quiet, held for the busy lead
    a.box.deliverDigests(t0 + 13 * MIN);
    assert.equal(0, a.sends.length);
    // The daemon restarts; the lead goes idle 38 minutes after the member did.
    const b = daemon(s.dir, w);
    w.state['one-lead'] = 'idle';
    b.box.deliverDigests(t0 + 40 * MIN);
    assert.equal(1, b.sends.length, 'the notice outlived the restart');
    assert.match(b.sends[0].text, /one\/api finished a turn 38 min ago/, 'counted at send time, not when it was written');
    b.sends[0].opts.onSettle({ delivered: true });
    assert.equal(false, fs.existsSync(reportsLib.noticesPath(path.join(s.dir, 'reports'), p.id)), 'said: gone from disk too');
  } finally { s.done(); }
});

test('a member lost while a digest is in flight: the watch itself drops its last-turn line', async () => {
  const s = scratch('inflight');
  try {
    const p = project('one', ['api', 'web']);
    const w = { projects: [p], reg: {}, state: { 'one-lead': 'running', 'one-api': 'idle', 'one-web': 'idle' }, born: new Map([['one-api', 4000], ['one-web', 4000]]) };
    const d = daemon(s.dir, w);
    const t0 = Date.now() - 60 * MIN;
    const look = (t) => d.box.watchProject(p, t, w.reg);
    await look(t0);
    // web files an urgent report: typed at once, and it stays in flight.
    d.box.saveReports(p.id, [reportsLib.newReport(p.members[1], { summary: 'blocked', urgent: true }, t0)]);
    d.box.deliverDigests(t0);
    assert.equal(1, d.sends.length);
    w.state['one-api'] = 'running'; await look(t0 + MIN);
    w.state['one-api'] = 'idle'; await look(t0 + 2 * MIN);
    await look(t0 + 13 * MIN);                       // quiet, queued while the digest is in flight
    assert.deepEqual(['api:quiet'], d.box.liveNotices(p.id, w.reg).map((n) => `${n.role}:${n.kind}`));
    // The server takes api (a restore under way) and gives it back; then the digest lands.
    w.reg['one-api'] = { name: 'one-api', lostAt: 77, lostCause: 'oom', restorePending: true };
    await look(t0 + 14 * MIN);
    w.reg['one-api'] = { name: 'one-api' }; w.born.set('one-api', 9000);
    await look(t0 + 20 * MIN);
    await flush();
    d.settle(d.sends[0], { delivered: true, submitted: true });
    w.state['one-lead'] = 'idle';
    d.box.deliverDigests(t0 + 21 * MIN);
    const typed = d.sends.map((x) => x.text).join('\n---\n');
    assert.doesNotMatch(typed, /one\/api finished a turn/, `a pre-loss line reached the lead:\n${typed}`);
  } finally { s.done(); }
});
