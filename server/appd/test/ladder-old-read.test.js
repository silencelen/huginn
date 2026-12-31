'use strict';
// The usage check asks for the transcripts of all sessions first, and notes what each of them is on as they come back. A move that waited for the end
// of a turn can land in between: what was read before it says nothing against it.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { between, lift } = require('./ladder-lift');
const headroomLib = require('../lib/headroom');

const ID = 'sid-plum';
const ACTION = { type: 'ladder_down', name: 'plum', claudeSessionId: ID, from: 'fable', to: 'opus' };

/** The part of the check that looks at the sessions. `reads()`: what the transcript says when it is asked for. `c.meanwhile`: what happens before that is back. */
function check(reads) {
  const c = { meanwhile: () => {}, said: [] };
  const loop = between('  const listed = await listSessions();', '  // Prune records for sessions');
  const { box, resolvePendingLadder } = lift(['sessionRecord', 'noteSessionModel', 'resolvePendingLadder', 'blankStall'], {
    headroomLib, setImmediate, log: (l) => c.said.push(l), GLYPH: {}, deliverPush: async () => ({ sent: true }), deliverTelegram: async () => {}, saveHeadroomState: () => {},
    listSessions: async () => [{ name: 'plum', claudeSessionId: ID, state: 'running' }], noteStall: async () => {},
    headroomSessionTail: () => new Promise((done) => { const read = { records: [], model: reads() }; setImmediate(() => { c.meanwhile(); done(read); }); }),
    readSessionModel: (name, read) => ({ model: read.model }),
  }, { extra: `async function look(state, now, settings, activeWindows) {\n${loop}\n  return model;\n}` });
  c.look = (state) => box.look(state, Date.now(), headroomLib.defaults(), {});
  c.lands = (state) => resolvePendingLadder(state, ACTION, { result: { ok: true } });
  return c;
}
const waiting = () => ({ sessions: { [ID]: { name: 'plum', family: 'fable', ladder: { from: 'fable', to: 'opus', at: Date.now(), delivery: 'pending', sessionOnly: true } } } });

test('a transcript read before a move landed does not take the session off its rung', async () => {
  const state = waiting();
  const c = check(() => 'claude-fable-5-1');
  c.meanwhile = () => c.lands(state);
  const [row] = await c.look(state);
  const rec = state.sessions[ID];
  assert.deepEqual([rec.family, rec.ladder.delivery, headroomLib.ladderedTo(rec)], ['opus', 'confirmed', 'opus'], c.said.join('\n'));
  assert.equal(row.family, 'opus', 'nor does this check decide on what it was before');
});

test('what is read after it counts: the new family, and a way back that somebody else has taken', async () => {
  const state = waiting();
  let model = 'claude-fable-5-1';
  const c = check(() => model);
  await c.look(state);
  assert.equal(state.sessions[ID].family, 'fable');
  c.lands(state);
  model = 'claude-opus-5-6';
  await c.look(state);
  assert.equal(state.sessions[ID].family, 'opus');
  model = 'claude-fable-5-1';
  await c.look(state);
  assert.equal(state.sessions[ID].family, 'fable');
  assert.equal(headroomLib.ladderedTo(state.sessions[ID]), null);
});
