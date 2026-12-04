#!/usr/bin/env bash
# test-jna-windows.sh — the Windows desktop ships JNA's native library beside
# the jars, signed, and its launcher never lets JNA unpack one into %TEMP%.
#
# WHY THIS EXISTS: the lock check (share/WindowsLock.kt) reaches Wtsapi32
# through JNA, and JNA's default on Windows is to unpack an UNSIGNED
# jnidispatch.dll into %TEMP% at first use. WDAC, Smart App Control or an ASR
# rule may block an unsigned DLL loaded from %TEMP%; the lock check then reads
# "unknown" for the rest of the run, and locking the PC no longer ends a screen
# share. release-desktop.sh now takes the DLL out of the very jna jar the app
# runs, signs it next to the launcher, and starts the launcher with
# jna.boot.library.path=$APPDIR, jna.nounpack=true and jna.nosys=true.
# mobile/scripts/jna-windows.sh holds the two pieces this checks:
#   [1/4] stage: exactly one jna jar, its win32-x86-64 entry and nothing else;
#   [2/4] check: the DLL is that entry byte for byte, apart from what an
#         Authenticode signature adds, and is signed when signing is required;
#   [3/4] check: the launcher sets JNA's three options and no other jna option;
#   [4/4] the release script runs both, and the Linux side is unchanged.
# Stand-in PE files are built here, so the run needs no Gradle cache; when the
# real jna jar and osslsigncode are on the host, [2/4] also signs the real DLL.
#
# Usage: scripts/test-jna-windows.sh [tree]
set -uo pipefail
TREE="$(cd "${1:-$(dirname "${BASH_SOURCE[0]}")/..}" && pwd)" || exit 1
H="$TREE/mobile/scripts/jna-windows.sh"
REL="$TREE/mobile/scripts/release-desktop.sh"
GRADLE_KTS="$TREE/mobile/app-desktop/build.gradle.kts"

FAIL=0
ok()   { echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }

T="$(mktemp -d)"
trap 'rm -rf "$T"' EXIT
command -v zip >/dev/null || { echo "test-jna-windows: zip is not installed" >&2; exit 1; }
# A release exports it; each case below says whether signing is required.
unset HUGINN_SIGN_REQUIRED

# put FILE OFFSET HEXBYTE... : overwrite bytes in place.
put() { local f=$1 o=$2; shift 2; printf "$(printf '\\x%s' "$@")" | dd of="$f" bs=1 seek="$o" conv=notrunc status=none; }
le4() { printf '%02x %02x %02x %02x' $(($1 & 255)) $(($1 >> 8 & 255)) $(($1 >> 16 & 255)) $(($1 >> 24 & 255)); }
# mkpe OUT SIZE "MACHINE BYTES" SEED: a PE32+ shaped file (DOS header, PE
# signature at 0x80, optional header at 152, so CheckSum at 216 and data
# directory 4, the certificate table, at 296) whose body is SEED.
mkpe() {
  head -c "$2" /dev/zero > "$1"
  put "$1" 0 4d 5a; put "$1" 60 80 00 00 00
  put "$1" 128 50 45 00 00; put "$1" 132 $3; put "$1" 148 f0 00; put "$1" 152 0b 02
  printf '%s' "$4" | dd of="$1" bs=1 seek=1024 conv=notrunc status=none
}
# fake_sign IN OUT: what an Authenticode signer does to a PE (PE/COFF spec,
# "Attribute Certificate Table"): pad the file to 8 bytes, append a
# WIN_CERTIFICATE (dwLength, revision 0x0200, type 2 = PKCS#7), point data
# directory 4 at it, rewrite CheckSum. The payload is not a real signature.
fake_sign() {
  cp "$1" "$2"
  local n pad
  n=$(stat -c %s "$2"); pad=$(( (8 - n % 8) % 8 ))
  [ "$pad" -gt 0 ] && head -c "$pad" /dev/zero >> "$2"
  { printf '\x18\x00\x00\x00\x00\x02\x02\x00'; printf 'NOT-A-REAL-SIGN!'; } >> "$2"
  put "$2" 296 $(le4 $((n + pad))) $(le4 24)
  put "$2" 216 12 34 56 78
}
# mkjar DIR NAME [x64-dll] [x86-dll]: a jna jar with the given natives at JNA's paths.
mkjar() {
  local src="$T/jarsrc.$RANDOM"
  mkdir -p "$src/com/sun/jna/win32-x86-64" "$src/com/sun/jna/win32-x86"
  echo 'package marker' > "$src/com/sun/jna/Version.class"
  [ -n "${3:-}" ] && cp "$3" "$src/com/sun/jna/win32-x86-64/jnidispatch.dll"
  [ -n "${4:-}" ] && cp "$4" "$src/com/sun/jna/win32-x86/jnidispatch.dll"
  mkdir -p "$1"
  (cd "$src" && zip -q -r "$1/$2" com)
}
# run CMD...: OUT and RC of a helper call, never fatal here.
run() { OUT=$("$@" 2>&1); RC=$?; }
# refused [ERE]: the call failed with a REFUSING line, for the reason ERE names.
refused() { [ "$RC" != 0 ] && grep -qE "REFUSING${1:+.*$1}" <<<"$OUT"; }

