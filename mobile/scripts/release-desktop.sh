#!/usr/bin/env bash
# Release the Compose Multiplatform desktop client into huginn-appd's
# /v1/desktop-kt channel.
#
# Everything happens on THIS box. No Windows machine is involved and none is
# needed: the Windows installer is built by running the WINDOWS jpackage.exe
# under wine against a Windows jlink runtime, then wrapped by Linux makensis.
# The Linux .deb comes from Compose's own packageDeb; the portable tarball and the
# native Arch package are built from the same app-image by package-linux.sh. All
# of them are staged into
# DATA_DIR/desktop-kt by local moves and verified back through the wire with the
# real Bearer token.
#
# /v1/desktop was the ELECTRON client's channel. That client was deleted on
# 2026-08-27 by owner directive — strictly Compose — and the daemon stopped
# routing the path in appd 2.81.0. This script is the only desktop release path
# there is now.
#
# Usage: scripts/release-desktop.sh [--linux-only] [--skip-tests] [--skip-wine-install]
set -euo pipefail
# Capture the repo root BEFORE the cd: $0 is relative, so re-resolving dirname "$0"
# after changing directory points nowhere (that broke the test-floors sourcing).
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$(dirname "$0")/.."          # -> mobile/

CHANNEL_DIR=/var/lib/huginn-appd/desktop-kt
TOKEN_FILE=/etc/huginn-appd/token
BASE_URL=${HUGINN_APPD_URL:-https://$(tailscale ip -4 2>/dev/null || echo 127.0.0.1):8787}
case "$BASE_URL" in
  https://*) ;;
  *) echo "REFUSING: HUGINN_APPD_URL must be https:// - the token never travels in the clear" >&2; exit 2 ;;
esac
FEED=/v1/desktop-kt
KEEP=2
# ⚠ THE DAEMON PROVES ITSELF BEFORE THE TOKEN LEAVES. 8787 is not a privileged
# port: while huginn-appd is stopped or restarting, any account on this host can
# bind it, and a plain-HTTP call handed that account the root-equivalent token.
# So steps 1 and 7 speak HTTPS pinned to the public key in appd's own
# certificate, which only root can read; curl checks the pin during the
# handshake, before a byte of the request is sent, and -k (the CA check a
# self-signed certificate cannot pass) does not switch it off. The certificate
# is where appd keeps it (server/appd/lib/tls.js), found the way
# server/bin/huginn-rounds finds it. No readable certificate, no call.
appd_pin() {
  local unit cert="${HUGINN_APPD_TLS_CERT:-}" data="${HUGINN_APPD_DATA:-}" key
  if [ -z "$cert" ]; then
    unit="$(systemctl show huginn-appd -p Environment --value 2>/dev/null | tr ' ' '\n')"
    cert="$(sed -n 's/^HUGINN_APPD_TLS_CERT=//p' <<<"$unit" | tail -1)"
    [ -n "$data" ] || data="$(sed -n 's/^HUGINN_APPD_DATA=//p' <<<"$unit" | tail -1)"
    cert="${cert:-${data:-/var/lib/huginn-appd}/tls/cert.pem}"
  fi
  key="$(openssl x509 -in "$cert" -noout -pubkey 2>/dev/null)" || key=""
  if [ -z "$key" ]; then
    echo "REFUSING: cannot read huginn-appd's certificate $cert - the token goes only to a daemon that proves it holds that key" >&2
    return 1
  fi
  printf 'sha256//%s' "$(openssl pkey -pubin -outform der <<<"$key" 2>/dev/null | openssl dgst -sha256 -binary | openssl base64 -A)"
}
# ⚠ THE TOKEN NEVER GOES ON A COMMAND LINE. /proc/<pid>/cmdline is readable by
# every account on this host and the token is root-equivalent, and step 7
# downloads every artifact - hundreds of MB - with it, so an `-H "Authorization:
# Bearer ..."` argument stayed on display for minutes. The header reaches curl
# through a file descriptor instead (-H @file, curl 7.55+), and printf is a bash
# builtin, so no process carries the token in its arguments. TOKEN and PIN are
# read where they are needed (steps 1 and 7). scripts/test-no-token-argv.sh holds
# every script to this.
appd_curl() { curl -S -k --pinnedpubkey "$PIN" -H @<(printf 'Authorization: Bearer %s\n' "$TOKEN") "$@"; }

# The Windows JDK whose jmods the cross-jlink links against and whose jpackage.exe
# runs under wine. Cached OUTSIDE the build tree on purpose: the spike kept it in
# scratch, scratch was cleared, and the chain had to be re-derived from scratch.
# Named ONCE, here.
WIN_JDK=${HUGINN_WIN_JDK:-/opt/jdk-win-x64/current}
WIN_JDK_URL="https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse"
# A wine prefix of this build's own, so a release never depends on — or disturbs —
# whatever electron-builder left in ~/.wine.
export WINEPREFIX=${HUGINN_WINE_PREFIX:-/root/.wine-huginn-kt}
export WINEDEBUG=${WINEDEBUG:--all}

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
# Concurrent Claude sessions share this working tree and a second gradle
# invocation on the same project dir corrupts the build cache. Same lock as
# scripts/build.sh: in this tree's own .gradle, in a 0700 directory, never under
# a fixed name in shared /tmp (any account could create that name first, and
# hold it), and waited on for HUGINN_GRADLE_LOCK_WAIT seconds at most, so a
# release stuck behind a hung build says so instead of waiting for ever.
LOCK_DIR="$PWD/.gradle/huginn-lock"
install -d -m 0700 "$LOCK_DIR"
LOCK="$LOCK_DIR/gradle.lock"
LOCK_WAIT="${HUGINN_GRADLE_LOCK_WAIT:-1800}"
gradle_locked() {
  local rc=0
  flock -E 75 -w "$LOCK_WAIT" "$LOCK" ./gradlew "$@" || rc=$?
  if [ "$rc" = 75 ]; then
    echo "REFUSING: another gradle build in this tree held $LOCK for ${LOCK_WAIT}s" >&2
    echo "          (wait for it, or set HUGINN_GRADLE_LOCK_WAIT to wait longer)" >&2
  fi
  return "$rc"
}
GRADLE=gradle_locked

LINUX_ONLY=0
SKIP_TESTS=0
SKIP_WINE_INSTALL=0
for arg in "$@"; do
  case "$arg" in
    --linux-only) LINUX_ONLY=1 ;;
    --skip-tests) SKIP_TESTS=1 ;;
    --skip-wine-install) SKIP_WINE_INSTALL=1 ;;
    *) echo "unknown flag: $arg" >&2; exit 2 ;;
  esac
done

VERSION=$(cat app-desktop/version.txt | tr -d '[:space:]')
[ -n "$VERSION" ] || { echo "REFUSING: app-desktop/version.txt is empty" >&2; exit 1; }
# x.y.z exactly. Step 6's prune finds a version inside a FILENAME with a
# three-component regex, so a two-component version would produce artifacts the
# prune cannot see and therefore never deletes — and the gate below cannot order
# two versions it cannot parse.
echo "$VERSION" | grep -qE '^[0-9]+\.[0-9]+\.[0-9]+$' \
  || { echo "REFUSING: app-desktop/version.txt is '$VERSION', not x.y.z" >&2; exit 1; }
BUILD=app-desktop/build
WIN=$BUILD/windows

DIST=$BUILD/release
EXE="Huginn-Desktop-Setup-$VERSION.exe"
DEB="huginn-desktop-kt_${VERSION}-1_amd64.deb"
# ⚠ BOTH NAMES ARE MATCHED BY STEP 6's PRUNE REGEX — the tarball puts a '-' after
# the version, which is why that regex accepts [-_.] there. Rename either and
# check the prune still sees it, or old versions pile up in the channel forever.
TGZ="huginn-desktop-kt-${VERSION}-linux-x64.tar.gz"
ARCHPKG="huginn-desktop-kt-${VERSION}-1-x86_64.pkg.tar.zst"
APPIMG=$BUILD/compose/binaries/main/app/huginn-desktop-kt
# The installer, the plugin that stamps the notification identity, and the file
# that holds the identity itself. Named once: two gates and the makensis
# invocation all reach for them, and the plugin path is DERIVED from the .nsi
# path so it cannot end up pointing at a different tree.
NSI=app-desktop/packaging/huginn-desktop-kt.nsi
PLUGIN_DIR="$PWD/$(dirname "$NSI")/plugins/x86-unicode"
NOTIFIER=app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/notify/WindowsToastNotifier.kt
# The two files that have to agree with the installer about the first-run
# hand-off: the name of the answer file it writes, and the name of the Startup
# shortcut it has to clean up. Both are strings the compiler cannot check across
# a language boundary, which is the same reason the AUMID has a gate.
FIRSTRUN=app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/setup/FirstRun.kt
AUTOSTART=app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/setup/Autostart.kt
# The log, in a directory of this run's own (mktemp -d: 0700, a fresh name) and
# never under a fixed name in shared /tmp, where any account could create it
# first - as a link to a file this root-run script would then truncate, or as a
# file of theirs it would write the build into. Kept after the run; printed below.
LOG_DIR="$(mktemp -d "${TMPDIR:-/tmp}/huginn-desktop-kt-release.XXXXXX")"
LOG="$LOG_DIR/release.log"
: > "$LOG"

