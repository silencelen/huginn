'use strict';
// Screen shares: one stalled frame upload must not wedge the share, and a slow
// but steady one must get through. The frames route marks the share busy while
// it reads a body (one frame at a time per share). A phone whose network goes
// away mid-upload (Wi-Fi to mobile) leaves the daemon's socket open with no FIN,
// and the daemon runs with requestTimeout 0 and no socket timeout (huginn-appd.js
// HTTP_TIMEOUTS), so only the route's own deadlines end that read: no byte of the
// body for FRAME_IDLE_MS (15 s), or the body not whole FRAME_TOTAL_MS (120 s)
// after it began, and the upload is answered 408 and cut; busy is cleared either
// way, and the next upload from the accepted client is taken. A body that keeps
// coming, however slowly, is not cut before the overall cap: the last round's
// 30 s whole-body deadline cut every slow upload. The deadlines are injected
// short here (frameIdleMs, frameTotalMs); the defaults are asserted, and one slow
// upload runs against them for real (about 33 s).

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const net = require('node:net');
const S = require('../lib/shares');
const { createHub } = require('../lib/sharehub');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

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

async function harness(tag, hubOpts = {}) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `shares-deadline-${tag}-`));
  const hub = createHub({
    dataDir: path.join(tmp, 'data'),
    stateDir: path.join(tmp, 'state'),
    log: () => { },
    requester: async () => null,
    sessionExists: async (n) => n === 'alpha',
    push: async () => ({ sent: 0, dead: 0, failed: 0 }),
    ...hubOpts,
  });
  hub.boot();
  // As the daemon runs it: no request timeout at all.
  const server = http.createServer({ headersTimeout: 60_000, requestTimeout: 0 }, (req, res) => {
    hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  const socks = [];
  const timers = [];
  const h = {
    tmp, hub, port, base: `http://127.0.0.1:${port}`,
    async liveShare() {
      const c = await json(h.base, 'POST', '/v1/shares', null, { session: 'alpha', kind: 'watch', reason: 'watch the build' });
      assert.equal(c.status, 201);
      const id = c.body.share.id;
      assert.equal((await json(h.base, 'POST', `/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' })).status, 200);
      return id;
    },
    /** Headers and the first [first] bytes of frame [seq], then nothing: the phone's network is gone. */
    async stalled(id, seq, body, first = 40) {
      const sock = net.connect(port, '127.0.0.1');
      socks.push(sock);
      await new Promise((r) => sock.once('connect', r));
      sock.got = '';
      sock.on('data', (d) => { sock.got += d.toString('latin1'); });
      sock.on('error', () => { });
      sock.cut = new Promise((r) => sock.once('close', r));
      sock.write(`POST /v1/shares/${id}/frames HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Huginn-Client: phone-1\r\n`
        + `Content-Type: image/png\r\nX-Huginn-Share-Seq: ${seq}\r\nX-Huginn-Share-At: ${Date.now()}\r\n`
        + `X-Huginn-Share-Size: 100x50\r\nContent-Length: ${body.length}\r\n\r\n`);
      sock.write(body.subarray(0, first));
      return sock;
    },
    /** The rest of [body] from [from], [step] bytes every [everyMs]: a slow link that keeps sending. */
    drip(sock, body, from, step, everyMs) {
      let i = from;
      const t = setInterval(() => {
        if (sock.destroyed || i >= body.length) { clearInterval(t); return; }
        sock.write(body.subarray(i, Math.min(body.length, i + step)));
        i += step;
      }, everyMs);
      timers.push(t);
      return t;
    },
    async frame(id, seq, body) {
      const res = await fetch(`${h.base}/v1/shares/${id}/frames`, {
        method: 'POST',
        headers: {
          'x-huginn-client': 'phone-1', 'content-type': 'image/png', 'x-huginn-share-seq': String(seq),
          'x-huginn-share-at': String(Date.now()), 'x-huginn-share-size': '100x50',
        },
        body,
      });
      return { status: res.status, body: await res.json().catch(() => null) };
    },
    stored: (id) => fs.readdirSync(path.join(hub.root, id)).filter((n) => /^\d+\./.test(n)),
    async close() {
      for (const t of timers) clearInterval(t);
      for (const s of socks) s.destroy();
      server.closeAllConnections();
      await new Promise((r) => server.close(r));
      fs.rmSync(tmp, { recursive: true, force: true });
    },
  };
  return h;
}

const within = (p, ms) => Promise.race([p.then(() => true), sleep(ms).then(() => false)]);
/** The status the daemon answered on [sock], waiting up to [ms]; null for none. */
async function status(sock, ms) {
  const until = Date.now() + ms;
  while (Date.now() < until) {
    const m = /^HTTP\/1\.1 (\d{3}) /.exec(sock.got);
    if (m) return Number(m[1]);
    await sleep(50);
  }
  return null;
}

test('a stalled upload does not make every later frame of the share 429', async () => {
  const h = await harness('stall', { frameIdleMs: 1_000, frameTotalMs: 10_000 });
  try {
    const id = await h.liveShare();
    const body = png(100, 50);
    await h.stalled(id, 1, body);

    // Past the silence deadline and the 2.5 s gap, the same client on its new network sends a whole frame.
    await sleep(2_700);
    const res = await h.frame(id, 2, body);
    assert.equal(res.status, 201, `the live share took no frame: ${res.status} ${JSON.stringify(res.body)}`);
    assert.deepEqual(h.stored(id), ['2.png'], 'nothing of the cut upload was stored');
  } finally { await h.close(); }
});

test('within the silence deadline the stalled upload is the one in flight (429); after it, 408 and cut', async () => {
  const h = await harness('cut', { frameIdleMs: 1_000, frameTotalMs: 10_000 });
  try {
    const id = await h.liveShare();
    const body = png(100, 50);
    const t0 = Date.now();
    const sock = await h.stalled(id, 1, body);
    await sleep(150);
    assert.equal((await h.frame(id, 2, body)).status, 429, 'one frame at a time per share');
    assert.equal(await within(sock.cut, 3_000), true, 'the daemon cut the silent upload');
    assert.ok(Date.now() - t0 >= 900, 'not before its deadline');
    assert.match(sock.got, /^HTTP\/1\.1 408 /, 'answered 408 before the cut');
    assert.equal((await h.frame(id, 3, body)).status, 201, 'the next frame is taken: busy was cleared');
  } finally { await h.close(); }
});

test('a slow but steady upload is taken: its bytes keep coming, so the silence deadline never ends it', async () => {
  const h = await harness('steady', { frameIdleMs: 1_000, frameTotalMs: 10_000 });
  try {
    const id = await h.liveShare();
    const body = png(100, 50);
    const t0 = Date.now();
    const sock = await h.stalled(id, 1, body, 33);
    h.drip(sock, body, 33, 5, 100);   // about 4 s in all: four times the silence deadline
    assert.equal(await status(sock, 8_000), 201, `cut: ${sock.got.split('\r\n')[0]}`);
    assert.ok(Date.now() - t0 >= 3_000, 'it did take longer than the silence deadline');
    assert.deepEqual(h.stored(id), ['1.png']);
  } finally { await h.close(); }
});

test('a body that never ends is cut at the overall cap, however steadily it drips; the next frame is taken', async () => {
  const h = await harness('drip', { frameIdleMs: 1_000, frameTotalMs: 2_500 });
  try {
    const id = await h.liveShare();
    const body = png(100, 50);
    const t0 = Date.now();
    const sock = await h.stalled(id, 1, body, 34);
    h.drip(sock, body, 34, 1, 100);   // about 20 s to finish
    assert.equal(await within(sock.cut, 5_000), true, 'a body still trickling in is cut at the overall cap');
    assert.ok(Date.now() - t0 >= 2_400, 'not before the cap');
    assert.match(sock.got, /^HTTP\/1\.1 408 /);
    assert.equal((await h.frame(id, 2, body)).status, 201, 'busy was cleared');
    assert.deepEqual(h.stored(id), ['2.png']);
  } finally { await h.close(); }
});

test('the defaults: 15 s with no byte, 120 s in all; the whole-body 30 s is gone', async () => {
  assert.equal(S.FRAME_IDLE_MS, 15_000);
  assert.equal(S.FRAME_TOTAL_MS, 120_000);
  assert.equal(S.FRAME_READ_MS, undefined);
  const h = await harness('default');
  try {
    assert.equal(h.hub.frameIdleMs, 15_000);
    assert.equal(h.hub.frameTotalMs, 120_000);
  } finally { await h.close(); }
});

test('with the real defaults, a steady upload that takes longer than 30 s is taken (about 33 s)', async () => {
  const h = await harness('real');
  try {
    const id = await h.liveShare();
    const body = png(100, 50);
    const t0 = Date.now();
    const sock = await h.stalled(id, 1, body, 40);
    h.drip(sock, body, 40, 1, 170);   // 193 bytes, one every 170 ms: never silent for long, whole after about 33 s
    assert.equal(await status(sock, 60_000), 201, `cut: ${sock.got.split('\r\n')[0]}`);
    assert.ok(Date.now() - t0 >= 31_000, `it took ${Date.now() - t0} ms`);
    assert.deepEqual(h.stored(id), ['1.png']);
  } finally { await h.close(); }
});
