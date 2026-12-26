'use strict';
// The notice of what was resumed after a usage limit, on a host whose account has changed since.
//
// The resume phrase is a message like any other. In a session that was started with another account it brings up Claude
// Code's question of how it goes on, and nothing runs. That question has a notice of its own
// (routes-account-choice.test.js), so this one does not call such a session resumed. Any other it does, also one of
// which it is not known whose it is.
//
// The apps have a rule of their own beside that notice: a session was resumed when its name leaves `headroom.stalled`
// in the watch digest while the session is listed still. So the name stays there until the choice is made.
//
// The daemon's own functions, lifted, over what became of each session and what is kept of the last switch.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const resumeLib = require('../lib/resume');
const { digest } = require('../lib/watch');
const { lift } = require('./appd-lift');

const OTHERS = { from: 'before', askedAt: 0 };
const UNKNOWN = { from: null, askedAt: 0 };

/** A daemon that has resumed these sessions: name -> how. [open]: name -> what is kept of it since the switch, [kept] beside it. */
async function resumed(how, { open = {}, kept = {}, chats = [] } = {}) {
  const said = [];
  const state = { arbiter: {}, sessions: Object.fromEntries(Object.keys(how).map((n) => [`id-${n}`, { stall: { at: 1 } }])) };
  const { fns } = lift(['applyResumes', 'hasToChoose'], {
    stallUndecided: new Set(), log: () => { }, GLYPH: { ok: '+' },
    resumeSession: async (rec, s) => `${s.name} (${how[s.name]})`,
    resumeStalledChats: async () => chats,
    accountChoice: { get: () => ({ account: 'now', ...kept, open: Object.fromEntries(Object.entries(open).map(([n, c]) => [`id-${n}`, c])) }) },
    deliverPush: async (a) => { said.push(a); return { sent: 1 }; }, deliverTelegram: async () => true,
  }, { constants: ['choiceOf'] });
  await fns.applyResumes({ state, settings: {}, now: 7, sessions: Object.keys(how).map((name) => ({ name, claudeSessionId: `id-${name}` })) });
  return { said: said.map((a) => [a.text, a.subject, a.payload.sessions]), at: state.arbiter.lastResumeAt };
}

test('a session that has yet to choose its account is not called resumed, however it got the message', async () => {
  const how = { typed: 'typed', queued: 'queued', native: 'native', on: 'typed' };
  assert.deepEqual(await resumed(how, { open: { typed: OTHERS, queued: OTHERS, native: OTHERS }, chats: ['A chat (re-run)'] }),
    { said: [['Usage limit reset · resumed: on (typed), A chat (re-run)', 'headroom', 'on,A']], at: 7 });
  assert.deepEqual(await resumed({ typed: 'typed' }, { open: { typed: OTHERS } }), { said: [], at: undefined }, 'nothing was');
  assert.deepEqual(await resumed({ typed: 'typed' }), { said: [['Usage limit reset · resumed: typed (typed)', 'typed', 'typed']], at: 7 });
});

test('one that only may have to choose is called resumed', async () => {
  const names = async (open, kept) => (await resumed(Object.fromEntries(Object.keys(open).map((n) => [n, 'typed'])), { open, kept })).said
    .map(([, , sessions]) => sessions).join();
  const open = { others: OTHERS, unknown: UNKNOWN, asked: { from: null, askedAt: 5 }, own: { from: 'now', askedAt: 0 } };
  assert.equal(await names(open), 'unknown,own');
  assert.equal(await names({ others: OTHERS }, { account: null }), 'others', 'nor is it known which account is in use');
  assert.equal(await names(open, { before: 'before' }), 'own', 'the look that tells whose they are goes on');
});

// ---- what the apps read in the watch digest -------------------------------------------------------------------------

const T0 = Date.parse('2026-12-25T10:00:00Z');
const REFUSAL = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl'), 'utf8').trimEnd().split('\n').at(-1));
const said = (type, content, more = {}) => ({ type, message: { role: type, content }, ...more });
const LIMIT = said('assistant', [{ type: 'text', text: "You've hit your session limit · resets 3:10am (America/Los_Angeles)" }], { isApiErrorMessage: true, apiErrorStatus: 429 });
const GOES_ON = said('user', resumeLib.NATIVE_CONTINUATION);
const ANSWER = said('assistant', [{ type: 'text', text: 'Done.' }]);