X64="$T/x64.dll"; mkpe "$X64" 4096 "64 86" "jnidispatch 7.0.0 x86-64 build"
X86="$T/x86.dll"; mkpe "$X86" 4096 "4c 01" "jnidispatch 7.0.0 x86 build"
OLD="$T/old.dll"; mkpe "$OLD" 4096 "64 86" "jnidispatch 6.1.0 x86-64 build"
ODD="$T/odd.dll"; mkpe "$ODD" 4100 "64 86" "jnidispatch 7.0.0, a size that is not 8-aligned"
[ -f "$H" ] || bad "mobile/scripts/jna-windows.sh does not exist"

echo "[1/4] stage: exactly one jna jar, its win32-x86-64 native and nothing else"
L="$T/lib-good"; mkjar "$L" jna-5.14.0.jar "$X64" "$X86"; mkjar "$L" jna-platform-5.14.0.jar
run bash "$H" stage "$L"
if [ "$RC" = 0 ] && cmp -s "$X64" "$L/jnidispatch.dll"; then ok "stage puts the jar's win32-x86-64 native beside the jars"
else bad "stage did not extract the x86-64 native (exit $RC): $OUT"; fi
L="$T/lib-none"; mkjar "$L" jna-platform-5.14.0.jar
run bash "$H" stage "$L"
refused 'exactly one jna' && [ ! -e "$L/jnidispatch.dll" ] && ok "no jna jar (jna-platform alone is not one): refused" \
  || bad "stage with no jna jar was not refused (exit $RC): $OUT"
L="$T/lib-two"; mkjar "$L" jna-5.14.0.jar "$X64"; mkjar "$L" jna-5.6.0.jar "$OLD"
run bash "$H" stage "$L"
refused 'exactly one jna' && [ ! -e "$L/jnidispatch.dll" ] && ok "two jna jars, so no telling which one the app loads: refused" \
  || bad "stage with two jna jars was not refused (exit $RC): $OUT"
L="$T/lib-noentry"; mkjar "$L" jna-5.14.0.jar "" "$X86"
run bash "$H" stage "$L"
refused 'has no com/sun/jna/win32-x86-64' && [ ! -e "$L/jnidispatch.dll" ] && ok "a jar with no win32-x86-64 native: refused, nothing staged" \
  || bad "stage of a jar without the x86-64 native was not refused (exit $RC): $OUT"
