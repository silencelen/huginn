'use strict';
// The notice of a session that Claude Code stopped because the host's account changed (lib/accountstop.js).
//
// One change of account stops every session that was started with the old one, each at its next request. So what
// stops within a minute is one notice that names them all, in the daemon's own words: Claude Code's rows for the
// question after it are e-mail addresses. What stops after that is the next notice, ten minutes later. Each stop is
// said once, whatever happens to the daemon in between.
//
// The daemon's own alertTickInner, lifted into a sandbox with the real lib/alerts, lib/alerthold, lib/watch and
// lib/clients, a fake clock, and a push and a relay that record what they were given.

const { test } = require('node:test');
const assert = require('node:assert');
const alertsLib = require('../lib/alerts');
const alertHoldLib = require('../lib/alerthold');
const clientsLib = require('../lib/clients');
const questionsLib = require('../lib/questions');
const { digest } = require('../lib/watch');
const { lift } = require('./appd-lift');

const T0 = 1_760_000_000_000;
const S = 1000;
const ORDERED = (name) => `Claude Code session ${name} stopped: it was started with another account. `
  + 'Your next message to it brings up the question of how it goes on.';

function watcher({ mode = 'always', prev = null, push = true, clientState = clientsLib.emptyState() } = {}) {
  const clock = { ms: T0 };
  class FakeDate extends Date { static now() { return clock.ms; } }
  const copy = (o) => JSON.parse(JSON.stringify(o));
  let saved = { enabled: true, mode, sent: {}, prev, prevAt: prev ? T0 - 10 * S : undefined, delivered: 0, lastAt: null };
  // `stops`: what the session list knows of each stop beyond its row. `asking`: whose screen shows the account question.
  // `refuses`: what the push service does not take. `tried`: when something was sent, whether or not it arrived.
  const world = { sessions: [], up: true, refuses: () => false, tried: [], pushed: [], relayed: [], logs: [], stops: new Map(), asking: new Set() };
  /** A daemon started on what the last one left on disk. */
  world.restart = () => {
    const { fns } = lift(['alertTickInner'], {
      Date: FakeDate, restarts: new Map(), log: (...a) => { world.logs.push(a.join(' ')); },
      listSessions: async () => copy(world.sessions),
      chatStates: () => [], chatAsksNow: () => ({}), headroomFacts: () => ({}), digest, ...alertsLib,
      listedStops: world.stops,
      captureScreen: async (name) => ({ lines: [name] }), questionsFor: () => [], questionsLib,
      promptFor: (name) => ({ prompt: world.asking.has(name) ? { question: 'This session belongs to another account', options: [{ number: 1, label: 'Copy to someone@example.com and continue' }], fingerprint: 'f' } : null }),
      accountDialogUp: ([name]) => world.asking.has(name),
      deliverPush: async (a) => { world.tried.push((clock.ms - T0) / S); if (!world.up || !push || world.refuses(a)) return { sent: 0 }; world.pushed.push({ ...copy(a), at: (clock.ms - T0) / S }); return { sent: 1 }; },
      clientsLib, clientState,
      deliverTelegram: async (text) => { if (!world.up) return false; world.relayed.push(text); return true; },
      loadAlertState: () => copy(saved), saveAlertState: (st) => { saved = copy(st); }, alertHoldLib,
      buddyHub: { observeSessions() { } }, sleep: async () => { }, DIALOG_LATE_MS: 700,
    });
    world.fns = fns;
  };
  world.restart();
  world.tick = async (sec, hold = null) => { clock.ms = T0 + sec * S; await world.fns.alertTickInner(copy(saved), hold); };
  /** Every tick of ten seconds, from [a] to [b]. */
  world.run = async (a, b, hold = null) => { for (let t = a; t <= b; t += 10) await world.tick(t, hold); };
  world.news = () => world.pushed.filter((a) => a.kind !== 'session_resolved');
  world.held = () => saved.held || [];
  return world;
}
const row = (name, state = 'running') => ({ name, state, stateSince: T0 / S, claudeSessionId: `id-${name}`, attachedClients: 0, project: null });
/** The row of a stopped session. [since] is when it stopped, in seconds of the fake clock. */
const stopped = (name, since = 5) => ({ ...row(name, 'attention'), stateSince: T0 / S + since, needs: 'account' });
/** Every session moved to another account, unless a test says otherwise. */
const stop = (w, rows, moved = true) => { for (const r of rows) if (r.needs) w.stops.set(r.name, { moved }); w.sessions = rows; };

