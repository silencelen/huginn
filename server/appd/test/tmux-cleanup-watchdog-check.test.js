'use strict';
// Hostile checks of endWithThisProcess() in tmux-cleanup.js, the watchdog that
// outlives a test file's process: once that process is gone, however it went,
// it SIGKILLs the children handed to it and stops the tmux servers on that
// pid's sockets. The release gate runs the suite as root, so what it can
// signal or remove is the point of this file.
//
// SAFETY: every process signalled here is one this file started (`sleep`s and
// private tmux servers on scratch sockets), by exact pid, with its start time
// checked first. Each stand-in test file runs with TMUX_TMPDIR on a scratch
// directory, so its watchdog never reads the user's own tmux directory. Pids
// that must never be signalled (1 among them) are handed only to a DRY-RUN
// watchdog: the stand-in puts shell functions named kill, tmux and rm in front
// of the watchdog's script (a function shadows the builtin `kill`, which a
// binary on PATH cannot), and registers none of them when it could not.
// The stand-in finds the watchdog as the helper's detached `sh -c <script>`
// spawn; the reused-pid case writes a `<pid> <start>` record to its stdin.

const { test } = require('node:test');
const assert = require('node:assert');
const { spawn, spawnSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');

const HELPER = require.resolve('./tmux-cleanup');
const OTHER = String(process.pid); // a live process that is not the stand-in
const NO_TMUX = { ...process.env };
delete NO_TMUX.TMUX;
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });

/** [pid]'s start time, or null once it is gone or a zombie. */
function startOf(pid) {
  try {
    const f = fs.readFileSync(`/proc/${pid}/stat`, 'utf8').replace(/^.*\) /, '').split(' ');
    return f[0] === 'Z' || f[0] === 'X' ? null : f[19];
  } catch { return null; }
}
/** [p] ({pid, start}) still runs: the same pid with the same start time. */
const alive = (p) => Boolean(p && p.pid > 1 && p.start && startOf(p.pid) === p.start);
/** SIGKILL a process this file started, by exact pid, while its start time still matches. */
function stop(p) { if (alive(p)) { try { process.kill(p.pid, 'SIGKILL'); } catch { /* gone */ } } }
async function until(cond, ms) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (cond()) return true;
    await wait(50);
  }
  return cond();
}
function tmux(args) {
  return spawnSync('tmux', args, { env: NO_TMUX, encoding: 'utf8', timeout: 10000 });
}

/** A scratch root; its tmux-<uid> directory stands in for the user's tmux directory. */
function scratch() {
  const base = os.tmpdir().length > 40 ? '/tmp' : os.tmpdir(); // socket paths must stay short
  const root = fs.mkdtempSync(path.join(base, 'appd-wdck-'));
  const dir = path.join(root, `tmux-${process.getuid()}`);
  fs.mkdirSync(dir, { mode: 0o700 });
  fs.mkdirSync(path.join(root, 'bin'));
  fs.writeFileSync(path.join(root, 'bin', 'kill'), '#!/bin/sh\necho "kill $*" >> "$WD_DRY"\n', { mode: 0o755 });
  return { root, dir, dry: path.join(root, 'dry.log') };
}

/** The pids a dry-run watchdog would have signalled, from its log. */
function wouldKill(s) {
  let text = '';
  try { text = fs.readFileSync(s.dry, 'utf8'); } catch { /* nothing logged */ }
  return text.split('\n').filter((l) => /^kill\b/.test(l)).map((l) => l.trim().split(/\s+/).pop());
}

