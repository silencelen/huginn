#!/usr/bin/env bash
# test-client-update.sh - `huginn update` in both clients, and what it may put in
# place: a wrong file, an older one, a client that does not start, a git clone, a
# link, a read-only file, a full disk, two at once. Also the two ways across a
# release: the client before this one takes this one, and this one takes a later one.
# And what Tab sends to every version of the server's tools there has been.
#
#   scripts/test-client-update.sh       (CLIENT_DIR=<another client/> to see what it catches there)
# Nothing here reaches the network: GitHub and ssh are stand-ins.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0 N=0
ok()   { N=$((N + 1)); echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }
T="$(mktemp -d)" || exit 1
APPD= MNT=
trap '[ -z "$APPD" ] || kill "$APPD" 2>/dev/null; [ -z "$MNT" ] || umount "$MNT" 2>/dev/null; rm -rf "${T:?}"' EXIT
chmod 755 "$T"; mkdir -p "$T/bin" "$T/gh" "$T/homes"
D="${CLIENT_DIR:-client}"
OLD=376f76eff   # the release before the last line was there: 2.24.0
HAVE_PS=; command -v pwsh >/dev/null 2>&1 && HAVE_PS=1
[ -n "$HAVE_PS" ] || skip "the PowerShell half (no pwsh)"

# The client under test calls itself 2.30.0, so that there is a release on either side of it.
vers() { sed -E "s/^(HUGINN_VERSION=|\\\$script:HUGINN_VERSION = |const VERSION = )'[^']*'/\1'$1'/"; }
vers 2.30.0 < "$D/huginn.sh" > "$T/huginn.sh"; vers 2.30.0 < "$D/huginn.ps1" > "$T/huginn.ps1"
HAVE_OLD=; for f in huginn.sh huginn.ps1 huginn-device; do git show "$OLD:client/$f" > "$T/old.$f" 2>/dev/null && HAVE_OLD=1; done

# GitHub: $GH/<file> is what it gives for client/<file>. SLOW: seconds a download takes.
cat > "$T/bin/curl" <<'STUB'
#!/usr/bin/env bash
url="${!#}" out=
while [ $# -gt 0 ]; do [ "$1" = -o ] && out="$2"; shift; done
case "$url" in
  *api.github.com*) printf '[{"tag_name": "cli-v99.0.0"}]\n' ;;
  *raw.githubusercontent*) if [ -n "${SLOW:-}" ]; then head -c 5000 "$GH/${url##*/}" > "$out"; sleep "$SLOW"; fi
                           cat "$GH/${url##*/}" > "$out" ;;
  *) exit 22 ;;
esac
STUB
printf '#!/bin/sh\nexit 1\n' > "$T/bin/wget"
chmod +x "$T/bin/"*
IWR='function global:Invoke-WebRequest { [CmdletBinding()] param([string]$Uri, [string]$OutFile, [switch]$UseBasicParsing, [int]$TimeoutSec)
  if ($Uri -like "*api.github.com*") { return [pscustomobject]@{ Content = "[{""tag_name"":""cli-v99.0.0""}]" } }
  if ($Uri -like "*raw.githubusercontent*") { if ($env:SLOW) { Start-Sleep $env:SLOW }; Copy-Item (Join-Path $env:GH ($Uri -split "/")[-1]) $OutFile -ErrorAction Stop; return }
  throw "offline" }'
export GH="$T/gh"

