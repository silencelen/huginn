#!/usr/bin/env bash
# Huginn Server setup: turn a fresh Debian or Ubuntu machine into a Huginn server.
#
#   sudo bash server/setup.sh          (or: curl -fsSL .../server/get.sh | sudo bash)
#
# Installs Node.js, Claude Code, tmux and the host tools, the tuned tmux config,
# the terminal-title hooks, and huginn-appd (the daemon the clients pair with),
# then prints what to do next. Safe to re-run: it is also how a server is updated.
#
#   HUGINN_WORKDIR=/path   where sessions and chats start (default: root's home)
#   HUGINN_NO_DAEMON=1     terminal-only server: skip huginn-appd
#   HUGINN_FORCE=1         overwrite host tools that were edited in place
#   HUGINN_KEEP_CLAUDE_FEEDBACK=1
#                          leave Claude Code's feedback prompts on (they are
#                          turned off in settings.json otherwise; see
#                          server/claude-settings.jq)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

if [ "$(id -u)" -ne 0 ]; then
  echo "[huginn] run as root (or with sudo):  sudo bash server/setup.sh" >&2
  exit 1
fi

echo "[huginn] installing base packages..."
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
# python3: the host tools that render reports (headroom, rounds, archive,
# devices) are python. openssl: the daemon's token and TLS certificate.
# iproute2/procps: ss and pgrep, used by the install checks.
apt-get install -y -q curl git tmux ca-certificates jq locales python3 openssl iproute2 procps

# locale (silence the perl warnings)
if ! locale -a 2>/dev/null | grep -qi 'en_US.utf8'; then
  sed -i 's/^# *en_US.UTF-8 UTF-8/en_US.UTF-8 UTF-8/' /etc/locale.gen 2>/dev/null || true
  locale-gen en_US.UTF-8 >/dev/null 2>&1 || true
fi

# Node.js 22 (NodeSource) when there is none, or an older one than the daemon
# is tested on.
NODE_MAJOR="$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)"
if [ "$NODE_MAJOR" -lt 22 ]; then
  echo "[huginn] installing Node.js 22..."
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash - >/dev/null
  apt-get install -y -q nodejs
fi

# Claude Code
if ! command -v claude >/dev/null 2>&1; then
  echo "[huginn] installing Claude Code..."
  npm install -g @anthropic-ai/claude-code
fi
# ccusage: the token and cost report behind `huginn usage` and the apps' usage view.
if ! command -v ccusage >/dev/null 2>&1; then
  echo "[huginn] installing ccusage..."
  npm install -g ccusage >/dev/null 2>&1 || echo "[huginn] ccusage did not install - 'huginn usage' will be unavailable" >&2
fi

