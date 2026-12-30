#!/usr/bin/env bash
# test-client-shells.sh - what both clients do in the shells, windows and servers
# people really have: a zsh, a bash 3.2, a person's own aliases, a window of 40
# columns, no ssh set up, a server older than the client, a word too many.
#
# Run by scripts/test-client.sh; alone it takes about half a minute:
#   scripts/test-client-shells.sh       (CLIENT=<another huginn.sh> to see what it catches there)
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0 N=0
ok()   { N=$((N + 1)); [ -n "${QUIET:-}" ] || echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }
# $1 = what should hold, $2 = the text, then patterns: one starting with ! must not be there.
has() {
  local what="$1" text="$2" p; shift 2
  for p in "$@"; do
    case "$p" in
      '!'*) if grep -qE -- "${p#!}" <<<"$text"; then bad "$what: found '${p#!}' in: $text"; return; fi ;;
      *)    if ! grep -qE -- "$p" <<<"$text"; then bad "$what: no '$p' in: $text"; return; fi ;;
    esac
  done
  ok "$what"
}
PWSH=
T="$(mktemp -d)"; trap '[ -z "$PWSH" ] || echo exit >&7; rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/tools" "$T/home"
# Copies: `huginn update` replaces the file it was loaded from.
cp client/huginn.ps1 "$T/"; cp "${CLIENT:-client/huginn.sh}" "$T/huginn.sh"; SH="$T/huginn.sh" PS="$T/huginn.ps1"
command -v pwsh >/dev/null 2>&1 && PWSH=1

# One ssh for every case. MODE says which server it finds:
#   nohost   no ssh entry for the alias, and the name does not resolve
#   refused  an entry, and a computer that does not answer
#   old      a server without huginn's tools       run  a server with them
#   once     the first try does not connect, the next one does
#   plain    no ssh entry, a name that resolves (hosts file, tailnet), nobody answers
#   offline  no ssh entry, and nothing can be resolved now
cat > "$T/bin/ssh" <<'STUB'
#!/usr/bin/env bash
if [ "$1" = -G ]; then
  case "$MODE" in nohost|plain|offline) plain=1 ;; *) plain= ;; esac
  if [ -n "$plain" ]; then echo "hostname ${2##*@}"; else echo "hostname 192.0.2.5"; fi; exit 0
fi
printf '%s\n' "$*" >> "$LOG"
cmd="${!#}"
case "$cmd" in "echo "*"base64 -d"*) cmd="$(sed -E 's/^echo ([A-Za-z0-9+/=]+).*/\1/' <<<"$cmd" | base64 -d)"; printf 'decoded: %s\n' "$cmd" >> "$LOG" ;; esac
case "$MODE" in
  nohost)  echo "ssh: Could not resolve hostname huginn: Name or service not known" >&2; exit 255 ;;
  offline) echo "ssh: Could not resolve hostname huginn: Temporary failure in name resolution" >&2; exit 255 ;;
  refused|plain) echo "ssh: connect to host 192.0.2.5 port 22: Connection refused" >&2; exit 255 ;;
  once)    [ "$(grep -c . "$LOG")" -gt 1 ] || { echo "ssh: connect to host 192.0.2.5 port 22: Connection refused" >&2; exit 255; }; exit 0 ;;
  old)     PATH=/usr/bin:/bin bash -c "$cmd" ;;
  run)     PATH="$TOOLS:/usr/bin:/bin" bash -c "$cmd" ;;
  *)       exit 0 ;;
esac
STUB
# The host's tmux knows one session, and its tools say how they were called.
printf '#!/usr/bin/env bash\ncase "$1 $*" in\n  "ls "*) echo main; echo build-box ;;\n  *=main*) exit 0 ;;\n  *) echo "can'"'"'t find session: x" >&2; exit 1 ;;\nesac\n' > "$T/tools/tmux"
# An answer of the daemon, by path: what `curl` on the host would print.
printf '#!/usr/bin/env bash\ncat >/dev/null\ncase "$*" in\n  *rename*) printf '"'"'{"error":"tmux: can\\u0027t find session: x"}\\n400'"'"' ;;\n  *) printf '"'"'{"error":"no such session"}\\n404'"'"' ;;\nesac\n' > "$T/tools/curl.answers"
printf '#!/usr/bin/env bash\ncat >/dev/null\nexit 7\n' > "$T/tools/curl.down"
printf '#!/usr/bin/env bash\ncase "$1" in x509) echo KEY ;; *) echo pin ;; esac\n' > "$T/tools/openssl"
for t in huginn-rounds huginn-status huginn-devices huginn-headroom; do printf '#!/usr/bin/env bash\necho "%s ran: $*"\n' "$t" > "$T/tools/$t"; done
printf '#!/usr/bin/env bash\n[ "${2:-}" = --names ] && printf "gate-work\\n\\$(touch pwned)\\n" && exit 0\necho "huginn-projects ran: $*"\n' > "$T/tools/huginn-projects"
printf '#!/usr/bin/env bash\n[ "$*" = "list --names" ] && printf "nightly-scan\\n\\$(touch pwned)\\n" && exit 0\necho "huginn-rounds ran: $*"\n' > "$T/tools/huginn-rounds"
printf '#!/usr/bin/env bash\n[ "$*" = "list --names" ] && printf "old-one\\nx;touch pwned\\n" && exit 0\necho "huginn-archive ran: $*"\n' > "$T/tools/huginn-archive"
printf '#!/bin/sh\nexit 0\n' > "$T/bin/sleep"
chmod +x "$T/bin/"* "$T/tools/"*
export LOG="$T/log" TOOLS="$T/tools" MODE=ok HOME="$T/home"
answers() { cp "$T/tools/curl.$1" "$T/tools/curl"; }   # answers | down
answers answers

