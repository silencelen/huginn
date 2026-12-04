'use strict';
// Every end of a share withholds what its session was not handed, on disk too
// (CONTRACT, Storage). The re-check of c5dc1027 found a stop withheld the frame
// from the API while its bytes stayed on disk until the 24 h retention. Decided:
// when a share ends, for ANY reason (the person's Stop on any client, the
// session's own stop, an expiry, the session gone, a daemon restart), every
// stored frame the session was not handed is deleted at once; the frames it
// was handed (in its transcript anyway) stay until the retention. Deletions
// stay inside the share's own folder and never follow a link.
// The first test is the re-check's own (check-c1fix2-1), as it was written.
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
  const b = Buffer.alloc(233, 0);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(b, 0);
  b.writeUInt32BE(13, 8); b.write('IHDR', 12, 'latin1'); b.writeUInt32BE(w, 16); b.writeUInt32BE(h, 20);
  return b;
}

test('a withheld frame is not left readable on disk after the stop', async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'c1fix2-1-'));
  const hub = createHub({
    dataDir: path.join(tmp, 'data'), stateDir: path.join(tmp, 'state'), log: () => { },
    requester: async () => null, sessionExists: async () => true, push: async () => ({}),
  });
  hub.boot();
  const server = http.createServer((q, r) => { hub.route(q, r, new URL(q.url, 'http://x').pathname).catch(() => { }); });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  const j = async (p, c, body) => (await fetch(base + p, { method: 'POST', headers: { 'content-type': 'application/json', ...(c ? { 'x-huginn-client': c } : {}) }, body: JSON.stringify(body) })).json();
  try {
    const id = (await j('/v1/shares', null, { session: 'alpha', kind: 'screenshot', reason: 'x' })).share.id;
    await j(`/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' });
    const st = (await fetch(`${base}/v1/shares/${id}/frames`, { method: 'POST', body: png(100, 50), headers: { 'x-huginn-client': 'phone-1', 'content-type': 'image/png', 'x-huginn-share-seq': '1', 'x-huginn-share-at': String(Date.now()), 'x-huginn-share-size': '100x50' } })).status;
    assert.equal(st, 201);
    await j(`/v1/shares/${id}/stop`, 'phone-2', {});
    const dir = path.join(hub.root, id);
    const left = fs.readdirSync(dir).filter((f) => /\.(png|jpe?g)$/.test(f));
    assert.deepEqual(left, [], 'the withheld frame file is still on disk: ' + left);
  } finally { server.closeAllConnections(); await new Promise((r) => server.close(r)); fs.rmSync(tmp, { recursive: true, force: true }); }
});

// --------------------------------------------------------------- the harness

async function json(base, method, p, client, body) {
  const res = await fetch(base + p, {
    method,
    headers: { ...(client ? { 'x-huginn-client': client } : {}), 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: res.status, body: await res.json().catch(() => null) };
}

/** A hub on a scratch DATA with its own clock; `restart()` boots a second hub on the same folders. */
async function harness(tag) {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), `shares-withhold-${tag}-`));
  const state = path.join(tmp, 'state');
  const dataDir = path.join(tmp, 'data');
  const clock = { t: Date.now() };
  const alive = { v: true };
  const make = () => createHub({
    dataDir, stateDir: state, log: () => { }, requester: async () => null,
    sessionExists: async (n) => n === 'alpha' && alive.v, push: async () => ({}), now: () => clock.t, frameGapMs: 0,
  });
  const hub = make();
  hub.boot();
  const server = http.createServer((req, res) => {
    hub.route(req, res, new URL(req.url, 'http://127.0.0.1').pathname)
      .catch((e) => { console.error("stub server:", e); try { res.statusCode = 500; res.end("stub server error"); } catch { /* gone */ } });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const h = {
    tmp, hub, clock, alive, base: `http://127.0.0.1:${server.address().port}`,
    dir: (id) => path.join(hub.root, id),
    /** Every entry of the share's folder, dot files included. */
    entries: (id) => fs.readdirSync(h.dir(id)).sort(),
    /** The seqs share.json lists. */
    listed: (id) => JSON.parse(fs.readFileSync(path.join(h.dir(id), 'share.json'), 'utf8')).frames.map((f) => f.seq),
    async share(kind) {
      const c = await json(h.base, 'POST', '/v1/shares', null, { session: 'alpha', kind, reason: 'see the error dialog' });
      assert.equal(c.status, 201);
      const id = c.body.share.id;
      assert.equal((await json(h.base, 'POST', `/v1/shares/${id}/accept`, 'phone-1', { target: 'screen' })).status, 200);
      return id;
    },
    async frame(id, seq) {
      const res = await fetch(`${h.base}/v1/shares/${id}/frames`, {
        method: 'POST',
        headers: {
          'x-huginn-client': 'phone-1', 'content-type': 'image/png', 'x-huginn-share-seq': String(seq),
          'x-huginn-share-at': String(clock.t), 'x-huginn-share-size': '100x50',
        },
        body: png(100, 50),
      });
      assert.equal(res.status, 201, `frame ${seq}`);
    },
    stop: (id, client, body = {}) => json(h.base, 'POST', `/v1/shares/${id}/stop`, client, body),
    /** Claude's call ([kind]: shot, next or stop) through the spool; its answer. */
    async ask(kind, args) {
      const rid = rp.fileRequest(state, 'alpha', kind, args, { spool: S.SPOOL });
      let a = null;
      try {
        for (let i = 0; i < 100 && !a; i++) {
          await hub.tick();
          a = rp.claimAnswer(state, 'alpha', rid, { spool: S.SPOOL });
          if (!a) await sleep(20);
        }
      } finally { if (a) await rp.awaitAnswer(state, 'alpha', rid, { waitMs: 0, spool: S.SPOOL }).catch(() => null); }
      return a;
    },
    restart() { const again = make(); again.boot(); return again; },
    async close() {
      server.closeAllConnections();
      await new Promise((r) => server.close(r));
      fs.rmSync(tmp, { recursive: true, force: true });
    },
  };
  return h;
}

