'use strict';
// Limits that keep one runaway job from taking every session down with it.
//
// 2026-11-29: the appd test suite, run on a Sunday, booted daemons that each
// started the weekly ccusage correlation against the REAL ~/.claude (HOME was
// the owner's; only the ledger honoured HUGINN_APPD_CLAUDE_DIR). About eight ran
// at once, 1.3-4 GB each, orphaned when their test daemons exited. With gradle
// test daemons beside them the 48 GB container ran out, the kernel killed one
// process in huginn-tmux.service, and OOMPolicy=stop (the default for a
// transient service) then stopped the unit: all 21 Claude Code sessions at once.
//
// Two guards, both pure argument builders so they can be tested without a host:
//
//   * ccusageInvocation: ccusage reads the daemon's own Claude folder
//     (CLAUDE_CONFIG_DIR), and runs under `flock -n` on ONE host-wide lock. The
//     lock is an open file descriptor that every process in the ccusage tree
//     inherits (the node wrapper AND the native binary it spawns), so it is held
//     until the last of them exits, orphans included. A second run, from any
//     daemon on the host, exits CCUSAGE_BUSY_EXIT at once instead of starting.
//
//   * tmuxUnitProperties: the tmux unit keeps running when the kernel kills one
//     of its processes (OOMPolicy=continue), and carries a MemoryMax below the
//     host's RAM so the OOM kill lands on one session's process instead of on
//     huginn-appd, sshd or the box.

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

/** flock's exit status when another ccusage already holds the lock. */
const CCUSAGE_BUSY_EXIT = 75;

/**
 * The one lock every daemon on this host shares. /tmp itself, not os.tmpdir():
 * TMPDIR differs per process (Claude Code gives each session its own), and a
 * lock in a per-process folder is no lock between them.
 */
function ccusageLockFile(tmpdir = '/tmp') {
  return path.join(tmpdir, 'huginn-ccusage.lock');
}

/**
 * The command for one weekly ccusage run: `flock -n -E 75 <lock> nice -n 19
 * ionice -c 3 ccusage daily --json -s <since> -u <until>`, with the environment
 * pointing ccusage at claudeDir.
 */
function ccusageInvocation({ claudeDir, since, until, env = process.env, lockFile = ccusageLockFile() }) {
  if (!claudeDir) throw new Error('ccusageInvocation: claudeDir is required');
  return {
    cmd: 'flock',
    args: ['-n', '-E', String(CCUSAGE_BUSY_EXIT), lockFile,
      'nice', '-n', '19', 'ionice', '-c', '3',
      'ccusage', 'daily', '--json', '-s', since, '-u', until],
    env: { ...env, HOME: env.HOME || '/root', CLAUDE_CONFIG_DIR: claudeDir },
  };
}

/**
 * The tmux unit's memory cap, as a systemd value, or null for none.
 *
 * Unset: 90% of os.totalmem(), in whole MiB. An absolute number on purpose:
 * systemd reads a percentage against the HOST's physical memory, so inside an
 * LXC container "90%" can be more than the container has (2026-11-29: 90%
 * became 121 GB in a 48 GB container). os.totalmem() reads /proc/meminfo,
 * which lxcfs reports as the container's own.
 * "0", "off", "none" or "infinity": no cap. Anything else is passed to systemd
 * as written (43G, 80%, ...).
 */
function tmuxMemoryMax(setting, totalBytes = os.totalmem()) {
  const s = setting == null ? '' : String(setting).trim();
  if (/^(0|off|none|infinity)$/i.test(s)) return null;
  if (s) return s;
  const mib = Math.floor((totalBytes * 0.9) / 1048576);
  return mib > 0 ? `${mib}M` : null;
}

/** The --property=... arguments for the transient tmux unit. */
function tmuxUnitProperties({ memoryMax = process.env.HUGINN_TMUX_MEMORY_MAX, totalBytes } = {}) {
  const props = ['--property=OOMPolicy=continue'];
  const max = tmuxMemoryMax(memoryMax, totalBytes);
  if (max) props.push(`--property=MemoryMax=${max}`);
  return props;
}

/**
 * Whether the weekly ccusage correlation runs. ON by default only for the
 * installed daemon (its data folder is the built-in default); a daemon started
 * anywhere else (a test, a trial copy) is off unless HUGINN_USAGE_CCUSAGE=1.
 * "0" is off anywhere. Paths are compared resolved (symlinks, trailing slashes).
 */
function ccusageEnabled({ setting = process.env.HUGINN_USAGE_CCUSAGE, dataDir, defaultDataDir } = {}) {
  const s = setting == null ? '' : String(setting).trim();
  if (s === '0') return false;
  if (s === '1') return true;
  const real = (p) => {
    const abs = path.resolve(String(p));
    try { return fs.realpathSync(abs); } catch { return abs; }
  };
  return real(dataDir) === real(defaultDataDir);
}

module.exports = {
  ccusageEnabled,
  CCUSAGE_BUSY_EXIT, ccusageLockFile, ccusageInvocation, tmuxMemoryMax, tmuxUnitProperties,
};
