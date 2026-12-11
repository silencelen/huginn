'use strict';
// For walks-offloop.test.js only, loaded into its daemon with --require after
// state-offloop-slowdisk.js. It does nothing unless WALKS_STUCK_ROOT is set.
//
// While the file WALKS_STUCK_GATE exists, an fs.promises call (readFile, readdir,
// stat, access) on a path under WALKS_STUCK_ROOT matching WALKS_STUCK_ONLY (a
// pattern on the path below the root) does not return; it goes on once the gate is
// removed. A disk that hangs for the off-loop walks only: every synchronous call,
// and every path outside, stays as it is, so the daemon's own timers that still read
// the same disk on the loop (the registry reconcile) are not what the test measures.

const fs = require('node:fs');
const path = require('node:path');

const root = process.env.WALKS_STUCK_ROOT;
if (root) {
  const gate = process.env.WALKS_STUCK_GATE || '';
  const only = process.env.WALKS_STUCK_ONLY ? new RegExp(process.env.WALKS_STUCK_ONLY) : null;
  const realExists = fs.existsSync;
  const under = (p) => typeof p === 'string' && p.startsWith(root + path.sep) && (!only || only.test(p.slice(root.length + 1)));
  const held = () => new Promise((ok) => {
    const t = setInterval(() => { if (!realExists(gate)) { clearInterval(t); ok(); } }, 50);
  });
  for (const name of ['readFile', 'readdir', 'stat', 'access']) {
    const orig = fs.promises[name];
    fs.promises[name] = async function stuckAsync(p, ...a) {
      if (gate && under(p) && realExists(gate)) await held();
      return orig.call(this, p, ...a);
    };
  }
}
