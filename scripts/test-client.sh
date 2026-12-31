#!/usr/bin/env bash
# test-client.sh — gates for the CLI core (client/huginn.sh + client/huginn.ps1).
#
# WHY THIS EXISTS: the core was the only component with no release script and no
# gates, which is exactly how it drifted — huginn.sh reached 0.8.0 while huginn.ps1
# sat at 0.7.1 with the `end` verb missing, and a deny-list bug shipped to every
# device that ran `huginn update` because nothing ever asserted what the client
# actually sends. These checks are cheap; run them before cutting a core release.
#
# The PowerShell checks need `pwsh` (installed at /opt/microsoft/powershell/7 on
# huginn, 2026-08-14). Without it they SKIP LOUDLY rather than passing silently —
# a skipped check must never look like a green one.
#
# Usage: scripts/test-client.sh
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1

FAIL=0
ok()   { echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }

# ⚠ ONE EXIT TRAP, AND ONE ONLY. `trap ... EXIT` REPLACES the previous handler,
# so a lane that sets its own silently un-registers everybody else's — which is
# how this script used to leave its stub daemons running after a Ctrl-C and
# poison the NEXT run (see the port note below). Lanes register here instead.
STUB_PIDS=()
STUB_DIRS=()
# Private tmux SOCKETS (tmux -L <name>), never the operator's default one: the
# projects-lifecycle lane stands a real daemon up and it makes real sessions.
STUB_TMUX=()
_cleanup() {
  local p d t
  for p in ${STUB_PIDS[@]+"${STUB_PIDS[@]}"}; do [ -n "$p" ] && kill "$p" 2>/dev/null; done
  # kill-server, then the socket FILE: an exited server leaves a 0-byte socket
  # behind, and /tmp/tmux-<uid>/ is already a graveyard of them from every suite
  # in this repo. A gate that adds one per run is a gate nobody wants to run.
  for t in ${STUB_TMUX[@]+"${STUB_TMUX[@]}"}; do
    [ -n "$t" ] || continue
    tmux -L "$t" kill-server 2>/dev/null
    rm -f "${TMUX_TMPDIR:-/tmp}/tmux-$(id -u)/$t" 2>/dev/null
  done
  for d in ${STUB_DIRS[@]+"${STUB_DIRS[@]}"}; do [ -n "$d" ] && rm -rf "$d"; done
  return 0
}
trap _cleanup EXIT

# ⚠ EVERY STUB DAEMON BINDS PORT 0, AND READS THE PORT BACK. A stub pinned to a
# hardcoded port does not fail when something else already holds it: python dies
# EADDRINUSE into /dev/null and the lane then runs against the SQUATTER. What
# that costs depends on who is squatting — a token-guarded listener turns the
# headroom lane into the false `headroom on a 404 said: … (HTTP 401)` and fails
# the whole gate; a 404-ing listener leaves it GREEN with our own stub never
# bound, which is worse. And the commonest squatter is this script: an
# interrupted run used to orphan its own stub (no EXIT trap, above).
#
# So the kernel picks the port, the stub writes it to a file, and the lane
# reads it — a port nobody else can be holding, and a file that PROVES our stub
# is the thing being talked to. An explicit port may still be requested (the
# HUGINN_TEST_* overrides below) for anyone debugging against a fixed address.
STUB_DIR=$(mktemp -d); STUB_DIRS+=("$STUB_DIR")
# ⚠ AND EVERY STUB THAT STANDS IN FOR appd SPEAKS TLS WITH ONE SCRATCH KEY PAIR.
# The host tools and the clients' host-side command pin appd's own certificate
# before the token goes anywhere, so a stub is only reachable with the
# certificate it serves, and each call that should reach it is TOLD that
# certificate (HUGINN_APPD_TLS_CERT="$STUB_CERT", per call: exported for the
# whole run it would also reach the real daemons the projects-live and [7/8]
# lanes start, which read the same variable). Nothing here pins, or reaches,
# this host's own daemon.
STUB_CERT="$STUB_DIR/appd.crt" STUB_KEY="$STUB_DIR/appd.key"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 -subj /CN=huginn-appd \
  -keyout "$STUB_KEY" -out "$STUB_CERT" >/dev/null 2>&1 || STUB_CERT=
export STUB_CERT STUB_KEY
stub_port () {    # $1 = the port file a stub was told to write; prints the port
  local pf="$1" _
  for _ in $(seq 1 60); do
    [ -s "$pf" ] && { tr -d '[:space:]' < "$pf"; return 0; }
    sleep 0.1
  done
  return 1
}

echo "[1/8] syntax"
bash -n client/huginn.sh && ok "huginn.sh parses" || bad "huginn.sh does not parse"
if command -v pwsh >/dev/null 2>&1; then
  if pwsh -NoProfile -Command '
      $e=$null; $t=$null
      [System.Management.Automation.Language.Parser]::ParseFile("client/huginn.ps1",[ref]$t,[ref]$e) | Out-Null
      if ($e.Count) { $e | ForEach-Object { Write-Host "    line $($_.Extent.StartLineNumber): $($_.Message)" }; exit 1 }
      exit 0'; then ok "huginn.ps1 parses"; else bad "huginn.ps1 does not parse"; fi
else
  skip "huginn.ps1 parse (no pwsh)"
fi

echo "[2/8] the two version constants agree with each other and the changelog"
SH_V=$(grep -m1 "^HUGINN_VERSION=" client/huginn.sh | sed "s/.*'\(.*\)'.*/\1/")
PS_V=$(grep -m1 "HUGINN_VERSION = " client/huginn.ps1 | sed "s/.*'\(.*\)'.*/\1/")
CL_V=$(grep -m1 -oE '^## \[[0-9]+\.[0-9]+\.[0-9]+\]' CHANGELOG.md | tr -d '#[] ')
[ -n "$SH_V" ] && [ "$SH_V" = "$PS_V" ] \
  && ok "huginn.sh = huginn.ps1 = $SH_V" \
  || bad "version drift: huginn.sh=$SH_V huginn.ps1=$PS_V"
[ "$SH_V" = "$CL_V" ] \
  && ok "changelog head matches ($CL_V)" \
  || bad "changelog head is $CL_V but the clients say $SH_V — write the notes, or bump"
# The header COMMENT is what `huginn-sync` prints as the mirror's version, so a stale
# one misreports what devices just received. It sat at 0.7.1 through the 0.8.0 cut.
for f in client/huginn.sh client/huginn.ps1; do
  HDR=$(grep -m1 -oE '^# Version: [0-9]+\.[0-9]+\.[0-9]+' "$f" | grep -oE '[0-9]+\.[0-9]+\.[0-9]+')
  [ "$HDR" = "$SH_V" ] && ok "$f header comment says $HDR" \
    || bad "$f header comment says ${HDR:-none}, constant says $SH_V"
done

# `update` overwrites the file that is then loaded into the shell, so its download
# host is a trust root. huginn.sh pinned it in 0.6.1; huginn.ps1 kept using
# $HUGINN_HOST until 0.8.2 — nothing noticed for two minor versions.
echo "[2b/8] both clients pin the update trust root"
for f in client/huginn.sh client/huginn.ps1; do
  grep -q 'HUGINN_UPDATE_HOST' "$f" && ok "$f pins HUGINN_UPDATE_HOST" \
    || bad "$f fetches update code from an unpinned host"
done
grep -q 'scp .*\${H}:' client/huginn.ps1 && bad "huginn.ps1 still scps from \$HUGINN_HOST" \
  || ok "huginn.ps1 does not scp from \$HUGINN_HOST"

echo "[3/8] both clients expose the same verbs (parity by verb)"
# huginn.sh writes cases as alternations (`list|ls)`, `status|st)`), so match the
# verb as a case ALTERNATIVE, not as a bare `verb)`.
for v in end kill archive revive solo rename list status rounds headroom devices device local projects desktop usage update uninstall version help attach console setup doctor skills pair-phone; do
  # Match the DISPATCH, not a mention: huginn.ps1 lists every verb in its
  # completion array too, so grepping "'$v'" passes even with the branch deleted
  # (verified by removing the `end` branch: still 2 matches, still green).
  # Scope to the huginn() DISPATCHER. Unscoped, this also matched _huginn_complete's
  # `case "$prev"` labels (kill|end|solo|rename|mv), so a whole verb branch could be
  # deleted and the gate stayed green — the same decoy already fixed for the ps1 side.
  a=$(awk '/^huginn\(\) \{/,/^\}/' client/huginn.sh \
        | grep -cE "^[[:space:]]+([a-z'?/*-]+\|)*$v(\||\))")
  b=$(grep -cE "\\\$args\[0\] -(eq|in) [^;]*'$v'" client/huginn.ps1)
  [ "$a" -gt 0 ] && [ "$b" -gt 0 ] && ok "verb $v" || bad "verb $v missing (sh=$a ps1=$b)"
done

echo "[3c/8] plain huginn: the console in a terminal, attach to main otherwise"
# A stub core that records how it was called (and answers --probe with
# $PROBE_RC), a stub ssh, and a pty from script(1) for the "in a terminal" case.
RT=$(mktemp -d); mkdir -p "$RT/home/.local/bin" "$RT/bin"
cat > "$RT/home/.local/bin/huginn" <<'STUB'
#!/bin/sh
echo "core:$*" >> "$HOME/calls"
[ "$1 $2" = "console --probe" ] && exit "${PROBE_RC:-0}"
exit 0
STUB
printf '#!/bin/sh\necho "ssh:$*" >> "$HOME/calls"\nexit 0\n' > "$RT/bin/ssh"
chmod +x "$RT/home/.local/bin/huginn" "$RT/bin/ssh"
cat > "$RT/run.sh" <<RUN
export HOME="$RT/home" PATH="$RT/bin:\$PATH" TERM=xterm
. "$PWD/client/huginn.sh" >/dev/null 2>&1
huginn
RUN
route() {   # $1 = tty|pipe, then env assignments
  local how="$1"; shift
  : > "$RT/home/calls"
  if [ "$how" = tty ]; then
    env "$@" script -qec "bash $RT/run.sh" /dev/null >/dev/null 2>&1
  else
    env "$@" bash "$RT/run.sh" >/dev/null 2>&1 </dev/null
  fi
  cat "$RT/home/calls"
}
if command -v script >/dev/null 2>&1; then
  C=$(route tty)
  grep -qx 'core:console' <<<"$C" && ! grep -q '^ssh:' <<<"$C" \
    && ok "sh: plain huginn in a terminal opens the console" || bad "sh: plain huginn in a terminal did: $C"
  C=$(route tty HUGINN_CONSOLE=0)
  grep -q '^ssh:.*cc main' <<<"$C" && ! grep -qx 'core:console' <<<"$C" \
    && ok "sh: HUGINN_CONSOLE=0 keeps attach-to-main" || bad "sh: HUGINN_CONSOLE=0 did: $C"
  C=$(route tty PROBE_RC=2)
  grep -q '^ssh:.*cc main' <<<"$C" && ! grep -qx 'core:console' <<<"$C" \
    && ok "sh: a core without the console falls back to main" || bad "sh: old core did: $C"
else
  skip "plain-huginn terminal routing (no script(1))"
fi
C=$(route pipe)
grep -q '^ssh:.*cc main' <<<"$C" && ! grep -qx 'core:console' <<<"$C" \
  && ok "sh: plain huginn piped or scripted attaches to main, as before" || bad "sh: piped plain huginn did: $C"
rm -rf "$RT"

echo "[4/8] what the PowerShell client actually SENDS"
if ! command -v pwsh >/dev/null 2>&1; then
  skip "ps1 behaviour (no pwsh)"
else
  T=$(mktemp -d); STUB_DIRS+=("$T")
  cat > "$T/ssh" <<'STUB'
#!/usr/bin/env bash
dec=""
for a in "$@"; do
  if [[ "$a" == *"base64 -d"* ]]; then
    dec=$(sed -E 's/^echo ([A-Za-z0-9+/=]+).*/\1/' <<<"$a" | base64 -d)
  fi
done
printf '%s' "$dec" >> "$SSH_LOG"
grep -q 'soft-end' <<<"$dec" && echo '{"ok":true,"phrase":"WRAPUP","auto":true}'
exit 0
STUB
  chmod +x "$T/ssh"; export PATH="$T:$PATH"

  emit () { export SSH_LOG="$T/log"; : > "$SSH_LOG"
            pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; $1" >"$T/out" 2>&1
            cat "$SSH_LOG"; }

  # The deny-list must reach claude as ONE argument. Assembled in a remote variable
  # and expanded unquoted it word-splits into `'Bash Edit Write NotebookEdit'` with
  # literal quotes — no valid tool name, nothing denied. That shipped once.
  P=$(emit 'huginn -p "q"')
  grep -q -- "--disallowedTools 'Bash Edit Write NotebookEdit'" <<<"$P" \
    && ok "-p carries a correctly quoted deny-list" \
    || bad "-p deny-list is malformed: $(grep -o -- '--disallowedTools.*' <<<"$P" | head -1)"
  grep -q -- "--allowedTools 'Skill WebFetch WebSearch'" <<<"$P" \
    && ok "-p fallback allow-list is read-only + web + Skill" || bad "-p allow-list wrong"
  grep -q -- "huginn-ask ask" <<<"$P" \
    && ok "-p goes through the server's huginn-ask when it has one" || bad "-p does not try huginn-ask ask"
  grep -q -- "mcp__" <<<"$P" && bad "-p grants an MCP tool of its own" || ok "-p grants no MCP tool of its own"

  Y=$(emit 'huginn -y "q"')
  grep -q -- "--disallowedTools" <<<"$Y" \
    && bad "-y must NOT carry a deny-list" || ok "-y carries no deny-list"
  grep -q -- "--allowedTools 'Skill Bash Read Edit Write Glob Grep WebFetch WebSearch'" <<<"$Y" \
    && ok "-y fallback allow-list may mutate (+ Skill)" || bad "-y allow-list wrong"
  grep -q -- "huginn-ask act" <<<"$Y" \
    && ok "-y goes through the server's huginn-ask when it has one" || bad "-y does not try huginn-ask act"

  E=$(emit 'huginn end testsess')
  grep -q "POST .*/v1/sessions/testsess/soft-end" <<<"$E" \
    && ok "end POSTs soft-end for the canonical name" || bad "end sent: $E"
  grep -q '\$(cat /etc/huginn-appd/token' <<<"$E" \
    && ok "token is read ON THE HOST, never marshalled from the client" || bad "token handling changed"
  grep -q 'curl -K -' <<<"$E" && ! grep -q -- '-H "Authorization' <<<"$E" \
    && ok "the token reaches curl on stdin, never on its command line" || bad "token is on curl's argv: $E"
  grep -q -- '--pinnedpubkey "sha256//$p"' <<<"$E" && grep -q 'https://127.0.0.1:8787/v1/' <<<"$E" \
    && ! grep -q 'http://127.0.0.1:8787' <<<"$E" \
    && ok "and only over https, pinned to the key in appd's own certificate" \
    || bad "ps1: the host-side call is not pinned https: $E"
  grep -q "WRAPUP" "$T/out" \
    && ok "end reports the phrase the daemon returned" || bad "end did not parse the JSON reply"

  K=$(emit 'huginn kill testsess')
  grep -q "DELETE .*/v1/sessions/testsess" <<<"$K" \
    && ok "kill prefers the daemon's DELETE" || bad "kill sent: $K"

  # ⚠ THE INVALID EXAMPLE IS A DOT, NOT A DASH. A dash is legal everywhere in
  # the product (contract 1, and see [5b/8]); it was this gate pinning
  # 'bad-name' as the invalid example that kept the narrow rule alive.
  B=$(pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; huginn end 'bad.name'" 2>&1)
  grep -q "invalid session name" <<<"$B" \
    && ok "ps1: end rejects a dotted name" || bad "ps1: end accepted 'bad.name'"
  D=$(emit 'huginn end build-box')
  grep -q "/v1/sessions/build-box/soft-end" <<<"$D" \
    && ok "ps1: a dashed name reaches the daemon" || bad "ps1: 'build-box' sent: $D"
  DU=$(emit 'huginn end Build_Box')
  grep -q "/v1/sessions/build_box/soft-end" <<<"$DU" \
    && ok "ps1: and it is still case-folded on the way" || bad "ps1: 'Build_Box' sent: $DU"
fi

echo "[4b/8] plain huginn in PowerShell: the console in a terminal, attach to main otherwise"
if ! command -v pwsh >/dev/null 2>&1; then
  skip "ps1 plain-huginn routing (no pwsh)"
else
  PR=$(mktemp -d); mkdir -p "$PR/la/huginn/bin" "$PR/bin"
  cat > "$PR/la/huginn/bin/huginn.exe" <<'STUB'
#!/bin/sh
echo "core:$*" >> "$CALLS"
[ "$1 $2" = "console --probe" ] && exit "${PROBE_RC:-0}"
exit 0
STUB
  printf '#!/bin/sh\necho "ssh:$*" >> "$CALLS"\nexit 0\n' > "$PR/bin/ssh"
  chmod +x "$PR/la/huginn/bin/huginn.exe" "$PR/bin/ssh"
  printf '. %s/client/huginn.ps1\nhuginn\n' "$PWD" > "$PR/run.ps1"
  psroute() {   # $1 = tty|pipe, then env assignments
    local how="$1"; shift
    : > "$PR/calls"
    if [ "$how" = tty ]; then
      env CALLS="$PR/calls" LOCALAPPDATA="$PR/la" PATH="$PR/bin:$PATH" "$@" script -qec "pwsh -NoProfile -File $PR/run.ps1" /dev/null >/dev/null 2>&1
    else
      env CALLS="$PR/calls" LOCALAPPDATA="$PR/la" PATH="$PR/bin:$PATH" "$@" pwsh -NoProfile -File "$PR/run.ps1" >/dev/null 2>&1 </dev/null
    fi
    cat "$PR/calls"
  }
  if command -v script >/dev/null 2>&1; then
    C=$(psroute tty)
    grep -qx 'core:console' <<<"$C" && ! grep -q '^ssh:' <<<"$C" \
      && ok "ps1: plain huginn in a terminal opens the console" || bad "ps1: plain huginn in a terminal did: $C"
    C=$(psroute tty HUGINN_CONSOLE=0)
    grep -q '^ssh:.*cc main' <<<"$C" && ! grep -qx 'core:console' <<<"$C" \
      && ok "ps1: HUGINN_CONSOLE=0 keeps attach-to-main" || bad "ps1: HUGINN_CONSOLE=0 did: $C"
    C=$(psroute tty PROBE_RC=2)
    grep -q '^ssh:.*cc main' <<<"$C" && ! grep -qx 'core:console' <<<"$C" \
      && ok "ps1: a core without the console falls back to main" || bad "ps1: old core did: $C"
  else
    skip "ps1 terminal routing (no script(1))"
  fi
  C=$(psroute pipe)
  grep -q '^ssh:.*cc main' <<<"$C" && ! grep -qx 'core:console' <<<"$C" \
    && ok "ps1: plain huginn redirected attaches to main, as before" || bad "ps1: redirected plain huginn did: $C"
  rm -rf "$PR"
fi

echo "[5/8] what the POSIX client actually SENDS"
# huginn.sh is the client the 0.8.0 deny-list bug actually shipped to, and nothing
# here exercised it — [4/6] drives only huginn.ps1. Same stub-ssh technique; huginn.sh
# passes a plain argv string rather than a base64 payload, so the stub logs argv.
T2=$(mktemp -d)
cat > "$T2/ssh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SSH_LOG"
grep -q 'soft-end' <<<"$*" && echo '{"ok":true,"phrase":"WRAPUP","auto":true}'
exit 0
STUB
chmod +x "$T2/ssh"

semit () { export SSH_LOG="$T2/log"; : > "$SSH_LOG"
           ( export PATH="$T2:$PATH"
             . "$PWD/client/huginn.sh" >/dev/null 2>&1
             eval "$1" ) >"$T2/out" 2>&1
           cat "$SSH_LOG"; }

SP=$(semit 'huginn -p "q"')
grep -q -- "--disallowedTools 'Bash Edit Write NotebookEdit'" <<<"$SP" \
  && ok "sh: -p carries a correctly quoted deny-list" \
  || bad "sh: -p deny-list malformed/missing"
grep -q -- "--allowedTools 'Skill WebFetch WebSearch'" <<<"$SP" \
  && ok "sh: -p allow-list matches the ps1 client" || bad "sh: -p allow-list differs from ps1"
grep -q -- "huginn-ask ask" <<<"$SP" \
  && ok "sh: -p goes through the server's huginn-ask when it has one" || bad "sh: -p does not try huginn-ask ask"

SY=$(semit 'huginn -y "q"')
if grep -q -- "--disallowedTools" <<<"$SY"; then bad "sh: -y must NOT carry a deny-list"; else ok "sh: -y carries no deny-list"; fi

SE=$(semit 'huginn end testsess')
grep -q "soft-end" <<<"$SE" && ok "sh: end reaches the soft-end route" || bad "sh: end sent nothing matching soft-end"
SK=$(semit 'huginn kill testsess')
grep -q "DELETE" <<<"$SK" && ok "sh: kill prefers the daemon DELETE" || bad "sh: kill did not use DELETE"

echo "[5b/8] ONE session-name rule, in all three enforcers"
# ⚠ WHY: the product enforced FOUR different rules, and two of them could mint a
# name this client can never address. The daemon accepts a dash and honours it
# end to end; the desktop dialogs offer one; keyboard-made sessions routinely
# carry one (dev-phonefarm). The CLI and `cc` allowed `^[A-Za-z0-9_]+$`, so
# `huginn build-box` — and solo/kill/end/archive/rename — refused LOCALLY, before
# any network, for a session `huginn ls` had just listed and tab-completion had
# just offered. `huginn revive build-box` was accepted while `huginn archive
# build-box` was not.
#
# The one rule, contract 1 of the edge-hunt: ^[a-z0-9_][a-z0-9_-]{0,49}$,
# case-folded, dots banned everywhere (tmux silently rewrites '.' to '_', so a
# dotted name is a name that comes back different).
SN_OK=$(semit 'huginn end build-box')
grep -q "/v1/sessions/build-box/soft-end" <<<"$SN_OK" \
  && ok "sh: a dashed name reaches the daemon" || bad "sh: 'build-box' sent: $SN_OK"
SN_UP=$(semit 'huginn end Build_Box')
grep -q "/v1/sessions/build_box/soft-end" <<<"$SN_UP" \
  && ok "sh: and it is still case-folded on the way" || bad "sh: 'Build_Box' sent: $SN_UP"
SN_DOT=$(semit 'huginn end build.box')
[ -z "$SN_DOT" ] && grep -q "invalid session name" "$T2/out" \
  && ok "sh: a dotted name is refused before it is sent anywhere" \
  || bad "sh: 'build.box' sent: $SN_DOT / said: $(cat "$T2/out")"
SN_FLAG=$(semit 'huginn --hlp')
[ -z "$SN_FLAG" ] && ok "sh: a typo'd flag still cannot spawn a junk session" \
  || bad "sh: '--hlp' sent: $SN_FLAG"
# ⚠ AND THE REFUSAL TELLS THE TWO CAUSES APART. A typo is one thing; a session
# that EXISTS on the host and this client cannot address is another, and saying
# "invalid session name" about a row `huginn ls` just printed sends somebody
# looking for their own mistake. The completion cache is already the live
# `tmux ls` output, so this costs no round trip.
semit '_HUGINN_SESS_CACHE="my box"; huginn end "my box"' >/dev/null
grep -q "exists on the host but this client cannot address it" "$T2/out" \
  && ok "sh: a live-but-unaddressable name says so, not 'invalid'" \
  || bad "sh: an uncompletable live name said: $(cat "$T2/out")"

# `cc` is the server-side backstop and the one the ssh path actually runs.
# Driven with a stub tmux so the check is exercised without creating a session.
CCT=$(mktemp -d); STUB_DIRS+=("$CCT")
printf '#!/usr/bin/env bash\nprintf "%%s\\n" "$*" >> "$CCT_LOG"\nexit 0\n' > "$CCT/tmux"
chmod +x "$CCT/tmux"
cc_try () { CCT_LOG="$CCT/log" PATH="$CCT:$PATH" server/bin/cc "$1" 2>&1; }
: > "$CCT/log"
CC_OK=$(cc_try build-box); CC_RC=$?
[ "$CC_RC" != 2 ] && grep -q 'new-session -A -s build-box' "$CCT/log" \
  && ok "cc: a dashed name is created, not refused with exit 2" \
  || bad "cc: 'build-box' exited $CC_RC, tmux saw: $(cat "$CCT/log")"
: > "$CCT/log"
CC_UP=$(cc_try Build_Box)
grep -q 'new-session -A -s build_box' "$CCT/log" \
  && ok "cc: and it still folds case before tmux sees it" || bad "cc: tmux saw: $(cat "$CCT/log")"
: > "$CCT/log"
cc_try build.box >/dev/null 2>&1; CC_RC=$?
[ "$CC_RC" = 2 ] && [ ! -s "$CCT/log" ] \
  && ok "cc: a dotted name is refused with exit 2 and never reaches tmux" \
  || bad "cc: 'build.box' exited $CC_RC, tmux saw: $(cat "$CCT/log")"

echo "[5b2/8] Alt-o: this session's other clients go, and no session name reaches a shell"
# ⚠ WHY: server/tmux.conf's Alt-o (solo) ran `tmux list-clients -t
# '#{session_name}' ...` through run-shell, with the name spliced in between
# single quotes, so a quote in a session name ended the quoting and the rest of
# the name ran as a shell command in the tmux server. The binding names the
# session by its id now, which tmux makes up. And it must still do what it
# says: the presser stays, the session's other clients go, and a client on
# another session is untouched - which `detach-client -a` would NOT honour (it
# detaches every other client on the server). Driven for real: a private tmux
# server on the tree's tmux.conf, three clients on ptys, Alt-o typed into one.
if ! command -v tmux >/dev/null 2>&1 || ! command -v script >/dev/null 2>&1; then
  skip "Alt-o (needs tmux and script)"
else
  AO=$(mktemp -d); STUB_DIRS+=("$AO"); AOS="huginn-cligate-solo-$$"; STUB_TMUX+=("$AOS")
  # Would end any quoting it is spliced into, and then mark the server.
  AON="solo';tmux set -g @huginn_injected yes;'"
  TERM=xterm tmux -L "$AOS" -f server/tmux.conf new-session -d -s "$AON" 2>/dev/null
  TERM=xterm tmux -L "$AOS" new-session -d -s other 2>/dev/null
  AOID=$(tmux -L "$AOS" list-sessions -F '#{session_id} #{session_name}' 2>/dev/null | awk '$2 != "other" {print $1}')
  AOOT=$(tmux -L "$AOS" list-sessions -F '#{session_id} #{session_name}' 2>/dev/null | awk '$2 == "other" {print $1}')
  if [ -z "$AOID" ] || [ -z "$AOOT" ]; then
    skip "Alt-o (could not start a private tmux server)"
  else
    mkfifo "$AO/k1" "$AO/k2" "$AO/k3"
    aoclients() { tmux -L "$AOS" list-clients -F '#{client_tty} #{session_id}' 2>/dev/null; }
    aowait() { for _ in $(seq 1 50); do [ "$(aoclients | grep -c .)" -ge "$1" ] && return 0; sleep 0.1; done; return 1; }
    # Each client reads its keys from a fifo held open here (closing it ends the
    # client), and they attach one at a time so each is known by its pty: the
    # presser, the other client of its session, and one on another session.
    ( TERM=xterm script -qfc "tmux -L $AOS attach -t '$AOID'" /dev/null < "$AO/k1" > /dev/null 2>&1 & ); exec 7>"$AO/k1"
    aowait 1; AOME=$(aoclients | awk '{print $1}')
    ( TERM=xterm script -qfc "tmux -L $AOS attach -t '$AOID'" /dev/null < "$AO/k2" > /dev/null 2>&1 & ); exec 8>"$AO/k2"
    aowait 2; AOTHEM=$(aoclients | awk -v me="$AOME" '$1 != me {print $1}')
    ( TERM=xterm script -qfc "tmux -L $AOS attach -t '$AOOT'" /dev/null < "$AO/k3" > /dev/null 2>&1 & ); exec 9>"$AO/k3"
    aowait 3; AOOTHER=$(aoclients | awk -v s="$AOOT" '$2 == s {print $1}')
    AOBEFORE=$(aoclients)
    if [ "$(grep -c . <<<"$AOBEFORE")" != 3 ] || [ -z "$AOME" ] || [ -z "$AOTHEM" ] || [ -z "$AOOTHER" ]; then
      skip "Alt-o (three clients did not attach: $(tr '\n' ';' <<<"$AOBEFORE"))"
    else
      printf '\033o' >&7
      for _ in $(seq 1 30); do aoclients | grep -q "^$AOTHEM " || break; sleep 0.1; done
      sleep 0.3
      AOAFTER=$(aoclients)
      AOINJ=$(tmux -L "$AOS" show-options -gqv @huginn_injected 2>/dev/null)
      [ -z "$AOINJ" ] && ok "a quote in a session name stays a name: nothing it carried ran" \
        || bad "Alt-o ran text from the session name as a shell command (@huginn_injected=$AOINJ)"
      grep -q "^$AOME " <<<"$AOAFTER" && ! grep -q "^$AOTHEM " <<<"$AOAFTER" \
        && ok "Alt-o keeps the presser and detaches this session's other client" \
        || bad "Alt-o did not go solo: before [$(tr '\n' ';' <<<"$AOBEFORE")] after [$(tr '\n' ';' <<<"$AOAFTER")]"
      grep -q "^$AOOTHER " <<<"$AOAFTER" \
        && ok "and a client on another session is left alone" \
        || bad "Alt-o detached a client of another session: after [$(tr '\n' ';' <<<"$AOAFTER")]"
    fi
    exec 7>&- 8>&- 9>&-
  fi
  tmux -L "$AOS" kill-server 2>/dev/null
fi

echo "[5c/8] the daemon's own refusal survives the trip home"
# ⚠ WHY: `curl -sf` discards the response body on every HTTP >= 400 and exits 22,
# so four different refusals arrived as ONE exit code and `huginn end` answered
# all of them with "is huginn-appd running? is the session a live Claude pane?" -
# two causes that are both fine when the daemon is saying "answer the waiting
# question first". `huginn kill` was worse: DELETE has no 409 guard, so the
# realistic case is a GLOBAL 401 (rotated or unreadable token) with the daemon
# up, where the bare tmux fallback skipped clearSessionState/registryRemove and
# the killed session came back on the next reboot restore.
#
# Driven against a REAL curl: the stub ssh runs the command the client actually
# composed, with the daemon address and the token PATH rewritten to this lane's
# own stub and a throwaway token file. So this asserts the composed request and
# the reply handling together, not a re-implementation of either. Over TLS, with
# the command told the stub's certificate: it pins appd's own key before it
# sends the token (scripts/test-appd-pin.sh holds that half).
APT=$(mktemp -d); STUB_DIRS+=("$APT")
printf 'gate-token\n' > "$APT/token"
printf '#!/bin/sh\nexit 0\n' > "$APT/systemctl"; chmod +x "$APT/systemctl"
AP_PF="$APT/appd.port"
python3 - "$AP_PF" "${HUGINN_TEST_APPD_PORT:-0}" <<'APSTUB' >/dev/null 2>&1 &
import json, os, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def _send(self, code, obj):
        # Compact, exactly like the daemon's JSON.stringify: the sh client reads
        # `phrase` with sed, and a stub that pretty-printed would test a shape
        # appd never sends.
        b = json.dumps(obj, separators=(",", ":")).encode()
        self.send_response(code); self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_POST(self):
        n = int(self.headers.get("content-length") or 0)
        body = json.loads(self.rfile.read(n) or b"{}") if n else {}
        if self.path.startswith("/v1/sessions/attention/"):
            self._send(409, {"error": "answer the waiting question first, then end the session"})
        elif self.path.startswith("/v1/sessions/shell/"):
            if body.get("force"):
                self._send(200, {"ok": True, "phrase": "WRAPUP", "auto": True})
            else:
                self._send(409, {"error": "no Claude state recorded for this session - it may be a plain shell; pass force to send anyway"})
        else:
            self._send(200, {"ok": True, "phrase": "WRAPUP", "auto": True})
    def do_DELETE(self):
        if self.path.startswith("/v1/sessions/locked"):
            self._send(401, {"error": "unauthorized"})
        else:
            self._send(200, {"ok": True})
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", int(sys.argv[2])), H)
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); tls.load_cert_chain(os.environ["STUB_CERT"], os.environ["STUB_KEY"])
srv.socket = tls.wrap_socket(srv.socket, server_side=True)
with open(sys.argv[1], "w") as fh: fh.write(str(srv.server_port))
srv.serve_forever()
APSTUB
AP_STUB=$!; STUB_PIDS+=("$AP_STUB")
AP_PORT=$(stub_port "$AP_PF")
if [ -z "${AP_PORT:-}" ]; then
  skip "daemon-refusal checks (the stub never bound a port)"
