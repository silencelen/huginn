'use strict';
// lib/cleanup: the server storage scanner, its safe rules, the protected-path
// check and the deleter. The contract is CLEANUP-CONTRACT (Train B); the attack
// list it came with is the first half of this file.
//
// SAFETY: every test runs in a temp-dir world (cleanup-world.js) through a GUARD
// fs that throws on any write outside it, and an exec stub that runs nothing but
// git (on the world's own repos). No real home, no real /tmp/claude-*, no real
// go/npm/pip/apt/journalctl/docker. Nothing binds a port.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { world, mkfile, age, ageTree, git, DAY, UID } = require('./cleanup-world');
const cleanup = require('../lib/cleanup');

const LIVE = '11111111-2222-4333-8444-555555555555';
const DEAD = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee';
const DEAD2 = 'cccccccc-bbbb-4ccc-8ddd-eeeeeeeeeeee';

function scratch(w, id, project = '-home-user-proj') {
  return path.join(w.tmp, `claude-${UID}`, project, id);
}

async function scanAndWrite(ctx) {
  const r = await cleanup.scan(ctx);
  cleanup.writeReport(r, ctx);
  return r;
}

function itemFor(report, kind, p) {
  return report.items.find((i) => i.kind === kind && i.path === p);
}

// ---------------------------------------------------------------- attacks

test('a symlink inside a scratchpad to a key: the scratchpad goes, the key and its folder stay', async (t) => {
  const w = world('symkey'); t.after(w.cleanup);
  const key = mkfile(path.join(w.home, '.ssh', 'id_ed25519'), 'PRIVATE KEY');
  const outside = mkfile(path.join(w.home, 'important', 'notes.txt'), 'keep me');
  const pad = scratch(w, DEAD);
  mkfile(path.join(pad, 'scratchpad', 'a.txt'), 100);
  fs.symlinkSync(key, path.join(pad, 'scratchpad', 'key-link'));
  fs.symlinkSync(path.dirname(outside), path.join(pad, 'scratchpad', 'dir-link'));
  ageTree(pad, 10, w.now);
  const auto = await cleanup.applySafeRules(null, w.ctx());
  assert.equal(fs.existsSync(pad), false, 'the old scratchpad is removed');
  assert.equal(fs.readFileSync(key, 'utf8'), 'PRIVATE KEY');
  assert.equal(fs.readFileSync(outside, 'utf8'), 'keep me');
  const a = auto.actions.find((x) => x.rule === 'scratchpads');
  assert.ok(a && a.count === 1 && a.bytes > 0, JSON.stringify(auto));
});

test('an item whose path was swapped for a symlink to /etc after the scan is refused', async (t) => {
  const w = world('swap'); t.after(w.cleanup);
  const big = mkfile(path.join(w.home, 'big.bin'), 80 * 1024, 10, w.now);
  const ctx = w.ctx();
  const r = await scanAndWrite(ctx);
  const it = itemFor(r, 'big_file', big);
  assert.ok(it, 'the big file is listed');
  fs.unlinkSync(big);
  fs.symlinkSync('/etc', big);
  const { results } = await cleanup.deleteItems([it.id], ctx);
  assert.equal(results[0].ok, false);
  assert.match(results[0].error, /changed since the scan|protected|never deleted|\/etc/);
  assert.ok(fs.existsSync('/etc/passwd'));
  assert.equal(w.fsCalls.filter((c) => /^\/etc/.test(c.p)).length, 0, 'nothing was even attempted under /etc');
});

test('isProtected judges the realpath: /etc and friends, DATA_DIR, outside the roots', () => {
  const w = world('prot'); try {
    const ctx = w.ctx();
    for (const p of ['/etc', '/etc/hostname', '/boot/x', '/usr/bin/x', '/bin/x', '/sbin/x', '/lib/x', '/lib64/x',
      '/proc/1', '/sys/x', '/dev/null', '/run/x', '/var/lib/dpkg/status', '/', '/opt/x']) {
      assert.ok(cleanup.isProtected(p, ctx), p);
    }
    assert.ok(cleanup.isProtected(path.join(w.dataDir, 'token'), ctx), 'appd state');
    assert.ok(cleanup.isProtected(path.join(w.dataDir, 'cleanup', 'report.json'), ctx), 'the report itself');
    assert.equal(cleanup.isProtected(path.join(w.dataDir, 'uploads', 'up-1.pdf'), ctx), null);
    assert.equal(cleanup.isProtected(path.join(w.dataDir, 'outbox', 'out-1.bin'), ctx), null);
    assert.equal(cleanup.isProtected(path.join(w.dataDir, 'watch', 'r1'), ctx), null);
    assert.equal(cleanup.isProtected(path.join(w.coredump, 'core.1'), ctx), null);
    // the roots themselves, and anything holding one, are never deleted
    for (const p of [w.home, w.tmp, w.vartmp, w.log, w.coredump, path.dirname(w.home), path.join(w.dataDir, 'uploads')]) {
      assert.ok(cleanup.isProtected(p, ctx), `root ${p}`);
    }
    // the credential denylists from outbox.js
    for (const p of ['.ssh/x', '.gnupg/k', '.aws/credentials', '.env', 'proj/.env', '.netrc', '.git-credentials',
      'proj/server.pem', 'id_rsa', '.claude.json', '.docker/config.json']) {
      assert.ok(cleanup.isProtected(path.join(w.home, p), ctx), p);
    }
    assert.ok(cleanup.isProtected(path.join(w.home, '.ssh'), ctx), 'the .ssh dir itself');
    assert.equal(cleanup.isProtected(path.join(w.home, 'big.bin'), ctx), null);
    assert.ok(cleanup.isProtected('relative/path', ctx));
  } finally { w.cleanup(); }
});