echo "== releasing huginn-desktop-kt $VERSION =="
echo "   (log: $LOG)"

# ------------------------------------------------------- 0. the huginn core
# D9/D10: every desktop artifact carries the core binary at the SAME version.
# Built once, reproducibly (core/build.sh), before either platform packages.
CORE_DIST="$PWD/$BUILD/core-dist/$VERSION"
echo "[0/7] huginn core $VERSION"
# Every Windows artifact of a release is signed, or the release stops (see
# scripts/sign-windows.sh: Defender removes an unsigned core).
export HUGINN_SIGN_REQUIRED=1
"$REPO_ROOT/core/build.sh" "$VERSION" "$CORE_DIST" >> "$LOG" 2>&1 || {
  echo "REFUSING: core/build.sh $VERSION failed" >&2; exit 1; }
CORE_LINUX="$CORE_DIST/huginn-$VERSION-linux-x64"
CORE_WIN="$CORE_DIST/huginn-$VERSION-windows-x64.exe"
for f in "$CORE_LINUX" "$CORE_WIN"; do [ -s "$f" ] || { echo "REFUSING: no core binary $f" >&2; exit 1; }; done
"$CORE_LINUX" version | grep -qF "huginn $VERSION " || { echo "REFUSING: the core does not say it is $VERSION" >&2; exit 1; }

# ---------------------------------------------------------------- 1. gates
echo "[1/7] gates"

# A human wrote a note about this version, or it is not a release.
grep -q "^## $VERSION\$" app-desktop/CHANGELOG.md || {
  echo "REFUSING: app-desktop/CHANGELOG.md has no '## $VERSION' section" >&2; exit 1; }

# The toast identity, in the two files that must agree about it. A desktop app
# has no notification identity of its own — it borrows the AUMID stamped on its
# Start Menu shortcut — so the string the app hands to CreateToastNotifier and
# the string the installer stamps are ONE FACT STORED TWICE. When they disagree,
# or when nothing stamps at all, Windows accepts every toast and displays none of
# them, with no error and a zero exit code, so nothing downstream can notice.
# 0.3.1 shipped stamping nothing and reported itself healthy the whole time.
KT_AUMID=$(sed -n 's/^ *const val AUMID: String = "\(.*\)"$/\1/p' "$NOTIFIER")
NSI_AUMID=$(sed -n 's/^!define AUMID  *"\(.*\)"$/\1/p' "$NSI")
[ -n "$KT_AUMID" ] || { echo "REFUSING: no AUMID constant found in $NOTIFIER" >&2; exit 1; }
[ "$KT_AUMID" = "$NSI_AUMID" ] || {
  echo "REFUSING: AUMID drift — the app posts as '$KT_AUMID', the installer stamps '$NSI_AUMID'" >&2
  exit 1; }
# Agreeing strings prove nothing if the stamp lands on a DIFFERENT shortcut than
# the one the installer creates — that reintroduces the silent drop while every
# other check here still passes.
LNK=$(sed -n 's/^ *CreateShortCut \("\$SMPROGRAMS[^"]*\.lnk"\) .*/\1/p' "$NSI" | head -1)
grep -qF "WinShell::SetLnkAUMI $LNK" "$NSI" || {
  echo "REFUSING: $NSI does not stamp the AUMID on $LNK, the shortcut it creates" >&2; exit 1; }
[ -f "$PLUGIN_DIR/WinShell.dll" ] || {
  echo "REFUSING: $PLUGIN_DIR/WinShell.dll is missing — nothing can stamp the AUMID" >&2; exit 1; }
echo "  toast identity: $KT_AUMID (app and installer agree)"

# The AUMID decides whether a toast is SHOWN. This decides whether its BUTTONS do
# anything. Both are one feature and both used to be half-missing; the AUMID half
# was caught by a gate, the scheme half was caught by a field report six weeks
# later ("don't know how to open the link huginn"). So it gets a gate too.
#
# Source-level, and deliberately checking the one key that was absent — the
# installer had written the other two since forever, which is exactly the state
# that produces the dialog: a scheme claimed with nothing registered to run it.
grep -qF 'WriteRegStr HKCU "Software\Classes\huginn\shell\open\command"' "$NSI" || {
  echo "REFUSING: $NSI does not register huginn://shell/open/command — every toast button would answer 'don't know how to open the link huginn'" >&2
  exit 1; }
grep -qF 'WriteRegStr HKCU "Software\Classes\huginn" "URL Protocol"' "$NSI" || {
  echo "REFUSING: $NSI does not write the URL Protocol flag" >&2; exit 1; }
grep -qF 'DeleteRegKey HKCU "Software\Classes\huginn"' "$NSI" || {
  echo "REFUSING: $NSI registers huginn:// but never removes it" >&2; exit 1; }
echo "  huginn:// scheme: installer registers and uninstaller removes it"

# ------------------------------------------- the installer's optional features
#
# The components page only PRE-ANSWERS: it installs nothing and writes one file
# beside the app's settings, which the first launch reads once and deletes. Every
# piece of that is a string on one side of a language boundary and a string on
# the other, so none of it can be refactored safely and all of it fails SILENTLY
# — a page that asks four questions and writes a file the app does not read is a
# page that looks like it worked.
grep -qF '!insertmacro MUI_PAGE_COMPONENTS' "$NSI" || {
  echo "REFUSING: $NSI has no components page — the installer cannot ask which optional features to offer" >&2
  exit 1; }

# The filename, from the app's own constant. A rename on either side means the
# installer writes a file nothing ever opens.
KT_FIRSTRUN=$(sed -n 's/^ *const val NAME: String = "\(.*\)"$/\1/p' "$FIRSTRUN")
[ -n "$KT_FIRSTRUN" ] || { echo "REFUSING: no first-run filename constant in $FIRSTRUN" >&2; exit 1; }
grep -qF "\\$KT_FIRSTRUN\" w" "$NSI" || {
  echo "REFUSING: $NSI does not open '$KT_FIRSTRUN' for writing — the app would never see the installer's answers" >&2
  exit 1; }

# Every feature key, by the name SetupFlow.parsePreAnswers reads. A key the
# installer spells differently is a component somebody ticked that is silently
# dropped: the flow simply asks the question again, which reads as the page
# having done nothing.
for key in claudePath device localAi autostart; do
  grep -qF "\"$key\":" "$NSI" || {
    echo "REFUSING: $NSI never writes the \"$key\" answer — that component's tick would be discarded" >&2
    exit 1; }
done

# ⚠ FIRST INSTALL ONLY. Without this branch every silent self-update drops a
# fresh answer file beside a live settings.json, and install-time ticks would
# replay over configuration the owner has since changed in Settings.
grep -q 'FileExists.*settings\.json' "$NSI" || {
  echo "REFUSING: $NSI writes its answer file unconditionally — a silent self-update would re-answer the owner's settings" >&2
  exit 1; }
echo "  components page: pre-answers claudePath/device/localAi/autostart into $KT_FIRSTRUN, first install only"

# ⚠⚠ AND AN UPDATE DOES NOT SHOW IT (owner, 2026-12-08): the in-app updater runs the
# installer WITH its pages, and an update writes no answers, so the page asked four
# questions whose ticks did nothing. Its PRE function skips it where settings.json exists.
{ grep -q '^!define MUI_PAGE_CUSTOMFUNCTION_PRE SkipFeaturesWhereTheAppHasRun' "$NSI" \
    && grep -q '^Function SkipFeaturesWhereTheAppHasRun' "$NSI"; } || {
  echo "REFUSING: $NSI shows its components page on updates, where its ticks do nothing (no PRE skip)" >&2
  exit 1; }
echo "  components page: skipped on an update (the app has run: settings.json exists)"

# The Startup shortcut is written by the APP and removed by the UNINSTALLER,
# which is the only crossing in this feature where the two ends are different
# programs. Left behind, it points at an exe that is gone and Windows reports a
# failing startup item on every login.
KT_LNK=$(sed -n 's/^ *const val WINDOWS_LNK: String = "\(.*\)"$/\1/p' "$AUTOSTART")
NSI_LNK=$(sed -n 's/^!define AUTOSTART_LNK  *"\(.*\)"$/\1/p' "$NSI")
[ -n "$KT_LNK" ] || { echo "REFUSING: no autostart shortcut name in $AUTOSTART" >&2; exit 1; }
[ "$KT_LNK" = "$NSI_LNK" ] || {
  echo "REFUSING: autostart shortcut drift — the app writes '$KT_LNK', the uninstaller removes '$NSI_LNK'" >&2
  exit 1; }