else
  cat > "$APT/ssh" <<'APSSH'
#!/usr/bin/env bash
# What ssh would run on the host: the LAST argument. A base64 payload (the ps1
# client marshals that way) is decoded first.
cmd="${!#}"
case "$cmd" in
  *"base64 -d"*) cmd="$(sed -E 's/^echo ([A-Za-z0-9+/=]+).*/\1/' <<<"$cmd" | base64 -d)" ;;
esac
cmd="${cmd//127.0.0.1:8787/127.0.0.1:$APPD_PORT}"
cmd="${cmd//\/etc\/huginn-appd\/token/$APPD_TOKEN}"
printf '%s\n' "$cmd" >> "$SSH_LOG"
eval "$cmd"
APSSH
  chmod +x "$APT/ssh"
  # `kill` may legitimately fall back to raw tmux, and eval would then run the
  # REAL one. Stubbed, and its invocation is itself an assertion below.
  printf '#!/usr/bin/env bash\nprintf "tmux %%s\\n" "$*" >> "$SSH_LOG"\nexit 0\n' > "$APT/tmux"
  chmod +x "$APT/tmux"
  aemit () {   # $1 = the huginn command; $2 = the daemon port to aim ssh at
    export SSH_LOG="$APT/log" APPD_TOKEN="$APT/token" APPD_PORT="${2:-$AP_PORT}"
    : > "$SSH_LOG"
    ( export PATH="$APT:$PATH" HUGINN_APPD_TLS_CERT="$STUB_CERT"
      . "$PWD/client/huginn.sh" >/dev/null 2>&1
      eval "$1" ) >"$APT/out" 2>&1
    cat "$APT/out"
  }
  AE=$(aemit 'huginn end attention')
  grep -q "answer the waiting question first" <<<"$AE" \
    && ok "sh: end repeats the daemon's 409, not a guess about the daemon being down" \
    || bad "sh: end on a 409 said: $AE"
  grep -q "is huginn-appd running" <<<"$AE" \
    && bad "sh: end still blames the daemon for a refusal it issued itself" \
    || ok "sh: and it no longer names two causes that are both fine"
  AF=$(aemit 'huginn end shell')
  grep -q "plain shell" <<<"$AF" && grep -q -- "--force" <<<"$AF" \
    && ok "sh: the 'pass force' refusal names the flag that answers it" \
    || bad "sh: end on the no-state 409 said: $AF"
  AG=$(aemit 'huginn end shell --force')
  grep -q "WRAPUP" <<<"$AG" \
    && ok "sh: end --force is reachable and carries force to the daemon" \
    || bad "sh: end --force said: $AG"
  AK=$(aemit 'huginn kill locked')
  grep -q "unauthorized" <<<"$AK" \
    && ok "sh: kill on a 401 says what the daemon said" || bad "sh: kill on a 401 said: $AK"
  grep -q '^tmux kill-session' "$APT/log" \
    && bad "sh: kill fell back to raw tmux on an HTTP status - the session returns at reboot" \
    || ok "sh: and it does NOT silently fall back to raw tmux"
  AD=$(aemit 'huginn kill stranded' 1)
  grep -q '^tmux kill-session' "$APT/log" \
    && ok "sh: kill DOES fall back to tmux when nothing answered at all" \
    || bad "sh: kill with no daemon sent: $(cat "$APT/log") / said: $AD"
  if command -v pwsh >/dev/null 2>&1; then
    pemit () { export SSH_LOG="$APT/log" APPD_TOKEN="$APT/token" APPD_PORT="${2:-$AP_PORT}"
               : > "$SSH_LOG"
               PATH="$APT:$PATH" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
                 pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; $1" 2>&1 | tr -d '\r'; }
    PE=$(pemit 'huginn end attention')
    grep -q "answer the waiting question first" <<<"$PE" \
      && ok "ps1: end repeats the daemon's 409 too" || bad "ps1: end on a 409 said: $PE"
    PK=$(pemit 'huginn kill locked')
    grep -q "unauthorized" <<<"$PK" && ! grep -q '^tmux kill-session' "$APT/log" \
      && ok "ps1: kill on a 401 says so and keeps its hands off tmux" \
      || bad "ps1: kill on a 401 said: $PK / tmux saw: $(cat "$APT/log")"
  else
    skip "ps1 daemon-refusal checks (no pwsh)"
  fi
fi

echo "[5d/8] client code comes from the newest release, checked before it is used"
# Client files (the runner, the local-tier manager and shim, the client itself)
# are fetched from the newest cli-v release on GitHub - never from a moving
# branch - and syntax-checked before they replace anything: a 200 can carry a
# proxy's error page. The SSH mirror is a source only when HUGINN_UPDATE_HOST is
# set on purpose; without it there is no silent fallback to another host.
# Stubbed end to end (curl/wget for bash, Invoke-WebRequest for PowerShell), so
# nothing here reaches the network.
FT=$(mktemp -d); STUB_DIRS+=("$FT")
cat > "$FT/curl" <<'CURLSTUB'
#!/usr/bin/env bash
printf 'curl %s\n' "$*" >> "$FETCH_LOG"
out=""; url=""
while [ $# -gt 0 ]; do
  case "$1" in
    -o) out="$2"; shift 2 ;;
    --max-time) shift 2 ;;
    -*) shift ;;
    *) url="$1"; shift ;;
  esac
done
[ "${REL_MODE:-ok}" = down ] && exit 22
case "$url" in
  *api.github.com*) echo '[{"tag_name":"cli-v9.9.8"},{"tag_name":"desktop-v9.9.99"},{"tag_name":"cli-v9.9.10"}]' ;;
  *raw.githubusercontent.com*)
    if [ "${REL_MODE:-ok}" = junk ]; then body='this is ) not javascript'
    else body='if (process.argv[2] === "version") console.log("1.0.0-rel");'; fi
    if [ -n "$out" ]; then printf '%s\n' "$body" > "$out"; else printf '%s\n' "$body"; fi ;;
  *) exit 22 ;;
esac
CURLSTUB
printf '#!/bin/sh\necho "wget $*" >> "$FETCH_LOG"; exit 4\n' > "$FT/wget"
cat > "$FT/scp" <<'SCPSTUB'
#!/usr/bin/env bash
printf 'scp %s\n' "$*" >> "$FETCH_LOG"
[ "${SCP_MODE:-ok}" = fail ] && exit 1
dest="${!#}"
printf 'if (process.argv[2] === "version") console.log("9.9.9-scp");\n' > "$dest"
exit 0
SCPSTUB
chmod +x "$FT/curl" "$FT/wget" "$FT/scp"
# Set out here, not inside the runners: they execute in a command substitution,
# whose exports never reach this shell - and the assertions read the log.
export FETCH_LOG="$FT/log"

sh_fetch_run () {   # $1 = huginn command, $2 = REL_MODE, $3 = HUGINN_UPDATE_HOST, $4 = SCP_MODE
  rm -rf "$FT/shhome"; mkdir -p "$FT/shhome"
  : > "$FETCH_LOG"
  ( export PATH="$FT:$PATH" HOME="$FT/shhome" REL_MODE="$2" SCP_MODE="${4:-ok}"
    if [ -n "${3:-}" ]; then export HUGINN_UPDATE_HOST="$3"; else unset HUGINN_UPDATE_HOST; fi
    . "$PWD/client/huginn.sh" >/dev/null 2>&1
    eval "$1"; echo "RC=$?" ) 2>&1
}
SHO=$(sh_fetch_run 'huginn device update' ok)
grep -q 'raw.githubusercontent.com/silencelen/huginn/cli-v9.9.10/client/huginn-device' "$FETCH_LOG" \
  && ok "sh: the runner comes from the NEWEST cli-v tag (by version, not list order)" \
  || bad "sh: device update fetched: $(cat "$FETCH_LOG")"
grep -q '1.0.0-rel' <<<"$SHO" && ! grep -q '^scp ' "$FETCH_LOG" \
  && ok "sh: and installs it without touching any SSH host" || bad "sh: device update said: $SHO / log: $(cat "$FETCH_LOG")"
grep -q 'contents/client' client/huginn.sh \
  && bad "sh: a fetch still reads the default branch through the contents API" \
  || ok "sh: nothing reads client code from the default branch"
SHJ=$(sh_fetch_run 'huginn device update' junk)
! grep -q '^scp ' "$FETCH_LOG" && grep -q 'newest release' <<<"$SHJ" && grep -q 'RC=1' <<<"$SHJ" \
  && ok "sh: a 200 that is not JavaScript is refused, not installed, and no other host is tried" \
  || bad "sh: device update on a junk body said: $SHJ / log: $(cat "$FETCH_LOG")"
SHM=$(sh_fetch_run 'huginn device update' ok mirrorhost)
grep -q '^scp .*mirrorhost:/usr/local/share/huginn-cli/huginn-device' "$FETCH_LOG" && grep -q '9.9.9-scp' <<<"$SHM" \
  && ! grep -q 'raw.githubusercontent' "$FETCH_LOG" \
  && ok "sh: HUGINN_UPDATE_HOST, set on purpose, is the source instead" \
  || bad "sh: device update with a mirror said: $SHM / log: $(cat "$FETCH_LOG")"
SHB=$(sh_fetch_run 'huginn device update' ok mirrorhost fail)
grep -q 'mirrorhost mirror' <<<"$SHB" && grep -q 'RC=1' <<<"$SHB" \
  && ok "sh: a failing mirror is named, and the command fails" || bad "sh: mirror-failed message was: $SHB"

if ! command -v pwsh >/dev/null 2>&1; then
  skip "ps1 client-fetch checks (no pwsh)"
else
  # PowerShell resolves a FUNCTION before a cmdlet of the same name, so this
  # stands in for the network inside one pwsh invocation.
  PS_IWR='function global:Invoke-WebRequest { [CmdletBinding()] param([string]$Uri, [string]$OutFile, [switch]$UseBasicParsing, [int]$TimeoutSec)
    Add-Content -Path $env:FETCH_LOG -Value "iwr $Uri"
    if ($env:REL_MODE -eq "down") { throw "offline" }
    if ($Uri -like "*api.github.com*") { return [pscustomobject]@{ Content = "[{""tag_name"":""cli-v9.9.8""},{""tag_name"":""cli-v9.9.10""}]" } }
    $body = if ($env:REL_MODE -eq "junk") { "this is ) not javascript" } else { "if (process.argv[2] === ""version"") console.log(""1.0.0-rel"");" }
    Set-Content -Path $OutFile -Value $body -Encoding ascii }'
  fetch_run () {   # $1 = huginn command, $2 = REL_MODE, $3 = HUGINN_UPDATE_HOST, $4 = SCP_MODE
    rm -rf "$FT/home"; mkdir -p "$FT/home"
    : > "$FETCH_LOG"
    HOME="$FT/home" REL_MODE="$2" HUGINN_UPDATE_HOST="${3:-}" SCP_MODE="${4:-ok}" PATH="$FT:$PATH" \
      pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; $PS_IWR; $1" 2>&1 | tr -d '\r'
  }
  FO=$(fetch_run 'huginn device update' ok)
  grep -q 'iwr https://raw.githubusercontent.com/silencelen/huginn/cli-v9.9.10/client/huginn-device' "$FETCH_LOG" \
    && ok "ps1: the runner comes from the NEWEST cli-v tag" || bad "ps1: device update fetched: $(cat "$FETCH_LOG")"
  grep -q '1.0.0-rel' <<<"$FO" && ! grep -q '^scp ' "$FETCH_LOG" \
    && ok "ps1: and installs it without touching any SSH host" || bad "ps1: device update said: $FO"
  # ⚠ READ THROUGH try/catch, NOT OFF THE ERROR RENDERER: PowerShell wraps and
  # colours a terminating error's text; a caller catches it or reads the code.
  FJ=$(fetch_run 'try { huginn device update } catch { Write-Host "REFUSED: $_" }; Write-Host "RC=$LASTEXITCODE"' junk)
  grep -q 'REFUSED:' <<<"$FJ" && grep -q 'not valid JavaScript' <<<"$FJ" && ! grep -q '^scp ' "$FETCH_LOG" \
    && ok "ps1: a 200 that is not JavaScript is refused, and no other host is tried" \
    || bad "ps1: device update on a junk body said: $FJ / log: $(cat "$FETCH_LOG")"
  # AND IT IS A FAILURE: a refusal that leaves $LASTEXITCODE 0 reads as "the
  # runner was installed" to a script or a && chain.
  grep -q 'RC=1' <<<"$FJ" \
    && ok "ps1: and a fetch that installed nothing sets \$LASTEXITCODE" \
    || bad "ps1: refused fetch left: $(grep -o 'RC=[0-9]*' <<<"$FJ")"
  FBU=$(fetch_run 'huginn device update' down >/dev/null 2>&1; echo "exit=$?")
  grep -q 'exit=1' <<<"$FBU" \
    && ok "ps1: and uncaught, the whole pwsh invocation fails" \
    || bad "ps1: an uncaught fetch refusal left pwsh at $FBU"
  FM=$(fetch_run 'huginn device update' ok mirrorhost)
  grep -q '^scp .*mirrorhost:/usr/local/share/huginn-cli/huginn-device' "$FETCH_LOG" && grep -q '9.9.9-scp' <<<"$FM" \
    && ok "ps1: HUGINN_UPDATE_HOST, set on purpose, is the source instead" \
    || bad "ps1: device update with a mirror said: $FM / log: $(cat "$FETCH_LOG")"
  FL=$(fetch_run 'huginn local plan' ok)
  grep -q 'cli-v9.9.10/client/huginn-local' "$FETCH_LOG" \
    && ok "ps1: the local-tier fetch uses the same source" \
    || bad "ps1: local plan fetched: $(cat "$FETCH_LOG") / said: $FL"
  # ⚠ AND THE SOURCE PROPERTY, because the encoding half cannot be run from
  # Linux: `>` is Out-File, whose PS 5.1 default is UTF-16LE + BOM, which node
  # cannot parse. Nothing may redirect into a fetch temp file.
  grep -qE '(gh api|Invoke-WebRequest)[^|]*> *\$tmp' client/huginn.ps1 \
    && bad "ps1: a fetch still redirects with '>' - PS 5.1 writes UTF-16 there" \
    || ok "ps1: no fetch redirects into its temp file with '>'"
  grep -q 'contents/client' client/huginn.ps1 \
    && bad "ps1: a fetch still reads the default branch through the contents API" \
    || ok "ps1: nothing reads client code from the default branch"
fi

echo "[5e/8] the address a device is told to dial is a URL"
# ⚠ WHY: $SSH_CONNECTION's third field is a BARE address, and all four wrapper
# call sites built `--url "http://$srv:8787"` from it. On a machine whose ssh to
# the host landed on IPv6 that is `http://fd00::1:8787` - not a URL - and
# `huginn device on` / `huginn local on` died with the bare "huginn-device:
# Invalid URL" after saveConf() had already PERSISTED it, so a later flagless
# `on` repeated it and `serve` logged "not reaching huginn: Invalid URL -
# retrying in 15s" forever. `huginn local on` reached it only after installing
# the whole model tier.
#
# Bracketing alone is not the fix: appd's resolveBind() takes `tailscale ip -4`
# and this deployment overrides it with 0.0.0.0, so nothing listens on v6 and a
# bracketed URL would only turn a cryptic error into a persisted ECONNREFUSED.
# An IPv4 the host actually holds is preferred, and the bracketed v6 is the last
# answer - correct syntax, honest failure.
UT=$(mktemp -d); STUB_DIRS+=("$UT")
cat > "$UT/ssh" <<'USSH'
#!/usr/bin/env bash
cmd="${!#}"
case "$cmd" in
  *'/etc/huginn-appd/token'*) echo 'gate-token' ;;
  *SSH_CONNECTION*)           echo "$SSHCONN" ;;
  *'ip -4'*)                  [ -n "${HOSTV4:-}" ] && echo "$HOSTV4" ;;
  *'/etc/machine-id'*)        [ -n "${HOSTMID:-}" ] && echo "$HOSTMID" ;;
esac
exit 0
USSH
chmod +x "$UT/ssh"
url_home () {   # a home whose ~/.huginn already holds runners that print argv
  rm -rf "$UT/home"; mkdir -p "$UT/home/.huginn"
  local f
  for f in huginn-device huginn-local huginn-llm-shim; do
    printf 'console.log(process.argv.slice(2).join(" "));\n' > "$UT/home/.huginn/$f"
  done
}
url_sh () {   # $1 = the huginn command, $2 = SSH_CONNECTION, $3 = the host's IPv4,
              # $4 = the host's /etc/machine-id (none when empty)
  url_home
  ( export PATH="$UT:$PATH" HOME="$UT/home" SSHCONN="$2" HOSTV4="${3:-}" HOSTMID="${4:-}"
    export HUGINN_LOCAL_DIR="$UT/home/localdir"
    . "$PWD/client/huginn.sh" >/dev/null 2>&1
    eval "$1" ) 2>&1
}
U6=$(url_sh 'huginn device on' 'fd00::2 5000 fd00::1 22' '10.0.0.5')
grep -q -- '--url https://10.0.0.5:8787' <<<"$U6" \
  && ok "sh: an IPv6 ssh path dials an IPv4 the host actually holds" \
  || bad "sh: device on over IPv6 passed: $U6"
U6B=$(url_sh 'huginn device on' 'fd00::2 5000 fd00::1 22' '')
grep -q -- '--url https://\[fd00::1\]:8787' <<<"$U6B" \
  && ok "sh: and with no IPv4 to be had, the v6 literal is BRACKETED" \
  || bad "sh: device on over IPv6 with no v4 passed: $U6B"
U4=$(url_sh 'huginn device on' '192.168.1.50 5000 192.168.1.20 22' '10.0.0.5')
grep -q -- '--url https://192.168.1.20:8787' <<<"$U4" \
  && ok "sh: an IPv4 ssh path is untouched" || bad "sh: device on over IPv4 passed: $U4"
# ⚠ AND https:// FOR ANY OF THEM (appd 3.11, docs/dev/protocol-tls.md rule 6): the runner
# carries the root-equivalent token, and the address is a LAN/mesh one. Only a
# host PROVED to be this machine gets http://127.0.0.1, because plain HTTP to our
# own loopback never leaves the box.
#
# ⚠ AND A LOOPBACK LINK IS NOT THAT PROOF. A tunnel or proxy that ends on the
# HOST's loopback (a reverse ssh tunnel, cloudflared, sslh) makes sshd report
# 127.0.0.1 as well, and a 127.* answer used to become http://127.0.0.1:8787 on
# the spot: a laptop enrolled at ITS OWN loopback, its runner sending the token
# in cleartext every 15 seconds to whatever bound that port there. So loopback is
# kept only when the host's machine-id is this machine's; the ps1 client, whose
# host is never this machine, never builds a loopback url at all.
if [ -s /etc/machine-id ]; then HEREMID=$(tr -d '[:space:]' < /etc/machine-id); else HEREMID=; fi
# Differs from this machine's in every digit, so it can never match it.
OTHERMID=$(printf '%s' "${HEREMID:-0123456789abcdef0123456789abcdef}" | tr '0-9a-f' '1-9a-f0')
for conn in '127.0.0.1 5000 127.0.0.1 22' '::1 5000 ::1 22'; do
  ULB=$(url_sh 'huginn device on' "$conn" '192.0.2.10' "$OTHERMID")
  grep -q -- '--url https://192.0.2.10:8787' <<<"$ULB" && ! grep -qE '127\.0\.0\.|\[::1\]' <<<"$ULB" \
    && ok "sh: a loopback link ($conn) from ANOTHER machine dials the host's own address" \
    || bad "sh: a loopback link from another machine passed: $ULB"
done
ULB=$(url_sh 'huginn device on' '127.0.0.1 5000 127.0.0.1 22' '192.0.2.10' '')
grep -q -- '--url https://192.0.2.10:8787' <<<"$ULB" \
  && ok "sh: and so does one whose host has no machine-id to compare" || bad "sh: loopback, no host machine-id, passed: $ULB"
ULB=$(url_sh 'huginn device on' '127.0.0.1 5000 127.0.0.1 22' '' "$OTHERMID")
! grep -q '^on ' <<<"$ULB" && grep -q 'say it yourself: huginn device on --url' <<<"$ULB" \
  && ok "sh: and with no address to be had, it refuses and names --url" || bad "sh: loopback, no host v4, said: $ULB"
if [ -n "$HEREMID" ]; then
  for conn in '127.0.0.1 5000 127.0.0.1 22' '::1 5000 ::1 22' ''; do
    ULB=$(url_sh 'huginn device on' "$conn" '192.0.2.10' "$HEREMID")
    grep -q -- '--url http://127.0.0.1:8787' <<<"$ULB" \
      && ok "sh: a host that IS this machine stays http://127.0.0.1 (link: '${conn:-none}')" \
      || bad "sh: same machine, link '${conn:-none}', passed: $ULB"
  done
else
  skip "sh: same-machine loopback (no /etc/machine-id here)"
fi
UL=$(url_sh 'huginn local on' 'fd00::2 5000 fd00::1 22' '10.0.0.5')
grep -q -- '--url https://10.0.0.5:8787' <<<"$UL" \
  && ok "sh: and huginn local on builds the same url" || bad "sh: local on passed: $UL"
if command -v pwsh >/dev/null 2>&1; then
  url_ps () {
    url_home
    HOME="$UT/home" SSHCONN="$2" HOSTV4="${3:-}" HOSTMID="${4:-}" HUGINN_LOCAL_DIR="$UT/home/localdir" \
      PATH="$UT:$PATH" pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; $1" 2>&1 | tr -d '\r'
  }
  P6=$(url_ps 'huginn device on' 'fd00::2 5000 fd00::1 22' '10.0.0.5')
  grep -q -- '--url https://10.0.0.5:8787' <<<"$P6" \
    && ok "ps1: an IPv6 ssh path dials an IPv4 the host actually holds" \
    || bad "ps1: device on over IPv6 passed: $P6"
  P6B=$(url_ps 'huginn device on' 'fd00::2 5000 fd00::1 22' '')
  grep -q -- '--url https://\[fd00::1\]:8787' <<<"$P6B" \
    && ok "ps1: and with no IPv4 to be had, the v6 literal is BRACKETED" \
    || bad "ps1: device on over IPv6 with no v4 passed: $P6B"
  P4=$(url_ps 'huginn device on' '192.168.1.50 5000 192.168.1.20 22' '')
  grep -q -- '--url https://192.168.1.20:8787' <<<"$P4" \
    && ok "ps1: an IPv4 ssh path is untouched" || bad "ps1: device on over IPv4 passed: $P4"
  # Never loopback from this client - not even when the machine-ids match, which
  # only pwsh on Linux could ever see.
  for conn in '127.0.0.1 5000 127.0.0.1 22' '::1 5000 ::1 22' ''; do
    for whose in another this; do
      if [ "$whose" = this ]; then mid="$HEREMID"; else mid="$OTHERMID"; fi
      [ -n "$mid" ] || continue
      PLB=$(url_ps 'huginn device on' "$conn" '192.0.2.10' "$mid")
      grep -q -- '--url https://192.0.2.10:8787' <<<"$PLB" && ! grep -qE '127\.0\.0\.|\[::1\]' <<<"$PLB" \
        && ok "ps1: link '${conn:-none}', $whose machine's id: the host's own address, never loopback" \
        || bad "ps1: link '${conn:-none}', $whose machine's id, passed: $PLB"
    done
  done
  PLB=$(url_ps 'huginn device on' '127.0.0.1 5000 127.0.0.1 22' '' "$OTHERMID")
  ! grep -q '^on ' <<<"$PLB" && grep -q 'say it yourself: huginn device on --url' <<<"$PLB" \
    && ok "ps1: and with no address to be had, it refuses and names --url" || bad "ps1: loopback, no host v4, said: $PLB"
  PL=$(url_ps 'huginn local on' 'fd00::2 5000 fd00::1 22' '10.0.0.5')
  grep -q -- '--url https://10.0.0.5:8787' <<<"$PL" \
    && ok "ps1: and huginn local on builds the same url" || bad "ps1: local on passed: $PL"
else
  skip "ps1 device-url checks (no pwsh)"