home() {   # $1 = the client that is installed there (default: the one under test)
  local h; h="$(mktemp -d "$T/homes/XXXXXX")"; mkdir -p "$h/.huginn" "$h/tmp"
  cp "${1:-$T/huginn.$C}" "$h/.huginn/huginn.$C"; printf '%s' "$h"
}
# Runs $2 with the client of home $1 loaded, in client $C (sh or ps1). OUT and RC.
AS=()
run() {
  if [ "$C" = sh ]; then
    OUT="$(cd "$1" && HOME="$1" TMPDIR="$1/tmp" PATH="$T/bin:/usr/bin:/bin" ${AS[@]+"${AS[@]}"} bash -c '. "$HOME/.huginn/huginn.sh"; '"$2" 2>&1 </dev/null)"; RC=$?
  else
    OUT="$(cd "$1" && HOME="$1" TMPDIR="$1/tmp" PATH="$T/bin:$PATH" ${AS[@]+"${AS[@]}"} pwsh -NoProfile -Command ". '$1/.huginn/huginn.ps1'; $IWR; $2" 2>&1 </dev/null | tr -d '\r')"; RC=$?
  fi
}
f_of() { printf '%s/.huginn/huginn.%s' "$1" "$C"; }
ver_of() { run "$1" 'huginn version'; sed -n 's/.*huginn-cli \([^ ]*\) .*/\1/p' <<<"$OUT"; }
# The update refused: said why ($3), nothing changed, nothing left behind.
refused() {   # $1 = what  $2 = the home  $3 = words that have to be there
  if [ "$RC" != 0 ] && grep -qF -- "$3" <<<"$OUT" && cmp -s "$T/huginn.$C" "$(f_of "$2")" && [ "$(ls -A "$2/.huginn")" = "huginn.$C" ]; then ok "$C: $1"
  else bad "$C: $1: rc $RC, left $(ls -A "$2/.huginn" | tr '\n' ' '), said: $(tail -3 <<<"$OUT")"; fi
}
taken() {   # $1 = what  $2 = the home  $3 = the version that has to answer in a new shell
  local said="$OUT" rc="$RC" v; v="$(ver_of "$2")"
  if [ "$rc" = 0 ] && [ "$v" = "$3" ] && [ -z "$(ls -A "$2/.huginn" | grep -vx "huginn\.$C\(\.bak\)\{0,1\}")" ]; then ok "$C: $1"
  else bad "$C: $1: rc $rc, version '$v', left $(ls -A "$2/.huginn" | tr '\n' ' '), said: $(tail -3 <<<"$said")"; fi
}