// The stand-in test file, run as `node -e`, so it is self-contained. It hands
// children to endWithThisProcess() as plan says, prints what it started as one
// JSON line, then exits, throws, or waits to be signalled.
function fixtureMain() {
  const fs = require('node:fs');
  const net = require('node:net');
  const cp = require('node:child_process');
  const plan = JSON.parse(process.env.WD_PLAN);
  const out = { pid: process.pid, wd: null, injected: false, kids: [], free: null, wrong: null, exited: null, tmux: null };
  const startOf = (pid) => {
    try { return fs.readFileSync(`/proc/${pid}/stat`, 'utf8').replace(/^.*\) /, '').split(' ')[19] || null; } catch { return null; }
  };
  const realSpawn = cp.spawn;
  let wd = null;
  cp.spawn = function (cmd, args, opts) {
    const i = Array.isArray(args) ? args.indexOf('-c') : -1;
    if (wd || !opts || !opts.detached || i < 0) return realSpawn.apply(this, arguments);
    const a = args.slice();
    if (plan.dry && !/\/kill\b/.test(a[i + 1])) {
      a[i + 1] = 'kill() { echo "kill $*" >> "$WD_DRY"; }\ntmux() { echo "tmux $*" >> "$WD_DRY"; }\n'
        + 'rm() { echo "rm $*" >> "$WD_DRY"; }\n' + a[i + 1];
      out.injected = true;
    }
    wd = realSpawn.call(this, cmd, a, opts);
    out.wd = { pid: wd.pid, start: startOf(wd.pid) };
    return wd;
  };
  const { endWithThisProcess, socketDir } = require(plan.helper);
  const dir = socketDir();
  const env = { ...process.env };
  delete env.TMUX;
  const own = (name) => name.split('{pid}').join(String(process.pid));
  const rec = (c) => ({ pid: c.pid, start: startOf(c.pid) });
  // Started the way the daemons are: stdio on a file whose fd is closed at once.
  const daemonLike = () => {
    const fd = fs.openSync(plan.log, 'a');
    const c = cp.spawn('sleep', ['600'], { stdio: ['ignore', fd, fd] });
    fs.closeSync(fd);
    return c;
  };
  const done = (code) => {
    process.stdout.write(`${JSON.stringify(out)}\n`);
    if (code !== undefined) process.exit(code);
  };
  (async () => {
    for (let k = 0; k < (plan.kids || 0); k++) {
      const c = daemonLike();
      endWithThisProcess(c);
      out.kids.push(rec(c));
    }
    if (plan.dry && !out.injected) return done(3); // a watchdog that would act gets no bad pid
    if (plan.bogus) {
      for (const pid of [undefined, null, NaN, 0, -0, -1, 1, '0', '-1']) endWithThisProcess({ pid });
      endWithThisProcess(null);
      endWithThisProcess({});
    }
    if (plan.records) {
      // Records written straight into the watchdog's stdin, as only a bug could
      // write them (dry runs only): none may reach a kill.
      const w = daemonLike();
      out.wrong = rec(w);
      const fill = (t) => t.split('{start1}').join(String(startOf(1))).split('{wx}').join(w.pid.toString(16))
        .split('{ws}').join(String(out.wrong.start)).split('{w}').join(String(w.pid));
      for (const t of plan.records) wd.stdin.write(`${fill(t)}\n`);
    }
    if (plan.strangers) {
      // Pids that are not this process's children (dry runs only): its parent,
      // itself, one its parent started, and an orphaned grandchild.
      const g = cp.spawnSync('/bin/sh', ['-c', 'sleep 600 >/dev/null 2>&1 & echo $!'], { encoding: 'utf8' });
      const orphan = Number(String(g.stdout).trim());
      out.others = [{ pid: orphan, start: startOf(orphan) }];
      for (const pid of [process.ppid, process.pid, ...plan.strangers, orphan]) endWithThisProcess({ pid });
    }
    if (plan.ownKinds) {
      // Own children of other shapes: one detached in a session of its own, and
      // a shell that execs the real program in its place.
      const d = cp.spawn('sleep', ['600'], { stdio: 'ignore', detached: true });
      const e = cp.spawn('/bin/sh', ['-c', 'exec sleep 600'], { stdio: 'ignore' });
      for (const c of [d, e]) { endWithThisProcess(c); out.kids.push(rec(c)); }
    }
    if (plan.exited) {
      const c = daemonLike();
      endWithThisProcess(c);
      out.exited = rec(c);
      await new Promise((r) => { c.on('exit', r); c.kill('SIGKILL'); });
    }
    if (plan.wrong) {
      const c = daemonLike();
      out.wrong = rec(c);
      wd.stdin.write(`${c.pid} 1\n`); // the record a pid later reused by another process leaves
    }
    if (plan.free) out.free = rec(daemonLike());
    if (plan.tmux) {
      const sock = `${dir}/${own('huginn-wd-{pid}')}`;
      cp.spawnSync('tmux', ['-f', '/dev/null', '-S', sock, 'new-session', '-d', '-s', 'w', 'sleep 600'],
        { env, stdio: 'ignore', timeout: 10000 });
      const r = cp.spawnSync('tmux', ['-S', sock, 'display-message', '-p', '#{pid}'], { env, encoding: 'utf8', timeout: 10000 });
      const pid = Number(String(r.stdout).trim());
      out.tmux = { pid, start: startOf(pid), sock };
    }
    for (const n of plan.sockets || []) {
      await new Promise((r, j) => { const s = net.createServer(); s.on('error', j); s.listen(`${dir}/${own(n)}`, r); });
    }
    for (const n of plan.files || []) fs.writeFileSync(`${dir}/${own(n)}`, '');
    for (const n of plan.dirs || []) fs.mkdirSync(`${dir}/${own(n)}`);
    if (plan.link) fs.symlinkSync(plan.link, `${dir}/${own('huginn-link-{pid}')}`);
    if (plan.end === 'exit') return done(0);
    done();
    if (plan.end === 'throw') {
      setImmediate(() => { throw new Error('fixture: an uncaught exception'); });
    } else {
      // Waits to be signalled, but never outlives the test file that started
      // it: its stdin closes when that file's process is gone.
      process.stdin.on('end', () => process.exit(0));
      process.stdin.resume();
    }
    return undefined;
  })();
}

