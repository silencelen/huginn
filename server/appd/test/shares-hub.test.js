'use strict';
// Screen shares, the daemon's half (lib/sharehub.js) over real HTTP on a
// loopback port the OS picks, the spool the MCP server writes, and the MCP
// server itself (mcp/huginn-mcp.js) as a process. The requester check is a
// stand-in here (it is tmux's: shares-daemon.test.js runs it for real); the
// push is a stand-in; nothing reaches the owner. Attack list D1-D8.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const { spawn } = require('node:child_process');
const S = require('../lib/shares');
const rp = require('../lib/projectreports');
const { createHub } = require('../lib/sharehub');
const { digest, withShares } = require('../lib/watch');

const MCP = path.join(__dirname, '..', 'mcp', 'huginn-mcp.js');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function png(w, h, fill = 0) {
  const b = Buffer.alloc(33 + 200, fill);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(b, 0);
  b.writeUInt32BE(13, 8);
  b.write('IHDR', 12, 'latin1');
  b.writeUInt32BE(w, 16);
  b.writeUInt32BE(h, 20);
  return b;
}
const jpeg = (w, h) => Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xc0, 0x00, 0x11, 0x08, h >> 8, h & 255, w >> 8, w & 255, 3]),
  Buffer.alloc(80), Buffer.from([0xff, 0xd9])]);

