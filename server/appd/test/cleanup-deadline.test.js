'use strict';
// The nightly storage run on a busy machine (#95): one time limit for cleaning
// and scan together, a report also when it is stopped, and a run missed while
// the machine was off waits until the sessions are back and the disks are calm.
//
// SAFETY: as test/cleanup-cli.test.js. Every root is in a temp-dir world, PATH
// holds nothing but this file's stub tools, nothing binds a port.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');
const cleanup = require('../lib/cleanup');
const { budget } = require('./load-budget');
const { world, mkfile, ageTree, UID } = require('./cleanup-world');

const CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');
const id = (n) => `aaaaaaaa-bbbb-4ccc-8ddd-${String(n).padStart(12, '0')}`;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, what, ms = budget(20_000)) {
  for (const by = Date.now() + ms; Date.now() < by; await wait(25)) if (fn()) return;
  assert.fail(`never came: ${what}`);
}

/** An old scratch folder of an ended session, for the first of the safe rules. */
function scratch(w, n, files = 1) {
  const d = path.join(w.tmp, `claude-${UID}`, '-p', id(n));
  for (let i = 0; i < files; i++) mkfile(path.join(d, `f${i}`), 5000, 30, w.now);
  fs.chmodSync(path.join(w.tmp, `claude-${UID}`), 0o700);
  ageTree(d, 30, w.now);
  return d;
}

function cli(w, args, env = {}) {
  const bin = path.join(w.root, 'stubbin'); const proc = path.join(w.root, 'proc');
  for (const d of [bin, proc, path.join(w.root, 'state')]) fs.mkdirSync(d, { recursive: true });
  const child = spawn(process.execPath, [CLI, ...args], {
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      PATH: bin, HUGINN_CLEANUP_HOME: w.home, HUGINN_CLEANUP_TMP_DIRS: `${w.tmp}:${w.vartmp}`, HUGINN_CLEANUP_LOG_DIR: w.log,
      HUGINN_CLEANUP_COREDUMP_DIR: w.coredump, HUGINN_CLEANUP_PROC_DIR: proc, HUGINN_CLEANUP_NO_UNIT: '1',
      HUGINN_APPD_DATA: w.dataDir, HUGINN_APPD_STATE_DIR: path.join(w.root, 'state'),
      HUGINN_APPD_IO_PRESSURE_FILE: path.join(w.root, 'io.pressure'), HUGINN_CLEANUP_CALM_CHECK_MS: '50', ...env,
    },
  });
  const r = { child, out: '', err: '', code: undefined };
  child.stdout.on('data', (b) => { r.out += b; });
  child.stderr.on('data', (b) => { r.err += b; });
  r.done = new Promise((res) => child.on('close', (code, signal) => { r.code = code ?? signal; res(r); }));
  return r;
}
const report = (w) => { try { return JSON.parse(fs.readFileSync(path.join(w.dataDir, 'cleanup', 'report.json'), 'utf8')); } catch { return null; } };
const io = (w, v) => fs.writeFileSync(path.join(w.root, 'io.pressure'), `some avg10=${v} avg60=${v} avg300=0.00 total=1\n`);
const upFor = (w, s) => { fs.mkdirSync(path.join(w.root, 'proc'), { recursive: true }); fs.writeFileSync(path.join(w.root, 'proc', 'uptime'), `${s} 1.00\n`); };
const restoring = (w, run) => fs.writeFileSync(path.join(w.dataDir, 'lost-restore.json'), JSON.stringify({ v: 1, run }));

test('one limit for cleaning and scan together, and the scan keeps a part of it', async (t) => {
  const w = world('one-limit'); t.after(w.cleanup);
  for (let i = 0; i < 40; i++) scratch(w, i, 20);
  for (let i = 0; i < 400; i++) mkfile(path.join(w.home, 'many', `d${i}`, 'f'), 100);
  let tick = w.now;
  const r = await cleanup.run(w.ctx({ now: () => (tick += 1000), settings: { budgetMs: 400_000 } }));
  assert.ok(r.durationMs <= 480_000, `took ${r.durationMs / 1000} s of 400`);
  const cleaning = r.phasesMs.scratchpads; const scan = r.durationMs - cleaning;
  assert.ok(cleaning <= 220_000, `cleaning: ${cleaning}`);
  assert.ok(scan >= 150_000, `scan: ${scan}`);
  assert.ok(r.auto.freedBytes > 0);
  assert.ok(r.errors.some((e) => /^The automatic cleaning stopped after 200 s; the rest waits for the next run\.$/.test(e)), r.errors.join('\n'));
});

