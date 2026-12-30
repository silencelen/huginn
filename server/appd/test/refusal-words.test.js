'use strict';
// The same no is said in the same words wherever it is said: two sentences for one thing read like two things.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const devices = require('../lib/devices');

const daemon = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');

test('a model nobody serves any more: one sentence, whoever is asked for it', () => {
  assert.match(daemon, /return \{ error: devicesLib\.canServe\(null\)\.reason \};/);
  assert.match(devices.canServe(null).reason, /^no enrolled machine serves this model any more\. /);
});

test('the older sentence of each pair is gone', () => {
  for (const [older, now] of [
    ['chat has an active run', 'this chat is still working. Wait until it has finished, or stop it'],
    ['the question changed since it was offered', 'it has changed in the meantime. Read it again'],
    ['will not say what it is called', 'the session was renamed, but its name could not be read. Look in the list'],
    ['will not say what it called', 'the session was started, but its name could not be read. Look in the list'],
    ['see the daemon journal', 'something went wrong on the server. Its log says what'],
    ['on this host`', 'is not a directory on the server`'],
  ]) {
    assert.ok(!daemon.includes(older), older);
    assert.ok(daemon.includes(now), now);
  }
});
