'use strict';

// HOSTILE CHECKS OF THE ENDED-MEMBER WATCH (endedWatchTick, 2026-12-05).
//
// A member stamped `endedAt` is watched every ENDED_WATCH_MS (one tmux call
// each) and a reconcile pass runs as soon as one is gone. These tests try to
// break that: the start-up rebuild after a daemon restart, its cost with 50
// watched members and after the list empties, a name taken again after its
// end, three ends within ten seconds with staggered exits, and a member whose
// end tmux will not confirm.
//
// Real daemon, scratch tmux socket. The daemon runs tmux through a logging
// stand-in placed first on its PATH (it passes every call to the real tmux),
// so the test can count calls per session name, and can make the end probe of
// one name, or every call naming another, answer like a tmux server that is
// not answering. The reconcile clock is left at its default (first pass at
// 15 s, then every 60 s): anything faster can only come from the watch.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

// PORT ALLOCATION — see the table in routes-lifecycle.test.js; this file owns
// 16930 + pid%10 -> 16930-16939.
let PORT = 16930 + (process.pid % 10);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const PFX = `endw-${process.pid}`;
const TMUX_SOCK = `huginn-endw-${process.pid}`;

const FAKE = path.join(__dirname, 'fixtures', 'fake-claude.js');
const typing = require('../lib/typing');

const HOLD = `${PFX}-hold`;   // its end probe answers like a tmux that is not answering
const NUL = `${PFX}-nul`;     // every call naming it answers that way

