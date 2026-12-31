#!/usr/bin/env bash
# test-client-core-verbs.sh - `huginn device`, `core`, `local`, `setup` and `desktop` in both
# clients: a word too many is refused before the core, ssh or the network is asked for
# anything; `--help` behind a sub-verb is that sub-verb's rows, answered here; and `end`,
# `rename` and `kill` say what to do about a refused token.
#
# The core, ssh, curl and node are stand-ins that write down what they are asked.
# Run by scripts/test-client.sh; alone it takes about half a minute.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0 N=0
ok()   { N=$((N + 1)); [ -n "${QUIET:-}" ] || echo "  ok    $*"; }
bad()  { N=$((N + 1)); echo "  FAIL  $*" >&2; FAIL=$((FAIL + 1)); }
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
SH="$PWD/client/huginn.sh" PS="$PWD/client/huginn.ps1"
mkdir -p "$T/bin" "$T/home/.local/bin" "$T/home/.huginn" "$T/bare" "$T/local/huginn/bin"
cat > "$T/bin/rec" <<'STUB'
#!/usr/bin/env bash
printf '%s:%s\n' "${0##*/}" "$*" >> "$LOG"
STUB
cat > "$T/bin/ssh" <<'STUB'
#!/usr/bin/env bash
[ "$1" != -G ] || { echo "hostname 192.0.2.5"; exit 0; }
printf 'ssh:%s\n' "$*" >> "$LOG"
[ -z "${ANSWER:-}" ] || { cat >/dev/null; printf '%s\n' "$ANSWER"; exit 0; }
STUB
chmod +x "$T/bin/rec" "$T/bin/ssh"
for t in curl wget gh node scp systemctl loginctl sudo pkexec dpkg apt-get pacman; do ln -s rec "$T/bin/$t"; done
cp "$T/bin/rec" "$T/home/.local/bin/huginn"
# PowerShell finds a core only under LOCALAPPDATA, with a backslash in its name.
cp "$T/bin/rec" "$T/local/huginn/bin/huginn.exe"; cp "$T/bin/rec" "$T/local/huginn\\bin\\huginn.exe"
export LOG="$T/log" PATH="$T/bin:$PATH" ANSWER=''

# $1 = sh or ps1, $2 = the line. WHO is the home: with a core, or bare.
ask() {
  : > "$LOG"
  case "$1" in
    sh)  OUT="$(HOME="$WHO" timeout 60 bash -c ". '$SH'; $2" 2>&1 </dev/null)"; RC=$? ;;
    ps1) OUT="$(HOME="$WHO" LOCALAPPDATA="$([ "$WHO" = "$T/bare" ] || echo "$T/local")" timeout 60 pwsh -NoProfile -Command "\$ErrorActionPreference = 'Continue'; . '$PS'; try { $2 } catch { }; exit \$LASTEXITCODE" 2>&1 </dev/null | tr -d '\r')"; RC=${PIPESTATUS[0]} ;;
  esac
  SENT="$(cat "$LOG")"
}
CLIENTS=sh; if command -v pwsh >/dev/null 2>&1; then CLIENTS="sh ps1"; else echo "  SKIP  the PowerShell half (no pwsh)  <-- not a pass" >&2; fi
refused() {   # $1 = the line  $2 = the word that is too many
  ask $c "$1"
  if [ "$RC" != 0 ] && [ -z "$SENT" ] && grep -qF "'$2' is one word too many" <<<"$OUT" && grep -q 'usage: huginn ' <<<"$OUT"
  then ok "$c: '$1' is refused, nothing asked"
  else bad "$c: '$1' (rc $RC, asked: ${SENT:-nothing}, said: $(head -c 400 <<<"$OUT"))"; fi
}
passed() {   # $1 = the line  $2 = what the core gets last
  ask $c "$1"
  [ "$(tail -1 <<<"$SENT")" = "huginn:$2" ] || [ "$(tail -1 <<<"$SENT")" = "huginn.exe:$2" ] || [ "$(tail -1 <<<"$SENT")" = "huginn\\bin\\huginn.exe:$2" ] \
    && ok "$c: '$1' reaches the core whole" || bad "$c: '$1': the core got '$SENT' (rc $RC, said: $(head -c 300 <<<"$OUT"))"
}
helps() {   # $1 = the line  $2 = a piece of the row  $3 = a piece of another row, not wanted
  ask $c "$1"
  if [ "$RC" = 0 ] && [ -z "$SENT" ] && grep -qF -- "$2" <<<"$OUT" && { [ -z "${3:-}" ] || ! grep -qF -- "$3" <<<"$OUT"; }
  then ok "$c: '$1' is answered here"
  else bad "$c: '$1' (rc $RC, asked: ${SENT:-nothing}, said: $(head -c 400 <<<"$OUT"))"; fi
}

