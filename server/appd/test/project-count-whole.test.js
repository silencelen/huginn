'use strict';
// A project's total is of all its sessions, or it says how many are still being counted.
//
// Twelve sessions of 25 GB were counted again after a restart, and only while somebody had the page open: 90 s later each
// count was given up, and landed as an answer without numbers. The page then showed a fifth of what the project had cost.
//
// SAFETY: a daemon with a scratch data root, HOME and Claude directory, an inert `claude`, a private tmux socket that never
// gets a session, and a port the kernel just handed out.

require('./no-owner-contact'); // before any daemon is spawned
const { test } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { rollupMembersConcurrent, aggregateDashboard, dashboardMemberRow, dashboardMemberRows, stillCounted } = require('../lib/projects');
const { stopDaemon } = require('./stop-daemon');
const { freshLib, store, tmp: walkTmp } = require('./walk-help');

const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const MB = 1024 * 1024;

const people = (...names) => names.map((r) => ({ role: r, name: r, sessionId: `sid-${r}`, transcript: `/t/${r}` }));
const counted = (usd) => ({ totals: { turns: 3, userMessages: 1, tokens: {}, agentTokens: {}, models: [], efforts: [], requests: 3, avgContext: 10, estCost: { usd, unpricedTokens: 0 } }, rate: null });
const givenUp = () => Object.assign(new Error('nobody waits for this walk any more'), { code: 'NOT_WANTED' });
const over = (cache, overview, size = () => 100) => ({ cache: { get: (k) => cache.get(k), set: (k, v) => cache.set(k, v) }, sizeOf: size, overview, limit: 4, capMs: 1000 });

test('a count that was given up, or that failed, is no answer: its member stays pending, nothing is remembered, and the next look asks again', async () => {
  const cache = new Map();
  const members = people('a', 'b', 'c');
  const overview = counted(2);
  let given = true;
  const io = {
    cache: { get: (k) => cache.get(k), set: (k, v) => cache.set(k, v) },
    sizeOf: () => 100,
    overview: async (f, id) => {
      if (id === 'sid-b' && given) throw givenUp();
      if (id === 'sid-c' && given) throw new Error('it cannot be read');
      return overview;
    },
  };
  const first = await rollupMembersConcurrent(members, { ...io, limit: 4, capMs: 1000 });
  assert.deepStrictEqual(first.rows.map((r) => dashboardMemberRow(r).pending), [false, true, true]);
  assert.strictEqual(first.pending, 2);
  assert.deepStrictEqual([...cache.keys()], ['sid-a']);
  given = false;
  const next = await rollupMembersConcurrent(members, { ...io, limit: 4, capMs: 1000 });
  assert.strictEqual(next.pending, 0);
  assert.strictEqual(aggregateDashboard(next.rows).totals.estCost.usd, 6);
});

test('a read that fails does not take away what was counted before', async () => {
  const cache = new Map();
  let [size, fails] = [100, false];
  const look = async () => {
    const { rows, pending } = await rollupMembersConcurrent(people('a'), over(cache, async () => { if (fails) throw new Error('EIO'); return counted(2); }, () => size));
    const row = dashboardMemberRow(rows[0]);
    return [pending, row.pending, row.estCostUsd];
  };
  await look();
  [size, fails] = [200, true];
  assert.deepStrictEqual(await look(), [1, true, 2]);
  fails = false;
  assert.deepStrictEqual(await look(), [0, false, 2]);
});

test('once one was given up no other is begun, and all are asked for as of the look at the page', async () => {
  const asked = []; let end;
  const ended = new Promise((r) => { end = r; });
  const began = Date.now();
  const { pending } = await rollupMembersConcurrent(people(...'abcdefghijkl'), { ...over(new Map(), async (f, id, at) => { asked.push(at); await ended; throw givenUp(); }), capMs: 20 });
  end();
  await wait(50);
  assert.deepStrictEqual([pending, asked.length], [12, 4]);
  assert.ok(asked.every((at) => at === asked[0] && at >= began && at <= began + 1000), String(asked));
});

test('nobody has a share of a whole that is not known yet', async () => {
  const shares = async (all) => {
    const { rows } = await rollupMembersConcurrent(people('a', 'b'), over(new Map(), async (f, id) => { if (id !== 'sid-a' && !all) throw givenUp(); return counted(2); }));
    return dashboardMemberRows(rows, { totalUsd: aggregateDashboard(rows).totals.estCost.usd, reportsByRole: {} }).map((r) => r.spendShare);
  };
  assert.deepStrictEqual(await shares(false), [null, null]);
  assert.deepStrictEqual(await shares(true), [0.5, 0.5]);
});

test('a count goes on for hours after the last look, and is only finished once nobody looks', () => {
  const at = 1_800_000_000_000;
  assert.deepStrictEqual([0, 14_000, 16_000, 2.9 * 3600_000, 3.1 * 3600_000].map((ms) => stillCounted(at, at + ms)), ['now', 'now', true, true, false]);
});

test('the session that somebody looks at goes before the counts that are only finished', { timeout: 60_000 }, async () => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(4 * MB) });
  const dir = walkTmp('behind');
  const left = [1, 2, 3, 4].map((n) => store(dir, n, 5 * MB));
  const looked = store(dir, 9, 8 * MB);   // the longest of them: by what is left to read it would be the last
  const done = [];
  const walks = left.map((s, i) => lib.sessionOverviewAsync(s.file, s.sid, { wanted: () => true }).then(() => done.push(i)));
  await wait(300);
  await lib.sessionOverviewAsync(looked.file, looked.sid, { wanted: () => 'now' });
  assert.ok(done.length <= 1, `${done.length} of the others were finished first`);
  await Promise.all(walks);
});