/**
 * A live watch share whose session was handed frames 1 and 3: frame 2 came
 * between its two watch_next calls (skipped, never handed) and frame 4 after.
 */
async function watched(h) {
  const id = await h.share('watch');
  await h.frame(id, 1);
  assert.equal((await h.ask('next', { shareId: id, timeoutSec: 1 })).frame.seq, 1);
  await h.frame(id, 2);
  await h.frame(id, 3);
  assert.equal((await h.ask('next', { shareId: id, timeoutSec: 1 })).frame.seq, 3);
  await h.frame(id, 4);
  assert.deepEqual(h.entries(id), ['1.png', '2.png', '3.png', '4.png', 'share.json']);
  return id;
}

const ENDS = [
  ['the person\'s Stop on another client', async (h, id) => { assert.equal((await h.stop(id, 'laptop-2')).status, 200); }],
  ['the accepted client\'s own stop (Android\'s "Stop sharing")', async (h, id) => {
    assert.equal((await h.stop(id, 'phone-1', { by: 'client' })).status, 200);
  }],
  ['the session\'s own stop (watch_stop)', async (h, id) => { assert.equal((await h.ask('stop', { shareId: id })).ok, true); }],
  ['the session gone', async (h) => { h.alive.v = false; h.clock.t += 10_000; await h.hub.tick(); }],
  ['a daemon restart', async (h) => { h.restart(); }],
];

// -------------------------------------------------------------------- tests

for (const [what, end] of ENDS) {
  test(`${what}: the frames the session was not handed are deleted at once; the ones it was handed stay`, async () => {
    const h = await harness('end');
    try {
      const id = await watched(h);
      await end(h, id);
      assert.deepEqual(h.entries(id), ['1.png', '3.png', 'share.json'], 'frames 2 and 4 were never handed');
      assert.deepEqual(h.listed(id), [1, 3], 'the replay ring holds only what the session saw');
      const later = h.restart();
      assert.deepEqual(h.entries(id), ['1.png', '3.png', 'share.json'], 'the handed frames survive a restart');
      assert.ok(later.listViews().some((s) => s.id === id && !S.isOpen(s)));
    } finally { await h.close(); }
  });
}