L="$T/lib-stale"; mkjar "$L" jna-5.14.0.jar "$X64"; cp "$OLD" "$L/jnidispatch.dll"
run bash "$H" stage "$L"
[ "$RC" = 0 ] && cmp -s "$X64" "$L/jnidispatch.dll" && ok "a stale DLL left in the folder is replaced by the jar's" \
  || bad "stage left a stale DLL in place (exit $RC): $OUT"

echo "[2/4] check: the jar's own native, a signature allowed, signed when required"
NOT_NATIVE="jna-5\.14\.0\.jar's win32-x86-64 native"
# img NAME DLL: an app dir holding the good jar and DLL as its jnidispatch.dll.
img() { local d="$T/img-$1"; mkjar "$d" jna-5.14.0.jar "$X64" "$X86"; mkjar "$d" jna-platform-5.14.0.jar
        [ -n "$2" ] && cp "$2" "$d/jnidispatch.dll"; echo "$d"; }
D=$(img same "$X64"); run bash "$H" check "$D"
[ "$RC" = 0 ] && ok "the jar's own native, unsigned, signing not required: passes" || bad "the right DLL was refused (exit $RC): $OUT"
D=$(img missing ""); run bash "$H" check "$D"
refused 'no jnidispatch\.dll in' && ok "no DLL in the image: refused" || bad "a missing DLL was not refused (exit $RC): $OUT"
D=$(img twojars "$X64"); mkjar "$D" jna-5.6.0.jar "$OLD"; run bash "$H" check "$D"
refused 'exactly one jna' && ok "two jna jars in the image: refused" || bad "an image with two jna jars passed (exit $RC): $OUT"
D=$(img old "$OLD"); run bash "$H" check "$D"
refused "is not $NOT_NATIVE" && ok "a native of another JNA build: refused" || bad "another build's DLL was not refused (exit $RC): $OUT"
D=$(img x86 "$X86"); run bash "$H" check "$D"
refused "is not $NOT_NATIVE" && ok "the jar's 32-bit native: refused" || bad "the x86 DLL was not refused (exit $RC): $OUT"
fake_sign "$X64" "$T/x64.signed"
D=$(img signed "$T/x64.signed"); run env HUGINN_SIGN_REQUIRED=1 bash "$H" check "$D"
[ "$RC" = 0 ] && ok "the jar's native plus a certificate table: passes, also when signing is required" \
  || bad "a signed copy of the right DLL was refused (exit $RC): $OUT"
D=$(img unsigned-required "$X64"); run env HUGINN_SIGN_REQUIRED=1 bash "$H" check "$D"
refused 'unsigned and HUGINN_SIGN_REQUIRED=1' && ok "unsigned while HUGINN_SIGN_REQUIRED=1: refused" || bad "an unsigned DLL passed a required-signing check (exit $RC): $OUT"
cp "$T/x64.signed" "$T/x64.tampered"; put "$T/x64.tampered" 1030 41
D=$(img tampered "$T/x64.tampered"); run bash "$H" check "$D"
refused 'changed after signing' && ok "signed, one byte of the body changed: refused" || bad "a tampered signed DLL was not refused (exit $RC): $OUT"
cp "$X64" "$T/x64.junk"; printf 'appended, no certificate entry' >> "$T/x64.junk"
D=$(img junk "$T/x64.junk"); run bash "$H" check "$D"
refused "is not $NOT_NATIVE" && ok "bytes appended without a certificate entry: refused" || bad "an appended tail passed (exit $RC): $OUT"
cp "$T/x64.signed" "$T/x64.notcert"; put "$T/x64.notcert" 4100 00 01
D=$(img notcert "$T/x64.notcert"); run bash "$H" check "$D"
refused 'not a WIN_CERTIFICATE' && ok "the table entry points at something that is not a WIN_CERTIFICATE: refused" \
  || bad "a non-certificate tail passed (exit $RC): $OUT"
