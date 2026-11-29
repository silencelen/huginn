'use strict';
// lib/paircodes.js — one-time pairing codes, the redeem limiter, the route
// rules and the QR link (docs/dev/protocol-tls.md, "Pairing a phone").
//
// THE EXPOSURE. `POST /v1/pair/redeem` hands out the daemon's bearer token to
// anybody who presents a live code, without a token of its own. Everything that
// keeps that safe is pure logic and lives here: a code is single use, it dies
// after ten minutes, at most three are alive, only sha256(code) is kept, every
// wrong answer looks the same, and guesses are rate-limited. This file attacks
// each of those with an injected clock and random source.
//
// SAFETY: pure. No daemon, no port, no network, no files except the shared
// vectors it reads.

const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const util = require('node:util');

const pair = require('../lib/paircodes');

const REPO = path.join(__dirname, '..', '..', '..');
const VECTORS = JSON.parse(fs.readFileSync(path.join(REPO, 'shared', 'pair-link-vectors.json'), 'utf8'));
const CROCKFORD = /^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{24}$/;
const sha256 = (s) => crypto.createHash('sha256').update(s, 'utf8').digest('hex');

/** A store on a hand-wound clock and a random source that is never the same twice. */
function fixture(start = 1_800_000_000_000) {
  const clock = { t: start };
  let n = 0;
  const random = (len) => {
    const b = Buffer.alloc(len);
    for (let i = 0; i < len; i++) b[i] = (n * 31 + i * 7 + 13) & 0xff;
    n += 1;
    return b;
  };
  const store = pair.createStore({ now: () => clock.t, random });
  return { clock, store };
}

test('a code is 24 Crockford base32 characters from 120 random bits, alive for 600 s', () => {
  const asked = [];
  const store = pair.createStore({
    now: () => 1_800_000_000_500,
    random: (len) => { asked.push(len); return crypto.randomBytes(len); },
  });
  const m = store.mint();
  assert.match(m.code, CROCKFORD);
  assert.deepEqual(asked, [15], '15 bytes = 120 bits, five bits per character');
  assert.equal(m.expiresAt, 1_800_000_600, 'epoch SECONDS, ten minutes out');
  assert.equal(pair.TTL_SECONDS, 600);
  assert.equal(pair.MAX_OUTSTANDING, 3);
});

test('the default random source is crypto.randomBytes, and codes do not repeat', () => {
  const store = pair.createStore();
  const seen = new Set();
  for (let i = 0; i < 50; i++) seen.add(store.mint().code);
  assert.equal(seen.size, 50);
});

test('only sha256(code) is kept: the code itself is nowhere in the store', () => {
  const { store } = fixture();
  const m = store.mint();
  const snap = store.snapshot();
  assert.equal(snap.length, 1);
  assert.equal(snap[0].hash, sha256(m.code), 'the key is the hash of the canonical code');
  assert.equal(JSON.stringify(snap).includes(m.code), false);
  assert.equal(util.inspect(store, { depth: 10, showHidden: true }).includes(m.code), false);
});

test('a live code redeems ONCE; the same code again is refused', () => {
  const { store } = fixture();
  const { code } = store.mint();
  assert.equal(store.redeem(code), true);
  assert.equal(store.redeem(code), false, 'single use');
  assert.equal(store.outstanding(), 0);
});

test('an expired code is refused, one millisecond before expiry it is not', () => {
  const { clock, store } = fixture();
  const a = store.mint();
  const b = store.mint();
  clock.t += 600_000 - 1;
  assert.equal(store.redeem(a.code), true, 'still alive at 599.999 s');
  clock.t += 1;
  assert.equal(store.redeem(b.code), false, 'dead at exactly 600 s');
  assert.equal(store.outstanding(), 0, 'and pruned');
});

test('dashes and lower case are accepted; one character different is not', () => {
  const { store } = fixture();
  const a = store.mint();
  const grouped = pair.formatCode(a.code);
  assert.match(grouped, /^[0-9A-Z]{4}(-[0-9A-Z]{4}){5}$/, 'XXXX-XXXX-XXXX-XXXX-XXXX-XXXX');
  assert.equal(store.redeem(grouped.toLowerCase()), true);

  const b = store.mint();
  const last = b.code[23];
  const other = last === '0' ? '1' : '0';
  assert.equal(store.redeem(b.code.slice(0, 23) + other), false, 'a near miss is a miss');
  assert.equal(store.redeem(b.code.slice(1) + b.code[0]), false, 'a rotation is a miss');
  assert.equal(store.redeem(b.code), true, 'and the near misses did not burn the real one');
});

