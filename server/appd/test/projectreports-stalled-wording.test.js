'use strict';
// "stalled" and "waiting" lines say only what was seen. They wait for the
// lead (busy, or the 15-min notice gap) while the member may write again or
// the owner answer, so they are re-checked as the digest goes (noticesNow's
// `still`): no longer true, the line is left out; still true, its minutes run
// to that check (`checkedAt`); not checkable, it says what the watch's look saw
// (`forMs`). "quiet" ("finished a turn N min ago") counts to send time as before.
//
// The first test is a hostile check (G5 step 2, fix round 2): the
// stalled line claimed 54 min of "nothing new" the watch never saw.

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
const m = (state, extra = {}) => ({ key: 'p\tapi', role: 'api', name: 'p-api', claudeName: 'p/api', state, workAt: null, transcriptSize: 100, ...extra });

test('a stalled line does not claim more stall than the watch saw', () => {
  let w = rp.watchStep(new Map(), [m('idle')], { now: 0, ...OPTS });
  w = rp.watchStep(w.rows, [m('running', { workAt: 1 * MIN })], { now: 1 * MIN, ...OPTS });
  w = rp.watchStep(w.rows, [m('running', { workAt: 1 * MIN })], { now: 40 * MIN, ...OPTS });
  assert.equal(1, w.notices.length);
  const stalled = w.notices[0];
  assert.equal('stalled', stalled.kind);
  // The next look sees new transcript output, then the member finishes.
  w = rp.watchStep(w.rows, [m('running', { workAt: 41 * MIN, transcriptSize: 900 })], { now: 41 * MIN, ...OPTS });
  w = rp.watchStep(w.rows, [m('idle', { workAt: 44 * MIN, transcriptSize: 950 })], { now: 45 * MIN, ...OPTS });
  // With nothing to check against, nothing removes it...
  assert.deepEqual([stalled], rp.noticesNow([stalled], () => null), 'nothing removes it');
  const line = rp.noticeLine(stalled, 55 * MIN);
  const mins = Number(/working for (\d+) min/.exec(line)[1]);
  assert.ok(mins <= 40, `"${line}" — the watch saw new output at 41 min; 54 min of "nothing new" was never seen`);
  // ...and the check as the digest goes leaves it out: the member wrote again.
  assert.deepEqual([], rp.noticesNow([stalled], () => null, { now: 55 * MIN, still: () => false }));
});

test('noticesNow `still`: false leaves the line out, true counts to the check, unknown says what the look saw', () => {
  const stalled = { key: 'p\tapi', role: 'api', name: 'p-api', claudeName: 'p/api', kind: 'stalled', forMs: 31 * MIN, sinceAt: 1 * MIN, at: 32 * MIN };
  const waiting = { key: 'p\tweb', role: 'web', name: 'p-web', claudeName: 'p/web', kind: 'waiting', forMs: 15 * MIN, sinceAt: 10 * MIN, at: 25 * MIN };
  const quiet = { key: 'p\tdb', role: 'db', name: 'p-db', claudeName: 'p/db', kind: 'quiet', forMs: 10 * MIN, sinceAt: 20 * MIN, at: 30 * MIN };
  const asked = [];
  const still = (v) => (n) => { asked.push(n.kind); return v; };

  // Still true at 60 min: the minutes run to that check.
  const kept = rp.noticesNow([stalled, waiting, quiet], () => null, { now: 60 * MIN, still: still(true) });
  assert.deepEqual(['stalled', 'waiting'], asked, 'only stalled and waiting are re-checked');
  assert.match(rp.noticeLine(kept[0], 60 * MIN), /p\/api has been working for 59 min with nothing new/);
  assert.match(rp.noticeLine(kept[1], 60 * MIN), /p\/web has been waiting 50 min on a question/);
  assert.match(rp.noticeLine(kept[2], 60 * MIN), /p\/db finished a turn 40 min ago/, 'quiet counts to send time, unchanged');

  // No longer true: left out; quiet stays.
  assert.deepEqual(['quiet'], rp.noticesNow([stalled, waiting, quiet], () => null, { now: 60 * MIN, still: still(false) }).map((n) => n.kind));

  // Not checkable: what the look saw, never a stale earlier check.
  const old = { ...stalled, checkedAt: 45 * MIN };
  const unk = rp.noticesNow([old, waiting], () => null, { now: 60 * MIN, still: still(null) });
  assert.equal(undefined, unk[0].checkedAt);
  assert.match(rp.noticeLine(unk[0], 60 * MIN), /working for 31 min/);
  assert.match(rp.noticeLine(unk[1], 60 * MIN), /waiting 15 min/);

  // A member lost with its server: its turn lines go, as before, whatever `still` says.
  assert.deepEqual([], rp.noticesNow([stalled], () => ({ at: 1, state: 'kept' }), { now: 60 * MIN, still: still(true) }));
});

