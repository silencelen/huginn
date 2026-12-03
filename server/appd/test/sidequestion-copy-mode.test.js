'use strict';
// Copy mode: a pane scrolled in tmux (copy mode) takes the Esc itself (emacs
// keys cancel the mode, vi keys clear the selection) and `#{C/r:...}` still
// searches the base screen, so the footer check alone passes. The guarded Esc
// therefore also requires `#{pane_in_mode}` to be 0 inside the tmux server:
// nothing is sent, no memo is set, and Dismiss answers 409 `scrolled`.
//
// The pane is test/fixtures/stub-btw.js: it draws the overlay and, like Claude
// Code, closes it on an Esc that reaches it (HG_BTW_THEN). The io below is the
// route's own (huginn-appd.js, POST /v1/sessions/:name/side/dismiss).
// Private tmux server (`-L huginn-d4r-<pid>`, -f /dev/null), killed in after().

const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync, execFile } = require('node:child_process');
require('./tmux-cleanup');
const sideLib = require('../lib/sidequestion');
const { size } = require('./btw-screens');

const SOCK = `huginn-d4r-${process.pid}`;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^TMUX/.test(k)));
const base = ['-u', '-L', SOCK, '-f', '/dev/null'];
const tmuxSync = (args) => execFileSync('tmux', [...base, ...args], { encoding: 'utf8', env });
const tmuxRun = (args) => new Promise((resolve) => {
  execFile('tmux', [...base, ...args], { encoding: 'utf8', env, timeout: 10_000 },
    (err, stdout, stderr) => resolve({ err, stdout: stdout ?? '', stderr: stderr ?? '' }));
});

let tmp;
before(() => { tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-d4r-')); });
after(() => {
  try { tmuxSync(['kill-server']); } catch { /* none left */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

async function overlayPane(name, modeKeys) {
  const show = 'full-answered-100x40';
  const keys = path.join(tmp, `${name}.keys`);
  fs.writeFileSync(keys, '');
  const [w, h] = size(show);
  const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
  tmuxSync(['new-session', '-d', '-s', name, '-c', tmp, '-x', String(w), '-y', String(h),
    `env HG_BTW_SHOW=${q(show)} HG_BTW_THEN='full-closed-100x40' HG_BTW_KEYS=${q(keys)} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'stub-btw.js'))}`]);
  tmuxSync(['set-option', '-g', 'mode-keys', modeKeys]);
  for (let i = 0; i < 100 && !tmuxSync(['capture-pane', '-p', '-t', `=${name}:`]).includes('Esc to close'); i++) await wait(100);
  await wait(150);
  const paneId = tmuxSync(['display-message', '-p', '-t', `=${name}:`, '#{pane_id}']).trim();
  return { keys, paneId };
}

/** The route's io, word for word but for the socket. */
function routeIo(name, memos) {
  let pane = null;
  return {
    capture: async () => {
      const cap = await tmuxRun(['display-message', '-p', '-t', `=${name}:`, '#{pane_id}',
        ';', 'capture-pane', '-p', '-e', '-t', `=${name}:`]);
      if (cap.err) return null;
      const rows = cap.stdout.replace(/\n$/, '').split('\n');
      pane = rows.shift();
      return /^%\d+$/.test(pane) ? rows : null;
    },
    escape: async (lines) => {
      const argv = sideLib.guardedEscape(pane, lines);
      if (!argv) return 'held';
      const sent = await tmuxRun(argv);
      if (sent.err) return false;
      if (sent.stdout.includes(sideLib.ESC_SENT)) return true;
      return sent.stdout.includes(sideLib.ESC_SCROLLED) ? 'scrolled' : 'held';
    },
    sleep: wait,
    recent: {
      get: () => memos.get(name) || null,
      set: (v) => memos.set(name, v),
      clear: () => memos.delete(name),
    },
  };
}

test('a pane in copy mode (emacs keys): no Esc, no memo, 409 scrolled; after leaving copy mode the Esc closes it', async () => {
  const name = `d4r-emacs-${process.pid}`;
  const { keys, paneId } = await overlayPane(name, 'emacs');
  const memos = new Map();
  const io = routeIo(name, memos);
  const side = sideLib.sideQuestion(await io.capture());
  assert.ok(side, 'the overlay is up');
  tmuxSync(['copy-mode', '-t', paneId]);
  assert.equal(tmuxSync(['display-message', '-p', '-t', paneId, '#{pane_in_mode}']).trim(), '1');

  const first = await sideLib.dismissSide(io, side.id, { settleMs: 300, stepMs: 100 });
  assert.equal(first.status, 409);
  assert.equal(first.body.reason, 'scrolled');
  assert.equal(fs.readFileSync(keys).includes(0x1b), false, 'no Esc reached the pane');
  assert.equal(tmuxSync(['display-message', '-p', '-t', paneId, '#{pane_in_mode}']).trim(), '1', 'copy mode untouched');
  assert.equal(memos.size, 0, 'no memo');

  tmuxSync(['send-keys', '-t', paneId, '-X', 'cancel']);
  const second = await sideLib.dismissSide(io, side.id, { settleMs: 1500, stepMs: 100 });
  assert.deepEqual(second.body, { ok: true, sent: true, closed: true });
  assert.equal(fs.readFileSync(keys).includes(0x1b), true);
});

test('a pane in copy mode (vi keys): the same, and the selection is not touched', async () => {
  const name = `d4r-vi-${process.pid}`;
  const { keys, paneId } = await overlayPane(name, 'vi');
  const memos = new Map();
  const io = routeIo(name, memos);
  const side = sideLib.sideQuestion(await io.capture());
  assert.ok(side, 'the overlay is up');
  tmuxSync(['copy-mode', '-t', paneId]);
  const first = await sideLib.dismissSide(io, side.id, { settleMs: 300, stepMs: 100 });
  assert.equal(first.status, 409);
  assert.equal(first.body.reason, 'scrolled');
  assert.equal(fs.readFileSync(keys).includes(0x1b), false);
  assert.equal(tmuxSync(['display-message', '-p', '-t', paneId, '#{pane_in_mode}']).trim(), '1');
  assert.equal(memos.size, 0);
});
