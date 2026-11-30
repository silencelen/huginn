'use strict';

// A tmux and a systemctl that lie the way a loaded host's did (2026-11-06), for
// the daemon a suite starts. Put `env.PATH` and the rest of `env` into the
// daemon's environment; with no control file set, the tmux here IS the real
// tmux and nothing is different.
//
// The control files, one per lie, each changing ONE subcommand:
//
//   noserver        every subcommand named on one of its lines (`ls`,
//                   `display-message`, `kill-session`, …) fails with tmux's own
//                   words for "there is no socket": error connecting to <socket>
//                   (No such file or directory). The server and its sessions
//                   stay up.
//   list-noserver   the same for `list-sessions` alone.
//   list-hide       `list-sessions` leaves out every row that contains one of the
//                   file's lines, and succeeds: a listing that is wrong.
//   has-refuse      `has-session` whose arguments contain one of the file's lines
//                   fails the way an unreachable server does (Connection refused).
//   list-hang       `list-sessions` hangs past the daemon's 10 s timeout (and
//                   touches `list-hung` in the control dir when it starts to).
//   start-time      every `#{start_time}` in a format reads as the number in the
//                   file: two servers started at different times look as if they
//                   started in the same second, and only their pids differ.
//   unit            what the systemctl stand-in (HUGINN_APPD_SYSTEMCTL) answers
//                   for the tmux unit's MainPID: a pid, `0`, or `fail` (and by
//                   default) a systemd that will not answer.
//
// A call can be a command SEQUENCE (`display-message … ; has-session …`, one
// look at one server): every subcommand in it counts, so `noserver` and
// `has-refuse` reach a `has-session` that is not the first command.
//
// ⚠ The only pid a suite may ever put in `unit` is its OWN private tmux
// server's: a "socket lost" verdict makes the daemon send that pid SIGUSR1.
//
// `claude` is shadowed too, with a stand-in that runs nothing, for any session
// the daemon starts (a reboot restore).

const fs = require('node:fs');
const path = require('node:path');
const { execFileSync } = require('node:child_process');

