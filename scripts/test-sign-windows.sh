#!/usr/bin/env bash
# test-sign-windows.sh — every Windows artifact of a release leaves
# scripts/sign-windows.sh with one timestamped signature, or the release stops.
#
# WHY THIS EXISTS: the signature on the core, the desktop launcher, JNA's DLL
# and the installer is what keeps Defender from removing them. A publicly
# trusted certificate can be valid for only a few days, so a signature without
# a timestamp stops being valid with it, and osslsigncode exits 0 and says
# Succeeded when a timestamp's chain FAILED: its exit status proves nothing
# about the timestamp. This holds the script to:
#   [1/5] nothing configured: UNSIGNED, or REFUSING when HUGINN_SIGN_REQUIRED=1;
#   [2/5] a signer signs: it gets --name and --url, then every file after --,
#         and each file comes back with exactly one timestamped signature;
#   [3/5] anything else a signer leaves behind is refused: a failed exit, a
#         file left unsigned, no timestamp, two signatures, a signature or a
#         timestamp from a root signer-root.crt does not hold;
#   [4/5] a signer that is there but cannot be used is refused, and the key
#         files beside it are never used instead;
#   [5/5] with no signer, the key files still sign.
# Everything is local: three throwaway roots, and an RFC 3161 server on
# 127.0.0.1 (openssl ts) for the timestamps. Needs osslsigncode, openssl,
# python3 and a real PE file to sign (JNA's DLL from the Gradle cache, or a
# tiny Windows program built with go); it skips loudly without them.
#
# Usage: scripts/test-sign-windows.sh [tree]
#   tree defaults to this checkout. Point it at an export of an older commit
#   (git archive <rev> scripts mobile/gradle | tar -x -C DIR) to see it fail there.
set -uo pipefail
TREE="$(cd "${1:-$(dirname "${BASH_SOURCE[0]}")/..}" && pwd)" || exit 1
S="$TREE/scripts/sign-windows.sh"

FAIL=0
ok()   { echo "  ok    $*"; }
bad()  { echo "  FAIL  $*" >&2; FAIL=1; }
skip() { echo "  SKIP  $*  <-- not a pass" >&2; }

for c in osslsigncode openssl python3; do
  command -v "$c" >/dev/null || { skip "every check ($c is not installed)"; exit 0; }
done
[ -f "$S" ] || { bad "scripts/sign-windows.sh does not exist"; exit 1; }

T="$(mktemp -d)"
TSA_PID=""
trap '[ -n "$TSA_PID" ] && kill "$TSA_PID" 2>/dev/null; rm -rf "$T"' EXIT
# Nothing here may reach a real signing setup, and a failed check is not
# worth ten seconds of waiting for a revocation list.
export HUGINN_SIGN_DIR="$T/none" HUGINN_SIGN_RECHECK_SECONDS=0
unset HUGINN_SIGN_REQUIRED HUGINN_SIGN_DESC HUGINN_SIGN_URL HUGINN_SIGN_TSA

# run CMD...: OUT and RC of a call, never fatal here.
run() { OUT=$("$@" 2>&1); RC=$?; }
# refused [ERE]: the call failed with a REFUSING line, for the reason ERE names.
refused() { [ "$RC" != 0 ] && grep -qE "REFUSING${1:+.*$1}" <<<"$OUT"; }
# timestamped ROOTS FILE: one signature on FILE, verified against ROOTS, with a
# timestamp verified against ROOTS too (the lines sign-windows.sh reads).
timestamped() {
  local log
  log=$(osslsigncode verify -CAfile "$1" -TSA-CAfile "$1" -in "$2" 2>&1) || return 1
  grep -qx 'Signature verification: ok' <<<"$log" && grep -qx 'Timestamp Server Signature verification: ok' <<<"$log" \
    && grep -qx 'Number of verified signatures: 1' <<<"$log" && grep -qx 'Succeeded' <<<"$log"
}