for C in sh ps1; do
  [ "$C" = sh ] || [ -n "$HAVE_PS" ] || continue
  F="huginn.$C"
  vers 99.0.0 < "$D/$F" > "$T/later.$C"

  echo "  -- $C: across releases"
  cp "$T/later.$C" "$GH/$F"; H="$(home)"; run "$H" 'huginn update'; taken "a later release is taken" "$H" 99.0.0
  cmp -s "$T/huginn.$C" "$H/.huginn/$F.bak" && ok "$C: and the old one is kept beside it" || bad "$C: no copy of the old client"
  run "$H" 'huginn update'
  grep -q '99.0.0 is current' <<<"$OUT" && cmp -s "$T/huginn.$C" "$H/.huginn/$F.bak" && ok "$C: a second update changes nothing, the copy of the old one included" || bad "$C: a second update: $OUT"
  if [ -n "$HAVE_OLD" ]; then
    H="$(home "$T/old.$F")"; run "$H" 'huginn update'; taken "the client before this one takes this one" "$H" 99.0.0
    run "$H" 'huginn update'; taken "and that one can update" "$H" 99.0.0
    cp "$T/old.$F" "$GH/$F"; H="$(home)"; run "$H" 'huginn update'
    [ "$RC" = 0 ] && cmp -s "$T/huginn.$C" "$(f_of "$H")" && grep -q 'kept 2.30.0' <<<"$OUT" && grep -q 'HUGINN_UPDATE_OLDER' <<<"$OUT" \
      && ok "$C: an older version is not taken, and it says how to" || bad "$C: an older version: rc $RC, $OUT"
    export HUGINN_UPDATE_OLDER=1; run "$H" 'huginn update'; unset HUGINN_UPDATE_OLDER
    taken "an older one a person asks for is, though it has no last line" "$H" 2.24.0
  else skip "$C: across releases (no commit $OLD here)"; fi

  echo "  -- $C: files that are not the client"
  LAST="# end of $F"
  wrong() { H="$(home)"; run "$H" 'huginn update'; refused "$1" "$H" "$2"; }   # what is served, the reason
  : > "$GH/$F";                                                   wrong "an empty answer" "update failed"
  printf '<html><body>Sign in to the network</body></html>\n' > "$GH/$F"; wrong "a page of a network's sign-in" "is not the huginn client"
  printf '"offline"\n%s\n' "$LAST" > "$GH/$F";                    wrong "a file with the last line and no version" "is not the huginn client"
  sed '$d' "$T/later.$C" > "$GH/$F";                              wrong "a file without its last line" "cut short"
  head -c $(( $(wc -c < "$T/later.$C") - 6 )) "$T/later.$C" > "$GH/$F"; wrong "a file that ends inside its last line" "cut short"
  { sed '$d' "$T/later.$C"; echo 'if ('; echo "$LAST"; } > "$GH/$F"; wrong "a file that is no shell" "syntax check"
  { grep -m1 'HUGINN_VERSION = \|^HUGINN_VERSION=' "$T/later.$C"; echo 'function huginn { exit 3; }'; echo "$LAST"; } > "$GH/$F"
  wrong "a client that does not answer" "does not start here"

  echo "  -- $C: where the file is"
  cp "$T/later.$C" "$GH/$F"
  H="$(home)"; mkdir "$H/my"; mv "$H/.huginn/$F" "$H/my/$F"; ln -s "../my/$F" "$H/.huginn/$F"; run "$H" 'huginn update'
  taken "a client that is a link is updated" "$H" 99.0.0
  [ -L "$H/.huginn/$F" ] && cmp -s "$GH/$F" "$H/my/$F" && ok "$C: the link stays, and the file behind it is the new one" || bad "$C: the link: $(ls -l "$H/.huginn" "$H/my")"
  git init -q "$H/my"; cp "$T/huginn.$C" "$H/my/$F"; git -C "$H/my" add "$F"; run "$H" 'huginn update'
  [ "$RC" = 1 ] && cmp -s "$T/huginn.$C" "$H/my/$F" && [ -L "$H/.huginn/$F" ] && grep -q "kept in git.*git -C .*/my pull" <<<"$OUT" \
    && ok "$C: a link into a git clone: neither is touched, and it says where to pull" || bad "$C: a link into a clone: rc $RC $OUT"
  H="$(home)"; git init -q "$H"; run "$H" 'huginn update'; rm -rf "$H/.git"; taken "a home that is a git repository without this file in it is no hindrance" "$H" 99.0.0
  # As somebody who is not root, for whom read-only means something.
  AS=(); [ "$(id -u)" != 0 ] || AS=(setpriv --reuid 65534 --regid 65534 --clear-groups)
  if [ "${#AS[@]}" -gt 0 ] && ! ( cd "$T" && "${AS[@]}" test -r "$T/huginn.sh" ); then skip "$C: read-only files (no other user can reach $T)"; else
    own() { [ "${#AS[@]}" -eq 0 ] || chown -R 65534:65534 "$1"; chmod 755 "$1"; }
    H="$(home)"; own "$H"; run "$H" 'huginn update'; taken "an ordinary user can update" "$H" 99.0.0
    H="$(home)"; own "$H"; chmod 444 "$H/.huginn/$F"; run "$H" 'huginn update'; refused "a read-only client is left alone" "$H" "read-only"
    H="$(home)"; own "$H"; chmod 555 "$H/.huginn"; run "$H" 'huginn update'; refused "so is one in a read-only folder" "$H" "read-only"; chmod 755 "$H/.huginn"
  fi
  AS=()

  echo "  -- $C: a disk that fills up"
  MNT="$T/disk"; mkdir -p "$MNT"
  if mount -t tmpfs -o size=1000k tmpfs "$MNT" 2>/dev/null; then
    H="$(home)"; rm -rf "$H/.huginn"; mkdir "$MNT/h"; ln -s "$MNT/h" "$H/.huginn"; cp "$T/huginn.$C" "$MNT/h/$F"
    B=$(( ($(wc -c < "$T/later.$C") + 4095) / 4096 * 4 )); FILLED=0; WHOLE=0; SAID=0
    # Free: from less than nothing left to room for the download, the copy and the log.
    for K in 0 8 $((B / 2)) $((B - 8)) $((B + 4)) $((B + B / 2)) $((2 * B - 4)) $((2 * B + 40)); do
      cp "$T/huginn.$C" "$MNT/h/$F"; rm -f "$MNT/h/$F.bak" "$MNT/fill"
      A="$(df -Pk "$MNT" | awk 'NR==2{print $4}')"; dd if=/dev/zero of="$MNT/fill" bs=1024 count=$((A - K)) 2>/dev/null
      run "$H" 'huginn update'; FILLED=$((FILLED + 1))
      if { [ "$RC" = 0 ] && cmp -s "$GH/$F" "$MNT/h/$F"; } || { [ "$RC" = 1 ] && cmp -s "$T/huginn.$C" "$MNT/h/$F"; }; then WHOLE=$((WHOLE + 1)); else bad "$C: with $K KB free: rc $RC, $(wc -c < "$MNT/h/$F") bytes, $OUT"; fi
      [ "$RC" = 0 ] || ! grep -qi 'disk\|space\|download' <<<"$OUT" || SAID=$((SAID + 1))
      [ -z "$(ls -A "$MNT/h" | grep -vx "huginn\.$C\(\.bak\)\{0,1\}")" ] || bad "$C: with $K KB free it left $(ls -A "$MNT/h")"
      [ ! -e "$MNT/h/$F.bak" ] || cmp -s "$T/huginn.$C" "$MNT/h/$F.bak" || bad "$C: with $K KB free the copy of the old one is cut"
    done
    [ "$WHOLE" = "$FILLED" ] && [ "$SAID" -ge 4 ] && cmp -s "$GH/$F" "$MNT/h/$F" && ok "$C: one whole client in place with every amount of room ($FILLED tried), and it says why" || bad "$C: full disk: $WHOLE of $FILLED whole, $SAID said why, the last: $OUT"
    umount "$MNT"
  else skip "$C: a full disk (no tmpfs can be mounted here)"; fi
  MNT=
  if [ "$C" = sh ]; then
    H="$(home)"; run "$H" 'ulimit -f 100; huginn update'; refused "a limit on the size of a file" "$H" "update failed"
  fi

  echo "  -- $C: several at once"
  H="$(home)"; P=(); M=6; [ "$C" = sh ] || M=3
  for i in $(seq $M); do ( SLOW="0.$((i * 2))" ; export SLOW; run "$H" 'huginn update'; [ "$RC" = 0 ] || echo "$OUT" > "$H/tmp/bad.$i" ) & P+=($!); done
  for i in "${P[@]}"; do wait "$i"; done
  B="$(cat "$H/tmp/"bad.* 2>/dev/null)"; RC=0; [ -z "$B" ] || RC=1; OUT="$B"
  taken "$M updates at once: all of them end well, one whole client" "$H" 99.0.0

  echo "  -- $C: the programs it brings"
  if ! command -v node >/dev/null 2>&1; then skip "$C: the runner (no node)"; else
    R=huginn-device; vers 2.30.0 < "$D/$R" > "$T/$R"; vers 99.0.0 < "$D/$R" > "$T/later.$R"
    fetch() { H="$(home)"; [ -z "${3:-}" ] || cp "$T/$R" "$H/.huginn/$R"; run "$H" 'huginn device update'
      if [ -n "$2" ]; then
        [ "$RC" != 0 ] && grep -qF -- "$2" <<<"$OUT" && { [ -z "${3:-}" ] || cmp -s "$T/$R" "$H/.huginn/$R"; } && [ -z "$(ls -A "$H/.huginn" | grep -v "^huginn\.$C\$\|^$R\$")" ] \
          && ok "$C: the runner: $1 is refused" || bad "$C: the runner: $1: rc $RC, $(ls -A "$H/.huginn" | tr '\n' ' '), $OUT"
      else [ "$RC" = 0 ] && cmp -s "$GH/$R" "$H/.huginn/$R" && ok "$C: the runner: $1 is taken" || bad "$C: the runner: $1: rc $RC $OUT"; fi; }
    cp "$T/later.$R" "$GH/$R";                       fetch "a later one" '' had
    sed '$d' "$T/later.$R" > "$GH/$R";               fetch "one without its last line" 'cut short' had
    { sed '/^if (require.main === module)/,$d' "$T/later.$R"; echo "// end of $R"; } > "$GH/$R"; fetch "one that does not answer" 'not all of it' had
    echo '"Access denied"' > "$GH/$R";               fetch "a sentence" 'is not huginn-device' had
    [ -z "$HAVE_OLD" ] || { cp "$T/old.$R" "$GH/$R"; fetch "an older one" 'older' had; fetch "the release before this one, where there was none," ''; }
    # All three programs carry the lines this rule asks for.
    for R in huginn-local huginn-llm-shim huginn-device; do cp "$D/$R" "$GH/$R"; done
    if [ "$C" = sh ]; then CMD='_huginn_local_fetch force'; else CMD='foreach ($f in "huginn-local", "huginn-llm-shim", "huginn-device") { $null = _Huginn-FetchFile -RepoPath "client/$f" -Dest "$HOME/.huginn/$f" -Label x }'; fi
    H="$(home)"; for R in huginn-local huginn-llm-shim huginn-device; do vers 99.0.0 < "$D/$R" > "$GH/$R"; done; run "$H" "$CMD"; K=0
    for R in huginn-local huginn-llm-shim huginn-device; do cmp -s "$GH/$R" "$H/.huginn/$R" && K=$((K + 1)); done
    [ "$K" = 3 ] && ok "$C: all three programs of this tree pass their own rules" || bad "$C: $K of 3 programs came through: $OUT"
  fi