const FNS = ['reportsPath', 'loadReports', 'saveReports', 'addLeadNotices', 'setLeadNotices', 'liveNotices', 'forgetWatch',
  'deliverDigests', 'watchProject', 'stalledWorkAt'];
const member = (slug, role) => ({ role, name: `${slug}-${role}`, claudeName: `${slug}/${role}`, sessionId: null, spawnedAt: 1000, endedAt: null });

/**
 * The daemon's watch and digest over a scratch store; `work[name]` is the member's last transcript record (s).
 * [extra] replaces any of the sandbox's names (a test's own readSessionState or lastWorkAtAsync).
 */
function daemon(dir, w, extra = {}) {
  const sends = [];
  const box = lift(FNS, {
    fs, path, crypto, reportsLib: rp, projectsLib, sessreg, Buffer, process,
    REPORTS_STORE: path.join(dir, 'reports'), STATE_DIR: path.join(dir, 'state'),
    reportsCache: new Map(), leadNotices: new Map(), lastNoticeDigest: new Map(), digestInFlight: new Map(), projectWatch: new Map(),
    DIGEST_SETTLE_MS: 20_000, NOTICE_GAP_MS: 15 * MIN, WATCH_QUIET_MS: 10 * MIN, WATCH_STALL_MS: 30 * MIN, WATCH_WAITING_MS: 15 * MIN,
    WATCH_STARTED_S: 5000, log: () => { }, listProjects: () => w.projects, loadRegistry: () => w.reg,
    readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: w.transcript } : null), pendingSendCount: () => 0,
    sessionBorn: new Map(), lastWorkAt: (file) => (file && w.work[w.reading] != null ? w.work[w.reading] : null),
    lastWorkAtAsync: async (file) => (file && w.work[w.reading] != null ? w.work[w.reading] : null),
    sentMessageSinceAsync: require('../lib/transcript').sentMessageSinceAsync,
    enqueueSend: (name, text, opts) => { sends.push({ name, text, opts }); return new Promise(() => { }); },
    ...extra,
  });
  return { box, sends };
}

test('through the daemon: a waiting line is left out once answered or another question, kept as seen across a restart', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-waiting-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'P', slug: 'p', status: 'active', lead: member('p', 'lead'), members: [member('p', 'api')] };
    const w = { projects: [p], reg: {}, state: { 'p-lead': 'running', 'p-api': 'attention' }, transcript: null, work: {}, reading: 'p-api' };
    const d = daemon(dir, w);
    const key = projectsLib.absenceKey(p.id, 'api');
    const waiting = { key, role: 'api', name: 'p-api', claudeName: 'p/api', kind: 'waiting', forMs: 15 * MIN, sinceAt: 10 * MIN, at: 25 * MIN };
    d.box.setLeadNotices(p.id, [waiting]);
    const live = () => d.box.liveNotices(p.id, {}, 60 * MIN);
    // A restart: the watch has no row, or only a first sight — it cannot tell: as seen.
    assert.match(rp.noticeLine(live()[0], 60 * MIN), /waiting 15 min/);
    d.box.projectWatch.set(key, { state: 'attention', since: 58 * MIN, fresh: true });
    assert.match(rp.noticeLine(live()[0], 60 * MIN), /waiting 15 min/);
    // The watch saw this question from its start: still asking, counted to now.
    d.box.projectWatch.set(key, { state: 'attention', since: 10 * MIN, fresh: false });
    assert.match(rp.noticeLine(live()[0], 60 * MIN), /waiting 50 min/);
    // It saw the member leave the question and ask again: another question.
    d.box.projectWatch.set(key, { state: 'attention', since: 40 * MIN, fresh: false });
    assert.deepEqual([], live());
    // Answered: running again.
    w.state['p-api'] = 'running';
    d.box.projectWatch.set(key, { state: 'attention', since: 10 * MIN, fresh: false });
    assert.deepEqual([], live());
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});

