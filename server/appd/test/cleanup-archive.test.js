'use strict';
// The cleanup lib's additions for appd (r1129 B2): archived sessions as an
// approval kind whose deletion goes through appd's OWN archive code, the
// transcripts age buckets, a Claude Code dir outside the home, and the CLI's
// --budget and live-facts file.
//
// SAFETY: the same guarded temp-dir world as cleanup.test.js; nothing reads or
// writes the real home, and the CLI is pointed into the world by its knobs.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { spawnSync } = require('node:child_process');
const cleanup = require('../lib/cleanup');
const { world, mkfile, ageTree, DAY } = require('./cleanup-world');

const A1 = '11111111-2222-4333-8444-555555555555';
const A2 = '66666666-7777-4888-9999-aaaaaaaaaaaa';
const LIVE = 'bbbbbbbb-cccc-4ddd-8eee-ffffffffffff';
const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');

function mkArchive(w, id, { title = 'Fix the build', tmuxName = 'dev', endedDaysAgo = 10, endedAt } = {}) {
  const d = path.join(w.dataDir, 'archive', id);
  fs.mkdirSync(d, { recursive: true });
  const ended = endedAt === undefined ? Math.floor((w.now - endedDaysAgo * DAY) / 1000) : endedAt;
  fs.writeFileSync(path.join(d, 'record.json'), JSON.stringify({ id, tmuxName, title, endedAt: ended, cwd: w.home }));
  mkfile(path.join(d, 'transcript.jsonl'), 50 * 1024, endedDaysAgo, w.now);
  return d;
}

test('archive is a kind, and each finished archive is one item titled with its name', async (t) => {
  const w = world('arch-scan'); t.after(w.cleanup);
  assert.ok(cleanup.KINDS.includes('archive'));
  const d1 = mkArchive(w, A1, { title: 'Fix the build', endedDaysAgo: 12 });
  mkArchive(w, A2, { title: '', tmuxName: 'notes', endedDaysAgo: 3 });
  mkArchive(w, LIVE, { title: 'Running again' });
  mkArchive(w, 'cccccccc-cccc-4ccc-8ccc-cccccccccccc', { title: 'Still ending', endedAt: null });
  fs.mkdirSync(path.join(w.dataDir, 'archive', 'not-a-uuid'), { recursive: true });
  w.live.sessionIds.push(LIVE);
  const r = await cleanup.scan(w.ctx());
  const arch = r.items.filter((i) => i.kind === 'archive');
  assert.deepEqual(arch.map((i) => i.title).sort(), ['Fix the build', 'notes'], JSON.stringify(arch));
  const one = arch.find((i) => i.title === 'Fix the build');
  assert.equal(one.path, d1);
  assert.equal(one.id, cleanup.itemId('archive', d1));
  assert.equal(one.ageDays, 12);
  assert.ok(one.bytes >= 50 * 1024);
  assert.equal(one.canCompress, false);
  assert.equal(r.reclaimableBytes, r.items.reduce((s, i) => s + i.bytes, 0));
});

test('an archive item is deleted ONLY through the archive hook, never by a raw delete', async (t) => {
  const w = world('arch-del'); t.after(w.cleanup);
  const d1 = mkArchive(w, A1);
  const r = await cleanup.scan(w.ctx());
  cleanup.writeReport(r, w.ctx());
  const it = r.items.find((i) => i.kind === 'archive');

  // No hook (the CLI): refused with a reason, nothing touched.
  const no = await cleanup.deleteItems([it.id], w.ctx());
  assert.equal(no.results[0].ok, false);
  assert.match(no.results[0].error, /archive/i);
  assert.ok(fs.existsSync(d1));

  // With the hook: the hook is called with the archive id and does the removal;
  // the lib itself unlinks nothing under the archive dir.
  const asked = [];
  const before = w.fsCalls.length;
  const res = await cleanup.deleteItems([it.id], w.ctx({
    removeArchive: (id) => { asked.push(id); fs.rmSync(path.join(w.dataDir, 'archive', id), { recursive: true }); return true; },
  }));
  assert.deepEqual(asked, [A1]);
  assert.equal(res.results[0].ok, true, JSON.stringify(res.results));
  assert.ok(res.results[0].freedBytes >= 50 * 1024);
  assert.ok(!fs.existsSync(d1));
  const raw = w.fsCalls.slice(before).filter((c) => /unlink|rm/.test(c.m) && c.p.startsWith(path.join(w.dataDir, 'archive')));
  assert.deepEqual(raw, [], 'the lib removed archive files itself');
  assert.ok(!res.report.items.find((i) => i.id === it.id));
});