test('a session that stopped is said once, a minute later, in the words of the daemon', async () => {
  const w = watcher();
  w.sessions = [row('build'), row('docs')];
  await w.tick(0);
  stop(w, [stopped('build'), row('docs')]);
  await w.run(10, 60);
  assert.deepEqual(w.pushed, [], 'others may stop as well');
  await w.run(70, 7200);
  assert.deepEqual(w.pushed.map((a) => [a.kind, a.subject, a.title, a.text]), [['sessions_stopped', 'build', 'build needs you', ORDERED('build')]]);
  assert.deepEqual(w.relayed.map((t) => t.split('\n')[1]), [ORDERED('build')]);
});

test('those that stop within a minute are one notice that names them all', async () => {
  const w = watcher();
  w.sessions = ['a', 'b', 'c', 'd'].map((n) => row(n));
  await w.tick(0);
  stop(w, [stopped('a'), row('b'), row('c'), row('d')]);
  await w.run(10, 30);
  stop(w, [stopped('a'), stopped('b', 35), stopped('c', 36), row('d')]);
  await w.run(40, 80);
  stop(w, [stopped('a'), stopped('b', 35), stopped('c', 36), stopped('d', 85)]);
  await w.run(90, 3600);
  assert.deepEqual(w.news().map((a) => a.text), [
    '3 Claude Code sessions stopped: a, b, c. They were started with another account. Your next message to each brings up the question of how it goes on.',
    // The later one takes the place of the first on a phone, so it is of all that stand there, and begins with what is new.
    '4 Claude Code sessions stopped: d, a, b, c. They were started with another account. Your next message to each brings up the question of how it goes on.',
  ]);
  const [all] = w.news();
  assert.deepEqual([all.kind, all.title, all.subject || '', all.options || [], all.fingerprint || ''], ['sessions_stopped', '3 sessions need you', '', [], '']);
  assert.equal(w.relayed.length, 2);
  assert.match(w.relayed[0], /3 sessions need you\n3 Claude Code sessions stopped: a, b, c\./);
});

test('of those that were told of the next notice names only who stands there still, and one that is left alone by its name', async () => {
  const w = watcher();
  w.sessions = ['a', 'b', 'c', 'd', 'e'].map((n) => row(n));
  await w.tick(0);
  stop(w, [stopped('a'), stopped('b'), stopped('c'), row('d'), row('e')]);
  await w.run(10, 80);
  w.asking.add('b');
  stop(w, [row('a'), row('b', 'attention'), stopped('c'), stopped('d', 605), row('e')]);
  await w.run(610, 700);
  assert.match(w.news().at(-1).text, /^2 Claude Code sessions stopped: d, c\. They were/);
  stop(w, [row('a'), row('b'), row('c'), row('d'), stopped('e', 1505)]);
  await w.run(1510, 1600);
  assert.deepEqual([w.news().at(-1).subject, w.news().at(-1).title, w.news().at(-1).text], ['e', 'e needs you', ORDERED('e')]);
});

test('after a notice the next one waits for ten minutes, and names all that have stopped by then', async () => {
  const w = watcher();
  const names = Array.from({ length: 30 }, (_, i) => `s${i + 1}`);
  await w.tick(0);
  // One a minute, for half an hour.
  for (let i = 0; i < 30; i++) {
    stop(w, names.map((n, k) => (k <= i ? stopped(n, k * 60 + 5) : row(n))));
    await w.run(i * 60 + 10, i * 60 + 60);
  }
  await w.run(1810, 7200);
  const stops = w.pushed.map((a) => a.stopped);
  assert.deepEqual(stops.flat(), names);
  assert.deepEqual(w.pushed.slice(1).map((a) => a.title), stops.slice(1).map((_, i) => `${stops.slice(0, i + 2).flat().length} sessions need you`));
  assert.deepEqual([w.pushed.length, w.pushed[0].at], [4, 70]);
  for (const [i, a] of w.pushed.slice(1).entries()) assert.ok(a.at - w.pushed[i].at >= 600, `${w.pushed.map((x) => x.at)}`);
});

test('it names ten of them, and counts the rest', async () => {
  const w = watcher();
  const names = Array.from({ length: 13 }, (_, i) => `s${i + 1}`);
  w.sessions = names.map((n) => row(n));
  await w.tick(0);
  stop(w, names.map((n) => stopped(n)));
  await w.run(10, 120);
  assert.equal(w.news().length, 1);
  assert.match(w.news()[0].text, /^13 Claude Code sessions stopped: s1, s2, s3, s4, s5, s6, s7, s8, s9, s10 and 3 more\. They were/);
});

