'use strict';
// Screen shares across a daemon restart (CONTRACT, decided): the restart ends
// every open share (endedBy "daemon"); an ask still parked in the spool after
// it is answered `{state: "ended", endedBy: "daemon"}` and never offered again
// (no second card, no second push); the 60 s wait after a Decline or an expiry
// survives the restart, derived from the stored shares at boot.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const S = require('../lib/shares');
const rp = require('../lib/projectreports');
const { createHub } = require('../lib/sharehub');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** One daemon's hub on the shared dirs, with its own clock and push log, served on a loopback port. */
async function daemon(tmp, clock, pushes) {
  const hub = createHub({
    dataDir: path.join(tmp, 'data'),
    stateDir: path.join(tmp, 'state'),
    log: () => { },
    requester: async () => null,
    sessionExists: async (n) => n === 'alpha',
    push: async (a) => { pushes.push(a); return { sent: 1, dead: 0, failed: 0 }; },
    now: () => (clock.t === null ? Date.now() : clock.t),
  });
  hub.boot();
  const server = http.createServer((req, res) => {
    hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  return {
    hub,
    async post(p, body, client) {
      const res = await fetch(base + p, {
        method: 'POST',
        headers: { 'content-type': 'application/json', ...(client ? { 'x-huginn-client': client } : {}) },
        body: JSON.stringify(body || {}),
      });
      return { status: res.status, body: await res.json().catch(() => null), retryAfter: res.headers.get('retry-after') };
    },
    async close() {
      server.closeAllConnections();
      await new Promise((r) => server.close(r));
    },
  };
}

test('an ask parked across a restart is answered ended by the daemon and never offered again', async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'shares-restart-ask-'));
  const state = path.join(tmp, 'state');
  const clock = { t: null };
  const before = [];
  const after = [];
  const a = await daemon(tmp, clock, before);
  let b = null;
  // The MCP side asks and keeps waiting (it holds the request open) while the daemon restarts.
  const rid = rp.fileRequest(state, 'alpha', 'ask', { kind: 'screenshot', reason: 'see the dialog' }, { spool: S.SPOOL });
  try {
    await a.hub.tick();
    assert.equal(before.length, 1, 'offered and pushed once');
    const id = a.hub.listViews()[0].id;
    assert.equal(rp.claimAnswer(state, 'alpha', rid, { spool: S.SPOOL }), null, 'waiting for the person');
    await a.close();

    await sleep(5);
    b = await daemon(tmp, clock, after);
    let ans = null;
    for (let i = 0; i < 20 && !ans; i++) {
      await b.hub.tick();
      ans = rp.claimAnswer(state, 'alpha', rid, { spool: S.SPOOL });
    }
    assert.deepEqual(ans, { state: 'ended', endedBy: 'daemon', shareId: id });
    assert.equal(after.length, 0, 'no second push');
    const views = b.hub.listViews();
    assert.deepEqual(views.map((v) => [v.id, v.state, v.endedBy]), [[id, 'ended', 'daemon']], 'no second card');
  } finally {
    await rp.awaitAnswer(state, 'alpha', rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null);
    if (b) await b.close();
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('an ask filed while the daemon was down is answered the same: ended by the daemon, no card', async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'shares-restart-down-'));
  const state = path.join(tmp, 'state');
  const clock = { t: null };
  const pushes = [];
  const rid = rp.fileRequest(state, 'alpha', 'ask', { kind: 'watch', reason: 'watch the build' }, { spool: S.SPOOL });
  await sleep(5);
  const b = await daemon(tmp, clock, pushes);
  try {
    await b.hub.tick();
    assert.deepEqual(rp.claimAnswer(state, 'alpha', rid, { spool: S.SPOOL }), { state: 'ended', endedBy: 'daemon', shareId: null });
    assert.equal(pushes.length, 0);
    assert.equal(b.hub.listViews().length, 0);
    // An ask filed after the start is offered as usual.
    const next = rp.fileRequest(state, 'alpha', 'ask', { kind: 'watch', reason: 'watch the build' }, { spool: S.SPOOL });
    try {
      await b.hub.tick();
      assert.equal(pushes.length, 1);
      assert.equal(b.hub.listViews()[0].state, 'offered');
    } finally { await rp.awaitAnswer(state, 'alpha', next, { waitMs: 0, spool: S.SPOOL }).catch(() => null); }
  } finally {
    await rp.awaitAnswer(state, 'alpha', rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null);
    await b.close();
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('the 60 s wait after a Decline or an expiry survives a restart', async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'shares-restart-quiet-'));
  const clock = { t: Date.now() };
  const pushes = [];
  let d = await daemon(tmp, clock, pushes);
  try {
    // A Decline at T.
    const T = clock.t;
    const c = await d.post('/v1/shares', { session: 'alpha', kind: 'watch', reason: 'watch the build' });
    assert.equal(c.status, 201);
    assert.equal((await d.post(`/v1/shares/${c.body.share.id}/decline`)).status, 200);
    await d.close();

    clock.t = T + 10_000;
    d = await daemon(tmp, clock, pushes);
    const r = await d.post('/v1/shares', { session: 'alpha', kind: 'watch', reason: 'watch the build' });
    assert.equal(r.status, 429, JSON.stringify(r.body));
    assert.equal(r.retryAfter, '50');
    await d.close();

    // An expiry at T + 61 s + 120 s; a restart 30 s later.
    clock.t = T + S.QUIET_MS + 1_000;
    d = await daemon(tmp, clock, pushes);
    const e = await d.post('/v1/shares', { session: 'alpha', kind: 'watch', reason: 'watch the build' });
    assert.equal(e.status, 201, 'the wait is over');
    clock.t += S.OFFER_MS;
    await d.hub.tick();
    assert.equal(d.hub.listViews().find((v) => v.id === e.body.share.id).state, 'expired');
    const expiredAt = clock.t;
    await d.close();

    clock.t = expiredAt + 30_000;
    d = await daemon(tmp, clock, pushes);
    const q = await d.post('/v1/shares', { session: 'alpha', kind: 'watch', reason: 'watch the build' });
    assert.equal(q.status, 429, JSON.stringify(q.body));
    assert.equal(q.retryAfter, '30');
    await d.close();

    clock.t = expiredAt + S.QUIET_MS;
    d = await daemon(tmp, clock, pushes);
    assert.equal((await d.post('/v1/shares', { session: 'alpha', kind: 'watch', reason: 'watch the build' })).status, 201);

    // A share that ended any other way leaves no wait behind it.
    const pure = S.newRegistry();
    S.restoreQuiet(pure, [
      { session: 'a', state: 'declined', endedAt: 1_000 },
      { session: 'b', state: 'expired', endedAt: 2_000 },
      { session: 'c', state: 'ended', endedBy: 'user', endedAt: 2_000 },
      { session: 'd', state: 'ended', endedBy: 'daemon', endedAt: 2_000 },
      { session: 'e', state: 'declined', endedAt: 99_000_000 },
    ], 2_500);
    assert.deepEqual([...pure.quiet.entries()].sort(), [['a', 61_000], ['b', 62_000], ['e', 2_500 + S.QUIET_MS]],
      'from endedAt, never past now + 60 s (a clock that went back)');
  } finally {
    await d.close().catch(() => null);
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});
