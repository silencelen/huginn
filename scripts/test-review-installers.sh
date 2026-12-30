#!/bin/bash
# The installers run again on a computer that is offered already: which answers
# take it back. Taking it back deletes its row on the server, so only a No may
# do it. Run it from the root of the checkout; needs script(1), and pwsh for
# the second half.
cd "$(dirname "$0")/.." || exit 2
FAIL=0
ok() { echo "ok   $1"; }
bad() { echo "FAIL $1"; FAIL=1; }
GT="$(mktemp -d)"; trap 'rm -rf "$GT"' EXIT
mkdir -p "$GT/stub"
cat > "$GT/stub/curl" <<STUB
#!/bin/sh
for a; do url="\$a"; done
case "\$url" in
  *api.github.com/repos/*/releases*) echo '[{"tag_name": "cli-v9.9.9"}]' ;;
  *raw.githubusercontent.com/*/cli-v9.9.9/client/*) cat "$PWD/client/\${url##*/}" ;;
  *) exit 22 ;;
esac
STUB
printf '#!/bin/sh\necho "x@y: Permission denied (publickey)." >&2\nexit 255\n' > "$GT/stub/ssh"
printf '#!/bin/sh\nwhile [ $# -gt 0 ]; do [ "$1" = -f ] && f="$2"; shift; done\necho k > "$f"; echo "ssh-ed25519 AAAAstub huginn@test" > "$f.pub"\n' > "$GT/stub/ssh-keygen"
cat > "$GT/paired-core" <<'FAKE'
#!/bin/sh
case "$*" in
  version) echo "(o> huginn 9.9.9 linux/amd64" ;;
  "core install"*) mkdir -p "$HOME/.local/bin"; cp "$0" "$HOME/.local/bin/huginn" ;;
  "core status") echo "(o> huginn core 9.9.9  pid 1"; echo "  huginn:  https://192.0.2.10:8787" ;;
  "device status") [ -z "$DEVICE_STATUS_FAILS" ] && [ ! -e "$HOME/status-fails" ] || { echo "huginn core does not answer" >&2; exit 1; }
    printf '  device:  on  (Waiting for work)\n           name box \302\267 scope work \302\267 root /srv \302\267 act while locked false\n' ;;
  "device "*) echo "$*" >> "$HOME/device-asked" ;;
esac
FAKE
chmod +x "$GT/stub/"* "$GT/paired-core"
again() {   # $1 = HUGINN_DEVICE; $2 = what is typed (empty: no terminal); $3 = 1: the status cannot be read
  rm -rf "$GT/home"; mkdir -p "$GT/home"; touch "$GT/home/.bashrc"; [ -z "$3" ] || touch "$GT/home/status-fails"
  local -a e=(env -i HOME="$GT/home" PATH="$GT/stub:/usr/bin:/bin" TERM=xterm LANG=C HUGINN_GUI=n HUGINN_LOCAL=n HUGINN_DEVICE="$1" HUGINN_CORE_FILE="$GT/paired-core")
  if [ -n "$2" ]; then (sleep 3; printf '\n'; sleep 3; printf "$2") | timeout 60 "${e[@]}" script -qfec "sh client/get.sh 192.0.2.10" /dev/null > "$GT/raw" 2>&1
  else setsid timeout 60 "${e[@]}" sh client/get.sh 192.0.2.10 > "$GT/raw" 2>&1 < /dev/null; fi
  tr '\n' ';' < "$GT/home/device-asked" 2>/dev/null
}
for v in Yes true 1 look; do
  A="$(again "$v" '')"
  [ -z "$A" ] && ok "get.sh, HUGINN_DEVICE=$v: still offered" || bad "get.sh, HUGINN_DEVICE=$v ran: $A"
done
for v in 'Yes\n' 'yeah\n' 'keep\n'; do
  A="$(again '' "$v")"
  [ -z "$A" ] && ok "get.sh, typed ${v%??}: still offered" || bad "get.sh, typed ${v%??} ran: $A"
done
A="$(again y '' 1)"
[ -z "$A" ] && ok "get.sh, the status cannot be read: nothing is changed" || bad "get.sh, the status cannot be read, HUGINN_DEVICE=y ran: $A (it is at scope work)"
# As people run it: the script on stdin, the questions on the terminal.
rm -rf "$GT/home"; mkdir -p "$GT/home"; touch "$GT/home/.bashrc"
(sleep 3; printf '\n'; sleep 3; printf 'n\n') | timeout 60 env -i HOME="$GT/home" PATH="$GT/stub:/usr/bin:/bin" TERM=xterm LANG=C HUGINN_GUI=n HUGINN_LOCAL=n \
  HUGINN_CORE_FILE="$GT/paired-core" script -qfec "cat client/get.sh | sh -s -- 192.0.2.10" /dev/null > "$GT/raw" 2>&1
grep -q 'taken back' "$GT/raw" && grep -q 'done in\|huginn device on' "$GT/raw" && [ "$(cat "$GT/home/device-asked" 2>/dev/null)" = 'device off' ] \
  && ok "get.sh through a pipe, No: taken back" || bad "get.sh through a pipe: $(tail -8 "$GT/raw")"
if command -v pwsh >/dev/null 2>&1; then
  cat > "$GT/head.ps1" <<'PS'
$ErrorActionPreference = 'Stop'
$canAsk = [bool]$env:TYPED
function _Huginn-UiLine($m, $c, $t) { }
function _Huginn-UiNote($t) { }
function Read-Host($q) { return $env:TYPED }
function huginn {
  $global:LASTEXITCODE = 0
  if ("$args" -ne 'device status') { Write-Host "RAN $args"; return }
  $dot = [char]183
  "  device:  on  (Waiting for work)"
  "           name box $dot scope work $dot root C:\srv $dot act while locked false"
}
PS
  { cat "$GT/head.ps1"; tr -d '\r' < client/get.ps1 | sed -n '/^function Ask-Huginn(/,/^}/p; /# This machine as a device: huginn can run/,/# The local AI tier, only where/p'; } > "$GT/step.ps1"
  for v in 'preset 1' 'preset true' 'typed yeah' 'typed keep'; do
    case "$v" in preset*) P="${v#* }" T='' ;; *) P='' T="${v#* }" ;; esac
    A="$(env HUGINN_DEVICE="$P" TYPED="$T" pwsh -NoProfile -File "$GT/step.ps1" 2>&1 | grep RAN)"
    [ -z "$A" ] && ok "get.ps1, $v: still offered" || bad "get.ps1, $v: $A"
  done
fi
exit $FAIL
