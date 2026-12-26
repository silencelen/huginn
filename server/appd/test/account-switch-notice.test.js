'use strict';
// The notice of an account switch, and what it says about the sessions that run.
//
// Claude Code 2.1.339 and later binds a session to the login it was started with: after a switch the session stops
// at one of its next requests and asks (lib/accountswitch.js). The notice names those, as far as the daemon can know
// them: from the version each session runs, from the login its transcript names, and from the pairs of accounts the
// person has answered for good. The switch waits for none of it.
//
// The daemon's own switch case, lifted, on transcripts in a folder of the test's own. Its `fs` has no synchronous
// call in it: whatever would read on the event loop throws.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { lift } = require('./ladder-lift');
const accountSwitch = require('../lib/accountswitch');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'account-switch-'));
after(() => { fs.rmSync(dir, { recursive: true, force: true }); });

const uuid = (n) => `00000000-0000-4000-8000-0000000000${n}`;
const [A, B, C, ORG] = [uuid('a1'), uuid('b2'), uuid('c3'), uuid('0f')];
const MB = 1024 * 1024;
const FIRST = 'one@example.com hit 93% (5-hour) — now on two@example.com at 12%. ';
const action = { slug: B, detail: { from: A, fromEmail: 'one@example.com', fromPercent: 93, fromLabel: '5-hour', to: B, toEmail: 'two@example.com', toPercent: 12 } };

const line = (rec) => `${JSON.stringify(rec)}\n`;
const owner = (accountUuid, over = {}) => line({ type: 'session-owner', accountUuid, via: 'login', sessionId: 's', ...over });
const said = (text) => line({ parentUuid: null, isSidechain: false, type: 'user', message: { role: 'user', content: text }, timestamp: '2026-12-25T21:00:00.000Z' });
/** Conversation of about [bytes], in lines of a kilobyte. */
const talk = (bytes) => said('x'.repeat(900)).repeat(Math.ceil(bytes / 1030));

/**
 * A daemon that switches from A to B, with these sessions running: name -> { version, text (its transcript), … }.
 * [approved]: Claude Code's own list of the pairs that were answered with "don't ask again".
 */
