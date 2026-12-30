'use strict';
// The cleanup without one of its facts (the data folder, the list of live sessions, a chat's record), and an original
// against the copy that its archive has: nothing goes on a guess, and the answer says what to do.
const { test } = require('node:test');
const assert = require('node:assert');
const { spawn, spawnSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree, DAY } = require('./cleanup-world');

const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const setup = (t, tag) => { const w = world(tag); t.after(() => w.cleanup()); return w; };
const store = (w, ...p) => path.join(w.dataDir, ...p);
const put = (f, o) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.writeFileSync(f, typeof o === 'string' || Buffer.isBuffer(o) ? o : JSON.stringify(o)); return f; };
const folder = (w) => path.join(w.home, '.claude', 'projects', '-srv-work');
const file = (w, id) => path.join(folder(w), `${id}.jsonl`);
const lines = (n) => Array.from({ length: n }, (_, i) => `{"type":"assistant","n":${i + 1}}\n`).join('');
function talk(w, { days = 40, n = 10, id = crypto.randomUUID() } = {}) {
  mkfile(file(w, id), lines(n)); mkfile(path.join(folder(w), id, 'subagents', 'agent-1.jsonl'), '{"type":"user"}\n');
  ageTree(file(w, id), days); ageTree(path.join(folder(w), id), days);
  return id;
}
const chat = (w, claudeSessionId, more = {}) => { const id = crypto.randomUUID(); return put(store(w, 'chats', id, 'meta.json'), { id, claudeSessionId, ...more }); };
const archive = (w, id, copy, more = {}) => {
  put(store(w, 'archive', id, 'record.json'), { id, transcriptTruncated: false, endedAt: Math.floor((w.now - 40 * DAY) / 1000), ...more });
  put(store(w, 'archive', id, 'transcript.jsonl'), copy);
};
/** The command, in this world; [env] over it. */
function command(w, args, env = {}) {
  for (const d of ['state', 'proc', 'bin']) fs.mkdirSync(path.join(w.root, d), { recursive: true });
  const r = spawnSync(process.execPath, [CLI, ...args], { encoding: 'utf8', timeout: 60_000, env: {
    PATH: path.join(w.root, 'bin'), HOME: w.home, TMPDIR: w.tmp, HUGINN_CLEANUP_NO_UNIT: '1', HUGINN_CLEANUP_HOME: w.home, HUGINN_APPD_DATA: w.dataDir,
    HUGINN_APPD_STATE_DIR: path.join(w.root, 'state'), HUGINN_CLEANUP_PROC_DIR: path.join(w.root, 'proc'), HUGINN_CLEANUP_TMP_DIRS: w.tmp,
    HUGINN_CLEANUP_LOG_DIR: w.log, HUGINN_CLEANUP_COREDUMP_DIR: w.coredump, ...env } });
  return { code: r.status, out: r.stdout, err: r.stderr };
}
const DELETE = ['transcripts', '--older-than', '30', '--delete'];