/** Start the stand-in with [plan]; resolves with what it reports it started. */
async function fixture(s, plan) {
  const env = {
    ...NO_TMUX,
    TMUX_TMPDIR: s.root,
    WD_DRY: s.dry,
    WD_PLAN: JSON.stringify({ helper: HELPER, log: path.join(s.root, 'out.log'), ...plan }),
  };
  if (plan.dry) env.PATH = `${path.join(s.root, 'bin')}:${process.env.PATH}`;
  if (plan.pathOnly) env.PATH = plan.pathOnly;
  const child = spawn(process.execPath, ['-e', `(${fixtureMain})()`], { env, stdio: ['pipe', 'pipe', 'pipe'] });
  let text = '';
  let errText = '';
  child.stderr.on('data', (d) => { errText += d; });
  const info = await new Promise((resolve) => {
    child.stdout.on('data', (d) => {
      text += d;
      if (text.includes('\n')) resolve(JSON.parse(text.slice(0, text.indexOf('\n'))));
    });
    child.on('close', () => resolve(null));
  });
  assert.ok(info, `the stand-in reported nothing: ${errText}`);
  const r = { child, info };
  assert.ok(info.wd && info.wd.start, `the stand-in never saw the watchdog start: ${errText}`);
  for (const k of info.kids) assert.ok(k.start, 'a handed-over child was running when handed over');
  return r;
}

/** Stop what a run left (only what it started, by exact pid) and remove the scratch root. */
async function tidy(s, runs, extra = []) {
  for (const r of runs) if (r.child.exitCode === null && r.child.signalCode === null) r.child.kill('SIGKILL');
  for (const r of runs) {
    const i = r.info;
    if (alive(i.tmux)) tmux(['-S', i.tmux.sock, 'kill-server']);
    for (const p of [...i.kids, i.free, i.wrong, i.exited, i.tmux, ...(i.others || [])]) stop(p);
    if (i.wd && !(await until(() => !alive(i.wd), 10000))) stop(i.wd);
  }
  for (const p of extra) stop(p);
  fs.rmSync(s.root, { recursive: true, force: true });
}

test('no pid of 1, 0, -1, NaN or none is ever signalled; only the handed-over child is', async () => {
  const s = scratch();
  const runs = [];
  try {
    const r = await fixture(s, { dry: true, kids: 1, bogus: true, end: 'exit' });
    runs.push(r);
    assert.ok(r.info.injected, 'the watchdog could not be dry-run, so no bad pid was handed to it');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    assert.deepEqual(wouldKill(s), [String(r.info.kids[0].pid)],
      `the watchdog, run as root, would signal: ${wouldKill(s).join(', ')}`);
  } finally { await tidy(s, runs); }
});

test('a child that has exited, or whose pid shows another start time, is never signalled', async () => {
  const s = scratch();
  const runs = [];
  try {
    const r = await fixture(s, { dry: true, kids: 1, exited: true, wrong: true, end: 'wait' });
    runs.push(r);
    assert.ok(r.info.injected, 'the watchdog could not be dry-run');
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    assert.deepEqual(wouldKill(s), [String(r.info.kids[0].pid)], 'only the live, matching child');
  } finally { await tidy(s, runs); }
});

test('however the file ends, its child, tmux server, socket and watchdog go; a child it kept does not', async () => {
  for (const end of ['exit', 'throw', 'SIGTERM', 'SIGKILL']) {
    const s = scratch();
    const runs = [];
    try {
      const r = await fixture(s, { kids: 1, free: true, tmux: true, end: end.startsWith('SIG') ? 'wait' : end });
      runs.push(r);
      const { kids, tmux: server, free, wd } = r.info;
      assert.ok(server && server.start, `${end}: the private tmux server started`);
      if (end.startsWith('SIG')) r.child.kill(end);
      // Every child here was started after the watchdog: one that held the
      // pipe's write end would keep the watchdog waiting for good.
      assert.ok(await until(() => !alive(wd), 20000), `${end}: the watchdog finished`);
      assert.ok(!alive(kids[0]), `${end}: the handed-over child is gone`);
      assert.ok(!alive(server), `${end}: the tmux server is gone`);
      assert.ok(!fs.existsSync(server.sock), `${end}: its socket file is gone`);
      assert.ok(alive(free), `${end}: a child that was not handed over still runs`);
    } finally { await tidy(s, runs); }
  }
});