function daemon(sessions, { approved = {}, config, ...over } = {}) {
  const world = { pushed: [], relayed: [], logs: [], reads: [], out: 0, atOnce: 0, sent: 1, choice: { slug: A, open: {} } };
  const names = Object.keys(sessions);
  const file = (name) => path.join(dir, `${name}.jsonl`);
  for (const n of names) if (sessions[n].text !== undefined) fs.writeFileSync(file(n), sessions[n].text);
  const configFile = path.join(dir, 'claude.json');
  fs.writeFileSync(configFile, config ?? JSON.stringify({ approvedAccountMoves: approved, oauthAccount: { accountUuid: B, emailAddress: 'two@example.com' } }));
  const fsp = {
    ...fs.promises,
    open: async (...a) => {
      world.out++; world.atOnce = Math.max(world.atOnce, world.out);
      const fh = await fs.promises.open(...a);
      return {
        stat: () => fh.stat(), close: () => { world.out--; return fh.close(); },
        read: (buf, at, len, pos) => { world.reads.push([path.basename(String(a[0]), '.jsonl'), pos, len]); return fh.read(buf, at, len, pos); },
      };
    },
  };
  const L = lift(['applyHeadroomAction', 'announceSwitch', 'lookAtRunning', 'goesOn', 'openedAgain', 'claudeConfig', 'transcriptSliceAsync'], {
    log: (m) => { world.logs.push(m); }, GLYPH: { info: 'i' }, Date, setTimeout, clearTimeout, Buffer,
    ensureSwitchable: async () => ({ ok: true }), performSwitch: async () => ({ ok: true }),
    deliverPush: async (a) => { world.pushed.push(a); return { sent: world.sent }; },
    deliverTelegram: async (t) => { world.relayed.push(t); return true; },
    listSessions: async () => names.map((name) => ({ name, claudeSessionId: `id-${name}`, state: 'running', ...sessions[name].row })),
    // Asked without `force` it answers what was read up to two seconds ago; with it, null where the disk hangs.
    readNativeRegistryAsync: async (at, { force = false } = {}) => (force && world.hangs ? null : names.filter((n) => sessions[n].version && (force || !sessions[n].young))
      .map((n) => ({ sessionId: `id-${n}`, version: sessions[n].version, alive: true }))),
    transcriptPath: (name) => file(name), CLAUDE_CONFIG_PATH: configFile,
    fs: { promises: fsp, constants: fs.constants },
    accountSwitch, projectsLib: require('../lib/projects'), stateFileLib: require('../lib/statefile'), storedUuid: require('../lib/accounts').storedUuid,
    hstate: () => world.state, lastLook: Promise.resolve(), currentRuntime: () => ({ claude: world.claude }),
    accountChoice: { get: () => world.choice, set: (c) => { world.choice = c; }, changed: () => { } },
    ...over,
  });
  world.state = { arbiter: {} };
  world.switch = () => L.applyHeadroomAction({ type: 'switch_account', ...action }, { state: world.state, settings: {}, now: 5 });
  world.announce = L.announceSwitch;
  world.claude = '2.1.355';
  world.openedAgain = (name) => L.openedAgain(`id-${name}`, file(name));
  world.notice = async () => {
    for (const by = Date.now() + 20_000; !world.pushed.length && Date.now() < by;) await new Promise((r) => { setTimeout(r, 5); });
    assert.equal(world.pushed.length, 1, world.logs.join('\n'));
    const { text } = world.pushed[0];
    assert.ok(text.startsWith(FIRST), text);
    return text.slice(FIRST.length);
  };
  return world;
}
const noticeOf = async (...a) => { const w = daemon(...a); await w.switch(); return w.notice(); };
const NOW = '2.1.355';

test('it names the sessions that will stop and ask, and no others', async () => {
  assert.equal(await noticeOf({
    build: { version: NOW, text: owner(A) + talk(2000) },
    docs: { version: '2.1.339', text: said('hello') + owner(A) },
    // Started with the account that is on now, or no longer bound to the login file at all.
    same: { version: NOW, text: owner(B) + talk(2000) },
    key: { version: NOW, text: owner(A, { via: 'api-key' }) },
    // Stopped before this, and said so then.
    before: { version: NOW, text: owner(C), row: { state: 'attention', needs: 'account' } },
    shell: { row: { claudeSessionId: null, state: null } },
  }), '2 running sessions (build, docs) will stop at one of their next steps, and then ask how to go on.');
});

test('one that is not known for sure is counted, not named', async () => {
  const text = await noticeOf({
    a: { version: NOW, text: owner(A) },
    nothing: { version: NOW, text: talk(5000) },
    gone: { version: NOW },
    versionless: { text: owner(A) },
  });
  assert.equal(text, '1 running session (a) will stop at one of its next steps, and then ask how to go on. 3 more may.');
  assert.equal(await noticeOf({ nothing: { version: NOW, text: talk(5000) }, gone: { version: NOW } }),
    '2 running sessions may stop at one of their next steps, and then ask how to go on.');
});

test('a pair that was answered with "don\'t ask again" goes on, in that direction', async () => {
  const pair = (x, y) => `oauth:${x}:${ORG}>oauth:${y}:${ORG}`;
  const sessions = { a: { version: NOW, text: owner(A) }, c: { version: NOW, text: owner(C) } };
  assert.equal(await noticeOf(sessions, { approved: { [pair(A, B)]: true, [pair(B, C)]: true, [pair(C, B)]: false } }),
    '1 running session (c) will stop at one of its next steps, and then ask how to go on.');
  assert.equal(await noticeOf({ a: sessions.a }, { approved: { [pair(A, B)]: true } }), 'No running session has to stop for it.');
  // Claude Code's own file cannot be read: nobody knows what was answered.
  assert.equal(await noticeOf(sessions, { config: '{"approvedAcc' }), '2 running sessions may stop at one of their next steps, and then ask how to go on.');
});

