'use strict';
// D13 review d, item 3: `claude --version` that prints a wrapper's banner line
// FIRST and the real version on the next line (`nvm exec` prints "Running node
// ..." on stdout; the fix's own route fixture is exactly this) reads as
// "unknown" for good: shortClaudeVersion and claudeVersion look at line 1 only.
// Then no launch on that host ever gets `--name` (2.1.316 takes it), and the
// phone setup (PhoneSetupFlow.claudeVerdict) tells the person "huginn could not
// run claude on the server. Install Claude Code there", where before fix d it
// showed the line it got. A junk line must never be a version (fix d item 3);
// the version line beside it still is one.
//
// The daemon's REAL functions, lifted, with `run` answering what the wrapper prints.

const { test } = require('node:test');
const assert = require('node:assert');
const { SRC, lift } = require('./appd-lift');

const STATE = SRC.split('\n').filter((l) => /^(?:let|const) (?:cachedClaudeVersion|claudeVersionAt|claudeVersionAsk|CLAUDE_VERSION_TTL_MS)\b/.test(l)).join('\n');
const BANNER_THEN_VERSION = 'Running node v20.11.0 (npm v10.2.4)\n2.1.316 (Claude Code)\n';

function setup(stdout) {
  const { fns } = lift(['claudeVersion', 'shortClaudeVersion'], {
    Date: { now: () => Date.parse('2026-12-03T12:00:00.000Z') },
    runtimeLib: require('../lib/runtime'),
    run: () => Promise.resolve({ err: null, stdout, stderr: '' }),
  }, { extra: STATE });
  return fns;
}

test('control: a plain version line is the version', async () => {
  const { claudeVersion, shortClaudeVersion } = setup('2.1.316 (Claude Code)\n');
  assert.equal(shortClaudeVersion(await claudeVersion()), '2.1.316');
});

test('control: a banner alone stays unknown (fix d item 3)', async () => {
  const { claudeVersion, shortClaudeVersion } = setup('Running node v20.11.0 (npm v10.2.4)\n');
  assert.equal(await claudeVersion(), 'unknown');
  assert.equal(shortClaudeVersion('Running node v20.11.0 (npm v10.2.4)'), null);
});

test('a banner, then the version on line 2: the version is known', async () => {
  const { claudeVersion, shortClaudeVersion } = setup(BANNER_THEN_VERSION);
  const said = await claudeVersion();
  assert.notEqual(said, 'unknown', 'the status route tells the apps Claude Code could not be run');
  assert.equal(shortClaudeVersion(said), '2.1.316');
});
