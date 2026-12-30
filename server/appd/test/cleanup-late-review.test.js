'use strict';
// The last review of the storage cleanup (each test says what should be): damaged records of odd shapes and sizes, folders that are
// links, one conversation under two roads, a thread that dies while it unpacks, and what a thousand of them leave.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { spawnSync, spawn } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree, DAY } = require('./cleanup-world');

const setup = (t, tag) => { const w = world(tag); t.after(() => w.cleanup()); return w; };
const store = (w, ...p) => path.join(w.dataDir, ...p);
const put = (f, o) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, typeof o === 'string' || Buffer.isBuffer(o) ? o : JSON.stringify(o)); return f; };
const folder = (w, slug = '-srv-work') => path.join(w.home, '.claude', 'projects', slug);
const file = (w, id, slug) => path.join(folder(w, slug), `${id}.jsonl`);
const lines = (n) => Array.from({ length: n }, (_, i) => `{"type":"assistant","n":${i + 1}}\n`).join('');
const talk = (w, { days = 40, n = 10, id = crypto.randomUUID(), slug } = {}) => { mkfile(file(w, id, slug), lines(n)); ageTree(file(w, id, slug), days); return id; };
const DEL = (w, more) => cleanup.transcripts(30, 'delete', w.ctx(more));

test('a damaged record of 40 MB: it is quick, says what to do, and nothing goes', async (t) => {
  const w = setup(t, 'lrbig');
  const id = talk(w); const cid = crypto.randomUUID();
  const f = put(store(w, 'chats', cid, 'meta.json'), Buffer.concat([Buffer.from(`{"id":"${cid}","claudeSessionId":"${id}","x":"`), Buffer.alloc(40 * 1024 * 1024, 'a1b2-')]));
  const at = Date.now();
  const r = await DEL(w);
  assert.deepEqual([r.ok, r.count, fs.existsSync(file(w, id))], [false, 0, true]);
  assert.ok(r.refused.includes(f), r.refused);
  assert.ok(Date.now() - at < 5000, `${Date.now() - at} ms`);
  // Just under the limit, with uuids all over it.
  const many = Array.from({ length: 400_000 }, () => crypto.randomUUID()).join(' ');
  put(f, `{"id":"${cid}","claudeSessionId":"${id}","text":"${many}`);
  const by = Date.now();
  const q = await DEL(w);
  assert.deepEqual([q.kept.chats, fs.existsSync(file(w, id))], [1, true]);
  t.diagnostic(`${fs.statSync(f).size} bytes of it: ${Date.now() - by} ms; the answer has ${JSON.stringify(q).length} bytes`);
  assert.ok(JSON.stringify(q).length < 100_000, `the answer has ${JSON.stringify(q).length} bytes`);
});

test('a damaged record that names two: the one behind claudeSessionId twice, the later one is the chat\'s; and one that is quoted in a message is none', async (t) => {
  const w = setup(t, 'lrtwo');
  const [mine, quoted] = [talk(w), talk(w)]; const cid = crypto.randomUUID();
  // The words of a message that quotes such a record: every quote in it is escaped. The chat's own is not in the part that is left.
  put(store(w, 'chats', cid, 'meta.json'), `{"id":"${cid}","pending":[{"text":${JSON.stringify(`see {"claudeSessionId": "${quoted}"}`)}}],"claudeSess`);
  const r = await DEL(w);
  assert.deepEqual([r.count, fs.existsSync(file(w, mine))], [0, true], JSON.stringify(r));
});

test('an archived session whose folder is a link to where the copy is: compared all the same; the copy a link to the original: it is none', async (t) => {
  const w = setup(t, 'lrlink');
  const [a, b, c] = [talk(w), talk(w), talk(w)];
  const rec = (id) => ({ id, transcriptTruncated: false, endedAt: Math.floor((w.now - 40 * DAY) / 1000) });
  const away = path.join(w.root, 'away', a); put(path.join(away, 'record.json'), rec(a)); fs.copyFileSync(file(w, a), path.join(away, 'transcript.jsonl'));
  fs.mkdirSync(store(w, 'archive'), { recursive: true }); fs.symlinkSync(away, store(w, 'archive', a));
  put(store(w, 'archive', b, 'record.json'), rec(b)); fs.symlinkSync(file(w, b), store(w, 'archive', b, 'transcript.jsonl'));
  put(store(w, 'archive', c, 'record.json'), rec(c)); fs.linkSync(file(w, c), store(w, 'archive', c, 'transcript.jsonl'));
  const r = await DEL(w);
  assert.deepEqual([r.kept.archives, fs.existsSync(file(w, b))], [1, true], JSON.stringify(r));
  assert.equal(fs.readFileSync(path.join(away, 'transcript.jsonl'), 'utf8'), lines(10));
  assert.equal(fs.readFileSync(store(w, 'archive', c, 'transcript.jsonl'), 'utf8'), lines(10));
});

