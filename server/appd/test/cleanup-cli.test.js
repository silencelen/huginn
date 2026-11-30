'use strict';
// server/bin/huginn-cleanup, spawned against a temp-dir world.
//
// SAFETY: every root the command looks at is pointed into the world by its test
// knobs (home, tmp dirs, log dir, coredump dir, /proc, DATA_DIR, state dir), and
// PATH holds nothing but this file's stub tools, so no real go, npm, pip, apt,
// journalctl, docker or systemctl can run (node itself is spawned by absolute
// path). The stubs only append their argv to a log inside the world. Nothing
// binds a port.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { spawnSync } = require('node:child_process');
const { world, mkfile, ageTree, UID } = require('./cleanup-world');

const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const DEAD = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee';

function cliWorld(tag) {
  const w = world(tag);
  w.bin = path.join(w.root, 'stubbin');
  w.proc = path.join(w.root, 'proc');
  w.state = path.join(w.root, 'state');
  w.toolLog = path.join(w.root, 'tools.log');
  for (const d of [w.bin, w.proc, w.state]) fs.mkdirSync(d, { recursive: true });
  w.stub = (name, body) => {
    const f = path.join(w.bin, name);
    fs.writeFileSync(f, `#!/bin/sh\necho "${name} $*" >> '${w.toolLog}'\n${body || ''}\n`, { mode: 0o755 });
  };
  w.run = (args, extraEnv = {}) => {
    const r = spawnSync(process.execPath, [CLI, ...args], {
      encoding: 'utf8',
      timeout: 120_000,
      env: {
        PATH: w.bin,
        HUGINN_CLEANUP_HOME: w.home,
        HUGINN_CLEANUP_TMP_DIRS: `${w.tmp}:${w.vartmp}`,
        HUGINN_CLEANUP_LOG_DIR: w.log,
        HUGINN_CLEANUP_COREDUMP_DIR: w.coredump,
        HUGINN_CLEANUP_PROC_DIR: w.proc,
        HUGINN_APPD_DATA: w.dataDir,
        HUGINN_APPD_STATE_DIR: w.state,
        ...extraEnv,
      },
    });
    return { code: r.status, out: r.stdout, err: r.stderr };
  };
  w.settings = (o) => {
    fs.mkdirSync(path.join(w.dataDir, 'cleanup'), { recursive: true });
    fs.writeFileSync(path.join(w.dataDir, 'cleanup', 'settings.json'), JSON.stringify(o));
  };
  w.toolCalls = () => { try { return fs.readFileSync(w.toolLog, 'utf8').trim().split('\n').filter(Boolean); } catch { return []; } };
  return w;
}

test('--help exits 0 and documents every verb', (t) => {
  const w = cliWorld('help'); t.after(w.cleanup);
  const r = w.run(['--help']);
  assert.equal(r.code, 0);
  for (const v of ['scan', 'run', 'list', 'delete', 'transcripts', 'restore']) {
    assert.match(r.out, new RegExp(`^  huginn-cleanup ${v}`, 'm'), v);
  }
});

test('scan --json, list --json and delete --json all parse; delete removes a listed item', (t) => {
  const w = cliWorld('json'); t.after(w.cleanup);
  w.settings({ bigFileBytes: 64 * 1024 });
  const big = mkfile(path.join(w.home, 'big.bin'), 80 * 1024, 10);
  const s = w.run(['scan', '--json']);
  assert.equal(s.code, 0, s.err);
  const report = JSON.parse(s.out);
  assert.equal(report.v, 1);
  const it = report.items.find((i) => i.path === big);
  assert.ok(it, s.out);
  assert.ok(fs.existsSync(path.join(w.dataDir, 'cleanup', 'report.json')), 'scan writes the report');
  const l = w.run(['list', '--json']);
  assert.equal(l.code, 0, l.err);
  assert.ok(JSON.parse(l.out).items.some((i) => i.id === it.id));
  const human = w.run(['list']);
  assert.match(human.out, new RegExp(it.id));
  const d = w.run(['delete', it.id, '--json']);
  assert.equal(d.code, 0, d.err);
  const res = JSON.parse(d.out).results;
  assert.equal(res[0].ok, true);
  assert.equal(fs.existsSync(big), false);
});

test('delete of an unknown id says so and exits non-zero', (t) => {
  const w = cliWorld('unknown'); t.after(w.cleanup);
  assert.equal(w.run(['scan']).code, 0);
  const r = w.run(['delete', '0123456789ab']);
  assert.notEqual(r.code, 0);
  assert.match(r.out + r.err, /0123456789ab.*not in the current report/);
  const j = w.run(['delete', '0123456789ab', '--json']);
  assert.notEqual(j.code, 0);
  assert.equal(JSON.parse(j.out).results[0].ok, false);
  const bad = w.run(['delete', '../../etc']);
  assert.equal(bad.code, 2);
  assert.match(bad.err, /not an item id/);
});

