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
#   [1/7] nothing configured: UNSIGNED, or REFUSING when HUGINN_SIGN_REQUIRED=1;
#   [2/7] a signer signs: it gets --name and --url, then every file after --,
#         and each file comes back with exactly one timestamped signature;
#   [3/7] anything else a signer leaves behind is refused: a failed exit, a
#         file left unsigned, no timestamp, two signatures, a signature or a
#         timestamp from a root signer-root.crt does not hold;
#   [4/7] a signer that is there but cannot be used is refused, and the key
#         files beside it are never used instead;
#   [5/7] with no signer, the key files still sign;
#   [6/7] hostile: a file changed or swapped after signing, a certificate
#         that was not valid when it signed or is not for code, a timestamp
#         not from a timestamp server: refused; a signer folder in any broken
#         state: refused before anything runs; no certificate subject printed;
#         odd names and descriptions reach the signer one argument each;
#   [7/7] structure: what comes back is the file handed over plus one
#         signature, or it is refused (a second entry, DER lengths that lie,
#         a changed header or padding, bytes inside the signature, a second
#         link to the file); an original that is not PE, or whose table is not
#         its end, never reaches the signer; a correct signature (jsign's or
#         osslsigncode's, PE32 or PE32+, signed before or not, any size) is
#         never refused by the structure check; no certificate name printed;
#   [8/8] hostile: the attribute, link and output rules: nothing outside what
#         the signature covers (beside the timestamp, in its token, past what
#         asn1parse's reader sees, a second signer, certificate or CRL); no
#         file its signer can still change once passed; no certificate name
#         on a line the signer prefixes; an odd signer name keeps its lines.
# Everything is local: four throwaway roots, and an RFC 3161 server on
# 127.0.0.1 (openssl ts) for the timestamps. Needs osslsigncode, openssl,
# python3 and a real PE file to sign (JNA's DLL from the Gradle cache, or a
# tiny Windows program built with go); it skips loudly without them. [7/7]'s
# jsign cases need java and a jsign jar (JSIGN_JAR), and sign with a
# throwaway key and no timestamp server.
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
            # /resign/NAME, for [6/7]: the same timestamp, signed again by NAME.crt, whatever it is for.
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
# For [6/7]: FAKE_CERT, the leaf in FAKE_PKI that signs (code); FAKE_TSA_CERT, a
# certificate there that osslsigncode's built-in TSA signs each timestamp with,
# FAKE_TSA_SHIFT seconds from now, instead of the local server; FAKE_CHATTY=1,
# print the leaf's subject first.
mode=${FAKE_MODE:-good}; n=0; c="$FAKE_PKI/${FAKE_CERT:-code}"; first=""
ts=(-ts "$FAKE_TSA"); [ "$mode" = nots ] && ts=()
[ -z "${FAKE_TSA_CERT:-}" ] || ts=(-TSA-certs "$FAKE_PKI/$FAKE_TSA_CERT.crt" -TSA-key "$FAKE_PKI/$FAKE_TSA_CERT.key" -TSA-time "$(($(date +%s) + ${FAKE_TSA_SHIFT:-0}))")
[ -z "${FAKE_CHATTY:-}" ] || { openssl x509 -noout -subject -in "$c.crt"; openssl x509 -noout -subject -in "$c.crt" >&2; }
# For [7/7]: FAKE_MODE=names prints a certificate's names the ways signing tools
# print them; blob signs with an unauthenticated blob inside the signature;
# jsign signs with jsign (FAKE_JSIGN) and a throwaway key, with no timestamp.
[ "$mode" != names ] || { echo 'The following certificate was selected:'; echo '    Issued to: Example Publisher 1'
  echo '    organizationName          = Example Publisher 2'; printf 'CN\t= Example Publisher 3\n'; echo 'common_name: Example Publisher 4'
  echo 'O=Example Publisher 5, L=Example City, C=US' >&2; echo 'Signing certificate:'; echo '    Example Publisher 6'; }
# For [8/8]: pnames prints the same names on lines that start with its own name;
# FAKE_SAY, one line of its own and one not.
me="$(basename -- "$(readlink -f -- "$0")"): "
[ "$mode" != pnames ] || { printf '%s\n' "${me}The following certificate was selected:" "${me}    Issued to: Example Publisher 1" \
    "${me}    organizationName          = Example Publisher 2" "${me}common_name: Example Publisher 4" "${me}Signing certificate:" \
    "${me}    Example Publisher 6"; printf '%sCN\t= Example Publisher 3\n' "$me"; echo "${me}O=Example Publisher 5, L=Example City, C=US" >&2; }