/** A daemon with these sessions, each of another account than the one in use, and an app that reads each of its digests. */
function watched(...names) {
  const at = (ms, r) => ({ ...r, timestamp: new Date(T0 + ms).toISOString() });
  const open = Object.fromEntries(names.map((n) => [`id-${n}`, { ...OTHERS }]));
  const state = { mode: 'ok', arbiter: {}, sessions: {} };
  const w = { listed: names, open, state, says: [], typed: 0 };
  const tails = Object.fromEntries(names.map((n) => [n, []]));
  const { fns } = lift(['sessionRecord', 'blankStall', 'noteStall', 'resumeSession', 'applyResumes', 'headroomFacts', 'headroomForSession', 'hasToChoose'], {
    stallUndecided: new WeakSet(), REGISTRY_UNREAD: Symbol('unread'), log: () => { }, GLYPH: {}, windowWords: () => '5-hour', clockOf: () => 'soon',
    resumeLib, headroomLib: { ladderedTo: () => null }, hstate: () => state, loadRegistry: () => ({}), loadSessionMeta: () => null,
    nativeRegistryEntry: async (id) => ({ sessionId: id, entrypoint: 'cli' }), headroomSessionTail: async (s) => ({ records: tails[s.name] }),
    RESUME_QUEUE_MAX_MS: 60_000, NATIVE_GRACE_MS: 90_000, resetSeenFor: () => true, settleResume: () => { },
    enqueueSend: async () => { w.typed += 1; return { delivered: false }; }, resumeStalledChats: async () => [],
    deliverPush: async () => ({ sent: 1 }), deliverTelegram: async () => true, accountChoice: { get: () => ({ account: 'now', open }) },
  }, { constants: ['choiceOf'] });
  let was = null;
  w.append = (name, ms, record) => tails[name].push(at(ms, record));
  w.stall = (name) => state.sessions[`id-${name}`].stall;
  w.row = (name) => fns.headroomForSession(`id-${name}`, { settings: {}, meta: null });
  /** One of the daemon's looks, [ms] after the first, and what the app says of the digest after it. */
  w.look = async (ms) => {
    const now = T0 + ms;
    const sessions = w.listed.map((name) => ({ name, claudeSessionId: `id-${name}`, state: 'running' }));
    for (const s of sessions) await fns.noteStall(fns.sessionRecord(state, s.claudeSessionId, s.name), s, {}, {}, now, tails[s.name]);
    await fns.applyResumes({ state, settings: { autoResume: true }, now, sessions, activeWindows: {}, resetWindows: new Map() });
    const d = digest(sessions, [], fns.headroomFacts());
    for (const n of d.headroom.stalled) if (was && !was.includes(n)) w.says.push(`${n} hit the limit`);
    for (const n of was || []) if (!d.headroom.stalled.includes(n) && n in d.sessions) w.says.push(`resumed: ${n}`);
    was = d.headroom.stalled;
  };
  return w;
}

test('an app does not take one that was refused, or asks, for resumed, until it has chosen', async () => {
  const w = watched('refused', 'asks', 'goes-on');
  delete w.open['id-goes-on'];
  await w.look(0);
  for (const n of w.listed) w.append(n, 1_000, LIMIT);
  await w.look(10_000);
  for (const n of w.listed) w.append(n, 20_000, GOES_ON);
  w.append('refused', 20_100, REFUSAL);
  w.append('goes-on', 25_000, ANSWER);
  for (const n of ['refused', 'asks']) w.open[`id-${n}`].askedAt = T0 + 20_100;
  for (const ms of [30_000, 40_000, 50_000]) await w.look(ms);
  const HIT = ['refused hit the limit', 'asks hit the limit', 'goes-on hit the limit'].sort();
  assert.deepEqual([w.says.slice(0, 3).sort(), w.says.slice(3)], [HIT, ['resumed: goes-on']]);
  // It has chosen, and Claude goes on.
  delete w.open['id-refused'];
  await w.look(60_000);
  assert.deepEqual(w.says.slice(4), ['resumed: refused']);
});

test('once it has chosen, nothing is said of it when the account changes again, or when it is asked again', async () => {
  const w = watched('a', 'b');
  await w.look(0);
  w.append('a', 1_000, LIMIT);
  await w.look(10_000);
  w.append('a', 20_000, GOES_ON);
  w.append('a', 20_100, REFUSAL);
  w.open['id-a'].askedAt = T0 + 20_100;
  await w.look(30_000);
  // The account changes before anybody has answered: it is the same question still.
  w.open['id-a'] = { ...w.open['id-a'] };
  await w.look(35_000);
  assert.deepEqual(w.says, ['a hit the limit']);
  delete w.open['id-a'];
  w.append('a', 40_000, ANSWER);
  await w.look(50_000);
  assert.deepEqual(w.says.splice(0), ['a hit the limit', 'resumed: a']);
  for (const ms of [60_000, 70_000]) {
    w.open['id-a'] = { ...OTHERS };
    await w.look(ms);
    delete w.open['id-a'];
    await w.look(ms + 5_000);
  }
  w.open['id-a'] = { ...OTHERS, askedAt: T0 + 80_000 };
  await w.look(85_000);
  delete w.open['id-a'];
  await w.look(90_000);
  assert.deepEqual(w.says, []);
});

test('that is all that is left of its limit, and it ends with the session', async () => {
  const w = watched('a', 'b');
  await w.look(0);
  w.append('a', 1_000, LIMIT);
  await w.look(10_000);
  w.append('a', 20_000, GOES_ON);
  w.append('a', 20_100, REFUSAL);
  w.open['id-a'].askedAt = T0 + 20_100;
  for (let day = 1; day <= 30; day++) await w.look(day * 24 * 3600_000);
  assert.deepEqual([w.says, w.typed, w.stall('a').at, w.row('a').stalled], [['a hit the limit'], 0, null, false]);
  assert.equal(resumeLib.pollShouldArm({ stalls: [w.stall('a')] }), false, 'nothing is looked at more often for it');
  w.listed = ['b'];
  delete w.state.sessions['id-a'];      // as the daemon does for one that has ended
  await w.look(31 * 24 * 3600_000);
  assert.deepEqual(w.says, ['a hit the limit']);
  w.listed = ['a', 'b'];                // another one by its name
  await w.look(32 * 24 * 3600_000);
  assert.deepEqual(w.says, ['a hit the limit']);
});
