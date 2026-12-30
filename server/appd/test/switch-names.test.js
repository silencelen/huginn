'use strict';
// The commands name switches of the desktop app to people who then look for them: each has to be called what it is called there.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const read = (p) => fs.readFileSync(path.join(__dirname, '..', '..', '..', p), 'utf8');
const named = (p, re) => { const m = re.exec(read(p)); assert.ok(m, `${p} names a switch`); return m[1]; };

test('a switch the terminal speaks of is one the desktop app has', () => {
  const app = read('mobile/app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/settings/ThisMachine.kt');
  for (const name of [
    named('server/bin/huginn-devices', /\\"([^"\\]+)\\" in the desktop app/),
    named('client/huginn-device', /That is what "([^"]+)" turns on for a desktop/),
  ]) assert.ok(app.includes(`title = "${name}"`), `the desktop app has no switch called "${name}"`);
});
