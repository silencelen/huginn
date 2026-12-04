#!/usr/bin/env bash
# JNA's Windows native library, shipped signed beside the jars, never unpacked.
#
#   scripts/jna-windows.sh stage <dir>             put <dir>'s jna jar's win32-x86-64
#                                                  jnidispatch.dll beside it
#   scripts/jna-windows.sh check <dir> [<cfg>]     refuse unless <dir>/jnidispatch.dll is that
#                                                  jar's own native and <cfg> starts JNA on it alone
#
# WHY: the desktop's lock check (share/WindowsLock.kt) calls Wtsapi32 through
# JNA, and JNA's default on Windows is to unpack an UNSIGNED jnidispatch.dll
# into %TEMP%\jna-<n> at first use. WDAC, Smart App Control or an ASR rule can
# block an unsigned DLL loaded from %TEMP%; the lock check then reads "unknown"
# for the rest of the run (it fails open) and locking the PC no longer ends a
# screen share. So release-desktop.sh's Windows step stages the DLL with this
# before jpackage (it lands in app\ beside the jars, like skiko's), signs it
# where it signs the launcher, and the launcher starts the JVM with
#   -Djna.boot.library.path=$APPDIR   load app\jnidispatch.dll,
#   -Djna.nounpack=true               never extract one from the jar (nor touch %TEMP%),
#   -Djna.nosys=true                  never take one from PATH or java.library.path,
# so JNA loads that DLL or none. The Linux packages keep JNA's own path.
#
# The check is stricter than JNA's own (which compares the native version
# string only): the DLL must be the jar's win32-x86-64 entry byte for byte,
# apart from what an Authenticode signature changes (PE/COFF spec, "The
# Attribute Certificate Table"): the CheckSum, data directory 4, zero padding to
# 8 bytes and one WIN_CERTIFICATE appended at the end. That pins the version
# AND the architecture, and the same check holds for the signed image and the
# installed app. With HUGINN_SIGN_REQUIRED=1 (every release) the DLL must carry
# that table; scripts/sign-windows.sh verified the signature itself before it
# swapped the file in.
set -euo pipefail
ENTRY=com/sun/jna/win32-x86-64/jnidispatch.dll
ORIG=""
trap '[ -z "$ORIG" ] || rm -f "$ORIG"' EXIT

die() { echo "REFUSING: $*" >&2; exit 1; }

# The one jna-<version>.jar in DIR (jna-platform is not it): the jar the app's
# classpath loads com.sun.jna.Native from. Two would leave that to chance.
jna_jar() {
  local jars=() j
  for j in "$1"/jna-[0-9]*.jar; do [ -f "$j" ] && jars+=("$j"); done
  [ "${#jars[@]}" = 1 ] || die "expected exactly one jna-<version>.jar in $1, found ${#jars[@]}"
  echo "${jars[0]}"
}

# le FILE OFFSET COUNT: the little-endian unsigned integer stored there; 0 past the end.
le() { { od -An -tu1 -j "$2" -N "$3" "$1" 2>/dev/null || true; } | awk '{for (i = NF; i >= 1; i--) v = v * 256 + $i} END {print v + 0}'; }

