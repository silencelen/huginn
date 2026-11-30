'use strict';
// lib/children: the daemon's long-running children, each in a process group of
// its own, so a timeout, a stop or the daemon's own shutdown ends the WHOLE job
// (#43). Before this, execFile's timeout and child.kill() signalled one pid: the
// weekly ccusage is a chain (flock, nice, ionice, a node wrapper, the native
// binary), and killing the first left the rest reparented to PID 1, holding the
// host lock and gigabytes of memory.
//
// SAFETY: no daemon, no real ccusage, no real claude. Every process here is a
// `sh`/`sleep`/`node` stub this file starts, in a scratch dir, and the only pids
// it kills are ones it started (checked against their /proc start time). The
// test that hands the lib a record naming its own process runs it in a
// SACRIFICIAL harness in a process group of its own, so a broken guard kills the
// harness and not this test runner.

const { test, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const C = require('../lib/children');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-children-'));
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
/** Processes this file started itself, as [pid, start time], killed in after(). */
const mine = [];

after(() => {
  for (const [pid, start] of mine) {
    if (stat(pid) && stat(pid).start === start) { try { process.kill(pid, 'SIGKILL'); } catch { /* gone */ } }
  }
  fs.rmSync(tmp, { recursive: true, force: true });
});

/** /proc/<pid>/stat → {state, pgrp, start}, or null when there is no such process. */
function stat(pid) {
  try {
    const s = fs.readFileSync(`/proc/${pid}/stat`, 'utf8');
    const f = s.slice(s.lastIndexOf(')') + 2).split(' ');
    return { state: f[0], pgrp: Number(f[2]), start: f[19] };
  } catch { return null; }
}
/** Dead: no such process, a zombie nobody has reaped yet, or another process on the number. */
function gone(pid, start) {
  const s = stat(pid);
  return !s || s.state === 'Z' || (start != null && s.start !== start);
}
async function until(fn, ms, what) {
  const end = Date.now() + ms;
  while (Date.now() < end) { if (await fn()) return; await wait(50); }
  throw new Error(`timed out after ${ms} ms waiting for ${what}`);
}
function readPid(file) { return Number(fs.readFileSync(file, 'utf8').trim()); }
async function pidFrom(file) {
  await until(() => fs.existsSync(file) && fs.readFileSync(file, 'utf8').trim() !== '', 5000, path.basename(file));
  const pid = readPid(file);
  const s = stat(pid);
  if (s) mine.push([pid, s.start]);
  return { pid, start: s && s.start };
}
let n = 0;
function scratch() { n += 1; const d = path.join(tmp, `case-${n}`); fs.mkdirSync(d); return d; }
/** A `sleep 600` this test owns, in a group of its own (pgid = its pid), like a recorded job's leader. */
function ownSleep() {
  const p = spawn('sleep', ['600'], { detached: true, stdio: 'ignore' });
  const s = stat(p.pid);
  mine.push([p.pid, s.start]);
  return { pid: p.pid, start: s.start, proc: p };
}
// A shell job that forks a grandchild (written to gc), notes its own pid (c),
// and waits: the shape of ccusage's wrapper and the native binary it starts.
const HANG = (d, trapTerm = false) => `${trapTerm ? "trap '' TERM; " : ''}echo $$ > ${d}/c; sleep 600 & echo $! > ${d}/gc; wait`;

test('a timeout ends the whole group: the child AND the grandchild it forked', async () => {
  const d = scratch();
  const kids = C.create({ file: path.join(d, 'children.json') });
  // Two seconds: room for a loaded host to fork the grandchild before the timeout.
  const t0 = Date.now();
  const pending = kids.exec('sh', ['-c', HANG(d)], { what: 'ccusage', timeout: 2000 });
  const c = await pidFrom(path.join(d, 'c'));
  const gc = await pidFrom(path.join(d, 'gc'));
  assert.equal(stat(gc.pid).pgrp, stat(c.pid).pgrp, 'precondition: the grandchild is in the job\'s group');
  assert.notEqual(stat(c.pid).pgrp, stat(process.pid).pgrp, 'the job is NOT in the daemon\'s group');
  const r = await pending;
  assert.ok(Date.now() - t0 >= 1950, 'it ran until its timeout');
  assert.ok(r.err, 'a timed-out job is an error');
  assert.equal(r.err.killed, true, 'killed, as execFile says it for a timeout');
  assert.equal(r.err.signal, 'SIGTERM');
  assert.equal(r.err.code, null, 'no exit code: never mistaken for flock\'s busy 75');
  await until(() => gone(c.pid, c.start) && gone(gc.pid, gc.start), 3000, 'the child and the grandchild to be gone');
  // The stop notices the empty group on its next poll, then drops the record.
  await until(() => kids.list().length === 0, 1000, 'the record to be dropped');
});

test('a member that ignores SIGTERM is SIGKILLed once the grace is over', async () => {
  const d = scratch();
  const kids = C.create({ file: path.join(d, 'children.json'), graceMs: 600 });
  const t0 = Date.now();
  const pending = kids.exec('sh', ['-c', HANG(d, true)], { what: 'stubborn', timeout: 1500 });
  const c = await pidFrom(path.join(d, 'c'));
  const gc = await pidFrom(path.join(d, 'gc'));
  const r = await pending;
  assert.equal(r.err.killed, true);
  assert.equal(r.err.signal, 'SIGKILL', 'SIGTERM was ignored, so it took SIGKILL');
  assert.ok(Date.now() - t0 >= 1500 + 600 - 50, 'SIGKILL came at the timeout plus the grace, not before');
  await until(() => gone(c.pid, c.start) && gone(gc.pid, gc.start), 3000, 'both to be gone');
});

test('stop() ends a streamed job\'s whole group (the cleanup CLI\'s shape: node, then its tools)', async () => {
  const d = scratch();
  const stub = path.join(d, 'stub.js');
  fs.writeFileSync(stub, `const fs = require('fs'); const { spawn } = require('child_process');
fs.writeFileSync(${JSON.stringify(path.join(d, 'c'))}, String(process.pid));
const g = spawn('sleep', ['600'], { stdio: 'ignore' });
fs.writeFileSync(${JSON.stringify(path.join(d, 'gc'))}, String(g.pid));
setInterval(() => {}, 1000);
`);
  const kids = C.create({ file: path.join(d, 'children.json') });
  const child = kids.spawn(process.execPath, [stub], { what: 'cleanup scan', stdio: ['ignore', 'pipe', 'pipe'] });
  const closed = new Promise((r) => child.on('close', (code, sig) => r({ code, sig })));
  const c = await pidFrom(path.join(d, 'c'));
  const gc = await pidFrom(path.join(d, 'gc'));
  assert.equal(child.pid, c.pid);
  assert.equal(kids.list().length, 1);
  await kids.stop(child, 'test');
  assert.equal((await closed).sig, 'SIGTERM');
  await until(() => gone(c.pid, c.start) && gone(gc.pid, gc.start), 3000, 'the CLI and its tool to be gone');
  assert.deepEqual(kids.list(), []);
});

test('a job is recorded in the file while it runs; one that exits normally leaves nothing in the set or the file', async () => {
  const d = scratch();
  const file = path.join(d, 'children.json');
  const kids = C.create({ file });
  const child = kids.spawn('sh', ['-c', 'read x; echo "$x"'], { what: 'echo', stdio: ['pipe', 'pipe', 'pipe'] });
  const exited = new Promise((r) => child.on('exit', (code) => r(code)));
  const rec = JSON.parse(fs.readFileSync(file, 'utf8'));
  assert.equal(rec.daemon.pid, process.pid);
  assert.equal(rec.children.length, 1);
  assert.equal(rec.children[0].pid, child.pid);
  assert.equal(rec.children[0].what, 'echo');
  assert.equal(rec.children[0].procStart, stat(child.pid).start, 'the leader\'s /proc start time');
  assert.equal(rec.children[0].boot, fs.readFileSync('/proc/sys/kernel/random/boot_id', 'utf8').trim());
  assert.equal(kids.list().length, 1);
  child.stdin.end('hi\n');
  assert.equal(await exited, 0);
  await until(() => kids.list().length === 0, 2000, 'the record to be dropped');
  const left = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')).children : [];
  assert.deepEqual(left, [], 'nothing recorded once the job is over');
  // exec() the same: a child that exits 0 leaves nothing either.
  const r = await kids.exec('sh', ['-c', 'echo ok'], { what: 'quick', timeout: 5000 });
  assert.equal(r.err, null);
  assert.equal(r.stdout, 'ok\n');
  assert.deepEqual(kids.list(), []);
  assert.ok(!fs.existsSync(file) || JSON.parse(fs.readFileSync(file, 'utf8')).children.length === 0);
});

test('a job whose leader exits leaves no member behind (reapOnExit), unless told the leftovers are not its business', async () => {
  const d = scratch();
  const kids = C.create({ file: path.join(d, 'children.json') });
  // The leader exits at once; its background grandchild keeps running with the pipe closed.
  const r = await kids.exec('sh', ['-c', `sleep 600 >/dev/null 2>&1 & echo $! > ${d}/gc`], { what: 'leaky', timeout: 5000 });
  assert.equal(r.err, null);
  const gc = await pidFrom(path.join(d, 'gc'));
  await until(() => gone(gc.pid, gc.start), 3000, 'the leftover to be stopped with its job');
  await until(() => kids.list().length === 0, 2000, 'the record to be dropped');
  // A chat run is the exception: what Claude Code leaves running after a turn
  // that ENDED is not ours to judge. Its record goes with its leader.
  const d2 = scratch();
  const child = kids.spawn('sh', ['-c', `sleep 600 >/dev/null 2>&1 & echo $! > ${d2}/gc`], { what: 'chat', stdio: 'ignore', reapOnExit: false });
  await new Promise((res) => child.on('exit', res));
  const gc2 = await pidFrom(path.join(d2, 'gc'));
  await until(() => kids.list().length === 0, 2000, 'the chat record to be dropped');
  await wait(300);
  assert.ok(!gone(gc2.pid, gc2.start), 'a finished chat run\'s leftover is left alone');
});

test('reapPrevious: a group the previous run left is killed; a pid whose start time differs, or from another boot, is not', async () => {
  const d = scratch();
  const file = path.join(d, 'children.json');
  const boot = fs.readFileSync('/proc/sys/kernel/random/boot_id', 'utf8').trim();
  const left = ownSleep();          // the previous daemon's job, still running
  const reused = ownSleep();        // an unrelated process now on a recorded pid
  const otherBoot = ownSleep();     // same pid and start time, but recorded in another boot
  fs.writeFileSync(file, JSON.stringify({
    v: 1,
    daemon: { pid: 2147483646, procStart: '1' },  // the daemon that wrote it is gone
    children: [
      { pid: left.pid, procStart: left.start, boot, what: 'ccusage', startedAt: Date.now() - 60_000 },
      { pid: reused.pid, procStart: String(Number(reused.start) - 1), boot, what: 'ccusage', startedAt: 1 },
      { pid: otherBoot.pid, procStart: otherBoot.start, boot: '00000000-0000-4000-8000-000000000000', what: 'chat', startedAt: 1 },
    ],
  }));
  const logs = [];
  const kids = C.create({ file, log: (m) => logs.push(m) });
  const r = await kids.reapPrevious();
  await until(() => gone(left.pid, left.start), 3000, 'the previous run\'s job to be gone');
  assert.equal(r.stopped, 1);
  assert.equal(r.skipped, 2);
  await wait(300);
  assert.ok(!gone(reused.pid, reused.start), 'a reused pid (start time differs) is never signalled');
  assert.ok(!gone(otherBoot.pid, otherBoot.start), 'a record from another boot is never signalled');
  assert.ok(logs.some((m) => /ccusage/.test(m)), `the stop is logged with what it was: ${logs.join(' | ')}`);
  const after_ = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')).children : [];
  assert.deepEqual(after_, [], 'the file is cleared');
});

test('reapPrevious leaves a RUNNING daemon\'s jobs alone (two daemons, one data dir)', async () => {
  const d = scratch();
  const file = path.join(d, 'children.json');
  const boot = fs.readFileSync('/proc/sys/kernel/random/boot_id', 'utf8').trim();
  const owner = ownSleep();
  const job = ownSleep();
  fs.writeFileSync(file, JSON.stringify({
    v: 1,
    daemon: { pid: owner.pid, procStart: owner.start },
    children: [{ pid: job.pid, procStart: job.start, boot, what: 'chat x', startedAt: 1 }],
  }));
  const kids = C.create({ file });
  const r = await kids.reapPrevious();
  assert.equal(r.stopped, 0);
  await wait(300);
  assert.ok(!gone(job.pid, job.start), 'a live daemon\'s job is not this daemon\'s to stop');
});

test('reapPrevious never signals its own process or its own group, whatever the file says', async () => {
  const d = scratch();
  const harness = path.join(d, 'harness.js');
  // The harness forges a record naming ITSELF (pid, start time, boot) and its
  // group, then reaps. A broken guard would SIGTERM the harness, not this runner.
  fs.writeFileSync(harness, `'use strict';
const fs = require('fs');
const C = require(${JSON.stringify(path.join(__dirname, '..', 'lib', 'children'))});
const s = fs.readFileSync('/proc/self/stat', 'utf8');
const f = s.slice(s.lastIndexOf(')') + 2).split(' ');
const boot = fs.readFileSync('/proc/sys/kernel/random/boot_id', 'utf8').trim();
const file = ${JSON.stringify(path.join(d, 'children.json'))};
fs.writeFileSync(file, JSON.stringify({ v: 1, daemon: { pid: 2147483646, procStart: '1' },
  children: [{ pid: process.pid, procStart: f[19], boot, what: 'self', startedAt: 1 }] }));
const kids = C.create({ file });
kids.reapPrevious().then((r) => setTimeout(() => { process.stdout.write('alive ' + r.stopped); process.exit(0); }, 400));
`);
  const h = spawn(process.execPath, [harness], { detached: true, stdio: ['ignore', 'pipe', 'pipe'] });
  let out = '';
  h.stdout.on('data', (b) => { out += b; });
  const [code, sig] = await new Promise((r) => h.on('close', (c, s) => r([c, s])));
  assert.equal(sig, null, 'the harness was signalled by its own reap');
  assert.equal(code, 0);
  assert.equal(out, 'alive 0');
});

test('a corrupt record is an empty one; a record that cannot be written never stops a job from starting', async () => {
  const d = scratch();
  const file = path.join(d, 'children.json');
  fs.writeFileSync(file, '{"v":1,"children":[{"pid":');
  const logs = [];
  const kids = C.create({ file, log: (m) => logs.push(m) });
  const r = await kids.reapPrevious();
  assert.deepEqual(r, { stopped: 0, skipped: 0 });
  // A data dir that cannot hold the file (a FILE where the directory should be).
  fs.writeFileSync(path.join(d, 'blocker'), 'x');
  const stuck = C.create({ file: path.join(d, 'blocker', 'children.json'), log: (m) => logs.push(m) });
  const ok = await stuck.exec('sh', ['-c', 'echo fine'], { what: 'x', timeout: 5000 });
  assert.equal(ok.err, null);
  assert.equal(ok.stdout, 'fine\n');
  assert.ok(logs.some((m) => /could not record/.test(m)), `the failed write is logged: ${logs.join(' | ')}`);
});

test('the group signaller refuses 0, 1, negatives and non-integers (kill(-1) is every process)', () => {
  // Signal 0 only: even a broken guard sends nothing.
  for (const bad of [0, 1, -1, -5, 1.5, NaN, '12', null, undefined]) {
    assert.equal(C.signalGroup(bad, 0), false, String(bad));
  }
});

test('stopAll stops every group; killAllSync SIGKILLs what is still recorded', async () => {
  const d = scratch();
  const kids = C.create({ file: path.join(d, 'children.json'), graceMs: 60_000 });
  const a = kids.spawn('sh', ['-c', `echo $$ > ${d}/a; sleep 600 & echo $! > ${d}/ag; wait`], { what: 'a', stdio: 'ignore' });
  const b = kids.spawn('sh', ['-c', `echo $$ > ${d}/b; sleep 600 & echo $! > ${d}/bg; wait`], { what: 'b', stdio: 'ignore' });
  const pa = await pidFrom(path.join(d, 'a')); const pag = await pidFrom(path.join(d, 'ag'));
  const pb = await pidFrom(path.join(d, 'b')); const pbg = await pidFrom(path.join(d, 'bg'));
  assert.equal(a.pid, pa.pid); assert.equal(b.pid, pb.pid);
  assert.equal(kids.size, 2);
  await kids.stopAll('shutdown');
  for (const p of [pa, pag, pb, pbg]) assert.ok(gone(p.pid, p.start), `pid ${p.pid} outlived stopAll`);
  // The exit handler's last resort: synchronous, SIGKILL, no grace.
  const s = kids.spawn('sh', ['-c', `${"trap '' TERM; "}echo $$ > ${d}/s; sleep 600 & echo $! > ${d}/sg; wait`], { what: 's', stdio: 'ignore' });
  const ps = await pidFrom(path.join(d, 's')); const psg = await pidFrom(path.join(d, 'sg'));
  assert.equal(s.pid, ps.pid);
  assert.equal(kids.killAllSync(), 1);
  await until(() => gone(ps.pid, ps.start) && gone(psg.pid, psg.start), 3000, 'the SIGKILLed group to be gone');
});

test('exec gives back what run() callers read: exit code, stderr, stdin, a missing binary, maxBuffer', async () => {
  const d = scratch();
  const kids = C.create({ file: path.join(d, 'children.json') });
  const failed = await kids.exec('sh', ['-c', 'echo oops >&2; exit 3'], { what: 'x', timeout: 5000 });
  assert.equal(failed.err.code, 3);
  assert.equal(failed.err.killed, false);
  assert.equal(failed.err.signal, null);
  assert.equal(failed.stderr, 'oops\n');
  const busy = await kids.exec('sh', ['-c', 'exit 75'], { what: 'x', timeout: 5000 });
  assert.equal(busy.err.code, 75, 'flock\'s busy exit reaches the caller as the code');
  const echoed = await kids.exec('cat', [], { what: 'x', timeout: 5000, input: 'on stdin, never in argv' });
  assert.equal(echoed.err, null);
  assert.equal(echoed.stdout, 'on stdin, never in argv');
  const missing = await kids.exec(path.join(d, 'no-such-binary'), [], { what: 'x', timeout: 5000 });
  assert.equal(missing.err.code, 'ENOENT');
  assert.deepEqual(kids.list(), [], 'a spawn that never started is never recorded');
  const big = await kids.exec('sh', ['-c', `echo $$ > ${d}/big; while :; do echo xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx; done`], { what: 'x', timeout: 10_000, maxBuffer: 4096 });
  assert.equal(big.err.code, 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER');
  const pbig = readPid(path.join(d, 'big'));
  await until(() => gone(pbig), 3000, 'the overflowing job to be gone');
  await until(() => kids.list().length === 0, 1000, 'the record to be dropped');
});
