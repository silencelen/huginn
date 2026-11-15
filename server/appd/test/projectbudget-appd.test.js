'use strict';
// The soft budget's daemon side (G5 step 3, fix round 2): which file a look
// reads for a member, and how the ledger is written and shown.
//
//   • memberTranscripts names a member's conversation AND its transcript from
//     ONE read of its session's state: a key from the pass's listing beside a
//     path from a later read filed one conversation's records under another's
//     entry (and the other read them again from byte 0).
//   • saveLedger never writes a ledger past the cap the reader refuses
//     (loadLedger would then skip every look of the project for good): the
//     conversations that ended before this week go first; if it is still too
//     big, the ledger on disk stays as it was, that is said once, and the
//     dashboard's view says its figure is stale instead of going quiet.
//   • the view says `unpriced` when some of the week's use has no price.
//
// The real functions, lifted out of huginn-appd.js (./lift-appd) with the real
// lib/projects, lib/projectbudget and lib/projectreports; a scratch folder for
// the store. No daemon, no tmux.

const { test, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const projects = require('../lib/projects');
const budgetLib = require('../lib/projectbudget');
const reportsLib = require('../lib/projectreports');
const { lift } = require('./lift-appd');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pbappd-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

const DAY = 24 * 3600 * 1000;
const T0 = 1_760_000_000_000;

// ------------------------------------------------------- item 5: one read, both

function memberWorld(state) {
  const project = {
    id: 'p1', slug: 'p', status: 'active',
    lead: { role: 'lead', name: 'p-lead', claudeName: 'p/lead', sessionId: 'conv-lead' },
    members: [
      { role: 'api', name: 'p-api', claudeName: 'p/api', sessionId: 'conv-stored' },
      { role: 'web', name: 'p-web', claudeName: 'p/web', sessionId: 'conv-web' },
    ],
  };
  const box = lift(['memberTranscripts'], {
    // The pass's listing: what the state said when the pass began.
    listSessions: async () => [
      { name: 'p-lead', claudeSessionId: 'conv-lead' },
      { name: 'p-api', claudeSessionId: 'conv-A' },
      { name: 'p-web', claudeSessionId: null },
    ],
    projectsLib: projects,
    readNativeRegistry: () => [],
    readSessionState: (name) => state[name] || null,
    findTranscriptFile: (sid) => `/claude/projects/slug/${sid}.jsonl`,
  });
  return { project, box };
}

test('memberTranscripts takes a member\'s conversation and its file from one read of its state', async () => {
  // Between the listing and this read the api pane moved to another conversation (a /clear, a resume).
  const { project, box } = memberWorld({
    'p-lead': { sessionId: 'conv-lead', transcript: '/claude/projects/slug/conv-lead.jsonl' },
    'p-api': { sessionId: 'conv-B', transcript: '/claude/projects/slug/conv-B.jsonl' },
  });
  const { withFiles } = await box.memberTranscripts(project);
  const pair = (role) => { const r = withFiles.find((m) => m.role === role); return [r.sessionId, r.transcript]; };
  assert.deepEqual(pair('api'), ['conv-B', '/claude/projects/slug/conv-B.jsonl'],
    'the key and the path name one conversation, never the listing\'s key beside the new file');
  assert.deepEqual(pair('lead'), ['conv-lead', '/claude/projects/slug/conv-lead.jsonl']);
  // No state to read: the key the join gave, and the file found by that same key.
  assert.deepEqual(pair('web'), ['conv-web', '/claude/projects/slug/conv-web.jsonl']);
});

test('a state that knows the conversation but not its file: the file is found by that conversation', async () => {
  const { project, box } = memberWorld({ 'p-api': { sessionId: 'conv-C', transcript: null } });
  const { withFiles } = await box.memberTranscripts(project);
  const r = withFiles.find((m) => m.role === 'api');
  assert.deepEqual([r.sessionId, r.transcript], ['conv-C', '/claude/projects/slug/conv-C.jsonl']);
});

test('a state that names a file but no conversation: the file is never paired with another conversation\'s key', async () => {
  const { project, box } = memberWorld({ 'p-api': { sessionId: null, transcript: '/claude/projects/slug/conv-B.jsonl' } });
  const { withFiles } = await box.memberTranscripts(project);
  const r = withFiles.find((m) => m.role === 'api');
  assert.deepEqual([r.sessionId, r.transcript], ['conv-A', '/claude/projects/slug/conv-A.jsonl']);
});

// ------------------------------------------- item 6: the cap, and the view

const MAX = 6000;
let worlds = 0;

function ledgerWorld() {
  const store = path.join(tmp, `store-${++worlds}`);
  const logs = [];
  const box = lift(['loadLedger', 'saveLedger', 'budgetView'], {
    budgetLib, reportsLib, fs, path, crypto, process, Buffer,
    BUDGET_STORE: store,
    BUDGET_LEDGER_MAX_BYTES: MAX,
    budgetPath: (id) => path.join(store, `${id}.json`),
    log: (l) => logs.push(l),
  }, 'const budgetReadSaid = new Set();\nconst budgetUnsaved = new Set();\nconst budgetTooBigSaid = new Set();');
  return { store, logs, box, file: (id) => path.join(store, `${id}.json`) };
}

const day = (ms) => new Date(ms).toISOString().slice(0, 10);

/** A ledger whose week began at T0: [live] conversations spent this week, [ended] ones last touched before it. */
function ledgerOf({ live = 1, ended = 0, pad = 0 } = {}) {
  const l = budgetLib.emptyLedger(T0);
  for (let i = 0; i < live; i++) {
    l.convs[`live-${i}`] = {
      files: { '.': { path: `/claude/projects/s/live-${i}.jsonl`, node: `1:${100 + i}`, off: 4000, hw: T0 + DAY, recent: [`req-${'x'.repeat(pad)}${i}`] } },
      week: { [`claude-opus-5 ${day(T0 + DAY)}`]: { output: 100_000 } },
      later: {},
    };
  }
  for (let i = 0; i < ended; i++) {
    l.convs[`ended-${i}`] = {
      files: { '.': { path: `/claude/projects/s/ended-${i}.jsonl`, node: `1:${900 + i}`, off: 9000, hw: T0 - DAY, recent: [`req-ended-${i}`] } },
      week: {},
      later: {},
    };
  }
  return l;
}

const size = (f) => fs.statSync(f).size;

test('saveLedger never writes past the cap: the conversations that ended before this week go first', () => {
  const w = ledgerWorld();
  const l = ledgerOf({ live: 2, ended: 60 });
  assert.ok(Buffer.byteLength(JSON.stringify(l)) > MAX, 'the ledger as stepped is over the cap');
  assert.equal(w.box.saveLedger('p1', l), true);
  assert.ok(size(w.file('p1')) <= MAX, `${size(w.file('p1'))} bytes`);
  const back = w.box.loadLedger('p1');
  assert.deepEqual(Object.keys(back.ledger.convs).sort(), ['live-0', 'live-1'], 'only what this week still needs');
  assert.ok(!w.logs.some((x) => /cap/.test(x)), w.logs.join('\n'));
});

test('a ledger still over the cap is not written: the old one stays, it is said once, and the view says stale', () => {
  const w = ledgerWorld();
  const project = { id: 'p2', budget: { weeklyUsd: 10 } };
  assert.equal(w.box.saveLedger('p2', ledgerOf({ live: 1 })), true);
  const kept = fs.readFileSync(w.file('p2'), 'utf8');
  const fresh = w.box.budgetView(project, T0 + 2 * DAY);
  assert.deepEqual(fresh, { weeklyUsd: 10, weekStart: T0, spentUsd: 2.5, percent: 25 }, 'a view of a ledger that was written');
  const big = ledgerOf({ live: 40, pad: 120 });
  assert.ok(Buffer.byteLength(JSON.stringify(big)) > MAX);
  assert.equal(w.box.saveLedger('p2', big), false, 'not written');
  assert.equal(w.box.saveLedger('p2', big), false);
  assert.equal(fs.readFileSync(w.file('p2'), 'utf8'), kept, 'the ledger on disk is the last one that fit');
  assert.equal(w.logs.filter((x) => /cap/.test(x)).length, 1, `said once: ${w.logs.join('\n')}`);
  assert.ok(fs.readdirSync(w.store).every((n) => !n.endsWith('.tmp')), 'no temporary file left behind');
  const view = w.box.budgetView(project, T0 + 2 * DAY);
  assert.deepEqual(view, { weeklyUsd: 10, weekStart: T0, spentUsd: 2.5, percent: 25, stale: true },
    'the last figure that was kept, said to be stale');
  // It fits again: written, and the view is no longer stale.
  assert.equal(w.box.saveLedger('p2', ledgerOf({ live: 2 })), true);
  assert.deepEqual(w.box.budgetView(project, T0 + 2 * DAY), { weeklyUsd: 10, weekStart: T0, spentUsd: 5, percent: 50 });
});

// ------------------------------------------------ item 7: the view says unpriced

test('the view says `unpriced` when some of this week\'s use has no price, and only then', () => {
  const w = ledgerWorld();
  const project = { id: 'p3', budget: { weeklyUsd: 10 } };
  const l = ledgerOf({ live: 1 });
  assert.equal(w.box.saveLedger('p3', l), true);
  assert.equal(w.box.budgetView(project, T0 + 2 * DAY).unpriced, undefined, 'sent only when true');
  l.convs['live-0'].week[`mystery-model-9 ${day(T0 + DAY)}`] = { output: 5000 };
  assert.equal(w.box.saveLedger('p3', l), true);
  assert.deepEqual(w.box.budgetView(project, T0 + 2 * DAY), { weeklyUsd: 10, weekStart: T0, spentUsd: 2.5, percent: 25, unpriced: true });
});

// ------------------- fix round 3: a ledger that cannot be read; a conversation not read in full

test('a ledger that cannot be read says stale, never "not measured yet": the last figure is not known', () => {
  const w = ledgerWorld();
  const project = { id: 'p4', budget: { weeklyUsd: 10 } };
  const none = { weeklyUsd: 10, weekStart: null, spentUsd: null, percent: null };
  assert.deepEqual(w.box.budgetView(project, T0 + 2 * DAY), none, 'no ledger yet: not measured yet');
  // Past the cap (a hand edit, another version): refused and kept as it is, and the view says so.
  fs.mkdirSync(w.store, { recursive: true });
  fs.writeFileSync(w.file('p4'), 'x'.repeat(MAX + 1));
  assert.deepEqual(w.box.budgetView(project, T0 + 2 * DAY), { ...none, stale: true });
  // Not a plain file.
  fs.unlinkSync(w.file('p4'));
  fs.mkdirSync(w.file('p4'));
  assert.deepEqual(w.box.budgetView(project, T0 + 2 * DAY), { ...none, stale: true });
  assert.deepEqual(w.logs, [], 'the dashboard\'s poll reads quietly');
});

test('the view says `incomplete` while a conversation of the ledger is partial, and only then', () => {
  const w = ledgerWorld();
  const project = { id: 'p5', budget: { weeklyUsd: 10 } };
  const l = ledgerOf({ live: 2 });
  assert.equal(w.box.saveLedger('p5', l), true);
  assert.equal(w.box.budgetView(project, T0 + 2 * DAY).incomplete, undefined, 'sent only when true');
  l.convs['live-1'].partial = true;
  assert.equal(w.box.saveLedger('p5', l), true);
  assert.deepEqual(w.box.budgetView(project, T0 + 2 * DAY), { weeklyUsd: 10, weekStart: T0, spentUsd: 5, percent: 50, incomplete: true });
});

test('a look counts what it can read of a conversation, says once what it could not, and the view says incomplete', async () => {
  const store = path.join(tmp, 'store-look');
  const root = path.join(tmp, 'claude-look');
  fs.mkdirSync(path.join(root, 'conv-1'), { recursive: true });
  // Its agents' folder can never be listed: a link to itself (ELOOP; root reads past permissions).
  fs.symlinkSync('subagents', path.join(root, 'conv-1', 'subagents'));
  const file = path.join(root, 'conv-1.jsonl');
  fs.writeFileSync(file, '');
  const project = { id: 'p6', slug: 'p6', name: 'P6', status: 'active', budget: { weeklyUsd: 10 }, lead: null };
  const logs = [];
  const box = lift(['loadLedger', 'saveLedger', 'budgetView', 'checkBudget'], {
    budgetLib, reportsLib, fs, path, crypto, process, Buffer,
    BUDGET_STORE: store,
    BUDGET_LEDGER_MAX_BYTES: MAX,
    budgetPath: (id) => path.join(store, `${id}.json`),
    log: (l) => logs.push(l),
    loadProject: () => project,
    memberTranscripts: async () => ({ withFiles: [{ sessionId: 'conv-1', transcript: file }] }),
    addLeadNotices: () => {},
    deliverPush: async () => {},
  }, 'const budgetReadSaid = new Set();\nconst budgetUnsaved = new Set();\nconst budgetTooBigSaid = new Set();\nconst budgetSkipSaid = new Set();');
  await box.checkBudget('p6', []);   // the week begins
  fs.appendFileSync(file, `${JSON.stringify({
    type: 'assistant', requestId: 'req-1', timestamp: new Date(Date.now() + 5).toISOString(),
    message: { role: 'assistant', model: 'claude-haiku-4-5', usage: { input_tokens: 0, output_tokens: 100_000 } },
  })}\n`);
  await box.checkBudget('p6', []);
  await box.checkBudget('p6', []);
  const view = box.budgetView(project);
  assert.ok(view.spentUsd > 0, `the transcript is counted: ${JSON.stringify(view)}`);
  assert.equal(view.incomplete, true);
  const said = logs.filter((x) => x.includes('conv-1'));
  assert.equal(said.length, 1, `said once: ${logs.join('\n')}`);
  assert.match(said[0], /ELOOP/);
  assert.match(said[0], /incomplete/);
});