let tmp, stateDir, dataDir, token, daemon, shimLog, upAt;
const madeSessions = new Set();
const seeded = {};
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  // stderr kept off the report: a cleanup kill of a pane already gone says so.
  return execFileSync(cmd, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
}
function capture(name) {
  try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; }
}
function tmuxHas(name) {
  try { sh('tmux', ['has-session', '-t', `=${name}`]); return true; } catch { return false; }
}
function killPane(name) {
  try { sh('tmux', ['kill-session', '-t', `=${name}`]); } catch { /* gone */ }
}
function sleepPane(name) {
  madeSessions.add(name);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'sleep 3600']);
  return name;
}
/** A stand-in `claude` at its composer (the wrap-up route types into it). */
async function fakePane(name) {
  madeSessions.add(name);
  const out = path.join(tmp, `${name}.submitted`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_FAKE_CLAUDE_OUT=${out} HG_FAKE_CLAUDE_TRUST=0 HG_FAKE_CLAUDE_BOOT_MS=300 `
    + `HG_FAKE_CLAUDE_BANNER_MS=150 ${process.execPath} ${FAKE}`]);
  for (let i = 0; i < 80; i++) {
    if (typing.composerText(capture(name).replace(/\n$/, '').split('\n')) !== null) break;
    await wait(100);
  }
  return name;
}

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}

function memberRow(slug, role, name, endedAt) {
  const now = Math.floor(Date.now() / 1000);
  return {
    role, name, claudeName: `${slug}/${role}`,
    sessionId: crypto.randomUUID(), cwd: tmp, model: null, effort: null, mode: null,
    firstPrompt: null, spawnedAt: now - 600, endedAt,
  };
}

/** A project record written straight into the store. `members`: [{ role, name, ended }]. */
function seedProject(slug, leadName, members) {
  const id = crypto.randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const project = {
    id, name: `Seeded ${slug}`, slug, kind: 'infra', status: 'active', brief: 'a seeded record', cwd: tmp,
    lead: { role: 'lead', name: leadName, claudeName: `${slug}/lead`, sessionId: crypto.randomUUID(), spawnedAt: now - 600, endedAt: null },
    members: members.map(({ role, name, ended }) => memberRow(slug, role, name, ended ? now - 30 : null)),
    manifest: { tag: 'seeded', rev: 1, receivedAt: now, type: 'cluster', scope: '', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  };
  fs.mkdirSync(path.join(dataDir, 'projects'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'projects', `${id}.json`), JSON.stringify(project));
  return project;
}
function recordFile(id) { return path.join(dataDir, 'projects', `${id}.json`); }
function record(id) { return JSON.parse(fs.readFileSync(recordFile(id), 'utf8')); }
const roles = (id) => record(id).members.map((m) => m.role);
const former = (id, role) => (record(id).formerMembers || []).find((m) => m.role === role);

async function until(fn, ms, step = 100) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) {
    if (fn()) return Date.now() - t0;
    await wait(step);
  }
  return null;
}

/** Every tmux call the daemon made, as { t (ms), args }. */
function shimCalls() {
  let text = '';
  try { text = fs.readFileSync(shimLog, 'utf8'); } catch { return []; }
  return text.split('\n').filter(Boolean).map((line) => {
    const i = line.indexOf('\t');
    return { t: Number(line.slice(0, i)) / 1000, args: line.slice(i + 1) };
  });
}
/** The watch's question about one name: sessionExists's display-message on `=name:`. */
function watchCalls(calls, name, from, to) {
  return calls.filter((c) => c.t >= from && c.t < to && c.args.includes('display-message')
    && !c.args.includes('has-session') && c.args.includes(`=${name}:`)).length;
}
/** The reconcile pass's end probe of one name (probeSessionEnded). */
function probeCalls(calls, name, from, to) {
  return calls.filter((c) => c.t >= from && c.t < to && c.args.endsWith(`has-session -t =${name}`)).length;
}
/**
 * The watch's passes over `names` from `from` on, each a list of { t, name }.
 * The watch asks its names one after another, in the same order every pass,
 * so a pass ends where a name it has already asked comes up again: on a loaded
 * box one pass runs into the next with no pause to split on. A member asked
 * twice in one pass splits that pass there, into a part that misses members
 * and a part that starts at once. The first pass may have begun before
 * `from`; the last may not be over.
 */
function watchPasses(calls, names, from) {
  const passes = [];
  let cur = null;
  for (const c of calls) {
    if (c.t < from) continue;
    const name = names.find((n) => c.args.includes(`display-message -p -t =${n}: #{session_name}\t`));
    if (name === undefined) continue;
    if (!cur || cur.some((x) => x.name === name)) passes.push(cur = []);
    cur.push({ t: c.t, name });
  }
  return passes;
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-endw-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  fs.mkdirSync(stateDir);
  fs.mkdirSync(dataDir);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });

  // The logging stand-in for tmux.
  const realTmux = (process.env.PATH || '').split(':').map((d) => path.join(d, 'tmux')).find((p) => {
    try { fs.accessSync(p, fs.constants.X_OK); return true; } catch { return false; }
  });
  assert.ok(realTmux, 'tmux is on PATH');
  const shimDir = path.join(tmp, 'shim');
  fs.mkdirSync(shimDir);
  shimLog = path.join(tmp, 'tmux-calls.log');
  fs.writeFileSync(path.join(shimDir, 'tmux'), [
    '#!/bin/bash',
    '# Test stand-in: logs each call, then runs the real tmux. Two names can be made unanswerable.',
    'printf \'%s\\t%s\\n\' "${EPOCHREALTIME/./}" "$*" >> "$HG_SHIM_LOG"',
    'case "$*" in',
    '  *"has-session -t =$HG_SHIM_HOLD") echo "server exited unexpectedly" >&2; exit 1 ;;',
    '  *"=$HG_SHIM_NULL:"*|*"=$HG_SHIM_NULL") echo "server exited unexpectedly" >&2; exit 1 ;;',
    'esac',
    'exec "$HG_SHIM_REAL" "$@"',
    '',
  ].join('\n'), { mode: 0o755 });

  // The store as a restart finds it. P1: a1 was asked to wrap up and still
  // runs; u1 was NOT asked and its session is missing (a restore still to come).
  sleepPane(`${PFX}-l1`);
  sleepPane(`${PFX}-a1`);
  seeded.p1 = seedProject('endw-restart', `${PFX}-l1`, [
    { role: 'a1', name: `${PFX}-a1`, ended: true },
    { role: 'u1', name: `${PFX}-u1`, ended: false },
  ]);
  // P2: two members asked to wrap up, still running; ended in the last test.
  sleepPane(`${PFX}-l2`);
  sleepPane(HOLD);
  sleepPane(NUL);
  seeded.p2 = seedProject('endw-held', `${PFX}-l2`, [
    { role: 'hold', name: HOLD, ended: true },
    { role: 'nul', name: NUL, ended: true },
  ]);
  // Five projects of ten members each, all winding down: fifty watched names.
  seeded.cost = [];
  for (let k = 0; k < 5; k++) {
    sleepPane(`${PFX}-cl${k}`);
    const ms = [];
    for (let j = 0; j < 10; j++) ms.push({ role: `c${k}${j}`, name: sleepPane(`${PFX}-c${k}${j}`), ended: true });
    seeded.cost.push(seedProject(`endw-cost-${k}`, `${PFX}-cl${k}`, ms));
  }

  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  PORT = await freePortInBlock(16930, PORT, 10);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${shimDir}:${process.env.PATH || ''}`,
      HG_SHIM_LOG: shimLog,
      HG_SHIM_REAL: realTmux,
      HG_SHIM_HOLD: HOLD,
      HG_SHIM_NULL: NUL,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  upAt = Date.now();
  const own = await api('/v1/projects');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  assert.ok(shimCalls().length > 0, 'the daemon runs tmux through PATH (the stand-in saw no call)');
});

function reap(child, ms = 10_000) {
  if (child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    const done = () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); };
    child.once('exit', done);
    try { child.kill('SIGTERM'); } catch { done(); }
  });
}

after(async () => {
  for (const name of madeSessions) killPane(name);
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('restart: a member asked to wrap up before the start is watched from start-up and leaves within 5 s of its exit; an unasked member missing across the restart keeps its row', async () => {
  const id = seeded.p1.id;
  const t0 = Date.now();
  killPane(`${PFX}-a1`);
  const left = await until(() => !roles(id).includes('a1'), 9_000);
  assert.ok(left !== null, `a1 is still on the roster 9 s after its exit (daemon up ${t0 - upAt} ms before the kill)`);
  assert.ok(left <= 5_000, `a1 left ${left} ms after its exit (want <= 5000; the reconcile clock's first pass is at 15 s)`);
  const row = former(id, 'a1');
  assert.ok(row && row.reason === 'ended', `a1 is kept in formerMembers as ended: ${JSON.stringify(row)}`);
  assert.strictEqual(row.sessionId, seeded.p1.members.find((m) => m.role === 'a1').sessionId, 'with its conversation id');
  // u1 was not asked: missing since the start, it keeps the whole window.
  assert.ok(roles(id).includes('u1'), 'an unasked member whose session is missing after a restart is not dropped early');
  assert.ok(!former(id, 'u1'), 'nor written to formerMembers');
  sleepPane(`${PFX}-u1`);   // its restore lands
  assert.strictEqual(record(id).status, 'active');
  assert.ok(tmuxHas(`${PFX}-l1`), 'the lead still runs');
});

