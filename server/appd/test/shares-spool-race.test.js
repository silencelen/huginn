'use strict';
// Screen shares: the spool tick's list against an answer a ROUTE gives. tick()
// lists the spool once, then awaits each new request's requester check in
// turn. A frame (or an Accept) that lands meanwhile answers a HELD request
// through settle(): the answer is written, the req.json unlinked. The tick
// then reaches that request in its old list, no longer held. It must not
// take() it again: the MCP side still holds the request's fd until it claims
// (it polls every 200 ms), so the real requester check would pass, and a
// second answer ("no open screen share", a 409) would replace the first: the
// person accepted, the frame was taken, the share is over, and Claude never
// gets the image. Two guards, both tested: the tick re-checks that a request
// is still unanswered right before take(), and an answer never replaces one
// that is there (lib/projectreports.js answer(): link(), not rename over).

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const S = require('../lib/shares');
const rp = require('../lib/projectreports');
const { createHub } = require('../lib/sharehub');

function png(w, h) {
  const b = Buffer.alloc(33 + 200, 0);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(b, 0);
  b.writeUInt32BE(13, 8);
  b.write('IHDR', 12, 'latin1');
  b.writeUInt32BE(w, 16);
  b.writeUInt32BE(h, 20);
  return b;
}

async function json(base, method, p, client, body) {
  const res = await fetch(base + p, {
    method,
    headers: { ...(client ? { 'x-huginn-client': client } : {}), 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: res.status, body: await res.json().catch(() => null) };
}

async function sendFrame(base, id, seq, buf) {
  return fetch(`${base}/v1/shares/${id}/frames`, {
    method: 'POST',
    headers: {
      'x-huginn-client': 'phone-1', 'content-type': 'image/png', 'x-huginn-share-seq': String(seq),
      'x-huginn-share-at': String(Date.now()), 'x-huginn-share-size': '100x50',
    },
    body: buf,
  });
}

/**
 * A hub whose requester check is the daemon's own (requesterProblem: the pid
 * holds the request's inode and runs in a pane of the session; every "pane"
 * here is this process). beta's tmux answer is slow while `gate.p` is set (a
 * loaded host): that is the whole window. `checks` counts the checks per request.
 */
async function harness(tag) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `shares-race-${tag}-`));
  const state = path.join(tmp, 'state');
  const gate = { p: null };
  const checks = new Map();
  const hub = createHub({
    dataDir: path.join(tmp, 'data'),
    stateDir: state,
    log: () => { },
    requester: async (r) => {
      checks.set(r.id, (checks.get(r.id) || 0) + 1);
      if (r.session === 'beta' && gate.p) await gate.p;
      return rp.requesterProblem(r, [process.pid]);
    },
    sessionExists: async (n) => ['alpha', 'beta'].includes(n),
    push: async () => ({ sent: 0, dead: 0, failed: 0 }),
  });
  hub.boot();
  const server = http.createServer((req, res) => {
    hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const filed = [];
  const h = {
    tmp, state, hub, gate, checks, filed, base: `http://127.0.0.1:${server.address().port}`,
    file(session, kind, args, now = Date.now()) {
      const id = rp.fileRequest(state, session, kind, args, { spool: S.SPOOL, now });
      filed.push([session, id]);
      return id;
    },
    /** Hold the beta check: returns the function that lets it go. */
    hold() { let open; gate.p = new Promise((r) => { open = r; }); return () => { gate.p = null; open(); }; },
    async close() {
      for (const [s, rid] of filed) await rp.awaitAnswer(state, s, rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null);
      server.closeAllConnections();
      await new Promise((r) => server.close(r));
      fs.rmSync(tmp, { recursive: true, force: true });
    },
  };
  return h;
}

test('a frame answer given while the tick awaits another request is not overwritten by the stale snapshot', async () => {
  const h = await harness('shot');
  try {
    const c = await json(h.base, 'POST', '/v1/shares', null, { session: 'alpha', kind: 'screenshot', reason: 'see the dialog' });
    assert.equal(c.status, 201);
    const id = c.body.share.id;
    assert.equal((await json(h.base, 'POST', `/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' })).status, 200);

    // alpha's MCP side calls screenshot: held, no frame yet.
    const shot = h.file('alpha', 'shot', { shareId: id });
    await h.hub.tick();
    assert.ok(h.hub.held.has(`alpha/${shot}`), 'the screenshot is held for the frame');

    // beta files anything, a moment older, so it is first in the tick's list.
    h.file('beta', 'stop', { shareId: crypto.randomUUID() }, Date.now() - 5000);
    const open = h.hold();
    const tk = h.hub.tick();   // lists [beta, alpha's shot]; waits on beta's check

    // The client's frame lands meanwhile: alpha's screenshot is answered with it.
    const buf = png(100, 50);
    assert.equal((await sendFrame(h.base, id, 1, buf)).status, 201);
    const ansFile = path.join(h.state, '.shares', 'alpha', `${shot}.ans`);
    assert.equal(JSON.parse(fs.readFileSync(ansFile, 'utf8')).ok, true, 'the frame answer is in the spool');

    open();
    await tk;
    const got = rp.claimAnswer(h.state, 'alpha', shot, { spool: S.SPOOL });
    assert.equal(got && got.ok, true, `the frame answer was replaced by: ${JSON.stringify(got).slice(0, 220)}`);
    assert.equal(Buffer.from(got.data, 'base64').equals(buf), true);
    assert.equal(h.checks.get(shot), 1, 'the answered request was not taken a second time');
  } finally { await h.close(); }
});

test('an Accept that answers a held ask while the tick awaits another request stays the answer (never a 409)', async () => {
  const h = await harness('ask');
  try {
    const ask = h.file('alpha', 'ask', { kind: 'screenshot', reason: 'see the dialog' });
    await h.hub.tick();
    assert.ok(h.hub.held.has(`alpha/${ask}`), 'the ask waits for the person');
    const id = h.hub.listViews().find((s) => s.session === 'alpha').id;

    h.file('beta', 'stop', { shareId: crypto.randomUUID() }, Date.now() - 5000);
    const open = h.hold();
    const tk = h.hub.tick();   // lists [beta, alpha's ask]; waits on beta's check
    assert.equal((await json(h.base, 'POST', `/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' })).status, 200);
    open();
    await tk;

    const got = rp.claimAnswer(h.state, 'alpha', ask, { spool: S.SPOOL });
    assert.deepEqual(got, { state: 'accepted', shareId: id }, `the Accept's answer was replaced by: ${JSON.stringify(got)}`);
    assert.equal(h.hub.listViews().find((s) => s.id === id).state, 'accepted', 'the share is still accepted');
    assert.equal(h.hub.listViews().length, 1, 'no second share was offered');
    assert.equal(h.checks.get(ask), 1, 'the answered ask was not taken a second time');
  } finally { await h.close(); }
});

test('the other order: the answered request is listed BEFORE the awaited one; one answer, the frame', async () => {
  const h = await harness('order');
  try {
    const c = await json(h.base, 'POST', '/v1/shares', null, { session: 'alpha', kind: 'screenshot', reason: 'see the dialog' });
    const id = c.body.share.id;
    assert.equal((await json(h.base, 'POST', `/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' })).status, 200);
    const shot = h.file('alpha', 'shot', { shareId: id }, Date.now() - 5000);
    await h.hub.tick();
    assert.ok(h.hub.held.has(`alpha/${shot}`));

    h.file('beta', 'stop', { shareId: crypto.randomUUID() });
    const open = h.hold();
    const tk = h.hub.tick();   // lists [alpha's shot (held: passed over), beta]; waits on beta's check
    const buf = png(100, 50);
    assert.equal((await sendFrame(h.base, id, 1, buf)).status, 201);
    open();
    await tk;
    await h.hub.tick();

    const got = rp.claimAnswer(h.state, 'alpha', shot, { spool: S.SPOOL });
    assert.equal(got && got.ok, true, JSON.stringify(got).slice(0, 200));
    assert.equal(Buffer.from(got.data, 'base64').equals(buf), true);
    assert.equal(rp.claimAnswer(h.state, 'alpha', shot, { spool: S.SPOOL }), null, 'answered once');
    assert.equal(h.checks.get(shot), 1);
  } finally { await h.close(); }
});

test('an answer never replaces one already there, in either order; a link planted as the answer is not followed', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'shares-race-ans-'));
  const outside = fs.mkdtempSync(path.join(os.tmpdir(), 'shares-race-out-'));
  const held = [];
  try {
    const dir = rp.spoolDir(tmp, 'alpha', S.SPOOL);
    const frameAns = { ok: true, shareId: 'x', data: 'AAAA' };
    const endedAns = { ok: false, ended: true, error: 'the share has ended' };
    for (const [first, second] of [[frameAns, endedAns], [endedAns, frameAns]]) {
      const id = rp.fileRequest(tmp, 'alpha', 'shot', {}, { spool: S.SPOOL });
      held.push(id);
      rp.answer(tmp, 'alpha', id, first, { spool: S.SPOOL });
      rp.answer(tmp, 'alpha', id, second, { spool: S.SPOOL });
      assert.deepEqual(rp.claimAnswer(tmp, 'alpha', id, { spool: S.SPOOL }), first, 'the first answer stays');
      assert.equal(fs.existsSync(path.join(dir, `${id}.req.json`)), false, 'the request is removed');
    }
    assert.deepEqual(fs.readdirSync(dir).filter((n) => n.endsWith('.tmp')), [], 'no temporary file is left behind');

    // A link planted where the answer goes: removed (the link, not its target), and the answer lands.
    const id = rp.fileRequest(tmp, 'alpha', 'shot', {}, { spool: S.SPOOL });
    held.push(id);
    fs.symlinkSync(path.join(outside, 'b'), path.join(dir, `${id}.ans`));
    rp.answer(tmp, 'alpha', id, frameAns, { spool: S.SPOOL });
    assert.deepEqual(fs.readdirSync(outside), [], 'nothing written through the link');
    assert.equal(fs.lstatSync(path.join(dir, `${id}.ans`)).isFile(), true);
    assert.deepEqual(rp.claimAnswer(tmp, 'alpha', id, { spool: S.SPOOL }), frameAns);
  } finally {
    for (const id of held) rp.awaitAnswer(tmp, 'alpha', id, { waitMs: 0, spool: S.SPOOL }).catch(() => null);
    fs.rmSync(tmp, { recursive: true, force: true });
    fs.rmSync(outside, { recursive: true, force: true });
  }
});
