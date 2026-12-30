'use strict';
// What the walks of the sessions came to (lib/sessiongraph.js), kept on disk so
// that a restart reads only what is new.
//
// The walks' cache is in memory. After every restart each session was read again
// from byte zero: 33 sessions of 33 GB took about an hour, one after the other,
// at the pace that spares the disk.
//
// One file per session: a line that says whose it is, then the state, packed:
//
//   {"kept":"session-map","v":1,"walk":"…","sessionId":"…","file":"…","packed":12345}\n
//   <gzip of one JSON text per line, the last one {"end":true}>
//
// ⚠ IT IS A COPY OF WHAT CAN BE READ AGAIN, SO NOTHING HERE IS EVER REPAIRED. A
// file cut in half, of another version, of another transcript, or simply not to be
// understood is removed without a word, and the session is read from the start. The
// length in the first line and gzip's own checksum tell a whole file from a cut one,
// so there is no fsync: a power cut costs one session one reading.
//
// Written beside and renamed over (0600, in a folder of 0700).
//
// ⚠ IT HOLDS WORDS OF MESSAGES, SO IT GOES WITH THE TRANSCRIPT. Whoever deletes one
// means its words. A transcript that is gone takes its file along when a question
// finds it gone (forget), within a minute when nobody asks (dropGone), and at the
// start for what was deleted meanwhile (sweep). Past the limits the files go that
// were not written or read for the longest time.

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const zlib = require('node:zlib');
const { promisify } = require('node:util');
const { pipeline } = require('node:stream/promises');

const gunzip = promisify(zlib.gunzip);

const V = 1;
const MB = 1024 * 1024;
const MAX_BYTES = 256 * MB;
const MAX_FILES = 300;
/** One session's file, and its text unpacked: what is larger is not kept, and not believed. */
const FILE_MAX = 64 * MB;
const TEXT_MAX = 384 * MB;
/** The first line is read this far. */
const HEAD_MAX = 16 * 1024;
/** What a writer that was stopped left beside: removed when it is another process's, or this old. */
const TMP_OLD_MS = 10 * 60_000;
const EXT = '.map';

/**
 * @param {object} o
 * @param {string} o.dir   the folder, made when the first one is written
 * @param {string} o.walk  names how the state was counted; a file with another one is not used
 */
