'use strict';
// What the cleanup still deletes, packs or says wrongly although somebody needs it. Every test here says what should be,
// so it is red until it is mended. The way through the daemon is in routes-clean-review.test.js.
const { test } = require('node:test');
const assert = require('node:assert');
const { spawnSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree, DAY } = require('./cleanup-world');

const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const setup = (t, tag) => { const w = world(tag); t.after(() => w.cleanup()); return w; };
const store = (w, ...p) => path.join(w.dataDir, ...p);
const put = (f, o) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, typeof o === 'string' ? o : JSON.stringify(o)); return f; };
const folder = (w) => path.join(w.home, '.claude', 'projects', '-srv-work');
const file = (w, id) => path.join(folder(w), `${id}.jsonl`);
const line = (n) => `{"type":"assistant","n":${n},"text":"word ${n}"}\n`;
const lines = (n) => Array.from({ length: n }, (_, i) => line(i + 1)).join('');

/** A conversation of [n] lines, [days] old, with a helper's beside it. → its id */
function talk(w, { days = 40, n = 10, id = crypto.randomUUID() } = {}) {
  mkfile(file(w, id), lines(n));
  mkfile(path.join(folder(w), id, 'subagents', 'agent-1.jsonl'), '{"type":"user","text":"the helper"}\n');
  ageTree(file(w, id), days); ageTree(path.join(folder(w), id), days);
  return id;
}
const chat = (w, claudeSessionId, more = {}) => { const id = crypto.randomUUID(); put(store(w, 'chats', id, 'meta.json'), { id, claudeSessionId, turns: 3, ...more }); return id; };
/** An archived session of conversation [id], ended [days] ago, as the daemon writes it; [copy] is what lies in its folder. */
function archive(w, id, { days = 40, copy, more = {} }) {
  const whole = fs.readFileSync(file(w, id));
  put(store(w, 'archive', id, 'record.json'), {
    id, claudeSessionId: id, transcriptPath: file(w, id), transcriptBytes: whole.length, transcriptTruncated: false,
    archivedAt: Math.floor((w.now - days * DAY) / 1000), endedAt: Math.floor((w.now - days * DAY) / 1000), revivedAt: null, ...more,
  });
  put(store(w, 'archive', id, 'transcript.jsonl'), copy);
}

// ---------------------------------------------------------------- the archive's copy

test('an archived session whose copy was cut in the middle: the original is the only whole one, and stays', async (t) => {
  const w = setup(t, 'crcut');
  const id = talk(w);
  archive(w, id, { copy: lines(5) });   // the record says how many bytes it has to have; the file has half of them
  const r = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.ok(fs.existsSync(file(w, id)), `deleted, and the copy has 5 of its 10 lines: ${JSON.stringify(r)}`);
});

test('an archived session whose copy is not what the record says at all: the original stays', async (t) => {
  const w = setup(t, 'crjunk');
  const id = talk(w);
  archive(w, id, { copy: '\0' });
  await cleanup.transcripts(30, 'delete', w.ctx());
  assert.ok(fs.existsSync(file(w, id)), 'deleted, and the copy is one zero byte');
});

test('what was said after the copy was taken and before the session was over is in the original only', async (t) => {
  const w = setup(t, 'crlast');
  const id = talk(w);
  archive(w, id, { copy: lines(10) });
  const end = new Date(w.now - 40 * DAY);   // the second in which it ended
  fs.appendFileSync(file(w, id), line(11)); fs.utimesSync(file(w, id), end, end);
  await cleanup.transcripts(30, 'delete', w.ctx());
  assert.ok(fs.existsSync(file(w, id)), 'deleted, and its last line is nowhere else');
});

test('an archived session whose copy is whole: its helpers\' conversations go with the original', async (t) => {
  const w = setup(t, 'crhelp');
  const id = talk(w);
  archive(w, id, { copy: lines(10) });
  await cleanup.transcripts(30, 'delete', w.ctx());
  // Decided so: the archive has the conversation itself, and docs/reference/api.md says that it has no more.
  assert.deepEqual([fs.existsSync(file(w, id)), fs.existsSync(path.join(folder(w), id))], [false, false]);
});

// ---------------------------------------------------------------- where the lists are

test('the command cannot find the daemon\'s data folder: it does not know the chats, so it deletes nothing', (t) => {
  const w = setup(t, 'crdata');
  const id = talk(w); chat(w, id);
  const env = {
    PATH: process.env.PATH, HOME: w.home, TMPDIR: w.tmp, HUGINN_CLEANUP_NO_UNIT: '1', HUGINN_CLEANUP_HOME: w.home,
    HUGINN_APPD_DATA: path.join(w.root, 'not', 'there'),   // moved, not mounted, or the unit could not be asked
    HUGINN_APPD_STATE_DIR: path.join(w.root, 'state'), HUGINN_CLEANUP_PROC_DIR: path.join(w.root, 'proc'),
    HUGINN_CLEANUP_TMP_DIRS: w.tmp, HUGINN_CLEANUP_LOG_DIR: w.log, HUGINN_CLEANUP_COREDUMP_DIR: w.coredump,
  };
  const r = spawnSync(process.execPath, [CLI, 'transcripts', '--older-than', '30', '--delete'], { env, encoding: 'utf8', timeout: 60_000 });
  assert.ok(fs.existsSync(file(w, id)), `a chat's conversation is deleted: ${r.stdout}${r.stderr}`);
});

