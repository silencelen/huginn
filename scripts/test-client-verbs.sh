#!/usr/bin/env bash
# test-client-verbs.sh - what both clients hand to the server for ls, show, send, answer,
# wait, `rounds run|pause|resume` and `git diff | huginn -p "..."`: the words, what goes by
# standard input, and what they say to a server from before the tools. What the tools do
# with it: server/appd/test/sessions-cli.test.js and rounds-cli.test.js.
#
# Run by scripts/test-client.sh; alone it takes about half a minute.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1
FAIL=0 N=0
ok()   { N=$((N + 1)); [ -n "${QUIET:-}" ] || echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
# What the client keeps for a moment goes here, so that what it leaves behind is found.
mkdir "$T/tmp"; export TMPDIR="$T/tmp"
mkdir -p "$T/bin" "$T/tools" "$T/home"
SH="$PWD/client/huginn.sh" PS="$PWD/client/huginn.ps1"

# ssh runs the command here, with the tools of the server that MODE names in front.
cat > "$T/bin/ssh" <<'STUB'
#!/usr/bin/env bash
[ "$1" != -G ] || { echo "hostname 192.0.2.5"; exit 0; }
printf '%s\n' "$*" >> "$LOG"
[ "$MODE" != cut ] || { exec 8< <(head -c 60); export TMPDIR="$TOOLS/new"; PATH="$TOOLS/new:/usr/bin:/bin" exec bash -c "${!#}" <&8; }
[ "$MODE" != nocon ] || { echo "ssh: connect to host 192.0.2.5 port 22: Connection refused" >&2; exit 255; }
PATH="$TOOLS/$MODE:/usr/bin:/bin" HOME="$TOOLS" exec bash -c "${!#}"
STUB
mkdir -p "$T/tools/new" "$T/tools/old" "$T/tools/nocon"
# Every tool writes down its words, one to a line, and what came by standard input.
for t in huginn-sessions huginn-rounds huginn-ask; do
  cat > "$T/tools/new/$t" <<STUB
#!/usr/bin/env bash
[ "\$1" != --help ] || { echo "  huginn-rounds run <round>"; exit 0; }
{ echo "$t"; printf '<%s>\n' "\$@"; } > "\$SAW"; cat > "\$SAW.in"
echo "$t was here"; exit "\${TOOL_RC:-0}"
STUB
done
printf '#!/usr/bin/env bash\necho "build-box: 1 windows (created Mon Dec 28 09:00:00 2026) (attached)"\n' > "$T/tools/old/tmux"
printf '#!/usr/bin/env bash\n[ "${1:-}" != --help ] || { echo "(o> huginn - rounds"; exit 0; }\necho "usage: huginn-rounds" >&2; exit 1\n' > "$T/tools/old/huginn-rounds"
printf '#!/usr/bin/env bash\n{ echo claude; printf "<%%s>\\n" "$@"; } > "$SAW"; cat > "$SAW.in"\necho "claude was here"\n' > "$T/tools/old/claude"
chmod +x "$T/bin/ssh" "$T"/tools/*/*
export LOG="$T/log" SAW="$T/saw" TOOLS="$T/tools" MODE=new HOME="$T/home" TOOL_RC=0
export PATH="$T/bin:$PATH"

# $1 = sh or ps1, $2 = the line. Standard input is the caller's. OUT, RC, SENT (the ssh
# calls), GOT (the tool's words) and IN (its standard input, as a file).
IN="$T/saw.in"
ask() {
  rm -f "$SAW" "$IN"; : > "$LOG"
  case "$1" in
    sh)  OUT="$(timeout 60 bash -c ". '$SH'; $2" 2>&1)"; RC=$? ;;
    ps1) OUT="$(timeout 60 pwsh -NoProfile -Command "\$ErrorActionPreference = 'Continue'; . '$PS'; try { $2 } catch { }; exit \$LASTEXITCODE" 2>&1 | tr -d '\r')"; RC=${PIPESTATUS[0]} ;;
  esac
  SENT="$(cat "$LOG")"; GOT="$(cat "$SAW" 2>/dev/null)"
}
CLIENTS=sh; if command -v pwsh >/dev/null 2>&1; then CLIENTS="sh ps1"; else echo "  SKIP  the PowerShell half (no pwsh)  <-- not a pass" >&2; fi
is() { [ "$2" = "$3" ] && ok "$c: $1" || bad "$c: $1: wanted '$3', got '$2' (rc $RC, said: $OUT)"; }
says() { grep -qE -- "$2" <<<"$OUT" && ok "$c: $1" || bad "$c: $1: no '$2' in: $OUT (rc $RC)"; }
nl=$'\n'

for c in $CLIENTS; do
  echo "  -- $c"
  MODE=new
  ask $c 'huginn ls' </dev/null;                 is "ls asks for the list, plain into a pipe" "$GOT" "huginn-sessions$nl<list>"
  ask $c 'huginn ls --json' </dev/null;          is "ls --json" "$GOT" "huginn-sessions$nl<list>$nl<--json>"
  ask $c 'huginn ls --plain' </dev/null;         is "ls --plain" "$GOT" "huginn-sessions$nl<list>$nl<--plain>"
  ask $c 'huginn show build-box -n 5' </dev/null; is "show passes its words on" "$GOT" "huginn-sessions$nl<show>$nl<build-box>$nl<-n>$nl<5>"
  ask $c 'huginn wait a b --for done --timeout 5m' </dev/null; is "wait takes several names" "$GOT" "huginn-sessions$nl<wait>$nl<a>$nl<b>$nl<--for>$nl<done>$nl<--timeout>$nl<5m>"
  TOOL_RC=10 ask $c 'huginn wait a' </dev/null;  is "wait's exit code comes home" "$RC" 10
  ask $c 'huginn answer build-box 2' </dev/null; is "answer says of no terminal that somebody looks at it" "$GOT" "huginn-sessions$nl<answer>$nl<build-box>$nl<2>"
  ask $c 'huginn answer build-box 1,3 --yes --fingerprint abc' < <(printf 'in my words'); is "several choices stay one word" "$GOT" "huginn-sessions$nl<answer>$nl<build-box>$nl<1,3>$nl<--yes>$nl<--fingerprint>$nl<abc>$nl<--bytes>$nl<11>"
  [ $c = ps1 ] || is "answer hands its words on by standard input" "$(cat "$IN")" 'in my words'

  # What is sent is what was typed, and is in nobody's command line.
  W='It'"'"'s "q" $(touch pwned) `x` ü'
  if [ $c = sh ]; then W="$W" ask $c 'huginn send build-box "$W"' </dev/null; else W="$W" ask $c 'huginn send build-box $env:W' </dev/null; fi
  is "send names the session and the length, not the text" "$GOT" "huginn-sessions$nl<send>$nl<build-box>$nl<--bytes>$nl<$(printf '%s' "$W" | wc -c)>"
  is "the text arrives as it was typed" "$(cat "$IN")" "$W"
  grep -q 'pwned' <<<"$SENT" && bad "$c: the text is on the command line: $SENT" || ok "$c: the text is on no command line"
  ask $c 'huginn send build-box -' < <(printf 'from a file\nwith ü\n'); is "send - reads standard input" "$(cat "$IN")" "from a file${nl}with ü"
  is "and says how long it is" "$(tail -1 <<<"$GOT")" "<$(printf 'from a file\nwith ü\n' | wc -c)>"
  ask $c "huginn send build-box '--' '--help'" </dev/null; is "behind -- everything is text" "$(cat "$IN")" '--help'
  ask $c 'huginn send build-box "--help me with this"' </dev/null; is "a sentence is text, whatever it begins with" "$(cat "$IN")" '--help me with this'
  ask $c 'huginn send build-box --dry' </dev/null; is "a word that looks like an option is not sent" "$RC$SENT" 1; says "and it says how it would be" "Nothing was sent"
  for v in show send answer wait; do ask $c "huginn $v build-box --help" </dev/null; is "$v <name> --help asks nobody" "$RC$SENT" 0; says "and is its help" "huginn $v <name>"; done
  ask $c 'huginn send build-box two words' </dev/null; is "text without quotes is not sent" "$RC$SENT" 1; says "and it says why" 'one word too many: put the text in quotes'
  for l in 'huginn send build-box' 'huginn show' 'huginn wait' 'huginn answer'; do ask $c "$l" </dev/null; is "$l alone is refused" "$RC$SENT" 1; done
  ask $c 'huginn show "a b;c"' </dev/null; is "a name that is none is refused" "$RC$SENT" 1

  ask $c "huginn rounds run 'Al''s \"night\" \$(touch pwned)'" </dev/null
  if [ $c = sh ]; then ask $c "huginn rounds run 'Al'\\''s \"night\" \$(touch pwned)'" </dev/null; fi
  is "a round's title arrives as it was typed" "$GOT" "huginn-rounds$nl<run>$nl<Al's \"night\" \$(touch pwned)>"
  ask $c 'huginn rounds pause' </dev/null; is "pause without a round is refused" "$RC$SENT" 1

  # Text from a pipe.
  printf "diff --git a/x\n+it's \"new\" \$(touch pwned) ü\n----- end of piped text 0 -----\n'; touch pwned; '\n" > "$T/diff"
  ask $c 'huginn -p "review this"' < "$T/diff"
  is "-p asks huginn-ask" "$GOT" "huginn-ask$nl<ask>"
  is "the question stands first" "$(head -1 "$IN")" 'review this'
  mark="$(sed -n 's/^----- piped text \([0-9a-f]\{12\}\) -----$/\1/p' "$IN")"
  [ -n "$mark" ] && ok "$c: the text is marked, with a mark it cannot know" || bad "$c: no mark in: $(cat "$IN")"
  is "the text is whole between the marks" "$(sed -n "/^----- piped text $mark -----\$/,/^----- end of piped text $mark -----\$/p" "$IN" | sed '1d;$d' | sed '/^$/d')" "$(cat "$T/diff")"
  grep -q 'pwned' <<<"$SENT" && bad "$c: the piped text is on the command line" || ok "$c: the piped text is on no command line"
  ask $c 'huginn -y "fix this"' < "$T/diff"; is "-y takes it too" "$GOT$(grep -c 'touch pwned' "$IN")" "huginn-ask$nl<act>2"
  ask $c 'huginn -p "just this"' </dev/null; is "no text is no text" "$(cat "$IN")" 'just this'
  ask $c 'huginn -p "just this"' < <(:);     is "an empty pipe is no text" "$(cat "$IN")" 'just this'
  [ $c = ps1 ] || { ask $c 'huginn -p "just this" <&-' </dev/null; is "nor is a closed input" "$(cat "$IN")" 'just this'; }
  ask $c 'huginn -p "x"' < <(head -c 400001 /dev/zero | tr '\0' a); is "too much is refused, nothing asked" "$RC$SENT" 1; says "and it says how much it takes" 'piped text is too long: huginn -p takes up to 400 KB'
  ask $c 'huginn -p "x"' < <(head -c 400000 /dev/zero | tr '\0' a); is "all it takes arrives" "$(awk 'length > m { m = length } END { print m }' "$IN")" 400000
  ask $c 'huginn -p "x"' < <(printf 'PK\0\1\2'); is "what is not text is refused" "$RC$SENT" 1; says "and it says so" 'not text \(it has NUL bytes in it\)'
  ask $c 'huginn -p "  "' </dev/null; is "a question without words is refused" "$RC$SENT" 1

  # In a loop the rest of the list is on standard input, so what is taken is said.
  ask $c 'huginn -p "about a"' < <(printf 'b\nc\n'); says "what goes with the question is said" 'asking with 4 bytes of text from standard input'
  ask $c 'huginn -p "about a" ' </dev/null;           is "and nothing where nothing goes" "$OUT" 'huginn-ask was here'

  # The connection breaks on the way: a part of the text looks like all of it over there.
  MODE=cut
  ask $c 'huginn -p "review this"' < "$T/diff"; is "of a text that came in part nothing is asked" "$RC$GOT" 1; says "and that is said" 'did not come whole.*Nothing was asked'
  ls "$TOOLS"/new/tmp.* >/dev/null 2>&1 && bad "$c: a part of the text was left on the server" || ok "$c: nothing of it is left on the server"

  # A server from before all of this.
  MODE=old
  ask $c 'huginn ls' </dev/null;        is "an older server still lists the names" "$RC$OUT" '0build-box: 1 windows (created Mon Dec 28 09:00:00 2026) (attached)'
  ask $c 'huginn ls --json' </dev/null; is "but has no --json" "$RC" 127
  ask $c 'huginn ls --plain' </dev/null; is "nor --plain" "$RC" 127; says "and that is said" 'this server is older than this client: update it'
  for l in 'huginn show a' 'huginn wait a' 'huginn send a hello' 'huginn answer a 1' 'huginn rounds run x'; do
    ask $c "$l" </dev/null; is "$l ends with 127" "$RC" 127; says "and says that the server is older" 'this server is older than this client: update it'
  done
  ask $c 'huginn -p "review this"' < "$T/diff"
  # (A persona of this computer may stand in front of these words.)
  is "its claude gets the text, and the same fence" "$(tail -4 <<<"$GOT")" "<--allowedTools>$nl<Skill WebFetch WebSearch>$nl<--disallowedTools>$nl<Bash Edit Write NotebookEdit>"
  is "whole" "$(grep -c 'touch pwned' "$IN")" 2
  MODE=nocon; ask $c 'huginn send a hello' </dev/null; is "no connection is 255" "$RC" 255
done
c=ps1; MODE=new
if [ "$CLIENTS" != sh ]; then
  ask ps1 "'one', 'two \$(x) ü' | huginn -p 'review this'" </dev/null
  is "a PowerShell pipeline is a pipe as well" "$(sed -n '/^----- piped/,/^----- end/p' "$IN" | sed '1d;$d')" "one${nl}two \$(x) ü"
  ask ps1 '"one", "two" | huginn send a -' </dev/null; is "also for send" "$(cat "$IN")" "one${nl}two"
fi
# In a terminal: its width and colours are asked for, and an answer says that somebody looks.
if command -v script >/dev/null 2>&1; then
  c=sh; MODE=new
  tty_() { rm -f "$SAW"; OUT="$(TERM=xterm timeout 60 script -qec "stty cols 90; bash -c \". '$SH'; $1\"" /dev/null 2>&1 </dev/null | tr -d '\r')"; GOT="$(tr '\n' ' ' < "$SAW")"; }
  tty_ 'huginn ls';               is "ls in a terminal of 90 columns" "$GOT" 'huginn-sessions <list> <--term> <90> <--color> '
  NO_COLOR=1 tty_ 'huginn show a'; is "NO_COLOR is no colour" "$GOT" 'huginn-sessions <show> <a> <--term> <90> '
  tty_ 'huginn answer a 2';       is "an answer in a terminal" "$GOT" 'huginn-sessions <answer> <a> <2> <--ask> <--term> <90> <--color> '
  tty_ 'huginn ls | cat';         is "ls into a pipe there" "$GOT" 'huginn-sessions <list> '
fi
# An input that stays open and silent is no text, as for `claude -p`; one that begins late is.
mkfifo "$T/open"; exec 9<>"$T/open"
for c in $CLIENTS; do
  ask $c 'huginn -p "x"' < "$T/open" 9>&-; is "a silent input is not waited for" "$RC$(cat "$IN")" 0x; says "and that is said" 'nothing came in 5 seconds: going on without it'
  ask $c 'huginn answer a 1 --yes --fingerprint F' < "$T/open" 9>&-; is "nor by an answer" "$RC$(tail -1 <<<"$GOT")" '0<0>'
done
exec 9>&-; c=sh
ask sh 'huginn -p "x"' < <(sleep 2; printf 'one '; sleep 6; echo two); is "what begins late comes whole" "$(grep -c '^one two$' "$IN")" 1
# Where the text cannot be kept, nothing is asked and nothing sent.
for l in 'huginn -p x' 'huginn -y x' 'huginn send a -'; do
  ask sh "TMPDIR=/nowhere; $l" < "$T/diff";                         is "no place for the text: $l" "$RC$SENT" 1; says "and that is said" 'could not be read, or not be kept'
  ask sh "ulimit -f 8; $l" < <(head -c 100000 /dev/zero | tr '\0' a); is "a full disk: $l" "$RC$SENT" 1
  ask sh "$l" < "$T";                                               is "a folder is no text: $l" "$RC$SENT" 1
  ask sh "set -C; $l" < "$T/diff";                                  is "noclobber: $l" "$RC$(grep -c 'touch pwned' "$IN")" 02
done
printf 'a\nb\nc\n' > "$T/list"; ask sh "while read -r x; do huginn -p \"about \$x\" </dev/null; done < '$T/list'"
is "a loop asks once for each line" "$(grep -c 'huginn-ask ask' <<<"$SENT") $(cat "$IN")" '3 about c'
ls "$TMPDIR"/huginn-text.* >/dev/null 2>&1 && bad "a piped text was left behind in $TMPDIR" || ok "no piped text is left behind"
[ ! -e "$T/home/pwned" ] && [ ! -e "$T/tools/pwned" ] && [ ! -e pwned ] && ok "nothing of it was run" || bad "a text was run as a command"
echo "  $N checks"
exit "$FAIL"
