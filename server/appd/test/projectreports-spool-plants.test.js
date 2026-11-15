'use strict';
// A regression test: the fault below is described as it was found; the test holds the fix.
// B2, the spool is written by others. Two plants:
//  (1) a DIRECTORY named like a request (`<id>.req.json`) in a session folder:
//      pendingRequests refuses it ("not a plain file"), cannot unlink it, and
//      refuses it again on every tick — one log line a second, forever;
//  (2) a symlink planted in place of a session folder before its MCP server
//      files: fileRequest (the MCP side) follows it and writes the request
//      OUTSIDE `.reports/`.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const rp = require('../lib/projectreports');

test('a directory planted under a request name is refused once, not on every tick', () => {
  const state = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-3a-'));
  try {
    const dir = path.join(state, rp.REPORTS_DIRNAME, 'one-api');
    fs.mkdirSync(path.join(dir, `${Date.now()}001-4242.req.json`), { recursive: true });
    const bad = [];
    for (let tick = 0; tick < 5; tick++) rp.pendingRequests(state, { onBad: (s, f, why) => bad.push(`${s}/${f}: ${why}`) });
    assert.ok(bad.length <= 1, `refused ${bad.length} times in 5 ticks: ${bad[0]}`);
  } finally { fs.rmSync(state, { recursive: true, force: true }); }
});

test('a directory with something in it under a request name: refused once, passed over while it stays, its contents untouched', () => {
  const state = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-3c-'));
  try {
    const dir = path.join(state, rp.REPORTS_DIRNAME, 'one-api');
    const planted = path.join(dir, `${Date.now()}001-4242.req.json`);
    fs.mkdirSync(planted, { recursive: true });
    fs.writeFileSync(path.join(planted, 'keep'), 'not the spool\'s to remove');
    const bad = [];
    const tick = () => rp.pendingRequests(state, { onBad: (s, f, why) => bad.push(why) });
    for (let i = 0; i < 5; i++) tick();
    assert.equal(1, bad.length, `refused ${bad.length} times in 5 ticks`);
    assert.match(bad[0], /not a plain file; it cannot be removed and is passed over from now on/);
    assert.ok(fs.existsSync(path.join(planted, 'keep')), 'nothing removed from inside it');
    // Gone and planted again: another entry, refused (once) again.
    fs.rmSync(planted, { recursive: true });
    tick();
    fs.mkdirSync(planted);
    fs.writeFileSync(path.join(planted, 'keep'), 'again');
    for (let i = 0; i < 3; i++) tick();
    assert.equal(2, bad.length);
  } finally { fs.rmSync(state, { recursive: true, force: true }); }
});

test('the MCP side never files through a link planted in place of the spool itself', () => {
  const state = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-3d-'));
  const elsewhere = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-3d-elsewhere-'));
  try {
    fs.symlinkSync(elsewhere, path.join(state, rp.REPORTS_DIRNAME));
    assert.throws(() => rp.fileRequest(state, 'one-api', 'report', { summary: 'done' }), /the report spool folder is not a plain folder/);
    assert.deepEqual([], fs.readdirSync(elsewhere), 'nothing made through the link');
  } finally {
    fs.rmSync(state, { recursive: true, force: true });
    fs.rmSync(elsewhere, { recursive: true, force: true });
  }
});

test('the MCP side never files through a link planted in place of its session folder', () => {
  const state = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-3b-'));
  const elsewhere = fs.mkdtempSync(path.join(os.tmpdir(), 'rp-fix-3b-elsewhere-'));
  try {
    fs.mkdirSync(path.join(state, rp.REPORTS_DIRNAME), { recursive: true });
    fs.symlinkSync(elsewhere, path.join(state, rp.REPORTS_DIRNAME, 'one-api'));
    let threw = null;
    let id = null;
    try { id = rp.fileRequest(state, 'one-api', 'report', { summary: 'done' }); } catch (e) { threw = e; }
    const written = fs.readdirSync(elsewhere);
    if (id) rp.awaitAnswer(state, 'one-api', id, { waitMs: 0 }).catch(() => { });
    assert.deepEqual(written, [], `written outside .reports/ through the link: ${written.join(', ')} (threw: ${threw && threw.message})`);
  } finally {
    fs.rmSync(state, { recursive: true, force: true });
    fs.rmSync(elsewhere, { recursive: true, force: true });
  }
});