test('a socket name that is a symlink is not followed to the server it points at', async () => {
  const s = scratch();
  const runs = [];
  const target = path.join(s.root, 'elsewhere', 'default');
  fs.mkdirSync(path.dirname(target));
  tmux(['-f', '/dev/null', '-S', target, 'new-session', '-d', '-s', 'w', 'sleep 600']);
  const tpid = Number(String(tmux(['-S', target, 'display-message', '-p', '#{pid}']).stdout).trim());
  const server = { pid: tpid, start: startOf(tpid) };
  try {
    assert.ok(server.start, 'the server the symlink points at started');
    const r = await fixture(s, { kids: 1, link: target, end: 'wait' });
    runs.push(r);
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    assert.ok(alive(server), 'the server behind huginn-link-<pid> still runs (cleanup() skips a symlink)');
  } finally {
    if (alive(server)) tmux(['-S', target, 'kill-server']);
    await tidy(s, runs, [server]);
  }
});

test('only sockets named huginn-<name>-<its pid> are stopped and removed', async () => {
  const s = scratch();
  const runs = [];
  const kept = ['default', `huginn-test-${OTHER}`, 'huginn-test-{pid}0', 'xhuginn-test-{pid}',
    'huginn-test-{pid}.old', 'huginn-a'];
  const gone = ['huginn-test-{pid}', 'huginn-a b*-{pid}'];
  try {
    const r = await fixture(s, { kids: 1, end: 'wait', sockets: [...kept, ...gone],
      files: ['huginn-file-{pid}'], dirs: ['huginn-dir-{pid}'] });
    runs.push(r);
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    const at = (n) => path.join(s.dir, n.split('{pid}').join(String(r.info.pid)));
    for (const n of [...kept, 'huginn-file-{pid}', 'huginn-dir-{pid}']) assert.ok(fs.existsSync(at(n)), `${n} is left alone`);
    for (const n of gone) assert.ok(!fs.existsSync(at(n)), `${n} is removed`);
  } finally { await tidy(s, runs); }
});

test('a server that never answers does not hold the watchdog, or the sockets after it, for good', async () => {
  const s = scratch();
  const runs = [];
  const held = [];
  let mute = null;
  try {
    const r = await fixture(s, { kids: 1, end: 'wait', sockets: ['huginn-zz-{pid}'] });
    runs.push(r);
    // Takes the connection and never replies, as a wedged server would.
    mute = net.createServer((c) => { held.push(c); c.on('error', () => {}); });
    await new Promise((res) => { mute.listen(path.join(s.dir, `huginn-hang-${r.info.pid}`), res); });
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished in spite of a mute server');
    assert.ok(!fs.existsSync(path.join(s.dir, `huginn-zz-${r.info.pid}`)), 'and removed the socket after it');
  } finally {
    for (const c of held) c.destroy();
    if (mute) mute.close();
    await tidy(s, runs);
  }
});

test('two files at once: each watchdog ends only its own file\'s children and sockets', async () => {
  const s = scratch();
  const runs = [];
  try {
    const p = await fixture(s, { kids: 1, end: 'wait', sockets: ['huginn-test-{pid}'] });
    runs.push(p);
    const q = await fixture(s, { kids: 1, end: 'wait', sockets: ['huginn-test-{pid}'] });
    runs.push(q);
    const sock = (r) => path.join(s.dir, `huginn-test-${r.info.pid}`);
    p.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(p.info.wd), 20000), 'the first watchdog finished');
    assert.ok(!alive(p.info.kids[0]) && !fs.existsSync(sock(p)), 'the first file\'s child and socket are gone');
    assert.ok(alive(q.info.kids[0]) && fs.existsSync(sock(q)) && alive(q.info.wd), 'the second file\'s are not');
    q.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(q.info.wd), 20000), 'the second watchdog finished');
    assert.ok(!alive(q.info.kids[0]) && !fs.existsSync(sock(q)), 'and took its own child and socket');
  } finally { await tidy(s, runs); }
});

test('a file that hands over a hundred children has every one ended', async () => {
  const s = scratch();
  const runs = [];
  try {
    const r = await fixture(s, { kids: 100, end: 'wait' });
    runs.push(r);
    r.child.kill('SIGTERM');
    assert.ok(await until(() => !alive(r.info.wd), 30000), 'the watchdog finished');
    const left = r.info.kids.filter(alive).map((k) => k.pid);
    assert.deepEqual(left, [], 'no handed-over child is left');
  } finally { await tidy(s, runs); }
});