async function harness(opts = {}) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'shares-hub-'));
  const logs = [];
  const pushes = [];
  const clock = { t: null };
  const hub = createHub({
    dataDir: path.join(tmp, 'data'),
    stateDir: path.join(tmp, 'state'),
    log: (l) => logs.push(l),
    requester: opts.requester || (async () => null),
    sessionExists: async (n) => ['alpha', 'beta'].includes(n),
    push: opts.push || (async (a) => { pushes.push(a); return { sent: 1, dead: 0, failed: 0 }; }),
    now: () => (clock.t === null ? Date.now() : clock.t),
    ...(opts.hub || {}),
  });
  hub.boot();
  const server = http.createServer((req, res) => {
    hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const h = { tmp, hub, logs, pushes, clock, state: path.join(tmp, 'state'), base: `http://127.0.0.1:${server.address().port}` };
  h.close = async () => {
    server.closeAllConnections();
    await new Promise((r) => server.close(r));
    fs.rmSync(tmp, { recursive: true, force: true });
  };
  return h;
}

async function call(h, method, p, { client, body, headers = {} } = {}) {
  const res = await fetch(h.base + p, {
    method,
    headers: { ...(client ? { 'x-huginn-client': client } : {}), ...(body !== undefined ? { 'content-type': 'application/json' } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const buf = Buffer.from(await res.arrayBuffer());
  let json = null;
  try { json = JSON.parse(buf.toString('utf8')); } catch { /* bytes */ }
  return { status: res.status, body: json, buf, type: res.headers.get('content-type') };
}

async function frame(h, id, client, seq, buf = png(100, 50), extra = {}) {
  const at = h.clock.t === null ? Date.now() : h.clock.t;
  const res = await fetch(`${h.base}/v1/shares/${id}/frames`, {
    method: 'POST',
    headers: { 'x-huginn-client': client, 'content-type': 'image/png', 'x-huginn-share-seq': String(seq), 'x-huginn-share-at': String(at), 'x-huginn-share-size': '100x50', ...extra },
    body: buf,
  });
  return { status: res.status, body: await res.json().catch(() => null) };
}

const files = (h, id) => { try { return fs.readdirSync(path.join(h.hub.root, id)).filter((n) => !n.startsWith('.')).sort(); } catch { return []; } };

/** File a request in the share spool as `session`, let the hub answer it, and return the answer. */
async function spool(h, session, kind, args, ms = 4000) {
  const id = rp.fileRequest(h.state, session, kind, args, { spool: S.SPOOL });
  const end = Date.now() + ms;
  let a = null;
  while (!a && Date.now() < end) {
    await h.hub.tick();
    a = rp.claimAnswer(h.state, session, id, { spool: S.SPOOL });
    if (!a) await sleep(20);
  }
  await rp.awaitAnswer(h.state, session, id, { waitMs: 0, spool: S.SPOOL });   // withdraws and lets go of it
  return a;
}

async function liveShare(h, session = 'alpha', kind = 'watch') {
  const r = await call(h, 'POST', '/v1/shares', { body: { session, kind, reason: 'see the failing test' } });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  const a = await call(h, 'POST', `/v1/shares/${r.body.share.id}/accept`, { client: 'phone-1', body: { target: 'screen' } });
  assert.equal(a.status, 200, JSON.stringify(a.body));
  return r.body.share.id;
}

test('D2+D3 over HTTP: the first Accept binds its client; frames only from it and only while the share is open', async () => {
  const h = await harness();
  try {
    const r = await call(h, 'POST', '/v1/shares', { body: { session: 'alpha', kind: 'watch', reason: 'see the failing test' } });
    assert.equal(r.status, 201);
    const id = r.body.share.id;
    assert.equal((await call(h, 'POST', '/v1/shares', { body: { session: 'alpha', kind: 'watch', reason: 'again' } })).status, 409);
    assert.equal((await call(h, 'POST', '/v1/shares', { body: { session: 'nobody', kind: 'watch', reason: 'r' } })).status, 404);
    assert.equal((await frame(h, id, 'phone-1', 1)).status, 409, 'nothing before Accept');
    assert.deepEqual(files(h, id).filter((n) => n !== 'share.json'), []);
    const both = await Promise.all([
      call(h, 'POST', `/v1/shares/${id}/accept`, { client: 'phone-1', body: { target: 'screen' } }),
      call(h, 'POST', `/v1/shares/${id}/accept`, { client: 'desk-2', body: { target: 'window' } }),
    ]);
    assert.deepEqual(both.map((x) => x.status).sort(), [200, 409]);
    const winner = both[0].status === 200 ? 'phone-1' : 'desk-2';
    const loser = winner === 'phone-1' ? 'desk-2' : 'phone-1';
    assert.equal((await frame(h, id, loser, 1)).status, 403);
    assert.equal((await call(h, 'POST', `/v1/shares/${id}/accept`, { body: { target: 'screen' } })).status, 409);
    const ok = await frame(h, id, winner, 1);
    assert.deepEqual([ok.status, ok.body], [201, { seq: 1 }]);
    const list = await call(h, 'GET', '/v1/shares');
    assert.deepEqual([list.body.shares[0].state, list.body.shares[0].client.id, list.body.shares[0].lastFrame.seq], ['live', winner, 1]);
    const latest = await call(h, 'GET', `/v1/shares/${id}/frames/latest`, { client: winner });
    assert.deepEqual([latest.status, latest.type], [200, 'image/png']);
    assert.deepEqual(latest.buf, png(100, 50));
    const stop = await call(h, 'POST', `/v1/shares/${id}/stop`, { client: 'some-other-client' });
    assert.deepEqual([stop.status, stop.body.share.state, stop.body.share.endedBy], [200, 'ended', 'user']);
    h.clock.t = Date.now() + 10_000;
    assert.equal((await frame(h, id, winner, 2)).status, 409, 'a stopped share takes no frame');
    assert.deepEqual(files(h, id), ['share.json'], 'frame 2 refused; frame 1, never handed to the session, deleted at the stop');
    assert.equal((await call(h, 'GET', `/v1/shares/${id}/frames/latest`)).status, 404, 'no frame of an ended share');
    assert.equal((await call(h, 'POST', `/v1/shares/${id}/decline`)).status, 409);
  } finally { await h.close(); }
});

test('D4 over HTTP: a wrong type, an over-cap body cut while it streams, bad magic, bad headers, a second frame inside 2.5 s', async () => {
  const h = await harness();
  try {
    h.clock.t = Date.now();
    const id = await liveShare(h);
    assert.equal((await frame(h, id, 'phone-1', 1, png(100, 50), { 'content-type': 'image/gif' })).status, 415);
    assert.equal((await frame(h, id, 'phone-1', 1, jpeg(100, 50))).status, 400, 'JPEG bytes sent as a PNG');
    assert.equal((await frame(h, id, 'phone-1', 1, Buffer.from('<html>no</html>'))).status, 400);
    assert.equal((await frame(h, id, 'phone-1', 1, png(200, 100))).status, 400, 'the header says 100x50, the image is not');
    assert.equal((await frame(h, id, 'phone-1', '../../escape')).status, 400);
    assert.equal((await frame(h, id, 'phone-1', 1, png(100, 50), { 'x-huginn-share-size': '../x' })).status, 400);
    assert.equal((await frame(h, id, 'phone-1', 1, Buffer.alloc(0))).status, 400);
    const big = Buffer.alloc(S.FRAME_MAX_BYTES + 1);
    png(100, 50).copy(big);
    assert.equal((await frame(h, id, 'phone-1', 1, big)).status, 413);
    // Chunked, no length: refused while it is still being sent.
    const streamed = await new Promise((resolve) => {
      const req = http.request(`${h.base}/v1/shares/${id}/frames`, {
        method: 'POST',
        headers: { 'x-huginn-client': 'phone-1', 'content-type': 'image/png', 'x-huginn-share-seq': '1', 'x-huginn-share-at': String(h.clock.t), 'x-huginn-share-size': '100x50' },
      });
      let sent = 0;
      req.on('response', (res) => { res.resume(); resolve({ status: res.statusCode, sent }); req.destroy(); });
      req.on('error', (e) => resolve({ error: e.code, sent }));
      const pump = () => {
        if (sent > 64 * 1024 * 1024) { resolve({ status: 'never refused', sent }); req.destroy(); return; }
        sent += 256 * 1024;
        req.write(Buffer.alloc(256 * 1024), () => setImmediate(pump));
      };
      req.write(png(100, 50), pump);
    });
    assert.equal(streamed.status, 413, JSON.stringify(streamed));
    assert.ok(streamed.sent < 16 * 1024 * 1024, `refused only after ${streamed.sent} bytes`);
    assert.deepEqual(files(h, id), ['share.json'], 'nothing stored by any refusal');
    assert.equal(fs.readdirSync(path.join(h.hub.root, id)).length, 1, 'no temp file left behind either');
    assert.equal((await frame(h, id, 'phone-1', 1)).status, 201);
    h.clock.t += S.FRAME_GAP_MS - 1;
    assert.equal((await frame(h, id, 'phone-1', 2)).status, 429);
    h.clock.t += 1;
    assert.equal((await frame(h, id, 'phone-1', 2)).status, 201);
    assert.deepEqual(files(h, id), ['1.png', '2.png', 'share.json']);
    assert.ok(!fs.existsSync(path.join(h.tmp, 'data', 'escape')) && !fs.existsSync(path.join(h.tmp, 'escape')));
  } finally { await h.close(); }
});

test('D5 through the hub: modes, a restart ends the open share as "daemon", and the folder goes 24 h after', async () => {
  const h = await harness();
  try {
    h.clock.t = Date.now();
    const id = await liveShare(h);
    assert.equal((await frame(h, id, 'phone-1', 1)).status, 201);
    const dir = path.join(h.hub.root, id);
    assert.equal(fs.statSync(h.hub.root).mode & 0o777, 0o700);
    assert.equal(fs.statSync(dir).mode & 0o777, 0o700);
    for (const n of ['1.png', 'share.json']) assert.equal(fs.statSync(path.join(dir, n)).mode & 0o777, 0o600, n);
    const t1 = h.clock.t + 60_000;
    const again = createHub({
      dataDir: path.join(h.tmp, 'data'), stateDir: h.state, log: () => { }, requester: async () => null,
      sessionExists: async () => true, push: async () => ({}), now: () => t1,
    });
    again.boot();
    const v = again.listViews().find((s) => s.id === id);
    assert.deepEqual([v.state, v.endedBy, v.endedAt], ['ended', 'daemon', t1]);
    assert.equal(fs.existsSync(path.join(dir, '1.png')), false, 'never handed to the session: deleted when the restart ended the share');
    assert.ok(fs.existsSync(path.join(dir, 'share.json')), 'the folder stays for the 24 h clock');
    const later = createHub({
      dataDir: path.join(h.tmp, 'data'), stateDir: h.state, log: () => { }, requester: async () => null,
      sessionExists: async () => true, push: async () => ({}), now: () => t1 + S.RETAIN_MS,
    });
    later.boot();
    await later.tick();
    assert.equal(fs.existsSync(dir), false, 'gone 24 h after it ended');
  } finally { await h.close(); }
});

test('D8: the push carries no frame and no secret; a failing push never blocks the share; open shares ride the digest', async () => {
  const h = await harness();
  try {
    const r = await call(h, 'POST', '/v1/shares', { body: { session: 'alpha', kind: 'screenshot', reason: 'is the [dialog] open?' } });
    assert.equal(r.status, 201);
    await sleep(20);
    assert.equal(h.pushes.length, 1);
    const p = h.pushes[0];
    assert.equal(p.kind, 'share_request');
    assert.deepEqual(p.payload, { shareId: r.body.share.id, session: 'alpha', kind: 'screenshot', reason: 'is the (dialog) open?' });
    assert.ok(!p.options || p.options.length === 0, 'no options');
    assert.ok(!/data|base64|token|secret/i.test(Object.keys(p).join(' ')));
    const d0 = digest([{ name: 'alpha', state: 'idle' }], []);
    assert.equal(withShares(d0, []).hash, d0.hash, 'no share, the same hash as before');
    const d1 = withShares(d0, h.hub.openViews());
    assert.notEqual(d1.hash, d0.hash);
    assert.deepEqual(d1.shares.map((s) => [s.id, s.state]), [[r.body.share.id, 'offered']]);
    await call(h, 'POST', `/v1/shares/${r.body.share.id}/accept`, { client: 'phone-1', body: { target: 'screen' } });
    assert.notEqual(withShares(d0, h.hub.openViews()).hash, d1.hash, 'an Accept wakes a parked client');
  } finally { await h.close(); }
  for (const bad of [async () => { throw new Error('fcm down'); }, () => { throw new Error('sync throw'); }, () => new Promise(() => { })]) {
    const g = await harness({ push: bad });
    try {
      const r = await call(g, 'POST', '/v1/shares', { body: { session: 'beta', kind: 'watch', reason: 'r' } });
      assert.equal(r.status, 201);
      assert.equal(g.hub.openViews()[0].state, 'offered');
    } finally { await g.close(); }
  }
});

test('D1+D6 through the spool: a session sees, watches and stops only its own share; a learned id leaks nothing', async () => {
  const h = await harness({ hub: { frameGapMs: 0 } });
  try {
    const id = await liveShare(h, 'alpha');
    const bytes = png(100, 50, 7);
    assert.equal((await frame(h, id, 'phone-1', 1, bytes)).status, 201);
    const mine = await spool(h, 'alpha', 'shot', { shareId: id });
    assert.equal(mine.ok, true);
    assert.equal(Buffer.from(mine.data, 'base64').equals(bytes), true, 'the stored bytes, base64');
    assert.equal(mine.frame.mime, 'image/png');
    for (const kind of ['shot', 'next', 'stop']) {
      const theirs = await spool(h, 'beta', kind, { shareId: id, timeoutSec: 1 });
      assert.equal(theirs.ok, false, kind);
      assert.equal(theirs.data, undefined, `${kind}: no bytes`);
      assert.doesNotMatch(JSON.stringify(theirs), /iVBOR/, `${kind}: no image in any field`);
    }
    assert.equal((await spool(h, 'beta', 'shot', {})).ok, false, 'beta has no share of its own');
    assert.equal(h.hub.openViews()[0].state, 'live', 'beta\'s stop did nothing');
    // watch_next: only newer than what alpha was given; its timeout is said, not an image.
    const none = await spool(h, 'alpha', 'next', { shareId: id, timeoutSec: 1 }, 5000);
    assert.deepEqual([none.ok, none.timeout], [false, true]);
    assert.equal((await frame(h, id, 'phone-1', 2, png(100, 50, 9))).status, 201);
    const next = await spool(h, 'alpha', 'next', { shareId: id, timeoutSec: 2 });
    assert.equal(next.frame.seq, 2);
    // The requester check refuses: nothing is offered, nothing is read.
    const g = await harness({ requester: async () => 'the request was not written by the process it names' });
    try {
      const refused = await spool(g, 'beta', 'ask', { kind: 'watch', reason: 'r' });
      assert.equal(refused.state, null);
      assert.match(refused.error, /not written by the process/);
      assert.deepEqual(g.hub.listViews(), []);
    } finally { await g.close(); }
    const stop = await spool(h, 'alpha', 'stop', { shareId: id });
    assert.deepEqual([stop.ok, h.hub.listViews()[0].endedBy], [true, 'session']);
    const after = await spool(h, 'alpha', 'shot', { shareId: id });
    assert.equal(after.ok, false);
    assert.equal(after.data, undefined, 'no frame of an ended share');
  } finally { await h.close(); }
});

/** A JSON-RPC driver for the MCP server as a process. */
function mcp(env) {
  const child = spawn(process.execPath, [MCP], { env: { PATH: process.env.PATH, ...env }, stdio: ['pipe', 'pipe', 'pipe'] });
  let buf = '';
  const waiting = new Map();
  child.stdout.on('data', (c) => {
    buf += c;
    let nl;
    while ((nl = buf.indexOf('\n')) >= 0) {
      const msg = JSON.parse(buf.slice(0, nl));
      buf = buf.slice(nl + 1);
      const w = waiting.get(msg.id);
      if (w) { waiting.delete(msg.id); w(msg); }
    }
  });
  let n = 0;
  const rpc = (method, params) => new Promise((resolve) => {
    n += 1;
    waiting.set(n, resolve);
    child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', id: n, method, params })}\n`);
  });
  return { child, rpc, tool: (name, args) => rpc('tools/call', { name, arguments: args }).then((m) => m.result) };
}

test('D6: the MCP tools: the image block is the stored frame, watch_next only newer, its timeout and the ask bound are text', async () => {
  const h = await harness({ hub: { frameGapMs: 0 } });
  const ticker = setInterval(() => { h.hub.tick().catch(() => { }); }, 40);
  const m = mcp({ HUGINN_SESSION_NAME: 'alpha', HUGINN_APPD_STATE_DIR: h.state, HUGINN_START_POLL_MS: '30' });
  const slow = mcp({ HUGINN_SESSION_NAME: 'alpha', HUGINN_APPD_STATE_DIR: path.join(h.tmp, 'nobody'), HUGINN_SHARE_ASK_WAIT_MS: '700' });
  try {
    const names = (await m.rpc('tools/list', {})).result.tools.map((t) => t.name);
    for (const t of ['send_file', 'start_session', 'report', 'reports', 'screen_share_request', 'screenshot', 'watch_start', 'watch_stop', 'watch_next']) {
      assert.ok(names.includes(t), t);
    }
    const none = await m.tool('screenshot', {});
    assert.equal(none.isError, true);
    assert.match(none.content[0].text, /screen_share_request/);
    const asking = m.tool('screen_share_request', { kind: 'watch', reason: 'see the failing test' });
    let offered = null;
    for (let i = 0; i < 200 && !offered; i++) { await sleep(25); offered = h.hub.openViews()[0] || null; }
    assert.ok(offered, 'the request reached the hub');
    assert.equal(offered.reason, 'see the failing test');
    assert.equal((await call(h, 'POST', `/v1/shares/${offered.id}/accept`, { client: 'phone-1', body: { target: 'window' } })).status, 200);
    const asked = JSON.parse((await asking).content[0].text);
    assert.deepEqual(asked, { state: 'accepted', shareId: offered.id });
    const one = png(100, 50, 3);
    assert.equal((await frame(h, offered.id, 'phone-1', 1, one)).status, 201);
    const shot = await m.tool('screenshot', { shareId: offered.id });
    assert.deepEqual(shot.content[0], { type: 'image', data: one.toString('base64'), mimeType: 'image/png' });
    assert.equal(shot.content[1].type, 'text');
    const t0 = Date.now();
    const quiet = await m.tool('watch_next', { shareId: offered.id, timeoutSec: 1 });
    assert.match(quiet.content[0].text, /no change in 1 s/);
    assert.ok(Date.now() - t0 < 6000);
    const waiting = m.tool('watch_next', { shareId: offered.id, timeoutSec: 10 });
    await sleep(300);
    const two = png(100, 50, 4);
    assert.equal((await frame(h, offered.id, 'phone-1', 2, two)).status, 201);
    const next = await waiting;
    assert.equal(next.content[0].data, two.toString('base64'), 'the frame newer than the last one given');
    const stopped = await m.tool('watch_stop', { shareId: offered.id });
    assert.match(stopped.content[0].text, /"stopped":true/);
    const gone = await m.tool('screenshot', { shareId: offered.id });
    assert.equal(gone.isError, true);
    assert.ok(gone.content.every((c) => c.type === 'text'), 'no image of an ended share');
    assert.equal((await m.tool('screen_share_request', { kind: 'watch', reason: 'x'.repeat(201) })).content[0].text.includes('200'), true);
    const t1 = Date.now();
    const unanswered = JSON.parse((await slow.tool('screen_share_request', { kind: 'screenshot', reason: 'r' })).content[0].text);
    assert.equal(unanswered.state, null);
    assert.ok(Date.now() - t1 < 5000, 'the ask gives up at its bound');
    assert.equal(S.ASK_WAIT_MS, 125_000, 'the bound: never past 125 s');
  } finally {
    clearInterval(ticker);
    m.child.kill();
    slow.child.kill();
    await h.close();
  }
});

test('an ask the MCP side withdraws closes its card: the offer ends as the session\'s', async () => {
  const h = await harness();
  try {
    const id = rp.fileRequest(h.state, 'alpha', 'ask', { kind: 'watch', reason: 'r' }, { spool: S.SPOOL });
    await h.hub.tick();
    assert.equal(h.hub.openViews()[0].state, 'offered');
    await rp.awaitAnswer(h.state, 'alpha', id, { waitMs: 0, spool: S.SPOOL });   // gives up: the request goes
    await h.hub.tick();
    assert.deepEqual(h.hub.openViews(), []);
    assert.deepEqual([h.hub.listViews()[0].state, h.hub.listViews()[0].endedBy], ['ended', 'session']);
  } finally { await h.close(); }
});