fake_sign "$ODD" "$T/odd.signed"; D="$T/img-odd"; mkjar "$D" jna-5.14.0.jar "$ODD"; cp "$T/odd.signed" "$D/jnidispatch.dll"
run bash "$H" check "$D"
[ "$RC" = 0 ] && ok "a size that needed padding before the table: passes" || bad "the padded signed DLL was refused (exit $RC): $OUT"
D="$T/img-oddpad"; mkjar "$D" jna-5.14.0.jar "$ODD"; cp "$T/odd.signed" "$D/jnidispatch.dll"; put "$D/jnidispatch.dll" 4101 41
run bash "$H" check "$D"
refused 'padding before its certificate table' && ok "non-zero bytes in that padding: refused" || bad "padding that is not zeros passed (exit $RC): $OUT"
# The real thing, when this host has it: the jar the catalog names, signed by
# osslsigncode with a throwaway key (no timestamp server, so no network).
V=$(sed -n 's/^jna = "\(.*\)"$/\1/p' "$TREE/mobile/gradle/libs.versions.toml")
REALJAR=$(ls -1 "$HOME"/.gradle/caches/modules-2/files-2.1/net.java.dev.jna/jna/"$V"/*/"jna-$V.jar" 2>/dev/null | head -1)
if [ -z "$REALJAR" ] || ! command -v osslsigncode >/dev/null || ! command -v openssl >/dev/null; then
  skip "the real jna-$V.jar signed by osslsigncode (needs the jar in the Gradle cache, osslsigncode and openssl)"
else
  D="$T/img-real"; mkdir -p "$D"; cp "$REALJAR" "$D/"
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$T/k.pem" -out "$T/c.pem" -days 2 -subj "/CN=jna test" >/dev/null 2>&1
  run bash "$H" stage "$D"
  if [ "$RC" = 0 ] && osslsigncode sign -h sha256 -certs "$T/c.pem" -key "$T/k.pem" -in "$D/jnidispatch.dll" -out "$T/real.signed" >/dev/null 2>&1; then
    cp "$T/real.signed" "$D/jnidispatch.dll"
    run env HUGINN_SIGN_REQUIRED=1 bash "$H" check "$D"
    [ "$RC" = 0 ] && ok "jna-$V.jar's real native, signed by osslsigncode: passes" || bad "the real signed DLL was refused (exit $RC): $OUT"
    B=$(od -An -tu1 -j 70000 -N1 "$D/jnidispatch.dll" | tr -d ' ')
    put "$D/jnidispatch.dll" 70000 "$(printf '%02x' $((255 - B)))"
    run bash "$H" check "$D"
    refused 'changed after signing' && ok "that signed DLL with one byte of its code changed: refused" || bad "the real tampered DLL was not refused (exit $RC): $OUT"
  else
    bad "could not stage and sign the real jna-$V.jar native (exit $RC): $OUT"
  fi
fi

echo "[3/4] check: the launcher sets JNA's three options, and no other jna option"
D=$(img cfg "$X64")
GOOD_CFG='[JavaOptions]
java-options=-Dskiko.library.path=$APPDIR
java-options=-Djna.boot.library.path=$APPDIR
java-options=-Djna.nounpack=true
java-options=-Djna.nosys=true'
printf '%s\n' "$GOOD_CFG" | sed 's/$/\r/' > "$T/good.cfg"
run bash "$H" check "$D" "$T/good.cfg"
[ "$RC" = 0 ] && ok "all three, CRLF line ends: passes" || bad "a good launcher cfg was refused (exit $RC): $OUT"
for drop in 'jna.boot.library.path' 'jna.nounpack' 'jna.nosys'; do
  grep -v "$drop" "$T/good.cfg" > "$T/drop.cfg"
  run bash "$H" check "$D" "$T/drop.cfg"
  refused 'must start JNA with exactly' && ok "launcher without $drop: refused" || bad "a cfg missing $drop passed (exit $RC): $OUT"
done
{ cat "$T/good.cfg"; printf 'java-options=-Djna.nounpack=false\r\n'; } > "$T/flip.cfg"
run bash "$H" check "$D" "$T/flip.cfg"
refused 'must start JNA with exactly' && ok "a later -Djna.nounpack=false (the JVM keeps the last one): refused" || bad "an overriding jna option passed (exit $RC): $OUT"
sed 's/jna.boot.library.path=\$APPDIR/jna.boot.library.path=C:\\Windows\\Temp/' "$T/good.cfg" > "$T/path.cfg"
run bash "$H" check "$D" "$T/path.cfg"
refused 'must start JNA with exactly' && ok "jna.boot.library.path somewhere other than \$APPDIR: refused" || bad "a boot path outside the app passed (exit $RC): $OUT"
run bash "$H" check "$D" "$T/no-such.cfg"
refused 'no launcher config' && ok "a launcher cfg that does not exist: refused" || bad "a missing cfg passed (exit $RC): $OUT"

echo "[4/4] the release runs both pieces, and the Linux side is unchanged"
# line N of the first code line (not a comment) matching ERE in the release script, or 0.
at() { grep -nE "$1" "$REL" | grep -vE '^[0-9]+:[[:space:]]*#' | head -1 | cut -d: -f1 | grep . || echo 0; }
STAGE=$(at 'jna-windows\.sh stage "\$WIN/lib"'); JPKG=$(at 'wine "\$WIN_JDK/bin/jpackage\.exe"'); WINSTEP=$(at '\[3/7\]')
SIGN=$(at 'sign-windows\.sh" .*"\$APP_IMAGE/app/jnidispatch\.dll"'); NSIS=$(at '"\$MAKENSIS" -V4')
CHECK=$(grep -nE 'jna-windows\.sh check "\$APP_IMAGE/app"' "$REL" | grep -vE '^[0-9]+:[[:space:]]*#' | cut -d: -f1 | awk -v s="$SIGN" '$1 > s' | head -1)
[ "$STAGE" -gt "$WINSTEP" ] && [ "$STAGE" -lt "$JPKG" ] && ok "the Windows step stages the native before jpackage (line $STAGE)" \
  || bad "release-desktop.sh does not stage jnidispatch.dll into \$WIN/lib before jpackage.exe"
JOPTS=$(sed -n "${JPKG},/>> \"\$LOG\"/p" "$REL" | grep -oE "java-options '-Djna\.[^']*'" | LC_ALL=C sort | tr '\n' ' ')
[ "$JOPTS" = "java-options '-Djna.boot.library.path=\$APPDIR' java-options '-Djna.nosys=true' java-options '-Djna.nounpack=true' " ] \
  && ok "jpackage.exe gets the three jna options" || bad "jpackage.exe's jna options are [$JOPTS]"
[ "$SIGN" -gt 0 ] && [ "$SIGN" -lt "$NSIS" ] && ok "the native is signed where the launcher is, before makensis (line $SIGN)" \
  || bad "release-desktop.sh does not sign \$APP_IMAGE/app/jnidispatch.dll before makensis"
[ -n "$CHECK" ] && [ "$CHECK" -lt "$NSIS" ] && ok "the gate runs on the signed image before makensis packs it (line $CHECK)" \
  || bad "release-desktop.sh does not run 'jna-windows.sh check \"\$APP_IMAGE/app\"' between signing and makensis"
LINUX_JNA=$( { sed -n "1,$((WINSTEP - 1))p" "$REL"; cat "$TREE/mobile/scripts/package-linux.sh" "$GRADLE_KTS"; } | grep -vE '^[[:space:]]*(#|//)' | grep -E 'jna\.(nounpack|nosys|boot\.library)' )
[ -z "$LINUX_JNA" ] && ok "no jna option on the Linux side (the Linux packages keep JNA's own native path)" \
  || bad "a jna option reached the Linux side: $(head -1 <<<"$LINUX_JNA")"

[ "$FAIL" = 0 ] && echo "test-jna-windows: all checks passed" || echo "test-jna-windows: FAILED" >&2
exit "$FAIL"