grep -qF 'Delete "$SMSTARTUP\${AUTOSTART_LNK}.lnk"' "$NSI" || {
  echo "REFUSING: $NSI never removes the Startup shortcut — an uninstall would leave a login item pointing at a missing exe" >&2
  exit 1; }
echo "  autostart: app writes '$KT_LNK' in Startup, uninstaller removes it"

# Never overwrite what is already live, and never publish BACKWARDS. Equality was
# the original hazard — a client that has downloaded and verified 0.2.0 would
# find different bytes under the same version and the same hash claim — but a
# downgrade is that hazard plus a second one: step 6 prunes to the newest $KEEP
# versions, so publishing 0.2.9 over a live 0.3.1 deletes 0.3.1's artifacts out
# from under whoever is mid-download, and then offers every running client an
# "update" that walks it backwards. version.txt is a one-line file edited by
# hand and releases get cut from old checkouts; neither mistake is exotic.
if [ -f "$TOKEN_FILE" ]; then
  TOKEN=$(cat "$TOKEN_FILE")
  PIN=$(appd_pin) || exit 1
  # `|| ''` because a manifest WITHOUT a version field makes `node -p` print the
  # four-letter word "undefined", which is neither empty nor a version, and every
  # test downstream of here would then be reasoning about a string that means
  # nothing.
  LIVE=$(appd_curl -sf \
    "$BASE_URL$FEED/manifest" 2>/dev/null | node -p \
    "try{JSON.parse(require('fs').readFileSync(0,'utf8')).version||''}catch{''}" || true)
  # An empty LIVE is the first release into a fresh channel — nothing to compare.
  if [ -n "$LIVE" ]; then
    # An unreadable live version means the channel is not in the state this
    # script believes it is in, and guessing is how you overwrite something.
    echo "$LIVE" | grep -qE '^[0-9]+\.[0-9]+\.[0-9]+$' || {
      echo "REFUSING: $BASE_URL$FEED serves version '$LIVE', which is not x.y.z" >&2; exit 1; }
    NEWEST=$(printf '%s\n%s\n' "$LIVE" "$VERSION" | sort -t. -k1,1n -k2,2n -k3,3n | tail -1)
    if [ "$VERSION" = "$LIVE" ] || [ "$NEWEST" != "$VERSION" ]; then
      echo "REFUSING: $VERSION is not newer than $LIVE, already live on $BASE_URL$FEED" >&2; exit 1
    fi
  fi
fi

