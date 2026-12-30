/**
 * How long THIS daemon was away, and how long it has been back.
 *
 * Two readers: the device watch (a device cannot check in with a daemon that is
 * down, so its silence counts from the daemon's start, #91) and the notice
 * after a restart of the machine (when the server went and when it came back,
 * #94).
 *
 * The life sign is an empty file whose modification time is moved every half
 * minute while the daemon listens. Read once at start, it says when the last
 * run was still there, after a power cut too, where nothing gets to write a
 * goodbye. One inode write, off the loop, never waited for.
 *
 * ⚠ THE WALL CLOCK STEPS. A machine without a battery clock starts at a time
 * long gone and jumps when the network answers; one that was suspended jumps as
 * well. So the time since the start is monotonic, and a jump of the wall clock
 * starts it again for whoever compares it with a wall-clock stamp (`upMs`): a
 * stamp from before the jump says nothing about how long ago that was.
 */
const fs = require('node:fs');

const ALIVE_EVERY_MS = 30_000;
/** A wall clock that moved this much more (or less) than the monotonic one has jumped. */
const JUMP_MS = 60_000;

/** The life sign in [file]: `stoppedAt` is when the run before this one was last there (ms), or null. */
function aliveMark(file, { everyMs = ALIVE_EVERY_MS, log = () => { } } = {}) {
  let stoppedAt = null;
  try { stoppedAt = Math.floor(fs.statSync(file).mtimeMs); } catch { /* the first run, or not readable */ }
  let busy = null;
  let said = false;
  const touch = () => {
    // One at a time: on a stalled disk they would pile up.
    if (busy) return busy;
    busy = (async () => {
      const at = new Date();
      try {
        try { await fs.promises.utimes(file, at, at); } catch (e) {
          if (e.code !== 'ENOENT') throw e;
          await fs.promises.writeFile(file, '', { mode: 0o600 });
        }
        said = false;
      } catch (e) {
        if (!said) log(`life sign: ${file} could not be written (${e.code || e.message})`);
        said = true;
      } finally { busy = null; }
    })();
    return busy;
  };
  let timer = null;
  const start = () => {
    if (timer) return;
    touch();
    timer = setInterval(touch, everyMs);
    timer.unref();
  };
  return { stoppedAt, touch, start };
}

/**
 * The time since `begin()`: `runMs()` in all, `upMs()` since then or since the
 * wall clock last jumped, whichever is later. Both 0 before `begin()`.
 */
function upClock({ wall = () => Date.now(), mono = () => performance.now() } = {}) {
  let began = null;
  let from = null;
  let skew = null;
  const look = () => {
    const s = wall() - mono();
    if (skew !== null && Math.abs(s - skew) >= JUMP_MS) from = mono();
    skew = s;
  };
  return {
    begin() { if (began === null) { began = mono(); from = began; look(); } },
    runMs() { return began === null ? 0 : mono() - began; },
    upMs() { if (began === null) return 0; look(); return mono() - from; },
  };
}

/**
 * How long nobody was there before a run that began [runMs] ago, in ms: from
 * the last run's life sign to this one's start. Null when it is not known, or
 * when the clock says it ended after this one began (a clock that is wrong).
 */
function awayMs({ stoppedAt, now, runMs }) {
  if (!Number.isFinite(stoppedAt) || stoppedAt === null || stoppedAt <= 0) return null;
  const ms = now - runMs - stoppedAt;
  return ms >= 0 ? ms : null;
}

module.exports = { ALIVE_EVERY_MS, JUMP_MS, aliveMark, upClock, awayMs };