test('a daemon that is started again says neither less nor more', async () => {
  const w = watcher();
  w.sessions = [row('a'), row('b')];
  await w.tick(0);
  stop(w, [stopped('a'), stopped('b')]);
  await w.run(10, 20);
  w.restart();                                   // in the minute they gather in
  await w.run(30, 90);
  assert.deepEqual(w.news().map((a) => a.kind), ['sessions_stopped']);
  w.restart();                                   // and after it was said
  await w.run(100, 300);
  assert.equal(w.news().length, 1);
});

test('what had stopped before anybody watched is no news; what an older daemon took for idle is', async () => {
  const w = watcher();
  stop(w, [stopped('a')]);
  await w.run(0, 200);
  assert.deepEqual(w.pushed, []);

  const older = watcher({ prev: { sessions: { a: 'idle' }, sessionsSince: {}, chats: {} } });
  stop(older, [stopped('a')]);
  await older.run(0, 200);
  assert.deepEqual(older.news().map((a) => a.text), [ORDERED('a')]);
});

test('one that goes on within the minute is not said', async () => {
  const w = watcher();
  w.sessions = [row('a'), row('b')];
  await w.tick(0);
  stop(w, [stopped('a'), stopped('b')]);
  await w.run(10, 30);
  w.sessions = [row('a'), stopped('b')];
  await w.run(40, 200);
  assert.deepEqual(w.news().map((a) => a.text), [ORDERED('b')]);
});

test('a stop is one stop, gone for a look or refused once more; the next one is another', async () => {
  const w = watcher();
  w.sessions = [row('a')];
  await w.tick(0);
  stop(w, [stopped('a')]);
  await w.run(10, 80);
  let t = 1000;
  // The last ones: refused again with so much in between that the first time is out of sight, and by another name since.
  const renamed = { ...stopped('b', 9), claudeSessionId: 'id-a' };
  for (const r of [row('a', 'idle'), stopped('a'), row('a'), stopped('a'), stopped('a', 9), renamed]) { stop(w, [r]); await w.run(t, t + 90); t += 100; }
  assert.equal(w.news().length, 1);
  w.sessions = [row('a')];
  await w.tick(2000);
  stop(w, [stopped('a', 2005)]);
  await w.run(2010, 2100);
  assert.deepEqual(w.news().map((a) => a.text), [ORDERED('a'), ORDERED('a')]);
});

test('one that is renamed before it was said is said by its new name, whatever has its old one since', async () => {
  const w = watcher();
  await w.tick(0);
  stop(w, [stopped('a')]);
  await w.run(10, 30);
  // The list has a new session by the old name, before the renamed one.
  stop(w, [{ ...row('a'), claudeSessionId: 'id-new' }, { ...stopped('b', 5), claudeSessionId: 'id-a' }]);
  await w.run(40, 7200);
  assert.deepEqual(w.news().map((a) => [a.at, a.text]), [[70, ORDERED('b')]]);
});

test('the question it asks is announced as a question, whether the stop was said or not: the message that brought it up may be another session\'s', async () => {
  const w = watcher();
  w.sessions = [row('early'), row('late')];
  await w.tick(0);
  stop(w, [stopped('early'), row('late')]);
  await w.run(10, 20);
  // The next message brought the question up, before anybody was told.
  w.asking.add('early');
  w.sessions = [row('early', 'attention'), row('late')];
  await w.tick(30);
  assert.deepEqual(w.news().map((a) => a.text), ['Claude Code session early was started with another account, and asks how to go on.']);
  await w.run(40, 200);
  assert.equal(w.news().length, 1);

  stop(w, [row('early', 'attention'), stopped('late', 205)]);
  await w.run(210, 280);
  assert.equal(w.news()[1].text, ORDERED('late'));
  w.asking.add('late');
  w.sessions = [row('early', 'attention'), row('late', 'attention')];
  await w.run(290, 400);
  assert.deepEqual(w.news().slice(2).map((a) => [a.kind, a.subject, a.text]), [['session_attention', 'late', 'Claude Code session late was started with another account, and asks how to go on.']]);
  // Left with Esc it stands there as before.
  stop(w, [row('early', 'attention'), stopped('late', 205)]);
  await w.run(410, 480);
  assert.equal(w.news().length, 3);
});