fi
# ⚠ AND THE TOKEN THE PS1 WRITES OFF WINDOWS IS OWNER-ONLY. Under pwsh on Linux
# `huginn device on` and `huginn local on` wrote the appd token (root on the
# host) with New-Item/Set-Content at the umask: a 0755 directory and a 0644
# file, readable by every account on the machine, where the bash client makes
# them 0700 and 0600. And `local on` staged it in ~/.huginn at 0644, and left
# it there when the manager never read it. Run at umask 022, as a login is.
if command -v pwsh >/dev/null 2>&1; then
  tok_ps () {   # $1 = the huginn command, $2 = HUGINN_LOCAL_DIR (none when empty); runs in $UT/tcwd
    rm -rf "$UT/thome" "$UT/tcwd"; mkdir -p "$UT/thome/.huginn" "$UT/tcwd"
    local f repo="$PWD"
    for f in huginn-device huginn-local huginn-llm-shim; do
      printf 'console.log(process.argv.slice(2).join(" "));\n' > "$UT/thome/.huginn/$f"
    done
    [ -n "${3:-}" ] && { mkdir -p "$UT/thome/.config/huginn"; printf 'old-token' > "$UT/thome/.config/huginn/appd-token"; chmod 644 "$UT/thome/.config/huginn/appd-token"; }
    ( cd "$UT/tcwd" && umask 022 && export PATH="$UT:$PATH" HOME="$UT/thome" SSHCONN='192.0.2.50 5000 192.0.2.20 22' HOSTV4='' HOSTMID='' \
      && if [ -n "$2" ]; then export HUGINN_LOCAL_DIR="$2"; else unset HUGINN_LOCAL_DIR; fi \
      && pwsh -NoProfile -Command ". $repo/client/huginn.ps1; $1" ) 2>&1 | tr -d '\r'
  }
  mode_of () { stat -c '%a' "$1" 2>/dev/null || echo none; }
  TD_OUT=$(tok_ps 'huginn device on' '')
  TDD="$UT/thome/.config/huginn"
  [ "$(mode_of "$TDD")" = 700 ] && [ "$(mode_of "$TDD/appd-token")" = 600 ] && [ "$(cat "$TDD/appd-token" 2>/dev/null)" = gate-token ] \
    && ok "ps1 off Windows: device on writes the token 0600 in a 0700 directory" \
    || bad "ps1 device on left the token $(mode_of "$TDD/appd-token") in a $(mode_of "$TDD") directory: $TD_OUT"
  tok_ps 'huginn device on' '' old >/dev/null
  [ "$(mode_of "$TDD/appd-token")" = 600 ] && [ "$(mode_of "$TDD")" = 700 ] \
    && ok "ps1 off Windows: and a token an older run left at 0644 is made 0600" \
    || bad "ps1 device on kept an old token at $(mode_of "$TDD/appd-token") in a $(mode_of "$TDD") directory"
  TL_OUT=$(tok_ps 'huginn local on' "$UT/thome/ld")
  TLD="$UT/thome/ld"
  [ "$(mode_of "$TLD")" = 700 ] && [ "$(mode_of "$TLD/device")" = 700 ] && [ "$(mode_of "$TLD/device/appd-token")" = 600 ] \
    && [ "$(cat "$TLD/device/appd-token" 2>/dev/null)" = gate-token ] \
    && ok "ps1 off Windows: local on writes the token 0600 into device/, both directories 0700" \
    || bad "ps1 local on: token $(mode_of "$TLD/device/appd-token"), device/ $(mode_of "$TLD/device"), dir $(mode_of "$TLD"): $TL_OUT"
  STAGES=$(find "$UT/thome" -name '.seed-*' 2>/dev/null)
  [ -z "$STAGES" ] && ok "ps1 off Windows: and no stage copy of the token is left in the profile" \
    || bad "ps1 local on left a stage copy of the token: $(for f in $STAGES; do printf '%s (%s) ' "$f" "$(mode_of "$f")"; done)"
  tok_ps 'huginn local on' '' >/dev/null
  TLH="$UT/thome/.config/huginn-local"
  [ "$(mode_of "$TLH/device/appd-token")" = 600 ] && [ "$(mode_of "$TLH")" = 700 ] && [ -z "$(ls -A "$UT/tcwd")" ] \
    && ok "ps1 off Windows: with no HUGINN_LOCAL_DIR, local on uses ~/.config/huginn-local, never a 'C:\\' path in the cwd" \
    || bad "ps1 local on, default dir: token $(mode_of "$TLH/device/appd-token"); the cwd holds: $(ls -A "$UT/tcwd")"
else
  skip "ps1 token modes off Windows (no pwsh)"
fi
# ⚠ AND THE RUNNER NAMES THE ADDRESS. A bare "Invalid URL" on a machine with
# nobody at it is a message that cannot be acted on - and this one is reached
# AFTER the url has been written to disk.
UD=$(mktemp -d); STUB_DIRS+=("$UD")
UE=$(HUGINN_DEVICE_DIR="$UD" node client/huginn-device on --url 'http://fd00::1:8787' 2>&1)
grep -q 'fd00::1' <<<"$UE" && grep -qi 'bracket' <<<"$UE" \
  && ok "huginn-device names the address it cannot dial, and how to spell it" \
  || bad "huginn-device on a bad url said: $UE"
[ ! -e "$UD/device.json" ] \
  && ok "and it does not persist a url it has just refused" \
  || bad "huginn-device saved an unusable url: $(cat "$UD/device.json")"

echo "[5f/8] --help is one answer, and colour is for a terminal"
# ⚠ WHY: `--help` used to behave FOUR ways across the daemon-backed verbs -
# `projects` and `llm` printed their full help over ssh and exited 0, `headroom`
# printed a one-line usage on stderr and exited 1, and `archive` answered
# "invalid session name '--help'". A person types --help when something has
# already surprised them, and two of those made it look like a second mistake.
# The rule now: that verb's usage, exit 0, ANSWERED LOCALLY - a help that needs
# the network is a help you cannot read on a train.
HT=$(mktemp -d); STUB_DIRS+=("$HT")
cat > "$HT/ssh" <<'HSTUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SSH_LOG"
exit 0
HSTUB
chmod +x "$HT/ssh"
help_sh () {   # $1 = the huginn command; prints stdout, leaves ssh's argv in $HT/log
  export SSH_LOG="$HT/log"; : > "$SSH_LOG"
  ( export PATH="$HT:$PATH"
    . "$PWD/client/huginn.sh" >/dev/null 2>&1
    eval "$1" ) 2>&1
}
for v in archive headroom llm projects device local status revive; do
  OUT=$(help_sh "huginn $v --help"); RC=$?
  SENT=$(cat "$HT/log")
  if [ "$RC" -eq 0 ] && grep -q "huginn $v" <<<"$OUT" && [ -z "$SENT" ]; then
    ok "sh: $v --help answers locally, exit 0"
  else
    bad "sh: $v --help exited $RC, sent '$SENT', said: $(head -1 <<<"$OUT")"
  fi
done
# A typo is still a typo: it must not attach to a session named after it.
OUT=$(help_sh 'huginn nosuchverb --help'); RC=$?
[ "$RC" -ne 0 ] && [ -z "$(cat "$HT/log")" ] \
  && ok "sh: --help on something that is not a verb says so, without an ssh" \
  || bad "sh: 'nosuchverb --help' exited $RC and sent: $(cat "$HT/log")"
if command -v pwsh >/dev/null 2>&1; then
  help_ps () {
    export SSH_LOG="$HT/log"; : > "$SSH_LOG"
    PATH="$HT:$PATH" pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; $1" 2>&1 | tr -d '\r'
  }
  for v in archive headroom llm projects device local status revive; do
    OUT=$(help_ps "huginn $v --help; Write-Host \"RC=\$LASTEXITCODE\"")
    SENT=$(cat "$HT/log")
    if grep -q 'RC=0' <<<"$OUT" && grep -q "huginn $v" <<<"$OUT" && [ -z "$SENT" ]; then
      ok "ps1: $v --help answers locally, exit 0"
    else
      bad "ps1: $v --help sent '$SENT', said: $(head -2 <<<"$OUT")"
    fi
  done
fi
# ⚠ AND THE HOST-SIDE RENDERERS ANSWER IT TOO, before they read the token: a
# person on the host typing `huginn-archive --help` got "'--help' is not a
# session name" at exit 1, and huginn-headroom put its usage on stderr.
for r in huginn-archive huginn-devices huginn-rounds huginn-status; do
  RO=$(server/bin/$r --help 2>/dev/null); RRC=$?
  [ "$RRC" -eq 0 ] && grep -q "$r" <<<"$RO" \
    && ok "$r --help: stdout, exit 0" || bad "$r --help exited $RRC: $RO"
done
RO=$(server/bin/huginn-headroom --help 2>/dev/null); RRC=$?
[ "$RRC" -eq 0 ] && grep -q 'huginn-headroom' <<<"$RO" \
  && ok "huginn-headroom --help: stdout, exit 0" || bad "huginn-headroom --help exited $RRC: $RO"
# ⚠ AND NO LINE OF ITS OWN SOURCE IN IT. The llm help was a line RANGE over the
# file header (`sed -n '2,20p'`), and the header grew, so the help ended with
# `set -u`.
LO=$(server/bin/huginn-llm --help 2>/dev/null)
grep -qE '^(set -u|API=|TOKEN_FILE=)' <<<"$LO" \
  && bad "huginn-llm --help leaks its own source: $(grep -nE '^(set -u|API=|TOKEN_FILE=)' <<<"$LO")" \
  || ok "huginn-llm --help prints its help and none of its source"
# ⚠ AND IN THE RENDERERS' OWN LINE GRAMMAR. The client help fitted 80 columns
# while the host renderers' --help ran to 90, led with an em-dash (PowerShell
# 5.1 prints mojibake) and opened four different ways. Every one now opens
# `(o> huginn - <surface>`, is 7-bit, and stops at column 79.
for r in huginn-archive huginn-devices huginn-rounds huginn-status huginn-llm huginn-headroom huginn-projects huginn-sessions; do
  RO=$(server/bin/$r --help 2>/dev/null)
  RLONG=$(awk 'length($0) > 79' <<<"$RO")
  RHI=$(LC_ALL=C grep -P '[^\x00-\x7F]' <<<"$RO")
  if [ "$(head -1 <<<"$RO")" = "(o> huginn - ${r#huginn-}" ] && [ -z "$(sed -n 2p <<<"$RO")" ] \
     && [ -z "$RLONG" ] && [ -z "$RHI" ]; then
    ok "$r --help: the (o> line, 7-bit, 80 columns"
  else
    bad "$r --help breaks the line grammar: $(head -1 <<<"$RO") | long: $(head -1 <<<"$RLONG") | non-ASCII: $(head -1 <<<"$RHI")"
  fi
done

# ⚠ COLOUR IS FOR A TERMINAL. huginn-status set its ANSI colours
# unconditionally, so `huginn status | cat`, a redirect and $(huginn status) all
# carried ^[[36m - and NO_COLOR, whose whole purpose is this, was never read.
# BOTH halves are asserted: plain in a pipe, and STILL COLOURED on a real tty,
# because "no colour anywhere" would pass the first check and be a different bug.
if ! command -v script >/dev/null 2>&1; then
  skip "huginn-status colour checks (no util-linux script for a pty)"
else
  SC_PIPE=$(server/bin/huginn-status 2>/dev/null | cat)
  grep -q $'\033\[' <<<"$SC_PIPE" \
    && bad "huginn-status emits ANSI with no tty" \
    || ok "huginn-status is plain text when stdout is not a terminal"
  SC_TTY=$(script -qec "$PWD/server/bin/huginn-status" /dev/null 2>/dev/null)
  grep -q $'\033\[' <<<"$SC_TTY" \
    && ok "huginn-status still colours a real terminal" \
    || bad "huginn-status has no colour anywhere - the guard is wrong, not the colour"
  SC_NC=$(NO_COLOR=1 script -qec "$PWD/server/bin/huginn-status" /dev/null 2>/dev/null)
  grep -q $'\033\[' <<<"$SC_NC" \
    && bad "huginn-status ignores NO_COLOR on a terminal" \
    || ok "huginn-status honours NO_COLOR even on a terminal"
fi

echo "[5f2/8] one state table, one help screen, one colour guard, 7-bit clients"
# ⚠ WHY (reskin PR 6): the marks meant different things per renderer (rounds'
# "!!" and "?", archive's ">" for a LIVE session), the two help screens were two
# hand-kept copies that had drifted, and huginn.ps1 coloured lines whatever
# NO_COLOR said. Each of those is now ONE source with generated copies, and these
# fail the moment a copy is edited by hand.
node scripts/gen-state-table.js --check >/dev/null 2>&1 \
  && ok "every state-table reader matches server/lib/state-table.json" \
  || bad "a state-table reader drifted: node scripts/gen-state-table.js"
node scripts/gen-help.js --check >/dev/null 2>&1 \
  && ok "both clients' help bodies match client/help-table.txt" \
  || bad "a client's help body drifted: node scripts/gen-help.js"
ST_MISS=
for r in huginn-rounds huginn-devices huginn-headroom huginn-archive huginn-projects huginn-sessions huginn-claude-title huginn-status; do
  grep -q 'state-table' "server/bin/$r" || ST_MISS="$ST_MISS $r"
done
[ -z "$ST_MISS" ] && ok "every state renderer in server/bin reads the state table" \
  || bad "renderers that do not read the state table:$ST_MISS"
# 7-BIT, in everything the clients PRINT. Windows PowerShell 5.1 reads a BOM-less
# file as the ANSI code page, so one em-dash in a string is three wrong glyphs on
# somebody's screen. Comments may still carry UTF-8 (they are never printed).
for f in client/huginn.sh client/huginn.ps1 client/install.ps1 client/install.sh client/help-table.txt; do
  HI=$(LC_ALL=C grep -nP '[^\x00-\x7F]' "$f" | LC_ALL=C grep -vP '^\d+:\s*#')
  [ -z "$HI" ] && ok "$f prints 7-bit only" || bad "$f prints non-ASCII: $(head -2 <<<"$HI")"
done
HB=$(bash -c 'source client/huginn.sh; huginn help' 2>&1)
LONG=$(awk 'length($0) > 79' <<<"$HB")
[ -z "$LONG" ] && ok "sh: the help screen fits 80 columns" || bad "sh: help lines over 79 columns: $(head -2 <<<"$LONG")"
grep -q 'huginn devices watch' <<<"$HB" && ok "sh: the help lists 'devices watch'" || bad "sh: no 'devices watch' in the help"
# ONE COLOUR GUARD in PowerShell: _Huginn-Say is the only -ForegroundColor.
FG=$(tr -d '\r' < client/huginn.ps1 | grep -v '^\s*#' | grep -c -- '-ForegroundColor')
[ "$FG" = 1 ] && ok "ps1: every coloured line goes through the one guard (_Huginn-Say)" \
  || bad "ps1: $FG -ForegroundColor uses outside comments (expected 1, inside _Huginn-Say)"
if command -v pwsh >/dev/null 2>&1; then
  HP=$(pwsh -NoProfile -Command '. ./client/huginn.ps1; huginn help' 2>&1 | tr -d '\r')
  LONG=$(awk 'length($0) > 79' <<<"$HP")
  [ -z "$LONG" ] && ok "ps1: the help screen fits 80 columns" || bad "ps1: help lines over 79 columns: $(head -2 <<<"$LONG")"
  # The banner, a blank line, then the body - in both clients.
  [ "$(sed -n 6p <<<"$HP")" = "" ] && [ "$(sed -n 6p <<<"$HB")" = "" ] \
    && ok "both: a blank line after the help banner" || bad "a client runs the help body into its banner"
else
  skip "ps1 help width (no pwsh)"
fi
VS=$(bash -c 'source client/huginn.sh; huginn version' 2>&1)
case "$VS" in "(o> huginn-cli "*) ok "sh: the version line leads with the one-row raven" ;; *) bad "sh: version line: $VS" ;; esac

echo "[5g/8] the terminal tab title is PUT BACK, not overwritten"
# ⚠ WHY: the attach ended with `printf '\033]0;%s\007' "${HOSTNAME:-shell}"` -
# it set the title to the HOSTNAME, a string that was very probably never in
# that tab, while the README ("Restored when you leave") and USAGE both promise
# restoration. There is no portable way to ASK a terminal for its title (the
# reply lands on stdin and races the shell), so the terminal is told to remember
# it: CSI 22 t pushes, CSI 23 t pops.
if ! command -v script >/dev/null 2>&1; then
  skip "tab-title checks (no util-linux script for a pty)"
else
  TT=$(mktemp -d); STUB_DIRS+=("$TT")
  printf '#!/usr/bin/env bash\nexit 0\n' > "$TT/ssh"; chmod +x "$TT/ssh"
  TTOUT=$(script -qec "env PATH='$TT:$PATH' bash -c '. $PWD/client/huginn.sh; huginn tabtest'" /dev/null 2>/dev/null | cat -v)
  grep -q '\^\[\[22;0t' <<<"$TTOUT" && grep -q '\^\[\]0;tabtest' <<<"$TTOUT" \
    && ok "sh: the old title is pushed, then the tab is named after the session" \
    || bad "sh: attach wrote: $(tr -d '\r' <<<"$TTOUT" | head -2)"
  grep -q '\^\[\[23;0t' <<<"$TTOUT" \
    && ok "sh: and popped back on the way out" \
    || bad "sh: no title pop on leaving: $(tr -d '\r' <<<"$TTOUT" | head -2)"
  grep -q "\\^\\[\\]0;$(hostname)" <<<"$TTOUT" \
    && bad "sh: the tab was set to the HOSTNAME on the way out again" \
    || ok "sh: and the hostname is not written into somebody's tab"
  # Piped, nothing at all: those escapes in a captured variable are rubbish.
  TTPIPE=$( ( export PATH="$TT:$PATH"; . "$PWD/client/huginn.sh" >/dev/null 2>&1; huginn tabtest ) 2>&1 | cat -v)
  grep -q '\^\[\]0;' <<<"$TTPIPE" \
    && bad "sh: title escapes went into a pipe" \
    || ok "sh: and nothing is written when stdout is not a terminal"
fi

echo "[5h/8] attach <name> attaches, even when the name is a verb"
# ⚠ WHY (desktop breaker, 2026-10-02): `huginn <word>` reads the word as a VERB
# first, and the daemon makes sessions called update, solo, list, uninstall.
# The desktop's "Open in PowerShell" ran `huginn 'update'` for a session named
# update - and replaced the installed client; `solo` evicted every other device
# from main. `huginn attach <name>` is the form that never dispatches, and the
# desktop probes for _huginn_attach_named / _Huginn-AttachNamed to know a CLI
# has it. Driven with a stub ssh that logs argv; HUGINN_NO_RECONNECT keeps the
# attach loop to one try.
AT=$(mktemp -d); STUB_DIRS+=("$AT")
cat > "$AT/ssh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SSH_LOG"
exit 0
STUB
chmod +x "$AT/ssh"
aemit () { export SSH_LOG="$AT/log"; : > "$SSH_LOG"
           # set +u: this script runs under -u and the client does not (its
           # attach reads an optional $3), as no interactive shell does.
           ( set +u; export PATH="$AT:$PATH" HUGINN_NO_RECONNECT=1 HUGINN_NO_TITLE=1
             . "$PWD/client/huginn.sh" >/dev/null 2>&1
             eval "$1" ) >"$AT/out" 2>&1
           cat "$SSH_LOG"; }
for v in update solo list uninstall llm attach main; do
  A=$(aemit "huginn attach $v")
  grep -q -- "-tt .* cc $v\$" <<<"$A" && [ "$(wc -l <<<"$A")" -eq 1 ] \
    && ok "sh: attach $v runs 'cc $v' and nothing else" || bad "sh: attach $v sent: $A / said: $(cat "$AT/out")"
done
A=$(aemit 'huginn attach Build_Box')
grep -q "cc build_box\$" <<<"$A" && ok "sh: attach folds case like every verb" || bad "sh: attach Build_Box sent: $A"
A=$(aemit 'huginn attach bad.name')
[ -z "$A" ] && grep -q "invalid session name" "$AT/out" \
  && ok "sh: attach refuses a dotted name before any network" || bad "sh: attach bad.name sent: $A"
A=$(aemit 'huginn attach')
[ -z "$A" ] && grep -q "usage: huginn attach" "$AT/out" \
  && ok "sh: a bare attach is a usage line, not main" || bad "sh: bare attach sent: $A / said: $(cat "$AT/out")"
( . "$PWD/client/huginn.sh" >/dev/null 2>&1; type _huginn_attach_named >/dev/null 2>&1 ) \
  && ok "sh: _huginn_attach_named exists (the desktop's probe)" || bad "sh: no _huginn_attach_named - the desktop will refuse verb names"
if ! command -v pwsh >/dev/null 2>&1; then
  skip "ps1 attach (no pwsh)"
