#!/usr/bin/env bash
# test-client-shells-attack.sh - what goes wrong around the bash client: a wrong
# file in place of an update, an update inside a git clone, Ctrl-C in the middle,
# a server known by its plain name, Tab on an older server, and a real zsh.
#
#   scripts/test-client-shells-attack.sh            (zsh from PATH, or ZSH_BIN=<path>)
# Nothing here reaches the network: ssh, curl and the core are stand-ins.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0
ok()   { echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }
T="$(mktemp -d)" || exit 1
APPD=
trap '[ -z "$APPD" ] || kill "$APPD" 2>/dev/null; rm -rf "${T:?}"' EXIT
CLIENT="${CLIENT:-$PWD/client/huginn.sh}"
mkdir -p "$T/bin" "$T/homes"
export LOG="$T/log" SRV="$T"

# A person's home with the client in it. Prints its path.
home() {
  local h; h="$(mktemp -d "$T/homes/XXXXXX")"
  mkdir -p "$h/.huginn" "$h/tmp"; cp "$CLIENT" "$h/.huginn/huginn.sh"; printf '%s' "$h"
}

# GitHub: SERVE is what it gives for the client; SLOW names the download that takes long.
cat > "$T/bin/curl" <<'STUB'
#!/usr/bin/env bash
url="${!#}" out=
while [ $# -gt 0 ]; do [ "$1" = -o ] && out="$2"; shift; done
case "$url" in
  *api.github.com*)        printf '[{"tag_name": "cli-v99.0.0"}]\n' ;;
  *raw.githubusercontent*) echo "GET client" >> "$LOG"
                           [ "${SLOW:-}" != client ] || { echo half > "$out"; /bin/sleep 3; }
                           cat "$SERVE" > "$out" ;;
  *core-manifest.json)     cat "$SRV/core.json" ;;
  *download/cli-v*)        echo "GET core" >> "$LOG"
                           [ "${SLOW:-}" != core ] || { echo half > "$out"; /bin/sleep 3; }
                           cat "$SRV/core" > "$out" ;;
  *) exit 22 ;;
esac
STUB
printf '#!/bin/sh\nexit 1\n' > "$T/bin/wget"
cat > "$T/core" <<'STUB'
#!/usr/bin/env bash
case "$1 $2" in
  "version "*) echo "(o> huginn ${CORE_VERSION:-99.0.0} (x)" ;;
  "core status") echo "(o> huginn core 99.0.0 (x)" ;;
  "core self-install") echo SELF-START >> "$LOG"; /bin/sleep 2; echo SELF-DONE >> "$LOG" ;;
esac
STUB
printf '{"linux-x64":{"file":"huginn-99.0.0-linux-x64","sha256":"%s","size":%s}}\n' \
  "$(sha256sum "$T/core" | cut -d' ' -f1)" "$(wc -c < "$T/core")" > "$T/core.json"
sed "s/^HUGINN_VERSION=.*/HUGINN_VERSION='99.0.0'/" "$CLIENT" > "$T/good"
chmod +x "$T/bin/"* "$T/core"
update() { HOME="$1" SERVE="$2" TMPDIR="$1/tmp" PATH="$T/bin:/usr/bin:/bin" bash -c '. "$HOME/.huginn/huginn.sh"; huginn update' 2>&1 </dev/null; }

echo "  -- a wrong file in place of the client"
echo 'Access denied by your network policy' > "$T/plain"
echo '{"message":"API rate limit exceeded"}' > "$T/json"
# Cut between two functions: it parses, and more than half of it is missing.
awk '/^_huginn_uninstall\(\)/ { exit } { print }' "$CLIENT" > "$T/cut"
for f in plain json cut; do
  H="$(home)"; O="$(update "$H" "$T/$f")"
  cmp -s "$CLIENT" "$H/.huginn/huginn.sh" && ok "a client that is not one ($f) is not installed" \
    || bad "a client that is not one ($f) was installed: $(sed -n 2p <<<"$O")"
done
H="$(home)"; update "$H" "$T/good" >/dev/null
grep -q "^HUGINN_VERSION='99.0.0'" "$H/.huginn/huginn.sh" && ok "and the real one is" || bad "the real client was not installed"
O="$(bash -c 'shopt -s expand_aliases; . "$1"; shopt expand_aliases' _ "$T/cut" 2>&1)"
grep -q 'on$' <<<"$O" && ok "a client file that is cut short leaves the person's aliases on" || bad "a client file that is cut short switches the person's aliases off: $O"

H="$(home)"; HOME="$H" SERVE="$T/good" TMPDIR="$H/tmp" PATH="$T/bin:/usr/bin:/bin" bash -c 'set -o noclobber; . "$HOME/.huginn/huginn.sh"; huginn update' >/dev/null 2>&1 </dev/null
grep -q "^HUGINN_VERSION='99.0.0'" "$H/.huginn/huginn.sh" && ok "it updates in a shell with noclobber on" || bad "with 'set -o noclobber' in the person's shell, huginn update fails"