const freePort = () => new Promise((resolve, reject) => {
  const s = net.createServer(); s.once('error', reject);
  s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
});

/** A daemon with one project: a lead with a short conversation, and a member whose conversation has so many [answers], 6 KB each, counted at 1 MB a second. */
async function world(t, answers, more) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-whole-'));
  const at = (...p) => path.join(tmp, ...p);
  for (const d of ['data/projects', 'state', 'home', 'shim', 'work']) fs.mkdirSync(at(d), { recursive: true });
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(at('token'), token, { mode: 0o600 });
  fs.writeFileSync(at('shim', 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });
  const talks = at('claude', 'projects', at('work').replace(/[^A-Za-z0-9]/g, '-'));
  fs.mkdirSync(talks, { recursive: true });
  const [lead, big, id] = [crypto.randomUUID(), crypto.randomUUID(), crypto.randomUUID()];
  const t0 = Date.now() - 3600_000;
  const said = (i, pad) => `${JSON.stringify({ type: 'user', timestamp: new Date(t0 + i * 20).toISOString(), message: { role: 'user', content: `step ${i} ${pad}` } })}\n`
    + `${JSON.stringify({ type: 'assistant', timestamp: new Date(t0 + i * 20 + 5).toISOString(), requestId: `r-${i}`, message: { id: `m-${i}`, model: 'claude-opus-5-6', role: 'assistant', stop_reason: 'end_turn',
      usage: { input_tokens: 0, output_tokens: 1000, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 }, content: [{ type: 'text', text: `done ${i}` }] } })}\n`;
  fs.writeFileSync(path.join(talks, `${lead}.jsonl`), said(0, ''));
  const pad = 'x'.repeat(6000);
  fs.writeFileSync(path.join(talks, `${big}.jsonl`), Array.from({ length: answers }, (_, i) => said(i, pad)).join(''));
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(at('data', 'projects', `${id}.json`), JSON.stringify({
    id, name: 'Orchard', slug: 'orchard', kind: 'software', status: 'active', cwd: tmp,
    lead: { role: 'lead', name: 'orchard-lead', claudeName: 'orchard/lead', sessionId: lead },
    members: [{ role: 'big', name: 'orchard-big', claudeName: 'orchard/big', sessionId: big, cwd: tmp, model: null, effort: null, mode: null, firstPrompt: 'much', spawnedAt: now - 100, endedAt: null }],
    manifest: { tag: 'orchard', rev: 1, sessions: [] }, createdAt: now, updatedAt: now, rev: 1,
  }));
  const port = await freePort();
  const log = fs.openSync(at('daemon.log'), 'a');
  const daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { stdio: ['ignore', log, log], env: {
    ...process.env, PATH: `${at('shim')}:${process.env.PATH}`, HOME: at('home'), HUGINN_APPD_PORT: String(port), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: at('data'), HUGINN_APPD_TOKEN_FILE: at('token'), HUGINN_APPD_STATE_DIR: at('state'), HUGINN_APPD_CLAUDE_DIR: at('claude'), HUGINN_APPD_WORKDIR: at('work'),
    HUGINN_APPD_TMUX_SOCKET: `huginn-test-whole-${process.pid}-${port}`, HUGINN_APPD_TELEGRAM_SCRIPT: '', HUGINN_APPD_DASHBOARD_CAP_MS: '200',
    HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(MB), ...more } });
  t.after(async () => { await stopDaemon(daemon); fs.closeSync(log); fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 }); });
  const headers = { authorization: `Bearer ${token}` };
  for (let i = 0; i < 300; i++) {
    const r = await fetch(`http://127.0.0.1:${port}/v1/ping`, { headers }).catch(() => null);
    if (r && r.status === 200) break;
    await wait(100);
  }
  const look = async () => {
    const d = await (await fetch(`http://127.0.0.1:${port}/v1/projects/${id}/dashboard`, { headers })).json();
    return { pending: d.pending, big: d.members.find((m) => m.role === 'big'), usd: d.totals.estCost && d.totals.estCost.usd };
  };
  return { look };
}

test('a page that was opened once has its project counted to the end, with nobody looking', { timeout: 120_000 }, async (t) => {
  const { look } = await world(t, 800, {});
  const first = await look();
  assert.deepStrictEqual([first.pending, first.big.pending], [1, true]);
  await wait(16_000);
  const later = await look();
  assert.deepStrictEqual([later.pending, later.big.pending, later.big.turns], [0, false, 800]);
  assert.strictEqual(later.usd, 16.02);     // 801 answers of 1,000 tokens at $20 a million
});

test('when a count is given up all the same, the page goes on saying that it is not done', { timeout: 120_000 }, async (t) => {
  const { look } = await world(t, 2000, { HUGINN_APPD_PROJECT_COUNT_KEEP_MS: '300' });
  assert.strictEqual((await look()).big.pending, true);
  await wait(4000);
  for (let i = 0; i < 3; i++) {
    const l = await look();
    assert.deepStrictEqual([l.pending, l.big.pending], [1, true], `look ${i}`);
    await wait(1500);
  }
});