done

echo "  -- sh: the ways to load it"
C=sh; cp "$T/later.sh" "$GH/huginn.sh"
H="$(home)"; OUT="$(cd "$H/.huginn" && HOME="$H" PATH="$T/bin:/usr/bin:/bin" bash -c '. ./huginn.sh; cd /; huginn update' 2>&1 </dev/null)"; RC=$?
taken "loaded by a relative name, then cd" "$H" 99.0.0
H="$(home)"; OUT="$(HOME="$H" PATH="$T/bin:/usr/bin:/bin" bash -c 'shopt -s expand_aliases; . <(cat "$1"); huginn version; shopt expand_aliases; huginn update' _ "$T/huginn.sh" 2>&1 </dev/null)"; RC=$?
grep -q 'huginn-cli 2.30.0' <<<"$OUT" && grep -q 'on$' <<<"$OUT" && ok "sh: from a pipe the client loads too" || bad "sh: from a pipe: $OUT"
taken "and its update goes to the installed file" "$H" 99.0.0
H="$(home)"; OUT="$(HOME="$H" PATH="$T/bin:/usr/bin:/bin" bash -c 'set -euo pipefail; . "$HOME/.huginn/huginn.sh"; huginn update; huginn version; echo ALIVE' 2>&1 </dev/null)"; RC=$?
grep -q ALIVE <<<"$OUT" && taken "in a shell with set -eu" "$H" 99.0.0 || bad "sh: set -eu: $OUT"
[ -x client/huginn.sh ] && [ "$(git ls-files -s client/huginn.sh | cut -c1-6)" = 100755 ] && ok "client/huginn.sh keeps its mode, here and in git" || bad "client/huginn.sh is not 755 (in git: $(git ls-files -s client/huginn.sh | cut -c1-6))"

