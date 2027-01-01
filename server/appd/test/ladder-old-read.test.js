'use strict';
// The usage check asks for the transcripts of all sessions first, and notes what each of them is on as they come back. A move that waited for the end
// of a turn can land in between: what was read before it says nothing against it.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { between, lift } = require('./ladder-lift');
const headroomLib = require('../lib/headroom');

const ID = 'sid-plum';
const ACTION = { type: 'ladder_down', name: 'plum', claudeSessionId: ID, from: 'fable', to: 'opus' };

/** The part of the check that looks at the sessions. `reads()`: the model that the transcript names last when it is asked for, and when that was written. `c.meanwhile`: what
 *  happens before that is back. */
function check(reads) {
  const c = { meanwhile: () => {}, said: [] };
  const loop = between('  const listed = await listSessions();', '  // Prune records for sessions');
  const { box, resolvePendingLadder } = lift(['sessionRecord', 'noteSessionModel', 'resolvePendingLadder', 'blankStall'], {
    headroomLib, setImmediate, log: (l) => c.said.push(l), GLYPH: {}, deliverPush: async () => ({ sent: true }), deliverTelegram: async () => {}, saveHeadroomState: () => {},
    listSessions: async () => [{ name: 'plum', claudeSessionId: ID, state: 'running' }], noteStall: async () => {},
    headroomSessionTail: () => new Promise((done) => { const read = { records: [], model: reads() }; setImmediate(() => { c.meanwhile(); done(read); }); }),
    readSessionModel: (name, read) => ({ model: read.model[0], modelAt: read.model[1] }),
  }, { extra: `async function look(state, now, settings, activeWindows) {\n${loop}\n  return model;\n}` });
  c.look = (state) => box.look(state, Date.now(), headroomLib.defaults(), {});
  c.lands = (state, action = ACTION) => resolvePendingLadder(state, action, { result: { ok: true } });
  return c;
}
const waiting = () => ({ sessions: { [ID]: { name: 'plum', family: 'fable', ladder: { from: 'fable', to: 'opus', at: Date.now(), delivery: 'pending', sessionOnly: true } } } });

test('a transcript read before a move landed does not take the session off its rung', async () => {
  const state = waiting();
  const c = check(() => ['claude-fable-5-1', Date.now() - 60_000]);
  c.meanwhile = () => c.lands(state);
  const [row] = await c.look(state);
  const rec = state.sessions[ID];
  assert.deepEqual([rec.family, rec.ladder.delivery, headroomLib.ladderedTo(rec)], ['opus', 'confirmed', 'opus'], c.said.join('\n'));
  assert.equal(row.family, 'opus', 'nor does this check decide on what it was before');
});

test('what is read after it counts: the new family, and a way back that somebody else has taken', async () => {
  const state = waiting();
  let model = ['claude-fable-5-1', Date.now() - 60_000];
  const c = check(() => model);
  await c.look(state);
  assert.equal(state.sessions[ID].family, 'fable');
  c.lands(state);
  model = ['claude-opus-5-6', Date.now() + 1000];
  await c.look(state);
  assert.equal(state.sessions[ID].family, 'opus');
  model = ['claude-fable-5-1', Date.now() + 2000];
  await c.look(state);
  assert.equal(state.sessions[ID].family, 'fable');
  assert.equal(headroomLib.ladderedTo(state.sessions[ID]), null);
});

test('a move that a clock has stamped which was ahead, and was put right since, does not make everything old that is written after it', async () => {
  for (const [ahead, family] of [[3_600_000, 'fable'], [10 * 365 * 24 * 3_600_000, 'fable'], [20_000, 'opus']]) {
    const state = waiting();
    const c = check(() => ['claude-fable-5-1', Date.now() + 500]);      // somebody has put it back
    c.lands(state);
    state.sessions[ID].movedAt = Date.now() + ahead;
    for (let i = 0; i < 2; i++) await c.look(state);
    assert.equal(state.sessions[ID].family, family, `${ahead} ms`);
  }
});

test('nor does the reply from before the move, for as long as Claude Code has not written its own line of it: down, and back up', async () => {
  const state = waiting();
  const reply = Date.now() - 60_000;
  let model = ['claude-fable-5-1', reply];
  const c = check(() => model);
  c.lands(state);                                     // the hook said so
  for (let i = 0; i < 2; i++) await c.look(state);
  const rec = state.sessions[ID];
  assert.deepEqual([rec.family, headroomLib.ladderedTo(rec)], ['opus', 'opus'], c.said.join('\n'));
  model = ['Opus (1M context)', rec.movedAt - 20];    // its line is older than the word that the move had landed
  await c.look(state);
  assert.deepEqual([rec.family, rec.model], ['opus', 'Opus (1M context)']);

  rec.ladder = { ...rec.ladder, delivery: 'pending' };
  model = ['claude-opus-5-6', reply];
  c.lands(state, { ...ACTION, type: 'ladder_up', from: 'opus', to: 'fable' });
  await c.look(state);
  assert.deepEqual([rec.family, rec.ladder, rec.nativeSwitch.seenAt], ['fable', null, null], `taken for a switch of Claude Code's own: ${c.said.join('\n')}`);
});