else
  pattach () { export SSH_LOG="$AT/log"; : > "$SSH_LOG"
               PATH="$AT:$PATH" HUGINN_NO_RECONNECT=1 HUGINN_NO_TITLE=1 \
                 pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; $1" >"$AT/out" 2>&1
               cat "$SSH_LOG"; }
  for v in update solo list uninstall llm attach main; do
    A=$(pattach "huginn attach $v")
    grep -q -- "-tt .* cc $v\$" <<<"$A" && [ "$(wc -l <<<"$A")" -eq 1 ] \
      && ok "ps1: attach $v runs 'cc $v' and nothing else" || bad "ps1: attach $v sent: $A / said: $(cat "$AT/out")"
  done
  A=$(pattach "huginn attach 'bad.name'")
  [ -z "$A" ] && grep -q "invalid session name" "$AT/out" \
    && ok "ps1: attach refuses a dotted name before any network" || bad "ps1: attach bad.name sent: $A"
  A=$(pattach 'huginn attach')
  [ -z "$A" ] && grep -q "usage: huginn attach" "$AT/out" \
    && ok "ps1: a bare attach is a usage line, not main" || bad "ps1: bare attach sent: $A / said: $(cat "$AT/out")"
  pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; if (Get-Command _Huginn-AttachNamed -ErrorAction SilentlyContinue) { exit 0 } else { exit 1 }" >/dev/null 2>&1 \
    && ok "ps1: _Huginn-AttachNamed exists (the desktop's probe)" || bad "ps1: no _Huginn-AttachNamed - the desktop will refuse verb names"
fi

echo "[5i/8] tab completion offers the host's session names, and never runs one"
# ⚠ WHY: the names are `tmux ls` output FROM THE HOST, and anything there that
# runs tmux as the session user can rename a session - a prompt-injected Claude
# session included. tmux rewrites only '.' and ':', and the daemon's name check
# never runs for a session made with tmux directly. The bash completer handed the
# names to `compgen -W`, which EXPANDS its word list, so a session called
# `$(...)` ran that command on this machine at the first Tab after `huginn ` or
# `huginn kill `. The PowerShell completer inserted them unquoted, so `x;<code>`
# ran on Enter. Both now offer only names the session-name rule accepts; bash
# matches them by plain prefix and PowerShell inserts them single-quoted.
#
# What is asserted is what completion offers BEYOND what it offers with no
# sessions at all, so the verb list is not copied here to drift.
CT=$(mktemp -d); STUB_DIRS+=("$CT"); mkdir -p "$CT/cwd"
CMARK="$CT/pwned-$RANDOM$RANDOM"
cat > "$CT/ssh" <<'STUB'
#!/usr/bin/env bash
case "${!#}" in *'tmux ls'*) [ -n "${SESSIONS:-}" ] && printf '%s\n' "$SESSIONS" ;; esac
exit 0
STUB
chmod +x "$CT/ssh"
CHOSTILE="main
build-box
\$(touch $CMARK)
\`touch $CMARK\`
x;touch $CMARK
x;Write-Host pwned
\$((6*7))"
comp_sh () {   # $1 = what the host's tmux ls prints, $2 = COMP_CWORD, then COMP_WORDS
  local sess="$1"; shift
  ( set +u; export PATH="$CT:$PATH" SESSIONS="$sess"
    . "$PWD/client/huginn.sh" >/dev/null 2>&1
    COMP_CWORD="$1"; shift; COMP_WORDS=("$@")
    _huginn_complete >/dev/null 2>&1
    [ "${#COMPREPLY[@]}" -gt 0 ] && printf '%s\n' "${COMPREPLY[@]}" ) | LC_ALL=C sort -u
}
beyond () { LC_ALL=C comm -13 <(printf '%s\n' "$1") <(printf '%s\n' "$2") | tr '\n' ' ' | sed 's/ $//'; }
for v in '' attach kill end archive solo rename mv; do
  rm -f "$CMARK"
  if [ -z "$v" ]; then w=(1 huginn ''); else w=(2 huginn "$v" ''); fi
  got=$(comp_sh "$CHOSTILE" "${w[@]}")
  extra=$(beyond "$(comp_sh '' "${w[@]}")" "$got")
  if [ -e "$CMARK" ]; then bad "sh: 'huginn${v:+ $v} <Tab>' RAN a session name as code on this machine"
  elif [ "$extra" = "build-box main" ]; then ok "sh: 'huginn${v:+ $v} <Tab>' offers the two real names and runs nothing"
  else bad "sh: 'huginn${v:+ $v} <Tab>' offered beyond the verbs: $extra"; fi
done
got=$(comp_sh "$CHOSTILE" 2 huginn kill b)
[ "$got" = build-box ] && ok "sh: a prefix still narrows the names" || bad "sh: 'huginn kill b<Tab>' offered: $got"
got=$(comp_sh "$CHOSTILE" 1 huginn x)
[ -z "$got" ] && ok "sh: a name the rule refuses is never offered, even on its own prefix" \
  || bad "sh: 'huginn x<Tab>' offered: $(tr '\n' ' ' <<<"$got")"
if ! command -v pwsh >/dev/null 2>&1; then
  skip "ps1 completion (no pwsh)"
else
  # Driven through TabExpansion2, which is what the prompt itself calls. Each row:
  # the input, a CompletionText it offered, and whether that text - put on the
  # line where the prompt would put it - parses as ONE inert argument (a string
  # constant or a -flag naming itself) rather than as anything that evaluates.
  cat > "$CT/comp.ps1" <<'PS'
param([string]$Client)
. $Client
$L = [System.Management.Automation.Language.Parser]
foreach ($in in @('huginn ', 'huginn attach ', 'huginn kill ', 'huginn end ', 'huginn archive ',
                  'huginn solo ', 'huginn rename ', 'huginn mv ', 'huginn kill b', 'huginn x')) {
  $r = TabExpansion2 -inputScript $in -cursorColumn $in.Length
  foreach ($m in $r.CompletionMatches) {
    $line = $in.Substring(0, $r.ReplacementIndex) + $m.CompletionText
    $t = $null; $e = $null
    $ast = $L::ParseInput($line, [ref]$t, [ref]$e)
    $c = @($ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.CommandAst] }, $true))
    $last = if ($c.Count -eq 1) { $c[0].CommandElements[-1] } else { $null }
    $inert = ($e.Count -eq 0) -and ($ast.EndBlock.Statements.Count -eq 1) -and ($c.Count -eq 1) -and (
      (($last -is [System.Management.Automation.Language.StringConstantExpressionAst]) -and ($last.Value -ceq $m.ListItemText)) -or
      (($last -is [System.Management.Automation.Language.CommandParameterAst]) -and (('-' + $last.ParameterName) -ceq $m.ListItemText)))
    "{0}`t{1}`t{2}" -f $in.TrimEnd(), $m.CompletionText, $(if ($inert) { 'inert' } else { 'CODE' })
  }
}
PS
  comp_ps () {   # $1 = what the host's tmux ls prints. Run from an empty directory:
                 # a completer that offers nothing falls back to file names.
    local client="$PWD/client/huginn.ps1"
    ( cd "$CT/cwd" && PATH="$CT:$PATH" SESSIONS="$1" pwsh -NoProfile -File "$CT/comp.ps1" "$client" 2>&1 ) | tr -d '\r'
  }
  rm -f "$CMARK"
  PBASE=$(comp_ps ''); PGOT=$(comp_ps "$CHOSTILE")
  [ ! -e "$CMARK" ] && ok "ps1: completing ran nothing" || bad "ps1: completion RAN a session name as code"
  offered () { awk -F'\t' -v k="$2" '$1 == k { print $2 }' <<<"$1" | LC_ALL=C sort -u; }
  for v in '' attach kill end archive solo rename mv; do
    extra=$(beyond "$(offered "$PBASE" "huginn${v:+ $v}")" "$(offered "$PGOT" "huginn${v:+ $v}")")
    [ "$extra" = "'build-box' 'main'" ] \
      && ok "ps1: 'huginn${v:+ $v} <Tab>' offers the two real names, single-quoted, and nothing else" \
      || bad "ps1: 'huginn${v:+ $v} <Tab>' offered beyond the verbs: $extra"
  done
  got=$(offered "$PGOT" 'huginn kill b')
  [ "$got" = "'build-box'" ] && ok "ps1: a prefix still narrows the names" || bad "ps1: 'huginn kill b<Tab>' offered: $got"
  got=$(offered "$PGOT" 'huginn x')
  [ -z "$got" ] && ok "ps1: a name the rule refuses is never offered, even on its own prefix" \
    || bad "ps1: 'huginn x<Tab>' offered: $(tr '\n' ' ' <<<"$got")"
  if [ -n "$PGOT" ] && ! grep -qv $'\tinert$' <<<"$PGOT"; then
    ok "ps1: every completion offered parses as one inert argument"
  else
    bad "ps1: completions that would evaluate on Enter: $(grep -v $'\tinert$' <<<"$PGOT" | tr '\n' ' ')"
  fi
fi

echo "[6/8] desktop links come from GitHub, and reach it WITHOUT the host"
# The whole point of the verb is that it works on a machine that cannot ssh here
# (that is why it does not use /v1/desktop-kt, whose every route needs the token).
# Both halves are asserted: the url is right, AND the stub ssh log stayed empty.
# Live network — SKIP LOUDLY when GitHub is unreachable rather than reporting a
# green run that tested nothing.
if ! curl -sfL --max-time 15 -o /dev/null "https://api.github.com/repos/silencelen/huginn/releases?per_page=1"; then
  skip "desktop link checks (GitHub unreachable from here)"
else
  SD=$(semit 'huginn desktop linux')      # SD = what went over ssh; $T2/out = stdout
  URL=$(cat "$T2/out")
  grep -qE '^https://github\.com/silencelen/huginn/releases/download/desktop-v[0-9.]+/huginn-desktop-kt_.*\.deb$' <<<"$URL" \
    && ok "sh: desktop linux prints one bare release url ($URL)" \
    || bad "sh: desktop linux printed: $URL"
  # ⚠ AND THAT IT IS THE NEWEST ONE. The check above asserts the SHAPE of the url
  # and shipped green for months while the client handed out a build four
  # versions stale: GitHub does not return releases newest-first, and the client
  # took the first desktop-v* it saw. A well-formed url to a real file is exactly
  # what that bug looks like. Compared against every desktop tag in the feed, so
  # this needs no knowledge of what the tree happens to be building.
  GOT_V=$(grep -oE 'desktop-v[0-9]+\.[0-9]+\.[0-9]+' <<<"$URL" | head -1 | sed 's/desktop-v//')
  TOP_V=$(curl -sfL --max-time 15 "https://api.github.com/repos/silencelen/huginn/releases?per_page=60" \
            | grep -o '"tag_name"[[:space:]]*:[[:space:]]*"desktop-v[^"]*"' \
            | sed 's/.*"desktop-v\([^"]*\)".*/\1/' | sort -t. -k1,1n -k2,2n -k3,3n | tail -1)
  [ -n "$GOT_V" ] && [ "$GOT_V" = "$TOP_V" ] \
    && ok "sh: and it is the NEWEST desktop release ($GOT_V)" \
    || bad "sh: desktop points at $GOT_V but the newest published is $TOP_V"
  [ -z "$SD" ] && ok "sh: desktop reached GitHub without touching the host" \
    || bad "sh: desktop sent something over ssh: $SD"
  if command -v pwsh >/dev/null 2>&1; then
    PD=$(emit 'huginn desktop windows')
    PURL=$(tr -d '\r' < "$T/out")
    grep -qE '^https://github\.com/silencelen/huginn/releases/download/desktop-v[0-9.]+/Huginn-Desktop-Setup-.*\.exe$' <<<"$PURL" \
      && ok "ps1: desktop windows prints one bare release url ($PURL)" \
      || bad "ps1: desktop windows printed: $PURL"
    [ -z "$PD" ] && ok "ps1: desktop reached GitHub without touching the host" \
      || bad "ps1: desktop sent something over ssh: $PD"
  else
    skip "ps1 desktop checks (no pwsh)"
  fi
fi
rm -rf "$T2"

echo "[6b/8] desktop install/uninstall: the per-user Linux install, against a STUB feed"
# Never the network: a stub `curl` first on PATH serves the GitHub API listing and
# release assets out of a directory, so every refusal (sha mismatch, unsafe
# tarball) can be staged on purpose. The layout asserted here is the one the app's
# PortableInstall.kt rewrites on "Install and restart" - if these drift, the app
# refuses to update a tree the CLI made.
DT=$(mktemp -d); STUB_DIRS+=("$DT")
mkdir -p "$DT/bin" "$DT/feed" "$DT/home"
cat > "$DT/bin/curl" <<'STUB'
#!/usr/bin/env bash
out=''; url=''
while [ $# -gt 0 ]; do
  case "$1" in
    -o) out="$2"; shift ;;
    --max-time) shift ;;
    http*) url="$1" ;;
  esac
  shift
done
echo "$url" >> "$DT_FEED/curl.log"
case "$url" in
  https://api.github.com/repos/*/releases*) src="$DT_FEED/releases.json" ;;
  https://github.com/*/releases/download/*) rest="${url#*/releases/download/}"; src="$DT_FEED/$rest" ;;
  *) exit 6 ;;
esac
[ -f "$src" ] || exit 22
if [ -n "$out" ]; then cp "$src" "$out"; else cat "$src"; fi
STUB
for s in sudo update-desktop-database; do
  printf '#!/usr/bin/env bash\necho "%s $*" >> "$DT_FEED/calls.log"\nexit 0\n' "$s" > "$DT/bin/$s"
done
# xdg-mime answers `query default` the way the install reads the handler back:
# our own entry, unless a lane staged another answer in $DT_FEED/xdg-answer.
cat > "$DT/bin/xdg-mime" <<'STUB'
#!/usr/bin/env bash
echo "xdg-mime $*" >> "$DT_FEED/calls.log"
if [ "$1 $2" = "query default" ]; then
  if [ -f "$DT_FEED/xdg-answer" ]; then cat "$DT_FEED/xdg-answer"; else echo huginn-desktop-kt.desktop; fi
fi
exit 0
STUB
# A pacman that reports the old distro package installed, so the removal hint shows.
printf '#!/usr/bin/env bash\n[ "$1 $2" = "-Q huginn-desktop-kt" ] && { echo "huginn-desktop-kt 1.12.1-1"; exit 0; }\nexit 1\n' > "$DT/bin/pacman"
chmod +x "$DT/bin/"*
printf 'NAME="Omarchy"\nID=omarchy\nID_LIKE=arch\n' > "$DT/os-arch"
printf 'NAME="Ubuntu"\nID=ubuntu\nID_LIKE=debian\n' > "$DT/os-deb"
printf 'NAME="Fedora Linux"\nID=fedora\n' > "$DT/os-fedora"

# publish <ver> [wrongsha|unsafe-link|unsafe-dotdot]: a release with a tiny fake
# app-image tarball (a launcher that prints its version) and a manifest naming it.
dt_publish () {
  local v="$1" how="${2:-}" top="huginn-desktop-kt-$1" w tgz sha tags t
  w=$(mktemp -d); mkdir -p "$w/$top/bin" "$w/$top/lib"
  printf '#!/bin/sh\necho "huginn-desktop %s"\n' "$v" > "$w/$top/bin/huginn-desktop-kt"; chmod +x "$w/$top/bin/huginn-desktop-kt"
  printf 'png' > "$w/$top/lib/huginn-desktop-kt.png"
  local xf=()
  case "$how" in
    unsafe-link) ln -s ../../../../etc "$w/$top/lib/escape" ;;
    unsafe-dotdot) echo evil > "$w/$top/evil"; xf=(--transform "s,^$top/evil,$top/../../evil,") ;;
  esac
  mkdir -p "$DT/feed/desktop-v$v"
  tgz="$DT/feed/desktop-v$v/$top-linux-x64.tar.gz"
  tar ${xf[@]+"${xf[@]}"} -C "$w" -czf "$tgz" "$top" 2>/dev/null
  rm -rf "$w"
  sha=$(sha256sum "$tgz" | cut -d' ' -f1)
  [ "$how" = wrongsha ] && sha=$(printf '%064d' 0)
  cat > "$DT/feed/desktop-v$v/manifest.json" <<JSON
{"version":"$v","artifacts":{
 "linux-x64":{"file":"huginn-desktop-kt_$v-1_amd64.deb","sha256":"$(printf '%064d' 1)","size":1},
 "linux-x64-arch":{"file":"huginn-desktop-kt-$v-1-x86_64.pkg.tar.zst","sha256":"$(printf '%064d' 2)","size":2},
 "linux-x64-portable":{"file":"$top-linux-x64.tar.gz","sha256":"$sha","size":$(stat -c %s "$tgz")},
 "windows-x64":{"file":"Huginn-Desktop-Setup-$v.exe","sha256":"$(printf '%064d' 3)","size":3}}}
JSON
  tags=""; for t in "$DT"/feed/desktop-v*; do tags="$tags{\"tag_name\":\"${t##*/}\"},"; done
  printf '[%s{"tag_name":"appd-v99.0.0"}]' "$tags" > "$DT/feed/releases.json"
}
# Runs a huginn command in a clean HOME with the stubs first on PATH.
dt_run () {
  : > "$DT/feed/curl.log"
  ( export HOME="$DT/home" PATH="$DT/bin:$PATH" DT_FEED="$DT/feed" HUGINN_OS_RELEASE="${DT_OS:-$DT/os-arch}"
    unset XDG_DATA_HOME XDG_CONFIG_HOME XDG_CACHE_HOME
    . "$PWD/client/huginn.sh" >/dev/null 2>&1
    eval "$1" ) >"$DT/out" 2>&1
}
DR="$DT/home/.local/share/huginn-desktop"
mkdir -p "$DT/home/.config/huginn-desktop-kt"
echo '{"token":"keep-me"}' > "$DT/home/.config/huginn-desktop-kt/settings.json"

dt_publish 9.9.0
dt_run 'huginn desktop install'; RC=$?
[ "$RC" = 0 ] && [ "$(readlink "$DR/current")" = "versions/9.9.0" ] && [ -f "$DR/.huginn-portable" ] \
  && ok "install: R/current -> versions/9.9.0 (relative), marker present" \
  || bad "install failed (rc=$RC): $(cat "$DT/out")"
[ "$("$DT/home/.local/bin/huginn-desktop" 2>&1)" = "huginn-desktop 9.9.0" ] \
  && ok "install: ~/.local/bin/huginn-desktop runs the installed launcher" || bad "install: the launcher symlink does not run 9.9.0"
DE="$DT/home/.local/share/applications/huginn-desktop-kt.desktop"
# ⚠ THE EXEC PATH IS BARE. It was quoted, and xdg-utils' own resolver (xdg-mime
# query default; xdg-open under Hyprland and every other compositor it does not
# know) runs `command -v` on the first whitespace-split word of Exec — so the
# quoted path was "no such binary" and every notification click fell through to
# the browser (Omarchy, 2026-11-07). SchemeRegistrar.linuxDesktopEntry writes
# the same bytes at every launch; the Kotlin side is pinned in LinuxSchemeTest.
grep -qxF "Exec=$DR/current/bin/huginn-desktop-kt %u" "$DE" 2>/dev/null && ! grep -q '^Exec="' "$DE" \
  && grep -qx 'MimeType=x-scheme-handler/huginn;' "$DE" \
  && grep -qxF "Icon=$DR/current/lib/huginn-desktop-kt.png" "$DE" \
  && ok "install: the menu entry points at current (never a version), bare Exec, and claims huginn://" \
  || bad "install: desktop entry wrong: $(cat "$DE" 2>/dev/null)"
grep -q 'xdg-mime default huginn-desktop-kt.desktop x-scheme-handler/huginn' "$DT/feed/calls.log" \
  && ok "install: huginn:// handed to the entry with xdg-mime" || bad "install: xdg-mime was not called"
grep -q 'xdg-mime query default x-scheme-handler/huginn' "$DT/feed/calls.log" && ! grep -q 'may not open the app' "$DT/out" \
  && ok "install: reads the handler back, and says nothing when it is ours" \
  || bad "install: handler not read back, or a false warning: $(cat "$DT/out")"
# The same rule as SchemeRegistrar.execArgument, on the paths that decide it.
dt_run '_huginn_desktop_exec_arg "/home/Alex Doe/x"; echo; _huginn_desktop_exec_arg "/home/alex/a%b"; echo; _huginn_desktop_exec_arg "/home/a\$b/x"'
[ "$(cat "$DT/out")" = $'"/home/Alex Doe/x"\n/home/alex/a%%b\n"/home/a\\$b/x"' ] \
  && ok "install: Exec is quoted only for a path the spec reserves a character in, with its escapes" \
  || bad "install: exec argument rule: $(cat "$DT/out")"
# A machine that keeps naming another handler: said, with what it names.
echo microsoft-edge.desktop > "$DT/feed/xdg-answer"
dt_run 'huginn desktop install'
grep -q "may not open the app yet: xdg-mime names 'microsoft-edge.desktop' for x-scheme-handler/huginn" "$DT/out" \
  && ok "install: an unresolved huginn:// handler is reported with what xdg-mime named" \
  || bad "install: no warning for an unresolved handler: $(cat "$DT/out")"
rm -f "$DT/feed/xdg-answer"
grep -q 'sudo pacman -R huginn-desktop-kt' "$DT/out" \
  && ok "install: names the distro package's removal command" || bad "install: no pacman removal hint: $(cat "$DT/out")"
grep -q '^sudo' "$DT/feed/calls.log" && bad "install RAN sudo: $(grep '^sudo' "$DT/feed/calls.log")" || ok "install: never runs sudo"
[ "$(cat "$DT/home/.config/huginn-desktop-kt/settings.json")" = '{"token":"keep-me"}' ] \
  && ok "install: settings untouched" || bad "install: settings.json changed"

dt_run 'huginn desktop install'
grep -q 'already installed' "$DT/out" && ! grep -q 'linux-x64.tar.gz' "$DT/feed/curl.log" \
  && ok "re-run: repairs the links without re-downloading" || bad "re-run: $(cat "$DT/out")"

dt_publish 9.9.1; dt_run 'huginn desktop install'
dt_publish 9.9.2; dt_run 'huginn desktop install'
[ "$(readlink "$DR/current")" = "versions/9.9.2" ] && [ "$(ls "$DR/versions" | tr '\n' ' ')" = "9.9.1 9.9.2 " ] \
  && ok "update: current swapped to 9.9.2, kept the previous 9.9.1, pruned 9.9.0" \
  || bad "update: current=$(readlink "$DR/current") versions=$(ls -A "$DR/versions" | tr '\n' ' ')"

dt_publish 9.9.3 wrongsha; dt_run 'huginn desktop install'; RC=$?
[ "$RC" != 0 ] && grep -q 'did not match its sha256' "$DT/out" && [ "$(readlink "$DR/current")" = "versions/9.9.2" ] \
  && [ ! -e "$DR/versions/9.9.3" ] \
  && ok "sha mismatch: refused, nothing unpacked, current untouched" || bad "sha mismatch (rc=$RC): $(cat "$DT/out")"

for how in unsafe-link unsafe-dotdot; do
  rm -rf "$DT/feed/desktop-v9.9.4"; dt_publish 9.9.4 "$how"; dt_run 'huginn desktop install'; RC=$?
  [ "$RC" != 0 ] && grep -q 'refused' "$DT/out" && [ "$(readlink "$DR/current")" = "versions/9.9.2" ] \
    && [ ! -e "$DR/versions/9.9.4" ] && [ -z "$(ls -A "$DR/versions" | grep '^\.tmp')" ] \
    && ok "unsafe tarball ($how): refused before unpacking, current untouched" \
    || bad "unsafe tarball ($how) (rc=$RC): $(cat "$DT/out")"
done
rm -rf "$DT/feed/desktop-v9.9.4" "$DT/feed/desktop-v9.9.3"; dt_publish 9.9.2   # restore a sane newest

# `huginn desktop update` (and the desktop step of `huginn update`): current says
# so and downloads nothing; a newer release goes through the verified install.
dt_run 'huginn desktop update'; RC=$?
[ "$RC" = 0 ] && grep -q 'desktop *9.9.2 is current' "$DT/out" && ! grep -q 'downloading' "$DT/out" \
  && ok "desktop update: an up-to-date app says so and downloads nothing" || bad "desktop update when current (rc=$RC): $(cat "$DT/out")"
dt_publish 9.9.5; dt_run 'huginn desktop update'; RC=$?
[ "$RC" = 0 ] && [ "$(readlink "$DR/current")" = "versions/9.9.5" ] && grep -q '9.9.2 -> 9.9.5' "$DT/out" \
  && ok "desktop update: 9.9.2 -> 9.9.5 through the verified per-user install" || bad "desktop update (rc=$RC): $(cat "$DT/out")"
# Two at once: the second one leaves the first one's half-unpacked version alone.
if command -v flock >/dev/null 2>&1; then
  dt_publish 9.9.6; mkdir -p "$DR/versions/.tmp-9.9.6"
  exec 9>"$DR/.lock"; flock 9; dt_run 'huginn desktop update' 9>&-; RC=$?; exec 9>&-
  [ "$RC" != 0 ] && [ "$(readlink "$DR/current")" = "versions/9.9.5" ] && [ -d "$DR/versions/.tmp-9.9.6" ] && grep -q 'another install' "$DT/out" \
    && ok "desktop update: while another one runs, it changes nothing and says so" || bad "desktop update beside another (rc=$RC): $(cat "$DT/out")"
  rm -rf "$DR/versions/.tmp-9.9.6" "$DT/feed/desktop-v9.9.6"
fi
rm -rf "$DT/feed/desktop-v9.9.5"; dt_publish 9.9.2

# The listing, per distro: which build is "this machine", and which commands.
DT_OS="$DT/os-arch" dt_run 'huginn desktop'
grep -qE '^  Arch +https://.*pkg\.tar\.zst   <- this machine' "$DT/out" && grep -q 'huginn desktop install' "$DT/out" \
  && grep -q 'curl -fLO https://github.com/.*/huginn-desktop-kt-9.9.2-1-x86_64.pkg.tar.zst && sudo pacman -U ./huginn-desktop-kt-9.9.2-1-x86_64.pkg.tar.zst' "$DT/out" \
  && ! grep -q 'pacman -U https://' "$DT/out" \
  && grep -qE '^  Portable +https://.*linux-x64\.tar\.gz' "$DT/out" && grep -qE '^  Debian +https://.*\.deb' "$DT/out" \
  && ok "listing (arch): all builds shown, Arch marked, pacman -U + huginn desktop install" \
  || bad "listing (arch): $(cat "$DT/out")"
if command -v dpkg >/dev/null 2>&1; then
  DT_OS="$DT/os-deb" dt_run 'huginn desktop'
  grep -qE '^  Debian +https://.*\.deb   <- this machine' "$DT/out" && grep -q 'sudo apt install ./huginn-desktop-kt_9.9.2-1_amd64.deb' "$DT/out" \
    && grep -q 'huginn desktop install' "$DT/out" && ! grep -q 'dpkg -i' "$DT/out" \
    && ok "listing (debian): Debian marked, apt install ./deb + huginn desktop install" \
    || bad "listing (debian): $(cat "$DT/out")"
else
  skip "listing (debian) (no dpkg here)"
fi
DT_OS="$DT/os-fedora" dt_run 'huginn desktop'
grep -qE '^  Portable +https://.*   <- this machine' "$DT/out" && grep -q 'huginn desktop install' "$DT/out" \
  && ! grep -qE 'sudo (apt|pacman)' "$DT/out" \
  && ok "listing (other distro): the portable build is this machine's, no distro command" \
  || bad "listing (other): $(cat "$DT/out")"
dt_run 'huginn desktop arch'
[ "$(cat "$DT/out")" = "https://github.com/silencelen/huginn/releases/download/desktop-v9.9.2/huginn-desktop-kt-9.9.2-1-x86_64.pkg.tar.zst" ] \
  && ok "desktop arch: one bare url" || bad "desktop arch printed: $(cat "$DT/out")"
dt_run 'huginn desktop portable'
[ "$(cat "$DT/out")" = "https://github.com/silencelen/huginn/releases/download/desktop-v9.9.2/huginn-desktop-kt-9.9.2-linux-x64.tar.gz" ] \
  && ok "desktop portable: one bare url" || bad "desktop portable printed: $(cat "$DT/out")"

dt_run 'huginn desktop uninstall'; RC=$?
[ "$RC" = 0 ] && [ ! -e "$DR" ] && [ ! -e "$DT/home/.local/bin/huginn-desktop" ] && [ ! -e "$DE" ] \
  && [ "$(cat "$DT/home/.config/huginn-desktop-kt/settings.json")" = '{"token":"keep-me"}' ] \
  && ok "uninstall: removes R, the launcher link and the menu entry; settings kept" \
  || bad "uninstall (rc=$RC): $(cat "$DT/out"); left: $(ls -A "$DT/home/.local/share" "$DT/home/.local/bin" 2>&1 | tr '\n' ' ')"
mkdir -p "$DR"; dt_run 'huginn desktop uninstall'; RC=$?
[ "$RC" != 0 ] && [ -d "$DR" ] && grep -q 'no .huginn-portable marker' "$DT/out" \
  && ok "uninstall: a directory without the marker is never removed" || bad "uninstall without marker (rc=$RC): $(cat "$DT/out")"
rm -rf "$DR"

# ps1 parity: the sub-verbs exist in both clients' desktop branch. On Windows
# `desktop install` runs the release's installer, sha256-checked and silent
# (it pointed at the .exe before 2.4.2); off Windows it is the bash client's.
for sv in install uninstall update arch portable; do
  a=$(awk '/^    desktop\)/,/^    usage\|cost\|ccusage\)/' client/huginn.sh | grep -cE "^[[:space:]]+([a-z|]+\|)?$sv(\||\))")
  b=$(grep -cE "'$sv'" client/huginn.ps1)
  [ "$a" -gt 0 ] && [ "$b" -gt 0 ] && ok "desktop $sv in both clients" || bad "desktop $sv missing (sh=$a ps1=$b)"
done
if command -v pwsh >/dev/null 2>&1; then
  PI=$(pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; huginn desktop install" 2>&1 | tr -d '\r')
  grep -q "the bash client's" <<<"$PI" && ! grep -q 'downloading' <<<"$PI" \
    && ok "ps1: desktop install off Windows names the bash client and downloads nothing" \
    || bad "ps1: desktop install off Windows said: $PI"
  PU=$(pwsh -NoProfile -Command ". $PWD/client/huginn.ps1; huginn desktop uninstall" 2>&1 | tr -d '\r')
  grep -q 'Settings > Apps' <<<"$PU" && grep -q 'huginn uninstall' <<<"$PU" \
    && ok "ps1: desktop uninstall points at Settings > Apps and huginn uninstall" || bad "ps1: desktop uninstall said: $PU"
  grep -q '_Huginn-DesktopUpdate -Install' client/huginn.ps1 \
    && ok "ps1: desktop install on Windows is the verified update path" || bad "ps1: desktop install does not use _Huginn-DesktopUpdate -Install"
else
  skip "ps1 desktop install answer (no pwsh)"
fi

echo "[6b2/8] the download bar on a slow start"
# WHY: until curl has CREATED the output file, the bar's size probe fails its
# redirection - and bash reports a failed redirection before a `2>/dev/null`
# written after it applies. Every redraw then printed "No such file or
# directory" over the bar (cli 2.4.0, seen on a first install). A curl that
# creates the file late, drawn on a real terminal (script(1)).
if command -v script >/dev/null 2>&1; then
  SD="$(mktemp -d)"; mkdir -p "$SD/stub"
  printf '#!/bin/sh\nwhile [ $# -gt 0 ]; do [ "$1" = -o ] && out="$2"; shift; done\nsleep 0.6; head -c 300000 /dev/zero > "$out"\n' > "$SD/stub/curl"
  chmod +x "$SD/stub/curl"
  timeout 20 env PATH="$SD/stub:$PATH" TERM=xterm script -qfec "bash -c '. client/huginn.sh; _huginn_ui_download http://x/y $SD/out 300000 core; echo RC=\$?'" /dev/null </dev/null > "$SD/raw" 2>&1
  ! grep -q 'No such file' "$SD/raw" && grep -q 'RC=0' "$SD/raw" && [ "$(wc -c < "$SD/out")" = 300000 ] \
    && ok "download bar: no errors while the file does not exist yet" || bad "download bar on a slow start drew: $(tr '\r' '\n' < "$SD/raw" | grep -v '^$' | head -3)"
  rm -rf "$SD"
else
  skip "download bar slow start (no script(1))"
fi
echo

echo "[6c/8] huginn core: the shell is a door to the Go binary, and device follows it"
# A FAKE core binary in a scratch HOME: these checks are about what the client
# hands the binary, not about the core (core/test/e2e.sh holds that).
CT="$(mktemp -d)"
mkdir -p "$CT/.local/bin"
cat > "$CT/.local/bin/huginn" <<'FAKE'
#!/bin/sh
printf '%s\n' "$*" >> "$HOME/core-argv"
case "$*" in "core status") echo "(o> huginn core 2.0.0  pid 1"; echo "  huginn:  https://h:8787" ;; esac
FAKE
chmod 755 "$CT/.local/bin/huginn"
CORE_OUT="$(HOME="$CT" bash -c 'source client/huginn.sh; huginn core status; huginn device status; huginn device off; huginn device serve' 2>&1)"
grep -qx 'core status' "$CT/core-argv" && ok "huginn core status goes to the core binary" || bad "core status not delegated: $(cat "$CT/core-argv" 2>/dev/null)"
grep -qx 'device status' "$CT/core-argv" && grep -qx 'device off' "$CT/core-argv" \
  && ok "device status/off go to the core when it is installed (no Node runner)" || bad "device not delegated: $(cat "$CT/core-argv")"
grep -q 'not needed with huginn core' <<< "$CORE_OUT" && ! grep -q 'serve' "$CT/core-argv" \
  && ok "Node-runner verbs (serve) are refused while the core owns the device" || bad "device serve with a core: $CORE_OUT"
rm -f "$CT/.local/bin/huginn" "$CT/core-argv"
NOCORE="$(HOME="$CT" bash -c 'source client/huginn.sh; huginn core status' 2>&1)"
grep -q 'not installed here - huginn core install' <<< "$NOCORE" && ok "no core: says how to get one" || bad "no-core message: $NOCORE"
grep -q "'core'" client/huginn.ps1 && grep -q '_Huginn-CoreBin' client/huginn.ps1 \
  && ok "the PowerShell client has the same door" || bad "huginn.ps1 has no core verb"
# `huginn core install` on a machine with no core: the VERIFIED download runs
# `core install` itself (with the person's flags), then pairing reports, all
# in one installer block. A fake core that "installs" by copying itself.
cat > "$CT/fake-core" <<'FAKE'
#!/bin/sh
printf '%s\n' "$*" >> "$HOME/core-argv"
case "$*" in
  version) echo "(o> huginn 9.9.9 linux/amd64" ;;
  "core install"*) mkdir -p "$HOME/.local/bin"; cp "$0" "$HOME/.local/bin/huginn"; echo "     +  service   fake" >&2 ;;
  "core status") echo "(o> huginn core 9.9.9  pid 1"; echo "  huginn:  https://h:8787" ;;
esac
FAKE
chmod 755 "$CT/fake-core"
CI_OUT="$(HOME="$CT" HUGINN_CORE_FILE="$CT/fake-core" bash -c 'source client/huginn.sh; huginn core install --no-tray' 2>&1)"; CI_RC=$?
grep -qx 'core install --no-tray' "$CT/core-argv" && [ ! -e "$CT/.local/bin/huginn.selfinstall" ] \
  && ok "core install: the download itself runs core install, with the flags" || bad "core install argv: $(cat "$CT/core-argv" 2>/dev/null)"
! grep -q 'self-install' "$CT/core-argv" && ok "core install: no separate self-install first" || bad "core install self-installed first: $(cat "$CT/core-argv")"
grep -q 'download  huginn 9.9.9 from' <<< "$CI_OUT" && grep -q 'paired    https://h:8787' <<< "$CI_OUT" && grep -q 'done in' <<< "$CI_OUT" \
  && [ "$CI_RC" = 0 ] && ok "core install: one block - download, the core's lines, paired, done" || bad "core install (rc=$CI_RC) said: $CI_OUT"
# Windows: the elevated `core install --report` step hands its lines back as
# records (state, component, text); the client draws them in the person's own
# window, adding "started now" to the tray's line when IT started the tray.
if command -v pwsh >/dev/null 2>&1; then
  printf 'ok\ttray\tstarts at sign-in\nwarn\tlinger\tx\nnote\t\tn1\nfail\tservice\ty\n' > "$CT/rec.txt"
  RO="$(pwsh -NoProfile -Command ". ./client/huginn.ps1; _Huginn-UiRecords '$CT/rec.txt' 'started now'" 2>&1)"
  grep -q 'tray      starts at sign-in; started now' <<< "$RO" && grep -q 'linger    x' <<< "$RO" \
    && grep -q 'service   y' <<< "$RO" && grep -qE '^ {18}n1$' <<< "$RO" \
    && ok "ps1: core install's elevated report is drawn as component lines" || bad "ps1 records drew: $RO"
else
  skip "ps1 core install records (no pwsh)"
fi
rm -rf "$CT"
echo

echo "[6d/8] the one-line installers (get.sh, get.ps1)"
sh -n client/get.sh && ok "get.sh parses as POSIX sh" || bad "get.sh does not parse"
# WHY: PowerShell names are case-insensitive. get.ps1's `$gui = $false` wrote
# "False" into its own [string]$Gui parameter, so the desktop question was
# never asked on Windows (2026-10-16). No assignment may reuse a
# parameter's name.
GP_CLOBBER="$(python3 - <<'PY'
import re
s=open('client/get.ps1').read()
params=set()
for m in re.finditer(r'param\(([^)]*)\)', s):
    params |= {n.lower() for n in re.findall(r'\$(\w+)', m.group(1))}
hits=[l.strip() for l in s.splitlines() if (m:=re.match(r'\s*\$(\w+)\s*=[^=]', l)) and m.group(1).lower() in params and not re.match(r'\s*\$(\w+)\s*=\s*\$env:', l) and 'if (-not $' not in l]
print('\n'.join(hits))
PY
)"
[ -z "$GP_CLOBBER" ] && ok "get.ps1: no variable shadows one of its parameters" || bad "get.ps1 assigns over a parameter: $GP_CLOBBER"
# get.sh end to end against stubs: a release feed, ssh that does not trust the
# key yet, and a fake core. One block: release, key, ssh, CLI, trust, the
# authorize line, the core's lines, pairing deferred, the summary.
if command -v script >/dev/null 2>&1; then
  GT="$(mktemp -d)"; mkdir -p "$GT/home" "$GT/stub"; touch "$GT/home/.bashrc"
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
  cat > "$GT/fake-core" <<'FAKE'
#!/bin/sh
case "$*" in
  version) echo "(o> huginn 9.9.9 linux/amd64" ;;
  "core install"*) mkdir -p "$HOME/.local/bin"; cp "$0" "$HOME/.local/bin/huginn"; echo "     +  service   fake service" >&2 ;;
  "core status") echo "(o> huginn core 9.9.9  pid 1"; echo "  huginn:  not paired" ;;
esac
FAKE
  chmod +x "$GT/stub/"* "$GT/fake-core"
  (sleep 2; printf '\n') | timeout 60 env -i HOME="$GT/home" PATH="$GT/stub:/usr/bin:/bin" TERM=xterm LANG=C \
    HUGINN_CORE_FILE="$GT/fake-core" script -qfec "sh client/get.sh 192.0.2.10" /dev/null > "$GT/raw" 2>&1
  GO="$(tr '\r' '\n' < "$GT/raw")"
  for want in 'release   cli-v9.9.9' 'key       ~/.ssh/id_ed25519 (made now)' "'Host huginn' -> 192.0.2.10" 'CLI       ' \
              'does not know this key yet' "echo 'ssh-ed25519 AAAAstub huginn@test' >> ~/.ssh/authorized_keys" \
              'download  huginn 9.9.9' 'fake service' 'paired    not yet' 'huginn device on' 'done in'; do
    grep -qF -- "$want" <<< "$GO" || { bad "get.sh block lacks [$want]: $(printf '%s' "$GO" | tail -25)"; GT_BAD=1; break; }
  done
  [ -z "${GT_BAD:-}" ] && ok "get.sh: one setup block from release to summary, trust deferred honestly"
  # The desktop path (owner rule 2026-10-16): the desktop question comes FIRST,
  # and a yes skips the terminal's host/key/trust onboarding - the core is
  # installed unpaired, for the app's window to connect.
  rm -rf "$GT/home"; mkdir -p "$GT/home"; touch "$GT/home/.bashrc"
  timeout 60 env -i HOME="$GT/home" PATH="$GT/stub:/usr/bin:/bin" TERM=xterm LANG=C HUGINN_GUI=y \
    HUGINN_CORE_FILE="$GT/fake-core" script -qfec "sh client/get.sh" /dev/null </dev/null > "$GT/raw2" 2>&1
  GD="$(tr '\r' '\n' < "$GT/raw2")"
  grep -q 'paired    not yet: the Huginn window connects it' <<< "$GD" && grep -q 'download  huginn 9.9.9' <<< "$GD" \
    && ! grep -q 'Huginn host' <<< "$GD" && ! grep -q 'key       ' <<< "$GD" \
    && ok "get.sh: the desktop path installs the core unpaired and leaves onboarding to the window" \
    || bad "get.sh desktop path drew: $(printf '%s' "$GD" | tail -15)"
  # Run again on a computer that is offered already. No used to say "not
  # offered" while it stayed offered, and Yes said "read-only" at scope work.
  cat > "$GT/paired-core" <<'FAKE'
#!/bin/sh
case "$*" in
  version) echo "(o> huginn 9.9.9 linux/amd64" ;;
  "core install"*) mkdir -p "$HOME/.local/bin"; cp "$0" "$HOME/.local/bin/huginn" ;;
  "core status") echo "(o> huginn core 9.9.9  pid 1"; echo "  huginn:  https://192.0.2.10:8787" ;;
  "device status") cat "$HOME/device-status" ;;
  "device "*) echo "$*" >> "$HOME/device-asked" ;;
esac
FAKE
  chmod +x "$GT/paired-core"
  get_again () {   # $1 = the device's scope, or off; $2 = HUGINN_DEVICE; $3 = what is typed (empty: no terminal)
    rm -rf "$GT/home"; mkdir -p "$GT/home"; touch "$GT/home/.bashrc"
    if [ "$1" = off ]; then printf '  device:  off  (Off)\n'
    else printf '  device:  on  (Waiting for work)\n           name box \302\267 scope %s \302\267 root /srv/my scope own x \302\267 act while locked false\n' "$1"
    fi > "$GT/home/device-status"
    local -a e=(env -i HOME="$GT/home" PATH="$GT/stub:/usr/bin:/bin" TERM=xterm LANG=C HUGINN_GUI=n HUGINN_LOCAL=n
                HUGINN_DEVICE="$2" HUGINN_CORE_FILE="$GT/paired-core")
    if [ -n "$3" ]; then
      (sleep 3; printf '\n'; sleep 3; printf "$3") | timeout 60 "${e[@]}" script -qfec "sh client/get.sh 192.0.2.10" /dev/null > "$GT/raw3" 2>&1
    else setsid timeout 60 "${e[@]}" sh client/get.sh 192.0.2.10 > "$GT/raw3" 2>&1 < /dev/null; fi
    tr '\r' '\n' < "$GT/raw3"; echo "ASKED: $(cat "$GT/home/device-asked" 2>/dev/null | tr '\n' ';')"
  }
  GA="$(get_again work n '\n')"
  grep -q 'taken back' <<< "$GA" && grep -q 'ASKED: device off;$' <<< "$GA" \
    && ok "get.sh again, No: the device is taken back" || bad "get.sh again, No: $(tail -12 <<< "$GA")"
  GA="$(get_again work '' '\n')"
  grep -q 'offered to huginn already (scope work: sessions that may change files)' <<< "$GA" && grep -q 'still offered to huginn, scope work' <<< "$GA" \
    && ! grep -q 'read-only' <<< "$GA" && grep -q 'ASKED: $' <<< "$GA" \
    && ok "get.sh again: it says the real scope, and Enter keeps it" || bad "get.sh again, Enter: $(tail -12 <<< "$GA")"
  GA="$(get_again own '' '')"
  grep -q 'still offered to huginn, scope own' <<< "$GA" && grep -q 'ASKED: $' <<< "$GA" \
    && ok "get.sh again with nobody to ask leaves it as it was" || bad "get.sh again, no terminal: $(tail -12 <<< "$GA")"
  GA="$(get_again off y '\n')"
  grep -q 'can run read-only sessions' <<< "$GA" && grep -q 'ASKED: device on --scope look;$' <<< "$GA" \
    && ok "get.sh, Yes to read-only sessions: read-only, whatever scope was set once" || bad "get.sh, Yes: $(tail -12 <<< "$GA")"
  GA="$(get_again work '' 'ja\nNO\n')"
  grep -q '"ja" is neither yes nor no' <<< "$GA" && [ "$(grep -o 'Keep it offered?' <<< "$GA" | wc -l)" -ge 2 ] && grep -q 'ASKED: device off;$' <<< "$GA" \
    && ok "get.sh again: what is neither yes nor no is asked again, and NO takes it back" || bad "get.sh again, ja then NO: $(tail -12 <<< "$GA")"
  GA="$(get_again off n '\n')"
  grep -q 'not offered' <<< "$GA" && grep -q 'ASKED: $' <<< "$GA" \
    && ok "get.sh, No on a computer that is not offered: nothing is done" || bad "get.sh, No: $(tail -12 <<< "$GA")"
  rm -rf "$GT"
else
  skip "get.sh end to end (no script(1))"
fi
# The same step of get.ps1, cut out of it and run on its own: the rest of that
# file installs into Windows folders.
if command -v pwsh >/dev/null 2>&1; then
  GP=$(mktemp -d); STUB_DIRS+=("$GP")
  cat > "$GP/head.ps1" <<'PS'
param([string]$state)
$ErrorActionPreference = 'Stop'
$canAsk = [bool]$env:TYPED
function _Huginn-UiLine($m, $c, $t) { Write-Output "$m $c $t" }
function _Huginn-UiNote($t) { Write-Output "  $t" }
function Read-Host($q) { Write-Host "ASK $q"; return $env:TYPED }
function huginn {
  $global:LASTEXITCODE = 0
  if ("$args" -ne 'device status') { Write-Host "RAN $args"; return }
  if ($state -eq 'off') { "  device:  off  (Off)`r"; return }
  $dot = [char]183
  "  device:  on  (Waiting for work)`r"
  "           name box $dot scope $state $dot root C:\my scope own x $dot act while locked false`r"
}
PS
  { cat "$GP/head.ps1"; tr -d '\r' < client/get.ps1 | sed -n '/^function Ask-Huginn(/,/^}/p; /# This machine as a device: huginn can run/,/# The local AI tier, only where/p'; } > "$GP/step.ps1"
  ps_step () { env HUGINN_DEVICE="$2" TYPED="$3" pwsh -NoProfile -File "$GP/step.ps1" "$1" 2>&1 | tr -d '\r'; }
  P1="$(ps_step work n '')"; P2="$(ps_step work '' y)"; P3="$(ps_step own '' '')"; P4="$(ps_step off y '')"; P5="$(ps_step work '' n)"
  grep -q '^RAN device off$' <<< "$P1" && grep -q 'taken back' <<< "$P1" && grep -q '^RAN device off$' <<< "$P5" \
    && ok "get.ps1 again, No: the device is taken back" || bad "get.ps1 again, No: $P1 / $P5"
  grep -q 'offered to huginn already (scope work: sessions that may change files)' <<< "$P2" && grep -q 'still offered to huginn, scope work' <<< "$P2" && ! grep -q RAN <<< "$P2" \
    && grep -q 'still offered to huginn, scope own' <<< "$P3" && ! grep -qE 'RAN|ASK' <<< "$P3" \
    && ok "get.ps1 again: the real scope is said, a yes keeps it, and nobody to ask leaves it" || bad "get.ps1 again: $P2 / $P3"
  grep -q '^RAN device on --scope look$' <<< "$P4" && grep -q 'read-only sessions' <<< "$P4" \
    && ok "get.ps1, Yes to read-only sessions: read-only" || bad "get.ps1, Yes: $P4"
