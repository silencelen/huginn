'use strict';
// The notice of what was resumed after a usage limit, on a host whose account has changed since.
//
// The resume phrase is a message like any other. In a session that was started with another account it brings up Claude
// Code's question of how it goes on, and nothing runs. That question has a notice of its own
// (routes-account-choice.test.js), so this one does not call such a session resumed. Any other it does, also one of
// which it is not known whose it is.
//
// The daemon's own applyResumes, lifted, over what became of each session and what is kept of the last switch.

const { test } = require('node:test');
const assert = require('node:assert');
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
