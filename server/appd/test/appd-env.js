'use strict';
// The environment a TEST daemon is started with, in one place. Not a test file
// (no `.test.js`), so `node --test test/*.test.js` skips it.
//
// ⚠ A TEST DAEMON NEVER TOUCHES THE REAL ~/.claude. HUGINN_APPD_CLAUDE_DIR
// defaults to ~/.claude, and a daemon pointed there reads the owner's whole
// transcript tree (the usage ledger's start-up sweep backfills a week of it),
// the real sessions/ registry and settings.json. 2026-11-29: a suite of such
// daemons ran the weekly ccusage correlation over it, eight at once, and the
// box ran out of memory. So every daemon a test starts gets a scratch Claude
// folder and HUGINN_USAGE_CCUSAGE=0. test-isolation-guard.test.js holds every
// daemon-spawning test file to it.

const fs = require('node:fs');
const path = require('node:path');

/**
 * The daemon env for a scratch root: the data and state folders as the route
 * suites lay them out, an EMPTY Claude folder, and no ccusage. `extra` wins.
 */
function appdEnv(tmpRoot, extra = {}) {
  const claudeDir = path.join(tmpRoot, 'claude');
  fs.mkdirSync(claudeDir, { recursive: true });
  return {
    ...process.env,
    HUGINN_APPD_DATA: path.join(tmpRoot, 'data'),
    HUGINN_APPD_STATE_DIR: path.join(tmpRoot, 'state'),
    HUGINN_APPD_CLAUDE_DIR: claudeDir,
    HUGINN_USAGE_CCUSAGE: '0',
    // A test that turns the weekly job on must not get a real systemd scope either.
    HUGINN_CCUSAGE_MEMORY_MAX: 'off',
    ...extra,
  };
}

module.exports = { appdEnv };
