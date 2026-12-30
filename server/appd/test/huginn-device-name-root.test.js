'use strict';
// `huginn-device on --name X --root DIR`: a name the server would refuse and a
// folder that is not one are refused at once, and a folder is stored as a whole
// path. `--root .` was stored as typed, and work then started in the home.
//
// The enrolment itself goes to a closed port: what is looked at is what was
// stored before it. Binds no ports, so no range in the port table.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const RUNNER = path.join(__dirname, '..', '..', '..', 'client', 'huginn-device');
const runner = require(RUNNER);

let tmp;
before(() => { tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'device-root-'))); });
after(() => { if (tmp) fs.rmSync(tmp, { recursive: true, force: true }); });

function on(args, { cwd = tmp } = {}) {
  const dir = fs.mkdtempSync(path.join(tmp, 'conf-'));
  const r = spawnSync(process.execPath, [RUNNER, 'on', '--url', 'https://127.0.0.1:9', ...args], {
    cwd, encoding: 'utf8', timeout: 30000, env: { ...process.env, HOME: tmp, HUGINN_DEVICE_DIR: dir, HUGINN_APPD_TOKEN: 'stand-in' },
  });
  let conf = null;
  try { conf = JSON.parse(fs.readFileSync(path.join(dir, 'device.json'), 'utf8')); } catch { /* nothing stored */ }
  return { ...r, conf };
}

test('--root is stored as a whole path from the folder the person is in', () => {
  const odd = path.join(tmp, 'My "work" für alle\'s');
  fs.mkdirSync(path.join(odd, 'sub'), { recursive: true });
  for (const [given, want] of [['.', odd], ['sub/', path.join(odd, 'sub')], ['~', tmp], [odd, odd]]) {
    assert.equal(on(['--scope', 'work', '--root', given], { cwd: odd }).conf?.root, want, given);
  }
});

test('what is no folder is refused, and nothing is stored', () => {
  fs.writeFileSync(path.join(tmp, 'file'), '');
  for (const bad of ['/nonexistent', 'file', 'no/such']) {
    const r = on(['--scope', 'work', '--root', bad]);
    assert.equal(r.status, 2, `${bad}: ${r.stderr}`);
    assert.match(r.stderr, /folder/);
    assert.equal(r.conf, null);
  }
});

test('a name the server would refuse is refused with the rule, and nothing is stored', () => {
  for (const bad of ['a/b', '-x', 'grün', 'x'.repeat(41)]) {
    const r = on([`--name=${bad}`]);
    assert.equal(r.status, 2, bad);
    assert.match(r.stderr, /1 to 40 letters/);
    assert.equal(r.conf, null);
  }
  assert.equal(on(['--name', 'box 2']).conf?.name, 'box 2');
});

test('the rule is the server\'s own, and a stand-in name always passes it', () => {
  assert.match(fs.readFileSync(path.join(__dirname, '..', 'lib', 'devices.js'), 'utf8'), new RegExp(`NAME_RE = ${String(runner.NAME_RE).replace(/[.*+?^${}()|[\]\\/]/g, '\\$&')};`));
  for (const [n, want] of [['a/b & <c>', 'a-b-c'], ['日本', 'computer-cf2abf'], ['büro', 'b-ro-2616f0'], ['é'.repeat(90), 'computer-8177f0'], ['', 'computer'], ['_x', 'x'], ['box', 'box'], ['x'.repeat(60), 'x'.repeat(40)]]) {
    assert.equal(runner.safeDeviceName(n), want);
    assert.match(runner.safeDeviceName(n), runner.NAME_RE);
  }
});
