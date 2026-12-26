'use strict';
// One session is answered for good, and the others that were started with the same account go on (lib/accountgoon.js):
// whom the daemon sends the one message, when, and that nobody gets a second one.
//
// The daemon's own part, lifted, on a clock of the test's: a look every ten seconds, as in the daemon. Claude Code's
// file, the transcripts and the queues of the sessions are in memory. What would read on the event loop is not there.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { lift, between } = require('./ladder-lift');
const accountSwitch = require('../lib/accountswitch');
const { carryAccountStops, decideAlerts } = require('../lib/alerts');

const uuid = (n) => `00000000-0000-4000-8000-0000000000${n}`;
const [A, B, C, ORG] = [uuid('a1'), uuid('b2'), uuid('c3'), uuid('0f')];
const pair = (x, y) => `oauth:${x}:${ORG}>oauth:${y}:${ORG}`;
const T0 = Date.UTC(2026, 11, 25, 12);
const S = 1000;
/** In seconds, as is said how long ago a session stopped. */
const HOUR = 3600;
const CONFIG = '/claude.json';
const MESSAGE = 'Go on from where you stopped.';
const copy = (o) => JSON.parse(JSON.stringify(o));

/** A host that is signed in to B. [kept]: what the daemon has in its account-choice.json as it starts. */
function host(kept = { slug: B, account: B, at: T0 - 3600 * S, open: {}, moves: [] }) {
  const w = { ms: T0, logs: [], stats: 0, reads: 0, lists: 0, typed: [], sessions: new Map(), files: new Set(), saves: true, listable: true, windows: {}, login: B, beforeRead: () => { } };
  let state = copy(kept);
  let gen = 0;
  w.kept = () => state;
  let config = { text: JSON.stringify({ oauthAccount: { accountUuid: B } }), at: T0 - 3600 * S, n: 1 };
  /** Claude Code writes its file. */
  w.writes = (o) => { config = { text: JSON.stringify({ oauthAccount: { accountUuid: w.login }, ...o }), at: w.ms, n: config.n + 1 }; };
  w.agrees = (...pairs) => w.writes({ approvedAccountMoves: Object.fromEntries(pairs.map((p) => [p, true])) });
  const statOf = ({ n, text, at }) => ({ dev: 1, ino: n, size: text.length, mtimeMs: at, ctimeMs: at });
  const of = (file) => w.sessions.get(path.basename(file));
  /** Its transcript is not to be read: the disk does not answer. */
  const dead = (file) => w.unread || !!of(file).unread;
  const st = (name) => {
    const s = w.sessions.get(name);
    return s && { state: s.word, stateSinceMs: s.since, stateSince: Math.floor(s.since / S), sessionId: s.id, transcript: `/t/${name}` };
  };
  /** A session that was started with [account] and stopped [ago] seconds back. */
  w.stopped = (name, ago = 60, { account = A, via = 'login', moved = true, ...over } = {}) => {
    const at = w.ms - ago * S;
    const note = Buffer.from(`${JSON.stringify({ type: 'session-owner', accountUuid: account, via })}\n`);
    w.sessions.set(name, { id: `id-${name}`, note, stop: { at, refusedAt: at, moved, message: false }, word: 'idle', since: at + S, holds: '', queue: [], row: {}, ...over });
    return w.sessions.get(name);
  };
  /** Claude goes on in it: an answer stands in its transcript. */
  w.works = (name) => {
    const s = w.sessions.get(name);
    const rec = { type: 'assistant', timestamp: new Date(w.ms).toISOString(), message: { role: 'assistant', content: [{ type: 'text', text: 'Done.' }] } };
    s.note = Buffer.concat([s.note, Buffer.from(`${JSON.stringify(rec)}\n`)]);
  };
  const pump = async (name) => {
    const s = w.sessions.get(name);
    const [entry] = s.queue;
    if (!entry) return;
    const settle = (v) => { s.queue.shift(); entry.opts.onSettle(v); };
    if (!(await entry.opts.still(entry, name))) return settle({ delivered: false, dropped: 'gone' });
    if (s.dialog || (s.holds && !entry.typedInBox)) return undefined;
    const r = await entry.opts.send(name, entry.text, { typed: !!entry.typedInBox });
    if (r.untyped) return settle({ delivered: false, dropped: 'gone' });
    if (r.held) { entry.typedInBox = true; return undefined; }
    return settle({ delivered: true, submitted: true });
  };
  class Clock extends Date { static now() { return w.ms; } }
  const L = lift(['accountWait', 'closeChoice', 'claudeConfig', 'choiceOf'], {
    Date: Clock, Map, Number, Object, process: { env: {} }, path, log: (m) => { w.logs.push(m); },
    accountSwitch, accountStop: require('../lib/accountstop'), accountGoOn: require('../lib/accountgoon'),
    typing: require('../lib/typing'), headroomLib: require('../lib/headroom'), normUuid: require('../lib/accounts').normUuid,
    accountDialogUp: (lines) => lines.includes('the question'),
    accountChoice: {
      get: () => state, set: (s) => { state = s; gen++; w.disk = copy(state); }, changed: () => { gen++; w.disk = copy(state); },
      generation: () => gen, savedThrough: async (g) => { assert.equal(g, gen); return w.saves; },
    },
    CLAUDE_CONFIG_PATH: CONFIG, HEADROOM_DIR: '/headroom',
    fs: { promises: {
      stat: async (f) => { assert.equal(f, CONFIG); w.stats++; return statOf(config); },
      access: async (f) => { if (!w.files.has(path.basename(f))) throw new Error('not there'); },
    } },
    stateFileLib: { changeKey: require('../lib/statefile').changeKey, readSmall: async (f, { cap }) => {
      w.reads++;
      w.beforeRead();
      return { st: statOf(config), ...(config.text.length > cap ? { text: null, refused: `is larger than ${cap} bytes` } : { text: config.text }) };
    } },
    transcriptSliceAsync: async (file, from, max) => { const { note } = of(file); return dead(file) ? null : { buf: note.subarray(from, from + max), size: note.length }; },
    lastWorkAtAsync: async (file) => (dead(file) ? null : Math.floor(((of(file).stop || {}).at || T0) / S)),
    accountStopAt: (file) => (of(file).stop ? { ...of(file).stop } : null), lastTurnAt: () => 'on',
    accountQuestionLook: async (name) => ({ up: !!w.sessions.get(name).asks, box: false }),
    loadSessionMetaAsync: async (id) => ({ ...([...w.sessions.values()].find((s) => s.id === id) || { row: {} }).row.headroom }),
    headroomForSession: (id, { meta }) => ({ autoResume: true, family: 'opus', ...meta }),
    readSessionState: st,
    listSessions: async () => { w.lists++; return w.look(); },
    pendingSendCount: (name) => w.sessions.get(name).queue.length + (w.sessions.get(name).others || 0),
    checkGates: async (name) => {
      const s = w.sessions.get(name);
      return { idle: !s.turn, paneWhy: s.dialog || s.asks ? 'modal' : null, starting: false, composer: true, shellMode: false, composerHolds: s.holds, sessionState: st(name), lines: s.asks ? ['the question'] : [] };
    },
    // Whether Claude Code has the pane for itself (`away`: it does not), whatever that shows.
    claudeAtPrompt: async (name, id) => { const s = w.sessions.get(name); return !s.away && s.id === id && !s.holds ? {} : null; },
    typeIntoClaude: async (name, text, id, { typed }) => {
      const s = w.sessions.get(name);
      if (!typed && (s.away || s.id !== id)) return { untyped: true };
      if (s.takes) { Object.assign(s, { takes: false, dialog: true, holds: text }); return { ok: true, submitted: false, held: { blockedBy: 'modal' } }; }
      w.typed.push([(w.ms - T0) / S, name, text]);
      s.stop.message = true;
      return { ok: true, submitted: true };
    },
    enqueueSend: async (name, text, opts) => {
      assert.deepEqual([opts.automated, opts.origin, opts.kind, opts.bareCaret], [true, 'account', 'goOn', true]);
      const s = w.sessions.get(name);
      assert.equal(w.disk.told[s.id], s.stop.at, 'it is written down before it is queued');
      s.queue.push({ text, opts });
      await pump(name);
    },
    softEnds: new Map(), archiveIntents: new Map(), restarts: new Map(),
    loadHeadroomSettings: () => require('../lib/headroom').defaults(), activeWindowsNow: () => w.windows,
  }, { extra: `${between('// ---- and the others go on, once one was answered for good', 'finally { goOnBusy = false; }\n}\n')}
    this.signedIn = (slug) => { loginInUse = slug; }; this.goOnTick = goOnTick;` });
  w.box = L.box;
  /** The list of the sessions, as every client's and every tick's. */
  w.look = async () => {
    if (!w.listable) return null;
    const rows = [];
    for (const [name, s] of w.sessions) {
      const wait = await L.accountWait(name, st(name));
      if (wait && wait.stop) s.told = wait.stop;
      rows.push({ name, claudeSessionId: s.id, state: wait ? 'attention' : s.word, headroom: { autoResume: true, family: 'opus' }, ...(wait && wait.stop ? { needs: 'account' } : {}), ...s.row });
    }
    return rows;
  };
  let seen = { sessions: {}, accountStops: {} };
  /** The alert watcher's tick. What it says goes to `said`. */
  w.said = [];
  w.watch = async () => {
    const rows = await w.look();
    const stops = new Map(rows.map((r) => [r.name, w.sessions.get(r.name).told]));
    const now = { sessions: Object.fromEntries(rows.map((r) => [r.name, r.state])), accountStops: carryAccountStops(seen, rows, stops, w.ms) };
    for (const a of decideAlerts(seen, now, {}, w.ms).alerts) if (a.kind !== 'session_resolved') w.said.push(a.text);
    seen = now;
  };
  /** Ten seconds later: the watchers have looked at the sessions, the queues have been gone through, and this has its turn. */
  w.tick = async (times = 1) => {
    for (let i = 0; i < times; i++) {
      w.ms += 10 * S;
      await w.look();
      for (const name of w.sessions.keys()) await pump(name);
      await w.box.goOnTick();
    }
  };
  /** Somebody has answered for good, and the daemon has seen it: the first has its turn at the next look, which takes the answer. */
  w.answers = async (...pairs) => { w.agrees(...pairs); await w.tick(); };
  w.names = () => w.typed.map(([, name]) => name);
  /** A sign-in to another account, which the daemon has looked at. */
  w.switchTo = (account) => { w.login = account; w.writes(JSON.parse(config.text).approvedAccountMoves ? { approvedAccountMoves: JSON.parse(config.text).approvedAccountMoves } : {}); w.box.signedIn(account); state = { ...state, slug: account, account, at: w.ms }; };
  w.box.signedIn(B);
  w.disk = copy(state);
  return w;
}
/** A host where the sessions [names] stand stopped, one after the other, and the daemon has seen it. */
async function stoppedHost(...names) {
  const w = host();
  names.forEach((n, i) => w.stopped(n, 100 - i));
  await w.tick();
  return w;
}