# server scripts — never a SILENT downgrade. server/bin has drifted behind
# /usr/local/bin before: for five weeks the repo's cc was the older file, so this
# step (the one provision/generic-host.md tells a new host to run) would have
# reverted three fixes that were live and working: exact tmux targeting, lowercased
# session names, and claude-as-the-window's-first-program. A setup script that
# quietly makes a working host worse is worse than one that stops and asks.
# Content is compared first, so a re-run after a normal install is a no-op, not a
# warning: `install` stamps the destination mtime, which would otherwise make
# every installed file look "newer" forever.
SKIPPED=
install_script() {   # $1 = src  $2 = dst  [$3 = mode, default 0755]
  local src="$1" dst="$2"
  if [ -e "$dst" ] && ! cmp -s "$src" "$dst"; then
    if [ "$dst" -nt "$src" ] && [ -z "${HUGINN_FORCE:-}" ]; then
      echo "[huginn] SKIP $dst - the installed copy differs and is NEWER than $src" >&2
      SKIPPED="$SKIPPED $dst"
      return 0
    fi
    echo "[huginn] replacing $dst (differs from $src)"
  fi
  install -m "${3:-0755}" "$src" "$dst"
}
install_script "$HERE/bin/cc"                  /usr/local/bin/cc
install_script "$HERE/bin/huginn-status"       /usr/local/bin/huginn-status
install_script "$HERE/bin/huginn-rounds"       /usr/local/bin/huginn-rounds
install_script "$HERE/bin/huginn-devices"      /usr/local/bin/huginn-devices
# `huginn headroom` in both clients is only an ssh to THIS file, so a host that
# skips it answers the verb with "command not found" from a shell the operator
# never asked for. It is installed as a COPY like its siblings (huginn-sync does
# not carry /usr/local/bin), which is the known drift [8/8] in test-client.sh
# exists to catch.
install_script "$HERE/bin/huginn-headroom"     /usr/local/bin/huginn-headroom
install_script "$HERE/bin/huginn-archive"      /usr/local/bin/huginn-archive
# What `huginn ls|show|send|answer|wait` run here.
install_script "$HERE/bin/huginn-sessions"     /usr/local/bin/huginn-sessions
# `huginn projects` in both clients is only an ssh to THIS file, the same as
# headroom above, so a host that skips it answers the verb with "command not
# found" from a shell the operator never asked for. It is node rather than the
# bash+python of its siblings because it POSTs JSON built out of argv.
install_script "$HERE/bin/huginn-projects"     /usr/local/bin/huginn-projects
install_script "$HERE/bin/huginn-claude-title" /usr/local/bin/huginn-claude-title
# Claude Code's status line (settings.json `statusLine`, merged below): records
# each session's status JSON for huginn-appd and prints the status line that was
# configured before it, or a plain `<model> · ctx N%`.
install_script "$HERE/bin/huginn-statusline"   /usr/local/bin/huginn-statusline
install_script "$HERE/bin/huginn-llm"          /usr/local/bin/huginn-llm
install_script "$HERE/bin/huginn-ask"          /usr/local/bin/huginn-ask
# Server storage: the scanner and its safe rules (node, over huginn-appd's
# lib/cleanup.js). Its daily timer is installed with the daemon below.
install_script "$HERE/bin/huginn-cleanup"      /usr/local/bin/huginn-cleanup
# The state table every renderer above reads its marks, words and colour slots
# from: server/lib/state-table.json and the readers generated from it (bash,
# python, node). Beside the renderers in the tree; here on a host, where they
# look for it second. Data, not programs: 0644.
install -d /usr/local/lib/huginn
for f in state-table.json state-table.sh state-table.py state-table.js; do
  install_script "$HERE/lib/$f" "/usr/local/lib/huginn/$f" 0644
