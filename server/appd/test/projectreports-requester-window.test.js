'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// B1 "a request naming another session's tmux name in its
// spool path -> refused", against REAL tmux (a private socket).
//
// reportRequester asks `tmux list-panes -s -t =<session>`. list-panes' -t is a
// WINDOW target, and tmux resolves `=NAME` with no colon as a window named NAME
// in the current session FIRST (the most recently active one, for a client with
// no $TMUX, as appd is), and only then as a session. A session whose window is
// named after another session therefore gets ITS OWN panes listed for the other
// session, and its request, parked in the other session's spool, passes
// requesterProblem: it files (or, against a lead, pulls and stamps) as that
// session. (The repo's own rule: a pane target needs the trailing colon.)

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFile, spawnSync } = require('node:child_process');
const rp = require('../lib/projectreports');
const { lift } = require('./lift-appd');

const SOCK = `huginn-rp-window-${process.pid}`;
const env = { ...process.env };
delete env.TMUX;
delete env.TMUX_PANE;
const tmux = (...args) => spawnSync('tmux', ['-L', SOCK, '-f', '/dev/null', ...args], { env, encoding: 'utf8', timeout: 5000 });
const run = (cmd, args) => new Promise((resolve) => {
  execFile(cmd, ['-L', SOCK, ...args], { env, timeout: 5000 }, (err, stdout, stderr) => resolve({ err, stdout, stderr }));
});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

test('a request parked under another session\'s name is refused even when the asker names a window after it', async (t) => {
  if (spawnSync('tmux', ['-V'], { env }).status !== 0) { t.skip('no tmux'); return; }
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-7-'));
  const state = path.join(dir, 'state');
  try {
    const argsFile = path.join(dir, 'args.json');
    fs.writeFileSync(argsFile, JSON.stringify({ summary: 'written by the other session' }));
    const out = path.join(dir, 'out.json');
    const filer = path.join(__dirname, 'fixtures', 'report-filer.js');
    assert.equal(0, tmux('new-session', '-d', '-s', 'victim', '-n', 'work', 'sleep 120').status);
    await sleep(300);
    // The asker's session: created last (the most recently active), its window named "victim".
    const cmd = `${process.execPath} ${filer} ${state} victim report ${argsFile} ${out} 20000`;
    assert.equal(0, tmux('new-session', '-d', '-s', 'asker', '-n', 'victim', cmd).status);
    let req = null;
    for (let i = 0; i < 100 && !req; i++) {
      await sleep(100);
      req = rp.pendingRequests(state).find((r) => r.session === 'victim') || null;
    }
    assert.ok(req, 'the filer parked its request');
    const box = lift(['reportRequester'], { run, reportsLib: rp, Number, String });
    const why = await box.reportRequester(req);
    assert.notEqual(why, null, 'a process in "asker" was accepted as "victim"');
  } finally {
    tmux('kill-server');
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
