'use strict';
// How a JSON answer leaves this daemon: packed (gzip) for whoever can unpack it.
//
// A list of sessions is about 50 KB and asked for every few seconds, the map of a
// long session 1.5 MB; packed they are a seventh and a fifth of that. Whoever
// names no gzip (curl, the shell tools) gets the text as before.
//
// Up to AT_ONCE the packing is done where it stands: about a millisecond, less
// than the way to the pool and back is worth. What is longer is packed on the
// pool.
//
// ⚠ AN ANSWER NEVER WAITS FOR THE DISK. The pool that packs is the pool that reads
// files, and a disk that hangs holds its threads. A packing that is not back
// within WAIT_MS is not waited for: the text goes as it is.

const zlib = require('node:zlib');
const { promisify } = require('node:util');

const gzip = promisify(zlib.gzip);

/** What is shorter goes as it is: it fits into one packet either way. */
const PACK_FROM = 1024;
/** What is no longer than this is packed at once, on the loop. */
const AT_ONCE = 64 * 1024;
const WAIT_MS = 1000;
/** Quick rather than small, on the loop and on the pool: zlib's own level takes 2 to 4 times as long for a tenth less, and past WAIT_MS nothing is packed at all. */
const HOW = { level: 3 };

/** Whether the other side unpacks gzip: it names it, and not with a weight of nothing. */
const unpacks = (req) => String((req && req.headers['accept-encoding']) || '').split(',')
  .some((e) => /^\s*gzip\s*$/i.test(e) || /^\s*gzip\s*;\s*q=(?:1|0\.0*[1-9])/i.test(e));

function write(res, code, body, { packed = false, long = false } = {}) {
  res.writeHead(code, {
    'Content-Type': 'application/json; charset=utf-8',
    ...(long && { Vary: 'Accept-Encoding' }),
    ...(packed && { 'Content-Encoding': 'gzip' }),
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

/** An answer more than one may ask for: its text once, and packed once, when the first one asks who can unpack it. */
const parcel = (what) => ({ body: Buffer.from(typeof what === 'string' ? what : JSON.stringify(what)), packed: null });

/** `p`, or null when it takes longer than [ms]. */
function within(p, ms) {
  let timer;
  return Promise.race([p, new Promise((r) => { timer = setTimeout(r, ms, null); })]).finally(() => clearTimeout(timer));
}

/** Sends a parcel. Everybody who asks for it while it is being packed waits for that one packing. */
async function sendParcel(res, it, code = 200, waitMs = WAIT_MS) {
  const long = it.body.length >= PACK_FROM;
  let packed = null;
  if (long && unpacks(res.req)) {
    res.answering = true;
    if (!it.packed) it.packed = gzip(it.body, HOW).catch(() => { it.packed = null; return null; });
    packed = await within(it.packed, waitMs);
  }
  if (res.destroyed || res.headersSent) return;   // it hung up meanwhile
  write(res, code, packed || it.body, { packed: !!packed, long });
}

/**
 * Sends [text], which is JSON. The first answer to a request is its answer: a
 * second one that comes while the first is on the pool is not sent (the header is
 * not out yet, so headersSent cannot say it).
 */
function sendText(res, code, text) {
  if (res.answering) return;
  const bytes = Buffer.byteLength(text);
  const long = bytes >= PACK_FROM;
  if (!long || !unpacks(res.req)) { write(res, code, text, { long }); return; }
  if (bytes <= AT_ONCE) { write(res, code, zlib.gzipSync(text, HOW), { packed: true, long }); return; }
  sendParcel(res, parcel(text), code).catch(() => res.destroy());
}

const sendJson = (res, code, obj) => sendText(res, code, JSON.stringify(obj));

module.exports = { sendJson, sendText, sendParcel, parcel, unpacks, PACK_FROM, AT_ONCE, WAIT_MS };