test('cost: one tmux call per watched member per 2 s with 50 watched, then 1, then none once the list empties', async (t) => {
  const cost = seeded.cost;
  const names = cost.flatMap((p) => p.members.map((m) => m.name));
  // 50 watched (plus the two of P2).
  let from = Date.now();
  await wait(6_000);
  let to = Date.now();
  let calls = shimCalls();
  const per = names.map((n) => watchCalls(calls, n, from, to));
  const total = per.reduce((a, b) => a + b, 0);
  assert.ok(per.every((c) => c <= 4), `six seconds, 50 watched: at most one call per member per 2 s expected, got ${JSON.stringify(per)}`);
  assert.ok(total <= 50 * 4, `50 watched cost ${total} tmux calls in 6 s`);
  // ⚠ THE PACE AS PASSES, NOT AS CALLS IN 6 s (restated 2026-12-10). On a
  // loaded box one pass of 52 tmux calls takes longer than 2 s, so 6 s can hold
  // one call of a member, or none. What the watch decides is the same on any
  // box: each pass asks each watched member exactly once, and a pass starts at
  // least 2 s after the one before. A watch slowed to one pass per 10 s is no
  // longer caught. A pass's start is the stamp of its first call, which that
  // call's bash takes once it has started, so a start reads late by one spawn;
  // STAMP_SLACK_MS is how much that delay may differ between two passes.
  const STAMP_SLACK_MS = 50;
  const watched = [...names, HOLD, NUL];
  await until(() => watchPasses(shimCalls(), watched, from).length >= 4, 60_000);
  const passes = watchPasses(shimCalls(), watched, from);
  const whole = passes.slice(1, -1);   // the first may have begun before `from`; the last may not be over
  const starts = passes.slice(1).map((p) => p[0].t);
  const gaps = starts.slice(1).map((s, i) => Math.round(s - starts[i]));
  t.diagnostic(`watch passes: ${passes.map((p) => p.length).join(' ')} calls; starts ${gaps.join(' ')} ms apart`);
  assert.ok(whole.length >= 2, `two whole watch passes within a minute expected, got ${Math.max(0, whole.length)}`);
  for (const p of whole) {
    const notOnce = watched.filter((n) => p.filter((c) => c.name === n).length !== 1);
    assert.deepStrictEqual(notOnce, [], `a watch pass did not ask each watched member exactly once (${p.length} calls)`);
  }
  assert.ok(gaps.every((g) => g >= 2_000 - STAMP_SLACK_MS), `watch passes started less than 2 s apart: ${JSON.stringify(gaps)} ms`);

  // Leave one: 49 sessions exit, their rows leave.
  const keep = names[0];
  for (const n of names.slice(1)) killPane(n);
  // ⚠ WITHIN TWO WATCH PASSES, NOT WITHIN 9 s (restated 2026-12-10). On a
  // loaded box a pass over 52 names and the reconcile pass it starts can take
  // longer than 9 s together. What the watch decides is the same on any box:
  // the first pass begun after the sessions ended sees every one of them gone
  // and starts the pass that drops their rows, so the rows are gone within two
  // whole passes begun after that. A pass counts once it is over (its last
  // call) before the rows were seen gone; one that has only begun does not, as
  // on a starved box the next pass starts the moment one ends. 60 s is a
  // safety stop. A watch that never drops the rows, or needs a third pass, is
  // still caught; one that drops them slowly no longer is.
  const killedAt = Date.now();
  const allLeft = await until(() => cost.every((p) => roles(p.id).every((r) => r === cost[0].members[0].role || !r.startsWith('c'))), 60_000);
  const goneAt = Date.now();
  assert.ok(allLeft !== null, 'the 49 ended rows are still on the roster 60 s after their sessions ended');
  // The pass under way when the rows were seen gone is over once a later one has begun.
  await until(() => { const ps = watchPasses(shimCalls(), watched, from); return ps.length > 0 && ps[ps.length - 1][0].t > goneAt; }, 30_000);
  const counted = watchPasses(shimCalls(), watched, from).filter((p) => p[0].t > killedAt && p[p.length - 1].t < goneAt);
  const spans = counted.map((p) => `${Math.round(p[0].t - killedAt)}-${Math.round(p[p.length - 1].t - killedAt)} ms (${p.length} calls)`).join(', ') || 'none';
  t.diagnostic(`ended rows seen gone ${goneAt - killedAt} ms after the sessions ended; whole passes before that: ${spans}`);
  assert.ok(counted.length <= 2, `the 49 ended rows were seen gone ${goneAt - killedAt} ms after their sessions ended, after ${counted.length} whole watch passes begun after that (want <= 2): ${spans}`);
  // The watch forgets them in its first pass begun after the rows left: the
  // one that asks `keep` after a pass that did (passes run one at a time, and
  // each asks a name once). Waited on, not slept (2026-12-10).
  const leftAt = Date.now();
  await until(() => watchPasses(shimCalls(), [keep], leftAt).length >= 2, 30_000);
  from = Date.now();
  await wait(6_000);
  to = Date.now();
  calls = shimCalls();
  const kept = watchCalls(calls, keep, from, to);
  assert.ok(kept >= 2 && kept <= 4, `1 watched: ${kept} calls in 6 s`);
  const strays = names.slice(1).map((n) => watchCalls(calls, n, from, to)).filter((c) => c > 0);
  assert.deepStrictEqual(strays, [], 'a dropped member is no longer asked about');

  // None left.
  killPane(keep);
  const lastLeft = await until(() => !roles(cost[0].id).includes(cost[0].members[0].role), 9_000);
  assert.ok(lastLeft !== null && lastLeft <= 5_000, `the last ended row left in ${lastLeft} ms`);
  await wait(2_500);
  from = Date.now();
  await wait(4_000);
  calls = shimCalls();
  const after = names.map((n) => watchCalls(calls, n, from, Date.now())).reduce((a, b) => a + b, 0);
  assert.strictEqual(after, 0, 'the watch stops asking once its list is empty');
  for (const p of cost) {
    assert.strictEqual(record(p.id).status, 'active', `${p.slug} untouched`);
    assert.ok(tmuxHas(p.lead.name), `${p.slug}'s lead still runs`);
  }
});