// ---------------------------------------------------------------- in the middle of the job

test('deleting: a conversation that somebody went on with while the job was running is not an old one any more', async (t) => {
  const w = setup(t, 'crgoeson');
  const ids = Array.from({ length: 4 }, () => talk(w));
  const order = fs.readdirSync(folder(w)).filter((n) => n.endsWith('.jsonl')).map((n) => n.slice(0, 36));
  assert.equal(order.length, ids.length);
  const last = order[3];
  let at = w.now; let said = false;
  const ctx = w.ctx({
    now: () => { at += 1000; return at; },   // each look costs a second, as on a slow disk
    getLive: () => {
      if (!said && !fs.existsSync(file(w, order[0]))) {   // the first is gone: now somebody resumes the last one, and ends it
        said = true; fs.appendFileSync(file(w, last), line(11)); fs.utimesSync(file(w, last), new Date(at), new Date(at));
      }
      return w.live;
    },
  });
  const r = await cleanup.transcripts(30, 'delete', ctx);
  assert.ok(said);
  assert.ok(fs.existsSync(file(w, last)), `said a moment ago, and deleted as older than 30 days: ${JSON.stringify(r)}`);
});

test('compressing: a session that starts on the conversation while it is being packed keeps its file', async (t) => {
  const w = setup(t, 'crpack');
  const id = talk(w);
  const live = { sessionIds: [], cwds: [], transcripts: [] };
  const g = Object.create(w.fs);
  g.linkSync = (a, b) => { live.sessionIds = [id]; return w.fs.linkSync(a, b); };   // the packed file is written; meanwhile the session came
  const r = await cleanup.transcripts(30, 'compress', w.ctx({ fs: g, getLive: () => live }));
  assert.deepEqual(live.sessionIds, [id]);
  assert.ok(fs.existsSync(file(w, id)), `taken away under a live session: ${JSON.stringify(r)}`);
});

test('deleting: an archived session that is brought back a second after the last look keeps its file', async (t) => {
  const w = setup(t, 'crsecond');
  const ids = Array.from({ length: 2 }, () => talk(w));
  const order = fs.readdirSync(folder(w)).filter((n) => n.endsWith('.jsonl')).map((n) => n.slice(0, 36));
  archive(w, order[1], { copy: lines(10) });
  const live = { sessionIds: [], cwds: [], transcripts: [] };
  let at = w.now;
  const ctx = w.ctx({
    now: () => { at += 200; if (!fs.existsSync(file(w, order[0]))) live.sessionIds = [order[1]]; return at; },   // the first is gone: revived now
    getLive: () => live,
  });
  await cleanup.transcripts(30, 'delete', ctx);
  assert.equal(ids.length, 2);
  assert.ok(fs.existsSync(file(w, order[1])), 'claude --resume was started on it, and finds nothing');
});

test('the clock is set back while the job runs: it still looks again who needs what', async (t) => {
  const w = setup(t, 'crclock');
  Array.from({ length: 4 }, () => talk(w));
  const order = fs.readdirSync(folder(w)).filter((n) => n.endsWith('.jsonl')).map((n) => n.slice(0, 36));
  const live = { sessionIds: [], cwds: [], transcripts: [] };
  let at = w.now; let looks = 0;
  const ctx = w.ctx({
    now: () => {
      at += 1000;
      if (!live.sessionIds.length && !fs.existsSync(file(w, order[0]))) { live.sessionIds = [order[3]]; at -= 3600_000; }
      return at;
    },
    getLive: () => { looks++; return live; },
  });
  await cleanup.transcripts(30, 'delete', ctx);
  assert.ok(fs.existsSync(file(w, order[3])), `deleted under a live session: ${looks} looks, none after the clock went back an hour`);
});

// ---------------------------------------------------------------- packed ones

test('a packed conversation opens again with its helpers\'', async (t) => {
  const w = setup(t, 'crunpack');
  const id = talk(w);
  assert.equal((await cleanup.transcripts(30, 'compress', w.ctx())).count, 1);
  chat(w, id);
  assert.equal((await cleanup.restore(`${file(w, id)}.gz`, w.ctx())).ok, true);   // what ensureTranscriptFile does
  assert.deepEqual(fs.readdirSync(path.join(folder(w), id, 'subagents')), ['agent-1.jsonl'], 'nobody unpacks the helpers\'');
});

// ---------------------------------------------------------------- the numbers

test('what the page says can be freed is what is freed: a folder on the keep list', async (t) => {
  const w = setup(t, 'crkeep');
  talk(w); talk(w);
  put(store(w, 'cleanup', 'keep'), `${folder(w)}\n`);
  const said = (await cleanup.scan(w.ctx())).transcripts.byAge.find((b) => b.olderThanDays === 30);
  const did = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.deepEqual([said.count, said.bytes], [did.count, did.freedBytes], JSON.stringify(did.errors));
});