test('one conversation in two project folders, the archive has the longer one: the other one stays unless it is a part of that', async (t) => {
  const w = setup(t, 'lrroads');
  const id = talk(w, { n: 12 }); talk(w, { id, n: 10, slug: '-srv-other' });
  const own = talk(w, { n: 12 }); talk(w, { id: own, n: 10, slug: '-srv-other' });
  fs.writeFileSync(file(w, own, '-srv-other'), lines(10).replace('"n":2}', '"n":7}')); ageTree(file(w, own, '-srv-other'), 40);
  for (const x of [id, own]) { put(store(w, 'archive', x, 'record.json'), { id: x, transcriptTruncated: false, endedAt: Math.floor((w.now - 40 * DAY) / 1000) }); fs.copyFileSync(file(w, x), store(w, 'archive', x, 'transcript.jsonl')); }
  await DEL(w);
  assert.deepEqual([[id], [id, '-srv-other'], [own], [own, '-srv-other']].map((x) => fs.existsSync(file(w, ...x))), [false, false, false, true]);
});

test('unpacking in a program that is ended in the middle: the packed one is whole, and the next one clears away the half', async (t) => {
  const w = setup(t, 'lrcut');
  const id = talk(w, { n: 1_500_000 });
  const whole = fs.readFileSync(file(w, id));
  assert.equal((await cleanup.transcripts(30, 'compress', w.ctx())).count, 1);
  const gz = `${file(w, id)}.gz`; const packed = fs.readFileSync(gz);
  const ctx = { home: w.home, dataDir: w.dataDir, env: {} };
  for (let i = 0; i < 6; i++) {
    const child = spawn(process.execPath, ['-e', `require(${JSON.stringify(path.join(__dirname, '..', 'lib', 'cleanup.js'))}).restoreAside(process.argv[1], JSON.parse(process.argv[2])).then((r) => console.log(JSON.stringify(r)))`, gz, JSON.stringify(ctx)], { stdio: ['ignore', 'pipe', 'inherit'] });
    const gone = new Promise((ok) => child.once('close', ok));
    const by = Date.now() + 20_000;
    while (!fs.readdirSync(folder(w)).some((n) => n.includes('.tmp-')) && child.exitCode === null && Date.now() < by) await new Promise((ok) => setTimeout(ok, 2));
    child.kill('SIGKILL'); await gone;
    if (!fs.existsSync(gz)) break;
    assert.ok(fs.readFileSync(gz).equals(packed));
  }
  const all = await Promise.all([1, 2, 3].map(() => cleanup.restoreAside(gz, ctx)));
  assert.ok(all.every((r) => r.ok) || fs.existsSync(file(w, id)), JSON.stringify(all));
  assert.ok(fs.readFileSync(file(w, id)).equals(whole));
  assert.deepEqual(fs.readdirSync(folder(w)).filter((n) => n.includes('.tmp-')), []);
});

test('unpacked by two roads to one file, a link and the folder itself: once, and whole', async (t) => {
  const w = setup(t, 'lrtworoads');
  const id = talk(w, { n: 200_000 }); const whole = fs.readFileSync(file(w, id));
  await cleanup.transcripts(30, 'compress', w.ctx());
  fs.symlinkSync(folder(w), folder(w, '-srv-link'));
  const ctx = { home: w.home, dataDir: w.dataDir, env: {} };
  const all = await Promise.all([`${file(w, id)}.gz`, `${file(w, id, '-srv-link')}.gz`].map((f) => cleanup.restoreAside(f, ctx)));
  assert.ok(all[0].ok, JSON.stringify(all));
  assert.ok(fs.readFileSync(file(w, id)).equals(whole));
});

test('three hundred unpackings: no thread, no file handle and no half file stays', async (t) => {
  const w = setup(t, 'lrmany');
  const ids = Array.from({ length: 300 }, () => talk(w, { n: 50 }));
  await cleanup.transcripts(30, 'compress', w.ctx());
  const ctx = { home: w.home, dataDir: w.dataDir, env: {} };
  const fds = () => fs.readdirSync('/proc/self/fd').length; const threads = () => fs.readdirSync('/proc/self/task').length;
  const was = [fds(), threads()];
  for (let i = 0; i < ids.length; i += 20) await Promise.all(ids.slice(i, i + 20).map((id) => cleanup.restoreAside(`${file(w, id)}.gz`, ctx)));
  await new Promise((ok) => setTimeout(ok, 500));
  const now = [fds(), threads()];
  assert.ok(now[0] <= was[0] + 2 && now[1] <= was[1] + 1, `${was} -> ${now}`);
  assert.deepEqual([fs.readdirSync(folder(w)).filter((n) => !n.endsWith('.jsonl')), ids.every((id) => fs.existsSync(file(w, id)))], [[], true]);
});