function open({ dir, walk, maxBytes = MAX_BYTES, maxFiles = MAX_FILES }) {
  const at = (file, sessionId) => path.join(dir, `${crypto.createHash('sha256').update(`${sessionId}\n${file}`).digest('hex').slice(0, 32)}${EXT}`);
  /** A file here -> the transcript it is of: what dropGone looks at. */
  const whose = new Map();
  const drop = (p) => { whose.delete(p); return fs.promises.unlink(p).catch(() => { }); };

  /** The first line of [buf] when it is one of ours and of this version, with where it ends. */
  function headOf(buf) {
    const nl = buf.subarray(0, HEAD_MAX).indexOf(0x0a);
    if (nl < 0) return null;
    let h;
    try { h = JSON.parse(buf.toString('utf8', 0, nl)); } catch { return null; }
    if (!h || h.kept !== 'session-map' || h.v !== V || h.walk !== walk || typeof h.file !== 'string') return null;
    return { h, end: nl + 1 };
  }

  /** Writes [lines] (an async iterable of JSON texts) as this session's, unless its transcript is gone. Throws when it could not. */
  async function save(file, sessionId, lines) {
    if (await isGone(file)) return false;
    const out = [];
    let packed = 0;
    await pipeline(async function* text() {
      for await (const l of lines) yield `${l}\n`;
      yield '{"end":true}\n';
    }, zlib.createGzip({ level: 3 }), async (src) => { for await (const b of src) { packed += b.length; out.push(b); } });
    if (packed > FILE_MAX) return false;
    const to = at(file, sessionId);
    const tmp = `${to}.${process.pid}.${crypto.randomBytes(4).toString('hex')}.tmp`;
    const head = Buffer.from(`${JSON.stringify({ kept: 'session-map', v: V, walk, sessionId, file, packed })}\n`);
    await fs.promises.mkdir(dir, { recursive: true, mode: 0o700 });
    try {
      await fs.promises.writeFile(tmp, Buffer.concat([head, ...out]), { mode: 0o600, flag: 'wx' });
      await fs.promises.rename(tmp, to);
    } catch (e) { await drop(tmp); throw e; }
    whose.set(to, file);
    if (!await isGone(file)) return true;
    await drop(to);       // deleted while this was being written
    return false;
  }

  /**
   * This session's text as it was saved, a Buffer of lines, or null. What is
   * there and no good is removed; what could not be read just now is left alone.
   */
  async function load(file, sessionId) {
    const p = at(file, sessionId);
    let buf;
    try {
      const fh = await fs.promises.open(p, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW);
      try {
        const st = await fh.stat();
        if (st.isFile() && st.size <= FILE_MAX + HEAD_MAX) buf = await fh.readFile();
      } finally { await fh.close().catch(() => { }); }
    } catch { return null; }
    const got = buf && headOf(buf);
    if (!got || got.h.file !== file || got.h.sessionId !== sessionId || got.h.packed !== buf.length - got.end) { await drop(p); return null; }
    let text;
    try { text = await gunzip(buf.subarray(got.end), { maxOutputLength: TEXT_MAX }); } catch { await drop(p); return null; }
    const now = new Date();
    await fs.promises.utimes(p, now, now).catch(() => { });
    return text;
  }

  const forget = (file, sessionId) => drop(at(file, sessionId));

  /** Removes what belongs to transcripts that are gone. A stat for each and nothing opened, so often is cheap. */
  async function dropGone() {
    for (const [p, file] of [...whose]) if (await isGone(file)) await drop(p);
  }

  /** Removes what is no good, what belongs to a transcript that is gone, and the oldest past the limits. */
  async function sweep(now = Date.now()) {
    let names;
    try { names = await fs.promises.readdir(dir); } catch { return { files: 0, bytes: 0 }; }
    const have = [];
    for (const n of names) {
      const p = path.join(dir, n);
      const st = await fs.promises.lstat(p).catch(() => null);
      if (!st || !st.isFile()) continue;
      if (n.endsWith('.tmp')) {
        const by = /\.(\d+)\.[0-9a-f]{8}\.tmp$/.exec(n);
        if ((by && Number(by[1]) !== process.pid) || Math.abs(now - st.mtimeMs) > TMP_OLD_MS) await drop(p);
        continue;
      }
      if (!n.endsWith(EXT)) continue;
      const got = await firstBytes(p).then(headOf, () => null);
      if (!got || await isGone(got.h.file)) { await drop(p); continue; }
      whose.set(p, got.h.file);
      have.push({ p, bytes: st.size, at: st.mtimeMs });
    }
    have.sort((a, b) => b.at - a.at);
    let bytes = have.reduce((s, x) => s + x.bytes, 0);
    while (have.length > maxFiles || (bytes > maxBytes && have.length)) {
      const x = have.pop();
      bytes -= x.bytes;
      await drop(x.p);
    }
    return { files: have.length, bytes };
  }

  return { save, load, forget, dropGone, sweep, at };
}

/** Whether a stat's error says that the file is not there, and not, say, that its disk hangs. */
const notThere = (e) => e.code === 'ENOENT' || e.code === 'ENOTDIR';
const isGone = (file) => fs.promises.stat(file).then(() => false, notThere);

async function firstBytes(p) {
  const fh = await fs.promises.open(p, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW);
  try {
    const buf = Buffer.alloc(HEAD_MAX);
    const { bytesRead } = await fh.read(buf, 0, HEAD_MAX, 0);
    return buf.subarray(0, bytesRead);
  } finally { await fh.close().catch(() => { }); }
}

module.exports = { open, notThere, V };
