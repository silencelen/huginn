'use strict';
// A test daemon's port: taken from its file's block of 20 (port-blocks.test.js)
// only when nothing listens there, and the daemon answering on it proven to be
// the one the test started.
//
// ⚠ ANOTHER RUN OF THE SAME FILE HAS THE SAME BLOCK. Clones of this repo run
// the same suites side by side on one box, and `base + pid % 20` is the same
// port for two runs one time in twenty, more often when a run is still
// stopping its daemon. The daemon started second could not listen and exited;
// the setup went on asking whatever held the port, which refused or answered
// another token's daemon, saw no sessions for a minute and failed every test of
// the file (offloop-j4-check.test.js, run beside another clone's copy of it).
const net = require('node:net');

/** [port] when nothing listens on it, else the next free port of its block [base, base + size). */
async function freePortInBlock(base, port, size = 20) {
  for (let i = 0; i < size; i++) {
    const p = base + ((port - base + i) % size);
    const free = await new Promise((ok) => {
      const s = net.createServer();
      s.once('error', () => ok(false));
      s.listen(p, '127.0.0.1', () => s.close(() => ok(true)));
    });
    if (free) return p;
  }
  throw new Error(`every port of ${base}..${base + size - 1} is held`);
}

/**
 * Resolves once [child] has said it listens on [port]; throws, with what it
 * printed, when it exits first or says nothing of the kind within [ms]: an
 * answer on the port would not be this test's daemon.
 *
 * [out] gives only what [child] printed, from its own spawn on: a setup that
 * restarts its daemon keeps the stopped one's listen line in the same buffer.
 * A child that has exited or been killed throws whatever [out] holds: a daemon
 * that exited is never the one answering.
 */
async function ownDaemon(child, out, port, ms = 60_000) {
  const said = `listening on 127.0.0.1:${port} `;
  const end = Date.now() + ms;
  for (;;) {
    const gone = child.exitCode !== null || child.signalCode !== null || child.killed;
    if (!gone && out().includes(said)) return;
    if (gone || Date.now() > end) {
      throw new Error(`the daemon did not listen on ${port} (exit ${child.exitCode}, signal ${child.signalCode}): ${out().slice(-1500)}`);
    }
    await new Promise((r) => { setTimeout(r, 100); });
  }
}

module.exports = { freePortInBlock, ownDaemon };
