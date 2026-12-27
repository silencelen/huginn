'use strict';
/**
 * Whether the server itself is in trouble, for the weather over the buddy's garden: how long everything
 * on it waits for the processor, for its disks and for memory, and how much room its disk has left. Two
 * words come of that (feed.js server.load and server.space). The strong one of each means something far
 * out of the ordinary, and for the first of them something that has lasted for minutes.
 *
 * ⚠ THE KERNEL'S PRESSURE FILES, AND IN A CONTAINER ONLY ITS OWN. The load average of a container, and its
 * /proc/pressure, are those of the machine around it: a neighbour's work would be a storm here.
 */

const fs = require('node:fs');
const path = require('node:path');

const GB = 1024 ** 3;
/** What is waited for: whose share of the last five minutes counts, and at what percentage that is busy, and strained. */
const WAITS = Object.freeze({ cpu: ['some', 60, 90], io: ['full', 25, 50], memory: ['full', 5, 20] });
const LEVELS = ['normal', 'busy', 'strained'];
/** The room on a disk is short with less than this left, and with less than this share of a small one. */
const SHORT = Object.freeze({ bytes: 5 * GB, share: 0.05 });
/** What has begun is over when it has gone back to this share of where it begins: at that very line it would come and go. */
const CALM = 0.7;
/** A disk that hangs does not answer at all: how much room it has is not waited for longer than this. */
const DISK_WAIT_MS = 5_000;
/** One of these is there in a container, whoever runs it. */
const CONTAINED = ['/run/systemd/container', '/.dockerenv', '/run/.containerenv'];

/**
 * @param o.dir     a folder on the disk that matters: the daemon's data
 * @param o.cgroup  where this container's pressure files are, or the machine's, and o.proc where only the machine's are
 * @param o.contained  whether this is a container
 * @returns {{ look: () => Promise<{ load: string | null, space: string | null }> }}  null is what nobody can say here
 */
function createHost({
  dir, cgroup = '/sys/fs/cgroup', proc = '/proc/pressure',
  read = (f) => fs.promises.readFile(f, 'latin1'), statfs = (d) => fs.promises.statfs(d),
  contained = CONTAINED.some((f) => fs.existsSync(f)), diskWaitMs = DISK_WAIT_MS,
} = {}) {
  const was = { cpu: 0, io: 0, memory: 0, short: false };
  let asked = null;

  /** How much of the last five minutes was waited for [what], in percent, or null. */
  async function waited(what) {
    const line = new RegExp(`^${WAITS[what][0]} .*\\bavg300=(\\d+(?:\\.\\d+)?)`, 'm');
    for (const file of [path.join(cgroup, `${what}.pressure`), ...(contained ? [] : [path.join(proc, what)])]) {
      let text = '';
      try { text = await read(file); } catch { /* the next one */ }
      const m = line.exec(text);
      if (m) return Number(m[1]);
    }
    return null;
  }

  async function load() {
    const shares = await Promise.all(Object.keys(WAITS).map(async (what) => [what, await waited(what)]));
    const known = shares.filter(([, share]) => share !== null);
    for (const [what, share] of known) {
      const [, busy, strained] = WAITS[what];
      const from = (line, level) => share >= (was[what] >= level ? line * CALM : line);
      was[what] = from(strained, 2) ? 2 : from(busy, 1) ? 1 : 0;
    }
    return known.length ? LEVELS[Math.max(...known.map(([what]) => was[what]))] : null;
  }

  /** The disk's own answer, or null. While one question is out there is no second: each holds a thread of this process until then. */
  async function room() {
    asked = asked || Promise.resolve(dir).then(statfs).catch(() => null).finally(() => { asked = null; });
    let timer;
    const late = new Promise((ok) => { timer = setTimeout(ok, diskWaitMs, null); });
    try { return await Promise.race([asked, late]); } finally { clearTimeout(timer); }
  }

  async function space() {
    const disk = await room();
    const all = disk ? disk.blocks * disk.bsize : 0;
    if (!(all > 0)) return null;
    const line = Math.min(SHORT.bytes, all * SHORT.share);
    was.short = disk.bavail * disk.bsize < (was.short ? line / CALM : line);
    return was.short ? 'short' : 'plenty';
  }

  return { look: async () => { const [l, s] = await Promise.all([load(), space()]); return { load: l, space: s }; } };
}

module.exports = { WAITS, SHORT, CALM, createHost };
