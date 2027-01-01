'use strict';
// A session's map over the wire: packed for whoever unpacks it, only what is new for
// whoever names what it has, a word on how far it is while a long session is still
// being counted, and a restart that does not begin to count again. With today's
// apps, which know none of that, beside the ones to come.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const zlib = require('node:zlib');
require('./no-owner-contact');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { stopDaemon } = require('./stop-daemon');
const { KB, MB, tmp, sleep, lines, store, lone } = require('./walk-help');
const keptMaps = require('../lib/keptmaps');

let PORT = 29900 + (process.pid % 20);
const TMUX_SOCK = `huginn-test-${process.pid}`;
const NAMES = { mid: `mapmid_${process.pid}`, long: `maplong_${process.pid}`, old: `mapold_${process.pid}` };
const S = {};
let dir;
let token;
let daemon;

/** A question as an app asks it: with gzip (OkHttp), or as an old tool does. */
function ask(p, { gzip = true, method = 'GET', body = '' } = {}) {
  return new Promise((ok, no) => {
    http.request({ host: '127.0.0.1', port: PORT, path: p, method, headers: { authorization: `Bearer ${token}`, ...(gzip && { 'accept-encoding': 'gzip' }) } }, (res) => {
      const got = [];
      res.on('data', (d) => got.push(d)).on('error', no).on('end', () => {
        const wire = Buffer.concat(got);
        const packed = res.headers['content-encoding'] === 'gzip';
        ok({ code: res.statusCode, h: res.headers, sent: wire.length, packed, body: method === 'HEAD' ? null : JSON.parse((packed ? zlib.gunzipSync(wire) : wire).toString()) });
      });
    }).on('error', no).end(body);
  });
}
const mapOf = (which, q = '', o) => ask(`/v1/sessions/${NAMES[which]}/graph${q}`, o);
const cursor = (g) => `size=${g.cursor.size}&agentBytes=${g.cursor.agentBytes}`;