else
  skip "get.ps1's device step (no pwsh)"
fi
echo

# Which answers take a computer back: only a No.
if command -v script >/dev/null 2>&1; then
  RI="$(bash scripts/test-review-installers.sh 2>/dev/null)" && ok "the installers: only a No takes a computer back ($(grep -c '^ok' <<< "$RI") answers)" \
    || bad "the installers took a computer back: $(grep FAIL <<< "$RI")"
fi
# The token of an existing enrolment is reused by `huginn local on`. A copy that
# failed half way (a full disk) passed for one, and the enrolment failed after
# the download.
CT=$(mktemp -d); STUB_DIRS+=("$CT"); mkdir -p "$CT/bin" "$CT/home/.config/huginn"
printf 'stand-in' > "$CT/home/.config/huginn/appd-token"
printf '#!/bin/sh\nfor a; do t="$a"; done\nprintf stan > "$t"\necho "cp: No space left on device" >&2\nexit 1\n' > "$CT/bin/cp"; chmod +x "$CT/bin/cp"
copy_token () { env HOME="$CT/home" PATH="$1$PATH" bash -c '. client/huginn.sh; _huginn_local_token host.example.net "$HOME/tier"' 2>&1; echo "rc=$?"; }
C1="$(copy_token "$CT/bin:")"; C1F="$(ls -A "$CT/home/tier/device")"; C2="$(copy_token '')"
grep -q 'rc=1' <<< "$C1" && grep -q 'not save it in' <<< "$C1" && [ -z "$C1F" ] && [ "$C2" = "rc=0" ] && [ "$(cat "$CT/home/tier/device/appd-token")" = stand-in ] \
  && [ "$(stat -c %a "$CT/home/tier/device/appd-token")" = 600 ] \
  && ok "sh: local on does not take half a token for one" || bad "sh: local on, a copy that failed: $C1 / left: $C1F / $C2"
echo

echo "[7/8] the headless runner (client/huginn-device)"
# WHY THIS SECTION EXISTS: the runner had no gate at all, and every defect it
# shipped had the same shape — it reported success, or the wrong reason, on a
# machine with NOBODY SITTING AT IT. That is the one place a misleading message
# costs the most, because there is no human to notice the advice is useless.
node --check client/huginn-device && ok "huginn-device parses" || bad "huginn-device does not parse"

# ⚠ THE TLS PIN (appd 3.11, docs/dev/protocol-tls.md). The runner sends the root-equivalent
# token on every request, from machines with no VPN under them. This suite holds
# the shared vector, the impostor cases (proof over another cert, legacy-only
# answer over https, an HTTP-only daemon), the url upgrade, pin rotation/cap/
# token binding — and stands up a REAL appd from this tree plus a TLS relay in
# front of it, asserting the relay never decrypts a single token byte. Captured,
# never piped (pipefail); it kills its own daemon.
DT_OUT=$(node --test scripts/test-device-tls.js 2>&1); DT_RC=$?
DT_N=$(grep -oE '^# pass [0-9]+' <<<"$DT_OUT" | grep -oE '[0-9]+')
if [ "$DT_RC" -eq 0 ] && [ "${DT_N:-0}" -ge 14 ]; then
  ok "huginn-device proves and pins the daemon's certificate (${DT_N} tests, real appd + relay)"
else
  bad "device TLS gate FAILED (exit $DT_RC, ${DT_N:-0} passed):"
  grep -E '^not ok|error:|appd did not start' <<<"$DT_OUT" | head -12 >&2
fi

DEV_V=$(grep -m1 "^const VERSION = " client/huginn-device | sed "s/.*'\(.*\)'.*/\1/")
[ "$DEV_V" = "$SH_V" ] && ok "huginn-device says $DEV_V, same as the core" \
  || bad "huginn-device says $DEV_V but the core says $SH_V — they ship as one release"

# HUGINN_DEVICE_DIR relocates BOTH device.json and appd-token. The generated unit
# pinned HOME with a six-line comment about why a wrong one is fatal, and then
# dropped this — so the very next line the tool prints installed a service reading
# ~/.config/huginn: no config, no token. serve() treats that as transient and
# loops at 15s forever, so the process never exits, Restart=always never fires,
# and systemd reports the unit perfectly healthy while it does nothing.
for FLAVOUR in "--system" ""; do
  U=$(HUGINN_DEVICE_DIR=/etc/huginn node client/huginn-device unit $FLAVOUR 2>/dev/null)
  grep -q "^Environment=HUGINN_DEVICE_DIR=/etc/huginn$" <<<"$U" \
    && ok "unit ${FLAVOUR:-（user）} carries HUGINN_DEVICE_DIR" \
    || bad "unit ${FLAVOUR:-（user）} drops HUGINN_DEVICE_DIR — the service reads a different config"
  grep -q "^Environment=HOME=" <<<"$U" \
    && ok "unit ${FLAVOUR:-（user）} carries HOME" || bad "unit ${FLAVOUR:-（user）} drops HOME"
done

# `--scope=own --root=/srv/build` enrolled at the DEFAULT scope with no root and
# printed `Enrolled flagbox as "work"`. The word root never appeared in the
# output, so nothing said the build directory had been dropped.
TD=$(mktemp -d)
HUGINN_DEVICE_DIR="$TD" node client/huginn-device on --scpoe=own >/dev/null 2>&1
[ $? -eq 2 ] && ok "an unknown flag is refused, not ignored" || bad "an unknown flag was swallowed"
HUGINN_DEVICE_DIR="$TD" node client/huginn-device on --scope >/dev/null 2>&1
[ $? -eq 2 ] && ok "a flag with no value is refused" || bad "a valueless flag was swallowed"

# The token reason. EACCES, EISDIR, a dangling symlink, an absent file and a file
# holding one captured newline all produced the same "put one in <path>" — advice
# that is wrong in four of those five cases, repeated every 15 seconds forever.
reason () { HUGINN_APPD_TOKEN= HUGINN_DEVICE_DIR="$TD" node client/huginn-device status 2>&1 \
              | grep -m1 "^    token"; }
rm -f "$TD/appd-token"
grep -q "no token file at" <<<"$(reason)" && ok "an absent token says so" || bad "absent token: $(reason)"
printf '\n' > "$TD/appd-token"
grep -q "whitespace" <<<"$(reason)" \
  && ok "a token file holding one newline says SO, not MISSING" \
  || bad "newline-only token: $(reason)"
: > "$TD/appd-token"
grep -q "is empty" <<<"$(reason)" && ok "an empty token file says so" || bad "empty token: $(reason)"
printf 'realtoken\n' > "$TD/appd-token"
grep -qv "missing" <<<"$(reason)" && ok "a good token is not reported missing" || bad "good token: $(reason)"

# `off` printed "Removed from huginn." and exited 0 when the DELETE failed, having
# already thrown away conf.id — the only handle that could ever remove the row.
# So exactly when a machine is decommissioned (host asleep, VPN down, wrong url)
# the row was orphaned on the host and unremovable from the machine, and a restart
# enrolled a second one.
printf '{"id":"11111111-1111-1111-1111-111111111111","url":"http://127.0.0.1:1","scope":"work"}\n' > "$TD/device.json"
printf 'sometoken\n' > "$TD/appd-token"
OFF=$(HUGINN_DEVICE_DIR="$TD" node client/huginn-device off 2>&1); OFF_RC=$?
[ "$OFF_RC" -ne 0 ] && ok "off fails loudly when huginn is unreachable" \
  || bad "off exited 0 with the host unreachable"
grep -q "Removed from huginn" <<<"$OFF" && bad "off claimed success while failing" \
  || ok "off does not claim to have removed anything"
grep -q '11111111-1111-1111-1111-111111111111' "$TD/device.json" \
  && ok "off keeps the id, so it can be run again" \
  || bad "off destroyed the only handle that can remove the row"
# ...AND the token with it. A failed off that swept the credential away would
# leave a machine that cannot retry the very thing it was told to retry.
[ -s "$TD/appd-token" ] && ok "a refused off keeps the token too" \
  || bad "a refused off destroyed the token, so it can never be retried"

# --force is the ONE exit from that refusal, for the machine that is going away
# regardless (an uninstall, a wipe). It must clear BOTH files, exit 0, and NAME
# the row it is stranding - a silent force would be the original bug with a flag
# on it.
FOFF=$(HUGINN_DEVICE_DIR="$TD" node client/huginn-device off --force 2>&1); FOFF_RC=$?
[ "$FOFF_RC" -eq 0 ] && ok "off --force exits 0: the local half is what it promised" \
  || bad "off --force exited $FOFF_RC"
grep -q '11111111-1111-1111-1111-111111111111' <<<"$FOFF" \
  && ok "off --force names the row it stranded" \
  || bad "off --force cleared the machine without naming the row left on the host"
grep -q "Removed from huginn" <<<"$FOFF" && bad "off --force claimed the row was removed" \
  || ok "off --force does not claim the row went with it"
[ ! -e "$TD/device.json" ] && [ ! -e "$TD/appd-token" ] \
  && ok "off --force leaves neither the config nor the token" \
  || bad "off --force left $(ls "$TD" 2>/dev/null | tr '\n' ' ')behind"
rm -rf "$TD"

# ⚠ AND `--force=false` IS A REFUSAL, NOT A SETTING. A value-less flag written
# with an `=` used to fall through to the string branch, and a non-empty string
# is truthy - so the one spelling somebody reaches for to turn a destructive
# flag OFF was the spelling that turned it on.
TD3=$(mktemp -d)
printf '{"id":"44444444-4444-4444-4444-444444444444","url":"http://127.0.0.1:1"}\n' > "$TD3/device.json"
printf 'sometoken\n' > "$TD3/appd-token"
HUGINN_DEVICE_DIR="$TD3" node client/huginn-device off --force=false >/dev/null 2>&1
[ $? -eq 2 ] && ok "off --force=false is refused, not read as a boolean" \
  || bad "off --force=false was accepted"
[ -s "$TD3/appd-token" ] && ok "and it changed nothing on the way out" \
  || bad "a refused flag still destroyed the token"
rm -rf "$TD3"

# ⚠ AND THE SUCCESS PATH TAKES THE TOKEN WITH IT. `off` used to delete the id
# out of device.json and leave BOTH files sitting there, so a machine somebody
# had just decommissioned kept a working bearer token for the daemon - the same
# one /etc/huginn-appd/token holds, root-equivalent on the host - in a file
# nobody would ever look at again. Needs a listener, so it SKIPS LOUDLY rather
# than reporting green on a box where the port is taken.
#
# ⚠ THE STUB DAEMONS PROVE THEMSELVES, the way appd does (docs/dev/protocol-tls.md):
# the runner sends the token nowhere unproved, 127.0.0.1 included, so
# a plain-http stub would only ever hear the TLS hello. tls-stub.js serves a
# handler over https on a throwaway self-signed pair and answers /v1/challenge
# with the bound proof for the stub's token; the lanes below use it.
TLS_STUB=""
if openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 -subj /CN=huginn-appd \
     -keyout "$STUB_DIR/stub.key" -out "$STUB_DIR/stub.crt" >/dev/null 2>&1; then
  TLS_STUB="$STUB_DIR/tls-stub.js"
  cat > "$TLS_STUB" <<'JS'
const fs = require("fs"), https = require("https"), crypto = require("crypto"), path = require("path");
module.exports = (token, handler) => {
  const cert = fs.readFileSync(path.join(__dirname, "stub.crt"), "utf8");
  const key = fs.readFileSync(path.join(__dirname, "stub.key"), "utf8");
  const fp = new crypto.X509Certificate(cert).fingerprint256.replace(/:/g, "").toLowerCase();
  return https.createServer({ key, cert }, (q, r) => {
    const u = new URL(q.url, "https://stub");
    if (u.pathname !== "/v1/challenge") return handler(q, r);
    const proof = crypto.createHmac("sha256", token).update(`huginn-tls-v1:${u.searchParams.get("nonce")}:${fp}`, "utf8").digest("hex");
    r.writeHead(200, { "Content-Type": "application/json" });
    r.end(JSON.stringify({ version: "3.11.0", tls: { v: 1, fp, proof } }));
  });
};
JS
fi
TD2=$(mktemp -d)
SRV_PID=
if [ -n "$TLS_STUB" ]; then
  node -e '
const s = require(process.argv[1])("sometoken", (q, r) => { r.writeHead(200, {"Content-Type":"application/json"}); r.end("{}"); });
s.on("error", () => process.exit(1));
s.listen(8791, "127.0.0.1", () => { console.log("up"); });
setTimeout(() => process.exit(0), 20000);
' "$TLS_STUB" > "$TD2/srv.log" 2>&1 &
  SRV_PID=$!
fi
for _ in 1 2 3 4 5 6 7 8 9 10; do grep -q up "$TD2/srv.log" 2>/dev/null && break; sleep 0.3; done
if ! grep -q up "$TD2/srv.log" 2>/dev/null; then
  skip "off success path (no openssl for the stub's certificate, or could not listen on 127.0.0.1:8791)"
else
  printf '{"id":"22222222-2222-2222-2222-222222222222","url":"http://127.0.0.1:8791","scope":"work"}\n' > "$TD2/device.json"
  printf 'sometoken\n' > "$TD2/appd-token"
  SOFF=$(HUGINN_APPD_TOKEN= HUGINN_APPD_PLAINTEXT= HUGINN_DEVICE_DIR="$TD2" node client/huginn-device off 2>&1)
  grep -q "Removed from huginn" <<<"$SOFF" \
    && ok "off says so when the row really went" || bad "off on a live daemon said: $SOFF"
  [ ! -e "$TD2/device.json" ] && [ ! -e "$TD2/appd-token" ] \
    && ok "a successful off takes the config AND the token" \
    || bad "off left a live bearer token on a decommissioned machine"
fi
kill "$SRV_PID" 2>/dev/null; wait "$SRV_PID" 2>/dev/null
rm -rf "$TD2"

# ⚠ THE SIZE RULES, which decide whether a run's whole answer survives. A device
# streams stream-json with --include-partial-messages, so ONE line can carry a
# whole tool_result. Over the daemon's body cap the POST came back 413 and the
# WHOLE BATCH was lost — and if the terminal frame was in it, its retry was
# identically 413, so the ending could never be delivered: the chat sat running
# forever and the machine was blocked from every other job. Silent, permanent,
# and reserved for the runs with the most to say.
node -e '
const assert = require("assert");
// ⚠ THE TREE'S runner, not /opt/huginn's. This line named the live clone by
// absolute path, so a worktree or a branch ran its gate against whatever the
// deployment happened to hold - a green that says nothing about the code in
// front of you, which is the same lesson [8/8] exists for.
const r = require(process.cwd() + "/client/huginn-device");
const big = JSON.stringify({ type: "user", message: { content: [{ type: "tool_result", content: "x".repeat(400000) }] } });
const small = r.shrinkLine(big);
assert.ok(Buffer.byteLength(small) <= r.MAX_LINE_BYTES, "an oversized line was not shrunk");
const ev = JSON.parse(small);                       // still a valid event, not a fragment
assert.equal(ev.type, "user", "shrinking lost the event type");
assert.ok(JSON.stringify(ev).includes("were dropped"), "the truncation is not admitted");
const lines = Array.from({ length: 12 }, (_, i) => JSON.stringify({ n: i, pad: "y".repeat(30000) }));
const batches = r.batchLines(lines);
assert.ok(batches.length > 1, "12 x 30KB should not be one batch");
for (const b of batches) assert.ok(Buffer.byteLength(JSON.stringify(b)) <= r.MAX_BATCH_BYTES, "a batch exceeds the budget");
const order = batches.flat().map((l) => JSON.parse(l).n);
assert.deepEqual(order, [...Array(12).keys()], "batching reordered the output");
assert.deepEqual(r.batchLines([]), [], "an empty tail should post nothing");
' && ok "output is batched, shrunk in place, and kept in order" \
   || bad "the size rules do not hold — a large answer can still be lost"

# ⚠ WHICH ENGINE FAILED. Both terminal handlers hardcoded "claude", so a
# generate device's local-engine failure was reported as a claude failure -
# naming a program the machine does not run, and telling somebody to set a
# config key ("claude") this install does not have. The key is `llm`. And the
# stderr kept was the TAIL, which on the realistic failure (a missing shim) is
# node's stack, with the "Cannot find module '<path>'" headline thrown away.
node -e '
const assert = require("assert");
const r = require(process.cwd() + "/client/huginn-device");
const stack = "Error: Cannot find module \x27/srv/hl/bin/huginn-llm-shim.js\x27\n"
  + "    at Module._resolveFilename (node:internal/modules/cjs/loader:1234:15)\n"
  + "    at Module._load (node:internal/modules/cjs/loader:1056:27)\n"
  + "    at wrapModuleLoad (node:internal/modules/cjs/loader:220:24)";
const nf = r.notFoundText("generate", "kratos");
assert.ok(/local engine/.test(nf), "a generate failure must not be about claude: " + nf);
assert.ok(/"llm"/.test(nf), "it must name the config key this install has: " + nf);
assert.ok(!/claude/.test(nf), "claude is not on this machine: " + nf);
assert.ok(/claude/.test(r.notFoundText("ask", "kratos")), "an ask failure IS about claude");
const ex = r.exitedText("generate", "kratos", 1, stack);
assert.ok(!/claude/.test(ex), "a generate exit must not be about claude: " + ex);
assert.ok(/Cannot find module/.test(ex) && /huginn-llm-shim/.test(ex),
  "the HEAD of stderr names the file; the tail is stack: " + ex);
assert.ok(/claude exited 1/.test(r.exitedText("ask", "kratos", 1, "")), "ask keeps its wording");
' && ok "a local-engine failure is reported as a local-engine failure" \
   || bad "the runner still blames claude for the local engine, or keeps the wrong end of stderr"

# ⚠ A 401 IS NOT A BLIP, AND IT IS NOT A REASON TO KILL THE CHILD. permanent()
# matched only 400/403/404/413, so a token rotated or deleted mid-run fell into
# the retry branch and was re-POSTed every 500 ms for the life of the run
# (measured: 52 POSTs in 24.6 s, both finish() frames failing, `pending` growing
# the whole time) - and after `huginn device off --force` or `huginn uninstall`
# the child could no longer be cancelled either, because cancel rides on a
# successful POST. Widening permanent() to 401 is the WRONG fix: that branch
# kills the child, possibly mid-edit.
node -e '
const assert = require("assert");
const r = require(process.cwd() + "/client/huginn-device");
const four01 = new Error("POST /v1/devices/x/work/y/events → 401 unauthorized");
assert.equal(r.permanent(four01), false,
  "a 401 must not reach the branch that kills a live child");
assert.equal(r.authFailed(four01), true, "a 401 is a delivery failure");
assert.equal(r.authFailed(r.noTokenError("the token file is empty")), true,
  "the pre-flight no-token rejection is a delivery failure too");