/** So many seconds of [w], the alert watcher's looks included. Whoever has had the message is at work by the next one. */
async function watched(w, seconds) {
  for (let t = 0; t < seconds; t += 10) {
    for (const name of w.names()) {
      const s = w.sessions.get(name);
      if (s.stop && s.stop.message) Object.assign(s, { stop: null, word: 'running', since: w.ms });
    }
    await w.tick();
    await w.watch();
  }
}
const stopped = (names, next) => (names.length === 1 ? `Claude Code session ${names[0]} stopped: it was` : `${names.length} Claude Code sessions stopped: ${names.join(', ')}. They were`)
  + ` started with another account. ${next}`;
const ONE_ANSWER = 'Your next message to each brings up the question of how it goes on. Answer one of them with "Continue, and don\'t ask again", and the others from that account go on by themselves.';

test('the pairs in Claude Code\'s file, by account, in their direction', () => {
  const { movesIn, approvedMoves } = accountSwitch;
  assert.equal(movesIn(null), null);
  assert.deepEqual(movesIn({}), []);
  const config = { approvedAccountMoves: { [pair(A, B)]: true, [pair(B, C)]: false, [`oauth:${C}>oauth:${A}`]: true, 'oauth:x>oauth:y': true, [`oauth:${A}`]: true } };
  assert.deepEqual(movesIn(config), [`${A}>${B}`, `${C}>${A}`]);
  assert.deepEqual([[A, B], [B, A], [B, C], [C, A]].map(([x, y]) => approvedMoves(config)(x, y)), [true, false, false, true]);
});

test('one answer, and the others go on: the first that stopped first, twenty seconds apart, once each', async () => {
  const w = await stoppedHost('a', 'b', 'c');
  w.stopped('other', 50, { account: C });
  await w.tick(3);
  assert.deepEqual(w.typed, [], 'nobody has answered');
  await w.answers(pair(A, B));
  assert.deepEqual(w.typed, [], 'the others may not have read of it yet');
  await w.tick(30);
  assert.deepEqual(w.typed, [[60, 'a', MESSAGE], [80, 'b', MESSAGE], [100, 'c', MESSAGE]]);
  assert.equal(w.logs.length, 1, w.logs.join('\n'));
  assert.match(w.logs[0], /^account: .*: a, b, c$/);
  w.agrees(pair(A, B), pair(C, B));
  await w.tick(10);
  assert.deepEqual(w.names(), ['a', 'b', 'c', 'other']);
});

test('nothing at all is done while no session is stopped, and one stat a look while one is', async () => {
  const w = host();
  w.stopped('fine', 5, { stop: null });
  await w.tick(2);
  const start = [w.stats, w.reads, w.lists];
  assert.deepEqual(start, [1, 1, 0], 'one look after the start');
  await w.tick(100);
  assert.deepEqual([w.stats, w.reads, w.lists], start);
  w.stopped('a', 1);
  await w.tick(10);
  assert.deepEqual([w.stats, w.reads, w.lists], [start[0] + 10, 1, 0]);
  w.writes({ numStartups: 2 });
  await w.tick(5);
  assert.deepEqual([w.stats, w.reads, w.lists], [start[0] + 15, 2, 0], 'read when it has changed, and there is no answer in it');
  w.sessions.delete('a');                        // ended: soon nobody looks for it any more
  await w.tick(100);
  const over = w.stats;
  await w.tick(100);
  assert.equal(w.stats, over);
});

test('the first start of all wakes nobody, whatever was answered by then', async () => {
  const w = host({ slug: B, account: B, at: T0 - 3600 * S, open: {} });
  w.stopped('old', 3 * 24 * 3600);
  w.stopped('new', 30);
  w.agrees(pair(A, B));
  await w.tick(20);
  assert.deepEqual(w.typed, []);
  assert.deepEqual(w.kept().moves, [`${A}>${B}`]);
  w.stopped('from-c', 30, { account: C });
  await w.tick();
  w.agrees(pair(A, B), pair(C, B));
  await w.tick(20);
  assert.deepEqual(w.names(), ['from-c']);

  const bare = host({});
  bare.writes({});
  await bare.tick();
  assert.deepEqual(bare.kept().moves, []);
});

