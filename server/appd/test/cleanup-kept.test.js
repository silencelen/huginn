'use strict';
// What the cleanup takes for "still in a list", from the records as they lie on the disk: whole, missing, damaged, in
// great number, and changing while it works. The way through the daemon is in routes-cleanup-chats.test.js.
const { test } = require('node:test');
const assert = require('node:assert');
const { spawnSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree, DAY } = require('./cleanup-world');

const NONE = { chats: 0, rounds: 0, projects: 0, archives: 0 };
const setup = (t, tag) => { const w = world(tag); t.after(() => w.cleanup()); return w; };
const store = (w, ...p) => path.join(w.dataDir, ...p);
const put = (f, o) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, typeof o === 'string' ? o : JSON.stringify(o)); return f; };

/** A conversation 40 days old, with a helper's beside it. → its id */
function talk(w, id = crypto.randomUUID(), days = 40) {
  const f = path.join(w.home, '.claude', 'projects', '-srv-work', `${id}.jsonl`);
  mkfile(f, `{"type":"user","sessionId":"${id}"}\n`);
  mkfile(path.join(f.slice(0, -6), 'subagents', 'agent-1.jsonl'), '{"type":"user"}\n');
  ageTree(f, days); ageTree(f.slice(0, -6), days);
  return id;
}
const file = (w, id) => path.join(w.home, '.claude', 'projects', '-srv-work', `${id}.jsonl`);
const there = (w, id) => [fs.existsSync(file(w, id)), fs.existsSync(path.join(file(w, id).slice(0, -6), 'subagents', 'agent-1.jsonl'))];
const both = [true, true];
const chat = (w, claudeSessionId, more = {}) => { const id = crypto.randomUUID(); return put(store(w, 'chats', id, 'meta.json'), { id, claudeSessionId, ...more }); };
const archive = (w, id, rec, copy = 'x\n') => {
  put(store(w, 'archive', id, 'record.json'), typeof rec === 'string' ? rec : { id, transcriptTruncated: false, endedAt: Math.floor(w.now / 1000) - 39 * 86400, ...rec });
  if (copy !== null) put(store(w, 'archive', id, 'transcript.jsonl'), copy);
};

test('each list keeps its own, in the scan and in the work; an id in capitals is the same id', async (t) => {
  const w = setup(t, 'kept');
  const [ended, resting, run, lead, member, off, whole, cut, none, half, later] = Array.from({ length: 11 }, () => talk(w));
  chat(w, resting.toUpperCase()); chat(w, run, { roundId: 'r1' }); chat(w, null); chat(w, 7);
  put(store(w, 'chats', 'a stray file'), 'x'); fs.mkdirSync(store(w, 'chats', 'empty'));
  put(store(w, 'projects', `${crypto.randomUUID()}.json`), { status: 'archived', lead: { sessionId: lead }, members: [],
    formerMembers: [{ role: 'a', name: 'p-a', sessionId: member, reason: 'project-archived' }, { role: 'b', name: 'p-b', sessionId: off, reason: 'removed' }] });
  put(store(w, 'projects', 'notes.json'), 'x');
  archive(w, whole, {}, fs.readFileSync(file(w, whole), 'utf8')); archive(w, cut, { transcriptTruncated: true }); archive(w, none, {}, null); archive(w, half, { endedAt: null });
  archive(w, later, { endedAt: Math.floor(w.now / 1000) - 50 * 86400 });   // spoken in again after it was archived

  const kept = { chats: 1, rounds: 1, projects: 2, archives: 4 };
  const r = await cleanup.scan(w.ctx());
  assert.deepEqual([r.transcripts.count, r.transcripts.kept], [3, kept], JSON.stringify(r.errors));
  const item = r.items.find((i) => i.kind === 'transcripts');
  const said = r.transcripts.byAge.find((b) => b.olderThanDays === 30);
  assert.deepEqual([said.count, said.bytes], [3, item.bytes]);
  const did = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.deepEqual([did.ok, did.count, did.freedBytes, did.kept, did.errors], [true, 3, said.bytes, kept, []]);
  for (const id of [ended, off, whole]) assert.deepEqual(there(w, id), [false, false]);
  for (const id of [resting, run, lead, member, cut, none, half, later]) assert.deepEqual(there(w, id), both);
});