test('an expired screenshot share: the frame the session never took is deleted', async () => {
  const h = await harness('expiry');
  try {
    const id = await h.share('screenshot');
    await h.frame(id, 1);
    h.clock.t += S.SHOT_MS;
    await h.hub.tick();
    assert.deepEqual([h.hub.listViews()[0].state, h.hub.listViews()[0].endedBy], ['ended', 'expired']);
    assert.deepEqual(h.entries(id), ['share.json']);
  } finally { await h.close(); }
});

test('a screenshot the session was handed stays (it is in its transcript) until the 24 h retention', async () => {
  const h = await harness('shot');
  try {
    const id = await h.share('screenshot');
    await h.frame(id, 1);
    const shot = await h.ask('shot', { shareId: id });
    assert.equal(shot.ok, true);
    assert.equal(shot.ended, true, 'a screenshot share ends with its one frame');
    assert.deepEqual(h.entries(id), ['1.png', 'share.json']);
    h.restart();
    assert.deepEqual(h.entries(id), ['1.png', 'share.json']);
    h.clock.t += S.RETAIN_MS;
    await h.restart().tick();
    assert.equal(fs.existsSync(h.dir(id)), false, 'gone 24 h after the end');
  } finally { await h.close(); }
});

test('a restart also deletes a frame share.json never listed and a stray temp file', async () => {
  const h = await harness('sweep');
  try {
    const id = await h.share('watch');
    await h.frame(id, 1);
    assert.equal((await h.ask('next', { shareId: id, timeoutSec: 1 })).frame.seq, 1);
    await h.frame(id, 2);
    // A frame stored just before a crash (renamed into place, share.json not yet rewritten) and a temp file.
    fs.writeFileSync(path.join(h.dir(id), '3.png'), png(100, 50), { mode: 0o600 });
    fs.writeFileSync(path.join(h.dir(id), '.4.png.0123abcd.tmp'), png(100, 50), { mode: 0o600 });
    h.restart();
    assert.deepEqual(h.entries(id), ['1.png', 'share.json']);
    assert.deepEqual(h.listed(id), [1]);
  } finally { await h.close(); }
});

test('links: a frame file planted as a link is removed, never followed; a share folder planted as a link is not touched', async () => {
  const h = await harness('links');
  try {
    const outside = path.join(h.tmp, 'outside');
    fs.mkdirSync(outside);
    // A frame file swapped for a link to a file outside.
    const a = await watched(h);
    fs.renameSync(path.join(h.dir(a), '2.png'), path.join(outside, 'mine.png'));
    fs.symlinkSync(path.join(outside, 'mine.png'), path.join(h.dir(a), '2.png'));
    assert.equal((await h.stop(a, 'laptop-2')).status, 200);
    assert.deepEqual(h.entries(a), ['1.png', '3.png', 'share.json'], 'the link itself went');
    assert.ok(fs.existsSync(path.join(outside, 'mine.png')), 'what it pointed at did not');
    // The share's whole folder swapped for a link to a folder outside.
    h.clock.t += S.QUIET_MS;
    const b = await h.share('watch');
    await h.frame(b, 1);
    await h.frame(b, 2);
    const moved = path.join(outside, 'moved');
    fs.renameSync(h.dir(b), moved);
    fs.symlinkSync(moved, h.dir(b));
    assert.equal((await h.stop(b, 'laptop-2')).status, 200);
    assert.deepEqual(fs.readdirSync(moved).filter((n) => n.endsWith('.png')).sort(), ['1.png', '2.png'], 'nothing deleted through the link');
    h.restart();
    assert.equal(fs.lstatSync(h.dir(b), { throwIfNoEntry: false }), undefined, 'the restart removed the link itself');
    assert.deepEqual(fs.readdirSync(moved).filter((n) => n.endsWith('.png')).sort(), ['1.png', '2.png'], 'and nothing behind it');
  } finally { await h.close(); }
});