# Both clients, the same words: OUT holds what was said, RC the exit code, SENT the ssh calls.
sh_() { : > "$LOG"; OUT="$(PATH="$T/bin:$PATH" bash -c ". '$SH'; $1" 2>&1 </dev/null)"; RC=$?; SENT="$(cat "$LOG")"; }
# One PowerShell for all of them (starting one takes a second): it reads commands
# from a pipe of its own and ends each answer with a line that holds the exit code.
if [ -n "$PWSH" ]; then
  mkfifo "$T/ps.in" "$T/ps.out"
  cat > "$T/serve.ps1" <<PSEOF
. '$PS'
\$in = [IO.StreamReader]::new('$T/ps.in')
while (\$null -ne (\$l = \$in.ReadLine())) {
  \$global:LASTEXITCODE = 0
  try { Invoke-Expression \$l | Out-Default } catch {}
  [Console]::Out.WriteLine("<<END \$LASTEXITCODE>>")
}
PSEOF
  exec 7<>"$T/ps.in" 8<>"$T/ps.out"
  ( cd "$T/home" && PATH="$T/bin:$PATH" exec pwsh -NoProfile -File "$T/serve.ps1" >&8 2>&1 </dev/null 7>&- 8>&- ) &
fi
ps_() {
  local l; : > "$LOG"; OUT='' RC=''
  printf '$env:MODE = "%s"; %s\n' "$MODE" "$1" >&7
  while IFS= read -r -t 60 l <&8; do
    case "$l" in *'<<END '*) RC="${l##*<<END }"; RC="${RC%>>}"; OUT="$OUT${l%<<END*}"; break ;; esac
    OUT="$OUT$l"$'\n'
  done
  OUT="$(tr -d '\r' <<<"$OUT" | sed '/^$/d')"; SENT="$(cat "$LOG")"
}
both() {   # $1 = a function that looks at one client's answer, $2 = the command
  sh_ "$2"; "$1" sh
  [ -z "$PWSH" ] || { ps_ "$2"; "$1" ps1; }
}
[ -n "$PWSH" ] || skip "the PowerShell half (no pwsh)"

echo "  -- zsh"
# There is no zsh here. What bash can show: the file's guard sends a zsh away
# before the first line zsh could not read, and the bash that the zsh function
# starts gets the words as they were typed.
Z="$(bash -c 'unset BASH_VERSION; ZSH_VERSION=5.9; eval() { printf "%s" "$1" > "'"$T"'/zsh.src"; }; . "'"$SH"'"; type huginn >/dev/null 2>&1 && echo LEAKED; printf "%s" "${_HUGINN_FROM_ZSH:-}" > "'"$T"'/from-zsh"; echo END' 2>&1)"
[ "$Z" = END ] && [ -s "$T/zsh.src" ] && [ -s "$T/from-zsh" ] \
  && ok "zsh leaves the file before the bash code, with its own functions defined" || bad "the zsh branch said: $Z"
ZS="$(cat "$T/zsh.src" 2>/dev/null)"
has "the zsh functions start bash, for every name and for the desktop's check" "$ZS" 'function huginn \{' 'function rclaude \{' 'function rcc \{' 'function _huginn_attach_named \{' 'command bash -c' '\$\+functions\[compdef\]' '!mapfile'
FZ="$(cat "$T/from-zsh" 2>/dev/null)"
printf '. "%s"\nhuginn() { printf "<%%s>" "$@"; echo; return 7; }\n' "$SH" > "$T/args.sh"
ZA="$(bash -c "$FZ" huginn "$T/args.sh" -p 'two words' "it's \"q\"" 'ü $HOME `x`' '-n' '' 2>&1)"; ZRC=$?
[ "$ZA" = "<-p><two words><it's \"q\"><ü \$HOME \`x\`><-n><>" ] && [ "$ZRC" = 7 ] \
  && ok "words, quotes, an empty one and the exit code arrive as they were" || bad "from zsh: rc $ZRC, $ZA"