const REAL_TMUX = execFileSync('/bin/sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();

/** Where tmux keeps this user's sockets for `-L <name>`. */
function socketPathFor(sock) {
  return path.join(process.env.TMUX_TMPDIR || '/tmp', `tmux-${process.getuid()}`, sock);
}

/** Write the stand-ins into [dir]; returns `{ set, clear, env }`. */
function lyingTmux(dir, { sock }) {
  const ctl = path.join(dir, 'ctl');
  fs.mkdirSync(ctl, { recursive: true });
  const sockPath = socketPathFor(sock);
  fs.writeFileSync(path.join(dir, 'tmux'), [
    '#!/bin/sh',
    `real='${REAL_TMUX}'`,
    // start-time: the arguments rebuilt with the pinned number in every format.
    'if [ -s "$HG_SHIM/start-time" ]; then',
    '  pin=$(cat "$HG_SHIM/start-time")',
    '  for a in "$@"; do',
    '    shift',
    '    case "$a" in',
    "      *'#{start_time}'*) a=$(printf '%s' \"$a\" | sed \"s/#{start_time}/$pin/g\") ;;",
    '    esac',
    '    set -- "$@" "$a"',
    '  done',
    'fi',
    // The subcommand is the first argument that is not an option: the daemon
    // runs `tmux -u -L <socket> <subcommand> …`. `subs` is every subcommand of
    // the call: that one, and the first argument after each `;`.
    'sub=',
    'subs=" "',
    'skip=',
    'want=1',
    'for a in "$@"; do',
    '  if [ -n "$skip" ]; then skip=; continue; fi',
    '  if [ "$a" = ";" ]; then want=1; continue; fi',
    '  [ -n "$want" ] || continue',
    '  case "$a" in',
    '    -L|-S|-f) skip=1 ;;',
    '    -*) ;;',
    '    *) [ -n "$sub" ] || sub=$a; subs="$subs$a "; want= ;;',
    '  esac',
    'done',
    'if [ -s "$HG_SHIM/noserver" ]; then',
    '  for s in $subs; do',
    '    if grep -qx -- "$s" "$HG_SHIM/noserver"; then',
    `      echo 'error connecting to ${sockPath} (No such file or directory)' >&2`,
    '      exit 1',
    '    fi',
    '  done',
    'fi',
    'if [ "$sub" = list-sessions ] && [ -f "$HG_SHIM/list-noserver" ]; then',
    `  echo 'error connecting to ${sockPath} (No such file or directory)' >&2`,
    '  exit 1',
    'fi',
    'if [ "$sub" = list-sessions ] && [ -f "$HG_SHIM/list-hang" ]; then',
    '  : > "$HG_SHIM/list-hung"',
    '  exec sleep 30',
    'fi',
    'case "$subs" in',
    '  *" has-session "*)',
    '    if [ -s "$HG_SHIM/has-refuse" ] && printf \'%s\\n\' "$*" | grep -q -F -f "$HG_SHIM/has-refuse"; then',
    `      echo 'error connecting to ${sockPath} (Connection refused)' >&2`,
    '      exit 1',
    '    fi ;;',
    'esac',
    'if [ "$sub" = list-sessions ] && [ -s "$HG_SHIM/list-hide" ]; then',
    '  out=$("$real" "$@"); st=$?',
    '  printf \'%s\\n\' "$out" | grep -v -F -f "$HG_SHIM/list-hide"',
    '  exit $st',
    'fi',
    'exec "$real" "$@"',
    '',
  ].join('\n'), { mode: 0o755 });
  fs.writeFileSync(path.join(dir, 'systemctl'), [
    '#!/bin/sh',
    'mode=$(cat "$HG_SHIM/unit" 2>/dev/null)',
    'case "$mode" in',
    "  ''|fail) echo 'Failed to connect to bus: Connection timed out' >&2; exit 1 ;;",
    '  *) echo "$mode" ;;',
    'esac',
    '',
  ].join('\n'), { mode: 0o755 });
  fs.writeFileSync(path.join(dir, 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });

  return {
    /** Turn a lie on; written whole (tmp + rename) so the shim never reads half a file. */
    set(name, lines = ['on']) {
      const f = path.join(ctl, name);
      fs.writeFileSync(`${f}.tmp`, `${lines.join('\n')}\n`);
      fs.renameSync(`${f}.tmp`, f);
    },
    clear(name) { fs.rmSync(path.join(ctl, name), { force: true }); },
    env: {
      PATH: `${dir}:${process.env.PATH}`,
      HG_SHIM: ctl,
      HUGINN_APPD_SYSTEMCTL: path.join(dir, 'systemctl'),
    },
  };
}

/**
 * A systemctl and a systemd-run that keep a small systemd of their own, for a
 * suite that drives the daemon's systemd path on a private socket
 * (HUGINN_APPD_SYSTEMD_RUN, 2026-11-29). Spread `env` AFTER lyingTmux's: its
 * HUGINN_APPD_SYSTEMCTL wins.
 *
 * Each unit is one file, `units/<name>.service`, holding `LoadState ActiveState
 * MainPID`; a unit with no file is one systemd has never heard of
 * (`not-found inactive 0`). The systemctl stand-in answers `show <units…> -p …`
 * from those files, as systemd prints it (a block per unit, blank lines
 * between, MainPID first), or `--value` with the MainPID alone. The
 * systemd-run stand-in refuses a name whose file is anything but `not-found`
 * in systemd's own words, fails with `run-fail`'s text while that is set, and
 * otherwise runs the command it was given — the daemon's `tmux -L <sock>
 * start-server ; …` — and marks the unit `loaded active <that server's pid>`.
 * Both log every call, one line of arguments per call.
 *
 * ⚠ A command without `-L` is refused: the only server it may ever start is
 * the suite's own private one. And as with `unit` above, the only pid a suite
 * may write into a unit file is its OWN private tmux server's.
 */
function unitStubs(dir) {
  const ctl = path.join(dir, 'units-ctl');
  const units = path.join(ctl, 'units');
  fs.mkdirSync(units, { recursive: true });
  const systemctl = path.join(dir, 'systemctl-units');
  const systemdRun = path.join(dir, 'systemd-run-units');
  fs.writeFileSync(systemctl, [
    '#!/bin/sh',
    'ctl="$HG_UNITS"',
    'printf \'%s\\n\' "$*" >> "$ctl/systemctl.calls"',
    'if [ -f "$ctl/systemctl-fail" ]; then echo \'Failed to connect to bus: Connection timed out\' >&2; exit 1; fi',
    'if [ "$1" != show ]; then echo \'systemctl stand-in: only show\' >&2; exit 1; fi',
    'value=; list=',
    'for a in "$@"; do',
    '  case "$a" in',
    '    --value) value=1 ;;',
    '    *.service) list="$list $a" ;;',
    '  esac',
    'done',
    'sep=',
    'for u in $list; do',
    '  st="not-found inactive 0"',
    '  if [ -f "$ctl/units/$u" ]; then st=$(cat "$ctl/units/$u"); fi',
    '  set -- $st',
    '  if [ -n "$value" ]; then echo "$3"; continue; fi',
    '  if [ -n "$sep" ]; then echo; fi',
    '  sep=1',
    '  printf \'MainPID=%s\\nId=%s\\nLoadState=%s\\nActiveState=%s\\n\' "$3" "$u" "$1" "$2"',
    'done',
    '',
  ].join('\n'), { mode: 0o755 });
  fs.writeFileSync(systemdRun, [
    '#!/bin/sh',
    'ctl="$HG_UNITS"',
    'printf \'%s\\n\' "$*" >> "$ctl/systemd-run.calls"',
    'unit=',
    'for a in "$@"; do',
    '  case "$a" in --unit=*) unit="${a#--unit=}.service" ;; esac',
    'done',
    'if [ -f "$ctl/run-fail" ]; then cat "$ctl/run-fail" >&2; exit 1; fi',
    'if [ -f "$ctl/units/$unit" ]; then',
    '  case "$(cat "$ctl/units/$unit")" in',
    '    not-found*) ;;',
    '    *) echo "Failed to start transient service unit: Unit $unit was already loaded or has a fragment file." >&2; exit 1 ;;',
    '  esac',
    'fi',
    'while [ $# -gt 0 ]; do',
    '  case "$1" in --*) shift ;; *) break ;; esac',
    'done',
    'sock=; prev=',
    'for a in "$@"; do',
    '  if [ "$prev" = -L ]; then sock=$a; fi',
    '  prev=$a',
    'done',
    'if [ -z "$sock" ]; then echo \'systemd-run stand-in: refusing a tmux without -L\' >&2; exit 1; fi',
    '"$@" || exit 1',
    'pid=$(tmux -L "$sock" display-message -p \'#{pid}\' 2>/dev/null)',
    'echo "loaded active ${pid:-0}" > "$ctl/units/$unit"',
    '',
  ].join('\n'), { mode: 0o755 });

  const put = (f, text) => { fs.writeFileSync(`${f}.tmp`, text); fs.renameSync(`${f}.tmp`, f); };
  const lines = (f) => { try { return fs.readFileSync(f, 'utf8').split('\n').filter(Boolean); } catch { return []; } };
  return {
    /** Set one unit's state: unit('huginn-tmux.service', 'loaded', 'failed', 0). */
    unit(name, load, active, pid) { put(path.join(units, name), `${load} ${active} ${pid}\n`); },
    /** What the stand-ins hold for a unit now (`LoadState ActiveState MainPID`), or null. */
    state(name) { try { return fs.readFileSync(path.join(units, name), 'utf8').trim(); } catch { return null; } },
    /** Every unit back to never-heard-of, both stand-ins working. */
    reset() {
      for (const f of fs.readdirSync(units)) fs.rmSync(path.join(units, f), { force: true });
      for (const f of ['run-fail', 'systemctl-fail']) fs.rmSync(path.join(ctl, f), { force: true });
    },
    /** systemd-run fails with this text on stderr until runWorks(). */
    failRun(text) { put(path.join(ctl, 'run-fail'), text); },
    runWorks() { fs.rmSync(path.join(ctl, 'run-fail'), { force: true }); },
    systemctlCalls() { return lines(path.join(ctl, 'systemctl.calls')); },
    runCalls() { return lines(path.join(ctl, 'systemd-run.calls')); },
    clearCalls() {
      for (const f of ['systemctl.calls', 'systemd-run.calls']) fs.rmSync(path.join(ctl, f), { force: true });
    },
    env: { HG_UNITS: ctl, HUGINN_APPD_SYSTEMCTL: systemctl, HUGINN_APPD_SYSTEMD_RUN: systemdRun },
  };
}

module.exports = { lyingTmux, unitStubs, socketPathFor, REAL_TMUX };