test('one by one too: an item of the list, a file on its own; unpacking stays allowed', async (t) => {
  const w = setup(t, 'keptone');
  const [ended, resting] = [talk(w), talk(w)];
  const stale = await cleanup.scan(w.ctx());   // before the chat had it
  cleanup.writeReport(stale, w.ctx());
  chat(w, resting);
  const item = stale.items.find((i) => i.kind === 'transcripts');
  const { results } = await cleanup.deleteItems([item.id], w.ctx());
  assert.equal(results[0].ok, true, JSON.stringify(results));
  assert.deepEqual([there(w, ended), there(w, resting)], [[false, false], both]);

  const packed = await cleanup.compressTranscript(file(w, resting), w.ctx());
  assert.match(packed.error, /it is the conversation of a chat in your list/);
  assert.match(cleanup.isProtected(path.dirname(file(w, resting)), w.ctx()), /the conversation of a chat in your list/);
  const whole = fs.readFileSync(file(w, resting));
  fs.writeFileSync(`${file(w, resting)}.gz`, zlib.gzipSync(whole)); fs.unlinkSync(file(w, resting));
  assert.equal((await cleanup.restore(`${file(w, resting)}.gz`, w.ctx())).ok, true);
  assert.ok(fs.readFileSync(file(w, resting)).equals(whole));
});

