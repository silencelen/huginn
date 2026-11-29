'use strict';
/**
 * ─── ONE-TIME PAIRING CODES (QR pairing) ──────────────────────────────────
 *
 * `POST /v1/pair/redeem` is the second route this daemon answers WITHOUT a
 * token, and what it answers with is the token. Everything that makes that
 * safe is here, pure, over an injected clock and random source:
 *
 *   * A code is 120 random bits, written as 24 Crockford base32 characters.
 *     Nobody guesses that, and the limiter below caps how hard they can try.
 *   * Single use, ten minutes, at most three alive at once (a fourth mint
 *     drops the oldest). A restart drops them all.
 *   * Only sha256(code) is kept. A heap dump or an accidental log of the store
 *     shows nothing a phone could redeem.
 *   * Every wrong answer — unknown, used, expired, malformed — is the same
 *     `false`, and the route turns all of them into the same 404.
 *
 * The QR carries the code, not the token: a QR is easy to photograph, and a
 * photographed code is dead ten minutes later or the moment the phone uses it.
 * It also carries the certificate fingerprint, which the phone pins for the
 * redeem request, so a man in the middle never sees the code either.
 *
 * The link format and the route rules are shared with the Go and Kotlin cores
 * through shared/pair-link-vectors.json; `parseLink` here is the JS reading of
 * the same rules, used to prove the minted link is one those parsers accept.
 */
const crypto = require('node:crypto');
const net = require('node:net');

const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';   // Crockford base32: no I, L, O, U
const CODE_LEN = 24;                                    // 24 × 5 bits = 120 bits
const CODE_BYTES = 15;
const CODE_RE = /^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{24}$/;
const TTL_SECONDS = 600;
const MAX_OUTSTANDING = 3;
const MAX_ROUTES = 4;
const MAX_ROUTE_LEN = 200;
const MAX_LINK = 400;
const LINK_PREFIX = 'huginn://pair?';

const sha256 = (s) => crypto.createHash('sha256').update(s, 'utf8').digest();

/** 15 bytes → 24 base32 characters, five bits at a time, most significant first. */
function encode(bytes) {
  let bits = 0; let value = 0; let out = '';
  for (const b of bytes) {
    value = (value << 8) | b;
    bits += 8;
    while (bits >= 5) {
      out += ALPHABET[(value >>> (bits - 5)) & 31];
      bits -= 5;
    }
    value &= (1 << bits) - 1;
  }
  return out;
}

/**
 * The canonical form of a typed or scanned code: dashes out, upper case, and
 * then exactly 24 Crockford characters — or null. No trimming and no O→0 / I→1
 * folding: the contract is dashes and case, nothing more.
 */
function normalizeCode(input) {
  if (typeof input !== 'string' || input.length > 64) return null;
  const c = input.replace(/-/g, '').toUpperCase();
  return CODE_RE.test(c) ? c : null;
}

/** `XXXX-XXXX-XXXX-XXXX-XXXX-XXXX`, how clients show a code to a person. */
function formatCode(code) {
  return String(code).match(/.{1,4}/g).join('-');
}

/**
 * The outstanding codes. Keyed by hex sha256(canonical code), insertion order =
 * mint order, so the oldest is the first key.
 */
function createStore({ now = () => Date.now(), random = (n) => crypto.randomBytes(n) } = {}) {
  const codes = new Map();   // hex sha256 -> { digest: Buffer, expiresMs }

  function prune() {
    const t = now();
    for (const [k, v] of codes) if (t >= v.expiresMs) codes.delete(k);
  }

  return {
    /** @returns {{code: string, expiresAt: number}} expiresAt in epoch SECONDS. */
    mint() {
      prune();
      let code; let digest;
      do {
        code = encode(random(CODE_BYTES));
        digest = sha256(code);
      } while (codes.has(digest.toString('hex')));
      const expiresMs = now() + TTL_SECONDS * 1000;
      codes.set(digest.toString('hex'), { digest, expiresMs });
      while (codes.size > MAX_OUTSTANDING) codes.delete(codes.keys().next().value);
      return { code, expiresAt: Math.floor(expiresMs / 1000) };
    },

    /**
     * True exactly once for a live code, consuming it; false for everything
     * else, never a throw. The input is hashed and compared against EVERY
     * outstanding digest with timingSafeEqual, no early exit — at most three,
     * so the work does not depend on which one (if any) matched.
     */
    redeem(input) {
      prune();
      const c = normalizeCode(input);
      if (!c) return false;
      const want = sha256(c);
      let hit = null;
      for (const [k, v] of codes) {
        if (crypto.timingSafeEqual(want, v.digest) && hit === null) hit = k;
      }
      if (hit === null) return false;
      codes.delete(hit);
      return true;
    },

    outstanding() { prune(); return codes.size; },

    /** For tests: what is kept, which must never include a code. */
    snapshot() {
      return [...codes].map(([hash, v]) => ({ hash, expiresAt: Math.floor(v.expiresMs / 1000) }));
    },
  };
}