test('a fourth mint drops the OLDEST outstanding code', () => {
  const { clock, store } = fixture();
  const codes = [];
  for (let i = 0; i < 4; i++) { codes.push(store.mint().code); clock.t += 1000; }
  assert.equal(store.outstanding(), 3);
  assert.equal(store.redeem(codes[0]), false, 'the first one is gone');
  for (const c of codes.slice(1)) assert.equal(store.redeem(c), true);
});

test('garbage never throws and never matches', () => {
  const { store } = fixture();
  const { code } = store.mint();
  const junk = [undefined, null, 0, 42, true, {}, [], [code], { code }, '', '-', '------',
    ' '.repeat(24), 'x'.repeat(100_000), `${code} `, ` ${code}`, `${code}0`, code.slice(0, 23),
    code.replace(/./, 'U'), code.replace(/./, 'I'), '\u0000'.repeat(24), '../../etc/passwd'];
  for (const j of junk) {
    assert.equal(store.redeem(j), false, `refused ${util.inspect(j).slice(0, 40)}`);
  }
  assert.equal(store.redeem(code), true, 'and none of it touched the live code');
});

test('normalizeCode: dashes out, upper case, Crockford alphabet, exactly 24', () => {
  assert.equal(pair.normalizeCode('abcd-efgh-jkmn-pqrs-tvwx-yz01'), 'ABCDEFGHJKMNPQRSTVWXYZ01');
  assert.equal(pair.normalizeCode('ABCDEFGHJKMNPQRSTVWXYZ01'), 'ABCDEFGHJKMNPQRSTVWXYZ01');
  for (const bad of ['ABCDEFGHJKMNPQRSTVWXYZ0', 'ABCDEFGHJKMNPQRSTVWXYZ012', 'ABCDEFGHIKMNPQRSTVWXYZ01',
    'ABCDEFGHJKLNPQRSTVWXYZ01', 'ABCDEFGHJKMNOQRSTVWXYZ01', 'ABCDEFGHJKMNPQRSTUWXYZ01', 7, null]) {
    assert.equal(pair.normalizeCode(bad), null, `not a code: ${bad}`);
  }
});

test('the limiter: 5 a minute per address, 30 overall, refusals do not extend the window', () => {
  const clock = { t: 1_000_000 };
  const lim = pair.createLimiter({ now: () => clock.t });
  for (let i = 0; i < 5; i++) assert.equal(lim.allow('192.0.2.1'), true, `call ${i + 1}`);
  assert.equal(lim.allow('192.0.2.1'), false, 'the sixth from one address');
  assert.equal(lim.allow('192.0.2.2'), true, 'another address has its own five');

  // Refused calls keep coming for 59 s; the window still ends 60 s after the
  // last ALLOWED one, or a guesser could lock the owner out for ever.
  for (let s = 1; s < 60; s++) { clock.t += 1000; assert.equal(lim.allow('192.0.2.1'), false); }
  clock.t += 1000;
  assert.equal(lim.allow('192.0.2.1'), true, 'a minute after the first five, a fresh allowance');

  // Overall: 30 in any minute, however many addresses they come from.
  const g = pair.createLimiter({ now: () => clock.t });
  let allowed = 0;
  for (let i = 0; i < 40; i++) if (g.allow(`192.0.2.${10 + i}`)) allowed++;
  assert.equal(allowed, 30, 'thirty addresses, then everybody waits');
  assert.equal(g.allow('192.0.2.200'), false);
  clock.t += 60_000;
  assert.equal(g.allow('192.0.2.200'), true);
});

test('the limiter keeps bounded memory under an address flood', () => {
  const clock = { t: 0 };
  const lim = pair.createLimiter({ now: () => clock.t });
  for (let i = 0; i < 10_000; i++) { lim.allow(`addr-${i}`); clock.t += 3; }
  assert.ok(lim.size() <= 30, `tracks at most the 30 allowed calls' addresses, saw ${lim.size()}`);
});

