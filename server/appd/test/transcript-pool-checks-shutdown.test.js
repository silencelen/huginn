'use strict';
// E8 hostile check (untracked), attack 2: SIGTERM while two history pages are
// being read and sixteen wait. The daemon must exit within its normal stop time
// (stop-daemon's 10 s; an idle daemon's own stop as the yardstick), with no
// reader thread keeping it alive and no request left hanging.
//
// SAFETY: transcript-pool-checks-harness (scratch dirs, scratch Claude folder,
// HUGINN_USAGE_CCUSAGE '0', private tmux socket).
require('./no-owner-contact');
require('./tmux-cleanup');

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const crypto = require('node:crypto');
const { performance } = require('node:perf_hooks');
const { writeTranscript } = require('./synthetic-transcript');
const { startDaemon, wait } = require('./transcript-pool-checks-harness');

let PORT = 14500 + (process.pid % 40);
const { freePortInBlock } = require('./daemon-port');   // each start moves PORT to a free port of its block

async function sigterm(d) {
  const t0 = performance.now();
  d.child.kill('SIGTERM');
  const timeout = new Promise((r) => setTimeout(() => r(null), 30_000));
  const how = await Promise.race([d.exited, timeout]);
  return { ms: performance.now() - t0, how };
}

test('attack 2: SIGTERM with two pages reading and sixteen queued: the daemon exits as fast as an idle one, and no request hangs', async (t) => {
  PORT = await freePortInBlock(14500, PORT, 40);   // another run of this file may hold the block's pick
  const idle = await startDaemon({ port: PORT, tag: 's0' });
  let idleStop;
  try { idleStop = await sigterm(idle); } finally { await idle.stop(); }
  assert.ok(idleStop.how, 'an idle daemon stops');

  PORT = await freePortInBlock(14500, PORT, 40);   // another run of this file may hold the block's pick
  const d = await startDaemon({ port: PORT, tag: 's1' });
  try {
    const file = path.join(d.tmp, 'projects', 'big.jsonl');
    const lay = writeTranscript(file, 330);
    const name = `sbig_${process.pid}`;
    d.session(name, file, crypto.randomUUID());
    const pending = [];
    for (let k = 0; k < 18; k++) {
      pending.push(d.api(`/v1/sessions/${name}/transcript?until=${lay.starts[20 + k]}&limit=800`)
        .then((r) => `answered ${r.status}`, (e) => `ended (${e.name})`));
    }
    await wait(120);
    const busyStop = await sigterm(d);
    const ends = await Promise.race([Promise.all(pending), wait(15_000).then(() => null)]);
    t.diagnostic(`idle stop ${Math.round(idleStop.ms)} ms; busy stop ${Math.round(busyStop.ms)} ms `
      + `(${busyStop.how ? `code ${busyStop.how.code}, signal ${busyStop.how.signal}` : 'STILL RUNNING after 30 s'}); `
      + `requests: ${ends ? [...new Set(ends)].join(', ') : 'some still hanging after 15 s'}`);
    assert.ok(busyStop.how, 'the daemon exited');
    assert.strictEqual(busyStop.how.code, 0, `exit ${busyStop.how.code} / ${busyStop.how.signal}`);
    assert.ok(busyStop.ms < 10_000 && busyStop.ms < idleStop.ms + 3000, `stop took ${Math.round(busyStop.ms)} ms (idle: ${Math.round(idleStop.ms)} ms)`);
    assert.ok(ends, 'every request ended');
  } finally { await d.stop(); }
});