echo "  -- an update inside a git clone"
H="$(home)"; mkdir -p "$H/src/client"; cp "$CLIENT" "$H/src/client/huginn.sh"; echo '# my own change' >> "$H/src/client/huginn.sh"
git -C "$H/src" init -q && git -C "$H/src" add client/huginn.sh && git -C "$H/src" -c user.name=alex -c user.email=alex@example.net commit -qm x
HOME="$H" SERVE="$T/good" TMPDIR="$H/tmp" PATH="$T/bin:/usr/bin:/bin" bash -c '. "$HOME/src/client/huginn.sh"; huginn update' >/dev/null 2>&1 </dev/null
[ -z "$(git -C "$H/src" status --porcelain -uno)" ] && ok "a client loaded from a git clone is not written over" || bad "huginn update wrote over a file that git tracks"

echo "  -- a server known by its plain name (hosts file, a tailnet, a search domain)"
cat > "$T/bin/ssh" <<'STUB'
#!/usr/bin/env bash
if [ "$1" = -G ]; then echo "hostname $2"; exit 0; fi
printf '%s\n' "$*" >> "$LOG"
[ "$(grep -c . "$LOG")" -gt 1 ] && exit 0
echo "ssh: connect to host $5 port 22: Connection refused" >&2; exit 255
STUB
printf '#!/bin/sh\nexit 0\n' > "$T/bin/sleep"; chmod +x "$T/bin/ssh" "$T/bin/sleep"
: > "$LOG"; O="$(HUGINN_HOST=nas PATH="$T/bin:$PATH" bash -c '. "$1"; huginn box' _ "$CLIENT" 2>&1 </dev/null)"; R=$?
[ "$R" = 0 ] && ! grep -q 'not set up' <<<"$O" && ok "a refused connection is tried again, and not called 'not set up'" \
  || bad "a server that refused once: rc $R, $(grep -c . "$LOG") try, said: $(tail -n +2 <<<"$O" | head -1)"
mv "$T/bin/sleep" "$T/sleep.off"

echo "  -- Tab"
# The release before this one, on a server: what does Tab make it send?
if git cat-file -e 376f76eff:server/bin/huginn-archive 2>/dev/null && command -v python3 >/dev/null 2>&1; then
  mkdir -p "$T/old"; echo good > "$T/token"
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 -subj /CN=huginn-appd -keyout "$T/key" -out "$T/crt" >/dev/null 2>&1
  cat > "$T/appd.py" <<'PY'
import ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        open(sys.argv[4], "a").write(self.command + " " + self.path + "\n")
        self.send_response(400); self.send_header("content-length", "2"); self.end_headers(); self.wfile.write(b"{}")
    do_POST = do_GET
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", 0), H)
c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(sys.argv[1], sys.argv[2]); srv.socket = c.wrap_socket(srv.socket, server_side=True)
open(sys.argv[3], "w").write(str(srv.server_port)); srv.serve_forever()
PY
  : > "$T/requests"; python3 "$T/appd.py" "$T/crt" "$T/key" "$T/port" "$T/requests" & APPD=$!
  for _ in $(seq 100); do [ -s "$T/port" ] && break; /bin/sleep 0.1; done
  git show 376f76eff:server/bin/huginn-archive | sed "s#/etc/huginn-appd/token#$T/token#g" > "$T/old/huginn-archive"; chmod +x "$T/old/huginn-archive"
  cat > "$T/bin/ssh" <<STUB
#!/usr/bin/env bash
PATH="$T/old:/usr/bin:/bin" HUGINN_APPD_TLS_CERT="$T/crt" HUGINN_APPD_URL="https://127.0.0.1:$(cat "$T/port")" bash -c "\${!#}"
STUB
  PATH="$T/bin:$PATH" bash -c '. "$1"; COMP_WORDS=(huginn revive ""); COMP_CWORD=2; _huginn_complete' _ "$CLIENT" >/dev/null 2>&1 </dev/null
  ! grep -q '^POST' "$T/requests" && ok "Tab after revive only reads, on an older server too" || bad "Tab after revive made an older server send: $(grep '^POST' "$T/requests")"
else skip "Tab on an older server (no commit 376f76eff here, or no python3)"; fi
printf '#!/usr/bin/env bash\necho call >> "$LOG"\nIFS= read -r -t 1 x && echo "ATE $x" >> "$LOG"\necho main\n' > "$T/bin/ssh"
: > "$LOG"; echo 'typed ahead' | PATH="$T/bin:$PATH" bash -c '. "$1"; COMP_WORDS=(huginn kill m); COMP_CWORD=2; for i in 1 2 3; do _huginn_complete; done' _ "$CLIENT" >/dev/null 2>&1
! grep -q ATE "$LOG" && ok "Tab leaves alone what is typed while it asks the server" || bad "Tab gave the keys typed meanwhile to ssh"
[ "$(grep -c call "$LOG")" = 1 ] && ok "three Tabs in a row ask the server once" || bad "three Tabs in a row asked the server $(grep -c call "$LOG") times (the names are kept in a subshell)"