ZA="$(bash -c "$FZ" huginn "$T/gone.sh" ls 2>&1)"; ZRC=$?
[ "$ZRC" != 0 ] && ok "a client file that is gone is a failure, not a silence" || bad "a missing client file: rc $ZRC $ZA"

echo "  -- bash 3.2, a person's own aliases, other languages, strict shells"
BAD4="$(grep -nE '(^|[^#])\b(mapfile|readarray|BASHPID|coproc)\b|\$\{[A-Za-z0-9_@*]+(,,|\^\^|@[A-Z]\})|(declare|local|typeset) -[a-z]*[Agn]|&>>| \|& |printf .?%\(|\$\{![a-z_]+\[@\]' <(awk '/^  eval / { z = 1 } !z { print } /^  .$/ { z = 0 }' client/huginn.sh) | grep -vE '^[0-9]+: *#' || true)"
[ -z "$BAD4" ] && ok "the client uses nothing bash 3.2 (macOS) does not have" || bad "bash 4 only: $BAD4"
AL="$(PATH="$T/bin:$PATH" bash -c 'shopt -s expand_aliases
alias huginn="echo MINE-H" rcc="echo MINE-R" cp="cp -i" mv="mv -i" grep="grep --color=always" ssh="echo NOT-SSH"
. "'"$SH"'"
rcc x
rclaude ls
declare -f huginn | grep -c "cp -i"' 2>&1)"
has "the person's aliases do not break the file, and stay theirs" "$AL" '^MINE-R x$' '!syntax error' '!NOT-SSH' '!^[1-9]'
for L in C C.UTF-8 tr_TR.UTF-8 en_US.UTF-8; do
  for n in 'grüße' 'ärger' $'\xe2\x84\xaa1' 'a b' '-box' "x'y" 'x;id' '' "$(printf 'a\nb')"; do
    : > "$LOG"
    O="$(PATH="$T/bin:$PATH" LC_ALL=$L bash -c '. "$1"; huginn kill "$2"' _ "$SH" "$n" 2>&1)"; R=$?
    [ "$R" = 1 ] && [ ! -s "$LOG" ] || { bad "sh, $L: the name '$n' was not refused (rc $R, sent $(cat "$LOG"))"; continue 2; }
    LC_ALL=C.UTF-8 grep -qaxv '.*' <<<"$O" && { bad "sh, $L: half a letter in: $O"; continue 2; }
  done
  ok "sh, $L: names with umlauts, spaces, quotes and a leading dash are refused, and nothing is sent"
done
[ "$(LC_ALL=tr_TR.UTF-8 bash -c '. "$1"; _huginn_canon_name MAIN_I' _ "$SH" 2>/dev/null)" = main_i ] && ok "capitals fold the same in every language" || bad "canon name"
SU="$(PATH="$T/bin:$PATH" bash -c 'set -eu; . "$1"; huginn ls; huginn solo; huginn; huginn version; echo ALIVE' _ "$SH" 2>&1 </dev/null)"
has "a shell with set -eu can load and use it" "$SU" 'ALIVE' '!unbound'
if [ -n "$PWSH" ]; then
  ps_ '[Threading.Thread]::CurrentThread.CurrentCulture = "tr-TR"; (_Huginn-CanonName "MAIN_I"); foreach ($n in "grüße", ([string][char]0x212A + "1"), "a`n") { if (_Huginn-ValidName $n) { "TOOK $n" } }'
  has "ps1: the same names are refused, in every language" "$OUT" '^main_i$' '!TOOK'
fi

echo "  -- no ssh set up, and links that never were"
c_nohost() { has "$1: no ssh set up is said once, with the way out ($CMD)" "$OUT" 'huginn setup ssh' 'HUGINN_HOST' 'not set up' '!dropped' '!reconnecting' '!never asked'
             [ "$RC" = 255 ] && [ "$(grep -c 'setup ssh' <<<"$OUT")" = 1 ] || bad "$1: $CMD ended with $RC: $OUT"; }
MODE=nohost
for CMD in 'huginn ls' 'huginn rounds' 'huginn projects show x' 'huginn build-box' 'huginn kill x' 'huginn end x'; do both c_nohost "$CMD"; done
sh_ 'HUGINN_HOST=nas huginn ls'; has "sh: a HUGINN_HOST that leads nowhere is named" "$OUT" "HUGINN_HOST.*nas" 'setup ssh'
sh_ 'HUGINN_HOST=alex@192.0.2.9 huginn ls'; has "sh: an address needs no ssh entry" "$OUT" '!setup ssh'
MODE=refused
c_refused() { has "$1: a server that never answered is not a dropped link" "$OUT" 'no connection to huginn' 'giving up' '!dropped' '!setup ssh' '!no longer exists'
              [ "$(grep -c . <<<"$SENT")" = 3 ] || bad "$1: tried $(grep -c . <<<"$SENT") times"; }

