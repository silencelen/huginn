'use strict';
// The headroom settings are written on the event loop, and the apps send their whole form at every save: a save that
// changes nothing writes nothing. The routes' own code and the settings file's, over a file in a folder of its own.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { lift, between } = require('./appd-lift');
const headroomLib = require('../lib/headroom');
const stateFileLib = require('../lib/statefile');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-settings-unchanged-'));
after(() => fs.rmSync(dir, { recursive: true, force: true }));
const file = path.join(dir, 'headroom-settings.json');
const jsonCopy = (o) => JSON.parse(JSON.stringify(o));

const PATCH = between("    if (req.method === 'PATCH' && p === '/v1/headroom/settings') {", 'return sendJson(res, 200, v.settings);\n    }\n');
const ALIAS = between("    if (req.method === 'POST' && p === '/v1/autoswitch') {", '        threshold: v.settings.accountSwitch.threshold,\n      });\n    }\n');
const ticks = [];
const { fns } = lift(['saveHeadroomSettings', 'saveChangedHeadroomSettings', 'headroomSettingsFile', 'freshHeadroomSettings', 'settingsLate', 'parseHeadroomSettings'], {
  fs, headroomLib, stateFileLib, jsonCopy, log: () => { }, DATA_DIR: dir, HEADROOM_SETTINGS_FILE: file,
  readJsonBody: async (req) => req.body, writeCliDefaultModel: () => ({ ok: true, changed: false }),
  sendJson: (res, status, body) => ({ status, body }), sendErr: (res, status, error) => ({ status, error }),
  headroomTick: async () => { ticks.push('headroom'); }, autoswitchTick: async () => { ticks.push('autoswitch'); },
}, { extra: `async function route(method, p, body) { const req = { method, body }, res = null;\n${PATCH}\n${ALIAS}\n}`, exports: ['route'] });

const patch = (body) => fns.route('PATCH', '/v1/headroom/settings', body);
/** Every write puts a new file in its place. */
const written = () => { const { ino, mtimeNs } = fs.statSync(file, { bigint: true }); return `${ino} ${mtimeNs}`; };

test('a save that changes nothing leaves the file alone, and a change is in it', async () => {
  fs.writeFileSync(file, `${JSON.stringify(headroomLib.defaults(), null, 2)}\n`);
  const first = written();
  const { body: form } = await patch({});
  assert.deepEqual(form, jsonCopy(headroomLib.defaults()), 'it is answered with the settings all the same');
  await patch(form);
  assert.equal(written(), first, 'nothing in it, and the whole form as it is');
  assert.deepEqual(ticks, ['headroom', 'headroom'], 'and the limits are looked at each time');

  const other = form.stopFablePct - 1;
  assert.equal((await patch({ ...form, stopFablePct: other })).body.stopFablePct, other);
  const second = written();
  assert.notEqual(second, first);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).stopFablePct, other);
  await patch({ stopFablePct: other });
  assert.equal(written(), second);

  assert.equal((await patch({ stopFablePct: 'most of it' })).status, 400);
  assert.equal(written(), second);
});

test('nor does the older route for the account switch', async () => {
  const { accountSwitch } = (await patch({})).body;
  const before = written();
  assert.deepEqual((await fns.route('POST', '/v1/autoswitch', accountSwitch)).body, { enabled: accountSwitch.enabled, threshold: accountSwitch.threshold });
  assert.equal(written(), before);
  assert.equal((await fns.route('POST', '/v1/autoswitch', { enabled: !accountSwitch.enabled })).body.enabled, !accountSwitch.enabled);
  assert.notEqual(written(), before);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).accountSwitch.enabled, !accountSwitch.enabled);
});

test('a line added to the file by hand is kept, and counts as what it says', async () => {
  const now = JSON.parse(fs.readFileSync(file, 'utf8'));
  fs.writeFileSync(file, JSON.stringify({ ...now, autoResume: !now.autoResume }));
  const before = written();
  assert.equal((await patch({})).body.autoResume, !now.autoResume);
  assert.equal(written(), before);
  assert.equal((await patch({ autoResume: now.autoResume })).body.autoResume, now.autoResume);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).autoResume, now.autoResume);
});

test('a file that is broken, says nothing valid or is gone is put right by the next save, one that changes nothing too', async () => {
  const whole = jsonCopy(headroomLib.defaults());
  const files = { 'cut off': '{ "defaultModel": "op', empty: '', 'not allowed': JSON.stringify({ ...whole, ladderPct: 1, headsUpPct: 99 }), gone: null };
  for (const [what, text] of Object.entries(files)) {
    for (const save of [() => patch(whole), () => patch({}), () => fns.route('POST', '/v1/autoswitch', whole.accountSwitch)]) {
      if (text === null) fs.rmSync(file, { force: true }); else fs.writeFileSync(file, text);
      assert.equal((await save()).status, 200);
      assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')), whole, what);
      const now = written();
      await save();
      assert.equal(written(), now, `${what}: and then it is left alone`);
    }
  }
});