test('an answer from while the daemon was down is seen, one from before is not', async () => {
  const w = host({ slug: B, account: B, at: T0 - 3600 * S, open: {}, moves: [`${C}>${B}`] });
  w.stopped('a', 600);
  w.stopped('c', 600, { account: C });           // the pair is kept by organisation as well, so this one stopped all the same
  w.agrees(pair(A, B), pair(C, B));
  await w.tick(20);
  assert.deepEqual(w.names(), ['a']);
});

test('what was answered before a session stopped is no answer to that', async () => {
  const w = host();
  await w.tick();
  w.agrees(pair(A, B));                          // nobody is stopped, so nobody looks
  await w.tick(5);
  w.stopped('a', 5);
  await w.tick(20);
  assert.deepEqual(w.typed, []);
  assert.deepEqual(w.kept().moves, [`${A}>${B}`], 'known from now on');
});

test('one that stops in the moment of the answer goes on as well: it had not read of it', async () => {
  const w = host();
  await w.tick();
  w.agrees(pair(A, B));
  w.ms += 2 * S;
  w.stopped('a', 0);
  await w.tick(5);
  assert.deepEqual(w.names(), ['a']);
});

test('and so does one that stops after the first look at an answer, however shortly before that it was given', async () => {
  for (let given = 0; given < 10; given++) {     // so many seconds before that look
    const w = host();
    w.stopped('first', 30);
    await w.tick();
    const look = w.ms + 10 * S;
    const answer = look - given * S;
    const at = (ms, happens) => { const now = w.ms; w.ms = ms; happens(); w.ms = now; };
    at(answer, () => w.agrees(pair(A, B)));
    // The last of them has read of it, and stops all the same: its question comes up.
    const later = [0.5, 1.5, 2.5, 3.5].map((s) => [answer + s * S, `${s} s after it`]);
    const stop = (some) => { for (const [ms, name] of some) at(ms, () => w.stopped(name, 0)); };
    stop(later.filter(([ms]) => ms <= look));
    await w.tick();
    stop(later.filter(([ms]) => ms > look));
    await w.tick(20);
    assert.deepEqual(w.names(), ['first', ...later.slice(0, 3).map(([, name]) => name)], `an answer ${given} s before the look`);
  }
});

test('and those whose host is signed in to yet another account right after the answer: once it is back, or they are answered for there', async () => {
  for (const [looks, comes] of [0, 1].flatMap((n) => [[n, 'back'], [n, 'an answer']])) {   // so many before that sign-in
    const w = await stoppedHost('a', 'b');
    w.agrees(pair(A, B));
    await w.tick(looks);
    w.switchTo(C);
    await w.tick(30);
    assert.deepEqual([w.names(), w.kept().next.map((n) => n.id)], [[], ['id-a', 'id-b']], `${looks} looks`);
    if (comes === 'back') w.switchTo(B); else w.agrees(pair(A, B), pair(A, C));
    await w.tick(5);
    assert.deepEqual([w.names(), w.kept().next], [['a', 'b'], []], `${looks} looks, then ${comes}`);
  }
});

test('a pair that was lost from the file and is answered again is an answer', async () => {
  const w = await stoppedHost('a');
  w.agrees(pair(A, B));
  await w.tick(5);
  w.stopped('b', 1);
  w.writes({});
  await w.tick(3);
  assert.deepEqual(w.names(), ['a']);
  w.agrees(pair(A, B));
  await w.tick(5);
  assert.deepEqual(w.names(), ['a', 'b']);
});

test('the account that a session was started with is what its transcript says, whatever the look at a switch has written so far', async () => {
  const w = host();
  w.stopped('a', 70);
  w.stopped('b', 60);
  w.stopped('c', 50, { account: C });
  Object.assign(w.kept().open, { 'id-a': { from: null, askedAt: 0 }, 'id-b': { from: C, askedAt: 0 }, 'id-c': { from: A, askedAt: 0 } });
  await w.tick();
  await w.answers(pair(A, B));
  await w.tick(10);
  assert.deepEqual(w.names(), ['a', 'b']);
});

test('who is not sent anything', async () => {
  const w = host();
  w.stopped('switched-off', 60, { row: { headroom: { autoResume: false } } });
  w.stopped('winding-down', 60, { row: { softEnding: true } });
  w.stopped('not-to-be-named', 60, { row: { addressable: false } });
  for (const [name, map] of [['ending', 'softEnds'], ['to-the-archive', 'archiveIntents'], ['restarting', 'restarts']]) { w.stopped(name); w.box[map].set(name, {}); }
  w.stopped('by-key', 60, { via: 'api-key' });
  w.stopped('sign-in-gone', 60, { moved: false });
  w.stopped('back-already', 60, { account: B });
  w.stopped('written-to', 60).stop.message = true;
  w.stopped('asks', 60, { asks: true });
  w.stopped('a', 30);
  await w.tick();
  w.agrees(pair(A, B));
  await w.tick(2);
  assert.match(w.logs.join('\n'), /: a$/, 'nor said to go on');
  await w.tick(40);
  assert.deepEqual(w.names(), ['a']);
  assert.deepEqual(w.kept().next, [], 'nobody is waiting for it either');
  for (const map of ['softEnds', 'archiveIntents', 'restarts']) w.box[map].clear();
  await w.tick(10);
  assert.deepEqual(w.names(), ['a'], 'nor later on');
});

test('nor one that stopped more than a day ago, by the time in its transcript', async () => {
  const w = host();
  w.stopped('yesterday', 25 * HOUR);
  w.stopped('an-hour-ago', HOUR);
  w.stopped('five-hours-ago', 5 * HOUR);
  w.stopped('from-the-future', -HOUR);           // the clock was put back since
  w.stopped('without-a-time', 2 * HOUR).stop.refusedAt = null;   // `at` is that of the work before it then
  await w.tick();                                // the daemon sees all of them for the first time
  await w.answers(pair(A, B));
  await w.tick();
  assert.match(w.logs.join('\n'), /: five-hours-ago, an-hour-ago, from-the-future$/, 'the others in the order they stopped');
  await w.tick(40);
  assert.deepEqual([w.names(), w.kept().next], [['five-hours-ago', 'an-hour-ago', 'from-the-future'], []]);
  const left = (await w.look()).filter((r) => ['yesterday', 'without-a-time'].includes(r.name));
  assert.deepEqual(left.map((r) => r.needs), ['account', 'account'], 'they stay shown as stopped');
});

test('nor one whose stop turns a day old while it waits for its turn, whatever it waits for', async () => {
  const inItsQueue = (over) => (w, a) => {
    const { enqueueSend } = w.box;
    w.box.enqueueSend = async (name, ...rest) => { if (name === 'a') Object.assign(a, over); return enqueueSend(name, ...rest); };
  };
  for (const [what, holds, ends] of [
    ['a draft', (w, a) => { a.holds = 'half a sentence'; }, (w, a) => { a.holds = ''; }],
    ['a dialog', (w, a) => { a.dialog = true; }, (w, a) => { a.dialog = false; }],
    ['usage', (w) => { w.windows = { session: { percent: 95, severity: 'normal' } }; }, (w) => { w.windows = {}; }],
    ['a draft, with the message in its queue', inItsQueue({ holds: 'just begun' }), (w, a) => { a.holds = ''; }],
    ['a dialog, with the message in its box', inItsQueue({ takes: true }), (w, a) => { a.dialog = false; }],
  ]) {
    const w = host();
    const a = w.stopped('a', 24 * HOUR - 60);
    w.stopped('b', HOUR);
    await w.tick();
    holds(w, a);
    await w.answers(pair(A, B));
    await w.tick();
    assert.match(w.logs.join('\n'), /: a, b$/, what);
    assert.deepEqual([a.stop.message, w.names().includes('a')], [false, false], what);
    await w.tick(5);                             // its day is over
    ends(w, a);
    await w.tick(20);
    assert.deepEqual([w.names(), w.kept().next, a.queue.length, w.logs.length], [['b'], [], 0, 1], what);
    assert.equal((await w.look())[0].needs, 'account', 'it stays shown as stopped');
  }
});

