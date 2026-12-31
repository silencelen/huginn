#!/usr/bin/env bash
# own-tmp.sh <command> [arguments] - runs the command with a TMPDIR of its own,
# and takes that folder away when it ends.
#
#   bash server/appd/test/own-tmp.sh node --test server/appd/test/*.test.js
#
# The suite makes thousands of temp folders, and a run that is killed leaves them.
# In a /tmp on disk they add up, and a system that empties /tmp at boot then waits
# for all of them to go before anything else starts (#89).
#
# The folder is <TMPDIR, or /var/tmp>/huginn-test.XXXXXX, with a file in it that says
# it was made here (MARK). Folders of that name with that file in them, this account's
# own and older than a day, are what a killed run left: they go at the next start.
# Exits with the command's own code, or 1 where a test asked for Claude Code (below).
#
# No test starts the real Claude Code: a daemon that is given none of its own would
# find the one on this machine, and spend the plan of whoever runs the suite. So the
# first `claude` on the PATH is one that says its version and refuses the rest. What
# was refused is said at the end, and such a run does not pass. The second, in no-claude/,
# is there for what outlives the run and its folder.
set -u
[ "$#" -gt 0 ] || { echo "usage: $0 <command> [arguments]" >&2; exit 2; }
PARENT="${TMPDIR:-/var/tmp}"
# The PATH is a list with colons between: a folder with one in its name would not be on it.
case "$PARENT" in *:*) echo "own-tmp.sh: $PARENT has a colon in its name" >&2; exit 1;; esac
MARK=.made-by-own-tmp
for d in "$PARENT"/huginn-test.??????; do
  [ -d "$d" ] && [ ! -L "$d" ] && [ -O "$d" ] && [ -f "$d/$MARK" ] && [ ! -L "$d/$MARK" ] && [ -O "$d/$MARK" ] || continue
  [ -n "$(find "$d" -maxdepth 0 -mmin +1440 2>/dev/null)" ] && rm -rf --one-file-system -- "$d" 2>/dev/null
done
ROOT="$(mktemp -d "$PARENT/huginn-test.XXXXXX")" || { echo "own-tmp.sh: no temp folder can be made in $PARENT" >&2; exit 1; }
# Some tests run a program as another account, out of a folder they open to it. This
# one lets it through to there, as /tmp does, without showing what else is in it.
chmod 711 "$ROOT"
: > "$ROOT/$MARK" || { echo "own-tmp.sh: $ROOT cannot be written to" >&2; rm -rf --one-file-system -- "$ROOT"; exit 1; }
mkdir "$ROOT/.no-claude" && : > "$ROOT/.no-claude/refused" && chmod 666 "$ROOT/.no-claude/refused" && printf '%s\n' '#!/bin/sh' \
  '[ "$1" = --version ] && { echo "2.1.360 (Claude Code)"; exit 0; }' \
  "printf '%s | %s\\n' \"\$PWD\" \"\$(printf %s \"\$*\" | tr '\\n' ' ' | cut -c1-120)\" >> '$ROOT/.no-claude/refused'" \
  'echo "own-tmp.sh: a test started the real Claude Code. Give its daemon one of its own" >&2; exit 1' > "$ROOT/.no-claude/claude" \
  && chmod 755 "$ROOT/.no-claude" "$ROOT/.no-claude/claude" || { echo "own-tmp.sh: $ROOT cannot be written to" >&2; rm -rf --one-file-system -- "$ROOT"; exit 1; }
# In the background with its own stdin, so that a signal reaches this script while
# the command runs: it is passed on, and the folder still goes.
PATH="$ROOT/.no-claude:$(cd "$(dirname "$0")" && pwd)/no-claude:$PATH" TMPDIR="$ROOT" "$@" <&0 &
CHILD=$!
for s in INT TERM HUP; do trap "kill -s $s $CHILD 2>/dev/null" "$s"; done
while :; do wait "$CHILD"; RC=$?; kill -0 "$CHILD" 2>/dev/null || break; done
if [ -s "$ROOT/.no-claude/refused" ]; then
  echo "own-tmp.sh: $(wc -l < "$ROOT/.no-claude/refused") time(s) a test started Claude Code without one of its own; refused. Where, and with what:" >&2
  head -20 "$ROOT/.no-claude/refused" | sed 's/^/  /' >&2
  [ "$RC" != 0 ] || RC=1
fi
# A process a test left behind may still be writing there.
rm -rf --one-file-system -- "$ROOT" 2>/dev/null || { sleep 1; rm -rf --one-file-system -- "$ROOT" 2>/dev/null; }
exit "$RC"