test('through the daemon: a stalled line that waited for a busy lead is left out once the member wrote again', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-stall-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'P', slug: 'p', status: 'active', lead: member('p', 'lead'), members: [member('p', 'api')] };
    const transcript = path.join(dir, 'api.jsonl');
    fs.writeFileSync(transcript, '{}\n');
    const w = { projects: [p], reg: {}, state: { 'p-lead': 'running', 'p-api': 'idle' }, transcript, work: {}, reading: 'p-api' };
    const d = daemon(dir, w);
    const t0 = Date.now() - 120 * MIN;
    const look = (t) => d.box.watchProject(p, t, w.reg);
    await look(t0);
    w.state['p-api'] = 'running'; w.work['p-api'] = (t0 + MIN) / 1000; await look(t0 + MIN);
    await look(t0 + 40 * MIN);                                  // stalled since t0+1m, said; the lead is busy
    d.box.deliverDigests(t0 + 41 * MIN);
    assert.equal(0, d.sends.length, 'held for the busy lead');

    // Case 1: still stalled when the lead is free at 70 min: the minutes run to then.
    w.state['p-lead'] = 'idle';
    d.box.deliverDigests(t0 + 70 * MIN);
    assert.equal(1, d.sends.length);
    assert.match(d.sends[0].text, /p\/api has been working for 69 min with nothing new/);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }

  const dir2 = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-stall2-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'P', slug: 'p', status: 'active', lead: member('p', 'lead'), members: [member('p', 'api')] };
    const transcript = path.join(dir2, 'api.jsonl');
    fs.writeFileSync(transcript, '{}\n');
    const w = { projects: [p], reg: {}, state: { 'p-lead': 'running', 'p-api': 'idle' }, transcript, work: {}, reading: 'p-api' };
    const d = daemon(dir2, w);
    const t0 = Date.now() - 120 * MIN;
    const look = (t) => d.box.watchProject(p, t, w.reg);
    await look(t0);
    w.state['p-api'] = 'running'; w.work['p-api'] = (t0 + MIN) / 1000; await look(t0 + MIN);
    await look(t0 + 40 * MIN);
    // Case 2: the member writes again at 41 min, before the lead is free.
    w.work['p-api'] = (t0 + 41 * MIN) / 1000;
    w.state['p-lead'] = 'idle';
    d.box.deliverDigests(t0 + 70 * MIN);
    assert.equal(0, d.sends.length, 'the only line is no longer true: nothing to type');
  } finally { fs.rmSync(dir2, { recursive: true, force: true }); }
});

// Hostile check (P3b, R1): stalledWorkAt reads the members one after another
// before deliverDigests looks the answers up, seconds on a slow disk. A member
// that works again meanwhile is no longer stalled when the lead is told, so its
// reading is taken again at the end when its transcript moved: during another
// member's read, or during its own (after its bytes were taken, which a stat
// after the read would not see).
async function stalledDuringPrefetch(during) {
  const readWork = require('../lib/transcript').lastWorkAtAsync;
  const rec = (ms) => `${JSON.stringify({ type: 'assistant', timestamp: new Date(ms).toISOString() })}\n`;
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-stall-prefetch-'));
  try {
    const p = { id: crypto.randomUUID(), name: 'P', slug: 'p', status: 'active', lead: member('p', 'lead'), members: [member('p', 'a'), member('p', 'b')] };
    const t0 = Date.now() - 120 * MIN;
    const file = { 'p-a': path.join(dir, 'a.jsonl'), 'p-b': path.join(dir, 'b.jsonl') };
    fs.writeFileSync(file['p-a'], rec(t0 + MIN));
    fs.writeFileSync(file['p-b'], rec(t0 + MIN));
    const w = { projects: [p], reg: {}, state: { 'p-lead': 'idle', 'p-a': 'running', 'p-b': 'running' }, transcript: null, work: {}, reading: null };
    let wrote = false;
    const aWorks = () => { if (!wrote) { wrote = true; fs.appendFileSync(file['p-a'], rec(t0 + 100 * MIN)); } };
    const reads = [];
    const d = daemon(dir, w, {
      readSessionState: (n) => (w.state[n] ? { state: w.state[n], transcript: file[n] || null } : null),
      lastWorkAtAsync: async (f) => {
        reads.push(path.basename(f));
        if (during === 'next' && f === file['p-b']) aWorks();
        const at = await readWork(f);
        if (during === 'own' && f === file['p-a']) aWorks();
        return at;
      },
    });
    const stalled = (role) => ({ key: projectsLib.absenceKey(p.id, role), role, name: `p-${role}`, claudeName: `p/${role}`, kind: 'stalled', forMs: 39 * MIN, sinceAt: t0 + MIN, at: t0 + 40 * MIN });
    d.box.setLeadNotices(p.id, [stalled('a'), stalled('b')]);
    d.box.deliverDigests(Date.now(), await d.box.stalledWorkAt());
    assert.ok(wrote, 'p/a wrote again during the prefetch');
    assert.equal(1, d.sends.length, 'p/b is still stalled, so a digest goes');
    assert.match(d.sends[0].text, /p\/b has been working for \d+ min with nothing new/);
    assert.doesNotMatch(d.sends[0].text, /p\/a has been working/, `p/a worked again before delivery (reads: ${reads.join(', ')})`);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
}

test('through the daemon: a stalled line is re-checked at delivery: its member wrote during the next member\'s read', () => stalledDuringPrefetch('next'));
test('through the daemon: a stalled line is re-checked at delivery: its member wrote during its own read', () => stalledDuringPrefetch('own'));