test('a forged archive item pointing anywhere else is refused before the hook runs', async (t) => {
  const w = world('arch-forge'); t.after(w.cleanup);
  mkArchive(w, A1);
  const victim = mkfile(path.join(w.home, 'work', A1, 'keep.txt'), 1000, 30);
  const statePath = path.join(w.dataDir, 'active-sessions.json');
  mkfile(statePath, 100);
  const forged = (p) => ({ id: cleanup.itemId('archive', p), kind: 'archive', title: 'x', path: p, bytes: 1e9, ageDays: 30, detail: 'x', canCompress: false });
  const live = path.join(w.dataDir, 'archive', LIVE);
  mkArchive(w, LIVE);
  w.live.sessionIds.push(LIVE);
  const report = { ...(await cleanup.scan(w.ctx())), items: [forged(path.dirname(victim)), forged(statePath), forged(path.join(w.dataDir, 'archive')), forged(live)] };
  cleanup.writeReport(report, w.ctx());
  const asked = [];
  const res = await cleanup.deleteItems(report.items.map((i) => i.id), w.ctx({ removeArchive: (id) => { asked.push(id); return true; } }));
  assert.deepEqual(asked, []);
  for (const r of res.results) { assert.equal(r.ok, false); assert.ok(r.error); }
  assert.match(res.results[3].error, /running|live/);
  assert.ok(fs.existsSync(victim) && fs.existsSync(statePath) && fs.existsSync(live));
});

test('an archive on the keep list is neither listed nor deleted', async (t) => {
  const w = world('arch-keep'); t.after(w.cleanup);
  const d1 = mkArchive(w, A1);
  fs.mkdirSync(path.join(w.dataDir, 'cleanup'), { recursive: true });
  fs.writeFileSync(path.join(w.dataDir, 'cleanup', 'keep'), `${d1}\n`);
  const r = await cleanup.scan(w.ctx());
  assert.ok(!r.items.find((i) => i.kind === 'archive'));
});