test('a live session: scratchpad, transcript and cwd are never auto, never items, and a forged id is refused', async (t) => {
  const w = world('live'); t.after(w.cleanup);
  const cwd = path.join(w.home, 'proj-live');
  const bigInCwd = mkfile(path.join(cwd, 'out', 'dump.bin'), 80 * 1024, 30, w.now);
  const pad = scratch(w, LIVE);
  mkfile(path.join(pad, 'scratchpad', 'x.txt'), 100);
  ageTree(pad, 30, w.now);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-proj-live');
  const liveT = mkfile(path.join(proj, `${LIVE}.jsonl`), 2000, 40, w.now);
  const deadT = mkfile(path.join(proj, `${DEAD}.jsonl`), 2000, 40, w.now);
  w.live.sessionIds.push(LIVE); w.live.cwds.push(cwd); w.live.transcripts.push(liveT);
  const ctx = w.ctx();
  const auto = await cleanup.applySafeRules(null, ctx);
  assert.ok(fs.existsSync(pad), 'live scratchpad kept');
  assert.equal((auto.actions.find((a) => a.rule === 'scratchpads') || { count: 0 }).count, 0);
  const r = await scanAndWrite(ctx);
  assert.equal(itemFor(r, 'big_file', bigInCwd), undefined, 'nothing under a live cwd is listed');
  const ti = r.items.find((i) => i.kind === 'transcripts');
  assert.ok(ti, 'the project has an ended transcript');
  assert.equal(ti.bytes, fs.lstatSync(deadT).blocks * 512, 'only the ended transcript is counted');
  assert.equal(r.transcripts.live, 1);
  // forged: an id the report never had
  const forged = cleanup.itemId('big_file', bigInCwd);
  let out = await cleanup.deleteItems([forged], ctx);
  assert.equal(out.results[0].ok, false);
  assert.match(out.results[0].error, /not in the current report/);
  // forged harder: the report file itself is tampered with
  const tampered = cleanup.readReport(ctx);
  tampered.items.push({ id: forged, kind: 'big_file', title: 'x', path: bigInCwd, bytes: 80 * 1024, ageDays: 30, detail: '', canCompress: false });
  const lid = cleanup.itemId('transcripts', fs.realpathSync(liveT));
  tampered.items.push({ id: lid, kind: 'transcripts', title: 'x', path: liveT, bytes: 2000, ageDays: 40, detail: '', canCompress: true });
  const pid = cleanup.itemId('cache', fs.realpathSync(pad));
  tampered.items.push({ id: pid, kind: 'cache', title: 'x', path: pad, bytes: 4096, ageDays: 30, detail: '', canCompress: false });
  cleanup.writeReport(tampered, ctx);
  out = await cleanup.deleteItems([forged, lid, pid], ctx);
  for (const res of out.results) {
    assert.equal(res.ok, false, JSON.stringify(res));
    assert.match(res.error, /live session/);
  }
  assert.ok(fs.existsSync(bigInCwd) && fs.existsSync(liveT) && fs.existsSync(pad));
});

