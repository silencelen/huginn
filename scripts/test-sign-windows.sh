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
#   [1/6] nothing configured: UNSIGNED, or REFUSING when HUGINN_SIGN_REQUIRED=1;
#   [2/6] a signer signs: it gets --name and --url, then every file after --,
#         and each file comes back with exactly one timestamped signature;
#   [3/6] anything else a signer leaves behind is refused: a failed exit, a
#         file left unsigned, no timestamp, two signatures, a signature or a
#         timestamp from a root signer-root.crt does not hold;
#   [4/6] a signer that is there but cannot be used is refused, and the key
#         files beside it are never used instead;
#   [5/6] with no signer, the key files still sign;
#   [6/6] hostile: a file changed or swapped after signing, a certificate
#         that was not valid when it signed or is not for code, a timestamp
#         not from a timestamp server: refused; a signer folder in any broken
#         state: refused before anything runs; no certificate subject printed;
#         odd names and descriptions reach the signer one argument each.
# Everything is local: four throwaway roots, and an RFC 3161 server on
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
import http.server, os, re, subprocess, sys, tempfile
here = sys.argv[1]
def ok(*cmd):
    return subprocess.run(list(cmd), cwd=here, capture_output=True).returncode == 0
def der(tag, body):  # one DER element
    n = len(body)
    w = (n.bit_length() + 7) // 8
    return bytes([tag]) + (bytes([n]) if n < 128 else bytes([0x80 | w]) + n.to_bytes(w, 'big')) + body
class H(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        with tempfile.TemporaryDirectory(dir=here) as d:
            q, r = os.path.join(d, 'q.tsq'), os.path.join(d, 'r.tsr')
            with open(q, 'wb') as f:
                f.write(body)
            done = subprocess.run(['openssl', 'ts', '-reply', '-config', os.path.join(here, 'pki.cnf'),
                                   '-queryfile', q, '-out', r], cwd=here, capture_output=True).returncode == 0
            # /resign/NAME, for [6/6]: the same timestamp, signed again by NAME.crt, whatever it is for.
            m = re.fullmatch(r'/resign/([a-z]+)', self.path)
            if done and m:
                t, i, s = (os.path.join(d, n) for n in ('t.der', 'i.der', 's.der'))
                done = ok('openssl', 'ts', '-reply', '-config', 'pki.cnf', '-in', r, '-token_out', '-out', t) \
                    and ok('openssl', 'cms', '-verify', '-noverify', '-binary', '-inform', 'DER', '-in', t, '-out', i) \
                    and ok('openssl', 'cms', '-sign', '-binary', '-nodetach', '-nosmimecap', '-cades', '-md', 'sha256',
                           '-econtent_type', 'id-smime-ct-TSTInfo', '-signer', m[1] + '.crt', '-inkey', m[1] + '.key',
                           '-in', i, '-outform', 'DER', '-out', s)
                if done:
                    with open(r, 'wb') as f:  # TimeStampResp: status granted, then the token
                        f.write(der(0x30, der(0x30, bytes([2, 1, 0])) + open(s, 'rb').read()))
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
[ -z "${FAKE_ARGV:-}" ] || printf '%s\0' "$@" > "$FAKE_ARGV"
while [ $# -gt 0 ] && [ "$1" != -- ]; do shift; done
[ $# -gt 0 ] && shift
# For [6/6]: FAKE_CERT, the leaf in FAKE_PKI that signs (code); FAKE_TSA_CERT, a
# certificate there that osslsigncode's built-in TSA signs each timestamp with,
# FAKE_TSA_SHIFT seconds from now, instead of the local server; FAKE_CHATTY=1,
# print the leaf's subject first.
mode=${FAKE_MODE:-good}; n=0; c="$FAKE_PKI/${FAKE_CERT:-code}"; first=""
ts=(-ts "$FAKE_TSA"); [ "$mode" = nots ] && ts=()
[ -z "${FAKE_TSA_CERT:-}" ] || ts=(-TSA-certs "$FAKE_PKI/$FAKE_TSA_CERT.crt" -TSA-key "$FAKE_PKI/$FAKE_TSA_CERT.key" -TSA-time "$(($(date +%s) + ${FAKE_TSA_SHIFT:-0}))")
[ -z "${FAKE_CHATTY:-}" ] || { openssl x509 -noout -subject -in "$c.crt"; openssl x509 -noout -subject -in "$c.crt" >&2; }
for f in "$@"; do
  n=$((n + 1))
  case "$mode" in
    fail) exit 3 ;;
    nosign) continue ;;
    firstonly) [ "$n" = 1 ] || continue ;;
  esac
  osslsigncode sign -h sha256 -certs "$c.crt" -key "$c.key" "${ts[@]}" -in "$f" -out "$f.fake" >/dev/null 2>&1 || exit 9
  mv -f -- "$f.fake" "$f"
  if [ "$mode" = twice ]; then
    osslsigncode sign -nest -h sha256 -certs "$c.crt" -key "$c.key" "${ts[@]}" -in "$f" -out "$f.fake" >/dev/null 2>&1 || exit 9
    mv -f -- "$f.fake" "$f"
  fi
  # After signing: change a byte, add bytes after or inside the certificate
  # table, swap the file for a link to its signed copy elsewhere, or for the
  # first file's signed copy.
  case "$mode" in
    body|append|pad) python3 -I "$FAKE_TAMPER" "$mode" "$f" || exit 8 ;;
    link) d=$(mktemp -d "$FAKE_PKI/elsewhere.XXXXXX") && mv -f -- "$f" "$d/signed" && ln -s "$d/signed" "$f" || exit 8 ;;
    crossed) if [ -z "$first" ]; then first=$f; else cp -f -- "$first" "$f" || exit 8; fi ;;
  esac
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