test('an older Claude Code keeps the old account until it restarts, as before', async () => {
  assert.equal(await noticeOf({ a: { version: NOW, text: owner(A) }, old: { version: '2.1.338', text: talk(2000) }, older: { version: '2.1.322', text: talk(2000) } }),
    '1 running session (a) will stop at one of its next steps, and then ask how to go on. 2 on an older Claude Code keep the old account until they restart.');
  assert.equal(await noticeOf({ old: { version: '2.1.280', text: talk(2000) } }),
    'No running session has to stop for it. 1 on an older Claude Code keeps the old account until it restarts.');
});

test('the versions are read at the switch, and where that does not come back, the last ones known count', async () => {
  const sessions = { a: { version: NOW, text: owner(A) }, old: { version: '2.1.322', text: owner(A), young: true } };
  for (const [hangs, rest] of [[false, '1 on an older Claude Code keeps the old account until it restarts.'], [true, '1 more may.']]) {
    const w = Object.assign(daemon(sessions), { hangs });
    await w.switch();
    assert.equal(await w.notice(), `1 running session (a) will stop at one of its next steps, and then ask how to go on. ${rest}`);
  }
});

test('the last note of a login counts, and only a note', async () => {
  const quoted = said(`it says ${owner(C).trim()} there`) + line({ parentUuid: null, type: 'user', toolUseResult: { type: 'session-owner', accountUuid: C, via: 'login' } });
  assert.equal(await noticeOf({
    moved: { version: NOW, text: owner(A) + talk(3000) + owner(B) + talk(3000) },
    quoting: { version: NOW, text: owner(B) + talk(3000) + quoted + '{"type":"session-owner","accountUuid":"' },
    back: { version: NOW, text: owner(B) + talk(3000) + owner(A) + quoted },
  }), '1 running session (back) will stop at one of its next steps, and then ask how to go on.');
});

test('transcripts are read from the end, in steps, no further back than 8 MB, one after the other', async () => {
  const step = 256 * 1024;
  // The note lies across the edge of two windows.
  const tail = talk(step);
  const across = owner(A);
  const w = daemon({
    far: { version: NOW, text: owner(A) + talk(3 * MB) },
    tooFar: { version: NOW, text: owner(A) + talk(9 * MB) },
    edge: { version: NOW, text: talk(step) + across + tail.slice(tail.length - step + 60) },
  });
  await w.switch();
  assert.equal(await w.notice(), '2 running sessions (far, edge) will stop at one of their next steps, and then ask how to go on. 1 more may.');
  assert.equal(w.atOnce, 1, 'one file at a time');
  const of = (name) => w.reads.filter(([n]) => n === name);
  assert.ok(w.reads.every(([, , len]) => len <= step), 'no read is larger than a step');
  assert.ok(of('tooFar').reduce((sum, [, , len]) => sum + len, 0) <= 8.3 * MB);
  const at = of('far').map(([, pos]) => pos);
  assert.deepEqual(at, [...at].sort((x, y) => y - x), 'from the end back');
  assert.equal(of('edge').length, 2);
});

test('the switch waits for none of it', async () => {
  let give;
  const w = daemon({ a: { version: NOW, text: owner(A) } }, { listSessions: () => new Promise((ok) => { give = ok; }) });
  await w.switch();
  assert.deepEqual([w.state.arbiter.lastSwitchAt, w.state.arbiter.switches], [5, 1]);
  assert.deepEqual(w.pushed, []);
  give([{ name: 'a', claudeSessionId: 'id-a', state: 'idle' }]);
  assert.match(await w.notice(), /^1 running session \(a\) will stop /);
});