test('without the data folder nothing goes, by day and by night; the scan still says sizes and does not make the folder', (t) => {
  const w = setup(t, 'cfdata');
  const id = talk(w); chat(w, id);
  const pad = mkfile(path.join(w.tmp, `claude-${process.getuid()}`, '-srv-work', id, 'a.txt'), 'x');
  ageTree(path.join(w.tmp, `claude-${process.getuid()}`), 30); fs.chmodSync(path.join(w.tmp, `claude-${process.getuid()}`), 0o700);
  fs.renameSync(w.dataDir, `${w.dataDir}.away`);
  const said = /huginn-appd's data folder is not there \(.*: ENOENT\).*HUGINN_APPD_DATA=<folder> huginn-cleanup/s;
  for (const args of [DELETE, [...DELETE.slice(0, 3), '--compress']]) {
    const r = command(w, args);
    assert.equal(r.code, 1); assert.match(r.err, said); assert.match(r.err, /nothing was (deleted|changed)/);
  }
  const s = command(w, ['scan', '--json']);
  assert.equal(s.code, 0, s.err);
  assert.ok(JSON.parse(s.out).disk.totalBytes > 0);
  assert.match(JSON.parse(s.out).errors.join('\n'), said);
  const n = command(w, ['run', '--json']);
  assert.equal(n.code, 0, n.err);
  assert.deepEqual([JSON.parse(n.out).auto.freedBytes, fs.existsSync(pad), fs.existsSync(file(w, id)), fs.existsSync(w.dataDir)], [0, true, true, false]);
  assert.match(JSON.parse(n.out).errors.join('\n'), /Nothing was cleaned: huginn-appd's data folder is not there/);
  fs.renameSync(`${w.dataDir}.away`, w.dataDir);
  assert.match(command(w, DELETE).out, /still in your lists: 1 of chats/);
});

test('the daemon\'s list of live sessions: not there, broken, or of another job, and nothing goes, whatever it is', (t) => {
  const w = setup(t, 'cflive');
  const id = talk(w);
  put(store(w, 'cleanup', 'settings.json'), { bigFileBytes: 64 * 1024 });
  const big = mkfile(path.join(w.home, 'old.iso'), 100 * 1024, 40);
  assert.equal(command(w, ['scan']).code, 0);
  const item = cleanup.readReport(w.ctx()).items.find((i) => i.kind === 'big_file').id;
  fs.mkdirSync(store(w, 'chats'));
  const live = store(w, 'cleanup', 'live.json');
  const env = { HUGINN_CLEANUP_LIVE_FILE: live, HUGINN_CLEANUP_LIVE_JOB: 'now' };
  const lists = { missing: null, broken: '{"daemon":tr', 'of the job before': { daemon: true, job: 'before', sessionIds: [], cwds: [], transcripts: [] }, 'without a word whose': { daemon: true } };
  for (const [what, body] of Object.entries(lists)) {
    fs.rmSync(live, { force: true }); if (body) put(live, body);
    const r = command(w, DELETE, env); const d = command(w, ['delete', item], env);
    assert.match(r.err, /list of the sessions that run is not there .*nothing was deleted\. Try again/, what);
    assert.match(d.out, /not deleted - refused: .*list of the sessions that run is not there/, what);
    assert.deepEqual([r.code, d.code, fs.existsSync(file(w, id)), fs.existsSync(big)], [1, 1, true, true], what);
  }
  put(live, { daemon: true, job: 'now', sessionIds: [], cwds: [], transcripts: [] });
  assert.deepEqual([command(w, DELETE, env).code, command(w, ['delete', item], env).code], [0, 0]);
  assert.deepEqual([fs.existsSync(file(w, id)), fs.existsSync(big)], [false, false]);
});

test('a server with the daemon: its unit says where the data is, and where that cannot be told or has no chats nothing goes', (t) => {
  const w = setup(t, 'cfunit');
  const id = talk(w);
  const env = { HUGINN_CLEANUP_NO_UNIT: '', HUGINN_APPD_DATA: '' };
  const unit = (body) => fs.writeFileSync(path.join(w.root, 'bin', 'systemctl'), `#!/bin/sh\n${body}\n`, { mode: 0o755 });
  fs.mkdirSync(path.join(w.root, 'bin'));
  const says = (...l) => unit(l.map((x) => `echo '${x}'`).join('\n'));
  const at = `Environment=HOME=${w.home} HUGINN_APPD_DATA=${w.dataDir}`;
  const refused = (why) => { const r = command(w, DELETE, env); assert.deepEqual([r.code, fs.existsSync(file(w, id))], [1, true], r.out); assert.match(r.err, why); };
  says('LoadState=loaded', at); refused(/the list of chats cannot be read \(.*chats: ENOENT\)/);
  const inFile = (pid) => says('LoadState=loaded', `MainPID=${pid}`, `Environment=HOME=${w.home}`, 'EnvironmentFiles=/etc/default/huginn-appd (ignore_errors=no)');
  const daemon = spawn('sleep', ['60'], { env: { PATH: process.env.PATH, HUGINN_APPD_DATA: w.dataDir }, stdio: 'ignore' });
  t.after(() => daemon.kill());
  inFile(daemon.pid); refused(/the list of chats cannot be read \(.*chats: ENOENT\)/);   // it has the folder from the daemon that runs
  inFile(0);
  refused(/does not run, and has settings in a file of its own \(\/etc\/default\/huginn-appd\), so its data folder is not known.*HUGINN_APPD_DATA=<folder>/);
  unit('echo Connection timed out >&2; exit 1'); refused(/systemd did not say how huginn-appd is set up/);
  fs.mkdirSync(store(w, 'chats'));
  says('LoadState=loaded', at);
  assert.deepEqual([command(w, DELETE, env).code, fs.existsSync(file(w, id))], [0, false]);
});

test('a damaged chat record that still names its conversation: that one is kept and said, the rest goes', async (t) => {
  const w = setup(t, 'cfname');
  const [ended, mine, other] = [talk(w), talk(w), talk(w)];
  const id = crypto.randomUUID();
  const f = put(store(w, 'chats', id, 'meta.json'), `{\n  "id": "${id}",\n  "claudeSessionId": "${mine.toUpperCase()}",\n  "turns": 3,\n  "mo`);
  const note = new RegExp(`^A chat's record is damaged \\(${f}\\)\\. The conversation it names was kept: ${mine}$`);
  const s = await cleanup.scan(w.ctx());
  assert.deepEqual([s.transcripts.count, s.transcripts.kept.chats, s.transcripts.keptBytes.chats > 0], [2, 1, true]);
  assert.match(s.errors.join('\n'), note);
  const r = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.deepEqual([r.ok, r.count, r.kept.chats, r.errors.length], [true, 2, 1, 1]);
  assert.match(r.errors[0], note);
  assert.deepEqual([ended, mine, other].map((x) => fs.existsSync(file(w, x))), [false, true, false]);
  assert.ok(fs.existsSync(f), 'the damaged record is nobody\'s to delete here');

  // Broken off before that: another id in it is not the conversation's, so it may be any.
  const again = talk(w);
  for (const text of [`{"id":"${id}","roundId":"${crypto.randomUUID()}","tit`, `{"id":"${id}","claudeSessionId":"${mine.slice(0, 30)}`, '\0'.repeat(500)]) {
    put(f, text);
    const n = await cleanup.transcripts(30, 'delete', w.ctx());
    assert.match(n.refused, /nothing was deleted\. In the app's list of chats it is called "Damaged chat": delete it there/, text);
  }
  assert.ok(fs.existsSync(file(w, again)));
});

test('an archived session: only what its copy holds byte for byte goes, packed or not, and the rest is counted as kept', async (t) => {
  const w = setup(t, 'cfheld');
  const [same, more, one, packed, packedMore, damaged] = Array.from({ length: 6 }, () => talk(w));
  archive(w, same, lines(10)); archive(w, more, lines(12));
  archive(w, one, lines(10).replace('"n":3}', '"n":4}'));   // as long as the original
  archive(w, packed, lines(10)); archive(w, packedMore, lines(9)); archive(w, damaged, lines(10));
  for (const id of [packed, packedMore, damaged]) {
    const gz = zlib.gzipSync(lines(10));
    fs.writeFileSync(`${file(w, id)}.gz`, id === damaged ? gz.subarray(0, gz.length - 9) : gz); fs.unlinkSync(file(w, id));
    ageTree(`${file(w, id)}.gz`, 40);
  }
  const there = (id) => fs.existsSync(file(w, id)) || fs.existsSync(`${file(w, id)}.gz`);
  const r = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.deepEqual([r.ok, r.count, r.kept.archives, r.errors], [true, 3, 3, []]);
  assert.ok(r.keptBytes.archives > 0);
  assert.deepEqual([same, more, one, packed, packedMore, damaged].map(there), [false, false, true, false, true, true]);
});

test('it is written again while the archive\'s copy is compared: it stays', async (t) => {
  const w = setup(t, 'cfwhile');
  const id = talk(w); archive(w, id, lines(10));
  let looks = 0;
  const r = await cleanup.transcripts(30, 'delete', w.ctx({ getLive: () => { if (++looks === 4) fs.appendFileSync(file(w, id), 'said now\n'); return w.live; } }));
  assert.ok(looks >= 4, `${looks} looks`);
  assert.equal(r.count, 0);
  assert.match(fs.readFileSync(file(w, id), 'utf8'), /said now/);
});

test('unpacking aside: once for all who ask, what a kill left goes first, and without room the packed one stays', async (t) => {
  const w = setup(t, 'cfaside');
  const ctx = { home: w.home, dataDir: w.dataDir, env: {} };
  const id = talk(w, { n: 50_000 });
  const whole = fs.readFileSync(file(w, id));
  assert.equal((await cleanup.transcripts(30, 'compress', w.ctx())).count, 1);
  const gone = spawnSync('true').pid;
  const left = [`${file(w, id)}.tmp-${gone}-0123abcd`, `${file(w, id)}.tmp-1-0123abcd`];   // of a daemon that is gone, and of one that runs
  left.forEach((f) => fs.writeFileSync(f, 'half'));

  const f = Object.create(w.fs, { statfsSync: { value: () => ({ bavail: 100, bsize: 4096 }) } });
  const full = await cleanup.restore(`${file(w, id)}.gz`, w.ctx({ fs: f }));
  assert.deepEqual([full.ok, full.full], [false, true]);
  assert.match(full.error, /^there is not enough room to unpack it: it needs [\d.]+ MB, and 400 KB are free$/);
  assert.ok(fs.existsSync(`${file(w, id)}.gz`) && !fs.existsSync(file(w, id)));

  const all = await Promise.all(Array.from({ length: 6 }, () => cleanup.restoreAside(`${file(w, id)}.gz`, ctx)));
  assert.deepEqual(all, Array(6).fill({ ok: true, path: file(w, id) }));
  assert.ok(fs.readFileSync(file(w, id)).equals(whole));
  assert.deepEqual([fs.existsSync(`${file(w, id)}.gz`), ...left.map((x) => fs.existsSync(x))], [false, false, true]);
  assert.equal((await cleanup.restoreAside(`${file(w, id)}.gz`, ctx)).ok, false, 'and once more: there is none');

  // A damaged one, until it is another file.
  const gz = zlib.gzipSync(whole); const bad = `${file(w, talk(w))}.gz`;
  fs.unlinkSync(bad.slice(0, -3)); fs.writeFileSync(bad, gz.subarray(0, 5000));
  assert.deepEqual([await cleanup.restoreAside(bad, ctx), await cleanup.restoreAside(bad, ctx)].map((r) => [r.ok, r.damaged, !!r.known]), [[false, true, false], [false, true, true]]);
  fs.writeFileSync(bad, gz);
  assert.equal((await cleanup.restoreAside(bad, ctx)).ok, true);
});
