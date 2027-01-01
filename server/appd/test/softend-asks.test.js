'use strict';
// "Wrap up and end" ends no session on whose screen something asks. Claude Code says that somebody is needed once a question has stood for six seconds, and
// the word of its hook is `idle` until then: three seconds of that were enough for the end. So the screen is looked at before (lib/softend.js screenHolds).
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, RULE } = require('./asks-rig');
const { lift } = require('./lift-appd');
const { createPending, stepSoftEnd, screenHolds, KILL_STABLE_MS, UNREAD_MS } = require('../lib/softend');

// ---- by a clock of the test's own -------------------------------------------

/** The daemon's tick over one session that winds down, or [more]. `w.shows`: what the screens show then; `w.at(state, ms)`: a tick `ms` later; `w.ending`: while one is ended. */
function daemon(...more) {
  const w = { now: 1_000_000, state: 'running', shows: 'free', ended: false, asked: 0, log: [], ending: () => {} };
  const softEnds = new Map(['plum', ...more].map((name) => [name, createPending(w.now)]));
  softEnds.screens = async (names) => { w.asked += names.length; return new Map(names.map((name) => [name, w.shows])); };
  const box = lift(['softEndTick'], {
    softEnds, stepSoftEnd, screenHolds, path, archiveIntents: new Map(), sessionBorn: new Map(), Date: { now: () => w.now },
    log: (line) => w.log.push(line), sessionExists: async () => true, accountWait: () => null, headroomRead: async () => ({ value: null }),
    readSessionState: () => ({ state: w.state, sessionId: 'id' }), hardEndSession: async (name) => { w.ended = true; w.ending(); softEnds.delete(name); return { err: null }; },
  });
  w.at = async (state, ms = 0) => { w.state = state; w.now += ms; await box.softEndTick(); return w.ended ? 'ended' : softEnds.size ? 'waits' : 'called off'; };
  return w;
}
const settled = async (w) => { await w.at('running'); await w.at('idle', 1_000); };

test('with its message box there it is ended once it has been idle for so long, and its screen is not looked at before that', async () => {
  const w = daemon();
  await w.at('running');
  assert.deepEqual([await w.at('idle', 1_000), w.asked], ['waits', 0]);
  assert.deepEqual([await w.at('idle', KILL_STABLE_MS), w.asked], ['ended', 1]);
});

test('while something asks there it is not, however long that stands, and is called off once its person is told of it', async () => {
  const w = daemon();
  await settled(w);
  w.shows = 'asks';
  for (let i = 0; i < 20; i++) assert.equal(await w.at('idle', 10_000), 'waits');
  assert.equal(await w.at('attention', 10), 'called off');
  assert.match(w.log.join('|'), /plum needs its person, auto-end cancelled/);
});

test('a question that is answered before anybody was told of it holds the end up, and no more: the session goes on and is ended after that', async () => {
  const w = daemon();
  await settled(w);
  w.shows = 'asks';
  assert.equal(await w.at('idle', KILL_STABLE_MS), 'waits');
  w.shows = 'free';
  assert.equal(await w.at('running', 1_000), 'waits');
  assert.equal(await w.at('idle', 60_000), 'waits');
  assert.equal(await w.at('idle', KILL_STABLE_MS), 'ended');
});

test('a screen that nobody here can read, or that cannot be read at all, holds it up for as long as Claude Code takes to say that it asks', async () => {
  for (const shows of [null, undefined]) {
    const w = daemon();
    const at = (on, ms) => { w.shows = on; return w.at('idle', ms); };
    await settled(w);
    assert.deepEqual([await at(shows, KILL_STABLE_MS), await at(shows, UNREAD_MS - 1)], ['waits', 'waits']);
    assert.deepEqual([await at('asks', 60_000), await at(shows, 60_000)], ['waits', 'waits'], 'counted from when it was seen last');
    assert.equal(await at(shows, UNREAD_MS), 'ended');
  }
});