test('an item of a report from before, all of it of chats: it says that it kept them, not that it is done', async (t) => {
  const w = setup(t, 'critem');
  const id = talk(w);
  cleanup.writeReport(await cleanup.scan(w.ctx()), w.ctx());   // as the server before this one wrote it: a chat's counted as ended
  chat(w, id);
  const item = cleanup.readReport(w.ctx()).items.find((i) => i.kind === 'transcripts');
  const { results } = await cleanup.deleteItems([item.id], w.ctx());
  assert.ok(!results[0].ok || results[0].freedBytes > 0, JSON.stringify(results));
});

test('an ended session whose file has a time in the future is not a live one for ever', async (t) => {
  const w = setup(t, 'crfuture');
  const id = talk(w); ageTree(file(w, id), -700); ageTree(path.join(folder(w), id), -700);   // the clock was wrong when it was written
  const r = await cleanup.scan(w.ctx());
  assert.equal(r.transcripts.live, 0, 'the page says "1 live session is kept", for the next two years');
});

// ---------------------------------------------------------------- the other direction

test('the runs of a round that is deleted are in no list, and are not kept for ever', async (t) => {
  const w = setup(t, 'crround');
  const id = talk(w, { days: 400 });
  chat(w, id, { roundId: crypto.randomUUID(), sealed: true });   // and there is no rounds/<that>.json
  fs.mkdirSync(store(w, 'rounds'));
  const r = await cleanup.transcripts(90, 'delete', w.ctx());
  assert.deepEqual([r.count, r.kept.rounds], [1, 0], 'kept, and no list opens it');
});

test('one record cut by a power failure: the other conversations can still be deleted, or it says what to do', async (t) => {
  const w = setup(t, 'crblock');
  talk(w); put(store(w, 'chats', crypto.randomUUID(), 'meta.json'), '');
  const r = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.ok(r.count === 1 || /\b(delete|remove|move|restore|put|rename)\b.*\b(file|folder|it)\b/i.test(r.refused), r.refused);
});

// ---------------------------------------------------------------- the night

test('the nightly run: the scratch folder of a chat in the list is not one of an ended session', async (t) => {
  const w = setup(t, 'crnight');
  const id = talk(w, { days: 8 }); chat(w, id);
  const mine = path.join(w.tmp, `claude-${process.getuid()}`, '-srv-work', id, 'scratchpad', 'the-table.csv');
  mkfile(mine, 'a;b\n'); ageTree(path.join(w.tmp, `claude-${process.getuid()}`), 8);
  fs.chmodSync(path.join(w.tmp, `claude-${process.getuid()}`), 0o700);
  const auto = await cleanup.applySafeRules(null, w.ctx());
  assert.ok(fs.existsSync(mine), JSON.stringify(auto.actions));
});

test('Claude Code\'s folder is a link into the home: a chat\'s large conversation is not offered as a large file', async (t) => {
  const w = setup(t, 'crlink');
  const real = path.join(w.home, 'dotfiles', 'claude'); fs.mkdirSync(real, { recursive: true });
  fs.symlinkSync(real, path.join(w.home, '.claude'));
  const id = crypto.randomUUID(); chat(w, id);
  const f = path.join(real, 'projects', '-srv-work', `${id}.jsonl`);
  mkfile(f, 200 * 1024, 40);   // the test world calls 64 KB large; a server 1 GB
  const r = await cleanup.scan(w.ctx());
  cleanup.writeReport(r, w.ctx());
  const items = r.items.filter((i) => i.path === f);
  if (items.length) await cleanup.deleteItems(items.map((i) => i.id), w.ctx());
  assert.ok(fs.existsSync(f), 'deleted as a large file');
});

test('a damaged packed conversation of a chat costs its reading once, not at every look', async (t) => {
  const w = setup(t, 'crgz');
  const id = talk(w); chat(w, id);
  const gz = zlib.gzipSync(Buffer.from(lines(200_000)));
  fs.writeFileSync(`${file(w, id)}.gz`, gz.subarray(0, gz.length - 20)); fs.unlinkSync(file(w, id));
  let written = 0;
  const g = Object.create(w.fs);
  g.createWriteStream = (...a) => { const s = w.fs.createWriteStream(...a); s.on('finish', () => {}); const wr = s._write.bind(s); s._write = (c, e, cb) => { written += c.length; wr(c, e, cb); }; if (s._writev) { const wv = s._writev.bind(s); s._writev = (cs, cb) => { for (const x of cs) written += x.chunk.length; wv(cs, cb); }; } return s; };
  const first = await cleanup.restore(`${file(w, id)}.gz`, w.ctx({ fs: g }));
  assert.equal(first.ok, false);
  const once = written;
  assert.ok(once > 5e6, `${once} bytes written for nothing`);
  for (let i = 0; i < 3; i++) await cleanup.restore(`${file(w, id)}.gz`, w.ctx({ fs: g }));   // what each GET of the chat does
  assert.ok(written < 2 * once, `${written} bytes written by four looks at one chat`);
});