test('an answer from while only such a one stood stopped is known from then on, and none for whoever stops later', async () => {
  const w = host();
  w.stopped('yesterday', 25 * HOUR);
  await w.tick();
  await w.answers(pair(A, B));
  await w.tick();
  assert.deepEqual(w.kept().moves, [`${A}>${B}`]);
  await w.tick(30);
  w.stopped('later', 5);
  await w.tick();
  w.writes({ numStartups: 2, approvedAccountMoves: { [pair(A, B)]: true } });
  await w.tick(20);
  assert.deepEqual([w.typed, w.logs], [[], []]);
});

test('nor one where something was asked as the answer was given', async () => {
  const w = await stoppedHost('asked', 'a');
  const asked = w.sessions.get('asked');
  asked.word = 'attention';
  await w.tick();
  w.agrees(pair(A, B));
  await w.tick(3);
  asked.word = 'idle';
  await w.tick(10);
  assert.deepEqual(w.names(), ['a']);
});

test('one that has begun to end, or was switched off, or is gone while it waits its turn is not sent anything', async () => {
  const w = await stoppedHost('a', 'b', 'c', 'd', 'e', 'f');
  await w.answers(pair(A, B));
  await w.tick();
  assert.deepEqual(w.names(), ['a']);
  w.box.softEnds.set('b', {});
  w.sessions.get('c').row = { headroom: { autoResume: false } };
  w.sessions.delete('d');
  w.sessions.get('e').id = 'another conversation';
  await w.tick(20);
  assert.deepEqual(w.names(), ['a', 'f']);
  assert.deepEqual(w.kept().next, []);
});

test('what holds a message there holds this one, and the turn goes to the one after it', async () => {
  const w = await stoppedHost('draft', 'dialog', 'turn', 'queue', 'away', 'asked', 'free');
  const [draft, dialog, turn, queue, away, asked] = ['draft', 'dialog', 'turn', 'queue', 'away', 'asked'].map((n) => w.sessions.get(n));
  Object.assign(draft, { holds: 'half a sentence' });
  Object.assign(dialog, { dialog: true });
  Object.assign(turn, { turn: true });
  Object.assign(queue, { others: 1 });
  Object.assign(away, { away: true });
  Object.assign(asked, { turn: true });
  await w.answers(pair(A, B));
  await w.tick();
  Object.assign(asked, { turn: false, word: 'attention' });   // a permission prompt, say
  await w.tick(10);
  assert.deepEqual(w.names(), ['free']);
  draft.holds = ''; dialog.dialog = false; turn.turn = false; queue.others = 0; away.away = false; asked.word = 'idle';
  await w.tick(20);
  assert.deepEqual(w.names(), ['free', 'draft', 'dialog', 'turn', 'queue', 'away', 'asked']);
});

test('one that Claude Code has no longer in front as its message is to be typed comes back into the line, and the turn goes on', async () => {
  const w = await stoppedHost('a', 'b', 'c');
  const a = w.sessions.get('a');
  const { enqueueSend } = w.box;
  let queued = 0;
  w.box.enqueueSend = async (name, ...rest) => { if (name === 'a' && ++queued === 1) a.away = true; return enqueueSend(name, ...rest); };
  await w.answers(pair(A, B));
  await w.tick();
  assert.deepEqual([w.names(), w.kept().next.map((n) => n.id), w.kept().told['id-a']], [['b'], ['id-c', 'id-a'], undefined], 'in the same turn');
  await w.tick(20);
  assert.deepEqual([w.names(), queued, a.queue.length], [['b', 'c'], 1, 0], 'it is not tried while that is so');
  a.away = false;
  await w.tick(3);
  assert.deepEqual([w.names(), w.logs.length], [['b', 'c', 'a'], 1]);
});

test('its person has written by then: the message goes without a word', async () => {
  const w = await stoppedHost('a', 'b');
  const [a, b] = ['a', 'b'].map((n) => w.sessions.get(n));
  a.holds = 'half a sentence';
  w.agrees(pair(A, B));
  await w.tick(5);
  assert.deepEqual(w.names(), ['b']);
  a.holds = '';
  a.stop.message = true;
  await w.tick(5);
  assert.deepEqual([w.names(), w.kept().next, w.logs.length], [['b'], [], 1]);
  assert.equal(b.queue.length, 0);
});

test('the stop is looked at once more right before the message is typed', async () => {
  for (const happens of [(s) => { s.stop.message = true; }, (s) => { s.stop = null; }, (s) => { s.stop = { ...s.stop, at: s.stop.at + 1 }; }]) {
    const w = await stoppedHost('a');
    const a = w.sessions.get('a');
    const { checkGates } = w.box;
    w.box.checkGates = async (name) => { const gate = await checkGates(name); happens(a); return gate; };
    w.agrees(pair(A, B));
    const told = a.stop.at;
    const { enqueueSend } = w.box;
    w.box.enqueueSend = async (name, text, opts) => { assert.equal(await opts.still({}), false); opts.onSettle({ delivered: false, dropped: 'gone' }); w.dropped = true; };
    await w.tick(10);
    assert.deepEqual([w.dropped, w.typed, w.kept().told, w.kept().next], [true, [], { 'id-a': told }, []]);
    assert.ok(enqueueSend);
  }
});

test('held in the queue for a minute, it comes out again and has its turn later', async () => {
  const w = await stoppedHost('a', 'b');
  const a = w.sessions.get('a');
  const { enqueueSend } = w.box;
  w.box.enqueueSend = async (name, ...rest) => { if (name === 'a' && !a.met) { a.met = true; a.holds = 'just begun'; } return enqueueSend(name, ...rest); };
  await w.answers(pair(A, B));
  await w.tick(3);
  assert.deepEqual([a.queue.length, w.names()], [1, ['b']], 'it does not hold the others up');
  await w.tick(6);
  assert.deepEqual([a.queue.length, w.kept().next.map((n) => n.id)], [0, ['id-a']]);
  a.holds = '';
  await w.tick(3);
  assert.deepEqual(w.names(), ['b', 'a']);
});

test('one that is renamed in the middle of its turn goes on under its new name', async () => {
  // Just after the list that its turn goes by was made, the second one after the answer, and just after it was written down that it is told.
  for (const [of, call, times] of [['listSessions', null, 2], ['accountChoice', 'savedThrough', 1]]) {
    const w = await stoppedHost('a', 'b');
    await w.answers(pair(A, B));
    const [on, what] = call ? [w.box[of], call] : [w.box, of];
    const as = on[what];
    let left = times;
    on[what] = async (...args) => {
      const out = await as(...args);
      if (--left) return out;
      on[what] = as;
      w.sessions.set('new', w.sessions.get('a'));
      w.sessions.delete('a');
      return out;
    };
    await w.tick(10);
    assert.deepEqual([w.names().sort(), w.kept().next, w.logs.length], [['b', 'new'], [], 1], what);
  }
});