test('run applies the safe rules; HUGINN_CLEANUP=off writes the report and applies nothing', (t) => {
  const w = cliWorld('off'); t.after(w.cleanup);
  const pad = path.join(w.tmp, `claude-${UID}`, '-home-user-p', DEAD);
  mkfile(path.join(pad, 'x.txt'), 100);
  ageTree(pad, 30);
  w.stub('journalctl', `case "$1" in --disk-usage) echo "Archived and active journals take up 3.2G in the file system.";; esac`);
  const off = w.run(['run', '--json'], { HUGINN_CLEANUP: 'off' });
  assert.equal(off.code, 0, off.err);
  assert.equal(JSON.parse(off.out).auto.enabled, false);
  assert.ok(fs.existsSync(pad));
  assert.ok(fs.existsSync(path.join(w.dataDir, 'cleanup', 'report.json')));
  assert.ok(!w.toolCalls().some((l) => l.includes('--vacuum-size')), w.toolCalls().join('\n'));
  const on = w.run(['run']);
  assert.equal(on.code, 0, on.err);
  assert.equal(fs.existsSync(pad), false);
  assert.ok(w.toolCalls().includes('journalctl --vacuum-size=2G'), w.toolCalls().join('\n'));
  assert.match(on.out, /Cleaned automatically/);
});

test('a failing tool command is an error line; the run still exits 0', (t) => {
  const w = cliWorld('fail'); t.after(w.cleanup);
  w.settings({ caps: { npm: 1024 } });
  mkfile(path.join(w.home, '.npm', '_cacache', 'blob'), 80 * 1024);
  w.stub('npm', 'echo "npm ERR! cannot" >&2; exit 1');
  const r = w.run(['run', '--json']);
  assert.equal(r.code, 0, r.err);
  const rep = JSON.parse(r.out);
  assert.ok(rep.errors.some((e) => /npm could not clean its cache: npm ERR! cannot/.test(e)), JSON.stringify(rep.errors));
  assert.ok(w.toolCalls().includes('npm cache clean --force'));
});

test('a scan over its budget exits 0 with a partial report', (t) => {
  const w = cliWorld('budget'); t.after(w.cleanup);
  w.settings({ budgetMs: 0 });
  mkfile(path.join(w.home, 'a', 'b'), 100);
  const r = w.run(['scan', '--json']);
  assert.equal(r.code, 0, r.err);
  assert.ok(JSON.parse(r.out).errors.some((e) => /stopped after 0 s/.test(e)), r.out);
});

test('transcripts --compress then restore round-trips', (t) => {
  const w = cliWorld('gz'); t.after(w.cleanup);
  const body = 'x'.repeat(5000) + '\n{"a":1}\n';
  const f = mkfile(path.join(w.home, '.claude', 'projects', '-p', `${DEAD}.jsonl`), body, 40);
  const c = w.run(['transcripts', '--older-than', '30', '--compress', '--json']);
  assert.equal(c.code, 0, c.err);
  assert.equal(JSON.parse(c.out).count, 1);
  assert.equal(zlib.gunzipSync(fs.readFileSync(`${f}.gz`)).toString(), body);
  const r = w.run(['restore', `${f}.gz`]);
  assert.equal(r.code, 0, r.err);
  assert.equal(fs.readFileSync(f, 'utf8'), body);
  const again = w.run(['restore', `${f}.gz`]);
  assert.equal(again.code, 1);
  assert.match(again.err, /not restored/);
  const usage = w.run(['transcripts', '--older-than', '30']);
  assert.equal(usage.code, 2);
  assert.match(usage.err, /--delete or --compress/);
});

test('a live session in the state dir keeps its transcript out of the report', (t) => {
  const w = cliWorld('live'); t.after(w.cleanup);
  const f = mkfile(path.join(w.home, '.claude', 'projects', '-p', `${DEAD}.jsonl`), 1000, 40);
  fs.writeFileSync(path.join(w.state, 'main'), JSON.stringify({ sessionId: DEAD, cwd: path.join(w.home, 'p'), transcript: f }));
  const r = w.run(['scan', '--json']);
  const rep = JSON.parse(r.out);
  assert.equal(rep.transcripts.live, 1);
  assert.equal(rep.items.filter((i) => i.kind === 'transcripts').length, 0);
  const d = w.run(['transcripts', '--older-than', '30', '--delete', '--json']);
  assert.equal(JSON.parse(d.out).skippedLive, 1);
  assert.ok(fs.existsSync(f));
});

test('list shows a file name with control characters escaped, never raw to the terminal', (t) => {
  const w = cliWorld('esc'); t.after(w.cleanup);
  w.settings({ bigFileBytes: 64 * 1024 });
  const name = 'big\u001b[2J\nffffffffffff  9.9G  fake item.bin';
  mkfile(path.join(w.tmp, 'x', name), 80 * 1024, 10, w.now);
  assert.equal(w.run(['scan']).code, 0);
  const r = w.run(['list']);
  assert.equal(r.code, 0, r.err);
  assert.ok(!r.out.includes('\u001b'), 'no raw escape');
  assert.ok(r.out.includes('big\\x1b[2J\\x0affff'), r.out);
  assert.equal(r.out.split('\n').filter((l) => /^ffffffffffff /.test(l)).length, 0, 'no forged item line');
});

test('a reader that closes the pipe early (list | head) ends the command quietly, exit 0', async () => {
  // The parent drops its end of stdout before the command writes a byte, so the
  // command's first write fails with EPIPE - what `huginn-cleanup list | head`
  // does once head has its lines. That is the reader's choice, not a failure:
  // no Node stack trace on stderr, and the command's own exit code.
  const { spawn } = require('node:child_process');
  const child = spawn(process.execPath, [CLI, '--help'], { stdio: ['ignore', 'pipe', 'pipe'] });
  child.stdout.destroy();
  let err = '';
  child.stderr.on('data', (b) => { err += b; });
  const code = await new Promise((resolve) => child.on('close', (c) => resolve(c)));
  assert.strictEqual(err, '', `stderr should be empty, got: ${err.slice(0, 300)}`);
  assert.strictEqual(code, 0);
});