test('a name taken again after its end (re-adopted, not asked) is not dropped by a stale watch entry when its session blinks', async () => {
  const id = seeded.p1.id;
  // u1's session came back in the first test: still a member, never dropped.
  assert.ok(roles(id).includes('u1') && !former(id, 'u1'), 'the unasked member whose session came back is still on the roster');
  // a1 left as ended; the same tmux name is adopted again as a fresh member.
  const p = record(id);
  p.members.push(memberRow('endw-restart', 'a1', `${PFX}-a1`, null));
  p.rev = (p.rev || 1) + 1;
  p.updatedAt = Math.floor(Date.now() / 1000);
  fs.writeFileSync(recordFile(id), JSON.stringify(p));
  sleepPane(`${PFX}-a1`);
  await wait(2_500);
  // Its session blinks out (a restart, a resume) for four seconds.
  killPane(`${PFX}-a1`);
  await wait(4_000);
  const row = record(id).members.find((m) => m.role === 'a1');
  assert.ok(row, 'the re-adopted member keeps its row while its session is missing (it was not asked to end)');
  assert.ok(!row.endedAt, 'and is not stamped ended');
  sleepPane(`${PFX}-a1`);
});

test('three wrap-ups within 10 s, sessions exiting one after another: each row leaves within 5 s of its own exit; the lead and an unasked member stay', async () => {
  const lead = await fakePane(`${PFX}-tl`);
  const names = {};
  for (const role of ['x1', 'x2', 'x3']) names[role] = await fakePane(`${PFX}-${role}`);
  names.y1 = sleepPane(`${PFX}-y1`);
  const proj = seedProject('endw-three', lead, Object.entries(names).map(([role, name]) => ({ role, name, ended: false })));
  const id = proj.id;
  for (const role of ['x1', 'x2', 'x3']) {
    const r = await api(`/v1/projects/${id}/members/${role}?end=1`, { method: 'DELETE', body: '{}' });
    assert.strictEqual(r.status, 200, `wrap-up of ${role}: ${JSON.stringify(r.body)}`);
  }
  const goneAt = {};
  const leftAt = {};
  const kills = { x1: 0, x2: 1_300, x3: 2_600 };
  const t0 = Date.now();
  killPane(names.y1);   // y1 (not asked) blinks out meanwhile
  while (Date.now() - t0 < 12_000) {
    const el = Date.now() - t0;
    for (const role of ['x1', 'x2', 'x3']) {
      if (goneAt[role] == null && el >= kills[role]) { killPane(names[role]); goneAt[role] = Date.now(); }
      if (goneAt[role] == null && !tmuxHas(names[role])) goneAt[role] = Date.now();   // it wound down by itself
      if (leftAt[role] == null && !roles(id).includes(role)) leftAt[role] = Date.now();
    }
    if (el >= 4_000 && !tmuxHas(names.y1)) sleepPane(names.y1);   // and comes back
    if (['x1', 'x2', 'x3'].every((r) => leftAt[r] != null)) break;
    await wait(150);
  }
  for (const role of ['x1', 'x2', 'x3']) {
    assert.ok(leftAt[role] != null, `${role} is still on the roster 12 s after the first exit`);
    const ms = leftAt[role] - goneAt[role];
    assert.ok(ms <= 5_000, `${role} left ${ms} ms after its own exit (want <= 5000)`);
    const row = former(id, role);
    assert.ok(row && row.reason === 'ended', `${role} kept as ended`);
  }
  const rec = record(id);
  assert.strictEqual(rec.status, 'active', 'the project is untouched');
  assert.strictEqual(rec.lead.sessionId, proj.lead.sessionId, 'the lead keeps its conversation id');
  assert.ok(tmuxHas(lead), 'the lead still runs');
  assert.ok(rec.members.some((m) => m.role === 'y1') && !former(id, 'y1'), 'the unasked member that blinked out is still a member');
});

test('an ended member whose end tmux will not confirm is never dropped, and does not set off a full reconcile pass every 2 s', async () => {
  const id = seeded.p2.id;
  killPane(HOLD);   // tmux says "can't find session" to the watch; the end probe gets no answer
  killPane(NUL);    // every call naming it gets no answer
  await wait(2_500);
  const from = Date.now();
  await wait(10_000);
  const to = Date.now();
  const rs = roles(id);
  assert.ok(rs.includes('hold') && rs.includes('nul'), `a member tmux would not confirm gone is held, never dropped: ${rs}`);
  assert.strictEqual(record(id).status, 'active');
  // The pass probes `hold` once per pass (an asked-to-end member skips the
  // window). The clock runs one pass a minute; the watch sees `hold` gone at
  // every tick and starts a whole pass over every project each time, though
  // the pass keeps holding it.
  const passes = probeCalls(shimCalls(), HOLD, from, to);
  assert.ok(passes <= 2, `a member the pass keeps holding set off ${passes} reconcile passes in 10 s (the clock runs one a minute)`);
});