echo "[1/6] nothing configured: UNSIGNED, or REFUSING when signing is required"
W=$(work none a.exe)
run env HUGINN_SIGN_DIR="$T/empty" bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && grep -q '^UNSIGNED' <<<"$OUT" && untouched "$W/a.exe" && ok "no signer and no key: UNSIGNED, the file left alone" \
  || bad "an unconfigured local build did not pass through UNSIGNED (exit $RC): $OUT"
run env HUGINN_SIGN_DIR="$T/empty" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/a.exe"
refused 'HUGINN_SIGN_REQUIRED=1' && untouched "$W/a.exe" && ok "the same with HUGINN_SIGN_REQUIRED=1: refused" \
  || bad "an unsigned artifact passed with HUGINN_SIGN_REQUIRED=1 (exit $RC): $OUT"
run bash "$S"
[ "$RC" = 2 ] && ok "no file: usage, exit 2" || bad "no file was not a usage error (exit $RC): $OUT"

echo "[2/6] a signer signs: --name, --url, then every file after --"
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

echo "[3/6] anything else a signer leaves behind is refused"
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

echo "[4/6] a signer that cannot be used is refused, never passed over for the key files"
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

echo "[5/6] with no signer, the key files still sign"
D="$T/dir-keys"; mkdir -p "$D"; cp "$P/key.key" "$D/signing.key"; cp "$P/key.crt" "$D/signing.crt"; cp "$P/rootC.crt" "$D/ca.crt"
W=$(work keys a.exe)
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 HUGINN_SIGN_TSA="$TSA_URL" bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && timestamped "$T/roots-BC.pem" "$W/a.exe" && never_named && ok "signing.key, signing.crt and ca.crt: signed and timestamped" \
  || bad "the key files did not sign (exit $RC): $OUT"