assert.equal(r.authFailed(new Error("no appd token — the token file is empty")), false,
  "recognised by the FLAG on the Error, never by matching its prose");
assert.equal(r.authFailed(new Error("POST /x → 502 bad gateway")), false, "a 502 is a blip");
assert.equal(r.permanent(new Error("POST /x → 404 gone")), true, "404 still tears down");
assert.ok(r.retryDelayMs(1) >= 1000 && r.retryDelayMs(1) <= 2000, "the first retry backs off");
assert.ok(r.retryDelayMs(3) > r.retryDelayMs(1), "and it grows");
assert.equal(r.retryDelayMs(99), 30000, "capped, so a long outage is not a busy loop");
' && ok "a 401 stops delivery without stopping the child, and blips back off" \
   || bad "a 401 is still retried twice a second, or kills the run"

# ⚠ "KEEP ACT MODE WHILE LOCKED" — the one setting that decides whether a lock
# screen withdraws authority. Two facts wear the word `locked`: what the machine
# REPORTS (honest, rides every frame home) and what the POLICY may see (the
# owner's standing answer applied to it). gateLocked is the whole of the second,
# and the case matrix in shared/device-policy-cases.json is deliberately NOT
# involved: the lattice did not change, the signal feeding it did.
node -e '
const assert = require("assert");
const r = require(process.cwd() + "/client/huginn-device");
const REF = "this machine is locked, so it is read-only until someone unlocks it";
const work = (mode) => ({ id: "w", chatId: "c", prompt: "p", mode });

assert.equal(r.gateLocked(true,  false), true,  "locked + setting off must still gate");
assert.equal(r.gateLocked(true,  true),  false, "locked + setting on must NOT gate");
assert.equal(r.gateLocked(false, false), false, "unlocked is unlocked");
assert.equal(r.gateLocked(false, true),  false, "unlocked + setting on is still unlocked");
// ⚠ ONLY A REAL `true`. An absent key is every device.json written before this
// existed, and a truthy string is what a hand-edited "actWhileLocked": "no"
// would be - a machine running Bash unattended because it read a denial as
// consent.
assert.equal(r.gateLocked(true, undefined), true, "an absent setting is OFF");
assert.equal(r.gateLocked(true, "no"), true, "a string is not a yes");
assert.equal(r.gateLocked(true, 1), true, "nor is a 1");

assert.equal(r.refusal("own", r.gateLocked(true, false), "act"), REF,
  "the refusal a person already knows must not change wording");
assert.equal(r.refusal("own", r.gateLocked(true, true), "act"), null,
  "with the setting on, act runs while locked");
// It widens the LOCK and nothing else: a look machine is still a look machine.
assert.equal(r.refusal("look", r.gateLocked(true, true), "act"),
  "this machine is set to look, which cannot run act",
  "the setting must not sideways-widen the scope");
const granted = r.argvFor(work("act"), "own", r.gateLocked(true, true)).join(" ");
assert.ok(/--allowedTools [^-]*Bash/.test(granted), "act while locked must carry the act grant: " + granted);
const refused = r.argvFor(work("act"), "own", r.gateLocked(true, false)).join(" ");
assert.ok(/--disallowedTools [^-]*Bash/.test(refused), "act refused must keep the read-only argv: " + refused);
assert.equal(r.cwdFor("work", r.gateLocked(true, true), "/root-dir"), "/root-dir",
  "a work run keeps its root when the setting holds the scope up");
// And this runner still reports NO lock state of its own - a headless box has
// no session to lock, and inventing one is the fake signal the file refuses.
assert.equal(r.locked(), false, "the headless runner must not start claiming a lock");
' && ok "the act-while-locked gate is the only thing it changes" \
   || bad "the act-while-locked gate is wrong, or it moved the scope lattice"

# ⚠ AND IT SURVIVES THE ROUND TRIP, IN BOTH DIRECTIONS. A setting that can only
# be turned ON is a trapdoor, and one whose OFF never reaches the daemon leaves
# the pre-check granting act on a machine whose owner revoked it — the narrowing
# that does not travel. Needs a listener, so it SKIPS LOUDLY rather than
# reporting green on a box where it could not bind.
AW=$(mktemp -d)
cat > "$AW/stub.js" <<'STUB'
const fs = require("fs");
// Over TLS, proving itself for the token "tok" (tls-stub.js above).
const s = require(process.argv[4])("tok", (q, r) => {
  let b = ""; q.on("data", (c) => { b += c; });
  q.on("end", () => {
    fs.appendFileSync(process.argv[3], `${q.method} ${q.url} ${b}\n`);
    r.writeHead(q.method === "POST" ? 201 : 200, { "Content-Type": "application/json" });
    r.end(JSON.stringify({ id: "33333333-3333-3333-3333-333333333333", scope: "work" }));
  });
});
s.on("error", () => process.exit(1));
s.listen(0, "127.0.0.1", () => fs.writeFileSync(process.argv[2], String(s.address().port)));
setTimeout(() => process.exit(0), 30000);
STUB
AW_PORT=
STUB_DIRS+=("$AW")
if [ -n "$TLS_STUB" ]; then
  node "$AW/stub.js" "$AW/port" "$AW/reqs" "$TLS_STUB" >/dev/null 2>&1 &
  AW_PID=$!; STUB_PIDS+=("$AW_PID")
  AW_PORT=$(stub_port "$AW/port")
fi
if [ -z "$AW_PORT" ]; then
  skip "act-while-locked round trip (no openssl for the stub's certificate, or the stub could not bind)"
else
  printf 'tok\n' > "$AW/appd-token"
  HUGINN_APPD_TOKEN= HUGINN_APPD_PLAINTEXT= HUGINN_DEVICE_DIR="$AW" node client/huginn-device on \
    --url "http://127.0.0.1:$AW_PORT" --scope own --act-while-locked >/dev/null 2>&1
  node -e '
    const fs = require("fs");
    const c = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
    if (c.actWhileLocked !== true) { console.error("device.json: " + JSON.stringify(c.actWhileLocked)); process.exit(1); }
    const body = JSON.parse(fs.readFileSync(process.argv[2], "utf8").trim().split("\n").pop().replace(/^\S+ \S+ /, ""));
    if (body.actWhileLocked !== true) { console.error("enrol body: " + JSON.stringify(body)); process.exit(1); }
    if (body.locked !== false) { console.error("the reported lock state must stay honest: " + JSON.stringify(body)); process.exit(1); }
  ' "$AW/device.json" "$AW/reqs" \
    && ok "--act-while-locked is stored and enrolled with, and the reported lock stays honest" \
    || bad "--act-while-locked did not survive to the config or the wire"
  HUGINN_APPD_TOKEN= HUGINN_APPD_PLAINTEXT= HUGINN_DEVICE_DIR="$AW" node client/huginn-device on --no-act-while-locked >/dev/null 2>&1
  node -e '
    const fs = require("fs");
    const c = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
    if (c.actWhileLocked !== false) { console.error("device.json: " + JSON.stringify(c.actWhileLocked)); process.exit(1); }
    const body = JSON.parse(fs.readFileSync(process.argv[2], "utf8").trim().split("\n").pop().replace(/^\S+ \S+ /, ""));
    if (body.actWhileLocked !== false) { console.error("enrol body: " + JSON.stringify(body)); process.exit(1); }
  ' "$AW/device.json" "$AW/reqs" \
    && ok "--no-act-while-locked travels too: turning it off is not a local-only fact" \
    || bad "turning act-while-locked off did not reach the config or the daemon"
  HUGINN_DEVICE_DIR="$AW" node client/huginn-device on --act-while-locked=true >/dev/null 2>&1
  [ $? -eq 2 ] && ok "the =value spelling is refused, not read as a boolean" \
    || bad "--act-while-locked=true was accepted"
  HUGINN_DEVICE_DIR="$AW" node client/huginn-device on --act-while-locked --no-act-while-locked >/dev/null 2>&1
  [ $? -eq 2 ] && ok "asking for both at once is refused rather than resolved by order" \
    || bad "both spellings at once were silently resolved"
fi

echo "[local/8] the local tier: manager, shim, manifest, units"
node --check client/huginn-local && ok "huginn-local parses" || bad "huginn-local does not parse"
node --check client/huginn-llm-shim && ok "huginn-llm-shim parses" || bad "huginn-llm-shim does not parse"
# The shim's own suite: the claude-CLI contract, 0600 transcripts, and the
# engine identity check - the engine's key and the owner's prompt go only to
# the engine this tier started (or adopted), never to whatever holds its port.
# It stands up real listeners on that port: the engine, run from the tier's
# runtime/ directory, and squatters running another program and (as root)
# under another account. Captured, never piped (pipefail).
LS_OUT=$(node --test scripts/test-llm-shim.js 2>&1); LS_RC=$?
LS_N=$(grep -oE '^# pass [0-9]+' <<<"$LS_OUT" | grep -oE '[0-9]+')
LS_SKIP=$(grep -oE '^# skipped [0-9]+' <<<"$LS_OUT" | grep -oE '[0-9]+')
if [ "$LS_RC" -eq 0 ] && [ "${LS_N:-0}" -ge 14 ]; then
  ok "the llm shim's contract, transcripts and engine identity check (${LS_N} tests)"
  [ "${LS_SKIP:-0}" -gt 0 ] && skip "llm shim: ${LS_SKIP} test(s) need Linux, or root to listen as another account"
else
  bad "llm shim gate FAILED (exit $LS_RC, ${LS_N:-0} passed):"
  grep -E '^not ok|error:' <<<"$LS_OUT" | head -12 >&2
fi

LOCAL_V=$(grep -m1 "^const VERSION = " client/huginn-local | sed "s/.*'\(.*\)'.*/\1/")
SHIM_V=$(grep -m1 "^const VERSION = " client/huginn-llm-shim | sed "s/.*'\(.*\)'.*/\1/")
[ "$LOCAL_V" = "$SH_V" ] && ok "huginn-local says $LOCAL_V, same as the core" \
  || bad "huginn-local says $LOCAL_V but the core says $SH_V — they ship as one release"
[ "$SHIM_V" = "$SH_V" ] && ok "huginn-llm-shim says $SHIM_V, same as the core" \
  || bad "huginn-llm-shim says $SHIM_V but the core says $SH_V — they ship as one release"

# The embedded pins ARE the gated-bump mechanism; drift here means somebody
# edited one side without the generator, which is the road to an unreviewed
# runtime landing on a serving machine.
node scripts/gen-local-manifest.js --check >/dev/null \
  && ok "the embedded manifest matches shared/local-runtime.json" \
  || bad "manifest drift — run: node scripts/gen-local-manifest.js and READ the diff"

# The PERSISTENCE half: whether this install still serves after its owner logs
# out, and whether every surface says so. Driven through an injectable command
# runner rather than the real systemd, because every fact it decides is a fact
# about a machine nobody is sitting at — see the file's own header. Captured,
# never piped: this script runs under `set -o pipefail`.
LT_OUT=$(node --test scripts/test-local-tier.js 2>&1); LT_RC=$?
LT_N=$(grep -oE '^# pass [0-9]+' <<<"$LT_OUT" | grep -oE '[0-9]+')
if [ "$LT_RC" -eq 0 ] && [ "${LT_N:-0}" -ge 20 ]; then
  ok "the local tier's persistence gate (${LT_N} tests)"
else
  bad "local-tier gate FAILED (exit $LT_RC, ${LT_N:-0} passed):"
  grep -E '^not ok|error:' <<<"$LT_OUT" | head -12 >&2
fi

# The title hook's nested-claude guard (server/bin/huginn-claude-title). It needs
# a tmux pane to resolve a session name; outside one the script says SKIP and
# this lane prints that, loudly, rather than counting it green.
TCT_OUT=$(scripts/test-claude-title.sh 2>&1); TCT_RC=$?
case "$TCT_OUT" in
  SKIP*) echo "  skip  $TCT_OUT" ;;
  *) if [ "$TCT_RC" -eq 0 ]; then ok "title hook: ${TCT_OUT##*$'\n'}"
     else bad "title hook nested-claude guard FAILED:"; echo "$TCT_OUT" | head -8 >&2; fi ;;
esac

# The device-unit lesson, re-applied: a unit that drops the env var that moves
# its own files is a service that loops forever while systemd calls it healthy.
UNIT_LLM=$(HUGINN_LOCAL_DIR=/tmp/hl-gate node client/huginn-local unit --system --which llm)
echo "$UNIT_LLM" | grep -q 'Environment=HUGINN_LOCAL_DIR=/tmp/hl-gate' \
  && ok "the llm unit pins HUGINN_LOCAL_DIR" || bad "the llm unit drops HUGINN_LOCAL_DIR"
echo "$UNIT_LLM" | grep -q 'Environment=HOME=' \
  && ok "the llm unit pins HOME" || bad "the llm unit drops HOME"
UNIT_RUN=$(HUGINN_LOCAL_DIR=/tmp/hl-gate node client/huginn-local unit --system --which runner)
echo "$UNIT_RUN" | grep -q 'Environment=HUGINN_DEVICE_DIR=/tmp/hl-gate/device' \
  && ok "the runner unit pins HUGINN_DEVICE_DIR" || bad "the runner unit drops HUGINN_DEVICE_DIR"

HUGINN_LOCAL_DIR=/tmp/hl-gate node client/huginn-local on --clsas=G8 >/dev/null 2>&1
[ $? -eq 2 ] && ok "an unknown flag is refused, not ignored" || bad "an unknown flag was swallowed"

# `--purge` is the uninstall-hygiene door: the whole tier, not just the models.
# Asserted as a KNOWN flag - exit 1 "not set up", never exit 2 "unknown flag".
# A purge silently rejected as a typo looks exactly like a purge that ran and
# found nothing, which is the --scpoe lesson pointed at a delete.
PURGE_DIR=$(mktemp -d); rmdir "$PURGE_DIR"
HUGINN_LOCAL_DIR="$PURGE_DIR" node client/huginn-local off --purge --yes >/dev/null 2>&1
[ $? -eq 1 ] && ok "--purge is a known flag, refused only for want of an install" \
  || bad "--purge was rejected as an unknown flag"

# ⚠ AND IT REFUSES A DIRECTORY IT DOES NOT OWN. HUGINN_LOCAL_DIR is an argument
# somebody supplies and --purge is a recursive delete of whatever it names, so
# pointed at a home by a typo it would take the home.
GUARD=$(mktemp -d); mkdir -p "$GUARD/home/bin"
cp client/huginn-device "$GUARD/home/bin/huginn-device.js"
printf '{"mode":"managed","systemUnits":false}\n' > "$GUARD/home/local.json"
printf 'keepme\n' > "$GUARD/home/precious"
# Captured, never piped: this file runs under `set -o pipefail`, and the command
# under test EXITS NONZERO on purpose (a refused step is a failed step), so
# `node ... | grep -q` reports the node exit and the gate fails on a pass.
GOUT=$(HOME="$GUARD/home" HUGINN_LOCAL_DIR="$GUARD/home" \
  node client/huginn-local off --purge --yes 2>&1)
grep -q "does not own" <<<"$GOUT" \
  && ok "--purge refuses a HUGINN_LOCAL_DIR that is a home directory" \
  || bad "--purge did not refuse a home directory: $GOUT"
[ -f "$GUARD/home/precious" ] && ok "and the home survived it" \
  || bad "--purge deleted a home directory"
rm -rf "$GUARD"

# The same lesson on this side: a value-less flag written with an `=` fell
# through to the string branch, and every `if (flags.x)` here reads a non-empty
# string as yes - so `--purge-models=false` deleted the models.
HUGINN_LOCAL_DIR=/tmp/hl-gate node client/huginn-local off --purge-models=false >/dev/null 2>&1
[ $? -eq 2 ] && ok "--purge-models=false is refused, not read as a boolean" \
  || bad "--purge-models=false was accepted as a value"

# `plan` is the desktop's consent card: it must DECIDE everything and DO
# nothing. Both halves are asserted — the answer's shape, and the empty dir.
PLAN_DIR=$(mktemp -d)
HUGINN_LOCAL_DIR="$PLAN_DIR" node client/huginn-local plan --json | python3 -c '
import json, sys
p = json.load(sys.stdin)
assert ("refuse" in p) != ("downloads" in p), "exactly one of refuse/downloads"
assert p["deviceName"].endswith("-llm"), p["deviceName"]
assert p["services"] == ["huginn-local-llm", "huginn-local-runner"], p["services"]
' && ok "plan --json answers with a decision (refuse XOR downloads)" \
  || bad "plan --json is not a decision the desktop can render"
[ -z "$(ls -A "$PLAN_DIR")" ] && ok "plan wrote nothing — read-only as promised" \
  || bad "plan MUTATED its dir: $(ls -A "$PLAN_DIR" | head -3 | tr '\n' ' ')"
rm -rf "$PLAN_DIR"

# Modern node refuses to PARSE an unknown extension — `node --check x.tmp`
# dies with ERR_UNKNOWN_FILE_EXTENSION (esm/get_format; reproduced on this
# host's node 22.23.1, field-hit by the first Node-24 machine). Every fetch
# that syntax-checks its download must therefore download under a .js name.
[ "$(grep -c 'tmp="\$dest\.tmp\.js"' client/huginn.sh)" = 2 ] \
  && ok "sh fetches syntax-check under a .js temp name" \
  || bad "sh fetch temp name regressed — .tmp is unparseable on modern node"
# The ps1 side now has ONE fetch helper (see [5d/8]) instead of two inline
# copies, so this is asserted as a property rather than counted: every
# `node --check` in the file targets the helper's temp, and that temp is .js.
PS_CHK=$(grep -c '^[[:space:]]*node --check' client/huginn.ps1)
PS_JS=$(grep -c '^[[:space:]]*node --check \$tmp ' client/huginn.ps1)
[ "$PS_CHK" -gt 0 ] && [ "$PS_CHK" = "$PS_JS" ] \
  && grep -q '\$tmp = "\$Dest\.tmp\.js"' client/huginn.ps1 \
  && ok "ps1 fetches syntax-check under a .js temp name" \
  || bad "ps1 fetch temp name regressed — .tmp is unparseable on modern node"

# The delegation lane: parse + parity here; the LIVE path is the daily
# smoke's job. A tool promised in two shells must exist in both.
bash -n server/bin/huginn-llm && ok "huginn-llm parses" || bad "huginn-llm does not parse"
grep -q '^    llm) ssh -T' client/huginn.sh && grep -q "eq 'llm'" client/huginn.ps1 \
  && ok "both shells carry: llm" || bad "the llm verb is missing from a shell client"

# The headroom lane, same rule: a verb promised in two shells must have a
# renderer on the host, and setup.sh must actually install it — `huginn headroom`
# is nothing but an ssh to that file, so a missing install line answers the verb
# with "command not found" on a freshly set-up host. The renderer is pure python
# (its siblings are `python3 -c` inside single quotes, where one apostrophe ends
# the program), so its syntax check is a real one.
# compile(), not `python3 -m py_compile`: the module form writes a .pyc into a
# __pycache__ beside the file, and an untracked directory that appears every time
# the gates run is exactly the stray the nightly snapshot trips over.
python3 -c 'import sys; compile(open(sys.argv[1]).read(), sys.argv[1], "exec")' \
  server/bin/huginn-headroom 2>/dev/null \
  && ok "huginn-headroom compiles" || bad "huginn-headroom does not compile"
[ -x server/bin/huginn-headroom ] && ok "huginn-headroom is executable" \
  || bad "huginn-headroom is not executable — ssh would refuse to run it"
grep -q '^    headroom)' client/huginn.sh && grep -q "eq 'headroom'" client/huginn.ps1 \
  && ok "both shells carry: headroom" || bad "the headroom verb is missing from a shell client"
grep -q 'install_script .*bin/huginn-headroom' server/setup.sh \
  && ok "setup.sh installs huginn-headroom" \
  || bad "setup.sh does not install huginn-headroom — the verb would 'command not found'"
# What the two clients actually SEND. The whole verb is one ssh to the renderer,
# so a client that sends the wrong command line is the whole feature broken -- and
# a `--json` swallowed on the way (an empty argv element, a lost array, a flag
# eaten by PowerShell's parameter binder) looks exactly like a working verb.
# Its own stub ssh, so neither the [4/8] nor the [5/8] harness has to change.
HRT=$(mktemp -d)
cat > "$HRT/ssh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SSH_LOG"
exit 0
STUB
chmod +x "$HRT/ssh"
HRSH=$( export SSH_LOG="$HRT/log"; : > "$SSH_LOG"
        ( export PATH="$HRT:$PATH"
          . "$PWD/client/huginn.sh" >/dev/null 2>&1
          huginn headroom; huginn headroom --json ) >/dev/null 2>&1
        cat "$SSH_LOG" )
grep -q -- '-T .* huginn-headroom$' <<<"$HRSH" && grep -q -- 'huginn-headroom --json' <<<"$HRSH" \
  && ok "sh: headroom ssh -T's the renderer, with and without --json" \
  || bad "sh: headroom sent: $HRSH"
if command -v pwsh >/dev/null 2>&1; then
  HRPS=$( export SSH_LOG="$HRT/log2"; : > "$SSH_LOG"
          PATH="$HRT:$PATH" pwsh -NoProfile -Command \
            ". $PWD/client/huginn.ps1; huginn headroom; huginn headroom --json" >/dev/null 2>&1
          cat "$SSH_LOG" )
  grep -q -- '-T .* huginn-headroom$' <<<"$HRPS" && grep -q -- "huginn-headroom '--json'" <<<"$HRPS" \
    && ok "ps1: headroom sends the same, and --json survives the binder" \
    || bad "ps1: headroom sent: $HRPS"
else
  skip "ps1 headroom send check (no pwsh)"
fi
rm -rf "$HRT"

# It must degrade, not explode, against the daemon this host is running today:
# every appd before 3.0.0 404s /v1/headroom, and the renderer has to say WHICH
# version is missing rather than "not found" — the person reading it is the
# person who can deploy the daemon. Driven against a stub, so this holds on a
# host where appd is stopped, and on one already running 3.0.0.
HR_PF="$STUB_DIR/headroom.port"
python3 - "$HR_PF" "${HUGINN_TEST_HEADROOM_PORT:-0}" <<'STUB' >/dev/null 2>&1 &
import os, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(404); self.end_headers(); self.wfile.write(b'{"error":"not found"}')
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", int(sys.argv[2])), H)
# TLS with the scratch daemon certificate (see STUB_CERT at the top).
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); tls.load_cert_chain(os.environ["STUB_CERT"], os.environ["STUB_KEY"])
srv.socket = tls.wrap_socket(srv.socket, server_side=True)
# The port file is the lane's proof that the listener it is about to talk to is
# OURS. Written after bind, so it never appears for a stub that lost the port.
with open(sys.argv[1], "w") as fh: fh.write(str(srv.server_port))
srv.serve_forever()
STUB
HR_STUB=$!; STUB_PIDS+=("$HR_STUB")
HR_PORT=$(stub_port "$HR_PF")
if [ -z "${HR_PORT:-}" ]; then
  # LOUDLY, never silently: a stub that never bound would make every assertion
  # below read "connection refused" and the 404 check would fail for the wrong
  # reason, which is worse than not running it.
  skip "headroom daemon-too-old checks (the stub never bound a port)"
else
  HR_OUT=$(HUGINN_APPD_URL="https://127.0.0.1:$HR_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-headroom 2>&1); HR_RC=$?
  grep -q 'needs appd 3.0.0' <<<"$HR_OUT" && [ "$HR_RC" = 1 ] \
    && ok "headroom on an older daemon names the version it needs (exit 1)" \
    || bad "headroom on a 404 said: $HR_OUT (exit $HR_RC)"
fi
HR_DEAD=$(HUGINN_APPD_URL="https://127.0.0.1:1" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-headroom 2>&1); HR_RC=$?
[ "$HR_RC" = 2 ] \
  && ok "headroom exits 2 when nothing is answering (1 = appd is there but cannot serve it)" \
  || bad "headroom with no daemon exited $HR_RC: $HR_DEAD"
# ⚠ AND IT NEVER PRINTS THE TOKEN. Its failure paths were written by hand and the
# bearer token is one variable away from every string they emit — urllib carries
# the whole request, headers included, inside some of its exceptions, which is
# why this renderer prints its own message instead of the caught one.
if [ -r /etc/huginn-appd/token ]; then
  HR_TOK=$(tr -d '[:space:]' < /etc/huginn-appd/token)
  if [ -n "$HR_TOK" ] && grep -qF "$HR_TOK" <<<"$HR_OUT$HR_DEAD"; then
    bad "headroom printed the bearer token on a failure path"
  else
    ok "headroom failure paths print no credential"
  fi
else
  skip "headroom token-leak check (no readable /etc/huginn-appd/token here)"
fi
kill "$HR_STUB" 2>/dev/null

# What the two clients SEND for archive/revive. The verb is one ssh to the host
# renderer, so a client that sends the wrong command line is the whole feature
# broken — and a flag eaten on the way (an empty argv element, a lost array, a
# `--now` swallowed by PowerShell's parameter binder) looks exactly like a
# working verb from the caller's side.
ART=$(mktemp -d)
cat > "$ART/ssh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SSH_LOG"
exit 0
STUB
chmod +x "$ART/ssh"
ARSH=$( export SSH_LOG="$ART/log"; : > "$SSH_LOG"
        ( export PATH="$ART:$PATH"
          . "$PWD/client/huginn.sh" >/dev/null 2>&1
          huginn archive; huginn archive testsess; huginn archive testsess --now
          huginn revive testsess ) >/dev/null 2>&1
        cat "$SSH_LOG" )
grep -q -- '-T .* huginn-archive$' <<<"$ARSH" \
  && ok "sh: bare archive ssh -T's the renderer with NO empty argument" \
  || bad "sh: bare archive sent: $ARSH"
grep -q -- "huginn-archive testsess" <<<"$ARSH" && grep -q -- "huginn-archive testsess --now" <<<"$ARSH" \
  && ok "sh: archive carries the session name, and --now survives" || bad "sh: archive sent: $ARSH"
grep -q -- "huginn-archive revive testsess" <<<"$ARSH" \
  && ok "sh: revive reaches the renderer" || bad "sh: revive sent: $ARSH"
# ⚠ A NAME REACHES A REMOTE SHELL. Both verbs refuse anything outside their
# allow-list BEFORE it is interpolated, and this is the assertion that says so:
# nothing at all may be sent.
ARBAD=$( export SSH_LOG="$ART/logbad"; : > "$SSH_LOG"
         ( export PATH="$ART:$PATH"
           . "$PWD/client/huginn.sh" >/dev/null 2>&1
           huginn archive 'a;rm -rf /'; huginn revive 'b$(whoami)' ) >/dev/null 2>&1
         cat "$SSH_LOG" )
[ -z "$ARBAD" ] && ok "sh: a shell-shaped name is refused before it is sent anywhere" \
  || bad "sh: sent a refused name: $ARBAD"
if command -v pwsh >/dev/null 2>&1; then
  ARPS=$( export SSH_LOG="$ART/log2"; : > "$SSH_LOG"
          PATH="$ART:$PATH" pwsh -NoProfile -Command \
            ". $PWD/client/huginn.ps1; huginn archive; huginn archive testsess; huginn archive testsess --now; huginn revive testsess" >/dev/null 2>&1
          cat "$SSH_LOG" )
  grep -q -- '-T .* huginn-archive$' <<<"$ARPS" \
    && ok "ps1: bare archive sends the same bare renderer call" || bad "ps1: bare archive sent: $ARPS"
  grep -q -- "huginn-archive 'testsess' '--now'" <<<"$ARPS" \
    && ok "ps1: --now survives the parameter binder" || bad "ps1: archive --now sent: $ARPS"
  grep -q -- "huginn-archive revive 'testsess'" <<<"$ARPS" \
    && ok "ps1: revive reaches the renderer" || bad "ps1: revive sent: $ARPS"
else
  skip "ps1 archive send check (no pwsh)"
fi
rm -rf "$ART"

# The archive lane. Same rule as headroom — a verb promised in two shells must
# have a renderer on the host and an install line for it — plus one this verb has
# that no other does: the daemon REFUSES an archive in prose ("answer the waiting
# question first, then archive the session"), and the whole reason the call is
# made host-side is so that sentence survives. A client that printed its own
# guess instead would look identical from the outside.
bash -n server/bin/huginn-archive && ok "huginn-archive parses" || bad "huginn-archive does not parse"
[ -x server/bin/huginn-archive ] && ok "huginn-archive is executable" \
  || bad "huginn-archive is not executable — ssh would refuse to run it"
grep -q 'install_script .*bin/huginn-archive' server/setup.sh \
  && ok "setup.sh installs huginn-archive" \
  || bad "setup.sh does not install huginn-archive — the verb would 'command not found'"
# ⚠ ITS PYTHON LIVES INSIDE `python3 -c ' ... '`, so ONE apostrophe anywhere in it
# closes the program and the shell starts parsing python. Nothing but reading the
# real file can catch that — extracting the block to a .py to test it cannot.
AP_BAD=$(awk "/python3 -c '/{inpy=1; next} /^' /{inpy=0} inpy" server/bin/huginn-archive | grep -c "'")
[ "$AP_BAD" = 0 ] \
  && ok "huginn-archive's embedded python carries no apostrophe" \
  || bad "huginn-archive has $AP_BAD apostrophe line(s) inside python3 -c '...' — the program ends there"

# End to end against a stub daemon, the way the headroom lane does it: this
# renderer is the ONLY implementation of what an archive looks like, in either
# client, so a parse check would be most of it untested.
AR_PF="$STUB_DIR/archive.port"
python3 - "$AR_PF" "${HUGINN_TEST_ARCHIVE_PORT:-0}" <<'ARSTUB' &
import json, os, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
ROWS = {"max": 64, "archives": [
    {"id": "0123abcd-0000-4000-8000-00000000abcd", "tmuxName": "trainer",
     "title": "Archive session feature", "cwd": "/root/projects/app", "model": "claude-opus-4-5",
     "resumeCommand": "cd '/root/projects/app' && claude --resume 0123abcd-0000-4000-8000-00000000abcd",
     "archivedAt": 1, "endedAt": 2, "lastMessage": "suite green",
     "transcriptBytes": 4096, "transcriptTruncated": False,
     "revivedAt": None, "revivedAs": None, "live": False, "transcriptPresent": True},
    {"id": "2222abcd-0000-4000-8000-00000000abcd", "tmuxName": "swept",
     "title": "Old conversation", "cwd": "/root/projects/app",
     "resumeCommand": "cd '/root/projects/app' && claude --resume 2222abcd-0000-4000-8000-00000000abcd",
     "archivedAt": 1, "endedAt": 2, "lastMessage": "",
     "transcriptBytes": 0, "transcriptTruncated": False,
     "revivedAt": None, "revivedAs": None, "live": False, "transcriptPresent": False}]}
class H(BaseHTTPRequestHandler):
    def _send(self, code, obj):
        b = json.dumps(obj).encode()
        self.send_response(code); self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        self._send(200, ROWS) if self.path == "/v1/archive" else self._send(404, {"error": "no"})
    def do_POST(self):
        if self.path.endswith("/revive"):
            self._send(201, {"ok": True, "name": "trainer2", "resumed": True, "restoredTranscript": True})
        elif "attention" in self.path:
            self._send(409, {"error": "answer the waiting question first, then archive the session"})
        else:
            self._send(202, {"ok": True, "id": "x", "archived": False, "pending": True, "queued": True})
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", int(sys.argv[2])), H)
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); tls.load_cert_chain(os.environ["STUB_CERT"], os.environ["STUB_KEY"])
srv.socket = tls.wrap_socket(srv.socket, server_side=True)
with open(sys.argv[1], "w") as fh: fh.write(str(srv.server_port))
srv.serve_forever()
ARSTUB
AR_STUB=$!; STUB_PIDS+=("$AR_STUB")
AR_PORT=$(stub_port "$AR_PF")
if [ -z "${AR_PORT:-}" ]; then
  # LOUDLY, never silently: a stub that never bound would make every assertion
  # below fail for the wrong reason.
  skip "archive renderer checks (the stub never bound a port)"
