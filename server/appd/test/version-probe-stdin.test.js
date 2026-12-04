'use strict';
// The two `claude --version` probes (the start-up one and the status route's)
// start claude with stdin closed. A `claude` that reads stdin to EOF before it
// answers (a wrapper, a stub) used to hold each probe to its timeout, because
// run() left the child's stdin open. The daemon's REAL run(), learnVersionAtStart()
// and claudeVersion(), lifted, against a stub `claude` on PATH.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFile } = require('node:child_process');
const { SRC, lift } = require('./appd-lift');

const STATE = SRC.split('\n').filter((l) => /^(?:let|const) (?:cachedClaudeVersion|claudeVersionAt|claudeVersionAsk|CLAUDE_VERSION_TTL_MS|VERSION_PROBE_TIMEOUT_MS|versionAtStart|runtimeNow)\b/.test(l)).join('\n');

function stubDir(body) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hg-vprobe-'));
  fs.writeFileSync(path.join(dir, 'claude'), `#!/usr/bin/env node\n${body}\n`, { mode: 0o755 });
  return dir;
}
const READS_STDIN = `let b=''; process.stdin.on('data',(d)=>{b+=d;}); process.stdin.on('end',()=>{ console.log('2.1.316 (Claude Code)'); });`;
const BANNER_READS_STDIN = `let b=''; process.stdin.on('data',(d)=>{b+=d;}); process.stdin.on('end',()=>{ console.log('Running node v20.11.0'); console.log('2.1.316 (Claude Code)'); });`;
const BASE_PATH = process.env.PATH;
const NEVER = `setTimeout(()=>{}, 60000);`;

function setup(dir) {
  process.env.PATH = `${dir}:${BASE_PATH}`;   // execFile reads the real PATH
  const logs = [];
  const { fns } = lift(['run', 'learnVersionAtStart', 'claudeVersion', 'claudeVersionKnown', 'shortClaudeVersion'], {
    execFile, path, os, process: { env: { ...process.env }, pid: process.pid },
    Date, changesTmuxSet: () => false, inputTargets: () => null, tmuxArgs: (a) => a,
    wakePane: () => {}, runtimeLib: require('../lib/runtime'),
    currentRuntime: () => {}, log: (m) => logs.push(m),
    tmuxSetGen: 0,
  }, { extra: STATE });
  return { ...fns, logs };
}

async function timed(fn) { const t = Date.now(); const v = await fn(); return [v, Date.now() - t]; }

test('start-up probe: a claude that reads stdin to EOF answers at once and the version is learnt', async () => {
  const f = setup(stubDir(READS_STDIN));
  const [ok, ms] = await timed(() => f.learnVersionAtStart());
  assert.equal(ok, true);
  assert.ok(ms < 2500, `took ${ms} ms`);
});

test('status route probe: a claude that reads stdin to EOF answers at once', async () => {
  const f = setup(stubDir(READS_STDIN));
  const [v, ms] = await timed(() => f.claudeVersion());
  assert.equal(f.shortClaudeVersion(v), '2.1.316');
  assert.ok(ms < 2500, `took ${ms} ms`);
});

test('a banner line before the version is still parsed (both probes)', async () => {
  const f = setup(stubDir(BANNER_READS_STDIN));
  assert.equal(f.shortClaudeVersion(await f.claudeVersion()), '2.1.316');
  const g = setup(stubDir(BANNER_READS_STDIN));
  assert.equal(await g.learnVersionAtStart(), true);
});

test('a claude that never answers: the start-up probe still times out and reads unknown', async () => {
  const f = setup(stubDir(NEVER));
  const [ok, ms] = await timed(() => f.learnVersionAtStart());
  assert.equal(ok, false);
  assert.ok(ms >= 4500 && ms < 9000, `took ${ms} ms`);
});

test('run(): other callers keep an open stdin pipe (only the probes close it)', async () => {
  const dir = stubDir(`let b='';process.stdin.on('data',(d)=>{b+=d;});process.stdin.on('end',()=>{console.log('eof');});setTimeout(()=>{console.log('open');process.exit(0);},400);`);
  const f = setup(dir);
  const r = await f.run('claude', ['x']);
  assert.equal(r.stdout.trim(), 'open');
  const r2 = await f.run('claude', ['x'], { stdin: 'ignore' });
  assert.ok(r2.stdout.startsWith('eof'), r2.stdout);
});