echo "[6/6] hostile: what else a signer, or the folder it lives in, can leave behind"
# Every HUGINN_SIGN_DIR below is one of this run's folders (an empty value
# would mean the real one), and anything that fell back to the key files
# would timestamp locally too.
export HUGINN_SIGN_TSA="$TSA_URL" FAKE_TAMPER="$T/pe-tamper.py"
cat > "$FAKE_TAMPER" <<'EOF'
import struct, sys
mode, path = sys.argv[1], sys.argv[2]
b = bytearray(open(path, 'rb').read())
pe = struct.unpack_from('<I', b, 0x3C)[0]
wide = struct.unpack_from('<H', b, pe + 24)[0] == 0x20B
dd = pe + 24 + (112 if wide else 96) + 4 * 8  # the certificate table's directory entry
pos, size = struct.unpack_from('<II', b, dd)
extra = b'SMUGGLED' * 2
if mode in ('body', 'variant'):  # one byte in the middle of the program
    b[(pos or len(b)) // 2] ^= 1
elif mode == 'append':  # bytes after the certificate table, which is left as it was
    b += extra
elif mode == 'pad':  # bytes inside the certificate table: it and its entry grown to hold them
    if not pos or pos + size != len(b):
        sys.exit('no certificate table at the end of ' + path)
    struct.pack_into('<I', b, dd + 4, size + len(extra))
    struct.pack_into('<I', b, pos, size + len(extra))
    b += extra
else:
    sys.exit('unknown mode ' + mode)
open(path, 'wb').write(b)
EOF
# More certificates: one for servers (not code) under root A; two code-signing
# ones under root A, expired in 2020 and valid only from tomorrow; and a root D
# valid since 2020, with a timestamp server and a code-signing leaf valid from
# half an hour ago, so a timestamp can name a time before that leaf began.
printf '%s\n' '[ v3_server ]' 'basicConstraints = critical, CA:false' 'keyUsage = critical, digitalSignature' \
  'extendedKeyUsage = serverAuth' 'subjectKeyIdentifier = hash' 'authorityKeyIdentifier = keyid' >> "$T/pki.cnf"
mkdir -p "$P/ca"; : > "$P/ca/index.txt"; echo 1000 > "$P/ca/serial"
printf '%s\n' '[ ca ]' 'default_ca = dated' '[ dated ]' "database = $P/ca/index.txt" "new_certs_dir = $P/ca" "serial = $P/ca/serial" \
  'default_md = sha256' 'policy = any' 'unique_subject = no' 'email_in_dn = no' '[ any ]' 'commonName = supplied' > "$T/ca.cnf"
dated() {  # dated NAME ISSUER EXTENSIONS NOT_BEFORE NOT_AFTER: like leaf, but valid only in between; ISSUER self: self-signed
  local by=(-cert "$P/root$2.crt" -keyfile "$P/root$2.key")
  [ "$2" = self ] && by=(-selfsign -keyfile "$P/$1.key")
  openssl req -newkey rsa:2048 -nodes -keyout "$P/$1.key" -out "$P/$1.csr" -subj "/CN=a $1 subject never printed" -config "$T/pki.cnf" >/dev/null 2>&1 \
    && openssl ca -batch -notext -config "$T/ca.cnf" "${by[@]}" -in "$P/$1.csr" -out "$P/$1.crt" -startdate "$4" -enddate "$5" \
         -extfile "$T/pki.cnf" -extensions "$3" >/dev/null 2>&1
}
utc() { date -u -d "$1" +%y%m%d%H%M%SZ; }
pki_ok=1
leaf server A v3_server "a server subject never printed" || pki_ok=0
dated expired A v3_code 200101000000Z 200102000000Z || pki_ok=0
dated early A v3_code "$(utc '+1 day')" "$(utc '+1 day 1 hour')" || pki_ok=0
dated rootD self v3_root 200101000000Z 300101000000Z || pki_ok=0
dated late D v3_code "$(utc '-30 minutes')" "$(utc '+1 day')" || pki_ok=0
dated tsaD D v3_tsa 200101000000Z 300101000000Z || pki_ok=0
[ "$pki_ok" = 1 ] || bad "openssl could not make the [6/6] certificates"

H=0
# hostile LABEL ROOTS ERE [VAR=VALUE...]: the stand-in signer, set as the VARs
# say, signs copies a.exe and b.dll; refused for the reason ERE names, and no
# certificate subject printed. ROOTS empty: roots A and B.
hostile() {
  local label=$1 roots=$2 ere=$3 d w; shift 3
  H=$((H + 1)); d=$(sdir "h$H" "$roots"); w=$(work "h$H" a.exe b.dll); : > "$FAKE_LOG"
  run env HUGINN_SIGN_DIR="$d" HUGINN_SIGN_REQUIRED=1 "$@" bash "$S" "$w/a.exe" "$w/b.dll"
  refused "$ere" && never_named && ok "$label: refused" || bad "$label was not refused (exit $RC): $OUT"
}
# signs LABEL ROOTS [VAR=VALUE...]: the same with a.exe alone, which must come
# back signed, verified against ROOTS, with no certificate subject printed.
signs() {
  local label=$1 roots=${2:-$T/roots-AB.pem} d w; shift 2
  H=$((H + 1)); d=$(sdir "h$H" "$roots"); w=$(work "h$H" a.exe); : > "$FAKE_LOG"
  run env HUGINN_SIGN_DIR="$d" HUGINN_SIGN_REQUIRED=1 "$@" bash "$S" "$w/a.exe"
  [ "$RC" = 0 ] && timestamped "$roots" "$w/a.exe" && never_named && ok "$label: signed, nothing named" \
    || bad "$label: not signed, or a subject printed (exit $RC): $OUT"
}
# 1. a file that passes is the file handed over, signed in place, by a
# code-signing certificate valid when its timestamp says, timestamped by a
# timestamp server.
hostile "1. one byte of the program changed after signing" "" 'a\.exe does not carry' FAKE_MODE=body
hostile "1. bytes added after the certificate table" "" 'a\.exe does not carry' FAKE_MODE=append
hostile "1. bytes hidden inside the certificate table, its sizes grown to hold them" "" 'a\.exe does not carry' FAKE_MODE=pad
hostile "1. a code-signing certificate that expired in 2020" "" 'a\.exe does not carry' FAKE_CERT=expired
hostile "1. a code-signing certificate valid only from tomorrow" "" 'a\.exe does not carry' FAKE_CERT=early
signs "1. (control) root D's leaf, timestamped now by root D's timestamp server" "$P/rootD.crt" FAKE_CERT=late FAKE_TSA_CERT=tsaD
hostile "1. the same, timestamped an hour ago, before the leaf was valid" "$P/rootD.crt" 'a\.exe does not carry' \
  FAKE_CERT=late FAKE_TSA_CERT=tsaD FAKE_TSA_SHIFT=-3600
hostile "1. a certificate of the right root for servers, not for code" "" 'a\.exe does not carry' FAKE_CERT=server
signs "1. (control) a timestamp signed again by the timestamp server itself" "" FAKE_TSA="$TSA_URL/resign/tsa"
hostile "1. the same timestamp signed again by the code-signing certificate, not a timestamp server's" "" 'a\.exe does not carry' \
  FAKE_TSA="$TSA_URL/resign/code"
hostile "1. the file swapped for a link to a signed copy elsewhere" "" '' FAKE_MODE=link
H=$((H + 1)); D=$(sdir "h$H"); W=$(work "h$H" a.exe b.dll); python3 -I "$FAKE_TAMPER" variant "$W/b.dll"
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 FAKE_MODE=crossed bash "$S" "$W/a.exe" "$W/b.dll"
refused && never_named && ok "1. b.dll swapped for a.exe's signed copy: refused" \
  || bad "1. b.dll swapped for a.exe's signed copy was not refused (exit $RC): $OUT"
# 2. a signer folder in any broken state is refused before anything runs; a
# working signer behind two links is used.
unusable "2. a signer of mode 000" 'rm "$D/signer"; cp "$T/fake-signer" "$D/signer"; chmod 000 "$D/signer"' 'not a program'
unusable "2. a signer that is a FIFO" 'rm "$D/signer"; mkfifo "$D/signer"' 'not a program'
unusable "2. a signer link to a link to nothing" 'rm "$D/signer"; ln -s "$T/no-such-signer" "$D/hop"; ln -s "$D/hop" "$D/signer"' 'not a program'
unusable "2. a signer-root.crt that is a folder" 'rm "$D/signer-root.crt"; mkdir "$D/signer-root.crt"' 'signer-root\.crt'
unusable "2. a signer-root.crt link to nothing" 'rm "$D/signer-root.crt"; ln -s "$T/no-such-roots" "$D/signer-root.crt"' 'signer-root\.crt'
unusable "2. an empty signer-root.crt" ': > "$D/signer-root.crt"' 'signer-root\.crt'
unusable "2. a signer-root.crt of garbage" 'echo garbage > "$D/signer-root.crt"' 'signer-root\.crt'
H=$((H + 1)); D=$(sdir "h$H" "" keys); W=$(work "h$H" a.exe); rm "$D/signer"; ln -s "$T/fake-signer" "$D/hop"; ln -s "$D/hop" "$D/signer"
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && timestamped "$T/roots-AB.pem" "$W/a.exe" && ok "2. a signer link to a link: the signer signs, not the key files" \
  || bad "2. a signer link to a link was not used (exit $RC): $OUT"
# 3. no path prints the certificate's subject, the signer's own words included.
signs "3. a signer that names its certificate on stdout and stderr" "" FAKE_CHATTY=1
hostile "3. a signer that names its certificate, then fails" "" 'exit 3' FAKE_CHATTY=1 FAKE_MODE=fail
# 4. a description, URL or file name reaches the signer as one argument each
# (recorded NUL-separated), or is refused before the signer runs.
reaches() {  # reaches LABEL DESC URL FILE: FILE, a name relative to its folder, signed with that description and URL
  local label=$1 desc=$2 url=$3 f=$4 d w
  H=$((H + 1)); d=$(sdir "h$H"); w=$(work "h$H" "$f"); : > "$FAKE_LOG"; : > "$T/argv"
  run bash -c 'cd "$1" && HUGINN_SIGN_DIR="$2" HUGINN_SIGN_DESC="$3" HUGINN_SIGN_URL="$4" FAKE_ARGV="$5" bash "$6" "$7"' \
    _ "$w" "$d" "$desc" "$url" "$T/argv" "$S" "$f"
  if [ ! -s "$FAKE_LOG" ]; then
    refused && untouched "$w/$f" && ok "$label: refused before the signer ran" || bad "$label: the signer never ran, and no refusal (exit $RC): $OUT"
  elif cmp -s "$T/argv" <(printf '%s\0' --name "$desc" --url "$url" -- "$f") && never_named \
       && { { [ "$RC" = 0 ] && timestamped "$T/roots-AB.pem" "$w/$f"; } || refused; }; then
    ok "$label: one argument each, then $([ "$RC" = 0 ] && echo signed || echo "refused: ${OUT##*REFUSING: }")"
  else bad "$label: the signer got [$(tr '\0' '|' < "$T/argv")] (exit $RC): $OUT"; fi
}
reaches "4. a description and URL with leading dashes, spaces and a newline" $'-n --url\nx' $'--name https://example.com/a b' a.exe
reaches "4. a description that is a lone --" -- https://example.com/huginn a.exe
reaches "4. a file name with a leading dash and a newline" huginn https://example.com/huginn $'-x\n--url y.exe'

[ "$FAIL" = 0 ] && echo "test-sign-windows: all checks passed" || echo "test-sign-windows: FAILED" >&2
exit "$FAIL"