test('so does one that is renamed while the message waits in its queue; one that has ended or begun anew by then gets none', async () => {
  for (const [happens, goOn] of [
    [(w, a) => { w.sessions.delete('a'); w.sessions.set('new', a); }, ['b', 'new']],      // its queue goes along
    [(w) => { w.sessions.delete('a'); }, ['b']],
    [(w, a) => { Object.assign(a, { id: 'id-cleared', stop: null }); }, ['b']],
  ]) {
    const w = await stoppedHost('a', 'b');
    const a = w.sessions.get('a');
    const { enqueueSend } = w.box;
    w.box.enqueueSend = async (...args) => { if (!a.met) { a.met = true; a.holds = 'just begun'; } return enqueueSend(...args); };
    await w.answers(pair(A, B));
    await w.tick();
    assert.equal(a.queue.length, 1);
    happens(w, a);
    a.holds = '';
    await w.tick(10);
    assert.deepEqual([w.names().sort(), w.kept().next], [goOn, []]);
  }
});

test('what holds for all of them is asked once more while it waits in the queue of its session', async () => {
  // Switched off, or on its way out: that was its last chance. The others have only to wait.
  for (const [what, later, begins, ends] of [
    ['auto-resume is off', [], (w, a) => { a.row = { headroom: { autoResume: false } }; }, (w, a) => { a.row = {}; }],
    ['a restart', [], (w) => w.box.restarts.set('a', {}), (w) => w.box.restarts.clear()],
    ['a hold on new work', ['a'], (w) => w.files.add('STOP'), (w) => w.files.clear()],
    ['usage', ['a'], (w) => { w.windows = { session: { percent: 95, severity: 'normal' } }; }, (w) => { w.windows = {}; }],
    ['a switch', ['a'], (w) => w.box.signedIn(C), (w) => w.box.signedIn(B)],
  ]) {
    const w = await stoppedHost('a');
    const a = w.sessions.get('a');
    const { enqueueSend } = w.box;
    w.box.enqueueSend = async (...args) => { if (!a.met) { a.met = true; a.holds = 'just begun'; } return enqueueSend(...args); };
    await w.answers(pair(A, B));
    await w.tick();
    assert.equal(a.queue.length, 1);
    begins(w, a);
    a.holds = '';
    await w.tick(4);
    assert.deepEqual([w.names(), a.queue.length], [[], 0], what);
    ends(w, a);
    await w.tick(4);
    assert.deepEqual(w.names(), later, what);
  }
});

test('in the box already as a dialog comes up, it stays there until that is answered, and leaves only with its stop', async () => {
  for (const over of [false, true]) {
    const w = await stoppedHost('a', 'b');
    const a = w.sessions.get('a');
    a.takes = true;
    await w.answers(pair(A, B));
    await w.tick(20);
    assert.deepEqual([a.queue.length, a.holds, w.names(), w.kept().next], [1, MESSAGE, ['b'], []], 'it holds nobody up');
    a.dialog = false;
    if (over) a.stop.message = true;
    await w.tick(5);
    assert.deepEqual([a.queue.length, w.names(), w.kept().next], [0, over ? ['b'] : ['b', 'a'], []]);
  }
});

test('a message of its person\'s behind it does not wait for it', async () => {
  const w = await stoppedHost('a');
  const a = w.sessions.get('a');
  const { enqueueSend } = w.box;
  w.box.enqueueSend = async (...args) => { a.holds = 'just begun'; return enqueueSend(...args); };
  await w.answers(pair(A, B));
  await w.tick();
  assert.equal(a.queue.length, 1);
  a.others = 1;
  await w.tick();
  assert.equal(a.queue.length, 0);
});

test('written down before it is queued; where the disk does not take it, nothing is queued, and it is tried again', async () => {
  const w = await stoppedHost('a', 'b');
  w.saves = false;
  w.agrees(pair(A, B));
  await w.tick(4);
  assert.deepEqual([w.typed, w.kept().told], [[], {}]);
  w.saves = true;
  await w.tick(10);
  assert.deepEqual(w.names().sort(), ['a', 'b']);
});

test('a daemon that ends in the middle goes on where it was, and tells nobody twice', async () => {
  const w = await stoppedHost('a', 'b', 'c');
  await w.answers(pair(A, B));
  await w.tick();
  assert.deepEqual(w.names(), ['a']);
  // Another daemon on what the first left on disk, once more after "b" was noted and before its message was queued.
  const next = (from, prepare = () => { }) => {
    const n = host(from.disk);
    n.ms = from.ms;
    for (const [name, s] of from.sessions) n.sessions.set(name, s);
    n.agrees(pair(A, B));
    prepare(n);
    return n;
  };
  const second = next(w, (n) => { n.box.enqueueSend = async () => { throw new Error('killed here'); }; });
  await second.tick(2);
  assert.equal(second.disk.told['id-b'], second.sessions.get('b').stop.at);
  const third = next(second);
  await third.tick(20);
  assert.deepEqual(third.names(), ['c'], '"b" may have got it');
  assert.deepEqual(third.kept().next, []);
});

test('one that stops again is left alone', async () => {
  const w = await stoppedHost('refused', 'later');
  const [refused, later] = ['refused', 'later'].map((n) => w.sessions.get(n));
  w.agrees(pair(A, B));
  await w.tick(5);
  assert.deepEqual(w.names(), ['refused', 'later']);
  // The message is refused as well: that is the same stop. The other goes on for a while and stops anew.
  refused.stop = { ...refused.stop, refusedAt: w.ms, message: false };
  w.works('later');
  later.stop = { at: w.ms + S, refusedAt: w.ms + S, moved: true, message: false };
  await w.tick(20);
  // Not by an answer for good to another account either: the first of them had its message for this stop.
  w.switchTo(C);
  w.agrees(pair(A, B), pair(A, C));
  await w.tick(20);
  assert.deepEqual(w.names(), ['refused', 'later', 'later']);
});

test('a stop is the same one until Claude has answered since, however little of it is in sight', async () => {
  // They are refused again after a message as long as all that is read of a transcript's end: its time is another then.
  const w = await stoppedHost('refused', 'later');
  await w.answers(pair(A, B));
  await w.tick(5);
  assert.deepEqual(w.names(), ['refused', 'later']);
  w.works('later');
  for (const name of ['refused', 'later']) w.sessions.get(name).stop = { at: w.ms + S, refusedAt: w.ms + S, moved: true, message: false };
  await w.tick();
  w.switchTo(C);
  await w.tick(2);
  const said = (name) => { const { from, goesOn } = w.sessions.get(name).told; return { from, goesOn }; };
  assert.deepEqual([said('refused').from, said('later').from], [undefined, A], 'nor is it said of it that an answer would set it going');
  w.agrees(pair(A, B), pair(A, C));
  await w.tick(20);
  assert.deepEqual(w.names(), ['refused', 'later', 'later']);
});

test('when Claude last answered, in the end of a transcript', () => {
  const { answeredAt } = require('../lib/accountstop');
  const at = (n) => ({ timestamp: new Date(T0 + n * S).toISOString() });
  const answer = (n, more = {}) => ({ type: 'assistant', ...at(n), message: { content: [{ type: 'text', text: 'Done.' }] }, ...more });
  const refusal = (n) => answer(n, { isApiErrorMessage: true, apiError: 'stored_login_refused' });
  const end = (...recs) => Buffer.from(recs.map((r) => (typeof r === 'string' ? r : JSON.stringify(r))).join('\n'));
  assert.equal(answeredAt(end(answer(1), refusal(2), { type: 'user', ...at(3) }, refusal(4), '')), T0 + S);
  assert.equal(answeredAt(end('… of a long record"}', refusal(2), { type: 'user', ...at(3) }, answer(4, { isSidechain: true }), '{"type":"assistant","timest')), null);
  assert.equal(answeredAt(Buffer.alloc(0)), null);
});