test('the rest of the family has words that are true of it', async () => {
  const w = watcher();
  w.sessions = [row('a'), row('b'), row('c')];
  await w.tick(0);
  stop(w, [stopped('a')], false);
  await w.run(10, 80);
  stop(w, [stopped('a'), stopped('b', 95)], false);
  w.stops.set('c', { moved: true });
  w.sessions = [stopped('a'), stopped('b', 95), stopped('c', 95)];
  await w.run(100, 700);
  assert.deepEqual(w.news().map((a) => a.text), [
    'Claude Code session a stopped: it could not go on with its sign-in. The last line of its conversation says what to do.',
    '3 Claude Code sessions stopped: b, c, a. They could not go on with the sign-in they were started with. The last line of each conversation says what to do.',
  ]);
});

test('no address and no button leaves the host, not with the question on the screen either', async () => {
  const w = watcher();
  w.sessions = [row('a')];
  await w.tick(0);
  w.asking.add('a');                             // up, and no hook has said so
  stop(w, [stopped('a')]);
  await w.run(10, 100);
  w.sessions = [row('a', 'attention')];          // seen now, at the look that has its row
  await w.run(110, 200);
  w.sessions = [row('a')];
  await w.tick(210);
  w.sessions = [row('a', 'attention')];
  await w.run(220, 300);
  assert.deepEqual(w.news().map((a) => [a.text, a.options || [], a.fingerprint || '']),
    [ORDERED('a'), ...Array(2).fill('Claude Code session a was started with another account, and asks how to go on.')].map((text) => [text, [], '']));
  assert.doesNotMatch(JSON.stringify([w.pushed, w.relayed]), /@/);
});

test('a notice that reaches nobody is sent when something can be reached, once', async () => {
  const w = watcher();
  w.sessions = [row('a'), row('b'), row('c')];
  await w.tick(0);
  stop(w, [stopped('a'), stopped('b'), row('c')]);
  await w.run(10, 60);
  w.up = false;
  await w.run(70, 100);
  stop(w, [stopped('a'), stopped('b'), stopped('c', 105)]);
  await w.tick(110);
  w.up = true;
  await w.run(120, 300);
  assert.deepEqual(w.news().map((a) => a.text.split('.')[0]), ['3 Claude Code sessions stopped: a, b, c']);
  assert.equal(w.relayed.length, 1);
});

test('where nobody can be reached it is tried once a minute, and is in the journal once', async () => {
  for (const [what, mode, hold] of [['nothing is set up', 'fallback', null], ['the relay is off', 'off', null],
    ['after a hold', 'fallback', { since: T0, until: T0 + 95 * S, by: 'test display' }]]) {
    const w = watcher({ mode });
    w.up = false;
    w.sessions = [row('a'), row('b')];
    await w.tick(0);
    stop(w, [stopped('a'), row('b')]);
    await w.run(10, 90, hold);
    await w.run(100, 600);
    const about = () => w.logs.filter((l) => !/holding|held alert/.test(l));
    const once = about();
    assert.ok(once.length > 0 && once.length <= 2, `${what}: ${once}`);
    assert.match(once.at(-1), /\ba\b.*reached nobody/, what);
    assert.ok(w.tried.length >= 8 && w.tried.every((t, i) => !i || t - w.tried[i - 1] === 60), `${what}: tried at ${w.tried}`);
    w.restart();
    await w.run(610, 3600);
    assert.deepEqual(about(), once, what);
    // Another one stops: that is news, in the journal too.
    stop(w, [stopped('a'), stopped('b', 3605)]);
    await w.run(3610, 7200);
    assert.equal(about().length, once.length * 2, what);
    assert.match(about().at(-1), /\ba, b\b.*reached nobody/, what);
    w.up = true;
    await w.run(7210, 9000);
    assert.deepEqual(w.news().map((a) => a.text.split('.')[0]), ['2 Claude Code sessions stopped: a, b'], what);
  }
});

test('a hold keeps it back, and afterwards it says what is still true', async () => {
  const w = watcher();
  const hold = { since: T0, until: T0 + 3600 * S, by: 'test display' };
  const names = ['a', 'b', 'c', 'd'];
  w.sessions = names.map((n) => row(n));
  await w.tick(0);
  stop(w, names.map((n) => stopped(n)));
  await w.run(10, 80, hold);
  assert.deepEqual(w.pushed, []);
  assert.deepEqual(w.held().map((a) => a.text.split('.')[0]), ['4 Claude Code sessions stopped: a, b, c, d']);

  // One was answered, one asks its question by now.
  w.asking.add('b');
  w.sessions = [row('a'), row('b', 'attention'), stopped('c'), stopped('d')];
  await w.run(90, 100, hold);
  await w.run(110, 200);
  assert.deepEqual(w.news().map((a) => a.text), [
    '2 Claude Code sessions stopped: c, d. They were started with another account. Your next message to each brings up the question of how it goes on.',
    'Claude Code session b was started with another account, and asks how to go on.',
  ]);
  assert.deepEqual(w.held(), []);
});

