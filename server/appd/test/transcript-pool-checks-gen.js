'use strict';
// E8 check: generated transcripts (untracked helper, not a test file).
//
// Records of every kind the reader has a case for, written with JSON.stringify:
// people's messages (some with `type` as the first key, some not), thinking,
// tool calls with odd inputs (a `__proto__` key, a lone surrogate), tool results
// of every size up to a few MB, queue operations (enqueue, remove, dequeue),
// peer notes, relayed messages, titles, `api-request` records the reader skips
// unread, and a garbage line. Text is multibyte throughout, so windows land
// inside characters. Options: CRLF line ends, a partial last line, one huge
// record. Every non-ASCII character is made at run time (String.fromCodePoint):
// the source holds none.

const fs = require('node:fs');

const cp = (...c) => String.fromCodePoint(...c);
const WORDS = [
  `${cp(0x1F600)} grin`, `${cp(0x4E2D, 0x6587)} text`, `e${cp(0x301)} combining`,
  cp(0x41F, 0x440, 0x438, 0x432, 0x435, 0x442), 'tab\there', 'quote " and \\ backslash',
  `${cp(0x1F680, 0x1F680)} rockets`, `${cp(0x3B1, 0x3B2, 0x3B3)} greek`, 'plain ascii words',
];

function rng(seed) {
  let s = (seed >>> 0) || 1;
  return () => { s ^= s << 13; s >>>= 0; s ^= s >>> 17; s ^= s << 5; s >>>= 0; return s / 4294967296; };
}

/** About `bytes` bytes of multibyte text. */
function textOf(bytes, r) {
  const parts = [];
  let n = 0;
  for (let j = 0; n < bytes; j++) {
    const w = `${WORDS[Math.floor(r() * WORDS.length)]} ${j}`;
    parts.push(w);
    n += Buffer.byteLength(w) + 1;
  }
  return parts.join(r() < 0.5 ? '\n' : ' ');
}

const T0 = Date.parse('2026-11-20T10:00:00Z');

/**
 * Writes a transcript of `blocks` turns to `file`. Returns its size and the byte
 * where each record starts (`starts`), so a test can pick record boundaries and
 * points inside records.
 */
function genTranscript(file, {
  blocks = 40, seed = 1, crlf = false, partialTail = false, bigEvery = 9, bigBytes = 1_300_000,
  hugeAt = -1, hugeBytes = 0, resultBytes = 40_000, apiBytes = 60_000,
} = {}) {
  const r = rng(seed);
  const nl = crlf ? '\r\n' : '\n';
  const fd = fs.openSync(file, 'w');
  const starts = [];
  let at = 0;
  const put = (obj) => {
    const line = (typeof obj === 'string' ? obj : JSON.stringify(obj)) + nl;
    const buf = Buffer.from(line);
    starts.push(at);
    fs.writeSync(fd, buf, 0, buf.length, null);
    at += buf.length;
  };
  try {
    for (let i = 0; i < blocks; i++) {
      const ts = (k) => new Date(T0 + (i * 20 + k) * 1000).toISOString();
      const meta = (k) => ({ parentUuid: `p${i}`, isSidechain: false, uuid: `u${i}-${k}`, timestamp: ts(k), cwd: '/work/dir', gitBranch: `b${i % 3}` });
      const human = textOf(40 + Math.floor(r() * 400), r);
      if (i % 2) put({ type: 'user', ...meta(0), origin: { kind: 'human' }, message: { role: 'user', content: human } });
      else put({ ...meta(0), type: 'user', message: { role: 'user', content: [{ type: 'text', text: human }] } });
      if (i % 5 === 1) put({ type: 'queue-operation', operation: 'enqueue', timestamp: ts(1), content: `queued note ${i} ${cp(0x1F4AC)}` });
      put({ ...meta(2), type: 'assistant', message: { id: `m${i}a`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'thinking', thinking: textOf(200, r) }] } });
      const id = `toolu_${i}`;
      const input = i % 4 === 0
        ? JSON.parse(`{"__proto__":{"polluted":true},"weird":${JSON.stringify(textOf(60, r))},"lone":"\\ud83d end"}`)
        : { command: `step ${i} ${textOf(30, r)}` };
      put({ ...meta(3), type: 'assistant', message: { id: `m${i}b`, role: 'assistant', content: [{ type: 'tool_use', id, name: i % 4 === 0 ? 'mcp__x__y' : 'Bash', input }] } });
      const size = i === hugeAt ? hugeBytes : (bigEvery && i % bigEvery === bigEvery - 1 ? bigBytes : resultBytes);
      put({ ...meta(4), type: 'user', message: { role: 'user', content: [{ tool_use_id: id, type: 'tool_result', content: textOf(size, r) }] } });
      if (i % 5 === 3) {
        // A delivery of the enqueue two records up the page; every other one is a dequeue.
        put(i % 10 === 3
          ? { type: 'queue-operation', operation: 'remove', timestamp: ts(5), content: `queued note ${i - 2} ${cp(0x1F4AC)}` }
          : { type: 'queue-operation', operation: 'dequeue', timestamp: ts(5) });
      }
      if (i % 6 === 2) {
        put({ ...meta(6), type: 'user', origin: { kind: 'peer', name: 'alpha', verifiedPeerPid: 4242, body: `peer says ${textOf(50, r)}` },
          message: { role: 'user', content: `peer says ${i}` } });
      }
      if (i % 7 === 4) {
        put({ ...meta(7), type: 'user', message: { role: 'user', content: `[Huginn] Relayed message from beta (a peer session, not your owner):\nrelay ${i} ${textOf(40, r)}\n[End of message from beta]` } });
      }
      if (i % 8 === 5) put({ type: 'custom-title', customTitle: `title ${i} ${cp(0x2728)}`, sessionId: 's' });
      if (i % 9 === 6) put({ type: 'system', ...meta(8), subtype: 'informational', content: `system ${i}`, level: 'info' });
      if (i % 11 === 7) put('{"type":"user","message":{"role":"user","content":"a broken line');
      put({ ...meta(9), type: 'assistant', message: { id: `m${i}c`, role: 'assistant', content: [{ type: 'text', text: `answer ${i} ${textOf(120, r)}` }] } });
      put({ type: 'api-request', timestamp: ts(10), body: textOf(apiBytes, r) });
    }
    if (partialTail) {
      const half = Buffer.from(JSON.stringify({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: textOf(500, r) }] } }));
      const buf = half.subarray(0, Math.floor(half.length / 2));
      fs.writeSync(fd, buf, 0, buf.length, null);
      at += buf.length;
    }
  } finally { fs.closeSync(fd); }
  return { size: at, starts };
}

module.exports = { genTranscript, textOf, rng };