test('after two minutes it goes out with what is known by then', async () => {
  const stuck = { ...fs.promises, open: (f, ...a) => (/b\.jsonl$/.test(f) ? new Promise(() => { }) : fs.promises.open(f, ...a)) };
  const sessions = { a: { version: NOW, text: owner(A) }, b: { version: NOW, text: owner(A) }, c: { version: NOW, text: owner(A) }, old: { version: '2.1.300' } };
  const w = daemon(sessions, { fs: { promises: stuck, constants: fs.constants } });
  await w.announce(action.detail, action.slug, 2000);
  assert.equal(await w.notice(), '1 running session (a) will stop at one of its next steps, and then ask how to go on. 2 more may. 1 on an older Claude Code keeps the old account until it restarts.');

  // No list, because tmux does not answer: nothing is known of any session.
  for (const listSessions of [async () => null, () => new Promise(() => { }), async () => { throw new Error('x'); }]) {
    const none = daemon(sessions, { listSessions });
    await none.announce(action.detail, action.slug, 50);
    assert.equal(await none.notice(), 'Running sessions that were started with another account may stop at one of their next steps, and then ask how to go on.');
  }
});

test('those that will stop, may or have already have a choice to make, and what each was started with is kept for it', async () => {
  const w = daemon({
    build: { version: NOW, text: owner(A) },
    nothing: { version: NOW, text: talk(5000) },
    same: { version: NOW, text: owner(B) },
    old: { version: '2.1.338', text: owner(A) },
    stopped: { version: NOW, text: owner(A), row: { state: 'attention', needs: 'account' } },
  });
  const [build, nothing, stopped] = [A, null, null].map((from) => ({ from, askedAt: 0 }));
  const all = { 'id-build': build, 'id-nothing': nothing, 'id-stopped': stopped };
  for (const [before, lastSwitchAt, open] of [
    [{ slug: A, open: { 'id-gone': { from: C, askedAt: 1 } } }, 0, all],
    // One that has asked is as it was. `same` goes on with this account, but for the question that is on its screen.
    [{ slug: C, open: { 'id-build': { from: A, askedAt: 7, on: true }, 'id-same': { from: B, askedAt: 8 }, 'id-stopped': { from: A, askedAt: 9 }, 'id-old': { from: A, askedAt: 1 } } }, 0,
      { ...all, 'id-build': { from: A, askedAt: 7 }, 'id-same': { from: B, askedAt: 8, on: true }, 'id-stopped': { from: A, askedAt: 9 } }],
    // The first look after an update, where the daemon had switched before, and where it never has.
    [{}, 1, all],
    [{}, 0, { 'id-build': build, 'id-stopped': stopped }],
    // It was stopped in the middle of the look after a switch, and begins again.
    [{ slug: null, before: C, open: { 'id-nothing': { from: null, askedAt: 0 } } }, 0, all],
  ]) {
    w.choice = before;
    w.state.arbiter.lastSwitchAt = lastSwitchAt;
    await w.announce(action.detail, B);
    assert.deepEqual([w.choice.slug, w.choice.account, 'before' in w.choice], [B, B, false]);
    assert.deepEqual({ ...w.choice.open }, open);
  }
});

test('they have it from the start, however long it takes to read what each was started with, and one that makes it meanwhile is through', async () => {
  let read;
  const answers = new Promise((ok) => { read = ok; });
  let waits = false;
  const slow = { ...fs.promises, open: async (f, ...a) => { if (/docs\.jsonl$/.test(f)) { waits = true; await answers; } return fs.promises.open(f, ...a); } };
  const w = daemon({ build: { version: NOW, text: owner(A) }, docs: { version: NOW, text: owner(A) }, other: { version: NOW, text: owner(A) } },
    { fs: { promises: slow, constants: fs.constants } });
  const asked = (askedAt) => ({ from: A, askedAt });
  w.choice = { slug: C, open: { 'id-build': asked(3), 'id-docs': asked(4), 'id-other': asked(5) } };
  const done = w.announce(action.detail, B);
  for (const by = Date.now() + 20_000; !waits && Date.now() < by;) await new Promise((ok) => { setTimeout(ok, 5); });
  assert.deepEqual([w.choice.slug, w.choice.before, { ...w.choice.open }], [B, C, { 'id-build': asked(3), 'id-docs': asked(4), 'id-other': asked(5) }]);
  delete w.choice.open['id-docs'];
  read();
  await done;
  assert.deepEqual([w.choice.slug, 'before' in w.choice, { ...w.choice.open }], [B, false, { 'id-build': asked(3), 'id-other': asked(5) }]);
});

