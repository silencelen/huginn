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

const MiB = 1048576;
const GiB = 1024 * MiB;

/** The one grammar a size may have when it is built into an argv: digits and one unit. */
const SIZE_RE = /^[1-9][0-9]{0,9}[KMGT]?$/;
const OFF_RE = /^(0|off|none|infinity)$/i;
const SIZE_UNIT = { '': 1, K: 1024, M: MiB, G: GiB, T: 1024 * GiB };

function sizeBytes(v) {
  const m = /^([0-9]+)([KMGT]?)$/.exec(String(v));
  return m ? Number(m[1]) * SIZE_UNIT[m[2]] : null;
}

function humanSize(bytes) {
  if (bytes >= GiB) return `${(bytes / GiB).toFixed(1)} GiB`;
  return `${Math.round(bytes / MiB)} MiB`;
}

/**
 * The command for one weekly ccusage run: `flock -n -E 75 <lock> nice -n 19
 * ionice -c 3 ccusage daily --json -s <since> -u <until>`, with the environment
 * pointing ccusage at claudeDir.
 *
 * scope = { memoryMax } (from ccusageMemoryCap) puts the whole thing in its own
 * transient systemd scope: `systemd-run --scope --quiet --collect -p
 * MemoryMax=<cap> -p MemorySwapMax=0 -p OOMPolicy=continue -- flock ...`. A giant
 * transcript made one run take 3-4 GB (2026-11-29); the scope makes the kernel kill
 * THAT run at the cap, not whatever else is on the box. OOMPolicy=continue: with the
 * default (stop) systemd would SIGTERM flock as soon as the kernel killed ccusage, and
 * the run would read as an ordinary failure; this way flock lives to exit 137 and the
 * correlation says the cap was the reason. A memoryMax that is not a plain size is
 * never put into an argv: the run goes without a scope and scopeRefused says why.
 */
function ccusageInvocation({ claudeDir, since, until, env = process.env, lockFile = ccusageLockFile(), scope }) {
  if (!claudeDir) throw new Error('ccusageInvocation: claudeDir is required');
  const inner = {
    cmd: 'flock',
    args: ['-n', '-E', String(CCUSAGE_BUSY_EXIT), lockFile,
      'nice', '-n', '19', 'ionice', '-c', '3',
      'ccusage', 'daily', '--json', '-s', since, '-u', until],
    env: { ...env, HOME: env.HOME || '/root', CLAUDE_CONFIG_DIR: claudeDir },
  };
  if (!scope || scope.memoryMax === undefined || scope.memoryMax === null) return inner;
  const cap = scope.memoryMax;
  if (typeof cap !== 'string' || !SIZE_RE.test(cap)) {
    return { ...inner, scopeRefused: 'ccusage memory cap is not a plain size' };
  }
  return {
    cmd: 'systemd-run',
    args: ['--scope', '--quiet', '--collect', '-p', `MemoryMax=${cap}`, '-p', 'MemorySwapMax=0', '-p', 'OOMPolicy=continue', '--',
      inner.cmd, ...inner.args],
    env: inner.env,
    memoryMax: cap,
  };
}

/**
 * The weekly ccusage memory cap from HUGINN_CCUSAGE_MEMORY_MAX:
 * `{ memoryMax: '6144M' }`, `{ none: true }` (off) or `{ refused: <why> }` for a
 * value that is not a size like 4G or 2048M (so nothing odd reaches systemd-run).
 * Unset: min(6 GiB, 20% of total RAM) in whole MiB; none when that is under 256 MiB.
 */
function ccusageMemoryCap(setting, totalBytes = os.totalmem()) {
  const s = setting == null ? '' : String(setting).trim();
  if (OFF_RE.test(s)) return { none: true };
  if (s) {
    if (SIZE_RE.test(s)) return { memoryMax: s };
    return { refused: 'HUGINN_CCUSAGE_MEMORY_MAX is not a size like 4G or 2048M (or off); the weekly ccusage runs without a memory cap' };
  }
  const total = Number.isFinite(totalBytes) ? totalBytes : 0;
  const mib = Math.floor(Math.min(6 * GiB, total * 0.2) / MiB);
  return mib >= 256 ? { memoryMax: `${mib}M` } : { none: true };
}

/**
 * What a failed ccusage run means. `err` is the child-process error (or null).
 * Under the scope, flock reports a child killed by a signal as 128+signal, and
 * the OOM killer sends SIGKILL, so 137 or a SIGKILL signal is a kill at the cap.
 * Timeouts send SIGTERM, so they stay 'other'.
 * Returns { kind: 'ok'|'busy'|'oom'|'killed'|'other', message }, message being the
 * one log line for busy/oom/killed and null otherwise.
 */
function classifyCcusageFailure(err, memoryMax) {
  if (!err) return { kind: 'ok', message: null };
  if (err.code === CCUSAGE_BUSY_EXIT) {
    return { kind: 'busy', message: 'usage: weekly ccusage correlation skipped: another ccusage run on this host holds the lock; the next tick tries again' };
  }
  if (err.code === 137 || err.signal === 'SIGKILL') {
    const bytes = memoryMax ? sizeBytes(memoryMax) : null;
    if (bytes) return { kind: 'oom', message: `usage: weekly ccusage correlation skipped: ccusage needed more than ${humanSize(bytes)}` };
    return { kind: 'killed', message: 'usage: weekly ccusage correlation skipped: ccusage was killed (SIGKILL)' };
  }
  return { kind: 'other', message: null };
}

/**
 * The tmux unit's memory cap, as a systemd value, or null for none.
 *
 * Unset: total memory minus a reserve for the daemon, sshd and the rest of the
 * box. The reserve is 15% of total clamped to [1 GiB, 8 GiB], the result in whole
 * MiB, and null (no cap) when under 512 MiB. A percentage was the wrong shape: it
 * left ~4.8 GB on a 48 GB box and too little or too much elsewhere. Worked:
 * 48 GiB -> 41779M (~40.8 GiB), 16 GiB -> 13926M, 8 GiB -> 6963M (~6.8 GiB),
 * 4 GiB -> 3072M (3 GiB), 1 GiB -> none.
 * An absolute number on purpose: systemd reads a percentage against the HOST's
 * physical memory, so inside an LXC container "90%" can be more than the
 * container has (2026-11-29: 90% became 121 GB in a 48 GB container).
 * os.totalmem() reads /proc/meminfo, which lxcfs reports as the container's own.
 * "0", "off", "none" or "infinity": no cap. Anything else is passed to systemd
 * as written (43G, 80%, ...).
 */
function tmuxMemoryMax(setting, totalBytes = os.totalmem()) {
  const s = setting == null ? '' : String(setting).trim();
  if (OFF_RE.test(s)) return null;
  if (s) return s;
  const total = Number.isFinite(totalBytes) ? totalBytes : 0;
  const reserve = Math.min(8 * GiB, Math.max(1 * GiB, total * 0.15));
  const mib = Math.floor((total - reserve) / MiB);
  return mib >= 512 ? `${mib}M` : null;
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
  CCUSAGE_BUSY_EXIT, ccusageLockFile, ccusageInvocation, ccusageMemoryCap, classifyCcusageFailure, tmuxMemoryMax, tmuxUnitProperties,
};