test('transcripts.byAge has the 7, 14, 30, 60 and 90 day buckets', async (t) => {
  const w = world('byage'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-p');
  for (const [i, days] of [[1, 3], [2, 10], [3, 20], [4, 45], [5, 100]].map(([n, d]) => [n, d])) {
    mkfile(path.join(proj, `${String(i).repeat(8)}-aaaa-4aaa-8aaa-aaaaaaaaaaaa.jsonl`), 1000, days, w.now);
  }
  const r = await cleanup.scan(w.ctx());
  assert.deepEqual(r.transcripts.byAge.map((b) => [b.olderThanDays, b.count]), [[7, 4], [14, 3], [30, 2], [60, 1], [90, 1]]);
});

test('a Claude Code dir outside the home (HUGINN_APPD_CLAUDE_DIR) is where transcripts are restored', async (t) => {
  const w = world('claudedir'); t.after(w.cleanup);
  const claudeDir = path.join(w.root, 'claude');
  const f = path.join(claudeDir, 'projects', '-p', `${A1}.jsonl`);
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(`${f}.gz`, zlib.gzipSync('{"a":1}\n'));
  const r = await cleanup.restore(`${f}.gz`, w.ctx({ claudeDir }));
  assert.equal(r.ok, true, r.error);
  assert.equal(fs.readFileSync(f, 'utf8'), '{"a":1}\n');
  // ... and the dir does not widen what may be deleted outside its projects.
  assert.ok(cleanup.isProtected(path.join(claudeDir, '.credentials.json'), w.ctx({ claudeDir })));
  assert.ok(cleanup.isProtected(path.join(claudeDir, 'settings.json'), w.ctx({ claudeDir })));
  assert.ok(cleanup.isProtected(claudeDir, w.ctx({ claudeDir })));
});

function cli(w, args, env = {}) {
  const r = spawnSync(process.execPath, [CLI, ...args], {
    encoding: 'utf8', timeout: 120_000,
    env: {
      PATH: '/nonexistent', HUGINN_CLEANUP_HOME: w.home, HUGINN_CLEANUP_TMP_DIRS: `${w.tmp}:${w.vartmp}`,
      HUGINN_CLEANUP_LOG_DIR: w.log, HUGINN_CLEANUP_COREDUMP_DIR: w.coredump, HUGINN_CLEANUP_PROC_DIR: path.join(w.root, 'proc'),
      HUGINN_APPD_DATA: w.dataDir, HUGINN_APPD_STATE_DIR: path.join(w.root, 'state'), ...env,
    },
  });
  return { code: r.status, out: r.stdout, err: r.stderr };
}

test('CLI: --budget <s> sets the scan budget; a bad value is a usage error', (t) => {
  const w = world('cli-budget'); t.after(w.cleanup);
  ageTree(mkfile(path.join(w.home, 'a', 'b.bin'), 1000, 10), 10);
  const r = cli(w, ['scan', '--json', '--budget', '0']);
  assert.equal(r.code, 0, r.err);
  assert.match(JSON.parse(r.out).errors.join(' '), /stopped after 0 s/);
  const ok = cli(w, ['scan', '--json', '--budget', '1200']);
  assert.equal(ok.code, 0, ok.err);
  assert.ok(!JSON.parse(ok.out).errors.some((e) => /stopped after/.test(e)));
  for (const bad of [['--budget'], ['--budget', 'x'], ['--budget', '-3']]) {
    assert.equal(cli(w, ['scan', ...bad]).code, 2, bad.join(' '));
  }
  assert.equal(cli(w, ['run', '--json', '--budget', '0'], { HUGINN_CLEANUP: 'off' }).code, 0);
});

test('CLI: the live facts file appd hands it counts as live', (t) => {
  const w = world('cli-live'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-p');
  mkfile(path.join(proj, `${LIVE}.jsonl`), 1000, 40, w.now);
  mkfile(path.join(proj, `${A1}.jsonl`), 1000, 40, w.now);
  const liveFile = path.join(w.root, 'live.json');
  fs.writeFileSync(liveFile, JSON.stringify({ sessionIds: [LIVE], cwds: [], transcripts: [] }));
  const r = JSON.parse(cli(w, ['scan', '--json'], { HUGINN_CLEANUP_LIVE_FILE: liveFile }).out);
  assert.equal(r.transcripts.live, 1);
  assert.equal(r.transcripts.count, 1);
  const tr = JSON.parse(cli(w, ['transcripts', '--older-than', '30', '--delete', '--json'], { HUGINN_CLEANUP_LIVE_FILE: liveFile }).out);
  assert.equal(tr.skippedLive, 1);
  assert.ok(fs.existsSync(path.join(proj, `${LIVE}.jsonl`)));
  assert.ok(!fs.existsSync(path.join(proj, `${A1}.jsonl`)));
});

test('CLI: an archive item is refused by `delete` (appd owns the archive)', (t) => {
  const w = world('cli-arch'); t.after(w.cleanup);
  const d1 = mkArchive(w, A1);
  const r = JSON.parse(cli(w, ['scan', '--json']).out);
  const it = r.items.find((i) => i.kind === 'archive');
  assert.ok(it);
  const del = cli(w, ['delete', it.id, '--json']);
  assert.equal(del.code, 1);
  assert.equal(JSON.parse(del.out).results[0].ok, false);
  assert.ok(fs.existsSync(d1));
});

test('restoreSync puts a compressed transcript back byte for byte, with the same refusals as restore', async (t) => {
  const w = world('rsync'); t.after(w.cleanup);
  const f = path.join(w.home, '.claude', 'projects', '-p', `${A1}.jsonl`);
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(`${f}.gz`, zlib.gzipSync('{"b":2}\n'));
  const r = cleanup.restoreSync(`${f}.gz`, w.ctx());
  assert.equal(r.ok, true, r.error);
  assert.equal(fs.readFileSync(f, 'utf8'), '{"b":2}\n');
  assert.ok(!fs.existsSync(`${f}.gz`));
  fs.writeFileSync(`${f}.gz`, zlib.gzipSync('other\n'));
  assert.match(cleanup.restoreSync(`${f}.gz`, w.ctx()).error, /already exists/);
  const outside = path.join(w.home, 'x.jsonl.gz');
  fs.writeFileSync(outside, zlib.gzipSync('x\n'));
  assert.equal(cleanup.restoreSync(outside, w.ctx()).ok, false);
});