done
# The Claude Code skill for sessions ON this server (skills/huginn-server):
# what Huginn is here, where its state and logs live, which host tools read
# it, and what is safe to do without the person. Data, not programs: 0644.
# Linked into the sessions account's ~/.claude/skills below, with everything
# else this script writes in that home.
install -d /usr/local/share/huginn/skills/huginn-server
for f in "$HERE"/../skills/huginn-server/*.md; do
  install_script "$f" "/usr/local/share/huginn/skills/huginn-server/$(basename "$f")" 0644
done

# BEGIN huginn-home-writes - everything this script writes in HUGINN_HOME, and
# the only part of it scripts/test-home-writes.sh runs, against a scratch home.
# It reads HERE and HUGINN_HOME, and writes nowhere but HUGINN_HOME.
#
# ⚠ ROOT WRITES INTO SOMEBODY ELSE'S HOME HERE. HUGINN_HOME is root's own home by
# default, but it may be a non-root account's, and that account controls every
# name under it. A symlink at .tmux.conf.pre-huginn or at
# .claude/settings.json.huginn-new turned the plain `cp` and `>` this step used
# into a root write wherever the link pointed, and a settings.json linked to a
# root-only JSON file came back out as a world-readable copy inside the home.
# So now:
#   - every read and write of a path in the home runs AS THE HOME'S OWNER
#     (runuser, else setpriv), and the kernel holds it to that account's rights;
#     it runs with none of root's terminal or environment (as_home_owner says
#     why), since that account can take over any process of its own;
#   - a path that is a symlink, a FIFO or a device, or that anybody else owns,
#     is refused rather than followed, with what to do about it, and the rest
#     of setup carries on;
#   - the merged settings land through a mktemp file beside the target and a
#     rename, so there is no name chosen in advance to plant anything at.
# For root's own home, the normal case, the owner is root and what is written is
# what it always was.
TARGET_HOME="${HUGINN_HOME:-/root}"
[ -d "$TARGET_HOME" ] || { echo "[huginn] HUGINN_HOME=$TARGET_HOME is not a directory" >&2; exit 1; }
HOME_UID="$(stat -L -c %u -- "$TARGET_HOME")"
HOME_USER="$(getent passwd "$HOME_UID" | cut -d: -f1)" || HOME_USER=
HOME_AS=""
HOME_AS_WHY=""
if [ "$HOME_UID" = "$(id -u)" ]; then HOME_AS=self
elif [ -z "$HOME_USER" ]; then HOME_AS_WHY="the home belongs to uid $HOME_UID, which has no account here to write as"
elif ! setsid --fork --wait true </dev/null >/dev/null 2>&1; then
  HOME_AS_WHY="the home belongs to $HOME_USER, and there is no setsid here (util-linux, with --fork --wait) to write as $HOME_USER away from this terminal"
elif command -v runuser >/dev/null 2>&1; then HOME_AS=runuser
elif command -v setpriv >/dev/null 2>&1; then HOME_AS=setpriv
else HOME_AS_WHY="the home belongs to $HOME_USER, and there is neither runuser nor setpriv here to write as $HOME_USER"
fi
HOME_REFUSED=

as_home_owner() {   # "$@", as the account that owns TARGET_HOME
  case "$HOME_AS" in
    self)    "$@"; return ;;
    runuser) set -- runuser -u "$HOME_USER" -- "$@" ;;
    setpriv) set -- setpriv --reuid="$HOME_UID" --regid="$(id -g "$HOME_USER")" --init-groups -- "$@" ;;
    *)       return 1 ;;
  esac
  # ⚠ WHAT RUNS AS THE ACCOUNT IS THE ACCOUNT'S, SO IT GETS NOTHING OF ROOT'S.
  # That account can trace its own processes, so a command run as it holds
  # nothing the account does not: root's terminal would take keystrokes pushed
  # into it (TIOCSTI) and hand over what the operator types next, and root's
  # environment is readable in /proc. So the command runs in a session of its
  # own with no controlling terminal (setsid; --fork leaves root's half in the
  # foreground, where Ctrl-C still stops setup), with PATH and HOME for an
  # environment, a terminal on stdin swapped for /dev/null (a caller that feeds
  # it input redirects a file or a pipe), and its stdout and stderr reaching
  # root's only through the two cats below, whose pipes are all it holds.
  ( set -o pipefail
    [ ! -t 0 ] || exec </dev/null
    { env -i PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME="$TARGET_HOME" \
        setsid --fork --wait "$@" 2>&1 >&3 3>&- | cat >&2 3>&-; } 3>&1 | cat )
}

home_path_ok() {    # 0 when $1, a path in TARGET_HOME, may be written; else why not
  local why
  if [ -z "$HOME_AS" ]; then
    why="$HOME_AS_WHY"
  elif [ -L "$1" ]; then
    why="it is a symlink, and nothing in HUGINN_HOME is written through one"
  elif [ -e "$1" ] && [ ! -f "$1" ] && [ ! -d "$1" ]; then
    why="it is neither a file nor a directory (a FIFO, a socket or a device), and nothing in HUGINN_HOME is read or written through one"
  elif [ -e "$1" ] && [ "$(stat -c %u -- "$1")" != "$HOME_UID" ]; then
    why="it belongs to uid $(stat -c %u -- "$1"), not to ${HOME_USER:-uid $HOME_UID}, the home's owner - chown it, then re-run"
  else
    return 0
  fi
  echo "[huginn] NOT writing $1: $why" >&2
  HOME_REFUSED="$HOME_REFUSED $1"
  return 1
}

home_replace() {    # stdin -> $1, as the owner: a mktemp file beside it, its mode, a rename
  as_home_owner sh -c '
    t="$(mktemp "$1.huginn-new.XXXXXX")" || exit 1
    if cat > "$t" && chmod "$(stat -c %a -- "$1")" "$t" && mv -f -- "$t" "$1"; then exit 0; fi
    rm -f -- "$t"; exit 1' sh "$1"
}

# tmux config — installed for root by default; for a non-root login user, copy
# server/tmux.conf to that user's ~/.tmux.conf instead. (Ships allow-passthrough on,
# which the tab-title hook needs to push state out through tmux.)
# Someone who has carried the same tmux bindings for years should not lose them to
# a documented setup step, so an existing config that differs is kept alongside -
# and is not replaced at all when that copy cannot be made safely.
# Same idempotency rule as the hook merge below: identical content backs up nothing.
# The source is read by root and handed over on stdin: the checkout may sit where
# the home's owner cannot read it.
#
# ⚠ A BACKUP IS NEVER WRITTEN OVER. Re-running this script is how a server is
# updated, and every update after a release that changed server/tmux.conf (or
# after the `set -g mouse on` edit that file invites) finds ~/.tmux.conf
# different again. A plain copy to .pre-huginn then put Huginn's own older
# config over the backup, and the bindings it was made to keep were in neither
# file. So .pre-huginn is written once and keeps what was there before Huginn;
# a later copy goes to the first free .pre-huginn.N, and a config that is
# already one of those backups is not saved twice. A name in that series that
# is a link, a FIFO or a device, or not the home owner's, ends the search and
# is refused below, exactly as .pre-huginn itself always was: none is opened.
TMUXRC="$TARGET_HOME/.tmux.conf"
if home_path_ok "$TMUXRC"; then
  TMUXRC_WRITE=1
  if [ -e "$TMUXRC" ] && ! as_home_owner cmp -s - "$TMUXRC" < "$HERE/tmux.conf"; then
    TMUXRC_BAK="$TMUXRC.pre-huginn"; TMUXRC_N=0
    while [ -e "$TMUXRC_BAK" ] && [ ! -L "$TMUXRC_BAK" ] \
          && { [ -f "$TMUXRC_BAK" ] || [ -d "$TMUXRC_BAK" ]; } \
          && [ "$(stat -c %u -- "$TMUXRC_BAK")" = "$HOME_UID" ] \
          && ! as_home_owner cmp -s -- "$TMUXRC" "$TMUXRC_BAK"; do
      TMUXRC_N=$((TMUXRC_N + 1)); TMUXRC_BAK="$TMUXRC.pre-huginn.$TMUXRC_N"
    done
    if ! home_path_ok "$TMUXRC_BAK"; then
      TMUXRC_WRITE=
    elif [ -e "$TMUXRC_BAK" ]; then
      echo "[huginn] your existing $TMUXRC is already saved as $TMUXRC_BAK"
    else
      as_home_owner cp -p "$TMUXRC" "$TMUXRC_BAK"
      echo "[huginn] your existing $TMUXRC was saved as $TMUXRC_BAK"
    fi
  fi
  [ -z "$TMUXRC_WRITE" ] || as_home_owner sh -c 'cat > "$1"' sh "$TMUXRC" < "$HERE/tmux.conf"
fi

# Terminal-title hooks — merge server/claude-hooks.json into the target user's
# ~/.claude/settings.json so the tab title reflects Claude's state (running / needs
# you / waiting). Idempotent: strips any prior huginn-claude-title hooks first, and
# preserves every other hook already configured. Skipped if jq is unavailable.
# The file is read as its owner, merged here, and written back as its owner; one
# that jq cannot parse is left exactly as it was.
if command -v jq >/dev/null 2>&1; then
  echo "[huginn] wiring terminal-title hooks into $TARGET_HOME/.claude/settings.json ..."
  SETTINGS="$TARGET_HOME/.claude/settings.json"
  if home_path_ok "$TARGET_HOME/.claude"; then
    as_home_owner mkdir -p "$TARGET_HOME/.claude"
    if home_path_ok "$SETTINGS"; then
      as_home_owner sh -c '[ -s "$1" ] || echo "{}" > "$1"' sh "$SETTINGS"
      if MERGED="$(as_home_owner cat -- "$SETTINGS" | jq --slurpfile add <(
          jq 'del(._comment) | with_entries(.value |= map(.hooks |= map(.command |= ("/usr/local/bin/" + .))))' \
             "$HERE/claude-hooks.json") '
        .hooks = ( (.hooks // {})
          | with_entries( .value |= ( map( .hooks |= map(select((.command // "") | test("huginn-claude-title") | not)) )
                                      | map(select((.hooks | length) > 0)) ) )
          | with_entries(select((.value | length) > 0)) )
        | reduce ($add[0] | to_entries[]) as $e (.;
            .hooks[$e.key] = ((.hooks[$e.key] // []) + $e.value) )
      ')"; then
        printf '%s\n' "$MERGED" | home_replace "$SETTINGS"
      else
        echo "[huginn] $SETTINGS did not merge (is it JSON?) - left as it was; merge server/claude-hooks.json by hand." >&2
      fi
      # The status line and the few Claude Code settings Huginn relies on
      # (server/claude-settings.jq says which, and why). A status line that was
      # configured before Huginn's is kept, chained after `--`, and a re-run
      # finds Huginn's own command and leaves it alone; every default is written
      # only where the key is absent. HUGINN_KEEP_CLAUDE_FEEDBACK=1 skips the
      # three feedback keys. Same rule as the hooks: a file jq cannot read is
      # left exactly as it was.
      if MERGED="$(as_home_owner cat -- "$SETTINGS" | jq -f "$HERE/claude-settings.jq" \
            --arg mode install --arg bin /usr/local/bin/huginn-statusline \
            --arg keep_feedback "${HUGINN_KEEP_CLAUDE_FEEDBACK:-}")"; then
        printf '%s\n' "$MERGED" | home_replace "$SETTINGS"
      else
        echo "[huginn] $SETTINGS did not take the status line (is it JSON?) - left as it was; see docs/reference/server-config.md for the keys." >&2
      fi
    fi
  fi
else
  echo "[huginn] jq not found - skipping terminal-title hooks and the status line (install jq + re-run, or merge server/claude-hooks.json by hand)." >&2
fi

# The huginn-server skill, for Claude Code sessions in this home: a link into
# /usr/local/share/huginn/skills, made as the home's owner, so every session
# here loads it. Already linked there: nothing to do. Anything else at that
# name is the account's own (its own skill of that name, a link elsewhere) and
# is left alone, with why. The link is made and removed, never written through.
SKILL_DIR=/usr/local/share/huginn/skills/huginn-server
SKILL_LINK="$TARGET_HOME/.claude/skills/huginn-server"
if home_path_ok "$TARGET_HOME/.claude" && home_path_ok "$TARGET_HOME/.claude/skills"; then
  if [ -L "$SKILL_LINK" ] && [ "$(readlink -- "$SKILL_LINK")" = "$SKILL_DIR" ]; then
    :   # ours already
  elif [ -e "$SKILL_LINK" ] || [ -L "$SKILL_LINK" ]; then
    echo "[huginn] NOT writing $SKILL_LINK: something that is not huginn's link is there - move it aside to get the huginn-server skill" >&2
    HOME_REFUSED="$HOME_REFUSED $SKILL_LINK"
  elif as_home_owner mkdir -p -- "$TARGET_HOME/.claude/skills" && as_home_owner ln -s -- "$SKILL_DIR" "$SKILL_LINK"; then
    echo "[huginn] linked the huginn-server skill into $TARGET_HOME/.claude/skills (Claude Code sessions here load it)"
  else
    echo "[huginn] NOT written: $SKILL_LINK (could not make the link as the home's owner)" >&2
    HOME_REFUSED="$HOME_REFUSED $SKILL_LINK"
  fi
fi
# END huginn-home-writes

# huginn-appd: the daemon huginn core, the console and the desktop and Android
# apps pair with. Skipped for a terminal-only server.
if [ "${HUGINN_NO_DAEMON:-}" != 1 ]; then
  echo "[huginn] installing huginn-appd..."
  HUGINN_WORKDIR="${HUGINN_WORKDIR:-}" bash "$HERE/appd/install.sh"
  # The storage cleanup's daily run (04:30, idle CPU and I/O). It needs the
  # daemon's library, so it comes with the daemon and not without it.
  # HUGINN_CLEANUP=off in huginn-appd's environment keeps it to reports only.
  install -m 0644 "$HERE/systemd/huginn-cleanup.service" /etc/systemd/system/huginn-cleanup.service
  install -m 0644 "$HERE/systemd/huginn-cleanup.timer" /etc/systemd/system/huginn-cleanup.timer
  systemctl daemon-reload
  systemctl enable --now --quiet huginn-cleanup.timer \
    || echo "[huginn] could not enable huginn-cleanup.timer - the daily storage cleanup will not run" >&2
fi

# A /tmp on disk is not emptied at boot: with many entries in it that held the
# start of everything else up for over twenty minutes. By age instead; never over
# a file of the person's own (server/lib/tmp-at-boot.sh).
bash "$HERE/lib/tmp-at-boot.sh" install

echo
echo "[huginn] done."
echo "   node   = $(node -v)"
echo "   claude = $(claude --version 2>/dev/null | head -1)"
if [ -n "$SKIPPED" ]; then
  echo
  echo "[huginn] NOT installed, the copy on this machine was edited and is newer:$SKIPPED" >&2
  echo "[huginn] compare each with $HERE/bin/, or re-run with HUGINN_FORCE=1 to overwrite them." >&2
fi
if [ -n "$HOME_REFUSED" ]; then
  echo
  echo "[huginn] NOT written, as it was not safe to write as root in $TARGET_HOME:$HOME_REFUSED" >&2
  echo "[huginn] fix each as said above and re-run; server/tmux.conf and server/claude-hooks.json are what they would have held." >&2
fi

ADDRS="$(hostname -I 2>/dev/null | tr ' ' '\n' | grep -v -e '^$' -e '^127\.' -e '^fe80' | head -3 | paste -sd' ')"
echo
echo "Next steps:"
echo "  1. Sign Claude Code in, once:   claude"
echo "     (a Claude Pro or Max subscription, or set ANTHROPIC_API_KEY)"
echo "  2. On each computer you will use, install the Huginn client:"
echo "       Linux, Termux:  curl -fsSL https://raw.githubusercontent.com/silencelen/huginn/main/client/get.sh | sh"
echo "       Windows:        irm https://raw.githubusercontent.com/silencelen/huginn/main/client/get.ps1 | iex"
echo "     When it asks for the server, give this machine's address: ${ADDRS:-<the IP address or name of this machine>}"
if [ "${HUGINN_NO_DAEMON:-}" != 1 ]; then
  echo "  3. Pairing asks for the access token. Print it here with:   cat /etc/huginn-appd/token"
  echo "     It grants full control of this machine: paste it only into your own devices."
  echo
  echo "Clients reach this server on port 22 (SSH) and 8787 (huginn-appd, HTTPS)."
  echo "Keep both on your own network or VPN; do not expose them to the internet."
else
  echo
  echo "Terminal-only server (HUGINN_NO_DAEMON=1): clients reach it over SSH, port 22."
fi