test('a second one that nobody can read, after the session went on, has that time as well', async () => {
  const w = daemon();
  await settled(w);
  w.shows = null;
  assert.equal(await w.at('idle', KILL_STABLE_MS), 'waits');
  assert.deepEqual([await w.at('running', 2_000), await w.at('idle', 60_000)], ['waits', 'waits']);
  assert.deepEqual([await w.at('idle', KILL_STABLE_MS), await w.at('idle', UNREAD_MS - 1)], ['waits', 'waits']);
  assert.equal(await w.at('idle', 1), 'ended');
});

test('a question that comes up in one session while another one is being ended holds its end up', async () => {
  const w = daemon('fig');
  w.ending = () => { w.shows = 'asks'; };
  await settled(w);
  await w.at('idle', KILL_STABLE_MS);
  assert.deepEqual(w.log.filter((line) => /ending/.test(line)), ['soft-end: plum settled, ending']);
});

// ---- the daemon itself -------------------------------------------------------

let R;
before(async () => { R = rig('endasks', { HUGINN_APPD_SCREEN_LOOK_MS: '700' }); await R.start(); });
after(() => R.end());

const DASH = '╌'.repeat(60);
const BOX = ['● Done', '', RULE, '❯ ', RULE, '  ⏵⏵ auto mode on'];
const ASKS = ['● Done', '', RULE, ' Bash command · from the general-purpose agent', DASH, ' sleep 900', DASH, ' Do you want to proceed?', ' ❯ No', '   Yes', '', ' tab to amend · esc to cancel'];
const VIEW = ['● It drew this', '', RULE, '  dialog waiting · ctrl+o to toggle'];
const UNREAD = ['● Done', '', RULE, ' Something new asks here', ' press y or n'];
const there = (s) => { try { R.tmux('has-session', '-t', `=${s.name}`); return true; } catch { return false; } };
/** One that was asked to wrap up and end, whose turn is over; then its screen shows [rows]. Comes back once the end would have been due. */
async function wrapsUp(rows, verb = 'soft-end', body = { auto: true }) {
  const dir = path.join(R.tmp, 'claude', 'projects', '-srv-orchard');
  fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${rows.length}-${Date.now()}.jsonl`);
  const line = (o) => fs.appendFileSync(transcript, `${JSON.stringify({ timestamp: new Date().toISOString(), ...o })}\n`);
  line({ type: 'user', message: { role: 'user', content: [{ type: 'text', text: 'Water the plums' }] } });
  const s = await R.session(BOX, { state: 'idle', transcript });
  const r = await R.post(`/v1/sessions/${s.name}/${verb}`, body);
  assert.ok(r.status === 200 || r.status === 202, r.text);
  await R.until('the phrase is typed', () => s.typed().length);
  for (let i = 0; i < 6; i++) { s.word('running'); await wait(250); }
  line({ type: 'assistant', message: { role: 'assistant', model: 'claude-opus-5-6', stop_reason: 'end_turn', content: [{ type: 'text', text: 'Done' }] } });
  s.shows(rows);
  for (let i = 0; i < 2; i++) { s.word('idle'); await wait(KILL_STABLE_MS + 300); }
  return s;
}

test('a session with its message box is ended', async () => {
  const s = await wrapsUp(BOX);
  await R.until('its end', () => !there(s));
});

test('one that asks is not, before Claude Code has said so and when it does: a question, one behind the transcript view, and one that nobody here can read', async () => {
  await Promise.all([ASKS, VIEW, UNREAD].map(async (rows) => {
    const s = await wrapsUp(rows);
    assert.ok(there(s), `ended with this on its screen:\n${rows.join('\n')}\n${R.log.slice(-800)}`);
    s.word('attention');
    await R.until('the end is called off', () => R.log.includes(`soft-end: ${s.name} needs its person, auto-end cancelled`));
    assert.ok(there(s));
  }));
});

test('nor is it put away into the archive', async () => {
  const s = await wrapsUp(ASKS, 'archive', { mode: 'graceful' });
  assert.ok(there(s), R.log.slice(-800));
  assert.doesNotMatch(R.log, new RegExp(`soft-end: ${s.name} settled`));
});