test('after a second switch the line waits for the account that was answered for', async () => {
  const w = await stoppedHost('a', 'b');
  await w.answers(pair(A, B));
  await w.tick();
  assert.deepEqual(w.names(), ['a']);
  w.switchTo(C);
  await w.tick(20);
  assert.deepEqual([w.names(), w.kept().next.length], [['a'], 1], 'its question would come up');
  w.switchTo(B);
  await w.tick(3);
  assert.deepEqual(w.names(), ['a', 'b']);
});

test('nor is anybody sent anything while a switch is still being looked at', async () => {
  const w = await stoppedHost('a', 'b');
  w.box.signedIn(C);                             // the daemon has switched, and its look at that is not over
  w.agrees(pair(A, B));
  await w.tick(5);
  assert.deepEqual([w.typed, w.kept().moves], [[], []]);
  w.box.signedIn(B);
  await w.tick(2);
  assert.deepEqual(w.names(), ['a']);
  // A sign-in in a terminal: Claude Code's file says so before the daemon knows.
  w.login = C;
  w.agrees(pair(A, B));
  await w.tick(5);
  assert.deepEqual(w.names(), ['a']);
  w.login = B;
  w.agrees(pair(A, B));
  await w.tick(5);
  assert.deepEqual(w.names(), ['a', 'b']);
});

test('the order stays where the daemon learns only in the middle of a turn which account is in use', async () => {
  const w = await stoppedHost('a', 'b');
  await w.answers(pair(A, B));
  w.box.signedIn(null);                          // it was started again just now
  const { loadSessionMetaAsync } = w.box;
  w.box.loadSessionMetaAsync = async (id) => { if (id === 'id-b') w.box.signedIn(B); return loadSessionMetaAsync(id); };
  await w.tick(2);
  w.box.signedIn(B);
  await w.tick(5);
  assert.deepEqual(w.names(), ['a', 'b']);
});

test('two answers for two pairs in one look set both going', async () => {
  const w = await stoppedHost('a1');
  w.stopped('c1', 50, { account: C });
  w.stopped('a2', 40);
  await w.tick();
  w.agrees(pair(A, B), pair(C, B));
  await w.tick(10);
  assert.deepEqual(w.names(), ['a1', 'c1', 'a2']);
});

test('an answer that leads to another account than the host\'s sets nobody going before the host is signed in to that', async () => {
  const w = await stoppedHost('a');
  w.agrees(pair(A, C));                          // its question was up when the host was signed in to this one
  await w.tick(200);
  assert.deepEqual([w.typed, w.sessions.get('a').told.goesOn], [[], undefined]);
  w.switchTo(C);
  await w.tick(5);
  assert.deepEqual([w.names(), w.kept().next], [['a'], []]);
});

test('nobody goes on without room: a hold on new work, usage that is nearly gone, and what is so for Fable alone', async () => {
  const red = { percent: 95, severity: 'normal' };
  for (const [begins, ends] of [
    [(w) => w.files.add('STOP'), (w) => w.files.clear()],
    [(w) => { w.windows = { session: red }; }, (w) => { w.windows = { session: { percent: 3 } }; }],
    [(w) => { w.windows = { weekly_all: red }; }, (w) => { w.windows = {}; }],
  ]) {
    const w = await stoppedHost('a');
    begins(w);
    w.agrees(pair(A, B));
    await w.tick(20);
    assert.deepEqual(w.typed, []);
    ends(w);
    await w.tick();
    assert.deepEqual(w.names(), ['a']);
  }
  for (const begins of [(w) => w.files.add('STOP-FABLE'), (w) => { w.windows = { weekly_fable: red }; }]) {
    const w = await stoppedHost('fable', 'opus');
    w.sessions.get('fable').row = { headroom: { autoResume: true, family: 'fable' } };
    begins(w);
    w.agrees(pair(A, B));
    await w.tick(20);
    assert.deepEqual([w.names(), w.kept().next.length], [['opus'], 1]);
  }
});

test('an answer counts for a day', async () => {
  const w = await stoppedHost('a');
  w.files.add('STOP');
  w.agrees(pair(A, B));
  await w.tick(2);
  assert.equal(w.kept().next.length, 1);
  w.ms += 24 * 3600 * S;
  w.files.clear();
  await w.tick(5);
  assert.deepEqual([w.typed, w.kept().next], [[], []]);
});

test('also where the stop does not grow old: its time is from before the clock was put back', async () => {
  const w = host();
  w.stopped('a', -48 * HOUR);
  await w.tick();
  w.files.add('STOP');
  await w.answers(pair(A, B));
  await w.tick();
  assert.equal(w.kept().next.length, 1);
  w.ms += 24 * HOUR * S;
  w.files.clear();
  await w.tick(5);
  assert.deepEqual([w.typed, w.kept().next], [[], []]);
});

test('the session that the answer was given in is not told as well, though its message is not in the transcript yet', async () => {
  const w = await stoppedHost('answered', 'b');
  const s = w.sessions.get('answered');
  Object.assign(s, { word: 'running', since: w.ms });
  w.agrees(pair(A, B));
  await w.tick(3);
  assert.deepEqual(w.names(), ['b']);
  s.stop = null;
  await w.tick(10);
  assert.deepEqual([w.names(), w.kept().next], [['b'], []]);
});

test('two looks at once are one, and a look that finds no list is made again', async () => {
  const w = await stoppedHost('a', 'b');
  w.agrees(pair(A, B));
  w.listable = false;
  await w.box.goOnTick();
  assert.deepEqual([w.kept().moves, w.logs.filter((l) => l.startsWith('account: answered'))], [[], []]);
  w.listable = true;
  for (let i = 0; i < 2; i++) {
    w.ms += 10 * S;
    await Promise.all([w.box.goOnTick(), w.box.goOnTick(), w.box.goOnTick()]);
  }
  assert.deepEqual([w.names(), w.logs.length], [['a'], 1]);
});

test('a transcript that cannot be read keeps its session waiting, not out of it', async () => {
  const w = host();
  w.stopped('a', 60);
  await w.look();
  w.unread = true;
  await w.box.goOnTick();
  w.unread = false;
  w.agrees(pair(A, B));
  await w.tick(3);
  assert.deepEqual(w.names(), ['a']);
});

test('nor is an answer used up while one that stands stopped cannot be read, for a minute', async () => {
  // Neither its end, so that the list does not say that it is stopped, nor which account it was started with.
  for (const known of [true, false]) {
    const w = await stoppedHost('a', 'b');
    if (!known) { w.stopped('a', 5); await w.look(); }
    w.sessions.get('a').unread = true;
    w.agrees(pair(A, B));
    await w.tick(4);
    assert.deepEqual([w.typed, w.kept().moves], [[], []]);
    w.sessions.get('a').unread = false;
    await w.tick(10);
    assert.deepEqual(w.names().sort(), ['a', 'b']);
  }
  const w = await stoppedHost('a', 'b', 'c');
  w.sessions.get('a').unread = true;
  Object.assign(w.sessions.get('c'), { stop: null, word: 'running' });   // it has gone on: nobody waits for that
  w.agrees(pair(A, B));
  await w.tick(20);
  assert.deepEqual([w.names(), w.kept().next], [['b'], []], 'the others do not wait for it for ever');
});

test('an answer that is written between the look at the file and its reading is as young as what was read', async () => {
  const w = await stoppedHost('a');
  w.writes({ numStartups: 2 });
  w.ms += 5 * S;
  w.stopped('b', 0);
  w.beforeRead = () => { w.beforeRead = () => { }; w.agrees(pair(A, B)); };
  await w.tick(10);
  assert.deepEqual(w.names(), ['a', 'b']);
});