test('what stopped at different times in one hold is one notice after it', async () => {
  const w = watcher();
  const hold = { since: T0, until: T0 + 3600 * S, by: 'test display' };
  w.sessions = ['told', 'a', 'b', 'c'].map((n) => row(n));
  await w.tick(0);
  stop(w, [stopped('told'), row('a'), row('b'), row('c')]);
  await w.run(10, 80);
  stop(w, [stopped('told'), stopped('a', 85), stopped('b', 86), row('c')]);
  await w.run(90, 700, hold);
  stop(w, [stopped('told'), stopped('a', 85), row('b'), stopped('c', 705)]);
  await w.run(710, 1400, hold);
  assert.equal(w.held().filter((a) => a.kind === 'sessions_stopped').length, 2);
  await w.run(1410, 2100);
  assert.deepEqual(w.news().map((a) => a.text.split('.')[0]), ['Claude Code session told stopped: it was started with another account', '3 Claude Code sessions stopped: a, c, told']);
  assert.deepEqual([w.held(), w.relayed.length], [[], 2]);
});

test('nothing is left to say after a hold in which they all went on', async () => {
  const w = watcher();
  const hold = { since: T0, until: T0 + 3600 * S, by: 'test display' };
  w.sessions = [row('a'), row('b')];
  await w.tick(0);
  stop(w, [stopped('a'), stopped('b')]);
  await w.run(10, 80, hold);
  assert.deepEqual(w.held().map((a) => a.text.split('.')[0]), ['2 Claude Code sessions stopped: a, b']);
  w.sessions = [row('a'), row('b')];
  await w.run(90, 200);
  assert.deepEqual([w.news(), w.held()], [[], []]);
});

test('it goes the way of the others: no relay when a push arrived or when the relay is off', async () => {
  for (const [mode, up, relayed] of [['fallback', true, 0], ['off', false, 0], ['always', true, 1]]) {
    const w = watcher({ mode });
    w.sessions = [row('a'), row('b')];
    await w.tick(0);
    stop(w, [stopped('a'), stopped('b')]);
    w.up = up;
    await w.run(10, 100);
    assert.equal(w.relayed.length, relayed, mode);
  }
});

test('a push about something else in the same look is not the push of the notice', async () => {
  const w = watcher({ mode: 'fallback' });
  w.refuses = (a) => a.kind === 'sessions_stopped';
  w.sessions = [row('a'), row('b')];
  await w.tick(0);
  stop(w, [stopped('a'), row('b')]);
  await w.run(10, 60);
  stop(w, [stopped('a'), row('b', 'attention')]);      // it asks something in the very look that says the stop
  await w.run(70, 300);
  assert.deepEqual(w.news().map((a) => [a.kind, a.subject, a.at]), [['session_attention', 'b', 70]]);
  assert.deepEqual(w.relayed.map((t) => t.split('\n')[1]), [ORDERED('a')]);
});

test('with the relay off a push that failed is sent again', async () => {
  const w = watcher({ mode: 'off' });
  w.refuses = () => true;
  w.sessions = [row('a')];
  await w.tick(0);
  stop(w, [stopped('a')]);
  await w.run(10, 100);
  w.refuses = () => false;
  await w.run(110, 1000);
  assert.deepEqual(w.news().map((a) => a.text), [ORDERED('a')]);
  assert.deepEqual(w.relayed, []);
});

test('an app that only looks in says nothing of a stop: what it looks at has the session as at work', async () => {
  for (const [what, rows, relayed] of [['a stop', [stopped('a')], 1], ['a question', [row('a', 'attention')], 0]]) {
    const w = watcher({ mode: 'fallback', push: false, clientState: clientsLib.noteSeen(clientsLib.emptyState(), 'phone', { notify: true }, T0) });
    w.sessions = [row('a')];
    await w.tick(0);
    stop(w, rows);
    await w.run(10, 100);
    assert.equal(w.relayed.length, relayed, what);
  }
});
