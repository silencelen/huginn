#!/usr/bin/env bash
# tmp-at-boot.sh install|remove - a /tmp on disk is not emptied at boot (#89).
#
# Debian and Ubuntu ship /usr/lib/tmpfiles.d/tmp.conf with `D /tmp`: emptied at
# every boot, before the network, ssh and huginn-appd start. On a server whose /tmp
# is a folder on disk with thousands of entries that took over twenty minutes.
# `install` puts the same file into /etc/tmpfiles.d with a small `d` for /tmp: the
# folder is made if it is missing, and what is in it goes by age (30 days when the
# system names none), once a day while the server runs.
#
# Only when /tmp is not a tmpfs and the system's own file empties it. The first line
# carries the checksum of the rest: a file without it, or changed since, is the
# person's own and is neither written nor removed. HUGINN_ETC_ROOT is for the tests.
set -u
R="${HUGINN_ETC_ROOT:-}"
VENDOR="$R/usr/lib/tmpfiles.d/tmp.conf"
OURS="$R/etc/tmpfiles.d/tmp.conf"
MARK='# Written by huginn (server/setup.sh); a changed copy is yours and is left alone. sha256'
say() { echo "[huginn] $*"; }
is_ours() {
  [ -f "$OURS" ] && [ ! -L "$OURS" ] || return 1
  [ "$(head -n 1 -- "$OURS")" = "$MARK $(tail -n +2 -- "$OURS" | sha256sum | cut -d' ' -f1)" ]
}
# The system's file with /tmp by age, or nothing when it does not empty /tmp.
wanted() {
  [ -f "$VENDOR" ] && [ "$(stat -f -c %T -- "$R/tmp" 2>/dev/null)" != tmpfs ] || return 0
  awk '$1 ~ /^D/ && ($2 == "/tmp" || $2 == "/tmp/") {
         sub(/^[ \t]*D/, "d"); hit = 1
         if (NF < 6 || $6 == "-") $0 = $1 " /tmp " (NF > 2 ? $3 : "1777") " " (NF > 3 ? $4 : "root") " " (NF > 4 ? $5 : "root") " 30d"
       }
       { all = all $0 "\n" }
       END { if (hit) printf "%s", all }' "$VENDOR"
}
case "${1:-}" in
  install)
    BODY="$(wanted)"
    if [ -e "$OURS" ] || [ -L "$OURS" ]; then
      if ! is_ours; then
        [ -n "$BODY" ] && grep -qE '^[ \t]*D[^ \t]*[ \t]+/tmp/?([ \t]|$)' "$OURS" 2>/dev/null \
          && say "left $OURS as it is, it is your own; it empties /tmp at every boot, which can hold the start up for long when /tmp is on disk"
        exit 0
      fi
      if [ -z "$BODY" ]; then rm -f -- "$OURS" && say "removed $OURS: this system does not empty a /tmp on disk at boot"; exit 0; fi
    fi
    [ -n "$BODY" ] || exit 0
    NEW="$MARK $(printf '%s\n' "$BODY" | sha256sum | cut -d' ' -f1)
$BODY"
    [ -f "$OURS" ] && [ "$(cat -- "$OURS")" = "$NEW" ] && exit 0
    mkdir -p -- "$(dirname -- "$OURS")" && T="$(mktemp "$OURS.XXXXXX")" || { say "could not write $OURS; /tmp is still emptied at every boot" >&2; exit 0; }
    if printf '%s\n' "$NEW" > "$T" && chmod 0644 -- "$T" && mv -f -- "$T" "$OURS"; then
      say "/tmp is on disk and is no longer emptied at every boot, only by age ($OURS)"
    else rm -f -- "$T"; say "could not write $OURS; /tmp is still emptied at every boot" >&2; fi
    ;;
  remove)
    [ -e "$OURS" ] || [ -L "$OURS" ] || exit 0
    if is_ours; then rm -f -- "$OURS" && say "removed $OURS: the system's own rule for /tmp applies again"
    elif [ ! -L "$OURS" ] && grep -qF -- "$MARK" "$OURS" 2>/dev/null; then say "kept $OURS: it was changed after the setup wrote it"; fi
    ;;
  *) echo "usage: $0 install|remove" >&2; exit 2 ;;
esac
exit 0