if [ "$SKIP_TESTS" = 0 ]; then
  # The FULL shared suite, not just this module's. :core and :ui are what the
  # desktop client is made of, and a release that only ran :app-desktop:test
  # would be 26 tests over an untested application — the exact failure
  # scripts/build.sh was hardened against twice.
  # --rerun-tasks --no-build-cache: a release gate must not pass on cached/UP-TO-DATE
  # task outputs (see scripts/build.sh) — the count below would otherwise be read
  # from a prior run's XML while these tests never actually ran for this release.
  $GRADLE --rerun-tasks --no-build-cache :core:jvmTest :core:testDebugUnitTest :app:testDebugUnitTest :ui:jvmTest \
          :app-desktop:test >> "$LOG" 2>&1 || {
    tail -40 "$LOG"; echo "REFUSING: kotlin tests failed (full log: $LOG)" >&2; exit 1; }

  # The COUNT, not the exit code. A task that silently has no sources — a moved
  # source set, a renamed module — exits 0 having run nothing.
  # Raised for the desktop-native pass: the right-click menus, the tooltip
  # sentences, the multi-select model and the window/splitter restore are all
  # pure decisions that fail SILENTLY when wrong (a menu that deletes four rows
  # while reading "Delete", a window restored onto a monitor that is gone), so
  # they are asserted rather than eyeballed. +28 in :app-desktop.
  . "$REPO_ROOT/scripts/test-floors.env"
  KOTLIN_MIN=$(( KOTLIN_SHARED_MIN + DESKTOP_EXTRA_MIN ))   # computed, never hand-summed
  KOTLIN_COUNT=0
  for D in core/build/test-results/jvmTest \
           core/build/test-results/testDebugUnitTest \
           app/build/test-results/testDebugUnitTest \
           ui/build/test-results/jvmTest \
           app-desktop/build/test-results/test; do
    N="$(grep -ho 'tests="[0-9]*"' "$D"/*.xml 2>/dev/null \
         | grep -oE '[0-9]+' | awk '{s+=$1} END {print s+0}')"
    [ "${N:-0}" -gt 0 ] || { echo "REFUSING: $D ran ZERO tests" >&2; exit 1; }
    KOTLIN_COUNT=$((KOTLIN_COUNT + N))
  done
  [ "$KOTLIN_COUNT" -ge "$KOTLIN_MIN" ] \
    || { echo "REFUSING: kotlin tests ran $KOTLIN_COUNT, expected >= $KOTLIN_MIN" >&2; exit 1; }
  echo "  kotlin tests: $KOTLIN_COUNT passed"

  # The daemon serves this channel; a broken daemon is a broken release.
  APPD_DIR="$(cd ../server/appd && pwd)"

  # A huginn-appd.js running from anywhere but /opt/huginn-appd is a TEST daemon
  # an earlier run left behind. The route suites bind ports out of pid-derived
  # ranges, and a leaked daemon holding one answers /v1/ping (ping needs no
  # token) while rejecting the suite's own — so the file that collides with it
  # fails wholesale with `401 unauthorized`. That is exactly how 25
  # routes-headroom tests died in this gate on 2026-09-15, and it reads like a
  # code bug for as long as it takes someone to think of running `ss`. Named and
  # refused, never killed: it may be another session's.
  # `pgrep -x node`, not `pgrep -f huginn-appd.js`, so a shell whose own command
  # line merely mentions the file is not mistaken for one.
  leaked_appd() {
    local pid cmd where
    for pid in $(pgrep -x node 2>/dev/null || true); do
      cmd="$({ tr '\0' ' ' < "/proc/$pid/cmdline"; } 2>/dev/null || true)"
      case " $cmd " in *"huginn-appd.js "*) ;; *) continue ;; esac
      case " $cmd " in *" /opt/huginn-appd/huginn-appd.js "*) continue ;; esac
      where="$(ss -ltnp 2>/dev/null | grep "pid=$pid," | awk '{print $4}' | tr '\n' ' ')"
      echo "  pid $pid  listening on ${where:-<nothing>}  $cmd"
    done
  }
  LEAKED_APPD="$(leaked_appd)"
  if [ -n "$LEAKED_APPD" ]; then
    echo "REFUSING: a leaked test daemon is running and will fail whichever suite collides with it:" >&2
    echo "$LEAKED_APPD" >&2
    echo "         kill it yourself (it may be another session's), then re-run." >&2
    exit 1
  fi

  # Which FILE failed, from node's own TAP: a failing test carries the absolute
  # path in its `location:` (emitted for failures only), and a file whose
  # before/after hook blew up - or that ran out of time - is named by the
  # `not ok` line itself.
  appd_failed_files() {
    {
      sed -nE "s|^not ok [0-9]+ - (/.*\.test\.js)$|\1|p" "$1"
      sed -nE "s|^[[:space:]]*location: '(/[^']*\.test\.js):[0-9]+:[0-9]+'.*|\1|p" "$1"
    } | sort -u
  }
  # The names of the tests a TAP log says passed (a skip or a todo is not a pass).
  appd_passed_names() { sed -nE '/# (SKIP|TODO)/d; s/^[[:space:]]*ok [0-9]+ - (.*)$/\1/p' "$1"; }
  # What a TAP log says about FILE: each failing test's `not ok` line and its
  # block (the error, expected and actual, where), at most 60 lines. Printed
  # when FILE's retry passes: the gate is green then and the full run's log is
  # deleted, so without it the cause of the first failure is lost.
  appd_failure_excerpt() {
    awk -v file="$2" -v max=60 '
      function flush(  n, i, l) {
        if (hit) { n = split(blk, l, "\n"); for (i = 1; i < n && shown < max; i++) { print "    " l[i]; shown++ } }
        blk = ""; hit = 0; inb = 0
      }
      /^[[:space:]]*not ok [0-9]+ - / { flush(); blk = $0 "\n"; inb = 1; hit = index($0, file) > 0; next }
      inb { blk = blk $0 "\n"; if (index($0, file) > 0) hit = 1; if ($0 ~ /^[[:space:]]*\.\.\.$/) flush() }
      END { flush() }
    ' "$1"
  }

  # ⚠ EVERY RUN IS BOUNDED. With no timeout, one hung test held a gate for
  # fourteen hours. --test-timeout bounds each test AND each file as a whole
  # (the runner gives a file's process the same limit), so a hang becomes one
  # named failure - `not ok ... <file>`, "test timed out" - in minutes, and the
  # retry-once path below takes it from there.
  # Fifteen minutes, not five: the slowest file in the suite takes, as it stands,
  # about eight on a loaded host (routes-tmux-health), and a limit under that
  # would fail it twice and refuse every run.
  TEST_TIMEOUT_MS="${HUGINN_APPD_TEST_TIMEOUT_MS:-900000}"
  # In a temp folder of its own, taken away when the run ends (test/own-tmp.sh).
  OWN_TMP="$APPD_DIR/test/own-tmp.sh"; [ -f "$OWN_TMP" ] || OWN_TMP=""
  NODE_LOG="$(mktemp)"
  if ! ${OWN_TMP:+bash "$OWN_TMP"} node --test ${HUGINN_APPD_TEST_CONCURRENCY:+--test-concurrency=$HUGINN_APPD_TEST_CONCURRENCY} --test-timeout="$TEST_TIMEOUT_MS" "$APPD_DIR"/test/*.test.js > "$NODE_LOG" 2>&1; then
    # ONE flaky FILE gets ONE more chance, and only when it is the only one that
    # failed. Four suites have each failed exactly once here while parallel
    # gradle builds held the host at load 11-23 on eight cores, each passing
    # alone straight afterwards — and every refusal costs a ten-minute rerun of a
    # tree that was green. Two failing files, a file we cannot name, or a second
    # failure of the same one is refused exactly as before. Never more than one
    # file, never twice.
    RETRY_FILE=""; RETRY_N=0
    while IFS= read -r f; do
      [ -n "$f" ] || continue
      RETRY_N=$((RETRY_N + 1)); RETRY_FILE="$f"
    done <<EOF
$(appd_failed_files "$NODE_LOG")
EOF
    if [ "$RETRY_N" = 1 ] && [ -f "$RETRY_FILE" ]; then
      echo "  one test file failed — re-running $RETRY_FILE alone, once."
      RETRY_LOG="$(mktemp)"
      if ${OWN_TMP:+bash "$OWN_TMP"} node --test --test-timeout="$TEST_TIMEOUT_MS" "$RETRY_FILE" > "$RETRY_LOG" 2>&1; then
        echo "[gate] retried once: $RETRY_FILE"
        echo "[gate] what the full run said about it:"
        appd_failure_excerpt "$NODE_LOG" "$RETRY_FILE" || true
      else
        tail -30 "$RETRY_LOG"
        echo "REFUSING: server tests failed twice on $RETRY_FILE (retry log: $RETRY_LOG)" >&2; exit 1
      fi
    else
      tail -30 "$NODE_LOG"
      echo "REFUSING: server tests failed ($RETRY_N file(s))" >&2; exit 1
    fi
  fi
  # The FULL run's count: a floor met by one file re-run on its own would be no
  # floor at all.
  NODE_COUNT="$(grep -oE '^# pass [0-9]+' "$NODE_LOG" | grep -oE '[0-9]+' || echo 0)"
  # ...except for the one file that was retried and has just passed alone: its
  # share comes from the retry, every other file's from the full run. Without
  # this a flake in any file bigger than the floor's margin refused a green tree
  # (build.sh, 2026-09-19), and a file that ran out of time - whose unstarted
  # tests the full run never counted at all - always would. Its passes in the
  # full run are counted by name, which can only over-count (two files may share
  # a test name), so the credit can come out too small, never too big.
  if [ -n "${RETRY_FILE:-}" ]; then
    IN_FULL="$(awk 'NR == FNR { want[$0] = 1; next } $0 in want { n++ } END { print n + 0 }' \
      <(appd_passed_names "$RETRY_LOG") <(appd_passed_names "$NODE_LOG"))"
    RETRY_PASSED="$(grep -oE '^# pass [0-9]+' "$RETRY_LOG" | grep -oE '[0-9]+' || echo 0)"
    NODE_COUNT=$((NODE_COUNT - IN_FULL + RETRY_PASSED))
    rm -f "$RETRY_LOG"
  fi
  rm -f "$NODE_LOG"
  [ "${NODE_COUNT:-0}" -ge "$APPD_MIN" ] \
    || { echo "REFUSING: server tests reported $NODE_COUNT passes, expected >= $APPD_MIN" >&2; exit 1; }
  echo "  server tests: $NODE_COUNT passed"

  # The phone is built from the same :core and :ui. A desktop release that broke
  # the daily driver's build would not be noticed until the next APK.
  $GRADLE :app:assembleDebug >> "$LOG" 2>&1 || {
    tail -40 "$LOG"; echo "REFUSING: :app:assembleDebug failed (full log: $LOG)" >&2; exit 1; }
  echo "  :app:assembleDebug still builds"
fi

# ------------------------------------------------------------- 2. linux build
echo "[2/7] linux .deb"
$GRADLE -PcoreBinary="$CORE_LINUX" :app-desktop:packageDeb :app-desktop:createDistributable >> "$LOG" 2>&1 || {
  tail -40 "$LOG"; echo "REFUSING: linux package failed (full log: $LOG)" >&2; exit 1; }
DEB_SRC="$BUILD/compose/binaries/main/deb/$DEB"
# ARTIFACTS, never exit codes: `packageMsi` on Linux exits 0 having produced
# nothing at all, and that is the shape of every packaging failure here.
[ -f "$DEB_SRC" ] || { echo "REFUSING: $DEB_SRC was not produced" >&2; exit 1; }
echo "  $(basename "$DEB_SRC") $(stat -c %s "$DEB_SRC") bytes"

# The optional features (serving local AI, running work as a device) are Node
# programs, and the native claude build no longer implies node exists on the
# machine. Compose's DSL exposes no dependency field, so it is added to the
# built package directly — Recommends, not Depends: the app itself runs fine
# without node, apt installs Recommends by default, and --no-install-recommends
# still lets a minimal install decline. Verified after the repack, since a
# packaging step that exits 0 having done nothing is the house failure shape.
#
# The same repack is also where the package gets a postrm with anything in it —
# see the block below the control edit.
DEB_TMP="$BUILD/deb-recommends"
rm -rf "$DEB_TMP"; mkdir -p "$DEB_TMP"
dpkg-deb -R "$DEB_SRC" "$DEB_TMP/root" >> "$LOG" 2>&1
if grep -q '^Recommends:' "$DEB_TMP/root/DEBIAN/control"; then
  echo "REFUSING: the deb already carries Recommends — blind append would corrupt it" >&2; exit 1
fi
# jpackage's control ends with a blank line; a field appended after it reads
# as a SECOND package paragraph and dpkg-deb refuses the whole file. One
# paragraph in, one out.
sed -i '/^$/d' "$DEB_TMP/root/DEBIAN/control"
printf 'Recommends: nodejs (>= 16)\n' >> "$DEB_TMP/root/DEBIAN/control"

# ------------------------------------------------------- uninstall hygiene
#
# jpackage's postrm validates $1 and exits 0 — it is a no-op with a manual
# page's worth of comments in it. So `apt purge huginn-desktop-kt` removed the
# application and left every per-user file it had ever written, including
# settings.json, which holds the daemon's bearer token in PLAINTEXT (the app
# says so itself, in DesktopSettings), and settings.json.corrupt, the copy the
# loader makes when the file will not parse. Two copies of a root-equivalent
# credential outliving the only program that used them.
#
# PREPENDED, NOT REPLACED. jpackage's script is generated and may grow real
# work in a future JDK, so this goes in after the shebang and falls through to
# whatever was already there. The marker below is how a second injection is
# caught rather than silently doubled — the same refusal the Recommends check
# above makes, for the same reason.
POSTRM="$DEB_TMP/root/DEBIAN/postrm"
if [ -f "$POSTRM" ] && grep -q 'huginn-uninstall-hygiene' "$POSTRM"; then
  echo "REFUSING: the deb's postrm already carries the hygiene block — blind prepend would double it" >&2; exit 1
fi
cat > "$DEB_TMP/hygiene.sh" <<'HYGIENE_EOF'
### BEGIN huginn-uninstall-hygiene (injected by mobile/scripts/release-desktop.sh) ###
#
# ON PURGE ONLY. These are per-user dotfiles under $HOME. dpkg does not track
# them, they are not conffiles, and `apt remove` is meant to be undone by `apt
# install`. Purge is where Debian puts "and the configuration too", so purge is
# where this goes.
#
# THE DESKTOP'S OWN FILES ONLY (owner rule 2026-10-15: huginn core, which
# includes the CLI, is the product; the desktop is a layer on top). The device
# row, the local-AI tier, the CLI in ~/.huginn and their units belong to the
# core, which adopted this app's device id, so purging the app leaves them
# working. `huginn uninstall` removes the whole stack.
#
# DEFENSIVE BY CONSTRUCTION: no `set -e`, every path quoted, every rm aimed at
# a name spelled out in full, nothing globbed, and exit 0 unconditionally. A
# maintainer script that fails leaves the package half-configured, and this one
# is doing housekeeping — it has no business being able to break an uninstall.
#
# ⚠ AND IT RUNS AS ROOT IN HOMES IT DOES NOT OWN. Every name under a home is its
# account's to choose: a link planted at .config (to /etc, say) or at
# .config/huginn-desktop-kt turned these rm's into root deleting whatever the
# link reached. So a home is cleaned only when its account owns it, a path with
# a symlink anywhere below the home is left alone, and the rm's run AS the
# home's owner (setpriv, util-linux): what that account could not delete
# itself, this does not delete either. Root's own home is root's.
#
# ⚠ AND WHAT RUNS AS AN ACCOUNT TAKES NOTHING OF ROOT'S WITH IT. That account
# can trace any process of its own, and dpkg runs this from the operator's
# terminal: a command left holding that terminal would take keystrokes pushed
# into it, for the operator's shell to run once the purge is done, and root's
# environment would be readable in /proc. So each one runs in a session of its
# own with no controlling terminal (setsid), nothing on stdin (the loop's is
# the passwd list), no output, and PATH for an environment. Where setsid cannot
# do that, the other accounts' homes are left as they are.
if [ "$1" = purge ]; then
  hy_nolink() {   # $1 = home, $2 = path under it: true when no part of $2 is a link
    hy_p="$1"; hy_r="$2"
    while [ -n "$hy_r" ]; do
      hy_p="$hy_p/${hy_r%%/*}"
      case "$hy_r" in */*) hy_r="${hy_r#*/}" ;; *) hy_r="" ;; esac
      [ -L "$hy_p" ] && return 1
    done
    return 0
  }
  hy_detach=; setsid --fork --wait true </dev/null >/dev/null 2>&1 && hy_detach=1
  hy_as() {       # $1 = uid, $2 = gid, then a command to run as that account
    hy_u="$1"; hy_g="$2"; shift 2
    if [ "$hy_u" = 0 ]; then "$@"
    elif [ -n "$hy_detach" ]; then
      env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin setsid --fork --wait \
        setpriv --reuid="$hy_u" --regid="$hy_g" --clear-groups -- "$@" </dev/null >/dev/null 2>&1
    else return 1
    fi
  }
  # uid >= 1000 is "a person", and root is added because plenty of these boxes
  # run as root and would otherwise be the one home this never cleaned. nobody
  # (65534) is excluded: it has a home path and no business owning one.
  getent passwd 2>/dev/null \
    | awk -F: '($3 >= 1000 && $3 < 65534) || $3 == 0 { print $3 ":" $4 ":" $6 }' \
    | while IFS=: read -r uid gid h; do
    case "$h" in
      /*) ;;
      *) continue ;;                 # relative or empty: not a home, not ours
    esac
    [ -d "$h" ] || continue
    # The account's OWN home only: a shared directory or a system path given as
    # somebody's home is not theirs to have cleaned.
    [ "$(stat -L -c %u -- "$h" 2>/dev/null)" = "$uid" ] || continue
    # settings.json holds the daemon's bearer token in plaintext.
    hy_nolink "$h" .config/huginn-desktop-kt && hy_as "$uid" "$gid" rm -rf -- "$h/.config/huginn-desktop-kt"
    hy_nolink "$h" .cache/huginn-desktop-kt && hy_as "$uid" "$gid" rm -rf -- "$h/.cache/huginn-desktop-kt"
    hy_nolink "$h" .local/share/applications/huginn-desktop-kt.desktop \
      && hy_as "$uid" "$gid" rm -f -- "$h/.local/share/applications/huginn-desktop-kt.desktop"
    # The app's login entry, only when it starts THIS package (a portable
    # install of the app writes the same name).
    hy_nolink "$h" .config/autostart/huginn-desktop-kt.desktop \
      && hy_as "$uid" "$gid" grep -qs '/opt/huginn-desktop-kt/' "$h/.config/autostart/huginn-desktop-kt.desktop" \
      && hy_as "$uid" "$gid" rm -f -- "$h/.config/autostart/huginn-desktop-kt.desktop"
  done
fi
### END huginn-uninstall-hygiene ###
HYGIENE_EOF
if [ -f "$POSTRM" ]; then
  head -1 "$POSTRM" | grep -q '^#!' \
    || { echo "REFUSING: the deb's postrm does not start with a shebang — refusing to prepend into it" >&2; exit 1; }
  { head -1 "$POSTRM"; cat "$DEB_TMP/hygiene.sh"; tail -n +2 "$POSTRM"; } > "$DEB_TMP/postrm.new"
else
  { printf '#!/bin/sh\n'; cat "$DEB_TMP/hygiene.sh"; printf 'exit 0\n'; } > "$DEB_TMP/postrm.new"
fi
mv -f "$DEB_TMP/postrm.new" "$POSTRM"
chmod 0755 "$POSTRM"
# Parsed before it is shipped. A maintainer script with a syntax error is only
# discovered by the person removing the package, at which point dpkg leaves it
# half-configured and they get to fix it by hand.
sh -n "$POSTRM" || { echo "REFUSING: the assembled postrm does not parse" >&2; exit 1; }

dpkg-deb -b "$DEB_TMP/root" "$DEB_TMP/$DEB" >> "$LOG" 2>&1
[ -f "$DEB_TMP/$DEB" ] || { echo "REFUSING: Recommends repack produced no deb" >&2; exit 1; }
[ "$(dpkg-deb -f "$DEB_TMP/$DEB" Recommends)" = "nodejs (>= 16)" ] || {
  echo "REFUSING: repacked deb does not answer for its Recommends field" >&2; exit 1; }
# ARTIFACTS, never exit codes — read back out of the REBUILT package, because a
# control file edited in a directory dpkg-deb then failed to include is exactly
# the shape of a packaging step that exits 0 having done nothing.
rm -rf "$DEB_TMP/ctrl"
dpkg-deb -e "$DEB_TMP/$DEB" "$DEB_TMP/ctrl" >> "$LOG" 2>&1
grep -q 'huginn-uninstall-hygiene' "$DEB_TMP/ctrl/postrm" 2>/dev/null || {
  echo "REFUSING: the rebuilt deb's postrm does not carry the hygiene block" >&2; exit 1; }
[ -x "$DEB_TMP/ctrl/postrm" ] || {
  echo "REFUSING: the rebuilt deb's postrm is not executable — dpkg would never run it" >&2; exit 1; }
mv -f "$DEB_TMP/$DEB" "$DEB_SRC"
rm -rf "$DEB_TMP"
echo "  Recommends: nodejs (>= 16) + purge-time hygiene postrm injected ($(stat -c %s "$DEB_SRC") bytes repacked)"

# ------------------------------------- 2b. portable tarball + native arch package
#
# Debian AND Arch in every standard cut (owner, 2026-10-14). Same app-image the
# .deb wraps (createDistributable above), so the three Linux artifacts cannot
# disagree about what they contain. package-linux.sh reads each one back and runs
# the unpacked tarball under xvfb — see its header.
echo "[2b/7] linux portable tarball + arch package"
[ -x "$APPIMG/bin/huginn-desktop-kt" ] || { echo "REFUSING: no app-image at $APPIMG" >&2; exit 1; }
LINUX_OUT="$BUILD/linux-extra"
rm -rf "$LINUX_OUT"
scripts/package-linux.sh "$APPIMG" "$DEB_SRC" "$VERSION" "$LINUX_OUT" 2>&1 | tee -a "$LOG"
# ⚠ `| tee` hides the exit code, so the ARTIFACTS are the gate, never $?.
[ -f "$LINUX_OUT/$TGZ" ] && [ -f "$LINUX_OUT/$ARCHPKG" ] || {
  echo "REFUSING: package-linux.sh did not produce $TGZ and $ARCHPKG (full log: $LOG)" >&2; exit 1; }

# ----------------------------------------------------------- 3. windows build
if [ "$LINUX_ONLY" = 0 ]; then
  echo "[3/7] windows installer (jpackage.exe under wine -> linux makensis)"

  command -v wine >/dev/null || { echo "REFUSING: wine is not installed" >&2; exit 1; }
  command -v xvfb-run >/dev/null || { echo "REFUSING: xvfb-run is not installed" >&2; exit 1; }
  MAKENSIS="$(command -v makensis || true)"
  # The apt package first, the electron-builder cache only as a fallback: that
  # cache is a download directory some other tool owns and is free to prune.
  [ -n "$MAKENSIS" ] || MAKENSIS="$(ls -1 /root/.cache/electron-builder/nsis-*/nsis-*/linux/makensis 2>/dev/null | head -1 || true)"
  [ -n "$MAKENSIS" ] || { echo "REFUSING: no makensis (apt install nsis)" >&2; exit 1; }

  # Fetch the Windows JDK if the cache is cold. It is only the jmods (for the
  # cross-jlink) and jpackage.exe itself that are needed, but Temurin ships them
  # in one archive.
  if [ ! -x "$WIN_JDK/bin/jpackage.exe" ]; then
    echo "  fetching the Windows JDK into $(dirname "$WIN_JDK")"
    PARENT="$(dirname "$WIN_JDK")"
    install -d "$PARENT"
    curl -fsSL -o "$PARENT/temurin17-win-x64.zip" "$WIN_JDK_URL"
    (cd "$PARENT" && unzip -q -o temurin17-win-x64.zip)
    UNPACKED="$(ls -1d "$PARENT"/jdk-17* | head -1)"
    ln -sfn "$(basename "$UNPACKED")" "$WIN_JDK"
    [ -x "$WIN_JDK/bin/jpackage.exe" ] || { echo "REFUSING: no jpackage.exe after fetch" >&2; exit 1; }
  fi

  # The Windows-x64 runtime classpath. Its whole job is to differ from the Linux
  # one in exactly one artifact (skiko), and the task asserts that itself.
  $GRADLE :app-desktop:windowsAppLibs >> "$LOG" 2>&1 || {
    tail -40 "$LOG"; echo "REFUSING: windowsAppLibs failed (full log: $LOG)" >&2; exit 1; }

  # skiko does not load its native from the jar in a packaged app — Compose
  # extracts it beside the jars and points `skiko.library.path` at APPDIR. The
  # Linux path gets that for free from createDistributable; the Windows one has
  # to do it here, and without it the app installs perfectly and dies at first paint.
  (cd "$WIN/lib" && unzip -o -q skiko-awt-runtime-windows-x64-*.jar \
      'skiko-windows-x64.dll*' 'icudtl.dat' -d . && mkdir -p resources)
  [ -f "$WIN/lib/skiko-windows-x64.dll" ] || {
    echo "REFUSING: skiko-windows-x64.dll was not extracted" >&2; exit 1; }
  # JNA's native the same way, out of the very jna jar staged above. Left to
  # itself JNA unpacks an UNSIGNED copy into %TEMP% at first use, which WDAC,
  # Smart App Control or an ASR rule may block, and the lock check then reads
  # "unknown" (a locked PC would no longer end a screen share). Beside the jars
  # it is signed with the launcher below, and the launcher's jna options make
  # it the only one JNA loads. See scripts/jna-windows.sh.
  scripts/jna-windows.sh stage "$WIN/lib" || exit 1

  # The jlink module list is READ OUT of the Linux runtime image rather than
  # written here. It is the same application, so it is the same module set, and a
  # second hand-maintained copy would drift the moment a dependency reached for
  # java.sql. Compose computes it; this just reuses the answer.
  MODULES=$(grep -o 'MODULES="[^"]*"' "$BUILD/compose/tmp/main/runtime/release" \
            | sed 's/MODULES="//; s/"$//' | tr ' \n' ',,' | sed 's/,$//')
  [ -n "$MODULES" ] || { echo "REFUSING: could not read MODULES from the linux runtime image" >&2; exit 1; }
  echo "  jlink modules: $MODULES"

  rm -rf "$WIN/runtime" "$WIN/image" "$WIN/out"
  mkdir -p "$WIN/out"
  xvfb-run -a wine "$WIN_JDK/bin/jlink.exe" \
    --module-path "$(winepath -w "$WIN_JDK/jmods")" \
    --add-modules "$MODULES" \
    --strip-debug --no-header-files --no-man-pages \
    --output "$(winepath -w "$PWD/$WIN")\\runtime" >> "$LOG" 2>&1 || true
  [ -f "$WIN/runtime/release" ] || {
    tail -40 "$LOG"; echo "REFUSING: cross-jlink produced no runtime image" >&2; exit 1; }

  # The java-options are Compose's own, copied from the launcher .cfg that
  # createDistributable generated for Linux, then three for Windows alone: JNA
  # loads app\jnidispatch.dll ($APPDIR), never unpacks one into %TEMP% and
  # never takes one from PATH (scripts/jna-windows.sh checks the .cfg). jpackage
  # puts every jar in --input on the classpath itself, so there is nothing to
  # post-process.
  xvfb-run -a wine "$WIN_JDK/bin/jpackage.exe" \
    --type app-image \
    --name huginn-desktop-kt \
    --app-version "$VERSION" \
    --description "Huginn desktop client" \
    --vendor silencelen \
    --icon "$(winepath -w "$PWD/app-desktop/packaging/huginn.ico")" \
    --input "$(winepath -w "$PWD/$WIN/lib")" \
    --main-jar "app-desktop-$VERSION.jar" \
    --main-class com.silencelen.huginn.desktop.MainKt \
    --runtime-image "$(winepath -w "$PWD/$WIN/runtime")" \
    --dest "$(winepath -w "$PWD/$WIN/image")" \
    --java-options '-Dcompose.application.resources.dir=$APPDIR\resources' \
    --java-options '-Dcompose.application.configure.swing.globals=true' \
    --java-options '-Dskiko.library.path=$APPDIR' \
    --java-options '-Djna.boot.library.path=$APPDIR' \
    --java-options '-Djna.nounpack=true' \
    --java-options '-Djna.nosys=true' >> "$LOG" 2>&1 || true
  APP_IMAGE="$WIN/image/huginn-desktop-kt"
  [ -f "$APP_IMAGE/huginn-desktop-kt.exe" ] || {
    tail -40 "$LOG"; echo "REFUSING: jpackage under wine produced no launcher" >&2; exit 1; }
  file "$APP_IMAGE/huginn-desktop-kt.exe" | grep -q 'PE32+ executable' || {
    echo "REFUSING: the app-image launcher is not a Windows PE binary" >&2; exit 1; }

  # The launcher jpackage made is what Start-menu shortcuts and the Startup
  # entry run, and JNA's native is the DLL its JVM loads from app\: both signed
  # BEFORE makensis packs them. Then the gate, on what makensis will pack: the
  # DLL is there, is the image's own jna jar's (so its version is the one that
  # jar expects), is signed, and the launcher points JNA at it and nowhere else.
  "$REPO_ROOT/scripts/sign-windows.sh" "$APP_IMAGE/huginn-desktop-kt.exe" "$APP_IMAGE/app/jnidispatch.dll" >> "$LOG" 2>&1 || {
    echo "REFUSING: could not sign the Windows launcher and JNA's native (full log: $LOG)" >&2; exit 1; }
  scripts/jna-windows.sh check "$APP_IMAGE/app" "$APP_IMAGE/app/huginn-desktop-kt.cfg" || exit 1
  # -V4 into a log of its own, not -V2 appended to the shared one. That is the
  # only verbosity that prints the RESOLVED plugin calls, and the assertion below
  # reads the stamped identity off the compiler instead of trusting the source it
  # was supposed to come from. A relative -DPLUGIN_DIR would be accepted, add
  # nothing, and fail as "Plugin not found" — hence the absolute path.
  "$MAKENSIS" -V4 \
    -DAPP_VERSION="$VERSION" \
    -DSRC_DIR="$PWD/$APP_IMAGE" \
    -DOUT_FILE="$PWD/$WIN/out/$EXE" \
    -DPLUGIN_DIR="$PLUGIN_DIR" \
    -DICON_FILE="$PWD/app-desktop/packaging/huginn.ico" \
    -DCORE_EXE="$CORE_WIN" \
    "$NSI" > "$LOG.nsis" 2>&1 || {
    cat "$LOG.nsis" >> "$LOG"; tail -40 "$LOG.nsis"
    echo "REFUSING: makensis failed (full log: $LOG)" >&2; exit 1; }
  cat "$LOG.nsis" >> "$LOG"
  [ -f "$WIN/out/$EXE" ] || { echo "REFUSING: $EXE was not produced" >&2; exit 1; }
  "$REPO_ROOT/scripts/sign-windows.sh" "$WIN/out/$EXE" >> "$LOG" 2>&1 || {
    echo "REFUSING: could not sign $EXE" >&2; exit 1; }
  # PROVE it is what it claims to be, rather than trusting that makensis exited 0.
  file "$WIN/out/$EXE" | grep -q 'Nullsoft Installer self-extracting archive' || {
    file "$WIN/out/$EXE"; echo "REFUSING: $EXE is not an NSIS installer" >&2; exit 1; }

  # The identity this installer will actually stamp, taken from the compiled
  # instruction rather than the .nsi. This is the check that would have caught
  # 0.3.1: an installer that stamps nothing builds, installs, launches and passes
  # every other gate here, and then Windows drops each toast in silence. Empty
  # means no SetLnkAUMI survived into the installer at all.
  STAMPED=$(sed -n 's/^Plugin command: SetLnkAUMI .*\.lnk //p' "$LOG.nsis" | head -1)
  [ "$STAMPED" = "$KT_AUMID" ] || {
    echo "REFUSING: the installer stamps '$STAMPED', the app posts as '$KT_AUMID'" >&2; exit 1; }
  echo "  $EXE $(stat -c %s "$WIN/out/$EXE") bytes"
  echo "  $(file -b "$WIN/out/$EXE")"
  echo "  stamps AUMID $STAMPED on the Start Menu shortcut"

  # ------------------------------------------------- 3b. run it, under wine
  #
  # The only check that covers the whole chain. An installer can build, install
  # and leave an app that dies on its first frame — a wrong skiko native does
  # exactly that, and every step before this one passes.
  if [ "$SKIP_WINE_INSTALL" = 0 ]; then
    echo "  installing under wine and launching the result"
    [ -d "$WINEPREFIX" ] || xvfb-run -a wineboot -u >> "$LOG" 2>&1
    # WIPED BEFORE THE INSTALL, not after. The installer writes its answer file
    # only when no settings.json exists (that is what keeps a silent self-update
    # from re-answering the owner's real configuration), so a prefix left over
    # from the previous release would make this smoke test prove nothing while
    # passing.
    PROBE_HOME="$WINEPREFIX/drive_c/users/$(id -un)/.config/huginn-desktop-kt"
    rm -rf "$PROBE_HOME"
    xvfb-run -a wine "$WIN/out/$EXE" /S >> "$LOG" 2>&1 || true
    # wine keeps HKCU in memory and writes user.reg only when wineserver shuts
    # down (a few seconds after the last process exits). Reading the file before
    # that refused a good installer once (1.2.1: the key landed 8 minutes after
    # the gate looked). Wait for the flush; -w returns when the server is gone.
    wineserver -w >> "$LOG" 2>&1 || true
    INSTALLED="$WINEPREFIX/drive_c/users/$(id -un)/AppData/Local/Programs/huginn-desktop-kt"
    [ -f "$INSTALLED/huginn-desktop-kt.exe" ] || {
      echo "REFUSING: the installer did not put a launcher in $INSTALLED" >&2; exit 1; }
    # The same gate on what the installer laid down, not only on what it packed.
    scripts/jna-windows.sh check "$INSTALLED/app" "$INSTALLED/app/huginn-desktop-kt.cfg" || exit 1

    # READ THE REGISTRY THE INSTALLER JUST WROTE. The source gate above proves the
    # instruction is in the .nsi; this proves it survived compilation and ran.
    # wine keeps HKCU in a plain text file, so no wine invocation is needed and
    # this cannot hang the release.
    SCHEME_CMD=$(sed -n '/^\[Software\\\\Classes\\\\huginn\\\\shell\\\\open\\\\command\]/,/^$/p' \
      "$WINEPREFIX/user.reg" | sed -n 's/^@="\(.*\)"$/\1/p' | head -1)
    [ -n "$SCHEME_CMD" ] || {
      echo "REFUSING: the installed app has no huginn:// open command in HKCU — its toast buttons would answer 'don't know how to open the link huginn'" >&2
      exit 1; }
    echo "  huginn:// open command registered: $SCHEME_CMD"

    # ---------------------------------------- the installer's own answer file
    #
    # READ BEFORE THE APP IS LAUNCHED, because the app CONSUMES it — the whole
    # point of that file is that it is read once and deleted, so a check after
    # the launch below would be checking that the deletion worked rather than
    # that the write did.
    #
    # `/S` shows no pages, so what lands here is the SECTION DEFAULTS. That is
    # exactly the half worth proving from Linux: the page's own ticking can only
    # be exercised on a Windows desktop, but the defaults, the JSON shape and the
    # path all come out of the compiled installer.
    FIRST_RUN_JSON="$PROBE_HOME/first-run.json"
    [ -f "$FIRST_RUN_JSON" ] || {
      echo "REFUSING: the installer wrote no $KT_FIRSTRUN — every components-page tick would be discarded" >&2
      exit 1; }
    for key in claudePath device localAi autostart; do
      grep -qE "\"$key\"[[:space:]]*:[[:space:]]*(true|false)" "$FIRST_RUN_JSON" || {
        cat "$FIRST_RUN_JSON"
        echo "REFUSING: $KT_FIRSTRUN has no boolean \"$key\" — the app reads that key and would find nothing" >&2
        exit 1; }
    done
    echo "  $KT_FIRSTRUN written by the silent install ($(tr -d ' \n\r' < "$FIRST_RUN_JSON"))"

    # A settings file it wrote itself is the proof. "The process is still alive"
    # is not: a JVM that failed to find its main class is alive too. The client
    # generates a clientId on first construction and writes it through, so this
    # file existing means the app's own code ran.
    rm -f "$PROBE_HOME/settings.json"
    ( cd "$INSTALLED" && timeout 120 xvfb-run -a -s "-screen 0 1400x900x24" \
        wine ./huginn-desktop-kt.exe >> "$LOG" 2>&1 & )
    for _ in $(seq 1 24); do
      [ -f "$PROBE_HOME/settings.json" ] && break
      sleep 5
    done
    # settings.json is written EARLY in main() (the client id on construction);
    # the installer's answer file is consumed LATER, after the setup controller
    # is built. Under wine's software renderer that gap is tens of seconds, and
    # 1.4.0 was refused for an answer file the app had simply not reached yet —
    # the first smoke that ever exercised the path, because every earlier one
    # found a settings.json from the previous smoke and the installer wrote no
    # answers at all. Give it a minute before pulling the plug.
    if [ -f "$FIRST_RUN_JSON" ]; then
      for _ in $(seq 1 12); do
        [ -f "$FIRST_RUN_JSON" ] || break
        sleep 5
      done
    fi
    # Bracketed so the pattern cannot match the shell that is running it — a
    # `pkill -f` of a literal string reliably kills its own invoking command line.
    pkill -f '[h]uginn-desktop-kt\.exe' >/dev/null 2>&1 || true
    [ -f "$PROBE_HOME/settings.json" ] || {
      tail -40 "$LOG"
      echo "REFUSING: the installed app never got as far as writing its settings" >&2; exit 1; }
    # skiko cannot make a GL/DX context under wine+Xvfb and falls back to
    # software. Expected, and not a failure — it does mean the GPU path is never
    # exercised here.
    echo "  installed app launched and initialised (software renderer under wine)"

    # THE OTHER HALF OF THE HAND-OFF: the app reads the answer file once and
    # deletes it. A file that survives is a file re-parsed on every launch for
    # the life of the install, which would replay install-time ticks over
    # settings the owner has changed since.
    # ⚠ AN `if`, NOT `[ -f x ] && { … }`. This script runs under `set -e`, and a
    # trailing AND-list whose test is FALSE exits the shell with status 1 — so
    # the good outcome (the file is gone) would abort the release right here.
    if [ -f "$FIRST_RUN_JSON" ]; then
      echo "REFUSING: $KT_FIRSTRUN survived first launch — the installer's answers would replay forever" >&2
      exit 1
    fi
    echo "  $KT_FIRSTRUN consumed by first launch"
  fi
