'use strict';
// The notice of what was resumed after a usage limit, on a host whose account has changed since.
//
// The resume phrase is a message like any other. In a session that was started with another account it brings up Claude
// Code's question of how it goes on, and nothing runs. That question has a notice of its own
// (routes-account-choice.test.js), so this one does not call such a session resumed.
//
// The daemon's own applyResumes, lifted, over what became of each session.

const { test } = require('node:test');
const assert = require('node:assert');
const { lift } = require('./appd-lift');

/** A daemon that has resumed these sessions: name -> how. [choosing]: those that have yet to choose their account. */
async function resumed(how, { choosing = [], chats = [] } = {}) {
  const said = [];
  const state = { arbiter: {}, sessions: Object.fromEntries(Object.keys(how).map((n) => [`id-${n}`, { stall: { at: 1 } }])) };
  const { fns } = lift(['applyResumes'], {
    stallUndecided: new Set(), log: () => { }, GLYPH: { ok: '+' },
    resumeSession: async (rec, s) => `${s.name} (${how[s.name]})`,
    resumeStalledChats: async () => chats,
    choiceOf: ({ sessionId }) => (choosing.includes(sessionId.slice(3)) ? { from: 'before', askedAt: 0 } : null),
    deliverPush: async (a) => { said.push(a); return { sent: 1 }; }, deliverTelegram: async () => true,
  });
  await fns.applyResumes({ state, settings: {}, now: 7, sessions: Object.keys(how).map((name) => ({ name, claudeSessionId: `id-${name}` })) });
  return { said: said.map((a) => [a.text, a.subject, a.payload.sessions]), at: state.arbiter.lastResumeAt };
}

test('a session that has yet to choose its account is not called resumed, however it got the message', async () => {
  const how = { typed: 'typed', queued: 'queued', native: 'native', on: 'typed' };
  assert.deepEqual(await resumed(how, { choosing: ['typed', 'queued', 'native'], chats: ['A chat (re-run)'] }),
    { said: [['Usage limit reset · resumed: on (typed), A chat (re-run)', 'headroom', 'on,A']], at: 7 });
  assert.deepEqual(await resumed({ typed: 'typed' }, { choosing: ['typed'] }), { said: [], at: undefined }, 'nothing was');
  assert.deepEqual(await resumed({ typed: 'typed' }), { said: [['Usage limit reset · resumed: typed (typed)', 'typed', 'typed']], at: 7 });
});