else
  AR_LIST=$(HUGINN_APPD_URL="https://127.0.0.1:$AR_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-archive 2>&1)
  grep -q "claude --resume 0123abcd" <<<"$AR_LIST" \
    && ok "the list prints the resume command, which is the whole point of the row" \
    || bad "archive list had no resume command: $AR_LIST"
  # ⚠ THE ONE THING A ROW MUST NOT BE QUIET ABOUT. Claude Code deletes its own
  # transcripts after cleanupPeriodDays, and a revive past that comes back with
  # amnesia — so a row with nothing kept has to say so before somebody tries.
  grep -q "transcript gone" <<<"$AR_LIST" \
    && ok "a row whose transcript is gone says so instead of offering a hollow revive" \
    || bad "archive list was silent about a missing transcript: $AR_LIST"
  # THE REFUSAL, VERBATIM. This is why the call is made on the host at all.
  AR_409=$(HUGINN_APPD_URL="https://127.0.0.1:$AR_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-archive attention 2>&1)
  grep -q "answer the waiting question first" <<<"$AR_409" \
    && ok "a refused archive repeats the daemon's sentence, not a client guess" \
    || bad "archive refusal was rewritten client-side: $AR_409"
  AR_REV=$(HUGINN_APPD_URL="https://127.0.0.1:$AR_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-archive revive trainer 2>&1)
  grep -q "revived as trainer2" <<<"$AR_REV" \
    && ok "revive resolves a NAME to an id host-side and reports the name it got" \
    || bad "revive by name did not work: $AR_REV"
  # A name nobody archived must not become a POST at all.
  AR_MISS=$(HUGINN_APPD_URL="https://127.0.0.1:$AR_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-archive revive nosuchname 2>&1)
  grep -q "nothing archived under" <<<"$AR_MISS" \
    && ok "reviving a name that was never archived says so" || bad "revive of an unknown name: $AR_MISS"
fi
AR_DEAD=$(HUGINN_APPD_URL="https://127.0.0.1:1" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-archive 2>&1); AR_RC=$?
[ "$AR_RC" = 2 ] \
  && ok "archive exits 2 when nothing is answering (1 = appd is there but cannot serve it)" \
  || bad "archive with no daemon exited $AR_RC: $AR_DEAD"
# ⚠ AND IT NEVER PRINTS THE TOKEN, the same failure headroom was audited for: the
# bearer is one variable away from every string these paths emit.
if [ -r /etc/huginn-appd/token ]; then
  AR_TOK=$(tr -d '[:space:]' < /etc/huginn-appd/token)
  if [ -n "$AR_TOK" ] && grep -qF "$AR_TOK" <<<"${AR_LIST:-}${AR_DEAD}${AR_409:-}"; then
    bad "huginn-archive printed the bearer token on a failure path"
  else
    ok "huginn-archive failure paths print no credential"
  fi
else
  skip "archive token-leak check (no readable /etc/huginn-appd/token here)"
fi
kill "$AR_STUB" 2>/dev/null

# The projects lane. Same rule as headroom/archive above -- a verb promised in
# two shells must have a renderer on the host and an install line for it -- plus
# the one thing that makes this renderer different from all of them: it is the
# ONLY implementation of what a project looks like in either shell, and it also
# WRITES (new / spawn / msg / end). A parse check would leave every write path
# untested, so it is driven end to end against a stub daemon like the archive
# lane below it.
#
# It is node, not bash-around-python3: the bodies it POSTs are JSON objects built
# from argv, and building JSON in a single-quoted `python3 -c` inside bash is the
# quoting trap huginn-rounds already carries a warning about. `node --check` is
# therefore the real syntax gate here.
node --check server/bin/huginn-projects 2>/dev/null \
  && ok "huginn-projects parses" || bad "huginn-projects does not parse"
[ -x server/bin/huginn-projects ] && ok "huginn-projects is executable" \
  || bad "huginn-projects is not executable — ssh would refuse to run it"
# The sh side writes its case as an alternation (`projects|project)`), so match
# the verb as a case ALTERNATIVE the way [3/8] does -- a bare `^    projects)`
# here would go red for a spelling that is correct.
grep -qE '^[[:space:]]+([a-z]+\|)*projects(\||\))' client/huginn.sh && grep -q "eq 'projects'" client/huginn.ps1 \
  && ok "both shells carry: projects" || bad "the projects verb is missing from a shell client"
grep -q 'install_script .*bin/huginn-projects' server/setup.sh \
  && ok "setup.sh installs huginn-projects" \
  || bad "setup.sh does not install huginn-projects — the verb would 'command not found'"
# `--help` is the one path that must work with no daemon, no token and no
# network: it is what somebody types when the verb did something they did not
# expect. It must exit 0 (a help screen is not an error) and name every verb,
# because the grammar lives nowhere else -- the clients forward argv untouched.
PJ_HELP=$(server/bin/huginn-projects --help 2>&1); PJ_RC=$?
PJ_MISS=
for v in list show new spawn msg end; do
  grep -qE "^  huginn-projects $v" <<<"$PJ_HELP" || PJ_MISS="$PJ_MISS $v"
done
[ "$PJ_RC" = 0 ] && [ -z "$PJ_MISS" ] \
  && ok "huginn-projects --help exits 0 and documents every verb" \
  || bad "huginn-projects --help exited $PJ_RC, missing verbs:${PJ_MISS:- none}"

# What the two clients actually SEND. The whole verb is one ssh to the renderer,
# so a client that drops an argument (an empty argv element from a bare verb, a
# flag eaten by PowerShell's parameter binder, a lost array) looks exactly like a
# working verb from the caller's side.
PJT=$(mktemp -d)
cat > "$PJT/ssh" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$SSH_LOG"
exit 0
STUB
chmod +x "$PJT/ssh"
PJSH=$( export SSH_LOG="$PJT/log"; : > "$SSH_LOG"
        ( export PATH="$PJT:$PATH"
          . "$PWD/client/huginn.sh" >/dev/null 2>&1
          huginn projects; huginn projects show sensor; huginn projects --json ) >/dev/null 2>&1
        cat "$SSH_LOG" )
grep -q -- '-T .* huginn-projects$' <<<"$PJSH" \
  && ok "sh: bare projects ssh -T's the renderer with NO empty argument" \
  || bad "sh: bare projects sent: $PJSH"
grep -q -- 'huginn-projects show sensor' <<<"$PJSH" && grep -q -- 'huginn-projects --json' <<<"$PJSH" \
  && ok "sh: projects carries its sub-verb and --json" || bad "sh: projects sent: $PJSH"
if command -v pwsh >/dev/null 2>&1; then
  PJPS=$( export SSH_LOG="$PJT/log2"; : > "$SSH_LOG"
          PATH="$PJT:$PATH" pwsh -NoProfile -Command \
            ". $PWD/client/huginn.ps1; huginn projects; huginn projects show sensor; huginn projects --json" >/dev/null 2>&1
          cat "$SSH_LOG" )
  grep -q -- '-T .* huginn-projects$' <<<"$PJPS" \
    && ok "ps1: bare projects sends the same bare renderer call" || bad "ps1: bare projects sent: $PJPS"
  grep -q -- "huginn-projects 'show' 'sensor'" <<<"$PJPS" && grep -q -- "huginn-projects '--json'" <<<"$PJPS" \
    && ok "ps1: the sub-verb and --json survive the parameter binder" || bad "ps1: projects sent: $PJPS"
else
  skip "ps1 projects send check (no pwsh)"
fi
rm -rf "$PJT"

# End to end against a stub daemon. Port 0 like every other stub here (see the
# note by stub_port): these gates run beside a live appd and beside each other,
# so no fixed number is ever provably free.
PJ_PF="$STUB_DIR/projects.port"
PJ_404_PF="$STUB_DIR/projects404.port"
PJ_REQ=$(mktemp)
python3 - "$PJ_PF" "${HUGINN_TEST_PROJECTS_PORT:-0}" "$PJ_REQ" <<'PJSTUB' &
import json, os, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
LOG = sys.argv[3]
# ⚠ THE MANIFEST IS PART OF THE FIXTURE NOW, because `spawn` is an APPROVAL:
# the renderer reads the project, takes the rev the proposal is at, and posts
# {approve:true, manifestRev}. A fixture with no manifest could only test the
# refusal path.
P1 = {"id": "aaaaaaaa-0000-4000-8000-00000000aaaa", "name": "Sensor board",
      "cwd": "/root/projects/sensor-board", "createdAt": 1789459900,
      "status": "proposed",
      "manifest": {"rev": 2, "spawnedRev": 0, "summary": "docs and repo",
                   "sessions": [{"role": "docs", "firstPrompt": "write the README"},
                                {"role": "repo", "firstPrompt": "tidy the tree"}]},
      "lead": {"name": "sensor-board/lead", "state": "busy"},
      "members": [{"name": "sensor-board/docs", "role": "docs", "state": "idle"},
                  {"name": "sensor-board/repo", "role": "repo", "state": "attention",
                   "needsYou": True}]}
# Not proposed: the project somebody types `spawn` at before the lead has
# written a plan, which is the commonest way that verb is reached too early.
P2 = {"id": "bbbbbbbb-0000-4000-8000-00000000bbbb", "name": "status page",
      "cwd": "/root/projects/status-page", "createdAt": 1789000000, "endedAt": 1789400000,
      "status": "drafting", "manifest": {"rev": 0, "sessions": []},
      "lead": {"name": "status-page/lead"}, "members": []}
# The one whose spawn refuses HUNDREDS of members — see the flood assertion.
P3 = {"id": "cccccccc-0000-4000-8000-00000000cccc", "name": "flood cluster",
      "cwd": "/root/projects/app", "createdAt": 1789459000, "status": "proposed",
      "manifest": {"rev": 1, "spawnedRev": 0, "summary": "many",
                   "sessions": [{"role": "flood", "firstPrompt": "x"}]},
      "lead": {"name": "flood-cluster/lead"}, "members": []}
BY_ID = {P1["id"]: P1, P2["id"]: P2, P3["id"]: P3}
DASH = {"project": P1, "updatedAt": 1789460500,
        "members": [{"name": "sensor-board/lead", "role": "lead", "state": "busy", "turns": 12},
                    {"name": "sensor-board/docs", "role": "docs", "state": "idle", "turns": 3},
                    {"name": "sensor-board/repo", "role": "repo", "state": "attention",
                     "needsYou": True, "turns": 7}]}
class H(BaseHTTPRequestHandler):
    def _log(self, body=b""):
        # The BODY is logged too: what the client SENDS is the whole of H1/H2,
        # and a request log that only carried the path could not tell a spawn
        # that approves from one that posts a member list.
        with open(LOG, "a") as fh:
            fh.write("%s %s %s\n" % (self.command, self.path, body.decode("utf-8", "replace")))
    def _send(self, code, obj):
        b = json.dumps(obj).encode()
        self.send_response(code); self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        self._log()
        if self.path == "/v1/projects":
            self._send(200, {"projects": [P1, P2, P3]})
        elif self.path.endswith("/dashboard"):
            self._send(200, DASH)
        elif self.path.startswith("/v1/projects/"):
            # The detail route is an ENVELOPE — {project, row, live} — and the
            # record inside it is what carries the manifest.
            rec = BY_ID.get(self.path.rsplit("/", 1)[-1])
            self._send(200, {"project": rec, "row": rec, "live": []}) if rec \
                else self._send(404, {"error": "no such project"})
        else:
            self._send(404, {"error": "no"})
    def do_POST(self):
        n = int(self.headers.get("content-length") or 0)
        sent = self.rfile.read(n) if n else b""
        self._log(sent)
        if self.path.startswith("/v1/projects/" + P3["id"]) and self.path.endswith("/spawn"):
            # A spawn that refused HUNDREDS of members: >64 KB of rendered output
            # on a code path that ends in a non-zero exit. See the assertion.
            self._send(200, {"ok": False, "spawned": [],
                             "failed": [{"role": "r%03d" % i,
                                         "reason": "refused because " + ("x" * 100)}
                                        for i in range(800)] +
                                       [{"role": "last", "reason": "THE-LAST-LINE"}]})
            return
        if self.path.endswith("/spawn"):
            # A PARTIAL spawn on purpose: HTTP 200 with one member started and
            # one refused is the daemon's documented normal failure, and the
            # renderer has to survive it in both directions (say which is
            # missing, and not report success).
            self._send(200, {"ok": False, "spawned": [{"role": "docs", "name": "sensor-board/docs"}],
                             "failed": [{"role": "repo",
                                         "reason": "a tmux session called sensor-board-repo already exists"}]})
        elif self.path.endswith("/message"):
            self._send(202, {"ok": True})
        else:
            self._send(201, P1)
    def do_DELETE(self):
        self._log()
        # `refused` is what the daemon added for a member whose dialog was in
        # the way: it is still running, with no project behind it.
        self._send(200, {"ok": True, "mode": "graceful", "ended": ["sensor-board-lead", "sensor-board-docs"],
                         "refused": [{"name": "sensor-board-repo", "claudeName": "sensor-board/repo",
                                      "why": "it is sitting on a permission dialog"}]})
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", int(sys.argv[2])), H)
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); tls.load_cert_chain(os.environ["STUB_CERT"], os.environ["STUB_KEY"])
srv.socket = tls.wrap_socket(srv.socket, server_side=True)
with open(sys.argv[1], "w") as fh: fh.write(str(srv.server_port))
srv.serve_forever()
PJSTUB
PJ_STUB=$!; STUB_PIDS+=("$PJ_STUB")
python3 - "$PJ_404_PF" "${HUGINN_TEST_PROJECTS_404_PORT:-0}" <<'PJ404' >/dev/null 2>&1 &
import os, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(404); self.end_headers(); self.wfile.write(b'{"error":"not found"}')
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", int(sys.argv[2])), H)
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); tls.load_cert_chain(os.environ["STUB_CERT"], os.environ["STUB_KEY"])
srv.socket = tls.wrap_socket(srv.socket, server_side=True)
with open(sys.argv[1], "w") as fh: fh.write(str(srv.server_port))
srv.serve_forever()
PJ404
PJ_404_STUB=$!; STUB_PIDS+=("$PJ_404_STUB")
# A third stub: HTTP 200 with a body that is not JSON. See the assertion below.
PJ_JUNK_PF="$STUB_DIR/projectsjunk.port"
python3 - "$PJ_JUNK_PF" "${HUGINN_TEST_PROJECTS_JUNK_PORT:-0}" <<'PJJUNK' >/dev/null 2>&1 &
import os, ssl, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200); self.end_headers()
        self.wfile.write(b'<html>502 Bad Gateway</html>')
    def log_message(self, *a): pass
srv = HTTPServer(("127.0.0.1", int(sys.argv[2])), H)
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); tls.load_cert_chain(os.environ["STUB_CERT"], os.environ["STUB_KEY"])
srv.socket = tls.wrap_socket(srv.socket, server_side=True)
with open(sys.argv[1], "w") as fh: fh.write(str(srv.server_port))
srv.serve_forever()
PJJUNK
PJ_JUNK_STUB=$!; STUB_PIDS+=("$PJ_JUNK_STUB")
PJ_PORT=$(stub_port "$PJ_PF")
PJ_404_PORT=$(stub_port "$PJ_404_PF")
PJ_JUNK_PORT=$(stub_port "$PJ_JUNK_PF")
if [ -z "${PJ_PORT:-}" ] || [ -z "${PJ_404_PORT:-}" ] || [ -z "${PJ_JUNK_PORT:-}" ]; then
  # LOUDLY, never silently: a stub that never bound would make every assertion
  # below fail for the wrong reason.
  skip "projects renderer checks (a stub never bound a port)"
else
  PJ_LIST=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-projects 2>&1)
  grep -q "Sensor board" <<<"$PJ_LIST" && grep -qE "2 members" <<<"$PJ_LIST" \
    && ok "the list names each project and counts its members" \
    || bad "projects list did not render the fixture: $PJ_LIST"
  # ⚠ THE ONE FACT THE LIST EXISTS FOR. A cluster of twelve sessions is unreadable
  # unless the line says which of them is stopped waiting for a person; a count
  # that silently drops `needsYou` looks identical to a cluster that is fine.
  # ON THE PROJECT'S OWN LINE, not just in the footer total: a renderer that
  # dropped the row's count still printed "1 needs you" at the bottom, and the
  # assertion passed while the line somebody actually reads had lost it.
  grep -q "Sensor board.*1 needs you" <<<"$PJ_LIST" \
    && ok "a member waiting on a person is counted on the project's line" \
    || bad "projects list hid a waiting member: $PJ_LIST"
  # The lead's own state, on the same line: a lead that died is why nothing is
  # being proposed, and it is not a member so the member counts never show it.
  grep -qE "lead (busy|working)" <<<"$PJ_LIST" \
    && ok "the lead's state rides the project line" || bad "no lead state in: $PJ_LIST"
  PJ_SHOW=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-projects show "Sensor board" 2>&1)
  grep -q "docs" <<<"$PJ_SHOW" && grep -q "repo" <<<"$PJ_SHOW" && grep -q "needs you" <<<"$PJ_SHOW" \
    && ok "show renders the member table with the waiting member marked" \
    || bad "projects show: $PJ_SHOW"
  # ⚠ THE ATTACH NAME IS NOT THE PEER NAME. A member is `<slug>/<role>` to its
  # peers and `<slug>-<role>` to tmux, because a slash is not a tmux name
  # character. A hint that printed the peer name would not attach anything --
  # `huginn sensor-board/repo` takes the first path segment for a session name and
  # CREATES a new session beside the project, which is the worst possible answer
  # to "how do I look at this one".
  grep -q "huginn sensor-board-lead" <<<"$PJ_SHOW" && ! grep -q "huginn sensor-board/" <<<"$PJ_SHOW" \
    && ok "show suggests the tmux session name, not the peer name, for attaching" \
    || bad "show's attach hint: $(grep -F 'to attach' <<<"$PJ_SHOW")"
  # A NAME is resolved host-side, exactly like `huginn-archive revive <name>`,
  # so neither client has to parse the list in bash AND in PowerShell.
  PJ_MISS2=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-projects show nosuchproject 2>&1)
  grep -q "no project" <<<"$PJ_MISS2" \
    && ok "show of an unknown project says so instead of 404-ing" || bad "show unknown: $PJ_MISS2"
  # ⚠⚠ WHAT `new` SENDS IS THE WHOLE VERB. The daemon requires `kind` (one of
  # projectsLib.KINDS) and a non-empty `brief`, and this renderer sent NEITHER —
  # so every create from a terminal came back "kind is one of software, infra,
  # …" and the only way to make a project was a phone or a desktop, while the
  # gate stayed green because nothing here ever created one.
  : > "$PJ_REQ"
  PJ_NEW=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
           server/bin/huginn-projects new "Gate cluster" --brief 'size the gate work' 2>&1); PJ_RC=$?
  PJ_NEW_BODY=$(grep -F 'POST /v1/projects ' "$PJ_REQ" | head -1)
  [ "$PJ_RC" = 0 ] && grep -q '"kind":"other"' <<<"$PJ_NEW_BODY" \
    && grep -q '"brief":"size the gate work"' <<<"$PJ_NEW_BODY" \
    && ok "new sends the kind (default other) and the brief the daemon requires" \
    || bad "new sent: ${PJ_NEW_BODY:-nothing} (exit $PJ_RC) / printed: $PJ_NEW"
  : > "$PJ_REQ"
  PJ_KIND=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
            server/bin/huginn-projects new "Gate cluster" --kind hardware --brief - <<<'from stdin' 2>&1)
  grep -q '"kind":"hardware"' "$PJ_REQ" && grep -q 'from stdin' "$PJ_REQ" \
    && ok "--kind travels, and --brief - reads the brief from stdin" \
    || bad "new --kind/--brief - sent: $(cat "$PJ_REQ") / printed: $PJ_KIND"
  # ⚠ AND A BRIEF IS NOT OPTIONAL, because it is the whole first message the
  # lead gets. Refused HERE so the message can name the flag that answers it —
  # and nothing may reach the wire.
  : > "$PJ_REQ"
  PJ_NOBRIEF=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
               server/bin/huginn-projects new "No brief" 2>&1); PJ_RC=$?
  [ "$PJ_RC" != 0 ] && grep -q -- "--brief" <<<"$PJ_NOBRIEF" && ! grep -q "POST" "$PJ_REQ" \
    && ok "new without a brief is refused before anything is sent" \
    || bad "new with no brief exited $PJ_RC: $PJ_NOBRIEF / sent: $(cat "$PJ_REQ")"
  # ⚠⚠ AND SPAWN IS AN APPROVAL. The daemon reads `{approve:true, manifestRev}`
  # and NOTHING else — the members are the lead's plan, at the rev the owner
  # saw. This renderer used to post `{members}` with no approval, so the verb
  # answered "approve must be true — spawning is the owner's decision" 100% of
  # the time; the old gate asserted the member:role GRAMMAR and never the body.
  : > "$PJ_REQ"
  PJ_SPAWN=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
             server/bin/huginn-projects spawn "Sensor board" 2>&1); PJ_RC=$?
  PJ_SPAWN_BODY=$(grep -F "POST /v1/projects/aaaaaaaa-0000-4000-8000-00000000aaaa/spawn" "$PJ_REQ" | head -1)
  grep -q '"approve":true' <<<"$PJ_SPAWN_BODY" && grep -q '"manifestRev":2' <<<"$PJ_SPAWN_BODY" \
    && ok "spawn approves the proposal at the rev the project is actually on" \
    || bad "spawn sent: ${PJ_SPAWN_BODY:-nothing} / printed: $PJ_SPAWN"
  grep -q '"members"' <<<"$PJ_SPAWN_BODY" \
    && bad "spawn still sends a member list the daemon does not read" \
    || ok "and it sends no member list of its own"
  # A member list typed at it is refused in the renderer's own words, because
  # it was documented for two releases and it is what a finger types.
  : > "$PJ_REQ"
  PJ_PAIR=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
            server/bin/huginn-projects spawn "Sensor board" docs:docs --prompt 'x' 2>&1); PJ_RC=$?
  [ "$PJ_RC" != 0 ] && grep -qi "no members" <<<"$PJ_PAIR" && ! grep -q "POST" "$PJ_REQ" \
    && ok "the old member:role spelling is refused, and sends nothing at all" \
    || bad "spawn with a pair exited $PJ_RC: $PJ_PAIR / sent: $(cat "$PJ_REQ")"
  # ⚠ AND A PROJECT WITH NO PROPOSAL IS NOT A SPAWN. "this project is drafting,
  # not proposed" is true and has no next step in it; the next step is the lead.
  : > "$PJ_REQ"
  PJ_NOTPROP=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
               server/bin/huginn-projects spawn "status page" 2>&1); PJ_RC=$?
  [ "$PJ_RC" != 0 ] && grep -q "no proposal to approve" <<<"$PJ_NOTPROP" && ! grep -q "POST" "$PJ_REQ" \
    && ok "spawning a project the lead has not proposed yet says so, and posts nothing" \
    || bad "spawn of a drafting project exited $PJ_RC: $PJ_NOTPROP / sent: $(cat "$PJ_REQ")"
  PJ_SPAWN=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
             server/bin/huginn-projects spawn "Sensor board" 2>&1); PJ_RC=$?
  # ⚠ HTTP 200 IS NOT "IT WORKED". The daemon reports a member that could not
  # start inside a 200 body; a renderer that passed that through as success
  # hands a script a half-born cluster and tells it the cluster is up.
  grep -q "sensor-board-repo already exists" <<<"$PJ_SPAWN" && [ "$PJ_RC" != 0 ] \
    && ok "a partial spawn names the member that did not start, and exits non-zero" \
    || bad "partial spawn exited $PJ_RC: $PJ_SPAWN"
  # ⚠ A NON-ZERO EXIT MUST NOT EAT THE OUTPUT. Node's stdout is ASYNCHRONOUS
  # when it is a pipe on POSIX -- and a pipe is the normal case here, because both
  # clients run this renderer as `ssh -T <host> huginn-projects` and capture or
  # page what comes back -- so a buffered write followed by process.exit() is
  # DISCARDED. A short reply hides it completely; this drives the exiting path
  # with >64 KB (a spawn that refused 800 members) through a pipe and asserts the
  # LAST line survived. Only the tail is kept, so a failure does not dump 90 KB.
  PJ_FLOOD=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
             server/bin/huginn-projects spawn "flood cluster" 2>&1 | cat | tail -3)
  grep -q "THE-LAST-LINE" <<<"$PJ_FLOOD" \
    && ok "a long reply on the non-zero-exit path survives the pipe" \
    || bad "output was truncated by the exit; tail was: $PJ_FLOOD"
  # ⚠⚠ A REMEDY THAT CANNOT BE RUN IS WORSE THAN NONE. `end` used to delete the
  # record and print "end them with: huginn projects end <name> --now" — and
  # `resolve()` reads the LIST, which no longer holds the project it has just
  # deleted, so that command answered "no project called …" every single time,
  # for the name AND for the id. Meanwhile the lead, a real claude, was left
  # running with no project behind it. The default now winds the sessions down
  # through the daemon's own `?end=1`, and anything still running is named with
  # a command that resolves: a tmux name.
  : > "$PJ_REQ"
  PJ_END=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
           server/bin/huginn-projects end "Sensor board" 2>&1); PJ_RC=$?
  grep -q "DELETE /v1/projects/aaaaaaaa-0000-4000-8000-00000000aaaa?end=1" "$PJ_REQ" \
    && ok "end winds the sessions down by default (the daemon's ?end=1)" \
    || bad "end sent: $(cat "$PJ_REQ")"
  grep -q "huginn projects end" <<<"$PJ_END" \
    && bad "end still prints a remedy that cannot resolve the project it deleted" \
    || ok "and it no longer names a command that cannot resolve"
  grep -q "sensor-board-repo" <<<"$PJ_END" && grep -q "permission dialog" <<<"$PJ_END" \
    && grep -q "huginn kill sensor-board-repo" <<<"$PJ_END" && [ "$PJ_RC" != 0 ] \
    && ok "a member that could not be wound down is named, with a command that works, and exits non-zero" \
    || bad "end (exit $PJ_RC) printed: $PJ_END"
  : > "$PJ_REQ"
  PJ_ENDNOW=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
              server/bin/huginn-projects end "Sensor board" --now 2>&1)
  grep -q "?end=now" "$PJ_REQ" \
    && ok "--now asks for the outright end, not the graceful one it used to send" \
    || bad "end --now sent: $(cat "$PJ_REQ") / printed: $PJ_ENDNOW"
  : > "$PJ_REQ"
  PJ_KEEP=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" \
            server/bin/huginn-projects end "Sensor board" --keep-sessions 2>&1)
  grep -qE "DELETE /v1/projects/[0-9a-f-]+ " "$PJ_REQ" && ! grep -q "end=" "$PJ_REQ" \
    && grep -q "sensor-board-lead" <<<"$PJ_KEEP" \
    && ok "--keep-sessions ends nothing and NAMES the sessions it left running" \
    || bad "end --keep-sessions sent: $(cat "$PJ_REQ") / printed: $PJ_KEEP"