echo "  -- Tab only reads, on every server there has been"
VERS=(); while IFS= read -r l; do VERS+=("$l"); done < <(for t in huginn-archive huginn-projects huginn-rounds; do git log --format="%h $t" -- "server/bin/$t" 2>/dev/null; done)
# The lines the completers send, out of the two files themselves.
LINES="$(grep -o "_huginn_complete_from \"[^\"]*\"" client/huginn.sh | cut -d'"' -f2 | sort -u)"
[ "$LINES" = "$(grep -o "_Huginn-NamesFrom '[^']*'" client/huginn.ps1 | cut -d"'" -f2 | sort -u)" ] && [ "$(wc -l <<<"$LINES")" = 3 ] \
  && ok "both clients send the same two lines" || bad "the lines differ: $LINES"
if [ "${#VERS[@]}" -lt 5 ] || ! command -v python3 >/dev/null 2>&1; then skip "older tools (${#VERS[@]} versions in this clone, or no python3)"; else
  mkdir -p "$T/srv/bin"; cp -r server/lib "$T/srv/lib"; echo good > "$T/token"
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 -subj /CN=huginn-appd -keyout "$T/key" -out "$T/crt" >/dev/null 2>&1
  cat > "$T/appd.py" <<'PY'
# Answers everything with yes, in TLS and (older tools) without, and notes what was asked.
import json, ssl, sys, threading
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        open(sys.argv[4], "a").write(self.command + " " + self.path + "\n")
        b = json.dumps({"archives": [], "projects": []}).encode()
        self.send_response(200 if self.command == "GET" else 202); self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
    do_POST = do_PATCH = do_PUT = do_DELETE = do_GET
    def log_message(self, *a): pass
