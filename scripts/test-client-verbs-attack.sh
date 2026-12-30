#!/usr/bin/env bash
# test-client-verbs-attack.sh - what goes wrong around `huginn send <name> -` and text piped
# into `huginn -p`: Ctrl-C, a pipe that nobody closes, a person's own shell options, an exit
# code that means something else. The plain cases are in test-client-verbs.sh.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0
ok()  { echo "  ok    $*"; }
bad() { echo "  FAIL  $*" >&2; FAIL=1; }
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/tools" "$T/home"
SH="$PWD/client/huginn.sh" PS="$PWD/client/huginn.ps1"
# As over a real connection: what runs on the server is in a session of its own, so Ctrl-C
# here does not reach it. It only sees the end of its input.
cat > "$T/bin/ssh" <<'STUB'
#!/usr/bin/env bash
[ "$1" != -G ] || { echo "hostname 192.0.2.5"; exit 0; }
cat | PATH="$TOOLS:/usr/bin:/bin" setsid bash -c "${!#}"
STUB
for t in huginn-sessions huginn-ask; do
  printf '#!/usr/bin/env bash\nt="$(cat)"; printf "%%s <%%s>\\n" "%s $*" "$t" >> "$SAW"; exit "${TOOL_RC:-0}"\n' "$t" > "$T/tools/$t"
done
chmod +x "$T/bin/ssh" "$T/tools/"*
export TOOLS="$T/tools" SAW="$T/saw" HOME="$T/home" PATH="$T/bin:$PATH"
new() { : > "$SAW"; }

echo "  -- send <name> -"
new
python3 - "$SH" <<'PY'
import os, signal, subprocess, sys, time
p = subprocess.Popen(["bash", "-c", ". '%s'; huginn send build-box -" % sys.argv[1]], stdin=subprocess.PIPE, start_new_session=True,
                     preexec_fn=lambda: signal.signal(signal.SIGINT, signal.SIG_DFL))
p.stdin.write(b"delete everything under build/\n"); p.stdin.flush()
time.sleep(2)
os.killpg(p.pid, signal.SIGINT)   # the person has thought better of it
p.wait()
PY
sleep 1
[ ! -s "$SAW" ] && ok "Ctrl-C before the end of the text sends nothing" || bad "Ctrl-C sent what had been typed so far: $(cat "$SAW")"
new; bash -c ". '$SH'; huginn send build-box --help" </dev/null >/dev/null 2>&1
[ ! -s "$SAW" ] && ok "--help is not a message" || bad "--help was sent into the session: $(cat "$SAW")"

echo "  -- text piped into -p"
printf 'the diff\n' > "$T/diff"
new; bash -c ". '$SH'; set -C; huginn -p 'review this'" < "$T/diff" >/dev/null 2>&1
grep -q 'the diff' "$SAW" || [ ! -s "$SAW" ] && ok "with noclobber the text arrives, or nothing is asked" || bad "with noclobber it is asked WITHOUT the text: $(cat "$SAW")"
new; TOOL_RC=99 bash -c ". '$SH'; huginn -p 'review this'" < "$T/diff" >/dev/null 2>&1
[ "$(grep -c '^huginn-ask' "$SAW")" = 1 ] && ok "a turn that ends with 99 is asked once" || bad "a turn that ends with 99 is asked twice (and paid twice)"
# child_process.exec, a CI runner, an ssh without -n: standard input is a pipe that nobody
# writes to and nobody closes. Claude Code itself goes on after three seconds.
mkfifo "$T/open"; exec 9<>"$T/open"
new; timeout 12 bash -c ". '$SH'; huginn -p hello" < "$T/open" >/dev/null 2>&1 9>&-
[ -s "$SAW" ] && ok "sh: a silent open input does not hold the question for ever" || bad "sh: a silent open input holds the question for ever"
if command -v pwsh >/dev/null 2>&1; then
  new; timeout 20 pwsh -NoProfile -Command ". '$PS'; huginn -p hello" < "$T/open" > "$T/said" 2>&1 9>&-
  [ -s "$SAW" ] || [ -s "$T/said" ] && ok "ps1: nor there, or it says so" || bad "ps1: it waits for ever and says nothing"
fi
exec 9>&-
exit "$FAIL"
