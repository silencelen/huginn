'use strict';
// Every test file that starts huginn-appd.js must give that daemon a scratch
// Claude folder and switch the weekly ccusage off: through ./appd-env's
// appdEnv(), or by setting BOTH HUGINN_APPD_CLAUDE_DIR and HUGINN_USAGE_CCUSAGE
// where it builds the daemon's env. Without them the daemon reads the real
// ~/.claude (see appd-env.js for the 2026-11-29 outage this prevents).

// This file starts no daemon; its sample sources only LOOK like spawns to the
// no-owner-contact guard, which is satisfied the honest way.
require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

// A node child started on huginn-appd.js, directly or through a DAEMON constant.
const SPAWNS_DAEMON = /\b(?:spawn|spawnSync|fork)\(\s*process\.execPath,\s*\[\s*(?:DAEMON\b|[^\]]*huginn-appd\.js)/;
const USES_HELPER = /require\('\.\/appd-env'\)/;

/** The problems with one test file's source, as short phrases; [] when it is fine. */
function isolationProblems(src) {
  if (!SPAWNS_DAEMON.test(src)) return [];
  if (USES_HELPER.test(src)) return [];
  const out = [];
  if (!/\bHUGINN_APPD_CLAUDE_DIR\s*:/.test(src)) out.push('no HUGINN_APPD_CLAUDE_DIR');
  if (!/\bHUGINN_USAGE_CCUSAGE\s*:/.test(src)) out.push('no HUGINN_USAGE_CCUSAGE');
  // A daemon with the weekly job ON would put it in a REAL systemd scope on a
  // systemd host (lib/hostguard ccusageInvocation): such a test switches it off.
  if (/\bHUGINN_USAGE_CCUSAGE\s*:\s*['"]1['"]/.test(src) && !/\bHUGINN_CCUSAGE_MEMORY_MAX\s*:\s*['"]off['"]/.test(src)) {
    out.push("HUGINN_USAGE_CCUSAGE '1' without HUGINN_CCUSAGE_MEMORY_MAX 'off'");
  }
  return out;
}

test('every test that starts a daemon gives it a scratch Claude folder and no ccusage', () => {
  const dir = __dirname;
  const bad = [];
  let spawners = 0;
  for (const f of fs.readdirSync(dir).filter((n) => n.endsWith('.js'))) {
    const src = fs.readFileSync(path.join(dir, f), 'utf8');
    if (SPAWNS_DAEMON.test(src)) spawners++;
    const p = isolationProblems(src);
    if (p.length) bad.push(`${f} (${p.join(', ')})`);
  }
  assert.ok(spawners > 50, `the guard found only ${spawners} daemon-spawning files: its pattern has gone stale`);
  assert.deepEqual(bad, [], `these start a daemon that can read the real ~/.claude: ${bad.join('; ')}`);
});

test('the guard rejects a file that lacks either key, and accepts the helper or both keys', () => {
  const spawn = "const d = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], { env: { ...process.env, HUGINN_APPD_DATA: x } });\n";
  assert.deepEqual(isolationProblems(spawn), ['no HUGINN_APPD_CLAUDE_DIR', 'no HUGINN_USAGE_CCUSAGE']);
  assert.deepEqual(isolationProblems(spawn + "HUGINN_APPD_CLAUDE_DIR: c,\n"), ['no HUGINN_USAGE_CCUSAGE']);
  assert.deepEqual(isolationProblems(spawn + "HUGINN_USAGE_CCUSAGE: '0',\n"), ['no HUGINN_APPD_CLAUDE_DIR']);
  assert.deepEqual(isolationProblems(spawn + "HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: '0'"), []);
  assert.deepEqual(isolationProblems(spawn + "HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: '1'"),
    ["HUGINN_USAGE_CCUSAGE '1' without HUGINN_CCUSAGE_MEMORY_MAX 'off'"]);
  assert.deepEqual(isolationProblems(spawn + "HUGINN_APPD_CLAUDE_DIR: c, HUGINN_USAGE_CCUSAGE: '1', HUGINN_CCUSAGE_MEMORY_MAX: 'off'"), []);
  assert.deepEqual(isolationProblems("const { appdEnv } = require('./appd-env');\n" + spawn), []);
  // A comment naming the key is not setting it.
  assert.deepEqual(isolationProblems(spawn + '// HUGINN_APPD_CLAUDE_DIR HUGINN_USAGE_CCUSAGE\n'), ['no HUGINN_APPD_CLAUDE_DIR', 'no HUGINN_USAGE_CCUSAGE']);
  // A DAEMON constant counts as a spawn; a file that only READS the source does not.
  assert.ok(isolationProblems('const c = spawn(process.execPath, [DAEMON], { env });').length === 2);
  assert.deepEqual(isolationProblems("const SRC = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');"), []);
});

test('appdEnv: an empty scratch Claude folder, no ccusage, extra wins', () => {
  const { appdEnv } = require('./appd-env');
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-env-'));
  try {
    const env = appdEnv(tmp, { HUGINN_USAGE_CCUSAGE: '1', FOO: 'bar' });
    assert.strictEqual(env.HUGINN_APPD_CLAUDE_DIR, path.join(tmp, 'claude'));
    assert.deepEqual(fs.readdirSync(env.HUGINN_APPD_CLAUDE_DIR), []);
    assert.strictEqual(env.HUGINN_APPD_DATA, path.join(tmp, 'data'));
    assert.strictEqual(env.HUGINN_USAGE_CCUSAGE, '1');
    assert.strictEqual(env.FOO, 'bar');
    assert.strictEqual(appdEnv(tmp).HUGINN_USAGE_CCUSAGE, '0');
  } finally { fs.rmSync(tmp, { recursive: true, force: true }); }
});
