'use strict';
// How a JSON answer leaves the daemon (lib/pack.js): packed for whoever names
// gzip, as text for whoever does not, packed once for many, and never held up by
// a pool that does not answer.

const { test, after } = require('node:test');
const assert = require('node:assert');
const http = require('node:http');
const zlib = require('node:zlib');
const { once } = require('node:events');
const { sendJson, sendParcel, parcel, unpacks, PACK_FROM, AT_ONCE } = require('../lib/pack');

const servers = [];
after(() => { for (const s of servers) { s.closeAllConnections(); s.close(); } });

/** A server whose every answer is `answer(req, res)`; returns ask(headers, method). */
async function serve(answer) {
  const s = http.createServer((req, res) => { Promise.resolve(answer(req, res)).catch((e) => res.destroy(e)); });
  servers.push(s);
  s.listen(0, '127.0.0.1');
  await once(s, 'listening');
  const { port } = s.address();
  const ask = (headers = {}, method = 'GET') => new Promise((ok, no) => {
    http.request({ host: '127.0.0.1', port, method, headers }, (res) => {
      const got = [];
      res.on('data', (d) => got.push(d)).on('end', () => ok({ code: res.statusCode, h: res.headers, body: Buffer.concat(got) })).on('error', no);
    }).on('error', no).end();
  });
  return Object.assign(ask, { port });
}
const GZ = { 'accept-encoding': 'gzip' };
const open = (r) => JSON.parse((r.h['content-encoding'] === 'gzip' ? zlib.gunzipSync(r.body) : r.body).toString());
const rows = (n) => ({ rows: Array.from({ length: n }, (_, i) => ({ id: `n${i}`, label: `row ${i} with a word or two, ä € 🦫`, tokens: { input: i * 7, output: i } })) });

test('who names gzip gets it packed, with its length and Vary; the content is the same to the letter', async () => {
  for (const n of [40, 5000]) {   // one packed at once, one on the pool
    const what = rows(n);
    const long = Buffer.byteLength(JSON.stringify(what));
    assert.ok(n === 40 ? long < AT_ONCE : long > AT_ONCE);
    const ask = await serve((req, res) => sendJson(res, 200, what));
    const packed = await ask(GZ);
    assert.strictEqual(packed.h['content-encoding'], 'gzip');
    assert.strictEqual(packed.h.vary, 'Accept-Encoding');
    assert.strictEqual(Number(packed.h['content-length']), packed.body.length);
    assert.ok(packed.body.length < long / 3, `${packed.body.length} of ${long}`);
    assert.deepStrictEqual(open(packed), what);
    for (const h of [{}, { 'accept-encoding': 'identity' }, { 'accept-encoding': 'br' }, { 'accept-encoding': 'gzip;q=0' }]) {
      const plain = await ask(h);
      assert.strictEqual(plain.h['content-encoding'], undefined);
      assert.strictEqual(plain.h.vary, 'Accept-Encoding', 'a cache must know there are two');
      assert.strictEqual(Number(plain.h['content-length']), long);
      assert.deepStrictEqual(open(plain), what);
    }
  }
});

test('a short answer goes as it is; the line is at PACK_FROM bytes, counted as bytes', async () => {
  const of = (bytes) => '€'.repeat(Math.floor((bytes - 2) / 3)) + 'x'.repeat((bytes - 2) % 3);
  for (const [bytes, as] of [[PACK_FROM - 1, undefined], [PACK_FROM, 'gzip']]) {
    const ask = await serve((req, res) => sendJson(res, 404, of(bytes)));
    const r = await ask(GZ);
    assert.deepStrictEqual([r.code, r.h['content-encoding'], open(r)], [404, as, of(bytes)]);
  }
});

test('which words name gzip', () => {
  const says = (v) => unpacks({ headers: v === undefined ? {} : { 'accept-encoding': v } });
  for (const v of ['gzip', 'gzip, deflate', 'br;q=1.0, GZIP;q=0.5', ' gzip ', 'gzip; q=1']) assert.ok(says(v), v);
  for (const v of [undefined, '', 'identity', 'br', 'gzip;q=0', 'gzip;q=0.0, br', 'x-gzipped', '*']) assert.ok(!says(v), String(v));
  assert.ok(!unpacks(undefined));
});

test('HEAD: the header of the GET, and no body', async () => {
  const ask = await serve((req, res) => sendJson(res, 200, rows(40)));
  const [get, head] = [await ask(GZ), await ask(GZ, 'HEAD')];
  assert.deepStrictEqual([head.h['content-encoding'], head.h['content-length'], head.body.length], ['gzip', get.h['content-length'], 0]);
});

test('one parcel asked for by forty at once is packed once', async (t) => {
  const it = parcel(rows(20_000));
  const ask = await serve((req, res) => sendParcel(res, it));
  let packings = 0;
  let of = it.packed;
  Object.defineProperty(it, 'packed', { get: () => of, set: (v) => { of = v; if (v) packings++; } });
  const got = await Promise.all(Array.from({ length: 40 }, () => ask(GZ)));
  assert.strictEqual(packings, 1);
  for (const r of got) assert.ok(r.body.equals(got[0].body));
  assert.deepStrictEqual(open(got[0]), rows(20_000));
  t.diagnostic(`${it.body.length} bytes, packed ${got[0].body.length}`);
});

test('what is packed on the pool is packed the quick way too', async (t) => {
  const it = parcel(rows(80_000));
  const ask = await serve((req, res) => sendParcel(res, it));
  const r = await ask(GZ);
  assert.deepStrictEqual(open(r), rows(80_000));
  const took = (level) => { const t0 = performance.now(); const z = zlib.gzipSync(it.body, { level }); return [z.length, Math.round(performance.now() - t0)]; };
  const [quick, dflt] = [took(3), took(6)];
  t.diagnostic(`${it.body.length} bytes: ${quick[0]} in ${quick[1]} ms at level 3, ${dflt[0]} in ${dflt[1]} ms at zlib's own`);
  assert.strictEqual(r.body.length, quick[0]);
});

test('a pool that does not answer does not hold the answer: it goes as text', async () => {
  const it = parcel(rows(5000));
  it.packed = new Promise(() => { });   // on a pool whose threads all wait for a disk
  const ask = await serve((req, res) => sendParcel(res, it, 200, 50));
  const r = await ask(GZ);
  assert.deepStrictEqual([r.h['content-encoding'], open(r)], [undefined, rows(5000)]);
});

test('a second answer while the first is on the pool is not sent, and nothing throws', async () => {
  const ask = await serve((req, res) => {
    sendJson(res, 200, rows(5000));
    assert.strictEqual(res.headersSent, false, 'the case this is about');
    sendJson(res, 500, { error: 'something went wrong' });
  });
  const r = await ask(GZ);
  assert.deepStrictEqual([r.code, open(r)], [200, rows(5000)]);
  assert.strictEqual((await ask(GZ)).code, 200, 'the server stands');
});

test('one that hangs up while its answer is packed, or in the middle of it, costs nobody else anything', async () => {
  const big = rows(60_000);
  const ask = await serve((req, res) => sendJson(res, 200, big));
  await Promise.all(Array.from({ length: 10 }, (_, i) => new Promise((ok) => {
    const r = http.get({ host: '127.0.0.1', port: ask.port, headers: GZ }, (res) => { res.once('data', () => { res.destroy(); ok(); }); res.on('error', () => { }); });
    r.on('error', () => ok());
    if (i % 2) r.on('socket', (s) => s.once('connect', () => setTimeout(() => r.destroy(), i)));
  })));
  assert.deepStrictEqual(open(await ask(GZ)), big);
});