[ -z "${FAKE_SAY:-}" ] || { echo "${me}$FAKE_SAY"; echo "not its own: $FAKE_SAY"; }
blob=();[ "$mode" != blob ] || blob=(-addUnauthenticatedBlob)
for f in "$@"; do
  n=$((n + 1))
  case "$mode" in
    fail) exit 3 ;;
    nosign) continue ;;
    firstonly) [ "$n" = 1 ] || continue ;;
    jsign) java -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -jar "$FAKE_JSIGN" \
             --storetype PKCS12 --keystore "$FAKE_PKI/code.p12" --storepass throwaway --alias throwaway --replace "$f" >/dev/null 2>&1 || exit 9
           continue ;;
  esac
  osslsigncode sign -h sha256 -certs "$c.crt" -key "$c.key" "${ts[@]}" "${blob[@]}" -in "$f" -out "$f.fake" >/dev/null 2>&1 || exit 9
  mv -f -- "$f.fake" "$f"
  if [ "$mode" = twice ]; then
    osslsigncode sign -nest -h sha256 -certs "$c.crt" -key "$c.key" "${ts[@]}" -in "$f" -out "$f.fake" >/dev/null 2>&1 || exit 9
    mv -f -- "$f.fake" "$f"
  fi
  # After signing: change a byte, add bytes after or inside the certificate
  # table (t-*: rebuild it, or change the header), swap the file for a link to
  # its signed copy elsewhere, or for the first file's signed copy, or leave a
  # second link to it elsewhere.
  case "$mode" in
    body|append|pad|t-*) python3 -I "$FAKE_TAMPER" "$mode" "$f" || exit 8 ;;
    hardlink) d=$(mktemp -d "$FAKE_PKI/elsewhere.XXXXXX") && ln -- "$f" "$d/also" || exit 8 ;;
    link) d=$(mktemp -d "$FAKE_PKI/elsewhere.XXXXXX") && mv -f -- "$f" "$d/signed" && ln -s "$d/signed" "$f" || exit 8 ;;
    crossed) if [ -z "$first" ]; then first=$f; else cp -f -- "$first" "$f" || exit 8; fi ;;
    # [8/8]: rebuild the one signature with something more that it does not cover; or leave a
    # process behind that, once sign-windows.sh has exited, links the file elsewhere or writes
    # a byte into it through the descriptor it kept.
    p7-*) python3 -I "$FAKE_P7" "$mode" "$f" || exit 8 ;;
    linger-link) d=$(mktemp -d "$FAKE_PKI/elsewhere.XXXXXX") || exit 8
      ( while kill -0 "$PPID" 2>/dev/null; do sleep 0.2; done; ln -- "$f" "$d/also" ) </dev/null >/dev/null 2>&1 & ;;
    linger-fd) ( exec 3<>"$f"; while kill -0 "$PPID" 2>/dev/null; do sleep 0.2; done
      printf X | dd of=/dev/fd/3 bs=1 seek=4096 conv=notrunc status=none ) </dev/null >/dev/null 2>&1 & ;;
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

echo "[1/7] nothing configured: UNSIGNED, or REFUSING when signing is required"
W=$(work none a.exe)
run env HUGINN_SIGN_DIR="$T/empty" bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && grep -q '^UNSIGNED' <<<"$OUT" && untouched "$W/a.exe" && ok "no signer and no key: UNSIGNED, the file left alone" \
  || bad "an unconfigured local build did not pass through UNSIGNED (exit $RC): $OUT"
run env HUGINN_SIGN_DIR="$T/empty" HUGINN_SIGN_REQUIRED=1 bash "$S" "$W/a.exe"
refused 'HUGINN_SIGN_REQUIRED=1' && untouched "$W/a.exe" && ok "the same with HUGINN_SIGN_REQUIRED=1: refused" \
  || bad "an unsigned artifact passed with HUGINN_SIGN_REQUIRED=1 (exit $RC): $OUT"
run bash "$S"
[ "$RC" = 2 ] && ok "no file: usage, exit 2" || bad "no file was not a usage error (exit $RC): $OUT"

echo "[2/7] a signer signs: --name, --url, then every file after --"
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

echo "[3/7] anything else a signer leaves behind is refused"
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

echo "[4/7] a signer that cannot be used is refused, never passed over for the key files"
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