test('a conversation that is opened again has a choice to make as well, unless it goes on with the account in use', async () => {
  const w = daemon({
    before: { text: owner(A) + talk(2000) }, nothing: { text: talk(5000) }, same: { text: owner(B) }, asked: { text: owner(A) }, agreed: { text: owner(C) },
  }, { approved: { [`oauth:${C}:${ORG}>oauth:${B}:${ORG}`]: true } });
  const names = ['before', 'nothing', 'same', 'asked', 'agreed'];
  const asked = { from: A, askedAt: 7 };
  for (const [claude, open] of [
    [NOW, { 'id-before': { from: A, askedAt: 0 }, 'id-nothing': { from: null, askedAt: 0 }, 'id-asked': asked }],
    ['2.1.338', { 'id-asked': asked }],   // it keeps its login, whatever the login file says
  ]) {
    w.claude = claude;
    w.choice = { slug: B, account: B, open: { 'id-asked': { ...asked } } };
    await Promise.all(names.map(w.openedAgain));
    assert.deepEqual(w.choice, { slug: B, account: B, open }, claude);
  }
  assert.equal(w.atOnce, 1, 'one transcript after the other, however many are opened');
  // No account was ever looked at: the first look finds it among those that run.
  w.choice = {};
  await w.openedAgain('before');
  assert.deepEqual(w.choice, {});
});

test('also one that is opened while the daemon goes through a list that was made without it', async () => {
  let listed;
  const list = new Promise((ok) => { listed = ok; });
  const w = daemon({ before: { text: owner(A) }, same: { text: owner(B) } }, { listSessions: () => list });
  w.choice = { slug: A, account: A, open: {} };
  const all = [w.announce(action.detail, B), w.openedAgain('before'), w.openedAgain('same')];
  await new Promise((ok) => { setTimeout(ok, 200); });
  listed([]);
  await Promise.all(all);
  assert.deepEqual({ ...w.choice.open }, { 'id-before': { from: A, askedAt: 0 } });
});

test('it is made with an answer after the question, or with one a day after the switch', () => {
  const made = (askedAt, workAt, turn) => accountSwitch.choiceMade({ at: 1000, askedAt, workAt, turn });
  const day = 24 * 3600_000;
  assert.deepEqual([made(5000, 6000, 'over'), made(5000, 6000, 'on')], [true, true]);
  // The message itself, an error, or what was said before the question.
  assert.deepEqual([made(5000, 6000, null), made(5000, 4000, 'over')], [false, false]);
  // Never seen to ask: it may have answered on the login it held in memory.
  assert.deepEqual([made(0, 6000, 'over'), made(0, 2000 + day, null), made(0, 2000 + day, 'over')], [false, false, true]);
});

test('it goes the way it went: a push, or else the relay, with the addresses it had', async () => {
  const many = Object.fromEntries(Array.from({ length: 12 }, (_, i) => [`s${i + 1}`, { version: NOW, text: owner(A) }]));
  const w = daemon(many);
  w.sent = 0;
  await w.switch();
  const text = await w.notice();
  assert.equal(text, '12 running sessions (s1, s2, s3, s4, s5, s6, s7, s8, s9, s10 and 2 more) will stop at one of their next steps, and then ask how to go on.');
  const { kind, title, subject } = w.pushed[0];
  assert.deepEqual([kind, title, subject], ['account_switch', 'Switched Claude account', B]);
  assert.deepEqual(w.relayed, [`i switched Claude account\n${FIRST}${text}`]);
  assert.doesNotMatch(text, /@/);
  assert.doesNotMatch(w.logs.filter((l) => l !== w.logs[0]).join('\n'), /@/);
});