test('where a choice was made for good, the first look comes at once', async () => {
  const w = await stoppedHost('a');
  w.kept().open['id-x'] = { from: A, askedAt: w.ms };
  w.agrees(pair(A, B));
  const { stats } = w;
  await w.box.__lifted.closeChoice('id-x');
  for (let i = 0; i < 50; i++) await new Promise((r) => { setImmediate(r); });   // nobody waits for it
  assert.deepEqual([w.stats, w.kept().open], [stats + 1, {}]);
  await w.tick();
  assert.deepEqual(w.names(), ['a']);
});

test('one that is made while the file is being looked at has a look of its own', async () => {
  const w = host();
  w.kept().open['id-x'] = { from: A, askedAt: w.ms };
  // Nobody is stopped: this is the one look after a start. The answer comes as the file has been read already.
  const { accountSwitch: lib } = w.box;
  w.box.accountSwitch = { ...lib, movesIn: (config) => {
    w.box.accountSwitch = lib;
    w.agrees(pair(A, B));
    w.box.__lifted.closeChoice('id-x');
    return lib.movesIn(config);
  } };
  await w.tick(3);
  assert.deepEqual(w.kept().moves, [`${A}>${B}`], 'known from now on, so it is no news to one that stops later');
});

test('a notice says what one answer does only while none that it names is too old for that', async () => {
  const w = host();
  /** The notice of all that stand stopped now, as the daemon's list has them. */
  const notice = async () => {
    const rows = await w.look();
    const stops = new Map(rows.map((r) => [r.name, w.sessions.get(r.name).told]));
    const seen = { sessions: {}, accountStops: carryAccountStops({}, rows, stops, w.ms) };
    const said = { sessions: {}, accountStops: carryAccountStops(seen, rows, stops, w.ms + 60 * S) };
    return decideAlerts(seen, said, {}, w.ms + 60 * S).alerts.map((a) => a.text).join('\n');
  };
  w.stopped('a', 24 * HOUR - 60);
  w.stopped('b', HOUR);
  await w.tick(2);
  assert.match(await notice(), /^2 Claude Code sessions stopped: a, b\. .* Answer one of them with .* go on by themselves\.$/);
  await w.tick(5);                               // a day has passed since `a` stopped
  assert.match(await notice(), /^2 Claude Code sessions stopped: a, b\. [^"]* how it goes on\.$/);
  w.sessions.delete('a');
  w.stopped('c', 5);
  await w.tick(2);
  assert.match(await notice(), /^2 Claude Code sessions stopped: b, c\. .* go on by themselves\.$/);
});

test('what can be said of a stopped session: one answer would set it going, it goes on by itself, or neither', async () => {
  const w = await stoppedHost('a', 'b');
  w.stopped('c', 50, { account: B });
  await w.tick(2);
  await w.look();
  const said = (name) => { const { from, goesOn } = w.sessions.get(name).told; return { from, goesOn }; };
  assert.deepEqual(['a', 'b', 'c'].map(said), [{ from: A, goesOn: undefined }, { from: A, goesOn: undefined }, { from: undefined, goesOn: undefined }]);
  await w.answers(pair(A, B));
  await w.tick();
  await w.look();
  assert.deepEqual(said('b'), { from: undefined, goesOn: true });
  w.sessions.get('a').stop.message = false;      // it was told, and refused once more
  await w.look();
  assert.deepEqual(said('a'), { from: undefined, goesOn: true }, 'its message may be on its way still');
  await w.tick(20);
  await w.look();
  assert.deepEqual(said('a'), { from: undefined, goesOn: undefined });
});

// ---- what their person is told meanwhile (lib/alerts.js) --------------------------------------------------

test('while they go on, one every twenty seconds, nobody is said to need their person, however long the line', async () => {
  const w = host();
  await w.watch();
  const names = Array.from({ length: 30 }, (_, i) => `s${i + 10}`);
  names.forEach((n, i) => w.stopped(n, 40 - i));
  w.agrees(pair(A, B));
  await watched(w, 900);
  assert.deepEqual([w.names(), w.said], [names, []]);
});

test('nor when the answer comes just before they would have been said', async () => {
  for (const at of [30, 40, 50, 60]) {
    const w = host();
    await w.watch();
    ['a', 'b', 'c'].forEach((n, i) => w.stopped(n, 3 - i));
    await watched(w, at);
    w.agrees(pair(A, B));
    await watched(w, 120);
    assert.deepEqual([w.names(), w.said], [['a', 'b', 'c'], []], `answered after ${at} s`);
  }
});

test('nor while the message is on its way, whichever its session shows first: its hook\'s word or the record of it', async () => {
  const shows = { hook: (w, s) => { Object.assign(s, { word: 'running', since: w.ms }); }, record: (w, s) => { s.stop = { ...s.stop, message: true }; } };
  for (const order of [['hook', 'record'], ['record', 'hook']]) {
    const w = host();
    await w.watch();
    ['a', 'b', 'c', 'd'].forEach((n, i) => w.stopped(n, 9 - i));
    const { typeIntoClaude } = w.box;
    w.box.typeIntoClaude = async (name, ...rest) => {
      const s = w.sessions.get(name);
      const { stop } = s;
      const r = await typeIntoClaude(name, ...rest);
      s.stop = { ...stop, message: false };      // it is typed, and nothing tells of it yet
      await w.watch();
      for (const what of order) { shows[what](w, s); await w.watch(); }
      s.stop = null;
      w.works(name);
      await w.watch();
      return r;
    };
    w.agrees(pair(A, B));
    await watched(w, 300);
    assert.deepEqual([w.names(), w.said], [['a', 'b', 'c', 'd'], []], order.join(' first, then '));
  }
});

test('nor while a draft holds the message in its queue for a moment. One that it did not set going is said a little later', async () => {
  for (const lost of [false, true]) {
    const w = host();
    await w.watch();
    const a = w.stopped('a', 5);
    const { enqueueSend } = w.box;
    w.box.enqueueSend = async (...args) => { a.holds = 'just begun'; return enqueueSend(...args); };
    w.agrees(pair(A, B));
    await watched(w, 70);
    assert.equal(a.queue.length, 1);
    if (lost) a.queue.shift();                   // the daemon has ended in between, say
    a.holds = '';
    await watched(w, 40);
    assert.deepEqual([w.names(), w.said], [lost ? [] : ['a'], []]);
    await watched(w, 300);
    assert.deepEqual(w.said, lost ? [stopped(['a'], 'Your next message to it sets it going.')] : []);
  }
});

test('after a second switch those that are left are said to need their person again, and one more answer sets them going', async () => {
  for (const [before, more] of [[20, []], [80, [stopped(['a', 'b', 'c', 'd'], ONE_ANSWER)]]]) {   // answered before the first notice, or by it
    const w = host();
    await w.watch();
    ['a', 'b', 'c', 'd'].forEach((n, i) => w.stopped(n, 9 - i));
    await watched(w, before);
    w.agrees(pair(A, B));
    await watched(w, 30);
    assert.deepEqual([w.names(), w.said], [['a'], more]);
    w.switchTo(C);
    await watched(w, 50);
    assert.deepEqual(w.said, more, 'whoever stops now is to be in that notice as well');
    await watched(w, 3600);
    assert.deepEqual([w.names(), w.said], [['a'], [...more, stopped(['b', 'c', 'd'], ONE_ANSWER)]]);
    w.agrees(pair(A, B), pair(A, C));
    await watched(w, 300);
    assert.deepEqual([w.names(), w.said.length], [['a', 'b', 'c', 'd'], more.length + 1]);
  }
});

test('held for minutes, by a hold on new work or by usage, they are said, with what holds them. Once that is over they go on', async () => {
  const says = 'They will go on by themselves, but not while new work is held or the account\'s usage is nearly used up. Your next message to each sets it going at once.';
  for (const [what, begins, ends] of [
    ['a hold', (w) => w.files.add('STOP'), (w) => w.files.clear()],
    ['usage', (w) => { w.windows = { weekly_all: { percent: 95, severity: 'normal' } }; }, (w) => { w.windows = {}; }],
  ]) {
    const w = host();
    await w.watch();
    ['a', 'b', 'c'].forEach((n, i) => w.stopped(n, 9 - i));
    begins(w);
    w.agrees(pair(A, B));
    await watched(w, 300);
    assert.deepEqual(w.said, [], `${what}: it may be over in a moment`);
    await watched(w, 3600);
    assert.deepEqual([w.names(), w.said], [[], [stopped(['a', 'b', 'c'], says)]], what);
    ends(w);
    await watched(w, 300);
    assert.deepEqual([w.names(), w.said.length], [['a', 'b', 'c'], 1], what);
  }
});

test('one that something else holds up is said as well, once the others have gone on', async () => {
  const says = 'It should go on by itself, but could not so far. Your next message to it sets it going.';
  for (const what of [{ holds: 'half a sentence' }, { away: true }, { row: { headroom: { autoResume: true, family: 'fable' } } }]) {
    const w = host();
    await w.watch();
    ['a', 'b', 'c'].forEach((n, i) => w.stopped(n, 9 - i));
    w.files.add('STOP-FABLE');
    Object.assign(w.sessions.get('a'), what);
    w.agrees(pair(A, B));
    await watched(w, 300);
    assert.deepEqual([w.names(), w.said], [['b', 'c'], []]);
    await watched(w, 3600);
    assert.deepEqual([w.names(), w.said], [['b', 'c'], [stopped(['a'], says)]], JSON.stringify(what));
  }
});

test('a try that comes to nothing is no sign that they go on: they are said as well, and tried every twenty seconds at the most', async () => {
  const says = 'They should go on by themselves, but could not so far. Your next message to each sets it going.';
  for (const [what, begins, ends] of [
    ['the disk takes nothing', (w) => { w.saves = false; }, (w) => { w.saves = true; }],
    ['each pane has changed by the time it is to be typed into', (w) => { w.type = w.box.typeIntoClaude; w.box.typeIntoClaude = async () => ({ untyped: true }); }, (w) => { w.box.typeIntoClaude = w.type; }],
  ]) {
    const w = host();
    const tries = [];
    const { tell } = w.box.accountGoOn;
    w.box.accountGoOn = { ...w.box.accountGoOn, tell: (kept, n, now) => { tries.push(now); return tell(kept, n, now); } };
    await w.watch();
    ['a', 'b', 'c'].forEach((n, i) => w.stopped(n, 9 - i));
    begins(w);
    w.agrees(pair(A, B));
    await watched(w, 300);
    assert.deepEqual(w.said, [], `${what}: it may be over in a moment`);
    await watched(w, 3600);
    assert.equal(w.said.length, 1, what);
    assert.match(w.said[0], /^3 Claude Code sessions stopped: /, what);
    assert.ok(w.said[0].endsWith(says), `${what}: ${w.said[0]}`);
    const at = [...new Set(tries)];
    assert.ok(at.length > 100 && at.slice(1).every((t, i) => t - at[i] >= 20 * S), `${what}: ${at.length} times`);
    ends(w);
    await watched(w, 300);
    assert.deepEqual([w.names().sort(), w.said.length], [['a', 'b', 'c'], 1], what);
  }
});

test('one that was to go on by itself and is asked all the same is said, though a notice had named it before', async () => {
  const w = host();
  await w.watch();
  const a = w.stopped('a', 9);
  w.stopped('b', 8);
  await watched(w, 80);
  assert.deepEqual(w.said, [stopped(['a', 'b'], ONE_ANSWER)]);
  w.agrees(pair(A, B));
  await w.tick();
  await w.watch();
  const { typeIntoClaude } = w.box;
  w.box.typeIntoClaude = async (...args) => {    // it is of another organisation, say
    const r = await typeIntoClaude(...args);
    if (args[0] === 'a') Object.assign(a, { word: 'running', since: w.ms, asks: true, stop: { ...a.stop, message: true } });
    return r;
  };
  await w.tick();
  await w.watch();
  assert.deepEqual(w.said.slice(1), ['Claude Code session a is waiting for an answer.']);
});

test('where the next message brings up no question it is not said to: the pair is answered for good, or the host is back on their account', async () => {
  const w = host();
  await w.watch();
  const off = { row: { headroom: { autoResume: false, family: 'opus' } } };
  w.stopped('off', 5, off);
  w.agrees(pair(A, B));
  await watched(w, 120);
  assert.deepEqual(w.said, [stopped(['off'], 'Your next message to it sets it going.')]);
  w.stopped('off-2', 5, off);
  w.stopped('other', 5, { account: C });
  await watched(w, 900);
  assert.deepEqual(w.said.slice(1), [stopped(['off-2', 'other', 'off'], 'Your next message to each sets it going, or brings up the question of how it goes on.')]);

  const back = host();
  await back.watch();
  back.stopped('a', 5);
  back.stopped('b', 5);
  back.switchTo(A);
  await watched(back, 120);
  assert.deepEqual(back.said, [stopped(['a', 'b'], 'Your next message to each sets it going.')]);
});

// ---- what the daemon reads for it ----------------------------------------------------------------

test('the note of the account may stand far back in its transcript. Where there is none, that is said once', async () => {
  const w = await stoppedHost('far', 'near', 'none');
  const work = Buffer.from(`${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', content: 'x'.repeat(1024 * 1024) }] } })}\n`);
  for (const [name, note] of [['far', w.sessions.get('far').note], ['none', Buffer.alloc(0)]]) {
    Object.assign(w.sessions.get(name), { note: Buffer.concat([note, ...Array(9).fill(work)]), stop: { ...w.sessions.get(name).stop, at: w.ms, refusedAt: w.ms } });
  }
  await w.tick(3);
  w.agrees(pair(A, B));
  await w.tick(20);
  assert.deepEqual(w.names().sort(), ['far', 'near']);
  assert.deepEqual(w.logs.filter((l) => !l.includes('one after the other')), ['account: none: its transcript does not say which account it was started with, so no answer in another session sets it going']);
});

test('Claude Code\'s file is not read while it is larger than 8 MB, and that is said once', async () => {
  const w = await stoppedHost('a');
  const { reads } = w;
  const answered = { approvedAccountMoves: { [pair(A, B)]: true } };
  w.writes({ ...answered, projects: 'x'.repeat(8 * 1024 * 1024) });
  await w.tick(5);
  assert.deepEqual([w.typed, w.logs], [[], ['account: ~/.claude.json is larger than 8 MB, so an answer that is given for good is not seen']]);
  w.writes({ ...answered, projects: 'x'.repeat(7 * 1024 * 1024) });
  await w.tick(5);
  assert.deepEqual([w.names(), w.logs.length], [['a'], 2]);
  assert.ok(w.reads > reads);
});

test('what is no entry of the line in the daemon\'s own file is passed over', async () => {
  const w = host({ slug: B, account: B, at: T0 - 3600 * S, open: {}, moves: [], next: [null, 'x', 7] });
  w.stopped('a', 60);
  await w.tick();
  await w.answers(pair(A, B));
  await w.tick(5);
  assert.deepEqual([w.names(), w.kept().next, w.logs.length], [['a'], [], 1]);
});