echo "[5/7] with no signer, the key files still sign"
D="$T/dir-keys"; mkdir -p "$D"; cp "$P/key.key" "$D/signing.key"; cp "$P/key.crt" "$D/signing.crt"; cp "$P/rootC.crt" "$D/ca.crt"
W=$(work keys a.exe)
run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 HUGINN_SIGN_TSA="$TSA_URL" bash "$S" "$W/a.exe"
[ "$RC" = 0 ] && timestamped "$T/roots-BC.pem" "$W/a.exe" && never_named && ok "signing.key, signing.crt and ca.crt: signed and timestamped" \
  || bad "the key files did not sign (exit $RC): $OUT"

echo "[6/7] hostile: what else a signer, or the folder it lives in, can leave behind"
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
elif mode == 't-rva4':  # [7/7]: NumberOfRvaAndSizes 4, so no certificate directory
    struct.pack_into('<I', b, pe + 24 + (108 if wide else 92), 4)
elif mode == 't-lfanew-past':  # e_lfanew past the end of the file
    struct.pack_into('<I', b, 0x3C, len(b) + 64)
elif mode == 't-header':  # a header byte signing never writes (the COFF TimeDateStamp)
    b[pe + 8] ^= 1
elif mode.startswith('t-'):  # the certificate table's one entry, rebuilt around its DER signature
    if not pos or pos + size != len(b):
        sys.exit('no certificate table at the end of ' + path)
    e = bytes(b[pos:pos + size])
    w = e[9] - 0x80 if e[9] > 0x80 else 0  # the DER length: short, or 0x80 + w bytes
    n = int.from_bytes(e[10:10 + w], 'big') if w else e[9]
    der, inner = e[8:10 + w + n], e[10 + w:10 + w + n]

    def length(k, w=0):  # a DER length; w > 0: the long form in w bytes
        w = w or (0 if k < 128 else (k.bit_length() + 7) // 8)
        return bytes([0x80 | w]) + k.to_bytes(w, 'big') if w else bytes([k])

    def table(sig, grow=0, after=b'', pad=True):  # ONE entry holding sig, then after
        sig += b'\0' * (-len(sig) % 8 if pad else 0)
        t = struct.pack('<IHH', 8 + len(sig) + grow, 0x200, 2) + sig + after
        del b[pos:]
        b.extend(t)
        struct.pack_into('<II', b, dd, pos, len(t))

    m = mode[2:]
    if m == 'second':  # a second entry after the first, the table grown to hold it
        table(der, after=e)
    elif m == 'secondin':  # the same inside the first entry, its dwLength grown over it
        table(der, grow=len(e), after=e)
    elif m == 'derlong':  # the DER length 8 more than the entry holds
        table(b'\x30' + length(n + 8, w) + inner)
    elif m == 'derpast':  # the DER length reaching far past the end of the file
        table(b'\x30' + length(0xFFFFFF, 3) + inner)
    elif m == 'dershort':  # the DER length 3 short: the signature's last 3 bytes after it
        table(b'\x30' + length(n - 3, w) + inner)
    elif m == 'der84':  # the long form with four length bytes
        table(b'\x30' + length(n, 4) + inner)
    elif m == 'der80':  # the indefinite form, closed by end-of-contents
        table(b'\x30\x80' + inner + b'\0\0')
    elif m == 'derjunk':  # bytes inside the SEQUENCE after the PKCS#7 content, every length grown
        table(b'\x30' + length(n + len(extra)) + inner + extra)
    elif m == 'dwraw':  # dwLength without the entry's padding, the table still padded to 8
        table(der, grow=-(-len(der) % 8))
    elif m == 'short':  # a DER signature in the short length form (no real one is this small)
        table(b'\x30\x03\x02\x01\x00')
    elif m == 'long81':  # one in the 0x81 form
        table(b'\x30\x81\x81\x04\x7f' + b'A' * 127)
    elif m == 'lfanew':  # e_lfanew pointed into the certificate table
        struct.pack_into('<I', b, 0x3C, pos + 8)
    elif m == 'padbyte':  # a non-zero byte in the zero padding before the table
        b[pos - 1] = 1
    elif m == 'unpad':  # the entry and the table only as long as the signature: not padded to 8
        table(der, pad=False)
    else:
        sys.exit('unknown mode ' + mode)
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
[ "$pki_ok" = 1 ] || bad "openssl could not make the [6/7] certificates"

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

echo "[7/7] structure: a signer hands back the file it was given plus one signature, or it is refused"
# Each case is one run on a copy, and what counts is where it ends:
#   struct   refused by the structure check (not the file handed over plus one signature);
#   verdict  past the structure check, refused by osslsigncode's verdict. jsign signs here with
#            no timestamp (nothing leaves this host), so a correct jsign signature ends here;
#   before   refused before the signer ran, the file as it was;
#   signed   signed, one timestamped signature;   refused: any refusal at all.
STRUCT='does not carry exactly what signing adds'; VERDICT='does not carry exactly one timestamped'
k=0; MS=0
outcome() {  # outcome WANT LABEL MODE FILE...: copies of FILE..., signed in FAKE_MODE=MODE
  local want=$1 label=$2 mode=$3 d w f got t0 files=(); shift 3
  k=$((k + 1)); d=$(sdir "s$k"); w="$T/work-s$k"; mkdir -p "$w"
  for f in "$@"; do cp -- "$f" "$w/"; files+=("$w/${f##*/}"); done
  : > "$FAKE_LOG"; t0=$(date +%s%N)
  run env HUGINN_SIGN_DIR="$d" HUGINN_SIGN_REQUIRED=1 FAKE_MODE="$mode" bash "$S" "${files[@]}"
  MS=$((($(date +%s%N) - t0) / 1000000))
  if [ "$RC" = 0 ]; then timestamped "$T/roots-AB.pem" "${files[0]}" && got=signed || got="exit 0, unverified"
  elif refused "$STRUCT"; then got=struct
  elif refused "$VERDICT"; then got=verdict
  elif refused 'is not a PE image' && [ ! -s "$FAKE_LOG" ] && cmp -s -- "$1" "${files[0]}"; then got=before
  elif refused; then got="refused: ${OUT##*REFUSING: }"
  else got="other: $(tr '\n' ' ' <<<"$OUT")"; fi
  if { [ "$got" = "$want" ] || { [ "$want" = refused ] && [[ $got =~ ^(struct|verdict|before|refused:) ]]; }; } && never_named; then
    ok "$label: $got"
  else bad "$label: wanted $want, got $got"; fi
}
O="$T/originals"; mkdir -p "$O"; F="$O/plus.dll"; cp "$PE" "$F"
{ cat "$PE"; printf '\1\2\3'; } > "$O/odd.exe"
x86="$O/x86.dll"
{ [ -n "$JAR" ] && unzip -p "$JAR" com/sun/jna/win32-x86/jnidispatch.dll > "$x86" 2>/dev/null && [ -s "$x86" ]; } || x86=""
ossl() { osslsigncode sign -h sha256 -certs "$P/code.crt" -key "$P/code.key" "${@:3}" -in "$1" -out "$2" >/dev/null 2>&1; }
ossl "$F" "$O/signed-plus.dll" && ossl "$O/odd.exe" "$O/signed-odd.exe" && ossl "$O/signed-plus.dll" "$O/dual.dll" -nest \
  && { [ -z "$x86" ] || ossl "$x86" "$O/signed-x86.dll"; } || bad "[7/7] osslsigncode could not sign the originals"
for x in "t-unpad signed-plus.dll unpadded.dll" "t-rva4 plus.dll rva4.dll" "t-lfanew-past plus.dll lfanew-past.dll" \
         "append signed-plus.dll notlast.dll"; do
  read -r m src dst <<<"$x"; cp "$O/$src" "$O/$dst"; python3 -I "$FAKE_TAMPER" "$m" "$O/$dst" || bad "[7/7] pe-tamper.py $m failed"
done
printf 'not a program\r\n' > "$O/notes.txt"
{ printf '\320\317\021\340\241\261\032\341'; head -c 4088 /dev/zero; } > "$O/setup.msi"  # how an .msi (OLE) starts
JSIGN=${JSIGN_JAR:-$(ls -1 /usr/local/lib/*/jsign-*.jar /usr/share/java/jsign*.jar 2>/dev/null | head -1)}
export FAKE_JSIGN="$JSIGN"; jsign_ok=""
command -v java >/dev/null && [ -f "$JSIGN" ] && openssl pkcs12 -export -in "$P/code.crt" -inkey "$P/code.key" -certfile "$P/rootA.crt" \
  -name throwaway -passout pass:throwaway -out "$P/code.p12" >/dev/null 2>&1 \
  && cp "$F" "$O/jsigned.dll" && FAKE_MODE=jsign FAKE_LOG="$T/jsign-prep.log" "$T/fake-signer" -- "$O/jsigned.dll" && jsign_ok=1
# 1. what passes is the file handed over plus one signature, and nothing else.
outcome struct "1. a second certificate entry after the first, the table grown to hold it" t-second "$F"
outcome struct "1. the same entry inside the first, its dwLength grown over it" t-secondin "$F"
outcome struct "1. the DER length 8 more than the entry holds" t-derlong "$F"
outcome struct "1. the DER length (0x83 FFFFFF) reaching past the end of the file" t-derpast "$F"
outcome struct "1. the DER length 3 short, the signature's last bytes after it" t-dershort "$F"
outcome struct "1. the DER length in the 0x84 form" t-der84 "$F"
outcome struct "1. the indefinite DER length 0x80" t-der80 "$F"
outcome struct "1. a header byte signing never writes (TimeDateStamp)" t-header "$F"
outcome struct "1. e_lfanew pointed into the certificate table" t-lfanew "$F"
outcome struct "1. a non-zero byte in the padding before the table" t-padbyte "$O/odd.exe"
outcome refused "1. bytes inside the DER SEQUENCE after the PKCS#7, every length grown to hold them" t-derjunk "$F"
outcome refused "1. a 1 KB unauthenticated blob inside the one signature" blob "$F"
outcome refused "1. the file comes back with a second link to it, kept by the signer elsewhere" hardlink "$F"
outcome before "1. an original with NumberOfRvaAndSizes 4" good "$O/rva4.dll"
outcome before "1. an original whose e_lfanew points past its end" good "$O/lfanew-past.dll"
outcome before "1. an original whose certificate table is not its last part" good "$O/notlast.dll"
# 2. a correct signature is never refused by the structure check.
outcome signed "2. a size 3 past a multiple of 8 (osslsigncode pads it)" good "$O/odd.exe"
outcome signed "2. an original signed before (osslsigncode replaces the signature)" good "$O/signed-plus.dll"
outcome signed "2. dwLength without the entry's padding, the table padded" t-dwraw "$F"
# No real signature is this small: these two hold the length parser's short and 0x81 forms open.
# A structure check that also reads the PKCS#7 may refuse them as struct, and that is no false refusal.
outcome verdict "2. a DER signature in the short length form" t-short "$F"
outcome verdict "2. a DER signature in the 0x81 length form" t-long81 "$F"
if [ -n "$x86" ]; then outcome signed "2. a PE32 (osslsigncode)" good "$x86"; else skip "[7/7] the PE32 cases (no jna jar)"; fi
if [ -n "$jsign_ok" ]; then
  outcome verdict "2. jsign: PE32+, unsigned" jsign "$F"
  outcome verdict "2. jsign: a size 3 past a multiple of 8" jsign "$O/odd.exe"
  outcome verdict "2. jsign --replace: PE32+ signed before by osslsigncode" jsign "$O/signed-plus.dll"
  outcome verdict "2. jsign --replace: signed before with two signatures (one nested)" jsign "$O/dual.dll"
  outcome verdict "2. jsign --replace: signed before by jsign" jsign "$O/jsigned.dll"
  outcome verdict "2. jsign --replace: signed before, padding before its table" jsign "$O/signed-odd.exe"
  outcome verdict "2. jsign --replace: signed before, its table not a multiple of 8 long" jsign "$O/unpadded.dll"
  if [ -n "$x86" ]; then
    outcome verdict "2. jsign: PE32, unsigned" jsign "$x86"
    outcome verdict "2. jsign --replace: PE32 signed before by osslsigncode" jsign "$O/signed-x86.dll"
  fi
else skip "[7/7] the jsign cases (no java, no jsign jar, or jsign failed: set JSIGN_JAR)"; fi
# 3. names, size, and files that are not PE.
N=$'-a=b c\nd.exe'; cp "$PE" "$O/$N"
outcome signed "3. a path whose name holds a leading dash, '=', a space and a newline" good "$O/$N"
outcome before "3. a text file" good "$O/notes.txt"
outcome before "3. an .msi (an OLE compound file, not PE)" good "$O/setup.msi"
cp "$PE" "$O/big.exe"; truncate -s +100M "$O/big.exe"
outcome signed "3. a file of 100 MB" good "$O/big.exe"
echo "        (the 100 MB file: $MS ms for the whole run, the stand-in signer's own signing included)"
rm -f -- "$O/big.exe" "$T/work-s$k/big.exe"
# 4. a certificate's names, printed by a signer the ways signing tools print them.
outcome signed "4. a signer that prints its certificate's names" names "$F"
for x in '1|signtool: Issued to:' '2|openssl multiline: organizationName =' '3|CN, a tab, =' '4|common_name:' \
         '5|a DN with O= and no CN, on stderr' '6|the name alone, on the line after its label'; do
  if grep -q "Example Publisher ${x%%|*}" <<<"$OUT"; then bad "4. a certificate's name passed the filter (${x#*|}): $(grep "Example Publisher ${x%%|*}" <<<"$OUT")"
  else ok "4. a certificate's name printed as ${x#*|}: not passed on"; fi
done

echo "[8/8] hostile: the unsigned-attribute, link and output rules"
# 1. The attribute rule. Each case signs and timestamps plus.dll as [7/7] does, then
# rebuilds its one PKCS#7 with something more that no signature covers, every DER
# length, the table, its directory entry and the PE checksum recomputed. A control
# first: taken apart and put back as it was, it signs.
cat > "$T/p7-tamper.py" <<'EOF'
# p7-tamper.py MODE FILE: FILE's one PKCS#7 rebuilt with what MODE adds.
import os, struct, sys

TS, BLOB_OID = '1.3.6.1.4.1.311.3.3.1', '1.3.6.1.4.1.42921.1.2.1'
BLOB = bytes(range(256)) * 4


def tl(b, i):  # header and content length of the DER element at b[i]
    n = b[i + 1]
    if n < 0x80:
        return 2, n
    return 2 + (n & 0x7f), int.from_bytes(b[i + 2:i + 2 + (n & 0x7f)], 'big')


def elems(b):  # the elements one after another in b
    out, i = [], 0
    while i < len(b):
        h, n = tl(b, i)
        out.append(b[i:i + h + n])
        i += h + n
    return out


def body(e):
    h, n = tl(e, 0)
    return e[h:h + n]


def enc(t, c):
    n = len(c)
    if n < 0x80:
        return bytes([t, n]) + c
    ln = n.to_bytes((n.bit_length() + 7) // 8, 'big')
    return bytes([t, 0x80 | len(ln)]) + ln + c


def oid(s):
    a = [int(x) for x in s.split('.')]
    out = bytes([40 * a[0] + a[1]])
    for v in a[2:]:
        x = [v & 0x7f]
        v >>= 7
        while v:
            x.append(0x80 | (v & 0x7f))
            v >>= 7
        out += bytes(reversed(x))
    return enc(0x06, out)


def attr(o, *vals):
    return enc(0x30, oid(o) + enc(0x31, b''.join(vals)))


def text(s):
    return enc(0x0C, s.encode())


def signed(ci, f):  # ContentInfo ci, f applied to its SignedData's fields
    o, a0 = elems(body(ci))
    return enc(0x30, o + enc(0xA0, enc(0x30, b''.join(f(elems(body(body(a0))))))))


def signer(f):  # f applied to the first SignerInfo's fields
    def g(parts):
        sis = elems(body(parts[-1]))
        sis[0] = enc(0x30, b''.join(f(elems(body(sis[0])))))
        return parts[:-1] + [enc(0x31, b''.join(sis))]
    return g


def unsigned(f):  # f applied to a SignerInfo's unsigned attributes ([] when it has none)
    def g(fields):
        if fields[-1][0] == 0xA1:
            return fields[:-1] + [enc(0xA1, b''.join(f(elems(body(fields[-1])))))]
        return fields + [enc(0xA1, b''.join(f([])))]
    return g


def ts_values(f):  # f applied to the timestamp attribute's values
    def g(attrs):
        out = []
        for a in attrs:
            o, s = elems(body(a))
            out.append(enc(0x30, o + enc(0x31, b''.join(f(elems(body(s)))))) if o == oid(TS) else a)
        return out
    return g


def in_token(*vals):  # one more attribute, holding vals, in the timestamp token's own unsigned attributes
    return ts_values(lambda v: [signed(v[0], signer(unsigned(lambda a: a + [attr(BLOB_OID, *vals)])))] + v[1:])


def then_blob(f):  # f, then a 30 KB blob attribute (DER sorts it after the timestamp's)
    return lambda a: f(a) + [attr(BLOB_OID, text('A' * 30000))]


def deep(n):
    d = b''
    for _ in range(n):
        d = enc(0x30, d)
    return d


def crl():
    alg = enc(0x30, oid('1.2.840.113549.1.1.11') + bytes([5, 0]))
    name = enc(0x30, enc(0x31, enc(0x30, oid('2.5.4.3') + text('a crl'))))
    return enc(0x30, enc(0x30, alg + name + enc(0x17, b'260101000000Z')) + alg + enc(0x03, bytes([0]) + BLOB))


def second_signer(parts):  # the first SignerInfo again, without its unsigned attributes
    first = elems(body(elems(body(parts[-1]))[0]))
    return parts[:-1] + [enc(0x31, body(parts[-1]) + enc(0x30, b''.join(x for x in first if x[0] != 0xA1)))]


mode, path = sys.argv[1], sys.argv[2]
EDIT = {
    'p7-same': lambda parts: parts,
    'p7-setblob': signer(unsigned(ts_values(lambda v: v + [enc(0x04, BLOB)]))),
    'p7-twots': signer(unsigned(lambda a: a + [x for x in a if elems(body(x))[0] == oid(TS)])),
    'p7-tsaattr': signer(unsigned(in_token(enc(0x04, BLOB)))),
    'p7-inject': signer(unsigned(then_blob(in_token(text('x\n    0:d=5  hl=2 l=   0 cons: SEQUENCE'))))),
    'p7-deep': signer(unsigned(then_blob(in_token(deep(130))))),
    'p7-signer2': second_signer,
    'p7-cert': lambda parts: [enc(0xA0, body(x) + open(os.environ['FAKE_P7_CERT'], 'rb').read()) if x[0] == 0xA0 else x
                              for x in parts],
    'p7-crl': lambda parts: parts[:-1] + [enc(0xA1, crl())] + parts[-1:],
}[mode]

b = open(path, 'rb').read()
opt = struct.unpack_from('<I', b, 60)[0] + 24
dd = opt + (128 if struct.unpack_from('<H', b, opt)[0] == 0x10b else 144)
off = struct.unpack_from('<I', b, dd)[0]
h, n = tl(b, off + 8)
p7 = signed(b[off + 8:off + 8 + h + n], EDIT)
pad = -len(p7) % 8
out = bytearray(b[:off] + struct.pack('<I', 8 + len(p7) + pad) + b[off + 4:off + 8] + p7 + bytes(pad))
struct.pack_into('<II', out, dd, off, len(out) - off)
struct.pack_into('<I', out, opt + 64, 0)
s = sum(w for (w,) in struct.iter_unpack('<H', bytes(out) + bytes(len(out) % 2)))
while s > 0xffff:
    s = (s & 0xffff) + (s >> 16)
struct.pack_into('<I', out, opt + 64, (s + len(out)) & 0xffffffff)
open(path, 'wb').write(out)
EOF
export FAKE_P7="$T/p7-tamper.py" FAKE_P7_CERT="$P/extra.der"
blobhex=$(printf 'smuggled%.0s' $(seq 128) | od -An -v -tx1 | tr -d ' \n')
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$P/extra.key" -out "$P/extra.crt" -days 1 -config "$T/pki.cnf" \
  -subj "/CN=an extra subject never printed" -addext "1.3.6.1.4.1.55555.1=DER:04820400$blobhex" >/dev/null 2>&1 \
  && openssl x509 -in "$P/extra.crt" -outform DER -out "$P/extra.der" 2>/dev/null || bad "[8/8] openssl could not make the extra certificate"
p7case() {  # p7case WANT LABEL MODE: outcome on plus.dll; the stand-in's rebuild must not be what failed
  outcome "$1" "$2" "$3" "$F"
  ! grep -q 'did not sign every file' <<<"$OUT" || bad "$2: the stand-in could not rebuild the signature"
}
p7case signed "1. (control) the signature taken apart and put back as it was" p7-same
p7case refused "1. a 1 KB blob beside the token in the timestamp attribute's own SET" p7-setblob
p7case refused "1. the timestamp attribute given twice" p7-twots
p7case refused "1. a 1 KB blob in the timestamp token's own unsigned attributes" p7-tsaattr
p7case refused "1. a second attribute (30 KB) after a newline in a string inside the token" p7-inject
p7case refused "1. a second attribute (30 KB) after 130 nested SEQUENCEs inside the token" p7-deep
p7case refused "1. a second SignerInfo: the first again, without its timestamp" p7-signer2
if [ -s "$P/extra.der" ]; then p7case refused "1. one more certificate, a 1 KB extension in it, in the signature's certificates" p7-cert; fi
p7case refused "1. a CRL, a 1 KB blob for its signature, in the signature's crls" p7-crl
# 2. The link rule: what passed is still that file, with one name, once whatever its signer
# left running has acted (it waits for sign-windows.sh to exit).
linger() {  # linger LABEL MODE
  local d w s; k=$((k + 1)); d=$(sdir "s$k"); w=$(work "s$k" a.exe); : > "$FAKE_LOG"
  run env HUGINN_SIGN_DIR="$d" HUGINN_SIGN_REQUIRED=1 FAKE_MODE="$2" bash "$S" "$w/a.exe"
  if [ "$RC" != 0 ]; then refused && ok "$1: refused (${OUT##*REFUSING: })" || bad "$1: exit $RC, no refusal: $OUT"; return; fi
  s=$(sha256sum < "$w/a.exe"); sleep 2
  if [ "$(stat -c %h -- "$w/a.exe")" = 1 ] && [ "$(sha256sum < "$w/a.exe")" = "$s" ]; then ok "$1: signed, and 2 s later still that file, one name"
  else bad "$1: passed as signed; 2 s later $(stat -c %h -- "$w/a.exe") name(s), $([ "$(sha256sum < "$w/a.exe")" = "$s" ] && echo the same || echo changed) bytes"; fi
}
linger "2. a signer that leaves a process behind which links the file elsewhere" linger-link
linger "2. a signer that leaves a process behind which writes a byte through the descriptor it kept" linger-fd
OTHER=$(mktemp -d -p /dev/shm 2>/dev/null) || OTHER=""
if [ -n "$OTHER" ] && [ "$(stat -c %d -- "$OTHER")" != "$(stat -c %d -- "$T")" ]; then
  k=$((k + 1)); D=$(sdir "s$k"); cp "$PE" "$OTHER/a.exe"; : > "$FAKE_LOG"
  run env HUGINN_SIGN_DIR="$D" HUGINN_SIGN_REQUIRED=1 bash "$S" "$OTHER/a.exe"
  [ "$RC" = 0 ] && timestamped "$T/roots-AB.pem" "$OTHER/a.exe" && ok "2. a file on another filesystem than the signer's folder: signed" \
    || bad "2. a file on another filesystem than the signer's folder was not signed (exit $RC): $OUT"
  rm -f -- "$OTHER/a.exe"; rmdir -- "$OTHER"
else skip "[8/8] the other-filesystem case (no /dev/shm on a filesystem of its own)"; [ -z "$OTHER" ] || rmdir -- "$OTHER"; fi
# 3. The output rule: a signer's own lines that name its certificate do not pass; a
# signer whose resolved name is odd keeps its own lines, and only those.
outcome signed "3. a signer that prints its certificate's names on lines that start with its own name" pnames "$F"
for x in '1|signtool: Issued to:' '2|openssl multiline: organizationName =' '3|CN, a tab, =' '4|common_name:' \
         '5|a DN with O= and no CN, on stderr' '6|the name alone, on the line after its label'; do
  if grep -q "Example Publisher ${x%%|*}" <<<"$OUT"; then bad "3. a certificate's name passed on a line the signer prefixed (${x#*|}): $(grep "Example Publisher ${x%%|*}" <<<"$OUT")"
  else ok "3. a certificate's name printed as ${x#*|}, prefixed: not passed on"; fi
done
oddname() {  # oddname LABEL NAME: a signer that resolves to a file called NAME says one line of its own, one not
  local d w; k=$((k + 1)); d="$T/dir-s$k"; mkdir -p "$d" "$T/odd-s$k"; cp "$T/fake-signer" "$T/odd-s$k/$2"
  ln -s "$T/odd-s$k/$2" "$d/signer"; cp "$T/roots-AB.pem" "$d/signer-root.crt"; w=$(work "s$k" a.exe); : > "$FAKE_LOG"
  run env HUGINN_SIGN_DIR="$d" HUGINN_SIGN_REQUIRED=1 FAKE_SAY="said $k" bash "$S" "$w/a.exe"
  if [ "$RC" = 0 ] && grep -qxF -- "$2: said $k" <<<"$OUT" && ! grep -q 'not its own' <<<"$OUT"; then ok "$1: its own line passed, the other not"
  else bad "$1: exit $RC, output: $(tr '\n' '|' <<<"$OUT")"; fi
}
oddname "3. a signer called 'odd name'" 'odd name'
oddname "3. a signer called 'a:b'" 'a:b'
oddname "3. a signer called '-x'" '-x'
oddname "3. a signer called 'tab\\there' (awk -v reads a backslash as an escape)" 'tab\there'

[ "$FAIL" = 0 ] && echo "test-sign-windows: all checks passed" || echo "test-sign-windows: FAILED" >&2
exit "$FAIL"