# ---- a real PE to sign ----
PE="$T/pe.dll"
V=$(sed -n 's/^jna = "\(.*\)"$/\1/p' "$TREE/mobile/gradle/libs.versions.toml" 2>/dev/null)
JAR=""
[ -n "${HOME:-}" ] && [ -n "$V" ] && JAR=$(ls -1 "$HOME"/.gradle/caches/modules-2/files-2.1/net.java.dev.jna/jna/"$V"/*/"jna-$V.jar" 2>/dev/null | head -1)
if [ -n "$JAR" ] && command -v unzip >/dev/null && unzip -p "$JAR" com/sun/jna/win32-x86-64/jnidispatch.dll > "$PE" 2>/dev/null && [ -s "$PE" ]; then
  echo "signing copies of jna-$V.jar's win32-x86-64 native"
elif command -v go >/dev/null; then
  mkdir -p "$T/gope"; printf 'package main\n\nfunc main() {}\n' > "$T/gope/main.go"; printf 'module pe\n\ngo 1.21\n' > "$T/gope/go.mod"
  (cd "$T/gope" && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 GOTOOLCHAIN=local GOCACHE="$T/gocache" go build -o "$PE" .) >/dev/null 2>&1
  [ -s "$PE" ] && echo "signing copies of a tiny Windows program built with go"
fi
[ -s "$PE" ] || { skip "every check (no PE file to sign: no jna jar in the Gradle cache, and no go)"; exit 0; }

# ---- three throwaway roots: A issues the signer's certificate, B the timestamp
# server's, C the key files' ----
cat > "$T/pki.cnf" <<'EOF'
[ req ]
distinguished_name = dn
[ dn ]
[ v3_root ]
basicConstraints = critical, CA:true
keyUsage = critical, keyCertSign, cRLSign
subjectKeyIdentifier = hash
[ v3_code ]
basicConstraints = critical, CA:false
keyUsage = critical, digitalSignature
extendedKeyUsage = codeSigning
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid
[ v3_tsa ]
basicConstraints = critical, CA:false
keyUsage = critical, digitalSignature
extendedKeyUsage = critical, timeStamping
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid
[ tsa ]
default_tsa = tsa1
[ tsa1 ]
serial = ./tsaserial
crypto_device = builtin
signer_cert = ./tsa.crt
signer_key = ./tsa.key
signer_digest = sha256
default_policy = 1.2.3.4.1
digests = sha256, sha384, sha512
accuracy = secs:1
ordering = yes
tsa_name = no
ess_cert_id_chain = no
ess_cert_id_alg = sha256
EOF
P="$T/pki"; mkdir -p "$P"; echo 01 > "$P/tsaserial"; cp "$T/pki.cnf" "$P/"
pki_ok=1
for r in A B C; do
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$P/root$r.key" -out "$P/root$r.crt" -days 2 \
    -subj "/CN=sign-windows test root $r" -config "$T/pki.cnf" -extensions v3_root >/dev/null 2>&1 || pki_ok=0
done
leaf() {  # leaf NAME ROOT EXTENSIONS SUBJECT
  openssl req -newkey rsa:2048 -nodes -keyout "$P/$1.key" -out "$P/$1.csr" -subj "/CN=$4" -config "$T/pki.cnf" >/dev/null 2>&1 \
    && openssl x509 -req -in "$P/$1.csr" -CA "$P/root$2.crt" -CAkey "$P/root$2.key" -CAcreateserial -days 2 \
         -out "$P/$1.crt" -extfile "$T/pki.cnf" -extensions "$3" >/dev/null 2>&1
}
leaf code A v3_code "a signer subject never printed" || pki_ok=0
leaf tsa B v3_tsa "sign-windows test timestamps" || pki_ok=0
leaf key C v3_code "a key-file subject never printed" || pki_ok=0
cat "$P/rootA.crt" "$P/rootB.crt" > "$T/roots-AB.pem"
cat "$P/rootB.crt" "$P/rootC.crt" > "$T/roots-BC.pem"
[ "$pki_ok" = 1 ] || { bad "openssl could not make the throwaway roots and certificates"; exit 1; }

# ---- the timestamp server ----
cat > "$T/tsa.py" <<'EOF'
import http.server, os, subprocess, sys, tempfile
here = sys.argv[1]
class H(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        with tempfile.TemporaryDirectory(dir=here) as d:
            q, r = os.path.join(d, 'q.tsq'), os.path.join(d, 'r.tsr')
            with open(q, 'wb') as f:
                f.write(body)
            done = subprocess.run(['openssl', 'ts', '-reply', '-config', os.path.join(here, 'pki.cnf'),
                                   '-queryfile', q, '-out', r], cwd=here, capture_output=True).returncode == 0
            data = open(r, 'rb').read() if done and os.path.exists(r) else b''
        self.send_response(200 if data else 500)
        self.send_header('Content-Type', 'application/timestamp-reply')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def log_message(self, *a):
        pass
s = http.server.HTTPServer(('127.0.0.1', 0), H)
with open(os.path.join(here, 'port.tmp'), 'w') as f:
    f.write(str(s.server_address[1]))
os.rename(os.path.join(here, 'port.tmp'), os.path.join(here, 'port'))
s.serve_forever()
EOF
python3 -I "$T/tsa.py" "$P" & TSA_PID=$!
for _ in $(seq 100); do [ -s "$P/port" ] && break; sleep 0.1; done
[ -s "$P/port" ] || { bad "the local timestamp server did not start"; exit 1; }
TSA_URL="http://127.0.0.1:$(cat "$P/port")"

# ---- a stand-in signer: records how it was called, then does to every file
# after -- what FAKE_MODE says ----
cat > "$T/fake-signer" <<'EOF'
#!/usr/bin/env bash
set -u
{ printf '%s\n' "$@"; echo '--end--'; } >> "$FAKE_LOG"
while [ $# -gt 0 ] && [ "$1" != -- ]; do shift; done
[ $# -gt 0 ] && shift
mode=${FAKE_MODE:-good}; n=0
ts=(-ts "$FAKE_TSA"); [ "$mode" = nots ] && ts=()
for f in "$@"; do
  n=$((n + 1))
  case "$mode" in
    fail) exit 3 ;;
    nosign) continue ;;
    firstonly) [ "$n" = 1 ] || continue ;;
  esac
  osslsigncode sign -h sha256 -certs "$FAKE_PKI/code.crt" -key "$FAKE_PKI/code.key" "${ts[@]}" -in "$f" -out "$f.fake" >/dev/null 2>&1 || exit 9
  mv -f -- "$f.fake" "$f"
  if [ "$mode" = twice ]; then
    osslsigncode sign -nest -h sha256 -certs "$FAKE_PKI/code.crt" -key "$FAKE_PKI/code.key" "${ts[@]}" -in "$f" -out "$f.fake" >/dev/null 2>&1 || exit 9
    mv -f -- "$f.fake" "$f"
  fi
done
EOF
chmod 755 "$T/fake-signer"
export FAKE_PKI="$P" FAKE_TSA="$TSA_URL" FAKE_LOG="$T/signer.log"

# sdir NAME [ROOTS] [keys]: a HUGINN_SIGN_DIR with the stand-in signer and
# ROOTS (default roots-AB) as signer-root.crt, and the key files too if asked.
sdir() {
  local d="$T/dir-$1"
  mkdir -p "$d"
  ln -s "$T/fake-signer" "$d/signer"
  cp "${2:-$T/roots-AB.pem}" "$d/signer-root.crt"
  [ "${3:-}" = keys ] && { cp "$P/key.key" "$d/signing.key"; cp "$P/key.crt" "$d/signing.crt"; cp "$P/rootC.crt" "$d/ca.crt"; }
  echo "$d"
}
# copies NAME FILE...: fresh unsigned copies of the PE in a work folder.
work() { local w="$T/work-$1"; mkdir -p "$w"; shift; for f in "$@"; do cp "$PE" "$w/$f"; done; echo "$w"; }
untouched() { cmp -s "$PE" "$1"; }
never_named() { ! grep -q 'subject never printed' <<<"$OUT"; }

echo "[1/5] nothing configured: UNSIGNED, or REFUSING when signing is required"
W=$(work none a.exe)
run env HUGINN_SIGN_DIR="$T/empty" bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && grep -q '^UNSIGNED' <<<"$OUT" && untouched "$W/a.exe" && ok "no signer and no key: UNSIGNED, the file left alone" \
  || bad "an unconfigured local build did not pass through UNSIGNED (exit $RC): $OUT"
run env HUGINN_SIGN_DIR="$T/empty" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/a.exe"
refused 'HUGINN_SIGN_REQUIRED=1' && untouched "$W/a.exe" && ok "the same with HUGINN_SIGN_REQUIRED=1: refused" \
  || bad "an unsigned artifact passed with HUGINN_SIGN_REQUIRED=1 (exit $RC): $OUT"
run bash "$S"
[ "$RC" = 2 ] && ok "no file: usage, exit 2" || bad "no file was not a usage error (exit $RC): $OUT"

echo "[2/5] a signer signs: --name, --url, then every file after --"
D=$(sdir good); W=$(work good core.exe jnidispatch.dll); : > "$FAKE_LOG"
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/core.exe" "$W/jnidispatch.dll"
want=$(printf '%s\n' --name huginn --url https://github.com/silencelen/huginn -- "$W/core.exe" "$W/jnidispatch.dll" --end--)
if [ "$RC" = 0 ] && timestamped "$T/roots-AB.pem" "$W/core.exe" && timestamped "$T/roots-AB.pem" "$W/jnidispatch.dll"; then
  ok "two files: each comes back with one timestamped signature"
else bad "a good signer's files did not come back signed (exit $RC): $OUT"; fi
[ "$(cat "$FAKE_LOG")" = "$want" ] && ok "the signer was called once, as signer --name huginn --url <repo> -- <files>" \
  || bad "the signer was called as: $(tr '\n' ' ' < "$FAKE_LOG")"
[ "$(grep -c '^signed: ' <<<"$OUT")" = 2 ] && never_named && ok "one 'signed:' line per file, and no certificate subject printed" \
  || bad "the output is not one signed: line per file without the subject: $OUT"
W=$(work desc a.exe); : > "$FAKE_LOG"
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_DESC="Huginn Desktop" HUGINN_SIGN_URL=https://example.com/huginn bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && [ "$(sed -n '2p;4p' "$FAKE_LOG" | tr '\n' '|')" = "Huginn Desktop|https://example.com/huginn|" ] \
  && ok "HUGINN_SIGN_DESC and HUGINN_SIGN_URL reach the signer" || bad "the description and URL did not reach the signer (exit $RC): $(tr '\n' ' ' < "$FAKE_LOG")"
W=$(work odd "-odd name.exe"); : > "$FAKE_LOG"
run bash -c 'cd "$1" && HUGINN_SIGN_DIR="$2" bash "$3" "-odd name.exe"' _ "$W" "$D" "$S"
[ "$RC" = 0 ] && timestamped "$T/roots-AB.pem" "$W/-odd name.exe" && [ "$(sed -n '6p' "$FAKE_LOG")" = "-odd name.exe" ] \
  && ok "a relative file name with a space and a leading dash reaches the signer intact" || bad "an odd file name broke (exit $RC): $OUT"
D=$(sdir both "" keys); W=$(work both a.exe)
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && timestamped "$T/roots-AB.pem" "$W/a.exe" && ok "a signer and key files: the signer signs, the key files are not used" \
  || bad "with a signer and key files, the file is not the signer's (exit $RC): $OUT"

echo "[3/5] anything else a signer leaves behind is refused"
check_refused() {  # check_refused LABEL MODE ROOTS ERE
  local d w
  d=$(sdir "$2-$RANDOM" "$3"); w=$(work "$2-$RANDOM" a.exe b.dll)
  run env HUGINN_SIGN_DIR="$d" HUGINN_SIGN_REQUIRED=1 FAKE_MODE="$2" bash "$S" "$w/a.exe" "$w/b.dll"
  refused "$4" && never_named && ok "$1: refused" || bad "$1 was not refused (exit $RC): $OUT"
}
check_refused "the signer fails (exit 3)" fail "$T/roots-AB.pem" 'did not sign every file \(exit 3\)'
check_refused "the signer exits 0 and signs nothing" nosign "$T/roots-AB.pem" 'a\.exe does not carry'
check_refused "the signer exits 0 and signs only the first file" firstonly "$T/roots-AB.pem" 'b\.dll does not carry'
check_refused "a signature with no timestamp" nots "$T/roots-AB.pem" 'a\.exe does not carry'
check_refused "two signatures on one file" twice "$T/roots-AB.pem" 'a\.exe does not carry'
check_refused "a signature from a root signer-root.crt does not hold" good "$T/roots-BC.pem" 'a\.exe does not carry'
# The one osslsigncode calls Succeeded, exit 0: the signature verifies, the
# timestamp's chain does not.
check_refused "a timestamp from a root signer-root.crt does not hold" good "$P/rootA.crt" 'a\.exe does not carry'

echo "[4/5] a signer that cannot be used is refused, never passed over for the key files"
unusable() {  # unusable LABEL SETUP ERE: SETUP breaks the signer folder D, which also holds key files
  local w
  D=$(sdir "u$RANDOM" "" keys); w=$(work "u$RANDOM" a.exe); : > "$FAKE_LOG"
  eval "$2"
  run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 bash "$S" "$w/a.exe"
  refused "$3" && untouched "$w/a.exe" && [ ! -s "$FAKE_LOG" ] && ok "$1: refused, nothing signed" \
    || bad "$1 was not refused before anything ran (exit $RC): $OUT"
}
unusable "a signer that is not executable" 'rm "$D/signer"; cp "$T/fake-signer" "$D/signer"; chmod 644 "$D/signer"' 'not a program'
unusable "a signer link to nothing" 'rm "$D/signer"; ln -s "$T/no-such-signer" "$D/signer"' 'not a program'
unusable "a signer that is a folder" 'rm "$D/signer"; mkdir "$D/signer"' 'not a program'
unusable "a signer with no signer-root.crt" 'rm "$D/signer-root.crt"' 'nothing to check its signatures against'
D=$(sdir missing); W=$(work missing a.exe); : > "$FAKE_LOG"
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/a.exe" "$W/no-such.exe"
refused 'no-such\.exe does not exist' && untouched "$W/a.exe" && [ ! -s "$FAKE_LOG" ] \
  && ok "a file that is not there: refused before the signer runs" || bad "a missing file was not refused first (exit $RC): $OUT"

echo "[5/5] with no signer, the key files still sign"
D="$T/dir-keys"; mkdir -p "$D"; cp "$P/key.key" "$D/signing.key"; cp "$P/key.crt" "$D/signing.crt"; cp "$P/rootC.crt" "$D/ca.crt"
W=$(work keys a.exe)
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 HUGINN_SIGN_TSA="$TSA_URL" bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && timestamped "$T/roots-BC.pem" "$W/a.exe" && never_named && ok "signing.key, signing.crt and ca.crt: signed and timestamped" \
  || bad "the key files did not sign (exit $RC): $OUT"

[ "$FAIL" = 0 ] && echo "test-sign-windows: all checks passed" || echo "test-sign-windows: FAILED" >&2
exit "$FAIL"