both c_refused 'huginn build-box'
c_plain() { has "$1: $MODE: a server known by its plain name is tried again, not called 'not set up'" "$OUT" 'no connection to huginn' 'giving up' '!not set up' '!setup ssh'
            [ "$(grep -c 'cc build-box$' <<<"$SENT")" = 3 ] && [ "$RC" = 255 ] || bad "$1: $MODE: rc $RC, sent $SENT"; }
c_plain1() { has "$1: $MODE: and so for $CMD" "$OUT" '!not set up' '!setup ssh'; [ "$RC" = 255 ] || bad "$1: $MODE: $CMD ended with $RC"; }
for MODE in plain offline; do
  both c_plain 'huginn build-box'
  for CMD in 'huginn ls' 'huginn kill x' 'huginn projects show x'; do both c_plain1 "$CMD"; done
done
MODE=once
c_once() { [ "$RC" = 0 ] && [ "$(grep -c 'cc fresh$' <<<"$SENT")" = 2 ] && ok "$1: the second try asks for the session again, not whether it still exists" || bad "$1: rc $RC sent: $SENT"; }
both c_once 'huginn fresh'

echo "  -- a server older than the client, and one whose daemon is down"
MODE=old
c_old() { has "$1: an older server is told as one ($CMD)" "$OUT" 'this server is older than this client: update it'; [ "$RC" = 127 ] || bad "$1: $CMD on an old server ended with $RC"; }
for CMD in 'huginn status' 'huginn rounds' 'huginn projects show x' 'huginn archive' 'huginn revive x' 'huginn llm hi'; do both c_old "$CMD"; done
MODE=run
c_run() { has "$1: a tool gets its words" "$OUT" 'huginn-devices ran: watch my pc on$'; [ "$RC" = 0 ] || bad "$1: rc $RC"; }
both c_run "huginn devices watch 'my pc' on"
c_gone() { has "$1: a missing session, same words ($CMD)" "$OUT" "huginn: could not $W 'x': no such session\$" '!tmux' '!can.t find'; [ "$RC" = 1 ] || bad "$1: $CMD rc $RC"; }
for A in answers down; do answers $A
  W=kill;   CMD='huginn kill x';     both c_gone "$CMD"
  W=rename; CMD='huginn rename x y'; both c_gone "$CMD"
done
answers answers; W=end; CMD='huginn end x'; both c_gone "$CMD"
answers down
c_down() { has "$1: end says whose daemon is down" "$OUT" 'Huginn on it does not' 'ssh huginn systemctl'; [ "$RC" = 2 ] || bad "$1: end with the daemon down ended with $RC"; }
both c_down 'huginn end main'

echo "  -- a word too many"
MODE=ok
c_extra() { [ "$RC" = 1 ] && [ -z "$SENT" ] && grep -qE "usage: huginn|one session at a time" <<<"$OUT" && ok "$1: $CMD is refused, nothing sent" || bad "$1: $CMD: rc $RC, sent '$SENT', said '$OUT'"; }
for CMD in 'huginn kill a b' 'huginn rename a b c' 'huginn end a --force b' 'huginn list x' 'huginn status x' 'huginn rounds x' 'huginn solo a b' 'huginn attach a b' 'huginn revive a b' 'huginn version x' 'huginn build box'; do both c_extra "$CMD"; done
# HUGINN_UPDATE_HOST: whatever a client without this refusal does, it asks the ssh above, not GitHub.
CMD='huginn update now'; sh_ 'HUGINN_UPDATE_HOST=nowhere huginn update now'; c_extra sh
[ -z "$PWSH" ] || { ps_ '$env:HUGINN_UPDATE_HOST = "nowhere"; huginn update now'; c_extra ps1; ps_ '$env:HUGINN_UPDATE_HOST = $null'; }
c_kill() { has "$1: kill with two names kills neither, and says so" "$OUT" 'one session at a time' "'a'" "'b'"; }
both c_kill 'huginn kill a b'

echo "  -- help <verb>"
c_help() { [ "$(sed '/^$/d' <<<"$OUT")" = "$WANT" ] && [ "$RC" = 0 ] && [ -n "$OUT" ] && ok "$1: huginn help $V is huginn $V --help" || bad "$1: huginn help $V said: $(head -3 <<<"$OUT")"; }
for V in kill st projects; do
  for C in sh_ ps_; do
    [ "$C" = sh_ ] || [ -n "$PWSH" ] || continue
    $C "huginn $V --help"; WANT="$(sed '/^$/d' <<<"$OUT")"; $C "huginn help $V"; c_help "${C%_}"
  done
