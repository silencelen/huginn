'use strict';
// Screen shares: EVERY stop is the person's Stop. A stop call from any client,
// with any `by`, and the session's own stop end the share, and no frame not yet
// handed to the session is ever handed over, a screenshot share's one frame
// included. A client cannot tell Android's own "Stop sharing" (MediaProjection
// onStop) from the end of its own capture, so `{by: "client"}` from the
// accepted client withholds exactly like the person's Stop on another client.
// The client never calls stop after its own screenshot frame: it just stops
// capturing, and the share ends once the session has been given the frame.
//
// This replaces the last round's exception (a client stop right after its frame
// still handed that frame over once) and the re-check of it (check-c1fix-1: a
// later Stop logged "withheld" for a frame the session already had): there is
// no kept frame any more, so no such line either.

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

async function harness(tag) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `shares-shotstop-${tag}-`));
  const state = path.join(tmp, 'state');
  const lines = [];
  const hub = createHub({
    dataDir: path.join(tmp, 'data'),
    stateDir: state,
    log: (l) => lines.push(l),
    requester: async () => null,
    sessionExists: async (n) => n === 'alpha',
    push: async () => ({ sent: 0, dead: 0, failed: 0 }),
  });
  hub.boot();
  const server = http.createServer((req, res) => {
    hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const h = {
    tmp, state, hub, lines, base: `http://127.0.0.1:${server.address().port}`,
    async share(kind = 'screenshot') {
      const c = await json(h.base, 'POST', '/v1/shares', null, { session: 'alpha', kind, reason: 'see the error dialog' });
      assert.equal(c.status, 201);
      const id = c.body.share.id;
      assert.equal((await json(h.base, 'POST', `/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' })).status, 200);
      return id;
    },
    async frame(id, seq, buf = png(100, 50)) {
      const res = await fetch(`${h.base}/v1/shares/${id}/frames`, {
        method: 'POST',
        headers: {
          'x-huginn-client': 'phone-1', 'content-type': 'image/png', 'x-huginn-share-seq': String(seq),
          'x-huginn-share-at': String(Date.now()), 'x-huginn-share-size': '100x50',
        },
        body: buf,
      });
      return res.status;
    },
    stop: (id, client, body = {}) => json(h.base, 'POST', `/v1/shares/${id}/stop`, client, body),
    /** File Claude's next call ([kind]: shot, next or stop) in the spool; returns its id. */
    file: (kind, args) => rp.fileRequest(state, 'alpha', kind, args, { spool: S.SPOOL }),
    /** Tick until request [rid] is answered (or [tries] ticks pass); the answer, or null. */
    async answer(rid, tries = 100) {
      let a = null;
      try {
        for (let i = 0; i < tries && !a; i++) {
          await hub.tick();
          a = rp.claimAnswer(state, 'alpha', rid, { spool: S.SPOOL });
          if (!a) await sleep(20);
        }
      } finally { if (a) await rp.awaitAnswer(state, 'alpha', rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null); }
      return a;
    },
    async ask(kind, args) { return h.answer(h.file(kind, args)); },
    view: (id) => hub.listViews().find((s) => s.id === id),
    async close() {
      server.closeAllConnections();
      await new Promise((r) => server.close(r));
      fs.rmSync(tmp, { recursive: true, force: true });
    },
  };
  return h;
}

const STOPS = [
  ['phone-1', { by: 'client' }, 'client'],   // the accepted client: its capture ended (Android's own "Stop sharing")
  ['phone-1', {}, 'user'],
  ['phone-1', { by: 'user' }, 'user'],
  ['phone-1', { by: 'session' }, 'user'],     // a client cannot speak for the session
  ['laptop-2', {}, 'user'],
  ['laptop-2', { by: 'client' }, 'user'],     // "client" only from the accepted client
];

test('every stop call withholds the screenshot frame the session was not given yet: any client, any by', async () => {
  for (const [who, body, endedBy] of STOPS) {
    const h = await harness('every');
    const tag = `${who} ${JSON.stringify(body)}`;
    try {
      const id = await h.share();
      assert.equal(await h.frame(id, 1), 201, tag);
      assert.equal((await h.stop(id, who, body)).status, 200, tag);
      assert.deepEqual([h.view(id).state, h.view(id).endedBy], ['ended', endedBy], tag);
      const shot = await h.ask('shot', { shareId: id });
      assert.equal(shot && shot.ok, false, `${tag}: the frame was handed over after a stop: ${JSON.stringify(shot).slice(0, 160)}`);
      assert.equal(shot.data, undefined, tag);
      assert.equal(shot.ended, true, tag);
      const next = await h.ask('next', { shareId: id, timeoutSec: 1 });
      assert.equal(next.ok, false, tag);
      assert.equal(next.data, undefined, tag);
      assert.equal(await h.frame(id, 2), 409, `${tag}: no frame is taken after a stop`);
      const latest = await fetch(`${h.base}/v1/shares/${id}/frames/latest`);
      assert.equal(latest.status, 404, `${tag}: not even for a preview`);
    } finally { await h.close(); }
  }
});

test('the re-check\'s path under the new rule: a client stop after the frame, then the person\'s Stop elsewhere; nothing handed over, nothing untrue logged', async () => {
  const h = await harness('recheck');
  try {
    const id = await h.share();
    assert.equal(await h.frame(id, 1), 201);
    // The client says its capture ended right after its frame: that is a Stop too.
    assert.equal((await h.stop(id, 'phone-1', { by: 'client' })).status, 200);
    const a = await h.ask('shot', { shareId: id });
    assert.equal(a && a.ok, false, `the session was handed the frame: ${JSON.stringify(a).slice(0, 160)}`);
    assert.equal(a.data, undefined);
    // The person presses Stop on another client as well: nothing changes, and it is said once.
    const again = await h.stop(id, 'laptop-1');
    assert.equal(again.status, 200);
    assert.deepEqual([again.body.share.state, again.body.share.endedBy], ['ended', 'client'], 'the share stays as it ended');
    assert.deepEqual(h.lines.filter((l) => /withheld|kept/.test(l)), [], 'no line about a kept or withheld screenshot');
    assert.equal(h.lines.filter((l) => l.includes(id) && /\bended\b/.test(l)).length, 1, `one line for the end: ${h.lines.join(' | ')}`);
  } finally { await h.close(); }
});

test('a stop while Claude\'s screenshot call waits for the frame answers it with no frame; the late frame is refused', async () => {
  for (const [who, body] of [['phone-1', { by: 'client' }], ['laptop-2', {}]]) {
    const h = await harness('waiting');
    const tag = `${who} ${JSON.stringify(body)}`;
    try {
      const id = await h.share();
      const rid = h.file('shot', { shareId: id });
      await h.hub.tick();
      assert.equal(h.hub.held.size, 1, `${tag}: the call waits for the client's frame`);
      assert.equal((await h.stop(id, who, body)).status, 200, tag);
      const a = await h.answer(rid);
      assert.equal(a && a.ok, false, tag);
      assert.equal(a.data, undefined, tag);
      assert.equal(await h.frame(id, 1), 409, `${tag}: the frame that comes after the stop is refused`);
      assert.equal(fs.readdirSync(path.join(h.hub.root, id)).filter((n) => /^\d+\./.test(n)).length, 0, `${tag}: nothing stored`);
    } finally { await h.close(); }
  }
});

test('the session\'s own stop withholds a stored frame it was not given, of a screenshot or a watch share', async () => {
  for (const kind of ['screenshot', 'watch']) {
    const h = await harness(`session-${kind}`);
    try {
      const id = await h.share(kind);
      assert.equal(await h.frame(id, 1), 201);
      const s = await h.ask('stop', { shareId: id });
      assert.equal(s && s.ok, true, JSON.stringify(s));
      assert.equal(s.endedBy, 'session');
      for (const [k, args] of [['shot', { shareId: id }], ['next', { shareId: id, timeoutSec: 1 }]]) {
        const a = await h.ask(k, args);
        assert.equal(a.ok, false, `${kind} ${k}`);
        assert.equal(a.data, undefined, `${kind} ${k}`);
      }
    } finally { await h.close(); }
  }
});

test('a watch share: a client stop withholds every frame newer than the last one the session was given', async () => {
  const h = await harness('watch');
  try {
    const id = await h.share('watch');
    assert.equal(await h.frame(id, 1), 201);
    const first = await h.ask('next', { shareId: id, timeoutSec: 1 });
    assert.equal(first.ok, true, 'the first frame, while the share is live');
    await sleep(S.FRAME_GAP_MS + 100);
    assert.equal(await h.frame(id, 2), 201);
    assert.equal((await h.stop(id, 'phone-1', { by: 'client' })).status, 200);
    const next = await h.ask('next', { shareId: id, timeoutSec: 1 });
    assert.equal(next.ok, false);
    assert.equal(next.data, undefined, 'frame 2 is withheld');
  } finally { await h.close(); }
});

test('the pure rule: no stop keeps a frame, a share has no "kept", and frameFor hands nothing of a share that is not open', () => {
  const T0 = 1_800_000_000_000;
  for (const by of ['client', 'user', 'session']) {
    const reg = S.newRegistry();
    const { share: s } = S.offer(reg, { session: 'alpha', kind: 'screenshot', reason: 'see it', now: T0 });
    assert.equal(Object.hasOwn(s, 'kept'), false, 'a share carries no kept frame');
    S.accept(reg, s.id, { clientId: 'phone-1', target: 'screen', now: T0 + 1 });
    S.noteFrame(s, { seq: 4, at: T0 + 2, w: 100, h: 50, mime: 'image/png', bytes: 233 }, { now: T0 + 2, replayMs: 600_000 });
    assert.equal(S.frameFor(s).seq, 4, 'live: the frame is there');
    const r = S.stop(reg, s.id, { by, now: T0 + 3 });
    assert.equal(r.share.state, 'ended', by);
    assert.equal(Object.hasOwn(s, 'kept'), false, `${by}: nothing kept`);
    // The options the old exception read change nothing now.
    assert.equal(S.frameFor(s, { forSession: true, now: T0 + 4 }), null, `${by}: not for the session`);
    assert.equal(S.frameFor(s), null, `${by}: not for a preview`);
    const twice = S.stop(reg, s.id, { by: 'user', now: T0 + 5 });
    assert.equal(twice.already, true, `${by}: a second stop is a no-op`);
    assert.equal(twice.withheld, undefined, `${by}: and says nothing was withheld`);
  }
});