test('a list that cannot be read: nothing goes, and it says which file', async (t) => {
  const w = setup(t, 'keptnot');
  const ended = talk(w);
  const good = chat(w, crypto.randomUUID());
  const away = path.join(w.root, 'not-mounted');
  const uuid = crypto.randomUUID();
  const cases = {
    'an empty record': [store(w, 'chats', 'c', 'meta.json'), (f) => put(f, ''), /^a chat's record cannot be read \(.*it is damaged\)/],
    'half a record': [store(w, 'chats', 'c', 'meta.json'), (f) => put(f, '{"id":"c","claude'), /^a chat's record cannot be read/],
    'another thing than a record': [store(w, 'chats', 'c', 'meta.json'), (f) => put(f, '[]'), /^a chat's record cannot be read/],
    'a record nobody writes the end of': [store(w, 'chats', 'c', 'meta.json'), (f) => { fs.mkdirSync(path.dirname(f), { recursive: true }); spawnSync('mkfifo', [f]); }, /it is not a file/],
    'a chat on a disk that is away': [store(w, 'chats', 'd'), (f) => fs.symlinkSync(away, f), /^a chat's record cannot be read \(.*ENOENT\)/],
    'a project': [store(w, 'projects', `${uuid}.json`), (f) => put(f, '{'), /^a project's record cannot be read/],
    'the folder of the projects': [store(w, 'projects'), (f) => fs.symlinkSync(away, f), /^the list of projects cannot be read/],
    'the folder of the archive': [store(w, 'archive'), (f) => fs.writeFileSync(f, 'x'), null],
  };
  for (const [what, [at, spoil, why]] of Object.entries(cases)) {
    fs.rmSync(at, { recursive: true, force: true });
    spoil(at);
    if (!why) continue;
    for (const action of ['delete', 'compress']) {
      const r = await cleanup.transcripts(30, action, w.ctx());
      assert.match(r.refused || '', why, what);
      assert.match(r.refused, new RegExp(`cannot be told; nothing was ${action === 'delete' ? 'deleted' : 'changed'}\\. (In the app's list|Move the file|Look on the server)`));
      assert.deepEqual([r.ok, r.count, r.freedBytes, r.kept, r.errors], [false, 0, 0, NONE, [r.refused]], what);
    }
    const s = await cleanup.scan(w.ctx());
    assert.ok(s.errors.some((e) => why.test(e.replace(/^Could not check conversations: /, ''))), JSON.stringify(s.errors));
    assert.deepEqual([s.transcripts.count, s.items.length], [0, 0], what);
    assert.match(cleanup.isProtected(file(w, ended), w.ctx()), /cannot be told/, what);
    assert.deepEqual(there(w, ended), both, what);
    fs.rmSync(at, { recursive: true, force: true });
  }
  // An item from before the damage is refused as well.
  const report = await cleanup.scan(w.ctx());
  cleanup.writeReport(report, w.ctx());
  fs.writeFileSync(good, '{');
  const { results } = await cleanup.deleteItems([report.items.find((i) => i.kind === 'transcripts').id], w.ctx());
  assert.match(results[0].error, /a chat's record cannot be read/);
  // The daemon makes the folder of the chats, so for it a missing one is no empty one; for the command alone it is.
  fs.renameSync(store(w, 'chats'), store(w, 'elsewhere'));
  w.live.daemon = true;
  assert.match((await cleanup.transcripts(30, 'delete', w.ctx())).refused, /^the list of chats cannot be read \(.*ENOENT\)/);
  assert.deepEqual(there(w, ended), both);
  w.live.daemon = false;
  assert.equal((await cleanup.transcripts(30, 'delete', w.ctx())).count, 1);
});

test('an archive whose record is damaged keeps its own conversation, and holds up nobody else\'s', async (t) => {
  const w = setup(t, 'keptarch');
  const [ended, broken, gone] = [talk(w), talk(w), talk(w)];
  archive(w, broken, '{"id":');
  fs.mkdirSync(store(w, 'archive', gone), { recursive: true });   // a folder without a record is no archive
  const r = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.deepEqual([r.ok, r.count, r.kept], [true, 2, { ...NONE, archives: 1 }]);
  assert.deepEqual([there(w, ended), there(w, gone), there(w, broken)], [[false, false], [false, false], both]);
});

test('changed in the middle: a chat that comes to need one, a session that starts, a record that breaks', async (t) => {
  const w = setup(t, 'keptmid');
  // They go in the order of the folder; the clock moves on with each look, and the change comes after the first is gone.
  const ids = Array.from({ length: 6 }, () => talk(w)).sort();
  const c = w.ctx();
  let at = w.now;
  const order = fs.readdirSync(path.dirname(file(w, ids[0]))).filter((n) => n.endsWith('.jsonl')).map((n) => n.slice(0, 36));
  const seen = () => order.filter((id) => !fs.existsSync(file(w, id))).length;
  const live = { sessionIds: [], cwds: [], transcripts: [] };
  const ctx = { ...c, now: () => { at += 1000; if (seen() === 1) change(); return at; }, getLive: () => live };
  let change = () => { chat(w, order[2]); live.sessionIds = [order[4]]; change = () => {}; };
  const r = await cleanup.transcripts(30, 'delete', ctx);
  assert.deepEqual([r.count, r.skippedLive, r.kept.chats, r.errors], [4, 1, 1, []]);
  assert.deepEqual([there(w, order[2]), there(w, order[4])], [both, both]);

  order.forEach((id) => { if (!fs.existsSync(file(w, id))) talk(w, id); });
  live.sessionIds = [];
  change = () => { put(store(w, 'chats', 'x', 'meta.json'), '{'); change = () => {}; };
  const s = await cleanup.transcripts(30, 'delete', ctx);
  assert.deepEqual([s.ok, s.count > 0, s.refused], [false, true, undefined]);
  assert.match(s.errors[0], /^a chat's record cannot be read .*; the rest was left as it was\. /);
  assert.ok(order.filter((id) => fs.existsSync(file(w, id))).length >= 4);
});

test('two at once, and thousands of chats', async (t) => {
  const w = setup(t, 'keptmany');
  const ended = Array.from({ length: 20 }, () => talk(w));
  const mine = Array.from({ length: 20 }, () => talk(w));
  mine.forEach((id) => chat(w, id));
  for (let i = 0; i < 3000; i++) chat(w, crypto.randomUUID());
  const t0 = process.hrtime.bigint();
  const [a, b] = await Promise.all([cleanup.transcripts(30, 'delete', w.ctx()), cleanup.transcripts(30, 'compress', w.ctx())]);
  assert.ok(Number(process.hrtime.bigint() - t0) < 60e9);
  assert.deepEqual([a.kept.chats, b.kept.chats], [20, 20]);
  mine.forEach((id) => assert.deepEqual(there(w, id), both));
  ended.forEach((id) => assert.deepEqual(there(w, id), [false, false]));
});

test('the sessions of the daemon\'s own list, and what a running claude says it has open', (t) => {
  const w = setup(t, 'keptlive');
  const [a, b] = [crypto.randomUUID(), crypto.randomUUID()];
  const [stateDir, procDir, claudeDir] = ['state', 'proc', 'claude'].map((d) => { const p = path.join(w.root, d); fs.mkdirSync(p); return p; });
  put(path.join(procDir, '41', 'cmdline'), 'claude\0--name\0x\0'); put(path.join(procDir, '42', 'cmdline'), 'sleep\0' + '9\0');
  put(path.join(claudeDir, 'sessions', '41.json'), { pid: 41, sessionId: b });
  put(path.join(claudeDir, 'sessions', '42.json'), { pid: 42, sessionId: crypto.randomUUID() });
  const f = put(store(w, 'active-sessions.json'), { version: 1, sessions: { one: { name: 'one', claudeSessionId: a, cwd: '/srv/one' }, new: { name: 'new' }, odd: null } });
  const ask = () => cleanup.gatherLive({ stateDir, procDir, dataDir: w.dataDir, claudeDir });
  assert.deepEqual([ask().sessionIds.sort(), ask().cwds, ask().unread], [[a, b].sort(), ['/srv/one'], undefined]);
  put(f, '{"version":1,"sess');
  assert.match(ask().unread, /^the list of sessions cannot be read \(.*active-sessions\.json: it is damaged\)\. Start a session in the app/);
  assert.deepEqual(ask().sessionIds, [b]);
  fs.unlinkSync(f);
  assert.deepEqual([ask().sessionIds, ask().unread], [[b], undefined]);
});

test('the numbers of a day later: what the cleanup keeps is not counted as old either', async (t) => {
  const w = setup(t, 'keptday');
  chat(w, talk(w, undefined, 100)); talk(w, undefined, 100);
  const r = await cleanup.scan(w.ctx({ now: () => w.now + DAY }));
  assert.deepEqual(r.transcripts.byAge.map((b) => b.count), [1, 1, 1, 1, 1]);
});