fi
# ⚠ AN OLDER DAEMON IS NOT A BROKEN ONE. /v1/projects does not exist before the
# Wave 3 appd, and "404" on its own sends somebody looking for a bug in the
# renderer. One line, naming the daemon, and its own exit code so a script can
# branch on it.
PJ_OLD=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_404_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-projects 2>&1); PJ_RC=$?
[ "$PJ_RC" = 3 ] && grep -qi "huginn-appd" <<<"$PJ_OLD" \
  && ok "projects on a daemon without the feature exits 3 and says which daemon" \
  || bad "projects on a 404 exited $PJ_RC: $PJ_OLD"
# ⚠ AND A 200 THAT IS NOT JSON MUST NOT DRAW THE EMPTY STATE. A truncated body
# or a proxy error page arrives as a SUCCESSFUL status with junk in it, and the
# renderer would otherwise print "No projects." — a sentence somebody acts on,
# and a lie. Worse than an error, because it looks like an answer.
PJ_JUNK=$(HUGINN_APPD_URL="https://127.0.0.1:$PJ_JUNK_PORT" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-projects 2>&1); PJ_RC=$?
[ "$PJ_RC" != 0 ] && ! grep -q "No projects" <<<"$PJ_JUNK" \
  && ok "a 200 that is not JSON is an error, not an empty list" \
  || bad "projects on a non-JSON 200 exited $PJ_RC: $PJ_JUNK"
PJ_DEAD=$(HUGINN_APPD_URL="https://127.0.0.1:1" HUGINN_APPD_TLS_CERT="$STUB_CERT" server/bin/huginn-projects 2>&1); PJ_RC=$?
[ "$PJ_RC" = 2 ] \
  && ok "projects exits 2 when nothing is answering (3 = appd is there but too old)" \
  || bad "projects with no daemon exited $PJ_RC: $PJ_DEAD"
# ⚠ AND IT NEVER PRINTS THE TOKEN, the same failure headroom and archive were
# audited for: the bearer is one variable away from every string these paths emit.
if [ -r /etc/huginn-appd/token ]; then
  PJ_TOK=$(tr -d '[:space:]' < /etc/huginn-appd/token)
  if [ -n "$PJ_TOK" ] && grep -qF "$PJ_TOK" <<<"${PJ_LIST:-}${PJ_DEAD}${PJ_OLD}${PJ_JUNK}${PJ_BAD:-}"; then
    bad "huginn-projects printed the bearer token on a failure path"
  else
    ok "huginn-projects failure paths print no credential"
  fi
else
  skip "projects token-leak check (no readable /etc/huginn-appd/token here)"
fi
kill "$PJ_STUB" "$PJ_404_STUB" "$PJ_JUNK_STUB" 2>/dev/null
rm -f "$PJ_REQ"

echo "[projects-live/8] create a project, approve a spawn, and end it — against a REAL daemon"
# ⚠⚠ WHY A REAL DAEMON AND NOT ANOTHER STUB. The two HIGHs of the 2026-09-19
# review were both "the renderer sends a body the daemon does not accept":
# `new` sent neither `kind` nor `brief` and `spawn` sent neither `approve` nor
# `manifestRev`, so BOTH verbs failed 100% of the time — and every check above
# stayed green, because a stub answers whatever it is written to answer. A stub
# can only ever assert what this file already believes. So the write half of the
# grammar is driven end to end against `server/appd/huginn-appd.js` out of THIS
# TREE, which is the only thing that knows what the routes really require.
#
# ⚠ AND THE DAEMON IS BARE. Its own scratch HOME, DATA, STATE_DIR and CLAUDE_DIR
# (so there is no .credentials.json to read and no account to poll), no telegram
# script, an FCM key that does not exist, and a PRIVATE tmux socket — never the
# operator's. `claude` is shadowed by a stand-in, exactly like the appd suite's
# own project tests, so nothing spawned here costs a token or touches the real
# ~/.claude. It is killed in the EXIT trap with every other stub.
PJL=$(mktemp -d); STUB_DIRS+=("$PJL")
PJL_SOCK="huginn-cligate-$$"
STUB_TMUX+=("$PJL_SOCK")
if ! command -v tmux >/dev/null 2>&1 || [ ! -f server/appd/huginn-appd.js ]; then
  skip "projects lifecycle (no tmux, or no daemon in this tree)"
elif [ ! -r /etc/huginn-appd/token ]; then
  # `huginn-projects` reads /etc/huginn-appd/token with no override (by design:
  # the renderer runs ON the host, which is where the token lives), so a private
  # daemon has to be given the SAME token to be talked to at all. Unreadable
  # here means this check cannot run — loudly, never silently.
  skip "projects lifecycle (no readable /etc/huginn-appd/token to match)"
else
  mkdir -p "$PJL/data" "$PJL/state" "$PJL/home" "$PJL/claude" "$PJL/work" "$PJL/bin"
  cp /etc/huginn-appd/token "$PJL/token"; chmod 600 "$PJL/token"
  # ⚠ THE PROJECTS DIRECTORY IS TRUSTED ONCE, THE WAY AN OPERATOR DOES IT. Since
  # projects got a folder of their own (R4), `new` with no --cwd makes
  # $HOME/projects/<slug> — not the daemon's WORKDIR, whose auto-trust does not
  # travel to children — and the daemon refuses a directory Claude Code has not
  # trusted. Claude Code reads trust up the tree, so one entry for the projects
  # dir in this daemon's scratch config (CLAUDE_DIR + ".json") covers it. The
  # lane failed on exactly this from R4 until 2026-10-12.
  printf '{"projects":{"%s":{"hasTrustDialogAccepted":true}}}\n' "$PJL/home/projects" > "$PJL/claude.json"
  # The stand-in for `claude`. The launcher runs `claude --name … ; exec "$SHELL" -l`,
  # so a stand-in earlier on the daemon's PATH is the only way to intercept it.
  # It answers --version (so nothing that probes the binary hangs) and otherwise
  # just holds the pane open.
  cat > "$PJL/bin/claude" <<'FAKECLAUDE'
#!/usr/bin/env bash
case " $* " in *" --version "*) echo "0.0.0-gate (stand-in)"; exit 0 ;; esac
exec sleep 600
FAKECLAUDE
  chmod +x "$PJL/bin/claude"
  # The kernel picks the port, the same rule every stub here follows — except
  # that appd takes a number rather than binding 0, so it is probed and handed
  # over. A daemon that then fails to bind simply never answers /v1/ping and the
  # lane SKIPS instead of asserting against somebody else's listener.
  PJL_PORT=$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1]);s.close()')
  # ⚠ NOT `env -i`. A tmux with NO ENVIRONMENT sanitises its own format output:
  # `list-sessions -F '#{session_name}\t…'` comes back with every TAB rewritten
  # as `_`, so the daemon parses one field, decides every session name is
  # unaddressable, and then `sessionExists()` is false for sessions that plainly
  # exist — a project whose end ends nothing, with nothing in the log that says
  # why. The environment is inherited and overridden instead, exactly as the
  # daemon's own test suite does it: what makes this daemon BARE is HOME,
  # CLAUDE_DIR, DATA and STATE_DIR pointing at scratch, not an empty environ.
  env PATH="$PJL/bin:$PATH" \
      HOME="$PJL/home" \
      HUGINN_APPD_PORT="$PJL_PORT" \
      HUGINN_APPD_BIND=127.0.0.1 \
      HUGINN_APPD_DATA="$PJL/data" \
      HUGINN_APPD_TOKEN_FILE="$PJL/token" \
      HUGINN_APPD_STATE_DIR="$PJL/state" \
      HUGINN_APPD_CLAUDE_DIR="$PJL/claude" \
      HUGINN_APPD_TMUX_SOCKET="$PJL_SOCK" \
      HUGINN_APPD_WORKDIR="$PJL/work" \
      HUGINN_APPD_TELEGRAM_SCRIPT= \
      HUGINN_FCM_KEY="$PJL/nonexistent-fcm.json" \
      node server/appd/huginn-appd.js > "$PJL/daemon.log" 2>&1 &
  PJL_PID=$!; STUB_PIDS+=("$PJL_PID")
  PJL_URL="http://127.0.0.1:$PJL_PORT"
  # The renderer speaks HTTPS to it and pins ITS certificate, minted into its
  # scratch data dir on first start; the staging helper below stays on loopback
  # plain HTTP, which this daemon allows from loopback.
  PJL_TLS_URL="https://127.0.0.1:$PJL_PORT" PJL_CERT="$PJL/data/tls/cert.pem"
  PJL_UP=
  # ⚠ PROBED THROUGH THE RENDERER, not with a bare curl: this daemon wants the
  # bearer on every route including /v1/ping, and a curl carrying it would put
  # the token on a command line every user on the box can read in /proc. The
  # renderer reads the file itself, and a `list` that returns 0 also proves the
  # exact path the rest of this lane uses.
  for _ in $(seq 1 100); do
    HUGINN_APPD_URL="$PJL_TLS_URL" HUGINN_APPD_TLS_CERT="$PJL_CERT" server/bin/huginn-projects list >/dev/null 2>&1 && { PJL_UP=1; break; }
    kill -0 "$PJL_PID" 2>/dev/null || break
    sleep 0.2
  done
  if [ -z "$PJL_UP" ]; then
    skip "projects lifecycle (the daemon did not come up: $(tail -2 "$PJL/daemon.log" | tr '\n' ' '))"
  else
    pj () { HUGINN_APPD_URL="$PJL_TLS_URL" HUGINN_APPD_TLS_CERT="$PJL_CERT" server/bin/huginn-projects "$@" 2>&1; }
    PJL_NAME="Gate cluster $$"
    # ⚠ NO --cwd: the daemon auto-trusts its own WORKDIR, and every other
    # directory has to have been trusted in Claude Code first (the folder-trust
    # dialog blocks session registration entirely). Pointing this at a real
    # project directory would make the check depend on the operator's
    # ~/.claude.json.
    PJL_NEW=$(pj new "$PJL_NAME" --kind software --brief 'the gate made this; it will be ended in a moment'); PJL_RC=$?
    if [ "$PJL_RC" != 0 ]; then
      bad "creating a project against the real daemon failed (exit $PJL_RC): $PJL_NEW"
    else
      ok "new creates a project against the real daemon (kind + brief are accepted)"
    fi
    grep -q "its lead session is" <<<"$PJL_NEW" \
      && ok "and it names the lead session it launched" || bad "new printed: $PJL_NEW"
    tmux -L "$PJL_SOCK" ls -F '#S' 2>/dev/null | grep -q -- "-lead$" \
      && ok "the lead is a real tmux session on the private socket" \
      || bad "no lead session: $(tmux -L "$PJL_SOCK" ls 2>&1 | tr '\n' ' ')"
    # THE PROPOSAL, staged through the daemon's OWN editor route — the same
    # PATCH the desktop's manifest editor uses, re-validated by the same parser
    # the lead's block goes through. That is the setup; the thing under test is
    # the approval below.
    PJL_REV=$(HUGINN_TOKEN="$(cat "$PJL/token")" PJL_URL="$PJL_URL" python3 - "$PJL_NAME" <<'PROPOSE'
import json, os, sys, urllib.request
base, tok, want = os.environ["PJL_URL"], os.environ["HUGINN_TOKEN"], sys.argv[1]
def call(path, method="GET", body=None):
    req = urllib.request.Request(base + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": "Bearer " + tok, "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.loads(r.read() or b"{}")
rows = call("/v1/projects")["projects"]
pid = [r for r in rows if r["name"] == want][0]["id"]
rec = call("/v1/projects/" + pid)["project"]
saved = call("/v1/projects/" + pid, "PATCH", {"rev": rec["rev"], "manifest": {
    "type": "software", "scope": "the gate", "summary": "one session: docs",
    "sessions": [{"role": "docs", "firstPrompt": "write one line and stop", "cwd": None}]}})
print("%s %s" % (pid, saved["manifest"]["rev"]))
PROPOSE
)
    PJL_ID=${PJL_REV%% *}; PJL_MREV=${PJL_REV##* }
    if [ -z "$PJL_ID" ] || [ "$PJL_ID" = "$PJL_REV" ]; then
      bad "could not stage a proposal on the real daemon: $PJL_REV"
    else
      ok "a proposal is on offer (manifest rev $PJL_MREV)"
      # ⚠⚠ THE CHECK H1/H2 EXISTED TO CATCH. This is the verb failing in the
      # field: the daemon requires {approve:true, manifestRev} and the renderer
      # sent {members}, so every spawn from a terminal answered "approve must be
      # true — spawning is the owner's decision".
      PJL_SPAWN=$(pj spawn "$PJL_NAME"); PJL_RC=$?
      [ "$PJL_RC" = 0 ] && grep -q "spawned in" <<<"$PJL_SPAWN" && grep -q "docs" <<<"$PJL_SPAWN" \
        && ok "spawn approves the proposal and the daemon creates the member" \
        || bad "spawn against the real daemon exited $PJL_RC: $PJL_SPAWN"
      tmux -L "$PJL_SOCK" ls -F '#S' 2>/dev/null | grep -q -- "-docs$" \
        && ok "and the member is a real tmux session too" \
        || bad "no member session: $(tmux -L "$PJL_SOCK" ls 2>&1 | tr '\n' ' ')"
    fi
    # ⚠ AND IT ENDS WHAT IT MADE. `--now` is the outright end; the record goes
    # and so do the sessions, which is exactly what the old default did NOT do.
    PJL_END=$(pj end "$PJL_NAME" --now); PJL_RC=$?
    [ "$PJL_RC" = 0 ] && grep -q "its sessions were ended" <<<"$PJL_END" \
      && ok "end --now takes the record AND the sessions with it" \
      || bad "end --now against the real daemon exited $PJL_RC: $PJL_END"
    PJL_LEFT=$(tmux -L "$PJL_SOCK" ls -F '#S' 2>/dev/null | tr '\n' ' ')
    [ -z "$PJL_LEFT" ] && ok "nothing of the cluster is left running" \
      || bad "these sessions outlived the project: $PJL_LEFT"
    # The bare-daemon claim, asserted rather than assumed: a gate that quietly
    # read the operator's credentials or spent quota would be a gate nobody
    # should run.
    grep -qiE "oauth|credential|ccusage|anthropic\.com" "$PJL/daemon.log" \
      && bad "the gate's daemon touched credentials or usage: $(grep -iE 'oauth|credential|ccusage|anthropic\.com' "$PJL/daemon.log" | head -2)" \
      || ok "the gate's daemon stayed bare (no credential, account or usage work in its log)"
  fi
  kill "$PJL_PID" 2>/dev/null
  tmux -L "$PJL_SOCK" kill-server 2>/dev/null
fi

echo "[uninstall/8] the server first, and only huginn's own files"
# WHY: `huginn uninstall` is the one verb that deletes a person's files, and the
# two ways it can be wrong are both silent. It can leave the tokens (the whole
# point of it), or it can take something that was never huginn's - a general SSH
# key, somebody else's line in .bashrc, another Host stanza. Driven against an
# UNREACHABLE host on purpose: an uninstaller does not get a second run, so that
# is the path that has to finish and still tell the truth.
UD=$(mktemp -d)
mkdir -p "$UD/.huginn" "$UD/.config/huginn" "$UD/.ssh"
cp client/huginn.sh "$UD/.huginn/huginn.sh"
cp client/huginn-device "$UD/.huginn/huginn-device"
printf '{"id":"33333333-3333-3333-3333-333333333333","url":"http://127.0.0.1:1","scope":"work","name":"gate"}\n' \
  > "$UD/.config/huginn/device.json"
printf 'sometoken\n' > "$UD/.config/huginn/appd-token"
printf '# mine\nexport EDITOR=vim\n[ -f ~/.huginn/huginn.sh ] && source ~/.huginn/huginn.sh\nalias ll="ls -l"\n' > "$UD/.bashrc"
printf 'Host other\n  HostName 10.0.0.9\n\nHost huginn\n  HostName 10.0.0.1\n  IdentityFile %s/.ssh/id_ed25519\n\nHost last\n  HostName 10.0.0.8\n' "$UD" > "$UD/.ssh/config"
printf 'PRIVATE\n' > "$UD/.ssh/id_ed25519"
printf 'ssh-ed25519 AAAA me@laptop\n' > "$UD/.ssh/id_ed25519.pub"
UOUT=$(HOME="$UD" bash -c 'source "$HOME/.huginn/huginn.sh"; huginn uninstall --all --yes' 2>&1)

grep -q '33333333-3333-3333-3333-333333333333' <<<"$UOUT" \
  && ok "uninstall names the row it could not retire" \
  || bad "uninstall was silent about a stranded device row"
[ ! -e "$UD/.huginn" ] && [ ! -e "$UD/.config/huginn/appd-token" ] \
  && ok "uninstall leaves neither the client nor the token" \
  || bad "uninstall left huginn files behind"
if grep -q 'EDITOR=vim' "$UD/.bashrc" && grep -q 'ls -l' "$UD/.bashrc" \
   && ! grep -q 'huginn.sh' "$UD/.bashrc"; then
  ok "uninstall takes its profile line and nothing else"
else
  bad ".bashrc after uninstall: $(tr '\n' '|' < "$UD/.bashrc")"
fi
# ⚠ THE KEY. install.sh REUSES ~/.ssh/id_ed25519 when it is already there, so
# after the fact nothing can tell its key from the one somebody has used for
# five years - and deleting the wrong one locks them out of every host they have.
[ -f "$UD/.ssh/id_ed25519" ] \
  && ok "--all keeps a key that is not provably huginn's" \
  || bad "--all deleted a general-purpose SSH key"
if grep -q 'Host other' "$UD/.ssh/config" && grep -q 'Host last' "$UD/.ssh/config" \
   && ! grep -q 'Host huginn' "$UD/.ssh/config"; then
  ok "--all removes the huginn stanza and leaves the others"
else
  bad "ssh config after --all: $(tr '\n' '|' < "$UD/.ssh/config")"
fi
# The same key, renamed to something that says whose it is, IS removed - the
# other half of the rule, or the flag would just never do anything.
UD2=$(mktemp -d); mkdir -p "$UD2/.huginn" "$UD2/.ssh"
cp client/huginn.sh "$UD2/.huginn/huginn.sh"
printf 'Host huginn\n  HostName 10.0.0.1\n  IdentityFile %s/.ssh/id_ed25519_huginn\n' "$UD2" > "$UD2/.ssh/config"
printf 'PRIVATE\n' > "$UD2/.ssh/id_ed25519_huginn"
printf 'ssh-ed25519 AAAA me@laptop\n' > "$UD2/.ssh/id_ed25519_huginn.pub"
HOME="$UD2" bash -c 'source "$HOME/.huginn/huginn.sh"; huginn uninstall --all --yes' >/dev/null 2>&1
[ ! -e "$UD2/.ssh/id_ed25519_huginn" ] && [ ! -e "$UD2/.ssh/id_ed25519_huginn.pub" ] \
  && ok "--all removes a key whose NAME says it is huginn's" \
  || bad "--all kept a key that is provably huginn's"
rm -rf "$UD" "$UD2"

# The desktop is a layer on top of huginn core, which includes the CLI (owner
# rule 2026-10-15). So the desktop's uninstallers remove the DESKTOP and nothing
# the core owns: not the CLI in ~/.huginn, not the device row (the core adopted
# the app's device id), not the local-AI tier. They once did all three, and
# uninstalling the app retired the core's own device.
NSI=mobile/app-desktop/packaging/huginn-desktop-kt.nsi
REL=mobile/scripts/release-desktop.sh
if [ -f "$NSI" ] && [ -f "$REL" ]; then
  UNSEC=$(awk '/^Section "Uninstall"/{on=1} on{print} /^SectionEnd/{if(on)exit}' "$NSI" | tr -d '\r' | grep -v '^[[:space:]]*;')
  HYG=$(awk '/BEGIN huginn-uninstall-hygiene/{on=1} on{print} /END huginn-uninstall-hygiene/{exit}' "$REL" | grep -v '^[[:space:]]*#')
  BAD=
  for pat in '.huginn' 'v1/devices' 'huginn-local' 'UnLocalService' 'systemd/user'; do
    printf '%s' "$UNSEC" | grep -qF -- "$pat" && BAD="$BAD nsi:$pat"
    printf '%s' "$HYG" | grep -qF -- "$pat" && BAD="$BAD deb:$pat"
  done
  [ -z "$BAD" ] \
    && ok "the desktop uninstallers leave the core, the CLI, the device and the local tier alone" \
    || bad "a desktop uninstaller touches what huginn core owns:$BAD"
  # (The .deb's purge removes it AS the home's owner: scripts/test-home-writes.sh runs it.)
  printf '%s' "$UNSEC" | grep -qF 'RMDir /r "$R1"' && printf '%s' "$HYG" | grep -qF 'rm -rf -- "$h/.config/huginn-desktop-kt"' \
    && ok "and both still remove the app's settings (the plaintext token)" \
    || bad "a desktop uninstaller no longer removes the app's settings"
else
  skip "desktop uninstaller scope (no $NSI in this tree)"
fi

echo "[shells/8] the shells, windows and servers people have (scripts/test-client-shells.sh and its two neighbours)"
# zsh, bash 3.2, a person's own aliases, 40 columns, no ssh set up, a server older
# than the client, a word too many, completion in both clients. -attack: what goes
# wrong around the bash client. -update: what `huginn update` may put in place, in both. -links: settings files that are links.
for SH_T in test-client-shells test-client-shells-attack test-client-verbs test-client-core-verbs test-client-update test-client-links; do
  SH_OUT=$(bash "scripts/$SH_T.sh" 2>&1); SH_RC=$?
  SH_N=$(grep -c '^  ok ' <<<"$SH_OUT")
  if [ "$SH_RC" -eq 0 ] && [ "$SH_N" -gt 0 ]; then
    ok "$SH_T: $SH_N checks"
    grep '^  SKIP' <<<"$SH_OUT" >&2
  else
    bad "$SH_T FAILED (exit $SH_RC):"; grep -E '^  (FAIL|SKIP)' <<<"$SH_OUT" | head -20 | cut -c1-400 >&2
  fi
done

echo "[hardening/8] the host scripts: no token on argv, a proved daemon, clean model output, safe home writes, bounded gates"
# Five gates of their own, each runnable alone and each with its own WHY: the
# appd token never rides a command line (scripts/test-no-token-argv.sh), and
# goes only to a listener that proves it holds the daemon's key
# (test-appd-pin.sh); huginn-llm never hands the terminal a control sequence
# (test-llm-output.sh); setup.sh/uninstall.sh and the desktop purge never write
# through a link in a home (test-home-writes.sh); and the build and release
# scripts keep their scratch files private and every wait bounded
# (test-build-gates.sh). The server's own scripts and both installers are held
# to the cases that broke them: cc's arguments by position, huginn-ask's quoted
# unit environment, the tmux backup series, a quoted IdentityFile, PowerShell
# 5.1's quote stripping and rename through the daemon. The Windows desktop's
# JNA native ships signed beside the jars and is never unpacked into %TEMP%
# (test-jna-windows.sh). Their SKIPs are repeated here, loudly, never counted green.
for g in test-no-token-argv test-appd-pin test-llm-output test-home-writes test-build-gates \
         test-cc-args test-ask-unit-env test-tmux-backup test-ssh-identityfile test-ps51-quotes test-rename-route \
         test-jna-windows; do
  G_OUT=$(bash "scripts/$g.sh" 2>&1); G_RC=$?
  G_N=$(grep -c '^  ok ' <<<"$G_OUT")
  if [ "$G_RC" -eq 0 ] && [ "$G_N" -gt 0 ]; then
    ok "$g: $G_N checks"
    grep '^  SKIP' <<<"$G_OUT" | sed "s/^  SKIP  /  SKIP  $g: /" >&2
  else
    bad "$g FAILED (exit $G_RC):"; grep -E '^  (FAIL|SKIP)' <<<"$G_OUT" | head -12 >&2
  fi
done

echo "[8/8] what is actually DEPLOYED on this host, vs what is in the tree"
# ⚠ WHY THIS EXISTS. On 2026-08-25 a live headless device was found
# running the PRE-SECURITY-FIX runner — `allows()` failing open on an unknown
# mode, and `--resume` fed unvalidated into argv — while reporting version
# 0.10.1, the same number as the fixed code. The fixes were committed, released
# and tested; they had simply never been copied to /usr/local/share/huginn-cli,
# which is what devices install FROM. A version string is not evidence of
# content, and nothing compared the two.
#
# Same shape as server/bin: /usr/local/bin/huginn-{rounds,devices} are COPIES,
# not symlinks, and `huginn-sync` does not carry them, so they drift silently.
#
# Skips LOUDLY off this host rather than failing on somebody else's machine.
DRIFT=0
# The version a file CLAIMS, from whichever of the three spellings it uses. Empty
# for the server-side renderers, which carry none.
ver_of () {
  grep -m1 -oE "^(HUGINN_VERSION=|\\\$script:HUGINN_VERSION = |const VERSION = )'[0-9]+\.[0-9]+\.[0-9]+'" "$1" \
    2>/dev/null | grep -oE '[0-9]+\.[0-9]+\.[0-9]+'
}
check_deployed () {   # $1 = repo path, $2 = installed path
  if [ ! -f "$2" ]; then skip "not installed here: $2"; return; fi
  # Compared with line endings stripped: `.gitattributes` keeps `*.ps1` CRLF in
  # the tree while `huginn-sync` lands LF on the host, so a byte compare called
  # huginn.ps1 stale on every gate run with zero content difference (cli 1.3.0).
  if cmp -s <(tr -d '\r' < "$1") <(tr -d '\r' < "$2"); then ok "deployed matches tree: $2"; return; fi
  # ⚠ THE TWO WAYS THESE DIFFER ARE NOT THE SAME BUG. The 2026-08-25 one was same
  # VERSION, different CONTENT: a file that lies about what it holds, and nothing
  # but this comparison can catch it. A tree that is simply AHEAD of the deployed
  # copy is a release that has not shipped yet — the normal state of this
  # directory between a version bump and `huginn-sync`, and failing on it would
  # mean every in-progress branch shows a red gate for being in progress, which
  # is how a gate stops being read. So the version decides which of the two this
  # is, and only the dangerous one is a failure. Files with no version constant
  # keep the plain comparison.
  local tv dv
  tv=$(ver_of "$1"); dv=$(ver_of "$2")
  if [ -n "$tv" ] && [ -n "$dv" ] && [ "$tv" != "$dv" ]; then
    skip "not shipped yet: $2 is $dv, the tree is $tv (huginn-sync after the release)"
    return
  fi
  bad "DEPLOYED IS STALE: $2 differs from $1"; DRIFT=1
}
check_deployed client/huginn-device      /usr/local/share/huginn-cli/huginn-device
check_deployed client/huginn.sh          /usr/local/share/huginn-cli/huginn.sh
check_deployed client/huginn.ps1         /usr/local/share/huginn-cli/huginn.ps1
check_deployed client/huginn-local       /usr/local/share/huginn-cli/huginn-local
check_deployed client/huginn-llm-shim    /usr/local/share/huginn-cli/huginn-llm-shim
check_deployed server/bin/huginn-rounds  /usr/local/bin/huginn-rounds
check_deployed server/bin/huginn-llm     /usr/local/bin/huginn-llm
check_deployed server/bin/huginn-devices /usr/local/bin/huginn-devices
check_deployed server/bin/huginn-headroom /usr/local/bin/huginn-headroom
check_deployed server/bin/huginn-archive  /usr/local/bin/huginn-archive
check_deployed server/bin/huginn-projects /usr/local/bin/huginn-projects
check_deployed server/lib/state-table.json /usr/local/lib/huginn/state-table.json
check_deployed server/lib/state-table.sh   /usr/local/lib/huginn/state-table.sh
check_deployed server/lib/state-table.py   /usr/local/lib/huginn/state-table.py
check_deployed server/lib/state-table.js   /usr/local/lib/huginn/state-table.js
[ "$DRIFT" -eq 0 ] || echo "       (install the ones above, or devices keep receiving the old file)" >&2

echo
[ "$FAIL" = 0 ] && echo "client gates: PASS" || { echo "client gates: FAIL" >&2; exit 1; }
