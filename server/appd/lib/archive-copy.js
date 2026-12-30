'use strict';
// The copy of a conversation that an archived session keeps: making one, and what one may be believed for.
//
// The original may be deleted because of it, so nobody takes a copy's word for what it holds. [keepCopy] writes beside
// the place, reads back what it wrote, has it on the disk and only then puts it in place: a full disk, a kill in the
// middle or a power cut leaves the copy that was there. Whoever deletes the original compares the two once more, byte
// for byte ([holdsAll]). Both work in pieces, for a conversation can be larger than the memory, and off the event loop.

const nodeFs = require('node:fs');
const zlib = require('node:zlib');
const { pipeline } = require('node:stream/promises');
const { transcriptWindow } = require('./archive');

const PIECE = 1024 * 1024;

/** The bytes of [h] from [at] on into [buf], as many as fit and are there: a read may give less than was asked for. → how many */
async function fill(h, buf, at) {
  let n = 0;
  while (n < buf.length) {
    const { bytesRead } = await h.read(buf, n, buf.length - n, at + n);
    if (!bytesRead) break;
    n += bytesRead;
  }
  return n;
}

/** Whether [h] has [bytes] at [at]; [buf] is room of at least that size. */
async function hasAt(h, bytes, at, buf) {
  const mine = buf.subarray(0, bytes.length);
  return await fill(h, mine, at) === bytes.length && mine.equals(bytes);
}

const sameStat = (a, b) => a.dev === b.dev && a.ino === b.ino && a.size === b.size && a.mtimeMs === b.mtimeMs;

/**
 * Whether the file [copy] holds all of [original], read now: the two are equal, or the original is the copy's beginning.
 * → the original's stat as it was compared, which must still be its stat when it goes; null where the copy lacks
 * anything, or one of the two cannot be read, is no plain file, or was written meanwhile. [packed]: the original is gzipped.
 */
async function holdsAll(copy, original, { fs = nodeFs, packed = false } = {}) {
  const k = nodeFs.constants;
  const open = (f) => fs.promises.open(f, k.O_RDONLY | k.O_NOFOLLOW | k.O_NONBLOCK);
  let mine; let theirs;
  try {
    mine = await open(copy); theirs = await open(original);
    const [cst, st] = [await mine.stat(), await theirs.stat()];
    if (!cst.isFile() || !st.isFile() || (!packed && st.size > cst.size)) return null;
    const room = Buffer.allocUnsafe(PIECE);
    let at = 0;
    if (packed) {
      const gunzip = zlib.createGunzip({ chunkSize: 256 * 1024 });
      let same = true;
      await pipeline(theirs.createReadStream({ autoClose: false, start: 0 }), gunzip, async (chunks) => {
        for await (const chunk of chunks) {
          if (!(same = await hasAt(mine, chunk, at, room))) return;   // enough seen
          at += chunk.length;
        }
      }).catch((e) => { if (same) throw e; });
      if (!same) return null;
    } else {
      const piece = Buffer.allocUnsafe(PIECE);
      for (let n; (n = await fill(theirs, piece, at)) > 0; at += n) {
        if (!await hasAt(mine, piece.subarray(0, n), at, room)) return null;
      }
      if (at !== st.size) return null;
    }
    return sameStat(await theirs.stat(), st) ? st : null;
  } catch { return null; } finally {
    await mine?.close().catch(() => { });
    await theirs?.close().catch(() => { });
  }
}

/** Where a copy of the last bytes of [h] begins: at [start], or after the first line break behind it, so that it has whole lines only. */
async function lineStart(h, start, size) {
  const probe = Buffer.alloc(Math.min(PIECE, size - start));
  const nl = probe.subarray(0, await fill(h, probe, start)).indexOf(0x0a);
  return nl >= 0 ? start + nl + 1 : start;
}

/**
 * Copies the conversation [src] to [dst], its last lines only where it is over [cap] bytes. Throws where that cannot be
 * done, and then [dst] is as it was. → `{bytes, truncated, srcSize}`: what [dst] holds, and how long [src] was. A copy
 * that is there and longer stays, with `kept: true`: a conversation only grows, so a shorter original has lost something.
 * [packed]: [src] is gzipped. One at a time for a [dst]: the caller sees to that.
 */
async function keepCopy(src, dst, { cap, packed = false, fs = nodeFs } = {}) {
  const fsp = fs.promises;
  if (packed) {
    const whole = `${dst}.unpacked`;
    try {
      await pipeline(fs.createReadStream(src), zlib.createGunzip({ chunkSize: 256 * 1024 }), fs.createWriteStream(whole, { mode: 0o600 }));
      return await keepCopy(whole, dst, { cap, fs });
    } finally { await fsp.unlink(whole).catch(() => { }); }
  }
  const tmp = `${dst}.tmp`;
  const from = await fsp.open(src, 'r');
  let to;
  try {
    const { size } = await from.stat();
    const { start: after, truncated } = transcriptWindow(size, cap);
    const start = truncated ? await lineStart(from, after, size) : 0;
    to = await fsp.open(tmp, 'w+', 0o600);
    const piece = Buffer.allocUnsafe(PIECE);
    let bytes = 0;
    for (let n; (n = await fill(from, piece, start + bytes)) > 0;) {
      // A full disk may take a part of it and say so only with the next piece.
      for (let done = 0; done < n;) {
        const { bytesWritten } = await to.write(piece, done, n - done, bytes + done);
        if (!bytesWritten) throw new Error('nothing more could be written');
        done += bytesWritten;
      }
      bytes += n;
    }
    const room = Buffer.allocUnsafe(PIECE);
    for (let at = 0; at < bytes; at += piece.length) {
      const n = await fill(from, piece.subarray(0, Math.min(piece.length, bytes - at)), start + at);
      if (!n || !await hasAt(to, piece.subarray(0, n), at, room)) throw new Error('what was written is not what was read');
    }
    await to.sync();
    const old = await fsp.stat(dst).catch(() => null);
    if (old && !truncated && old.size > bytes) return { bytes: old.size, truncated: false, srcSize: size, kept: true };
    await fsp.rename(tmp, dst);
    return { bytes, truncated, srcSize: start + bytes };
  } finally {
    await from.close().catch(() => { });
    await to?.close().catch(() => { });
    await fsp.unlink(tmp).catch(() => { });   // in place by now, or not to be
  }
}

module.exports = { holdsAll, keepCopy };