for c in $CLIENTS; do
  echo "  -- $c"
  WHO="$T/home"
  refused 'huginn device off x' x
  refused 'huginn device status x' x
  refused 'huginn device on work' work
  refused 'huginn device on --scope work --name "a b" own' own
  refused 'huginn device on --scope=work own' own
  refused 'huginn device on -scope work own' own
  refused 'huginn device off "a b"' 'a b'
  refused 'huginn device off ""' ''
  refused 'huginn core status x' x
  refused 'huginn core start x' x
  refused 'huginn core update x' x
  refused 'huginn core uninstall x' x
  refused 'huginn core install x' x
  refused 'huginn core pair --url https://192.0.2.5:8787 x' x
  refused 'huginn desktop install x' x
  refused 'huginn desktop uninstall x' x
  refused 'huginn desktop update x' x
  refused 'huginn desktop linux x' x
  passed 'huginn device off' 'device off'
  passed 'huginn device status' 'device status'
  passed 'huginn core start' 'core start'
  passed 'huginn core route add https://192.0.2.5:8787 --name x' 'core route add https://192.0.2.5:8787 --name x'
  passed 'huginn device on --scope work --root /a --name "x y" --act-while-locked' 'device on --scope work --root /a --name x y --act-while-locked'
  WHO="$T/bare"
  refused 'huginn local update x' x
  refused 'huginn local on x' x
  refused 'huginn local off x' x
  refused 'huginn local status x' x
  refused 'huginn device on x' x
  refused 'huginn device update x' x

  for WHO in "$T/home" "$T/bare"; do
    helps 'huginn core pair --help' 'huginn core pair --url URL' 'huginn core start'
    helps 'huginn core pair --url x -h' 'huginn core pair --url URL' 'huginn core start'
    helps 'huginn device on --help' '--act-while-locked' 'huginn device off'
    helps 'huginn device status --help' 'huginn device [status]' 'huginn device off'
    helps 'huginn enrol --help' 'huginn device on'
    helps 'huginn setup ssh --help' 'huginn setup ssh'
    helps 'huginn local on --help' 'serve local models' 'huginn local off'
    helps 'huginn local off --purge --help' 'huginn local off' 'huginn local on'
    helps 'huginn desktop install --help' 'huginn desktop'
    helps 'huginn uninstall --all --help' 'huginn uninstall'
    helps 'huginn core route add --help' 'huginn core route' 'huginn core start'
    helps 'huginn core nosuch --help' 'huginn core start'
  done

  WHO="$T/home"
  for how in 'end build-box:end' 'rename build-box other:rename' 'kill build-box:kill'; do
    export ANSWER='{"error":"unauthorized"}'$'\n'"401"
    ask $c "huginn ${how%:*}"; export ANSWER=''
    if [ "$RC" = 1 ] && grep -qF "Huginn refused the server's own token (HTTP 401" <<<"$OUT" && grep -qF 'check /etc/huginn-appd/token' <<<"$OUT"
    then ok "$c: ${how#*:} says that it is the token, and where to look"; else bad "$c: ${how#*:} on a refused token (rc $RC, said: $OUT)"; fi
  done
done
# Without the core, `device on` is the runner's (huginn-device), and it asks what the core
# asks of --claude. The address answers nothing, so a program that is right ends there.
echo "  -- huginn-device"; c=node; N1="$(PATH=/usr/local/bin:/usr/bin:/bin command -v node)"; D="$T/dev"; mkdir -p "$D"
printf '#!/bin/sh\n' > "$D/a claude"; chmod +x "$D/a claude"; echo text > "$D/text"; echo t > "$D/appd-token"
on() { OUT="$(cd "$D" && HOME="$D" HUGINN_DEVICE_DIR="$D/conf$1" PATH="$D:/usr/bin:/bin" timeout 60 "$N1" "$DEV" on --url https://127.0.0.1:9 --claude "$2" 2>&1 </dev/null)"; RC=$?; }
DEV="$PWD/client/huginn-device"; n=0
for p in /no/such/claude "$D" text ./text "~/gone"; do
  n=$((n + 1)); on $n "$p"
  [ "$RC" = 2 ] && grep -q -- '--claude: .*\. Nothing was changed' <<<"$OUT" && [ ! -e "$D/conf$n/device.json" ] && ok "--claude $p is refused" || bad "--claude $p (rc $RC, said: $(head -c 300 <<<"$OUT"))"
done
for p in "$D/a claude" './a claude' '~/a claude' 'a claude'; do
  n=$((n + 1)); on $n "$p"
  ! grep -q -- '--claude' <<<"$OUT" && ok "--claude $p is taken" || bad "--claude $p (rc $RC, said: $(head -c 300 <<<"$OUT"))"
done
[ "$FAIL" = 0 ] && echo "test-client-core-verbs: $N right" || { echo "test-client-core-verbs: $FAIL of $N wrong" >&2; exit 1; }
