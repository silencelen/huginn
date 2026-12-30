#!/usr/bin/env bash
# test-client-links.sh - settings files that are links, as they are for everybody who
# keeps ~/.bashrc and ~/.ssh/config in a repository: `huginn uninstall` and the
# installer write to the file that a link leads to, and leave the link.
#
#   scripts/test-client-links.sh        (CLIENT_DIR=<another client/> to see what it catches there)
# Every home here is made up, and no server is reached.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0 N=0
ok()   { N=$((N + 1)); echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }
T="$(mktemp -d)" || exit 1
trap 'chmod -R u+w "${T:?}"; rm -rf "${T:?}"' EXIT
D="${CLIENT_DIR:-client}"
STANZA='Host huginn
  HostName 192.0.2.7
  IdentityFile ~/.ssh/id_ed25519
'
# A home ($1) whose settings are links into the repository beside it: two of them by
# a path from the home, one by a whole path, one over another link.
home() {
  local h="$T/$1/home" r="$T/$1/files" line
  mkdir -p "$h/.huginn" "$h/.ssh" "$r"
  cp "$D/huginn.sh" "$D/huginn.ps1" "$h/.huginn/"
  line="$(sed -n "s/^RCLINE='\(.*\)'\$/\1/p" client/install.sh)"
  printf 'alias a=b\n%s\n# the end\n' "$line" > "$r/bashrc"
  printf 'setopt x\n%s\n' "$line" > "$r/zshrc"
  sed -n "s/^PROFILELINE='\(.*\)'\$/\1/p" client/install.sh > "$r/profile"
  printf 'Host other\n  HostName 192.0.2.8\n\n%s\nHost last\n  HostName 192.0.2.9\n' "$STANZA" > "$r/config"
  chmod 640 "$r/bashrc"
  ln -s ../files/bashrc "$h/.bashrc"
  ln -s "$r/zshrc" "$h/.zshrc"
  ln -s "$r/profile" "$r/profile.link"; ln -s ../files/profile.link "$h/.profile"
  ln -s ../../files/config "$h/.ssh/config"
}
# Is $2 in $1 still the link it was, and has the file behind it no word of huginn, but $3?
through() {
  if [ -L "$T/$1/home/$2" ] && [ -f "$T/$1/files/$3" ] && ! grep -qi huginn "$T/$1/files/$3" && { [ -z "$4" ] || grep -qF -- "$4" "$T/$1/files/$3"; }
  then ok "$1: $2 is still a link, and huginn's part is out of the file behind it"
  else bad "$1: $2: $(ls -l "$T/$1/home/$2") -> $(tr '\n' '|' < "$T/$1/files/$3")"; fi
}
all_through() {
  through "$1" .bashrc bashrc '# the end'; through "$1" .zshrc zshrc 'setopt x'; through "$1" .profile profile ''
  through "$1" .ssh/config config 'Host last'
  [ -z "$(find "$T/$1" -name '*huginn*')" ] && ok "$1: nothing of huginn's is left beside them" || bad "$1: left: $(find "$T/$1" -name '*huginn*')"
}

home sh
[ -s "$T/sh/files/profile" ] && grep -q huginn "$T/sh/files/bashrc" || bad "the installer's lines were not found"
OUT="$(HOME="$T/sh/home" bash -c 'source "$HOME/.huginn/huginn.sh"; huginn uninstall --all --yes' 2>&1)"
all_through sh
[ "$(stat -c %a "$T/sh/files/bashrc")" = 640 ] && ok "sh: the file keeps its permissions" || bad "sh: $(ls -l "$T/sh/files")"
grep -q "source line in $T/sh/home/.bashrc" <<<"$OUT" && grep -q "stanza in $T/sh/home/.ssh/config" <<<"$OUT" \
  && ok "sh: it says so" || bad "sh: it said: $OUT"

# A file that cannot be written (a system that makes them, somebody else's): it says so, and says no other.
home ro; chmod 555 "$T/ro/files"
AS=(); [ "$(id -u)" != 0 ] || { AS=(setpriv --reuid 65534 --regid 65534 --clear-groups); chmod 755 "$T"; chown -R 65534:65534 "$T/ro"; }
if "${AS[@]}" true 2>/dev/null; then
  OUT="$(cd / && HOME="$T/ro/home" "${AS[@]}" env HOME="$T/ro/home" bash -c 'source "$HOME/.huginn/huginn.sh"; huginn uninstall --all --yes' 2>&1)"
  REMOVED="$(sed -n '/^Removed:/,/^$/p' <<<"$OUT")" LEFT="$(sed -n '/^Left behind/,$p' <<<"$OUT")"
  ! grep -q 'bashrc\|ssh/config' <<<"$REMOVED" && grep -q "bashrc - .*files/bashrc could not be written" <<<"$LEFT" && grep -q "ssh/config - .*files/config could not be written" <<<"$LEFT" \
    && grep -q huginn "$T/ro/files/bashrc" && grep -q 'Host huginn' "$T/ro/files/config" && [ -L "$T/ro/home/.bashrc" ] \
    && ok "ro: files it cannot write are named as left, and stay whole" || bad "ro: $OUT"
else skip "read-only files (no setpriv)"; fi

# The installer appends, which goes through a link by itself; held here so that it stays so.
mkdir -p "$T/in/home/.ssh" "$T/in/files" "$T/in/bin"; printf '# mine\n' > "$T/in/files/bashrc"; : > "$T/in/files/config"
ln -s ../files/bashrc "$T/in/home/.bashrc"; ln -s ../../files/config "$T/in/home/.ssh/config"
grep -q 'printf .*>> "\$CFG"' client/install.sh && grep -q "printf '%s\\\\n' \"\$2\" >> \"\$1\"" client/install.sh && ! grep -q 'mv .*\(CFG\|bashrc\)\|sed -i' client/install.sh \
  && ok "the installer only ever appends to them" || bad "client/install.sh changes a settings file otherwise than by appending"

if command -v pwsh >/dev/null 2>&1; then
  home ps
  P="$T/ps/home/.config/powershell"; mkdir -p "$P"
  printf '# mine\n%s\n' 'if (Test-Path "$HOME\.huginn\huginn.ps1") { . "$HOME\.huginn\huginn.ps1" }' > "$T/ps/files/profile.ps1"
  ln -s "$T/ps/files/profile.ps1" "$P/Microsoft.PowerShell_profile.ps1"
  OUT="$(HOME="$T/ps/home" pwsh -NoLogo -NoProfile -Command ". '$T/ps/home/.huginn/huginn.ps1'; huginn uninstall --all --yes" 2>&1 </dev/null)"
  through ps .ssh/config config 'Host last'
  through ps .config/powershell/Microsoft.PowerShell_profile.ps1 profile.ps1 '# mine'
else skip "the PowerShell half (no pwsh)"; fi

[ "$FAIL" = 0 ] && echo "test-client-links: $N ok"
exit "$FAIL"