test('routes: https origins only, at most 4, each at most 200 characters', () => {
  const good = ['https://192.0.2.10:8787', 'https://[2001:db8::1]:8787', 'https://huginn.example.com',
    'https://h.example.com:443/', 'https://LOCALHOST.example.com:1'];
  const r = pair.validateRoutes(good.slice(0, 4));
  assert.equal(r.ok, true, r.error);
  assert.deepEqual(r.routes, good.slice(0, 4));
  for (const g of good) assert.equal(pair.validRoute(g), true, g);

  const long = `https://${'a'.repeat(63)}.${'b'.repeat(63)}.${'c'.repeat(63)}.example.com`;
  assert.ok(long.length > 200);
  const bad = [
    'http://192.0.2.10:8787', 'javascript:alert(1)', 'https://a:b@192.0.2.10', 'https://user@192.0.2.10',
    'https://192.0.2.10/path', 'https://192.0.2.10/?q=1', 'https://192.0.2.10#x', 'https://192.0.2.10:0',
    'https://192.0.2.10:65536', 'https://192.0.2.10:', 'https://', 'https://999.0.2.1', 'https://-a.example.com',
    'https://a..example.com', 'https://a_b.example.com', 'https://[zz::1]', 'https://2001:db8::1',
    'HTTPS://192.0.2.10', 'https:\\\\192.0.2.10', ' https://192.0.2.10', 'https://192.0.2.10 ',
    'https://192.0.2.10\n', 'https://exa mple.com', 'https://%41.example.com', long, '', 5, null,
  ];
  for (const b of bad) assert.equal(pair.validRoute(b), false, `refused ${JSON.stringify(b)}`);

  for (const list of [
    ['http://192.0.2.10'], ['javascript:alert(1)'], ['https://a:b@host.example.com'], [long],
    Array.from({ length: 5 }, (_, i) => `https://192.0.2.${i + 1}`),
    'https://192.0.2.10', { 0: 'https://192.0.2.10' }, [5], [null], 7,
  ]) {
    const v = pair.validateRoutes(list);
    assert.equal(v.ok, false, `refused ${JSON.stringify(list).slice(0, 60)}`);
    assert.equal(typeof v.error, 'string');
  }
});

test('every shared vector parses the way the vector file says', () => {
  assert.equal(VECTORS.maxLength, 400);
  assert.ok(VECTORS.valid.length >= 5 && VECTORS.invalid.length >= 15);
  for (const v of VECTORS.valid) {
    const r = pair.parseLink(v.link);
    assert.equal(r.ok, true, `${v.name}: ${r.error}`);
    assert.equal(r.code, v.code, v.name);
    assert.equal(r.fp, v.fp, v.name);
    assert.deepEqual(r.urls, v.urls, v.name);
  }
  for (const v of VECTORS.invalid) {
    const r = pair.parseLink(v.link);
    assert.equal(r.ok, false, `${v.name} must be refused`);
    assert.equal(r.error, v.error, v.name);
  }
});

test('the vectors pin the boundaries they claim to', () => {
  const byName = (list, name) => {
    const v = list.find((x) => x.name === name);
    assert.ok(v, `vector "${name}" exists`);
    return v;
  };
  assert.equal(byName(VECTORS.valid, 'exactly 400 characters').link.length, 400);
  assert.equal(byName(VECTORS.invalid, '401 characters').link.length, 401);
  for (const n of ['v=2', 'no u', 'http u', 'five u', 'fp 63 hex', 'fp 65 hex', 'uppercase fp']) byName(VECTORS.invalid, n);
  byName(VECTORS.valid, 'extra params ignored');
});

test('a built link round-trips through the parser, and an over-long one is refused', () => {
  const { store } = fixture();
  const { code } = store.mint();
  const fp = crypto.randomBytes(32).toString('hex');
  const routes = ['https://192.0.2.10:8787', 'https://[2001:db8::1]:8787', 'https://huginn.example.com'];
  const link = pair.buildLink({ code, fp, routes });
  assert.ok(link.startsWith('huginn://pair?v=1&c='));
  assert.ok(link.length <= 400);
  const r = pair.parseLink(link);
  assert.equal(r.ok, true, r.error);
  assert.deepEqual({ code: r.code, fp: r.fp, urls: r.urls }, { code, fp, urls: routes });

  const fat = Array.from({ length: 4 }, (_, i) => `https://${String(i).repeat(60)}.${'x'.repeat(60)}.example.com`);
  assert.equal(pair.validateRoutes(fat).ok, true, 'each route is fine on its own');
  assert.equal(pair.buildLink({ code, fp, routes: fat }), null, 'but the link would pass 400 characters');
});