tls = HTTPServer(("127.0.0.1", 0), H); plain = HTTPServer(("127.0.0.1", 0), H)
c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(sys.argv[1], sys.argv[2]); tls.socket = c.wrap_socket(tls.socket, server_side=True)
threading.Thread(target=plain.serve_forever, daemon=True).start()
open(sys.argv[3], "w").write("%d %d" % (tls.server_port, plain.server_port)); tls.serve_forever()
PY
  : > "$T/asked"; python3 "$T/appd.py" "$T/crt" "$T/key" "$T/port" "$T/asked" & APPD=$!
  for _ in $(seq 100); do [ -s "$T/port" ] && break; sleep 0.1; done
  read -r TLS PLAIN < "$T/port"
  tool_at() { git show "$1:server/bin/$2" | sed -e "s#https://127\.0\.0\.1:8787#https://127.0.0.1:$TLS#g" -e "s#http://127\.0\.0\.1:8787#http://127.0.0.1:$PLAIN#g" -e "s#/etc/huginn-appd/token#$T/token#g" > "$T/srv/bin/$2"; chmod +x "$T/srv/bin/$2"; }
  send() { HUGINN_APPD_TLS_CERT="$T/crt" PATH="$T/srv/bin:$PATH" bash -c "$1" >/dev/null 2>&1 </dev/null; }
  # First that the stand-in sees a write at all.
  tool_at "$OLD" huginn-archive; send 'huginn-archive --names'
  grep -q '^POST .*--names' "$T/asked" && ok "the older tool does take '--names' alone for a session, and the stand-in sees it" || bad "the stand-in saw nothing: $(cat "$T/asked")"
  : > "$T/asked"; K=0
  for v in "${VERS[@]}"; do
    while IFS= read -r l; do [ "${l%% *}" = "${v#* }" ] || continue; tool_at "${v% *}" "${v#* }"; send "$l"; K=$((K + 1))
      ! grep -v '^GET ' "$T/asked" | grep -q . || { bad "Tab made ${v#* } of ${v% *} send: $(grep -v '^GET ' "$T/asked")"; : > "$T/asked"; }
    done <<<"$LINES"
  done
  grep -q . "$T/asked" && ! grep -qv '^GET ' "$T/asked" && ok "$K older tools: nothing but reading" || bad "older tools ($K): asked $(sort "$T/asked" | uniq -c)"
  # The tools of this tree, and a session that is called list.
  for t in huginn-archive huginn-projects huginn-rounds; do sed -e "s#127\.0\.0\.1:8787#127.0.0.1:$TLS#g" -e "s#/etc/huginn-appd/token#$T/token#g" "server/bin/$t" > "$T/srv/bin/$t"; done
  : > "$T/asked"; while IFS= read -r l; do send "$l"; done <<<"$LINES"; send 'huginn-archive --names'; send 'huginn-archive -x'
  [ "$(sort -u "$T/asked")" = "$(printf 'GET /v1/archive\nGET /v1/projects\nGET /v1/rounds')" ] && ok "this tree's tools the same, and no session's name begins with a dash" || bad "this tree's tools: $(cat "$T/asked")"
  : > "$T/asked"; send 'huginn-archive list'; grep -q '^POST /v1/sessions/list/archive' "$T/asked" && ok "a session called list can still be archived" || bad "archive list: $(cat "$T/asked")"
fi

echo "  $N checks"
[ "$FAIL" = 0 ] || exit 1