async function start(env = {}) {
  let said = '';
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(dir, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(dir, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(dir, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(dir, 'state'),
      HUGINN_APPD_WORKDIR: dir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_COLDWALK_MIN: String(8 * MB),
      HUGINN_APPD_COLDWALK_BPS: String(2 * MB),
      HUGINN_APPD_MAPS_KEEP_FROM: String(1 * MB),
      HUGINN_APPD_CLEANUP_BIN: path.join(dir, 'stub-cleanup.js'),
      ...env,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await ownDaemon(daemon, () => said, PORT);
}

before(async () => {
  dir = tmp('routes-map');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(dir, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'projects']) fs.mkdirSync(path.join(dir, d));
  S.mid = store(path.join(dir, 'projects'), 1, 3 * MB, [200 * KB, 200 * KB], { each: 2 * KB });
  S.long = store(path.join(dir, 'projects'), 2, 40 * MB, [1 * MB]);
  S.old = store(path.join(dir, 'projects'), 3, 60 * MB);
  for (const [k, name] of Object.entries(NAMES)) {
    execFileSync('tmux', ['-L', TMUX_SOCK, 'new-session', '-d', '-s', name, '-c', dir, 'cat >/dev/null']);
    fs.writeFileSync(path.join(dir, 'state', name), JSON.stringify({ state: 'idle', sessionId: S[k].sid, transcript: S[k].file, cwd: dir, ts: Math.floor(Date.now() / 1000) }));
  }
  PORT = await freePortInBlock(29900, PORT, 20);
  await start();
});

after(async () => {
  await stopDaemon(daemon);
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
});

test('today\'s apps: the whole map, packed, then "unchanged", then the whole again; curl gets text', async (t) => {
  const a = await mapOf('mid');
  assert.deepStrictEqual([a.code, a.packed, a.h.vary, Number(a.h['content-length'])], [200, true, 'Accept-Encoding', a.sent]);
  assert.ok(a.body.nodes.length > 500 && a.body.agents.length === 2);
  const plain = await mapOf('mid', '', { gzip: false });
  assert.deepStrictEqual([plain.packed, { ...plain.body, generatedAt: 0 }], [false, { ...a.body, generatedAt: 0 }]);
  t.diagnostic(`${plain.sent} bytes as text, ${a.sent} packed`);
  assert.ok(a.sent < plain.sent / 4);
  const b = await mapOf('mid', `?${cursor(a.body)}`);
  assert.deepStrictEqual([b.body.unchanged, b.body.nodes, b.body.pending], [true, undefined, undefined]);
  fs.appendFileSync(S.mid.file, lines('p1', 5 * KB, { each: 2 * KB, from: 90_001 }));
  const c = await mapOf('mid', `?${cursor(a.body)}`);
  assert.deepStrictEqual([c.body.unchanged, c.body.delta], [undefined, undefined]);
  assert.ok(c.body.nodes.length > a.body.nodes.length);
  const head = await mapOf('mid', '', { method: 'HEAD' });
  assert.deepStrictEqual([head.code, head.sent], [404, 0], 'no route of this daemon knows HEAD, this one neither');
});

test('an app that names its revision gets what is new and no more, goals and notes with it', async (t) => {
  const a = (await mapOf('mid', '?progress=1')).body;
  assert.match(a.rev, /^[0-9a-f]+-\d+$/);
  const same = await mapOf('mid', `?${cursor(a)}&since=${a.rev}&progress=1`);
  assert.strictEqual(same.body.unchanged, true);
  fs.appendFileSync(S.mid.file, lines('p1', 5 * KB, { each: 2 * KB, from: 91_001 }));
  const b = await mapOf('mid', `?${cursor(a)}&since=${a.rev}&progress=1`);
  assert.deepStrictEqual([b.body.delta, b.body.since, b.body.name, typeof b.body.meta], [true, a.rev, NAMES.mid, 'object']);
  assert.ok(b.body.nodes.length > 0 && b.body.nodes.length < 10 && b.body.agents.length === 0);
  const whole = (await mapOf('mid')).body;
  const nodes = a.nodes.slice();
  for (const n of b.body.nodes) nodes[Number(n.id.slice(1))] = n;
  nodes.length = b.body.counts.nodes;
  assert.deepStrictEqual([nodes, b.body.totals, b.body.rev], [whole.nodes, whole.totals, whole.rev]);
  t.diagnostic(`${b.sent} bytes`);
  assert.ok(b.sent < 3000);
});

test('forty at once, just after it grew, get the map that a count from nothing gives, each of them whole', async () => {
  fs.appendFileSync(S.mid.file, lines('p1', 20 * KB, { each: 2 * KB, from: 92_001 }));
  for (const f of S.mid.agentFiles) {
    fs.appendFileSync(f, lines('g', 20 * KB, { each: 2 * KB, from: 92_001 }));
    fs.utimesSync(f, 1_790_000_000, 1_790_000_000);          // of long ago: no agent stops while we look
  }
  const all = await Promise.all(Array.from({ length: 40 }, (_, i) => mapOf('mid', i % 3 ? '' : '?progress=1', { gzip: i % 5 !== 0 })));
  const want = await lone(S.mid, Date.now());
  for (const r of all) {
    const { name, meta, week, rev, generatedAt, ...map } = r.body;
    assert.deepStrictEqual([r.code, r.packed, name, typeof meta.goals, rev], [200, r.packed, NAMES.mid, 'string', all[0].body.rev]);
    assert.deepStrictEqual(week, { percent: null, accounts: 0, since: null }, 'no account here, so it is not known');
    assert.deepStrictEqual({ ...map, generatedAt: want.generatedAt }, want);
  }
  assert.strictEqual(all.filter((r) => r.packed).length, 32);
});

test('while a long session is counted: an app that knows is told how far, soon; today\'s get the words as an error, within their patience', { timeout: 120_000 }, async (t) => {
  const t0 = Date.now();
  const [g, o, old] = await Promise.all([mapOf('long', '?progress=1'), ask(`/v1/sessions/${NAMES.long}/overview?progress=1`), mapOf('old').then((r) => ({ ...r, ms: Date.now() - t0 }))]);
  for (const r of [g, o]) {
    assert.deepStrictEqual([r.code, r.body.pending, r.body.totalBytes, r.body.name, r.body.nodes, r.body.totals], [200, true, S.long.size(), NAMES.long, undefined, undefined]);
    assert.ok(r.body.readBytes >= 0 && r.body.readBytes < r.body.totalBytes);
    assert.strictEqual(typeof r.body.meta.goals, 'string', 'the goals and notes are there at once');
  }
  assert.strictEqual(old.code, 409);
  assert.match(old.body.error, /^Still counting: this is a long session\. \d+% read so far\.$/);
  assert.ok(old.ms > 5000 && old.ms < 25_000, `${old.ms} ms`);
  // All others are answered at once meanwhile, but for a moment in which the disk stands still.
  let took = Infinity;
  for (let n = 0; n < 4 && took >= 2000; n++) { const ping = Date.now(); assert.strictEqual((await ask('/v1/ping')).code, 200); took = Date.now() - ping; }
  assert.ok(took < 2000, `${took} ms`);
  let last = -1;
  let r;
  while ((r = await mapOf('long', '?progress=1')).body.pending) { assert.ok(r.body.readBytes >= last); last = r.body.readBytes; await sleep(500); }
  assert.strictEqual(r.body.nodes.length > 100, true);
  assert.strictEqual(r.body.cursor.size, fs.statSync(S.long.file).size);
  t.diagnostic(`there after ${Date.now() - t0} ms`);
});

test('after a restart the long session is there at once, and what was written since is in it', { timeout: 60_000 }, async (t) => {
  const before = (await mapOf('long')).body;
  for (let i = 0; i < 100 && !fs.readdirSync(path.join(dir, 'data', 'session-maps')).some((f) => f.endsWith('.map')); i++) await sleep(100);
  await stopDaemon(daemon);
  fs.appendFileSync(S.long.file, lines('p2', 100 * KB, { from: 90_001 }));
  await start();
  const t0 = Date.now();
  const r = await mapOf('long', `?${cursor(before)}&since=${before.rev}&progress=1`);
  t.diagnostic(`${Date.now() - t0} ms`);
  assert.deepStrictEqual([r.body.pending, r.body.delta], [undefined, undefined], 'the revision is of another life: the whole');
  assert.ok(r.body.nodes.length > before.nodes.length);
  assert.deepStrictEqual(r.body.nodes.slice(0, before.nodes.length - 2), before.nodes.slice(0, -2));
});

test('a deleted transcript takes its kept map with it: deleted by the storage cleanup, or found gone by a question', async () => {
  const { at } = keptMaps.open({ dir: path.join(dir, 'data', 'session-maps'), walk: '' });
  const kept = (s) => fs.existsSync(at(s.file, s.sid));
  const until = async (s, yes) => { for (let i = 0; i < 100 && kept(s) !== yes; i++) await sleep(50); return kept(s); };
  await mapOf('mid');
  assert.deepStrictEqual([await until(S.long, true), await until(S.mid, true)], [true, true]);
  // The cleanup is a program of its own; here one that deletes the long one's transcript.
  fs.writeFileSync(path.join(dir, 'stub-cleanup.js'), `if (process.argv[2] === 'transcripts') require('node:fs').unlinkSync(${JSON.stringify(S.long.file)});
console.log(JSON.stringify({ ok: true, count: 1, freedBytes: 1, skippedLive: 0, items: [], reclaimableBytes: 0 }));`);
  const r = await ask('/v1/cleanup/transcripts', { method: 'POST', body: JSON.stringify({ olderThanDays: 7, action: 'delete' }) });
  assert.deepStrictEqual([r.code, r.body.count, fs.existsSync(S.long.file)], [200, 1, false]);
  assert.deepStrictEqual([await until(S.long, false), kept(S.mid)], [false, true], 'long before the look of every minute');
  fs.unlinkSync(S.mid.file);
  assert.strictEqual((await mapOf('mid')).code, 409);
  assert.strictEqual(await until(S.mid, false), false);
});