# same_native ORIG GOT JARNAME: prints "signed" or "unsigned" when GOT is ORIG
# apart from a signature, refuses otherwise.
same_native() {
  local orig=$1 got=$2 jar=$3 n size pe ck sd off len cert
  n=$(stat -c %s "$orig"); size=$(stat -c %s "$got")
  pe=$(le "$orig" 60 4)
  [ "$(od -An -tx1 -j "$pe" -N 6 "$orig" | tr -d ' \n')" = 504500006486 ] && [ "$(le "$orig" $((pe + 24)) 2)" = 523 ] \
    || die "$jar's $ENTRY is not an x86-64 PE32+ file"
  ck=$((pe + 88)); sd=$((pe + 168))   # OptionalHeader.CheckSum; DataDirectory[4], the certificate table
  [ "$(le "$orig" "$sd" 8)" = 0 ] || die "$jar's $ENTRY is signed already: this check would have to cut that table first"
  off=$(le "$got" "$sd" 4); len=$(le "$got" $((sd + 4)) 4)
  if [ "$off" = 0 ] && [ "$len" = 0 ]; then
    cmp -s "$orig" "$got" || die "$got is not $jar's win32-x86-64 native (another JNA build or architecture)"
    echo unsigned; return
  fi
  [ "$off" = $(( (n + 7) / 8 * 8 )) ] && [ $((off + len)) = "$size" ] \
    || die "$got: its certificate table is not exactly what follows $jar's native"
  cert=$(le "$got" "$off" 4)
  [ $((len - cert)) -ge 0 ] && [ $((len - cert)) -lt 8 ] && [ "$(le "$got" $((off + 4)) 4)" = $((2 * 65536 + 512)) ] \
    || die "$got: data directory 4 points at something that is not a WIN_CERTIFICATE"
  cmp -s -n "$ck" "$orig" "$got" \
    && cmp -s -i $((ck + 4)) -n $((sd - ck - 4)) "$orig" "$got" \
    && cmp -s -i $((sd + 8)) -n $((n - sd - 8)) "$orig" "$got" \
    || die "$got is not $jar's win32-x86-64 native (another JNA build or architecture, or changed after signing)"
  [ "$off" = "$n" ] || [ -z "$(od -An -tu1 -j "$n" -N $((off - n)) "$got" | tr -d ' 0\n')" ] \
    || die "$got: the padding before its certificate table is not zeros"
  echo signed
}

# check_cfg CFG: the launcher passes the three jna options and no other (the
# JVM keeps the LAST of two -D, so a second jna.nounpack=false would win).
check_cfg() {
  local want have
  [ -f "$1" ] || die "no launcher config at $1"
  want=$'-Djna.boot.library.path=$APPDIR\n-Djna.nosys=true\n-Djna.nounpack=true'
  have=$(tr -d '\r' < "$1" | grep -oE -- '-Djna\.[^[:space:]]*' | LC_ALL=C sort || true)
  [ "$have" = "$want" ] || die "$1 must start JNA with exactly jna.boot.library.path=\$APPDIR, jna.nounpack=true and jna.nosys=true; it has: [$(echo $have)]"
}

stage() {
  local dir=$1 jar
  rm -f "$dir/jnidispatch.dll"
  jar=$(jna_jar "$dir")
  unzip -p "$jar" "$ENTRY" > "$dir/jnidispatch.dll" 2>/dev/null && [ -s "$dir/jnidispatch.dll" ] || {
    rm -f "$dir/jnidispatch.dll"; die "$(basename "$jar") has no $ENTRY"; }
  echo "  jnidispatch.dll staged from $(basename "$jar") ($(stat -c %s "$dir/jnidispatch.dll") bytes)"
}

check() {
  local dir=$1 cfg=$2 jar kind
  jar=$(jna_jar "$dir")
  [ -f "$dir/jnidispatch.dll" ] || die "no jnidispatch.dll in $dir: JNA would load no native there, and the lock check would read unknown"
  ORIG=$(mktemp)
  unzip -p "$jar" "$ENTRY" > "$ORIG" 2>/dev/null && [ -s "$ORIG" ] || die "$(basename "$jar") has no $ENTRY"
  kind=$(same_native "$ORIG" "$dir/jnidispatch.dll" "$(basename "$jar")")
  if [ "$kind" = unsigned ] && [ "${HUGINN_SIGN_REQUIRED:-0}" = 1 ]; then
    die "$dir/jnidispatch.dll is unsigned and HUGINN_SIGN_REQUIRED=1"
  fi
  [ -z "$cfg" ] || check_cfg "$cfg"
  echo "  jnidispatch.dll: $(basename "$jar")'s own win32-x86-64 native, $kind${cfg:+; $(basename "$cfg") loads it and nothing else}"
}

case "${1:-}" in
  stage|check) [ -n "${2:-}" ] || { echo "usage: jna-windows.sh stage|check <dir> [<launcher.cfg>]" >&2; exit 2; }
               [ -d "$2" ] || die "no directory $2" ;;
  *) echo "usage: jna-windows.sh stage|check <dir> [<launcher.cfg>]" >&2; exit 2 ;;
esac
if [ "$1" = stage ]; then stage "$2"; else check "$2" "${3:-}"; fi