test('the transcripts item of a project: deleting it removes the ended ones, never one that went live since', async (t) => {
  const w = world('tlive'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const a = mkfile(path.join(proj, `${DEAD}.jsonl`), 2000, 40, w.now);
  const b = mkfile(path.join(proj, `${DEAD2}.jsonl`), 2000, 40, w.now);
  const ctx = w.ctx();
  const r = await scanAndWrite(ctx);
  const it = r.items.find((i) => i.kind === 'transcripts');
  assert.equal(it.canCompress, true);
  w.live.sessionIds.push(DEAD2);   // resumed after the scan
  const out = await cleanup.deleteItems([it.id], w.ctx());
  assert.equal(fs.existsSync(a), false);
  assert.ok(fs.existsSync(b), 'the resumed session keeps its transcript');
  assert.equal(out.results[0].ok, true);
});

test('a worktree with an uncommitted change is not listed; one gaining a change before delete is refused', async (t) => {
  const w = world('wt'); t.after(w.cleanup);
  const repo = path.join(w.home, 'src', 'app');
  fs.mkdirSync(repo, { recursive: true });
  git(repo, 'init', '-q', '-b', 'main');
  mkfile(path.join(repo, 'a.txt'), 'a');
  git(repo, 'add', 'a.txt'); git(repo, 'commit', '-qm', 'a');
  const clean = path.join(w.home, 'src', 'app-wt-clean');
  const dirty = path.join(w.home, 'src', 'app-wt-dirty');
  const ahead = path.join(w.home, 'src', 'app-wt-ahead');
  git(repo, 'worktree', 'add', '-q', '-b', 'merged', clean);
  git(repo, 'worktree', 'add', '-q', '-b', 'wip', dirty);
  git(repo, 'worktree', 'add', '-q', '-b', 'ahead', ahead);
  fs.writeFileSync(path.join(dirty, 'a.txt'), 'changed');
  fs.writeFileSync(path.join(ahead, 'b.txt'), 'b');
  git(ahead, 'add', 'b.txt'); git(ahead, 'commit', '-qm', 'b');
  const ctx = w.ctx();
  const r = await scanAndWrite(ctx);
  const wts = r.items.filter((i) => i.kind === 'worktree').map((i) => i.path);
  assert.deepEqual(wts, [clean], 'only the clean, merged worktree');
  const it = itemFor(r, 'worktree', clean);
  fs.writeFileSync(path.join(clean, 'new.txt'), 'uncommitted');
  let out = await cleanup.deleteItems([it.id], ctx);
  assert.equal(out.results[0].ok, false);
  assert.match(out.results[0].error, /uncommitted/);
  assert.ok(fs.existsSync(path.join(clean, 'new.txt')));
  // clean again: delete goes through git worktree remove
  fs.unlinkSync(path.join(clean, 'new.txt'));
  out = await cleanup.deleteItems([it.id], ctx);
  assert.equal(out.results[0].ok, true, JSON.stringify(out.results[0]));
  assert.equal(fs.existsSync(clean), false);
  assert.ok(!git(repo, 'worktree', 'list').includes('app-wt-clean'));
  assert.ok(fs.existsSync(dirty) && fs.existsSync(ahead));
});

test('a file that grew by more than 10% since the scan is refused', async (t) => {
  const w = world('grow'); t.after(w.cleanup);
  const big = mkfile(path.join(w.home, 'big.log'), 100 * 1024, 10, w.now);
  const ctx = w.ctx();
  const r = await scanAndWrite(ctx);
  const it = itemFor(r, 'big_file', big);
  fs.appendFileSync(big, Buffer.alloc(40 * 1024, 1));
  const out = await cleanup.deleteItems([it.id], ctx);
  assert.equal(out.results[0].ok, false);
  assert.match(out.results[0].error, /grew/);
  assert.ok(fs.existsSync(big));
});

test('a path in the keep file (prefix) is never listed and never deleted', async (t) => {
  const w = world('keep'); t.after(w.cleanup);
  const kept = mkfile(path.join(w.home, 'vm-images', 'disk.img'), 80 * 1024, 30, w.now);
  const pad = scratch(w, DEAD);
  mkfile(path.join(pad, 'x.txt'), 100);
  ageTree(pad, 30, w.now);
  fs.mkdirSync(path.join(w.dataDir, 'cleanup'), { recursive: true });
  fs.writeFileSync(path.join(w.dataDir, 'cleanup', 'keep'), `# mine\n${path.join(w.home, 'vm-images')}\n${pad}\n`);
  const ctx = w.ctx();
  await cleanup.applySafeRules(null, ctx);
  assert.ok(fs.existsSync(pad), 'kept scratchpad survives the safe rules');
  const r = await scanAndWrite(ctx);
  assert.equal(itemFor(r, 'big_file', kept), undefined);
  const id = cleanup.itemId('big_file', kept);
  r.items.push({ id, kind: 'big_file', title: 'x', path: kept, bytes: 80 * 1024, ageDays: 30, detail: '', canCompress: false });
  cleanup.writeReport(r, ctx);
  const out = await cleanup.deleteItems([id], ctx);
  assert.equal(out.results[0].ok, false);
  assert.match(out.results[0].error, /keep/);
  assert.ok(fs.existsSync(kept));
  // a folder that HOLDS a kept path is refused too
  assert.match(cleanup.isProtected(w.home + '/vm-images', ctx) || '', /keep/);
});

test('HUGINN_CLEANUP=off: run writes the report and applies nothing', async (t) => {
  const w = world('off'); t.after(w.cleanup);
  const pad = scratch(w, DEAD);
  mkfile(path.join(pad, 'x.txt'), 100);
  ageTree(pad, 30, w.now);
  w.installed.add('journalctl');
  w.responses['journalctl --disk-usage'] = { status: 0, stdout: 'Archived and active journals take up 9.0G in the file system.\n' };
  const ctx = w.ctx({ env: { HUGINN_CLEANUP: 'off' } });
  const r = await cleanup.run(ctx);
  assert.ok(fs.existsSync(pad));
  assert.equal(r.auto.enabled, false);
  assert.equal(r.auto.freedBytes, 0);
  assert.deepEqual(r.auto.actions, []);
  assert.equal(w.calls.filter((c) => c.includes('--vacuum-size=2G')).length, 0);
  assert.ok(fs.existsSync(path.join(w.dataDir, 'cleanup', 'report.json')));
  // and the person's own switch does the same
  const r2 = await cleanup.run(w.ctx({ settings: { autoEnabled: false } }));
  assert.equal(r2.auto.enabled, false);
  assert.ok(fs.existsSync(pad));
});

test('tool caches: below the cap nothing runs, a missing tool is skipped silently, a failure is an error line', async (t) => {
  const w = world('tools'); t.after(w.cleanup);
  // npm installed, cache over a (small, overridden) cap, and its command fails
  mkfile(path.join(w.home, '.npm', '_cacache', 'blob'), 80 * 1024);
  w.installed.add('npm');
  w.responses['npm cache'] = { status: 1, stdout: '', stderr: 'boom' };
  // pip installed, cache below cap
  mkfile(path.join(w.home, '.cache', 'pip', 'x'), 4096);
  w.installed.add('pip');
  // go NOT installed although its cache is huge
  mkfile(path.join(w.home, '.cache', 'go-build', 'x'), 80 * 1024);
  // a later rule still runs after the failure
  mkfile(path.join(w.home, '.claude', 'debug', 'old.txt'), 100, 30, w.now);
  const ctx = w.ctx({ settings: { caps: { go: 1024, npm: 1024, pip: 64 * 1024, apt: 1024 } } });
  const auto = await cleanup.applySafeRules(null, ctx);
  const ran = w.calls.map((c) => c.join(' '));
  assert.ok(ran.includes('npm cache clean --force'), ran.join('\n'));
  assert.ok(!ran.some((c) => c.startsWith('pip cache purge')), 'pip below its cap');
  assert.ok(!ran.some((c) => c.startsWith('go ')), 'go is not installed');
  assert.ok(!ran.some((c) => c.startsWith('apt-get')), 'apt-get not installed');
  assert.equal(auto.errors.length, 1, JSON.stringify(auto.errors));
  assert.match(auto.errors[0], /npm/);
  assert.equal(fs.existsSync(path.join(w.home, '.claude', 'debug', 'old.txt')), false, 'the debug rule ran after it');
});

test('gradle: only daemon logs older than 7 days are automatic', async (t) => {
  const w = world('gradle'); t.after(w.cleanup);
  const oldLog = mkfile(path.join(w.home, '.gradle', 'daemon', '8.10', 'daemon-1.out.log'), 1000, 10, w.now);
  const newLog = mkfile(path.join(w.home, '.gradle', 'daemon', '8.10', 'daemon-2.out.log'), 1000, 1, w.now);
  const cache = mkfile(path.join(w.home, '.gradle', 'caches', 'modules-2', 'x.jar'), 80 * 1024, 30, w.now);
  await cleanup.applySafeRules(null, w.ctx());
  assert.equal(fs.existsSync(oldLog), false);
  assert.ok(fs.existsSync(newLog) && fs.existsSync(cache));
  const r = await cleanup.scan(w.ctx());
  assert.ok(r.items.find((i) => i.kind === 'cache' && i.path === path.join(w.home, '.gradle', 'caches')));
});

test('journal vacuum runs only when the journal is larger than the cap', async (t) => {
  const w = world('journal'); t.after(w.cleanup);
  w.installed.add('journalctl');
  w.responses['journalctl --disk-usage'] = { status: 0, stdout: 'Archived and active journals take up 1.5G in the file system.\n' };
  await cleanup.applySafeRules(null, w.ctx());
  assert.equal(w.calls.filter((c) => c[1] === '--vacuum-size=2G').length, 0);
  w.responses['journalctl --disk-usage'] = { status: 0, stdout: 'Archived and active journals take up 3.2G in the file system.\n' };
  await cleanup.applySafeRules(null, w.ctx());
  assert.deepEqual(w.calls.filter((c) => c[1] === '--vacuum-size=2G'), [['journalctl', '--vacuum-size=2G']]);
});

test('rotated logs older than 30 days go; current logs and young rotations stay', async (t) => {
  const w = world('logs'); t.after(w.cleanup);
  const oldGz = mkfile(path.join(w.log, 'nginx', 'access.log.3.gz'), 1000, 40, w.now);
  const oldN = mkfile(path.join(w.log, 'syslog.1'), 1000, 40, w.now);
  const young = mkfile(path.join(w.log, 'syslog.2.gz'), 1000, 5, w.now);
  const current = mkfile(path.join(w.log, 'syslog'), 1000, 40, w.now);
  await cleanup.applySafeRules(null, w.ctx());
  assert.equal(fs.existsSync(oldGz), false);
  assert.equal(fs.existsSync(oldN), false);
  assert.ok(fs.existsSync(young) && fs.existsSync(current));
});

test('uploads use appd\'s own keep rule: images stay, old non-images go', async (t) => {
  const w = world('uploads'); t.after(w.cleanup);
  const img = mkfile(path.join(w.dataDir, 'uploads', 'up-1-aa.jpg'), 1000, 90, w.now);
  const oldPdf = mkfile(path.join(w.dataDir, 'uploads', 'up-2-bb.pdf'), 1000, 9, w.now);
  const newPdf = mkfile(path.join(w.dataDir, 'uploads', 'up-3-cc.pdf'), 1000, 2, w.now);
  const oldOut = mkfile(path.join(w.dataDir, 'outbox', 'out-1-dd.zip'), 1000, 9, w.now);
  const watchOld = mkfile(path.join(w.dataDir, 'watch', 'r1', 'frame'), 1000, 2, w.now);
  age(path.join(w.dataDir, 'watch', 'r1'), 2, w.now);
  const watchNew = mkfile(path.join(w.dataDir, 'watch', 'r2'), 1000, 0.1, w.now);
  await cleanup.applySafeRules(null, w.ctx());
  assert.ok(fs.existsSync(img) && fs.existsSync(newPdf) && fs.existsSync(watchNew));
  assert.equal(fs.existsSync(oldPdf), false);
  assert.equal(fs.existsSync(oldOut), false);
  assert.equal(fs.existsSync(watchOld), false);
});

test('transcripts older than 30 days with a live one inside: the live one is skipped and counted', async (t) => {
  const w = world('tr30'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const old = mkfile(path.join(proj, `${DEAD}.jsonl`), 3000, 45, w.now);
  mkfile(path.join(proj, DEAD, 'subagents', 'agent-1.jsonl'), 3000, 45, w.now);
  age(path.join(proj, DEAD, 'subagents'), 45, w.now); age(path.join(proj, DEAD), 45, w.now);
  const young = mkfile(path.join(proj, `${DEAD2}.jsonl`), 3000, 5, w.now);
  const live = mkfile(path.join(proj, `${LIVE}.jsonl`), 3000, 45, w.now);
  w.live.sessionIds.push(LIVE);
  const res = await cleanup.transcripts(30, 'delete', w.ctx());
  assert.equal(res.ok, true);
  assert.equal(res.count, 1);
  assert.equal(res.skippedLive, 1);
  assert.ok(res.freedBytes > 0);
  assert.equal(fs.existsSync(old), false);
  assert.equal(fs.existsSync(path.join(proj, DEAD)), false, 'its subagent folder goes with it');
  assert.ok(fs.existsSync(young) && fs.existsSync(live));
});

test('compress then restore round-trips byte-identical; compressing a live transcript is refused', async (t) => {
  const w = world('gz'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const body = Array.from({ length: 2000 }, (_, i) => JSON.stringify({ i, text: `line ${i} ${'x'.repeat(i % 50)}` })).join('\n') + '\n';
  const tf = mkfile(path.join(proj, `${DEAD}.jsonl`), body, 45, w.now);
  const live = mkfile(path.join(proj, `${LIVE}.jsonl`), body, 45, w.now);
  w.live.sessionIds.push(LIVE);
  const res = await cleanup.transcripts(30, 'compress', w.ctx());
  assert.equal(res.count, 1);
  assert.equal(res.skippedLive, 1);
  assert.equal(fs.existsSync(tf), false);
  const gz = `${tf}.gz`;
  assert.ok(fs.existsSync(gz));
  assert.equal(zlib.gunzipSync(fs.readFileSync(gz)).toString(), body);
  assert.ok(fs.existsSync(live) && !fs.existsSync(`${live}.gz`));
  const rr = await cleanup.restore(gz, w.ctx());
  assert.equal(rr.ok, true, JSON.stringify(rr));
  assert.equal(fs.readFileSync(tf, 'utf8'), body);
  assert.equal(fs.existsSync(gz), false);
  assert.ok(Math.abs(fs.statSync(tf).mtimeMs - (w.now - 45 * DAY)) < 2000, 'the age survives the round trip');
  // direct compress of the live one is refused, with the reason
  const c = await cleanup.compressTranscript(live, w.ctx());
  assert.equal(c.ok, false);
  assert.match(c.error, /live session/);
  // a restore aimed outside a transcript is refused
  const bad = await cleanup.restore(path.join(w.home, 'x.gz'), w.ctx());
  assert.equal(bad.ok, false);
});

test('the report is written atomically, 0600, and the last 7 are kept', async (t) => {
  const w = world('report'); t.after(w.cleanup);
  const ctx = w.ctx();
  const r = await cleanup.scan(ctx);
  for (let i = 0; i < 9; i++) {
    cleanup.writeReport({ ...r, scannedAt: r.scannedAt + i * 1000 }, ctx);
  }
  const dir = path.join(w.dataDir, 'cleanup');
  const names = fs.readdirSync(dir);
  assert.equal(names.filter((n) => /^report-\d+\.json$/.test(n)).length, 7, names.join(' '));
  assert.ok(!names.some((n) => /tmp/.test(n)), 'no temp file left behind');
  assert.equal(fs.statSync(path.join(dir, 'report.json')).mode & 0o777, 0o600);
  assert.equal(fs.statSync(dir).mode & 0o777, 0o700);
  const renames = w.fsCalls.filter((c) => c.m === 'renameSync' && c.to === path.join(dir, 'report.json'));
  assert.ok(renames.length >= 9 && renames.every((c) => c.p !== c.to), 'report.json only ever arrives by rename');
  assert.equal(cleanup.readReport(ctx).scannedAt, r.scannedAt + 8000);
});

test('a scan over its budget answers a partial report with an error line', async (t) => {
  const w = world('budget'); t.after(w.cleanup);
  for (let i = 0; i < 50; i++) mkfile(path.join(w.home, 'many', `f${i}`), 100);
  let tick = w.now;
  const ctx = w.ctx({ now: () => (tick += 1000), settings: { budgetMs: 5000 } });
  const r = await cleanup.scan(ctx);
  assert.equal(r.v, 1);
  assert.ok(r.errors.some((e) => /stopped after 5 s/.test(e)), JSON.stringify(r.errors));
  assert.ok(Array.isArray(r.items));
});

test('ids are stable across two scans of an unchanged world', async (t) => {
  const w = world('ids'); t.after(w.cleanup);
  mkfile(path.join(w.home, 'big.bin'), 80 * 1024, 10, w.now);
  mkfile(path.join(w.home, '.claude', 'projects', '-p', `${DEAD}.jsonl`), 1000, 10, w.now);
  mkfile(path.join(w.coredump, 'core.x.1.zst'), 1000, 10, w.now);
  const a = await cleanup.scan(w.ctx());
  const b = await cleanup.scan(w.ctx());
  assert.ok(a.items.length >= 3);
  assert.deepEqual(a.items.map((i) => i.id).sort(), b.items.map((i) => i.id).sort());
  for (const i of a.items) assert.match(i.id, /^[0-9a-f]{12}$/);
  assert.equal(a.items.find((i) => i.kind === 'big_file').id, cleanup.itemId('big_file', path.join(w.home, 'big.bin')));
});

test('the report shape', async (t) => {
  const w = world('shape'); t.after(w.cleanup);
  fs.mkdirSync(path.join(w.home, '.claude'), { recursive: true });
  fs.writeFileSync(path.join(w.home, '.claude', 'settings.json'), JSON.stringify({ cleanupPeriodDays: 21 }));
  mkfile(path.join(w.home, '.claude', 'projects', '-p', `${DEAD}.jsonl`), 1000, 70, w.now);
  mkfile(path.join(w.home, '.claude', 'projects', '-p', `${DEAD2}.jsonl`), 1000, 35, w.now);
  mkfile(path.join(w.coredump, 'core.x.1.zst'), 1000, 10, w.now);
  w.installed.add('docker');
  w.responses['docker system'] = { status: 0, stdout: '{"Type":"Images","Reclaimable":"1.5GB (40%)"}\n{"Type":"Containers","Reclaimable":"0B (0%)"}\n' };
  const r = await cleanup.scan(w.ctx());
  assert.equal(r.v, 1);
  assert.equal(r.host.claudeCleanupPeriodDays, 21);
  assert.equal(r.disk.path, w.home);
  for (const k of ['totalBytes', 'usedBytes', 'freeBytes', 'percent']) assert.equal(typeof r.disk[k], 'number', k);
  assert.equal(r.transcripts.count, 2);
  assert.deepEqual(r.transcripts.byAge.map((b) => [b.olderThanDays, b.count]), [[7, 2], [14, 2], [30, 2], [60, 1], [90, 0]]);
  const d = r.items.find((i) => i.kind === 'docker');
  assert.equal(d.bytes, 1.5e9);
  assert.ok(r.items.find((i) => i.kind === 'coredump'));
  assert.equal(r.reclaimableBytes, r.items.reduce((s, i) => s + i.bytes, 0));
  for (const i of r.items) {
    for (const k of ['id', 'kind', 'title', 'path', 'detail']) assert.equal(typeof i[k], 'string', `${i.kind}.${k}`);
    for (const k of ['bytes', 'ageDays']) assert.equal(typeof i[k], 'number', `${i.kind}.${k}`);
    assert.equal(typeof i.canCompress, 'boolean');
  }
  // docker delete runs the prune, and only that
  cleanup.writeReport(r, w.ctx());
  w.responses['docker image'] = { status: 0, stdout: 'Total reclaimed space: 1.2GB\n' };
  const out = await cleanup.deleteItems([d.id], w.ctx());
  assert.equal(out.results[0].ok, true);
  assert.equal(out.results[0].freedBytes, 1.2e9);
  assert.ok(w.calls.some((c) => c.join(' ') === 'docker image prune -f'));
});

test('a deleted item leaves the stored report; a scratchpad is not auto-deleted while young', async (t) => {
  const w = world('after'); t.after(w.cleanup);
  const big = mkfile(path.join(w.vartmp, 'big.iso'), 80 * 1024, 10, w.now);
  const pad = scratch(w, DEAD);
  mkfile(path.join(pad, 'x'), 100, 3, w.now);
  const ctx = w.ctx();
  await cleanup.applySafeRules(null, ctx);
  assert.ok(fs.existsSync(pad), 'a 3-day-old scratchpad stays');
  const r = await scanAndWrite(ctx);
  const it = itemFor(r, 'big_file', big);
  const out = await cleanup.deleteItems([it.id], ctx);
  assert.equal(out.results[0].ok, true);
  assert.ok(out.results[0].freedBytes >= 80 * 1024);
  assert.equal(fs.existsSync(big), false);
  assert.equal(out.report.items.find((i) => i.id === it.id), undefined);
  assert.equal(cleanup.readReport(ctx).items.find((i) => i.id === it.id), undefined);
});

test('a scratchpad holding a git clone with uncommitted work keeps the clone', async (t) => {
  const w = world('padgit'); t.after(w.cleanup);
  const pad = scratch(w, DEAD);
  const clone = path.join(pad, 'scratchpad', 'repo');
  fs.mkdirSync(clone, { recursive: true });
  git(clone, 'init', '-q', '-b', 'main');
  mkfile(path.join(clone, 'wip.txt'), 'not committed');
  mkfile(path.join(pad, 'scratchpad', 'junk.txt'), 100);
  ageTree(pad, 30, w.now);
  await cleanup.applySafeRules(null, w.ctx());
  assert.ok(fs.existsSync(path.join(clone, 'wip.txt')));
  assert.equal(fs.existsSync(path.join(pad, 'scratchpad', 'junk.txt')), false);
});

test('gatherLive reads the state dir and claude processes', () => {
  const w = world('gather'); try {
    const sd = path.join(w.root, 'state');
    fs.mkdirSync(path.join(sd, 'sidecar'), { recursive: true });
    fs.writeFileSync(path.join(sd, 'main'), JSON.stringify({ sessionId: LIVE, cwd: '/home/user/p', transcript: '/home/user/.claude/projects/-p/x.jsonl' }));
    fs.writeFileSync(path.join(sd, 'junk'), 'not json');
    const proc = path.join(w.root, 'proc');
    fs.mkdirSync(path.join(proc, '42'), { recursive: true });
    fs.writeFileSync(path.join(proc, '42', 'cmdline'), ['node', '/usr/lib/node_modules/@anthropic-ai/claude-code/cli.js', '--resume', DEAD].join('\0'));
    fs.symlinkSync('/home/user/q', path.join(proc, '42', 'cwd'));
    fs.mkdirSync(path.join(proc, '43'));
    fs.writeFileSync(path.join(proc, '43', 'cmdline'), ['bash', '-c', 'echo claude'].join('\0'));
    fs.symlinkSync('/home/user/r', path.join(proc, '43', 'cwd'));
    const live = cleanup.gatherLive({ stateDir: sd, procDir: proc, fs: w.fs, exec: () => ({ status: 1, stdout: '' }) });
    assert.deepEqual([...live.sessionIds].sort(), [LIVE, DEAD].sort());
    assert.deepEqual([...live.cwds].sort(), ['/home/user/p', '/home/user/q']);
    assert.deepEqual(live.transcripts, ['/home/user/.claude/projects/-p/x.jsonl']);
  } finally { w.cleanup(); }
});

test('a transcript written in the last hour counts as live even without an id', async (t) => {
  const w = world('fresh'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-p');
  mkfile(path.join(proj, `${DEAD}.jsonl`), 1000, 0.001, w.now);
  const r = await cleanup.scan(w.ctx());
  assert.equal(r.items.filter((i) => i.kind === 'transcripts').length, 0);
  assert.equal(r.transcripts.live, 1);
});

test('the safe-rule deciders are pure', () => {
  const s = cleanup.DEFAULTS;
  const now = 100 * DAY;
  assert.equal(cleanup.RULES.scratchpad({ id: DEAD, newestMtimeMs: now - 8 * DAY, now, liveIds: new Set() }, s), true);
  assert.equal(cleanup.RULES.scratchpad({ id: DEAD, newestMtimeMs: now - 6 * DAY, now, liveIds: new Set() }, s), false);
  assert.equal(cleanup.RULES.scratchpad({ id: LIVE, newestMtimeMs: 0, now, liveIds: new Set([LIVE]) }, s), false);
  assert.equal(cleanup.RULES.toolCache({ installed: false, bytes: 1e12, cap: 1 }), false);
  assert.equal(cleanup.RULES.toolCache({ installed: true, bytes: 10, cap: 10 }), false);
  assert.equal(cleanup.RULES.toolCache({ installed: true, bytes: 11, cap: 10 }), true);
  assert.equal(cleanup.RULES.rotatedLog({ name: 'syslog.1', mtimeMs: now - 31 * DAY, now }, s), true);
  assert.equal(cleanup.RULES.rotatedLog({ name: 'syslog', mtimeMs: now - 31 * DAY, now }, s), false);
  assert.equal(cleanup.parseSize('3.2G'), Math.round(3.2 * 1024 ** 3));
  assert.equal(cleanup.parseSize('1.5GB'), 1.5e9);
  assert.equal(cleanup.parseSize('512M'), 512 * 1024 ** 2);
});

test('deleting a cache folder leaves a credential-named file inside it, and says part was kept', async (t) => {
  const w = world('credin'); t.after(w.cleanup);
  const dir = path.join(w.home, '.cache', 'tool');
  mkfile(path.join(dir, 'blob'), 80 * 1024, 10, w.now);
  const env = mkfile(path.join(dir, 'sub', '.env'), 'SECRET=1', 10, w.now);
  const key = mkfile(path.join(dir, 'id_rsa'), 'KEY', 10, w.now);
  const ctx = w.ctx();
  const r = await scanAndWrite(ctx);
  const it = itemFor(r, 'cache', dir);
  assert.ok(it);
  const out = await cleanup.deleteItems([it.id], ctx);
  assert.equal(out.results[0].ok, false);
  assert.match(out.results[0].error, /part was kept/);
  assert.ok(out.results[0].freedBytes >= 80 * 1024);
  assert.equal(fs.readFileSync(env, 'utf8'), 'SECRET=1');
  assert.equal(fs.readFileSync(key, 'utf8'), 'KEY');
  assert.equal(fs.existsSync(path.join(dir, 'blob')), false);
});

test('a live session whose cwd is the home protects the home itself, not every file below it', async (t) => {
  const w = world('broad'); t.after(w.cleanup);
  w.live.cwds.push(w.home);
  const big = mkfile(path.join(w.home, 'big.bin'), 80 * 1024, 10, w.now);
  const ctx = w.ctx();
  assert.ok(cleanup.isProtected(w.home, ctx));
  assert.ok(cleanup.isProtected(path.dirname(w.home), ctx));
  const r = await cleanup.scan(ctx);
  assert.ok(itemFor(r, 'big_file', big));
});

test("a project's memory folder and Claude Code's own files are never touched", async (t) => {
  const w = world('memory'); t.after(w.cleanup);
  const proj = path.join(w.home, '.claude', 'projects', '-home-user-p');
  const mem = mkfile(path.join(proj, 'memory', 'MEMORY.md'), 'facts', 90, w.now);
  mkfile(path.join(proj, `${DEAD}.jsonl`), 1000, 90, w.now);
  const ctx = w.ctx();
  const res = await cleanup.transcripts(30, 'delete', ctx);
  assert.equal(res.count, 1);
  assert.equal(fs.readFileSync(mem, 'utf8'), 'facts');
  assert.ok(cleanup.isProtected(path.join(proj, 'memory'), ctx));
  for (const p of ['settings.json', 'skills/x/SKILL.md', '.credentials.json', 'projects']) {
    assert.ok(cleanup.isProtected(path.join(w.home, '.claude', p), ctx), p);
  }
  assert.equal(cleanup.isProtected(path.join(w.home, '.claude', 'debug', 'x.txt'), ctx), null);
});