/**
 * Redeem attempts: `perAddress` per client address and `overall` in total, in
 * any sliding `windowMs`. Only ALLOWED attempts are recorded, so a refused
 * flood does not push the window out (a guesser cannot lock the owner out for
 * longer than a minute after its last counted try), and the memory held is at
 * most `overall` timestamps whatever the number of addresses.
 */
function createLimiter({ now = () => Date.now(), perAddress = 5, overall = 30, windowMs = 60_000 } = {}) {
  let all = [];                 // timestamps of allowed calls, oldest first
  const byAddr = new Map();     // address -> timestamps

  function prune(t) {
    const cut = t - windowMs;
    all = all.filter((x) => x > cut);
    for (const [k, list] of byAddr) {
      const kept = list.filter((x) => x > cut);
      if (kept.length) byAddr.set(k, kept); else byAddr.delete(k);
    }
  }

  return {
    allow(addr) {
      const t = now();
      prune(t);
      const key = String(addr || 'unknown');
      const mine = byAddr.get(key) || [];
      if (all.length >= overall || mine.length >= perAddress) return false;
      all.push(t);
      mine.push(t);
      byAddr.set(key, mine);
      return true;
    },
    size() { return byAddr.size; },
  };
}

// ------------------------------------------------------------ routes

const DNS_LABEL = /^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$/;
const ROUTE_RE = /^https:\/\/(\[[0-9A-Fa-f:.]+\]|[A-Za-z0-9.-]+)(?::([0-9]{1,5}))?\/?$/;

function validHost(h) {
  if (h.startsWith('[')) return net.isIPv6(h.slice(1, -1));
  if (/^[0-9.]+$/.test(h)) return net.isIPv4(h);
  if (h.length > 253) return false;
  return h.split('.').every((l) => DNS_LABEL.test(l));
}

/**
 * One route a phone may dial: an https ORIGIN. Host = IPv4, [IPv6] or a DNS
 * name; optional port 1-65535; optional single trailing "/"; nothing else —
 * no userinfo, path, query or fragment, no whitespace, at most 200 characters.
 * Checked on the raw string, never through a URL parser's normalisation.
 */
function validRoute(s) {
  if (typeof s !== 'string' || s.length > MAX_ROUTE_LEN) return false;
  const m = ROUTE_RE.exec(s);
  if (!m || !validHost(m[1])) return false;
  if (m[2] !== undefined) {
    const port = Number(m[2]);
    if (!(port >= 1 && port <= 65535)) return false;
  }
  return true;
}

/** `routes` from a mint request: an array of 1..4 valid routes. */
function validateRoutes(list) {
  if (!Array.isArray(list)) return { ok: false, error: 'routes must be a list of https:// addresses' };
  if (list.length < 1 || list.length > MAX_ROUTES) return { ok: false, error: `routes takes 1 to ${MAX_ROUTES} addresses` };
  for (const r of list) {
    if (!validRoute(r)) {
      return { ok: false, error: `each route must be https://host[:port], at most ${MAX_ROUTE_LEN} characters, with no user, path or query` };
    }
  }
  return { ok: true, routes: [...list] };
}

// ------------------------------------------------------------ the link

/** The QR payload, or null when it would pass MAX_LINK characters. */
function buildLink({ code, fp, routes }) {
  const link = `${LINK_PREFIX}v=1&c=${code}&fp=${fp}${routes.map((u) => `&u=${encodeURIComponent(u)}`).join('')}`;
  return link.length <= MAX_LINK ? link : null;
}

/**
 * The JS reading of shared/pair-link-vectors.json's rules (see its _comment).
 * @returns {{ok: true, code, fp, urls} | {ok: false, error: 'unsupported_version'|'invalid'}}
 */
function parseLink(text) {
  const bad = { ok: false, error: 'invalid' };
  if (typeof text !== 'string' || !text.startsWith(LINK_PREFIX)) return bad;
  const query = text.slice(LINK_PREFIX.length);
  if (query.includes('#')) return bad;
  const one = {};
  const urls = [];
  for (const part of query.split('&')) {
    const eq = part.indexOf('=');
    const k = eq < 0 ? part : part.slice(0, eq);
    let v;
    try { v = decodeURIComponent(eq < 0 ? '' : part.slice(eq + 1)); } catch { return bad; }
    if (k === 'u') urls.push(v);
    else if (k === 'v' || k === 'c' || k === 'fp') {
      if (Object.prototype.hasOwnProperty.call(one, k)) return bad;
      one[k] = v;
    }
  }
  if (!one.v) return bad;
  if (one.v !== '1') return { ok: false, error: 'unsupported_version' };
  if (text.length > MAX_LINK) return bad;
  const code = normalizeCode(one.c);
  if (!code) return bad;
  if (typeof one.fp !== 'string' || !/^[0-9a-f]{64}$/.test(one.fp)) return bad;
  if (urls.length < 1 || urls.length > MAX_ROUTES || !urls.every(validRoute)) return bad;
  return { ok: true, code, fp: one.fp, urls };
}

module.exports = {
  ALPHABET, CODE_LEN, TTL_SECONDS, MAX_OUTSTANDING, MAX_ROUTES, MAX_ROUTE_LEN, MAX_LINK,
  createStore, createLimiter, normalizeCode, formatCode,
  validRoute, validateRoutes, buildLink, parseLink,
};