// The shell keeps its own pid checks, and kill-server now runs under
// `timeout -s KILL 3`: neither may let a bad record through, and neither may
// leave a server running whose socket file was removed (nothing could find it).

test('a record with leading zeros, spaces, a huge number, a sign or a colon never reaches a kill', async () => {
  const s = scratch();
  const runs = [];
  try {
    const r = await fixture(s, { dry: true, kids: 1, end: 'wait', records: [
      '01 {start1}', '0001 {start1}', '  1 {start1}', '1\t{start1}', '1 {start1} -1:1', '', ':', '* *',
      '99999999999999999999 1', '18446744073709551617 1', '4294967297 1',
      '0{w} {ws}', '+{w} {ws}', '-{w} {ws}', '{w}.0 {ws}', '0x{wx} {ws}',
      '{w}:{ws} 0', '{w} {ws}:', '{w} {ws}:{ws}', '{w}:{ws}'] });
    runs.push(r);
    assert.ok(r.info.injected, 'the watchdog could not be dry-run');
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    assert.deepEqual(wouldKill(s), [String(r.info.kids[0].pid)], 'only the handed-over child');
  } finally { await tidy(s, runs); }
});

test('with no timeout on PATH a tmux server is still stopped, or its socket kept', async () => {
  const s = scratch();
  const runs = [];
  const bin = path.join(s.root, 'notimeout');
  fs.mkdirSync(bin);
  const found = String(spawnSync('/bin/sh', ['-c', 'for n in tmux sed cut rm sleep; do command -v "$n"; done'],
    { encoding: 'utf8' }).stdout).trim().split('\n');
  for (const p of found) fs.symlinkSync(p, path.join(bin, path.basename(p)));
  try {
    assert.equal(found.length, 5, `found: ${found.join(' ')}`);
    const r = await fixture(s, { kids: 1, tmux: true, end: 'wait', pathOnly: bin });
    runs.push(r);
    const { tmux: server, wd } = r.info;
    assert.ok(server && server.start, 'the private tmux server started');
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(wd), 20000), 'the watchdog finished');
    assert.ok(!alive(server) || fs.existsSync(server.sock), 'no server left running with its socket removed');
  } finally { await tidy(s, runs); }
});

test('a tmux server not scheduled for 3 s ends once it runs again, or keeps its socket', async () => {
  const s = scratch();
  const runs = [];
  let server = null;
  try {
    const r = await fixture(s, { kids: 1, tmux: true, end: 'wait' });
    runs.push(r);
    server = r.info.tmux;
    assert.ok(alive(server), 'the private tmux server started');
    process.kill(server.pid, 'SIGSTOP'); // as a loaded box leaves it
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    if (alive(server)) process.kill(server.pid, 'SIGCONT');
    await until(() => !alive(server), 5000);
    assert.ok(!alive(server) || fs.existsSync(server.sock), 'no server left running with its socket removed');
  } finally {
    if (alive(server)) process.kill(server.pid, 'SIGCONT');
    await tidy(s, runs);
  }
});

test('a pid that is not the file\'s own child is never signalled: its parent, itself, a stranger, an orphan', async () => {
  const s = scratch();
  const runs = [];
  const sib = spawn('sleep', ['600'], { stdio: 'ignore' });
  const stranger = { pid: sib.pid, start: startOf(sib.pid) };
  try {
    const r = await fixture(s, { dry: true, kids: 1, end: 'wait', strangers: [stranger.pid] });
    runs.push(r);
    assert.ok(r.info.injected, 'the watchdog could not be dry-run');
    assert.ok(r.info.others[0].start, 'the orphaned grandchild was running');
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    assert.deepEqual(wouldKill(s), [String(r.info.kids[0].pid)], 'only the file\'s own child');
  } finally { await tidy(s, runs, [stranger]); }
});

test('an own child started detached, or as sh -c exec, is still handed over and ended', async () => {
  const s = scratch();
  const runs = [];
  try {
    const r = await fixture(s, { kids: 1, ownKinds: true, end: 'wait' });
    runs.push(r);
    assert.equal(r.info.kids.length, 3, 'three own children');
    r.child.kill('SIGKILL');
    assert.ok(await until(() => !alive(r.info.wd), 20000), 'the watchdog finished');
    assert.deepEqual(r.info.kids.filter(alive).map((k) => k.pid), [], 'every own child is gone');
  } finally { await tidy(s, runs); }
});