fi

# ------------------------------------------------ 4. checksums + manifest
echo "[4/7] checksums + manifest"
rm -rf "$DIST"; mkdir -p "$DIST"
cp "$DEB_SRC" "$DIST/$DEB"
cp "$LINUX_OUT/$TGZ" "$DIST/$TGZ"
cp "$LINUX_OUT/$ARCHPKG" "$DIST/$ARCHPKG"
[ "$LINUX_ONLY" = 1 ] || cp "$WIN/out/$EXE" "$DIST/$EXE"

node - "$VERSION" "$DIST" "$LINUX_ONLY" "$EXE" "$DEB" "$TGZ" "$ARCHPKG" << 'EOF' > "$DIST/manifest.json"
const fs = require('fs'), crypto = require('crypto'), path = require('path')
const [version, dist, linuxOnly, exe, deb, tgz, archpkg] = process.argv.slice(2)
const entry = (name) => {
  const p = path.join(dist, name)
  return {
    file: name,
    sha256: crypto.createHash('sha256').update(fs.readFileSync(p)).digest('hex'),
    size: fs.statSync(p).size,
  }
}
// ⚠ 'linux-x64' STAYS THE .deb FOREVER: every client before 1.13 looks that key
// up. The portable tarball and the Arch package get keys of their own, which old
// clients simply never ask for (UpdatePlatform.forInstall picks the new ones).
const man = { version, releasedAt: new Date().toISOString(), artifacts: {
  'linux-x64': entry(deb),
  'linux-x64-portable': entry(tgz),
  'linux-x64-arch': entry(archpkg),
} }
if (linuxOnly !== '1') man.artifacts['windows-x64'] = entry(exe)
// The changelog section for THIS version, so the client can show what changed
// without a second fetch.
const clog = fs.readFileSync('app-desktop/CHANGELOG.md', 'utf8')
const m = clog.split(`## ${version}`)[1]
if (m) man.notes = m.split(/\n## /)[0].trim().slice(0, 2000)
console.log(JSON.stringify(man, null, 1))
EOF
node -e "const m=require('$PWD/$DIST/manifest.json');
  if (m.version!=='$VERSION') { console.error('manifest version mismatch'); process.exit(1) }
  for (const [k,a] of Object.entries(m.artifacts)) {
    if (!/^[0-9a-f]{64}\$/.test(a.sha256)) { console.error('bad sha256 for '+k); process.exit(1) }
  }
  for (const k of ['linux-x64','linux-x64-portable','linux-x64-arch']) {
    if (!m.artifacts[k]) { console.error('manifest lacks '+k); process.exit(1) }
  }
  console.log('  manifest:', Object.keys(m.artifacts).join(', '))"

# ------------------------------------------------------------------ 5. stage
echo "[5/7] stage (artifacts first, manifest last, atomic)"
# ORDER MATTERS. A manifest visible before the file it names is a client that
# downloads a 404; every move is a rename within the same filesystem so a reader
# sees the old file or the new one and never a partial.
install -d -m 755 "$CHANNEL_DIR"
for f in "$DIST/$DEB" "$DIST/$TGZ" "$DIST/$ARCHPKG" "$DIST/$EXE"; do
  [ -f "$f" ] || continue
  b=$(basename "$f")
  install -m 644 "$f" "$CHANNEL_DIR/$b.tmp"
  mv "$CHANNEL_DIR/$b.tmp" "$CHANNEL_DIR/$b"
done
install -m 644 app-desktop/CHANGELOG.md "$CHANNEL_DIR/CHANGELOG.md.tmp"
mv "$CHANNEL_DIR/CHANGELOG.md.tmp" "$CHANNEL_DIR/CHANGELOG.md"
install -m 644 "$DIST/manifest.json" "$CHANNEL_DIR/manifest.json.tmp"
mv "$CHANNEL_DIR/manifest.json.tmp" "$CHANNEL_DIR/manifest.json"
echo "  staged into $CHANNEL_DIR"

# ------------------------------------------------------------------ 6. prune
echo "[6/7] prune (keep $KEEP versions)"
node - "$CHANNEL_DIR" "$KEEP" << 'EOF'
const fs = require('fs'), path = require('path')
const [dir, keepStr] = process.argv.slice(2)
const keep = Number(keepStr)
// Every shape: Huginn-Desktop-Setup-0.1.0.exe, huginn-desktop-kt_0.1.0-1_amd64.deb,
// huginn-desktop-kt-0.1.0-linux-x64.tar.gz and huginn-desktop-kt-0.1.0-1-x86_64.pkg.tar.zst.
// ⚠ '-' after the version too: without it the tarball's version is invisible
// here and its files are never pruned.
const VER = /[-_](\d+\.\d+\.\d+)(?:-\d+)?[-_.]/
// The version a file BELONGS TO, or null. Deciding by `name.includes(version)`
// instead is a substring bug waiting for the first double-digit major: "1.0.0"
// is a substring of "11.0.0", so pruning 1.0.0 would delete 11.0.0's installer
// out from under a client that is mid-download.
const versionOf = (f) => (f.match(VER) || [])[1] || null
const vers = new Set(fs.readdirSync(dir).map(versionOf).filter(Boolean))
const cmp = (a, b) => {
  const A = a.split('.').map(Number), B = b.split('.').map(Number)
  return (B[0] - A[0]) || (B[1] - A[1]) || (B[2] - A[2])
}
const doomed = new Set([...vers].sort(cmp).slice(keep))
for (const f of fs.readdirSync(dir)) {
  if (doomed.has(versionOf(f))) { fs.unlinkSync(path.join(dir, f)); console.log('  pruned', f) }
}
EOF

# --------------------------------------------------- 7. verify through the wire
echo "[7/7] verify through the wire"
TOKEN=$(cat "$TOKEN_FILE")
PIN=$(appd_pin) || exit 1
SERVED=$(appd_curl -sf "$BASE_URL$FEED/manifest" \
  | node -p "JSON.parse(require('fs').readFileSync(0,'utf8')).version")
[ "$SERVED" = "$VERSION" ] || { echo "FAIL: served manifest says '$SERVED'" >&2; exit 1; }
for f in "$DIST/$DEB" "$DIST/$TGZ" "$DIST/$ARCHPKG" "$DIST/$EXE"; do
  [ -f "$f" ] || continue
  b=$(basename "$f")
  LEN=$(appd_curl -sf -o /dev/null -w '%{size_download}' \
    "$BASE_URL$FEED/$b")
  WANT=$(stat -c %s "$f")
  [ "$LEN" = "$WANT" ] || { echo "FAIL: $b served $LEN bytes, built $WANT" >&2; exit 1; }
  echo "  $b OK ($LEN bytes)"
done

# ---------------------------------------- GitHub Release (the update source now)
# Publish to GitHub FIRST, because the client probe below fetches from GitHub. Tag
# desktop-v<version>, notes from app-desktop/CHANGELOG.md, and the installers PLUS
# manifest.json — the sha256 authority the updater verifies each artifact against.
# REQUIRED, not best-effort: the desktop updater now pulls from GitHub, so a
# release that does not reach GitHub is a release no client can install. The appd
# staging above stays only as the transition path for already-installed 0.5.x
# clients (they still poll $FEED). Dev-only skip (also skips the probe):
# HUGINN_NO_GH_RELEASE=1.
if [ "${HUGINN_NO_GH_RELEASE:-}" != 1 ]; then
  # `../scripts/` — this script cd'd to mobile/ (top); github-release.sh lives at
  # the repo-root scripts/. Absolute artifact paths ($CHANNEL_DIR), because
  # github-release.sh cd's to the repo root before it checks they exist.
  # Build the artifact list to match what was actually staged. --linux-only skips the
  # Windows installer at :375 and in the staging loop, but this list demanded it
  # unconditionally and github-release.sh refuses a missing artifact — so a
  # --linux-only run hard-failed HERE, after the live channel had already been updated.
  GH_ARTIFACTS=("$CHANNEL_DIR/manifest.json#Release manifest (per-artifact sha256)"
                "$CHANNEL_DIR/$DEB#Linux .deb (amd64)"
                "$CHANNEL_DIR/$TGZ#Linux portable, self-updating (any distro: huginn desktop install)"
                "$CHANNEL_DIR/$ARCHPKG#Arch Linux package (pacman -U)")
  [ "$LINUX_ONLY" = 1 ] || GH_ARTIFACTS+=("$CHANNEL_DIR/$EXE#Windows installer (NSIS, per-user)")
  ../scripts/github-release.sh desktop "$VERSION" "${GH_ARTIFACTS[@]}" \
    || { echo "FAIL: GitHub release desktop-v$VERSION did not publish — the updater fetches from it" >&2; exit 1; }
  echo "GitHub release desktop-v$VERSION published"
  # Let the GitHub API's release listing settle before the client lists it.
  sleep 5

  # And finally through the CLIENT, not through curl — the updater itself lists the
  # GitHub releases, fetches manifest.json from the newest desktop-v*, downloads the
  # artifact and verifies the sha256 it carries. Nothing else proves those programs
  # agree. No token: the GitHub feed is public.
  #
  # NEVER `gradle | tail` on a gate: the pipe's exit status is the LAST command's,
  # so a failing build reads as green. Redirect, then read the code.
  set +e
  $GRADLE -q :app-desktop:updaterProbe \
    --args="--current 0.0.0 --expect $VERSION --cache-dir $BUILD/probe-cache" \
    > "$LOG.probe" 2>&1
  PROBE_RC=$?
  set -e
  sed 's/^/  /' "$LOG.probe"; cat "$LOG.probe" >> "$LOG"
  [ "$PROBE_RC" = 0 ] || { echo "FAIL: the updater could not fetch and verify $VERSION from GitHub" >&2; exit 1; }
fi

if [ "${HUGINN_NO_GH_RELEASE:-}" = 1 ]; then
  # Not a release, but not nothing either: the staging above put $VERSION in appd's
  # legacy channel, and its never-restage check will refuse a real cut of the same
  # version until that channel is put back as it was.
  echo "== $VERSION NOT published to GitHub (HUGINN_NO_GH_RELEASE=1); staged in appd's legacy channel $BASE_URL$FEED, which now refuses to restage $VERSION =="
else
  echo "== $VERSION published: GitHub desktop-v$VERSION (updater source) + $BASE_URL$FEED (0.5.x transition) =="
fi