echo "  -- Ctrl-C during an update"
if ! command -v python3 >/dev/null 2>&1; then skip "no python3"; else
cat > "$T/term.py" <<'PY'
# term.py PROGRAM ARGS... ; steps on stdin: what to wait for => what to type
import os, pty, re, select, sys, time
steps = [l.rstrip("\n").split("=>", 1) for l in sys.stdin if l.strip()]
pid, fd = pty.fork()
if pid == 0: time.sleep(0.2); os.execvp(sys.argv[1], sys.argv[1:])
buf = b""; pos = 0; end = time.time() + 25
while time.time() < end:
    r, _, _ = select.select([fd], [], [], 0.1)
    if r:
        try: d = os.read(fd, 65536)
        except OSError: break
        if not d: break
        buf += d
    if steps:
        m = re.search(steps[0][0].encode(), buf[pos:], re.S)
        if m: pos += m.end(); os.write(fd, steps.pop(0)[1].encode().decode("unicode_escape").encode())
sys.stdout.buffer.write(buf)
PY
# $1 = the slow step, $2 = what the screen shows then, $3 = a line for the person's own ~/.bashrc
ctrlc() {
  H="$(home)"; mkdir -p "$H/.local/bin"; sed 's/CORE_VERSION:-99.0.0/CORE_VERSION:-1.0.0/' "$T/core" > "$H/.local/bin/huginn"; chmod +x "$H/.local/bin/huginn"
  printf '%s\nPS1="P> "\n. "$HOME/.huginn/huginn.sh"\n' "$3" > "$H/rc"; : > "$LOG"
  O="$(printf '%s\n' 'P> =>huginn update\r' "$2=>\\x03" 'P> =>echo ALIVE-$((4+4)); exit\r' \
    | HOME="$H" SLOW="$1" SERVE="$T/good" TMPDIR="$H/tmp" TERM=xterm PATH="$T/bin:/usr/bin:/bin" python3 "$T/term.py" bash --noprofile --rcfile "$H/rc" -i 2>&1)"
  /bin/sleep 3.5
}
ctrlc core 'core  .*%' ''
grep -q ALIVE-8 <<<"$O" && ! grep -q 'done in' <<<"$O" && ok "it stops all of it" || bad "Ctrl-C in the core download: the update went on"
ctrlc core 'core  .*%' 'trap "echo mine" INT'
grep -q ALIVE-8 <<<"$O" && ! grep -q 'done in' <<<"$O" && ok "also for a person who has a trap for it" || bad "with a person's own INT trap, Ctrl-C in the core download only skips that step: the update went on to 'done'"
ctrlc client 'fetching' ''
[ -z "$(ls "$H/.huginn" | grep -v '^huginn\.sh$'; ls -A "$H/tmp")" ] && ok "and nothing is left behind" || bad "Ctrl-C in the client's download left: $(ls "$H/.huginn" "$H/tmp" | tr '\n' ' ')"
ctrlc none 'installing.*installing' ''
[ "$(grep -c SELF- "$LOG")" = 2 ] && ok "a core that is being installed is not cut off" || bad "Ctrl-C while the core installs itself killed it in the middle ($(tr '\n' ' ' < "$LOG"))"
fi

echo "  -- a real zsh"
Z="${ZSH_BIN:-$(command -v zsh || true)}"
if [ -z "$Z" ]; then skip "no zsh"; else
  printf '#!/usr/bin/env bash\nprintf "%%s\\n" "$HUGINN_HOST|$*" >> "$LOG"\nexit "${SSH_RC:-0}"\n' > "$T/bin/ssh"; : > "$LOG"
  cat > "$T/z.zsh" <<'ZSH'
alias rcc='echo mine'
source $CLIENT
HUGINN_HOST=nas huginn devices watch "it's \"q\" \$(touch pwned) \`x\`" '' $'two\nlines' '*' '!x'
SSH_RC=7 huginn status; echo "rc $?"
_huginn_attach_named box one
huginn kill a b; echo "rc $?"
rcc x
ZSH
  O="$(cd "$T/homes" && CLIENT="$CLIENT" PATH="$T/bin:$PATH" "$Z" -f "$T/z.zsh" 2>&1 </dev/null)"
  W="$(head -2 "$LOG")"
  [ "$(cd "$T" && bash -c 'huginn-devices() { printf "<%s>" "$@"; }; eval "${1#*-T nas }"' _ "$W" 2>/dev/null)" = "$(printf '<watch><it'"'"'s "q" $(touch pwned) `x`><><two\nlines><*><!x>')" ] \
    && ok "the words arrive on the server as they were typed" || bad "from zsh: $W"
  grep -q '^rc 7$' <<<"$O" && grep -q '^rc 1$' <<<"$O" && ok "exit codes come back" || bad "zsh exit codes: $O"
  grep -q '^box|.*cc one$' "$LOG" && ok "the desktop's attach reaches its server" || bad "attach from zsh: $(tail -1 "$LOG")"
  grep -q '^mine x$' <<<"$O" && ok "a person's alias stays theirs" || bad "alias in zsh: $O"
fi

[ "$FAIL" = 0 ] || exit 1