done
c_nohelp() { has "$1: help for a word that is no verb" "$OUT" "no help for 'nonsense'"; [ "$RC" = 1 ] || bad "$1 rc $RC"; }
both c_nohelp 'huginn help nonsense'

echo "  -- usage asks for a terminal only when it writes to one"
c_usage() { has "$1: usage into a pipe" "$SENT" '^-T .*ccusage daily' '!-tt'; }
both c_usage 'huginn usage'
both c_usage 'huginn usage today'

echo "  -- completion"
: > "$LOG"; MODE=run
cs() { ( cd "$T/home" && PATH="$T/bin:$PATH" bash -c '. "$1"; shift; _huginn_complete_words "$@"' _ "$SH" "$@" ) 2>/dev/null | sort | tr '\n' ' '; }
cp_() { ps_ "try { (TabExpansion2 '$1' ${#1}).CompletionMatches | ForEach-Object ListItemText } catch { 'THREW' }"; printf '%s' "${OUT:+$OUT
}" | sort | tr '\n' ' '; }
comp() {   # $1 = the line as typed (its last word is being completed), then the words wanted
  local line="$1" want got words last; shift
  want="$(printf '%s\n' "$@" | sed '/^$/d' | sort | tr '\n' ' ')"
  read -r -a words <<<"$line"; last=$(( ${#words[@]} - 1 )); [ "${line% }" = "$line" ] || { words+=(''); last=$((last + 1)); }
  got="$(cs "$last" "${words[@]}")"
  [ "$got" = "$want" ] && ok "sh: '$line' offers: ${want:-nothing}" || bad "sh: '$line' offers '$got', not '$want'"
  [ -n "$PWSH" ] || return 0
  got="$(cp_ "$line")"
  # PowerShell itself offers the folder's file names when a completer has nothing.
  [ -n "$want" ] || got="$(sed -E 's/(afile|\.[a-z]+) //g' <<<"$got")"
  [ "$got" = "$want" ] && ok "ps1: '$line' offers: ${want:-nothing}" || bad "ps1: '$line' offers '$got', not '$want'"
}
touch "$T/home/afile"
comp 'huginn cor' core
comp 'huginn core ' install status start pair route update uninstall tray --help
comp 'huginn core route ' add remove pin auto
comp 'huginn desktop u' update uninstall
comp 'huginn devices ' watch --help
comp 'huginn devices watch box ' on off
comp 'huginn setup ' ssh --help
comp 'huginn projects show ' gate-work
comp 'huginn projects end ' gate-work
comp 'huginn projects end gate-work ' --now --keep-sessions
comp 'huginn revive ' old-one
comp 'huginn end b' build-box
comp 'huginn end build-box ' --force
comp 'huginn archive main --' --now
comp 'huginn kill main '
comp 'huginn show b' build-box
comp 'huginn send ' main build-box
comp 'huginn answer build-box '
comp 'huginn show main ' -n --json
comp 'huginn wait main b' build-box
comp 'huginn wait main --' --for --timeout
comp 'huginn wait main --for ' done needs-you any
comp 'huginn ls ' --json --plain
comp 'huginn rounds ' run pause resume --help
comp 'huginn rounds run ' nightly-scan
comp 'huginn rounds pause nightly-scan '
comp 'huginn help kil' kill
comp 'huginn device ' status on off unit update serve --help
[ ! -e "$T/home/pwned" ] && ok "no name from the server was run" || bad "a name from the server was RUN"
mkdir -p "$T/home/.local/bin"; printf '#!/bin/sh\nexit 0\n' > "$T/home/.local/bin/huginn"; chmod +x "$T/home/.local/bin/huginn"
[ "$(cs 2 huginn device '')" = "$(printf '%s\n' --help off on status | sort | tr '\n' ' ')" ] \
  && ok "sh: with huginn core, device offers what it can do" || bad "sh: device with core offers $(cs 2 huginn device '')"
rm -rf "$T/home/.local"

echo "  -- the tools on the server: a daemon that is down, a wrong token, names for completion"
# Copies with another address and another token file: never this machine's daemon.
mkdir -p "$T/host/bin"; cp -r server/lib "$T/host/lib"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 -subj /CN=huginn-appd \
  -keyout "$T/host/key" -out "$T/host/crt" >/dev/null 2>&1
cat > "$T/host/appd.py" <<'PY'
import json, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
ANS = {"/v1/rounds": {"rounds": []}, "/v1/devices": {"devices": []}, "/v1/headroom": {},
       "/v1/archive": {"archives": [{"id": "1", "tmuxName": "old-one"}, {"id": "2", "tmuxName": "old-one"},
                                    {"id": "3", "tmuxName": "x;touch y"}, {"id": "4", "tmuxName": None}]},
       "/v1/projects": {"projects": [{"id": "p1", "name": "gate-work"}, {"id": "p2", "name": "Two words\n$(id)"}]}}
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        good = self.headers.get("authorization") == "Bearer good"
        code, o = (200, ANS.get(self.path, {})) if good else (401, {"error": "unauthorized"})
        b = json.dumps(o).encode()
        self.send_response(code); self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
    do_POST = do_PATCH = do_GET
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", 0), H)
c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(sys.argv[1], sys.argv[2]); srv.socket = c.wrap_socket(srv.socket, server_side=True)
open(sys.argv[3], "w").write(str(srv.server_port)); srv.serve_forever()
PY
python3 "$T/host/appd.py" "$T/host/crt" "$T/host/key" "$T/host/port" & APPD=$!
for _ in $(seq 100); do [ -s "$T/host/port" ] && break; /bin/sleep 0.1; done
for t in rounds devices headroom archive projects llm; do
  sed -e "s#127\.0\.0\.1:8787#127.0.0.1:$(cat "$T/host/port")#g" -e "s#/etc/huginn-appd/token#$T/host/token#g" "server/bin/huginn-$t" > "$T/host/bin/huginn-$t"
done
chmod +x "$T/host/bin/"*
tool() { OUT="$(HUGINN_APPD_TLS_CERT="$T/host/crt" "$T/host/bin/$@" 2>&1 </dev/null)"; RC=$?; }
echo wrong > "$T/host/token"
for t in rounds devices headroom projects archive 'devices watch box on' 'archive list --names' 'archive revive x' 'llm hi'; do
  tool huginn-$t
  has "a wrong token is told as one (huginn-$t)" "$OUT" "refused the server's own token \(HTTP 401\)" '!is not answering'; [ "$RC" = 1 ] || bad "huginn-$t with a wrong token ended with $RC"
done
echo good > "$T/host/token"
tool huginn-rounds; has "rounds with the right token" "$OUT" 'No rounds yet'; tool huginn-devices; has "devices too" "$OUT" 'No other computers yet'
tool huginn-archive list --names; [ "$OUT" = old-one ] && ok "archived names, one to a line, each once, only those that can be typed" || bad "archive --names: $OUT"
tool huginn-projects list --names; [ "$OUT" = gate-work ] && ok "project names the same" || bad "projects list --names: $OUT"
kill "$APPD"; wait "$APPD" 2>/dev/null
for t in rounds devices headroom projects archive 'devices watch box on' 'archive list --names' 'archive revive x' 'llm hi'; do
  tool huginn-$t
  has "a daemon that is down is told as one, and where (huginn-$t)" "$OUT" 'Huginn is not answering on the server' 'on the server: systemctl status huginn-appd'
  [ "$RC" = 2 ] || bad "huginn-$t with the daemon down ended with $RC, not 2"
done
tool huginn-llm --timeout; has "llm --timeout without a value" "$OUT" 'huginn-llm: --timeout needs a value' '!line [0-9]'; [ "$RC" = 1 ] || bad "llm --timeout: rc $RC"
tool huginn-llm --timeout soon hi; has "llm --timeout with a word" "$OUT" '--timeout needs a number of seconds'

echo "  -- desktop uninstall and the huginn:// links"
mkdir -p "$T/home/.config" "$T/home/.local/share/applications"; M="$T/home/.config/mimeapps.list"
printf '[Default Applications]\ntext/html=firefox.desktop\nx-scheme-handler/huginn=huginn-desktop-kt.desktop\n[Added Associations]\nx-scheme-handler/huginn=other.desktop;huginn-desktop-kt.desktop;\n' > "$M"; chmod 600 "$M"
sh_ '_huginn_desktop_uninstall'
[ "$(cat "$M")" = "$(printf '[Default Applications]\ntext/html=firefox.desktop\n[Added Associations]\nx-scheme-handler/huginn=other.desktop;')" ] && [ "$(stat -c %a "$M")" = 600 ] \
  && ok "only our own name leaves mimeapps.list" || bad "mimeapps.list after the uninstall: $(cat "$M") / $OUT"
printf 'x-scheme-handler/huginn=huginn-desktop-kt.desktop\n' > "$T/elsewhere"; ln -sf "$T/elsewhere" "$M"
sh_ '_huginn_desktop_uninstall'; [ -L "$M" ] && grep -q huginn-desktop-kt "$T/elsewhere" && ok "and a link is not written through" || bad "wrote through a link"
rm -f "$M"

echo "  -- in a real terminal"
if ! command -v python3 >/dev/null 2>&1; then skip "terminal checks (no python3)"; else
cat > "$T/term.py" <<'PY'
# Runs a program in a terminal of a given width; prints every line it drew.
import fcntl, os, pty, re, select, struct, sys, termios, time
cols, script, keys = int(sys.argv[1]), sys.argv[2], sys.argv[3:]   # keys: "text the program prints first=>bytes to send|resize:N"
pid, fd = pty.fork()
if pid == 0:
    time.sleep(0.2); os.execvp("bash", ["bash", "--norc", "--noprofile", "-i", "-c", script] if not script.startswith("-") else ["bash", "--norc", "--noprofile", "-i"])
size = lambda c: fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", 24, c, 0, 0))
size(cols); buf = b""; end = time.time() + 25; keys = [k.split("=>", 1) for k in keys]
while time.time() < end:
    r, _, _ = select.select([fd], [], [], 0.2)
    if r:
        try: d = os.read(fd, 65536)
        except OSError: break
        if not d: break
        buf += d
    if keys and re.search(keys[0][0].encode(), buf):
        k = keys.pop(0)[1]
        if k.startswith("resize:"): buf += b"\n<RESIZED>\n"; size(int(k[7:]))
        else: os.write(fd, k.encode().decode("unicode_escape").encode())
sys.stdout.buffer.write(buf)
PY
  # The bar: a slow curl, and every line it draws measured without its colours.
  cat > "$T/bin/curl" <<'STUB'
#!/usr/bin/env bash
while [ $# -gt 0 ]; do [ "$1" = -o ] && out="$2"; shift; done
for i in 1 2 3 4 5; do head -c 12000000 /dev/zero >> "$out"; /bin/sleep 0.25; done
STUB
  chmod +x "$T/bin/curl"
  widest() { python3 -c '
import re, sys
t = sys.stdin.buffer.read().decode("utf-8", "replace")
if "<RESIZED>" in t: t = t.split("<RESIZED>", 1)[1].split("\r", 2)[-1]
t = re.sub(r"\x1b\[[0-9;?]*[A-Za-z]", "", t)
print(max((len(x) for x in re.split(r"[\r\n]", t) if "core" in x), default=0))'; }
  bar() { rm -f "$T/dl"; python3 "$T/term.py" "$1" "export PATH='$T/bin':/usr/bin:/bin LC_ALL=$2 TERM=xterm; . '$SH'; _huginn_ui_download http://x/y '$T/dl' $3 core; echo RC=\$?" ${4:+"$4"} 2>&1; }
  for C in 200 80 60 40 24; do for L in C.UTF-8 C; do
    B="$(bar $C $L 60000000)"; W="$(widest <<<"$B")"
    [ "$W" -gt 0 ] && [ "$W" -lt "$C" ] && grep -q 'RC=0' <<<"$B" && ok "the bar fits $C columns ($L: $W)" || bad "the bar in $C columns ($L) is $W wide"
  done; done
  B="$(bar 80 C.UTF-8 0)"; W="$(widest <<<"$B")"; [ "$W" -gt 0 ] && [ "$W" -lt 80 ] && ok "and without a known size" || bad "the bar without a size is $W wide"
  B="$(bar 120 C.UTF-8 60000000 '[1-9][0-9]%=>resize:50')"; W="$(widest <<<"$B")"; [ "$W" -gt 0 ] && [ "$W" -lt 50 ] && ok "it follows a window made narrower" || bad "after the resize to 50 the bar is $W wide"
  grep -q 'downloading' <<<"$(bar 120 C.UTF-8 60000000)" && ok "a wide window keeps the long form" || bad "no long form at 120"
  S="$(python3 "$T/term.py" 60 "export TERM=xterm; . '$SH'; _huginn_ui_spin core 'fetching the token over ssh and pairing with https://a-long-name.example.net:8787' '$T/spin.log' /bin/sleep 0.5; echo; echo RC=\$?")"
  W="$(widest <<<"$S")"; [ "$W" -gt 0 ] && [ "$W" -lt 60 ] && ok "a long busy line is cut to the window" || bad "the busy line is $W wide in 60 columns"
  # An interactive shell prints its job messages for a background job it started itself.
  J="$(python3 "$T/term.py" 100 - 'bash.*[$#] =>export TERM=xterm PATH='"$T/bin"':/usr/bin:/bin; . '"$SH"'; _huginn_ui_spin core x '"$T/spin.log"' /bin/false; echo RC=$?; _huginn_ui_download http://x/y '"$T/dl2"' 60000000 core; echo RC2=$?\r' 'RC2=0=>exit\r' 2>&1)"
  has "no job messages in the person's shell, and the exit codes hold" "$J" 'RC=1' 'RC2=0' '!\[1\]' '!Done' '!Exit 1'
  # Ctrl-C ends the step, with every program the step started: an interactive shell
  # leaves the command either way, and what it left running went on downloading into a
  # folder that was gone. The job is a function that starts a program, as the fetch is.
  # (Whether the whole update stops: scripts/test-client-shells-attack.sh.)
  mkdir -p "$T/tmpd" "$T/slow"; cat > "$T/slow/curl" <<STUB
#!/usr/bin/env bash
while [ \$# -gt 0 ]; do [ "\$1" = -o ] && out="\$2"; shift; done
[ -z "\${out:-}" ] || head -c 30000000 /dev/zero > "\$out"
echo \$\$ > $T/job.pid; exec /bin/sleep 20
STUB
  # The client sleeps between two frames: once the program runs, that says so.
  printf '#!/bin/sh\n[ ! -s "%s" ] || printf STARTED > /dev/tty\nexec /bin/sleep "$@"\n' "$T/job.pid" > "$T/slow/sleep"
  chmod +x "$T/slow/curl" "$T/slow/sleep"; cat > "$T/ctrlc.sh" <<SHEOF
export TERM=xterm TMPDIR=$T/tmpd PATH=$T/slow:/usr/bin:/bin; . $SH
_huginn_core_platform() { echo linux-x64; }
_huginn_core_release() { printf 'cli-v9.9.9\n{"linux-x64":{"file":"huginn-9-linux-x64","sha256":"%064d","size":60000000}}\n' 0; }
download() { _huginn_core_fetch; echo ON-\$((1+1)); }
job() { curl; echo; }
spin() { _huginn_ui_spin core busy $T/spin.log job; echo ON-\$((1+1)); }
through() { _huginn_ui_spin --finish core busy $T/spin.log /bin/sh -c 'echo \$\$ > $T/job.pid; trap "echo CUT > $T/through; exit" INT TERM; /bin/sleep 1.5; echo WHOLE > $T/through'; echo ON-\$((1+1)); }
SHEOF
  for W in download spin; do
    rm -f "$T/job.pid"
    J="$(python3 "$T/term.py" 100 - 'bash.*[$#] =>. '"$T/ctrlc.sh; $W"'\r' 'core   .*STARTED=>\x03' '(?s)core  .*bash-[^\r\n]*[$#] =>/bin/sleep 0.5; kill -0 $(cat '"$T/job.pid"') && echo RUNS-$((1+1)); echo ALIVE-$((4+4))\r' 'ALIVE-8=>exit\r' 2>&1)"
    has "Ctrl-C during a $W stops all of it, and the shell lives on" "$J" 'ALIVE-8' '!ON-2'
    # Asked in that terminal: when it closes, the system ends what is left in it.
    [ -s "$T/job.pid" ] && ! grep -q 'RUNS-2' <<<"$J" && ok "and the program it had started ends too" || bad "Ctrl-C during a $W left its program running (pid $(cat "$T/job.pid" 2>/dev/null || echo none))"
    [ -z "$(ls -A "$T/tmpd")" ] && ok "and leaves nothing in the temp folder" || bad "Ctrl-C during a $W left: $(ls -A "$T/tmpd")"
  done
  # A step that must not be cut off: Ctrl-C, twice even, waits for its end and stops there.
  rm -f "$T/job.pid"
  J="$(python3 "$T/term.py" 100 - 'bash.*[$#] =>. '"$T/ctrlc.sh; through"'\r' 'core   .*STARTED=>\x03' 'after this=>\x03' '(?s)after this.*bash-[^\r\n]*[$#] =>echo ALIVE-$((4+4))\r' 'ALIVE-8=>exit\r' 2>&1)"
  has "a step that has to finish is waited for, and then all of it stops" "$J" 'it stops after this' 'ALIVE-8' '!ON-2'
  [ "$(cat "$T/through" 2>/dev/null)" = WHOLE ] && ok "and it did finish" || bad "the step was cut off: $(cat "$T/through" 2>/dev/null)"
  # Ctrl-C in the wait between two tries. sleep is the real one here.
  rm -f "$T/bin/sleep"; export MODE=refused
  CC="$(python3 "$T/term.py" 100 - 'bash.*[$#] =>trap "echo MY-TRAP" USR1; export PATH='"$T/bin"':/usr/bin:/bin; . '"$SH"'; huginn build-box; echo ON-$((1+1))\r' 'trying again=>\x03' '\x1b\[23;0t=>echo RC=$?; trap -p INT; echo STILL-HERE\r' 'STILL-HERE\r\n=>exit\r' 2>&1)"
  CCV="$(cat -v <<<"$CC")"
  has "Ctrl-C in the wait puts the terminal's title back, and the shell lives on" "$CCV" '\^\[\[22;0t' '\^\[\[23;0t' '^STILL-HERE' '!trap --' '!ON-2'
  U="$(: > "$LOG"; MODE=ok python3 "$T/term.py" 100 "export PATH='$T/bin':/usr/bin:/bin; . '$SH'; huginn usage" >/dev/null; cat "$LOG")"
  has "usage on a terminal asks for one" "$U" '^-tt .*ccusage daily'
fi

echo "  $N checks"
[ "$FAIL" = 0 ] || exit 1