test('out of time in the middle of looking at a folder: it is left, not taken for an old one', async (t) => {
  for (const s of [10, 20, 30, 45, 60, 80]) {
    const w = world(`half-seen-${s}`); t.after(w.cleanup);
    const d = path.join(w.home, '.claude', 'debug', 'run');
    for (let i = 0; i < 30; i++) mkfile(path.join(d, `f${i}`), 10, 90, w.now);
    mkfile(path.join(d, 'sub', 'new'), 10, 0, w.now);   // written today, and seen last
    const old = new Date(w.now - 90 * 86_400_000);
    for (const p of [path.join(d, 'sub'), d, path.dirname(d)]) fs.utimesSync(p, old, old);
    let tick = w.now;
    await cleanup.run(w.ctx({ now: () => (tick += 1000), settings: { budgetMs: s * 1000 } }));
    assert.ok(fs.existsSync(path.join(d, 'sub', 'new')), `with ${s} s`);
  }
});

test('stopped by SIGTERM, also twice: it says and stores what it did', async (t) => {
  const w = world('sigterm'); t.after(w.cleanup);
  const gone = scratch(w, 1);
  mkfile(path.join(w.home, 'x', 'y'), 100);
  const called = path.join(w.root, 'called');
  fs.mkdirSync(path.join(w.root, 'stubbin'), { recursive: true });
  fs.writeFileSync(path.join(w.root, 'stubbin', 'go'), `#!/bin/sh\necho x > '${called}'\n/bin/sleep 2\n`, { mode: 0o755 });
  const r = cli(w, ['run']);
  await until(() => fs.existsSync(called), 'the second rule');
  r.child.kill('SIGTERM'); await wait(100); r.child.kill('SIGTERM');
  await r.done;
  assert.equal(r.code, 0, r.err);
  assert.ok(!fs.existsSync(gone));
  assert.match(r.out, /Cleaned automatically: [1-9]/);
  assert.match(r.out, /Note: The run was stopped before it was done\. The next one does the rest\./);
  const s = report(w);
  assert.equal(s.auto.actions[0].rule, 'scratchpads');
  assert.ok(s.errors.some((e) => /not checked: .*large files/.test(e)), s.errors.join('\n'));
});

test('soon after a start: it waits for the restore and for calm disks', async (t) => {
  const w = world('calm'); t.after(w.cleanup);
  upFor(w, 599.5); io(w, '3.00'); restoring(w, { reason: 'reboot', names: ['a'] });
  const r = cli(w, ['run', '--when-calm', '60']);
  await wait(1500);
  assert.equal(report(w), null, 'not beside the restore');
  io(w, '72.00'); restoring(w, null);
  await wait(500);
  assert.equal(report(w), null, 'not on busy disks');
  io(w, '4.00');
  await r.done;
  assert.equal(r.code, 0, r.err);
  assert.ok(report(w));
});

test('disks that stay busy after a start: left for the next night, and that is no failure', async (t) => {
  const w = world('busy'); t.after(w.cleanup);
  upFor(w, 4000); io(w, '72.00');
  const r = await cli(w, ['run', '--when-calm', '1']).done;
  assert.equal(r.code, 0, r.err);
  assert.equal(report(w), null);
  assert.match(r.out, /^The server started a short while ago and its disks are still busy, so nothing was cleaned\. The next night's run does it\.$/m);
});

test('stopped while it waits: it ends at once', async (t) => {
  const w = world('wait-stop'); t.after(w.cleanup);
  upFor(w, 100); io(w, '1.00');
  const r = cli(w, ['run', '--when-calm', '600']);
  await wait(1000);
  assert.equal(r.code, undefined, 'the first ten minutes belong to the start');
  r.child.kill('SIGTERM');
  await r.done;
  assert.equal(r.code, 0, r.err);
  assert.equal(report(w), null);
});

test('an ordinary night, or nothing to read there: no wait', async (t) => {
  for (const [tag, up, state] of [['night', 200_000, '{"run":{"reason":"x"}}'], ['nouptime', null, 'garbage'], ['odd', 'x', '[]']]) {
    const w = world(`w-${tag}`); t.after(w.cleanup);
    if (up !== null) upFor(w, up);
    io(w, '72.00'); fs.writeFileSync(path.join(w.dataDir, 'lost-restore.json'), state);
    const r = await cli(w, ['run', '--when-calm', '600']).done;
    assert.equal(r.code, 0, r.err);
    assert.ok(report(w), tag);
  }
  const w = world('w-usage'); t.after(w.cleanup);
  for (const bad of [['run', '--when-calm'], ['run', '--when-calm', 'x'], ['scan', '--when-calm', '5']]) assert.equal((await cli(w, bad).done).code, 2, bad.join(' '));
});

test('the unit leaves room for the wait and the run', () => {
  const unit = fs.readFileSync(path.join(__dirname, '..', '..', 'systemd', 'huginn-cleanup.service'), 'utf8');
  const [, b, calm] = /^ExecStart=\S+ run --budget (\d+) --when-calm (\d+)$/m.exec(unit);
  const [, h] = /^TimeoutStartSec=(\d+)h$/m.exec(unit);
  assert.ok(Number(h) * 3600 >= Number(b) + Number(calm) + 1800);
});
