'use strict';
// Deterministic randomness for the buddy.
//
// A buddy is grown from its server's seed: the same seed must give the same
// creature on every run, on every machine, for as long as the catalogue does not
// change. So nothing here may touch Math.random or the clock. A stream is opened
// from the seed plus a label ("genome", "soul", "child") so that each use draws
// from its own sequence: adding a draw to one never reshuffles another.
//
// The generator is sfc32 (Chris Doty-Humphrey's Small Fast Counting generator):
// 128 bits of state, fast, and good enough for picking parts. Its state comes
// from SHA-256 of the seed and the labels.

const crypto = require('node:crypto');

/** sfc32 over four 32-bit words; returns a function giving floats in [0, 1). */
function sfc32(a, b, c, d) {
  return function next() {
    a >>>= 0; b >>>= 0; c >>>= 0; d >>>= 0;
    let t = (a + b) | 0;
    a = b ^ (b >>> 9);
    b = (c + (c << 3)) | 0;
    c = (c << 21) | (c >>> 11);
    d = (d + 1) | 0;
    t = (t + d) | 0;
    c = (c + t) | 0;
    return (t >>> 0) / 4294967296;
  };
}

/**
 * A random stream for `seed` and any number of labels.
 * @returns {{ next(): number, int(n: number): number, pick<T>(list: T[]): T,
 *            chance(p: number): boolean, weighted<T>(pairs: [T, number][]): T }}
 */
function stream(seed, ...labels) {
  if (typeof seed !== 'string' || seed.length === 0) throw new TypeError('seed must be a non-empty string');
  const h = crypto.createHash('sha256').update([seed, ...labels.map(String)].join('\u0000')).digest();
  const next = sfc32(h.readUInt32LE(0), h.readUInt32LE(4), h.readUInt32LE(8), h.readUInt32LE(12));
  // Warm up: the first outputs of a freshly seeded sfc32 are less mixed.
  for (let i = 0; i < 12; i++) next();
  const int = (n) => {
    if (!Number.isInteger(n) || n <= 0) throw new RangeError('int(n) needs a positive integer');
    return Math.floor(next() * n);
  };
  return {
    next,
    int,
    pick(list) {
      if (!Array.isArray(list) || list.length === 0) throw new RangeError('pick() needs a non-empty list');
      return list[int(list.length)];
    },
    chance(p) { return next() < p; },
    weighted(pairs) {
      const total = pairs.reduce((s, [, w]) => s + w, 0);
      if (!(total > 0)) throw new RangeError('weighted() needs a positive total weight');
      let r = next() * total;
      for (const [value, w] of pairs) { r -= w; if (r < 0) return value; }
      return pairs[pairs.length - 1][0];
    },
  };
}

/** A number from 0 to 1 for the square [i], [j] of a grid: the same each time, and nothing like its neighbours'. */
function speck(i, j) {
  let h = Math.imul(i + 911, 374761393) ^ Math.imul(j + 577, 668265263);
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}

/** A fresh server seed: 32 random bytes as hex. The only non-deterministic call here. */
function newSeed() {
  return crypto.randomBytes(32).toString('hex');
}

/** The seed of a buddy's child: derived, so a family can be replayed from the first seed. */
function childSeed(parentSeed, generation) {
  return crypto.createHash('sha256').update(`${parentSeed}\u0000child\u0000${generation}`).digest('hex');
}

/** A name for the family that grows from [seed]: the same for all of them, and nothing about the seed can be told from it. */
function familyId(seed) {
  return crypto.createHash('sha256').update(`${seed}\u0000family`).digest('hex').slice(0, 12);
}

const isSeed = (v) => typeof v === 'string' && /^[0-9a-f]{64}$/i.test(v);

module.exports = { stream, speck, newSeed, childSeed, familyId, isSeed };
