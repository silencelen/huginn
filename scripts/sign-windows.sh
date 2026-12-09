#!/usr/bin/env bash
# Authenticode-sign Windows binaries (PE .exe and .dll) in place, on Linux.
#
#   scripts/sign-windows.sh <file>...
#
# WHY: Windows Defender's behaviour model removed the UNSIGNED huginn core as
# `Behavior:Win32/Persistence.A!ml` (2026-10-14): an unknown binary that copies
# itself into the profile and registers a boot task is what malware does. A
# signature chained to a root the machine trusts changes that verdict.
#
# What signs lives OUTSIDE the repo (this repo is public), in HUGINN_SIGN_DIR
# (default /root/.secrets/codesign), in one of two forms. When a signer is
# there, it is the one used.
#
#   signer + signer-root.crt
#     signer is a program that signs every file it is given, in place, with a
#     publicly trusted certificate (through Azure Artifact Signing, say). It is
#     called as `signer --name <text> --url <url> -- <file>...` and exits
#     non-zero unless it signed them all. signer-root.crt holds the root
#     certificates (PEM) that its signatures and their timestamps chain to.
#     The signer runs in a PID namespace of its own (Linux, as root), so
#     nothing it starts is still running when the files are checked. This
#     script then checks every file again itself. It must still be a regular
#     file with one name (no second link), and exactly the file it handed over
#     (byte for byte, apart from the two header fields signing rewrites), then
#     zero padding, then ONE certificate entry holding one signature and nothing
#     else: osslsigncode ignores bytes hidden after the signature inside that
#     entry, and a Windows that checks certificate padding (CVE-2013-3900) reads
#     such a file as unsigned. The signature must verify against
#     signer-root.crt, its timestamp too: such a certificate can be valid for
#     only a few days, and a signature without a timestamp would stop being
#     valid with it. And whatever the signature does not itself cover must be
#     exactly what a signer adds (its DER is walked, see unsigned_parts): only
#     the signer's chain of certificates, and one unsigned attribute, its
#     RFC 3161 timestamp; a blob riding anywhere else would be accepted by both
#     osslsigncode and Windows. The signer's output is not shown; when it fails,
#     its own lines ("<its name>: ...") are, without any that could name a
#     certificate.
#   signing.key + signing.crt + ca.crt
#     A key and certificate this script signs with itself, through osslsigncode,
#     and verifies against ca.crt before the signed copy replaces the file. A
#     certificate from a private CA is accepted only where that CA is trusted.
#
# With neither, it prints UNSIGNED and leaves the files alone, unless
# HUGINN_SIGN_REQUIRED=1 (every release sets it), in which case it fails: an
# unsigned Windows artifact must never ship by accident.
#
# scripts/test-sign-windows.sh holds this script to all of the above.
set -euo pipefail
DIR="${HUGINN_SIGN_DIR:-/root/.secrets/codesign}"
KEY="$DIR/signing.key"; CRT="$DIR/signing.crt"; CA="$DIR/ca.crt"
SIGNER="$DIR/signer"; ROOTS="$DIR/signer-root.crt"
DESC="${HUGINN_SIGN_DESC:-huginn}"; URL="${HUGINN_SIGN_URL:-https://github.com/silencelen/huginn}"
# Two RFC 3161 servers: a timestamp keeps a signature valid after the
# certificate expires, and one server being down must not stop a release.
TSA=("${HUGINN_SIGN_TSA:-http://timestamp.digicert.com}" "http://timestamp.sectigo.com")
[ $# -gt 0 ] || { echo "usage: sign-windows.sh <file>..." >&2; exit 2; }
refuse() { echo "REFUSING: $*" >&2; exit 1; }

# signed_once FILE: one signature, verified against signer-root.crt, and a
# timestamp verified against it too. osslsigncode's exit status alone is not
# enough: it says Succeeded, and exits 0, when the timestamp's chain failed, so
# its verdict lines are read. Its output is never printed: it names the
# certificate's subject.
signed_once() {
  local log
  log=$(osslsigncode verify -CAfile "$ROOTS" -TSA-CAfile "$ROOTS" -in "$1" 2>&1) || return 1
  grep -qx 'Signature verification: ok' <<< "$log" \
    && grep -qx 'Timestamp Server Signature verification: ok' <<< "$log" \
    && grep -qx 'Number of verified signatures: 1' <<< "$log" \
    && grep -qx 'Succeeded' <<< "$log"
}

# le / be FILE OFFSET COUNT: the little- or big-endian unsigned integer there; 0 past the end.
le() { { od -An -tu1 -j "$2" -N "$3" -- "$1" 2>/dev/null || true; } | awk '{for (i = NF; i >= 1; i--) v = v * 256 + $i} END {print v + 0}'; }
be() { { od -An -tu1 -j "$2" -N "$3" -- "$1" 2>/dev/null || true; } | awk '{for (i = 1; i <= NF; i++) v = v * 256 + $i} END {print v + 0}'; }
# zeros FILE OFFSET COUNT: those bytes are all zero.
zeros() { [ "$3" -eq 0 ] || [ -z "$(dd if="$1" bs=64K iflag=skip_bytes,count_bytes skip="$2" count="$3" status=none | tr -d '\0')" ]; }
# pe_layout FILE: "<CheckSum offset> <certificate directory offset> <content end>" of a PE32 or
# PE32+ image (PE/COFF spec: the optional header's CheckSum and data directory 4, the
# certificate table), whose content ends where its certificate table starts, or at its end
# when it has none. Fails for anything else, including a table that is not the last thing.
pe_layout() {
  local f=$1 size pe opt dd off len
  size=$(stat -c %s -- "$f") || return 1
  [ "$(le "$f" 0 2)" = 23117 ] || return 1                     # MZ
  pe=$(le "$f" 60 4); opt=$((pe + 24))
  [ "$(le "$f" "$pe" 4)" = 17744 ] || return 1                 # PE\0\0
  case "$(le "$f" "$opt" 2)" in
    267) [ "$(le "$f" $((opt + 92)) 4)" -ge 5 ] || return 1; dd=$((opt + 128)) ;;    # PE32
    523) [ "$(le "$f" $((opt + 108)) 4)" -ge 5 ] || return 1; dd=$((opt + 144)) ;;   # PE32+
    *) return 1 ;;
  esac
  [ $((dd + 8)) -le "$size" ] || return 1
  off=$(le "$f" "$dd" 4); len=$(le "$f" $((dd + 4)) 4)
  if [ "$off" = 0 ] && [ "$len" = 0 ]; then echo "$((opt + 64)) $dd $size"
  elif [ $((off + len)) = "$size" ] && [ $((off % 8)) = 0 ] && [ "$off" -ge $((dd + 8)) ]; then echo "$((opt + 64)) $dd $off"
  else return 1; fi
}
# content_sum FILE CK DD END: sha256 of FILE's first END bytes without the CheckSum (at CK)
# and the certificate directory entry (at DD): the only bytes signing rewrites.
content_sum() {
  { dd if="$1" bs=64K iflag=count_bytes count="$2" status=none
    dd if="$1" bs=64K iflag=skip_bytes,count_bytes skip=$(($2 + 4)) count=$(($3 - $2 - 4)) status=none
    dd if="$1" bs=64K iflag=skip_bytes,count_bytes skip=$(($3 + 8)) count=$(($4 - $3 - 8)) status=none
  } | sha256sum | cut -c1-64
}
# signed_as_added FILE CK DD END SUM: FILE is the file handed over (its content summed as SUM),
# then zero padding to 8 bytes, then ONE WIN_CERTIFICATE (revision 2.0, PKCS#7) that holds one
# DER signature and at most 7 zero bytes after it, running to the end of the file.
signed_as_added() {
  local f=$1 ck=$2 dd=$3 end=$4 sum=$5 size off len cert lb der
  if [ ! -f "$f" ] || [ -L "$f" ] || [ "$(stat -c %h -- "$f")" != 1 ]; then return 1; fi
  size=$(stat -c %s -- "$f") || return 1
  [ "$(pe_layout "$f" 2>/dev/null)" = "$ck $dd $(( (end + 7) / 8 * 8 ))" ] || return 1
  off=$(le "$f" "$dd" 4); len=$(le "$f" $((dd + 4)) 4)
  [ "$len" -gt 8 ] && zeros "$f" "$end" $((off - end)) || return 1
  [ "$(content_sum "$f" "$ck" "$dd" "$end")" = "$sum" ] || return 1
  cert=$(le "$f" "$off" 4)
  [ "$cert" -gt 8 ] && [ "$cert" -le "$len" ] && [ $((len - cert)) -lt 8 ] \
    && [ "$(le "$f" $((off + 4)) 4)" = $((2 * 65536 + 512)) ] && zeros "$f" $((off + cert)) $((len - cert)) || return 1
  [ "$(le "$f" $((off + 8)) 1)" = 48 ] || return 1             # a DER SEQUENCE
  lb=$(le "$f" $((off + 9)) 1)
  case "$lb" in
    129) der=$((3 + $(be "$f" $((off + 10)) 1))) ;;
    130) der=$((4 + $(be "$f" $((off + 10)) 2))) ;;
    131) der=$((5 + $(be "$f" $((off + 10)) 3))) ;;
    *) [ "$lb" -lt 128 ] || return 1; der=$((2 + lb)) ;;
  esac
  [ "$der" -le $((cert - 8)) ] && [ $((cert - 8 - der)) -lt 8 ] && zeros "$f" $((off + 8 + der)) $((cert - 8 - der))
}
# unsigned_parts FILE: of the signature (PKCS#7), what its signature does not itself cover is
# exactly what a signer must add, read by walking its DER (a parser's printout can be steered by
# the strings it prints): one SignerInfo; no CRLs; one digest algorithm; algorithm identifiers
# with no parameters but NULL; certificates only on the signer's own chain (from the leaf its
# SignerInfo names, issuer to subject); ONE unsigned attribute, the RFC 3161 timestamp
# (1.3.6.1.4.1.311.3.3.1), holding ONE token; and in that token the same, with no unsigned
# attribute at all. Prints why not, and fails, when not.
unsigned_parts() {
  local w why
  w=$(mktemp -d) || { echo "no scratch folder"; return 1; }
  if ! osslsigncode extract-signature -in "$1" -out "$w/sig.der" >/dev/null 2>&1; then
    rm -rf -- "$w"; echo "its signature could not be taken out"; return 1
  fi
  why=$(python3 -I - "$w/sig.der" 2>&1 <<'PY'
import sys
data = open(sys.argv[1], 'rb').read()
class Bad(Exception):
    pass
SEQ, SET, OID, INT, OCTETS, NULL, A0, A1 = 0x30, 0x31, 0x06, 0x02, 0x04, 0x05, 0xA0, 0xA1
SIGNED_DATA = bytes.fromhex('2a864886f70d010702')       # 1.2.840.113549.1.7.2
TIMESTAMP = bytes.fromhex('2b0601040182370303 01'.replace(' ', ''))  # 1.3.6.1.4.1.311.3.3.1
def tlv(i, end):
    if i + 2 > end:
        raise Bad('a DER element runs past its parent')
    tag, n, j = data[i], data[i + 1], i + 2
    if tag & 0x1F == 0x1F:
        raise Bad('a DER tag in the long form')
    if n & 0x80:
        k = n & 0x7F
        if k == 0 or k > 4 or j + k > end:
            raise Bad('a DER length that is not definite')
        n, j = int.from_bytes(data[j:j + k], 'big'), j + k
    if j + n > end:
        raise Bad('a DER element runs past its parent')
    return tag, j, j + n
def kids(el):
    out, i, end = [], el[1], el[2]
    while i < end:
        out.append(tlv(i, end))
        i = out[-1][2]
    return out
def raw(el):
    return data[el[1]:el[2]]
def algorithm(el):  # AlgorithmIdentifier: an OID, then nothing or NULL
    k = kids(el)
    if el[0] != SEQ or not k or k[0][0] != OID or len(k) > 2 or (len(k) == 2 and (k[1][0] != NULL or k[1][1] != k[1][2])):
        raise Bad('an algorithm identifier carries more than its name')
def signed_data(ci):  # ContentInfo(signedData) -> (certificates, the one SignerInfo's parts)
    k = kids(ci)
    if ci[0] != SEQ or len(k) != 2 or k[0][0] != OID or raw(k[0]) != SIGNED_DATA or k[1][0] != A0:
        raise Bad('not a signedData')
    inner = kids(k[1])
    if len(inner) != 1 or inner[0][0] != SEQ:
        raise Bad('not a signedData')
    sd = kids(inner[0])
    tags = [x[0] for x in sd]
    if tags[:3] != [INT, SET, SEQ] or tags[-1] != SET or tags[3:-1] not in ([], [A0]):
        raise Bad('a signedData with CRLs or parts it should not have')
    digests = kids(sd[1])
    if len(digests) != 1:
        raise Bad('more than one digest algorithm')
    algorithm(digests[0])
    certs = kids(sd[3]) if tags[3:-1] == [A0] else []
    signers = kids(sd[-1])
    if len(signers) != 1 or signers[0][0] != SEQ:
        raise Bad('not exactly one SignerInfo')
    si = kids(signers[0])
    tags = [x[0] for x in si]
    # version, the signer's certificate (issuer and serial, or [0] its key identifier), digest
    # algorithm, [0] signed attributes, signature algorithm, signature, [1] unsigned attributes
    if len(tags) < 6 or tags[0] != INT or tags[1] not in (SEQ, 0x80) or tags[2:6] != [SEQ, A0, SEQ, OCTETS] \
            or tags[6:] not in ([], [A1]):
        raise Bad('a SignerInfo with parts it should not have')
    algorithm(si[2])
    algorithm(si[4])
    return certs, si
def chain_only(certs, sid):  # every certificate is on the chain up from the signer's own
    # A certificate given twice is one certificate (osslsigncode's own timestamp server does it).
    certs = list({raw(c): c for c in certs}.values())
    info = []
    for c in certs:
        parts = kids(c)
        if c[0] != SEQ or len(parts) != 3 or parts[0][0] != SEQ:
            raise Bad('something in the certificates that is not a certificate')
        tbs = kids(parts[0])
        v = 1 if tbs and tbs[0][0] == A0 else 0
        if len(tbs) < v + 6:
            raise Bad('something in the certificates that is not a certificate')
        # serial, signature algorithm, issuer, validity, subject, key...
        info.append((raw(tbs[v + 2]), raw(tbs[v]), raw(tbs[v + 4])))  # issuer, serial, subject
    if sid[0] == SEQ:  # issuer and serial: the certificate it names
        s = kids(sid)
        if len(s) != 2:
            raise Bad('a SignerInfo that names its certificate some other way')
        leaf = [i for i, (iss, ser, _) in enumerate(info) if (iss, ser) == (raw(s[0]), raw(s[1]))]
    else:  # a key identifier: the one certificate no other names as its issuer
        leaf = [i for i, x in enumerate(info) if not any(y[0] == x[2] for j, y in enumerate(info) if j != i)]
    if len(leaf) != 1:
        raise Bad("the signer's certificate is not in the signature exactly once")
    seen, cur = {leaf[0]}, leaf[0]
    while info[cur][0] != info[cur][2]:
        up = [i for i, x in enumerate(info) if x[2] == info[cur][0] and i not in seen]
        if not up:
            break
        if len(up) > 1:
            raise Bad('two issuers for one certificate')
        seen.add(up[0])
        cur = up[0]
    if len(seen) != len(certs):
        raise Bad("a certificate that is not on the signer's chain")
try:
    top = tlv(0, len(data))
    if data[top[2]:].strip(b'\0'):
        raise Bad('bytes after the signature')
    certs, si = signed_data(top)
    try:
        chain_only(certs, si[1])
    except Bad as e:
        raise Bad(f'{e} (the signature)')
    if len(si) != 7:
        raise Bad('no timestamp')
    attrs = kids(si[6])
    if len(attrs) != 1:
        raise Bad('more than one unsigned attribute')
    a = kids(attrs[0])
    if attrs[0][0] != SEQ or len(a) != 2 or a[0][0] != OID or raw(a[0]) != TIMESTAMP or a[1][0] != SET:
        raise Bad('an unsigned attribute that is not the RFC 3161 timestamp')
    tokens = kids(a[1])
    if len(tokens) != 1:
        raise Bad('the timestamp attribute holds more than its token')
    tcerts, tsi = signed_data(tokens[0])
    try:
        chain_only(tcerts, tsi[1])
    except Bad as e:
        raise Bad(f'{e} (the timestamp token)')
    if len(tsi) != 6:
        raise Bad('the timestamp token carries unsigned attributes')
except (Bad, IndexError) as e:
    print(e if isinstance(e, Bad) else 'a malformed signature')
    sys.exit(1)
PY
) || { rm -rf -- "$w"; echo "${why:-the check could not run}"; return 1; }
  rm -rf -- "$w"
}

if [ -e "$SIGNER" ] || [ -L "$SIGNER" ]; then
  # A signer that is there but cannot run is refused, never passed over for
  # the key files: that would ship the other certificate without a word.
  if [ ! -f "$SIGNER" ] || [ ! -x "$SIGNER" ]; then refuse "$SIGNER is there but is not a program that can run"; fi
  if [ ! -f "$ROOTS" ] || [ ! -r "$ROOTS" ]; then refuse "$SIGNER is there but $ROOTS is not: nothing to check its signatures against"; fi
  for t in osslsigncode openssl od dd sha256sum python3 unshare; do command -v "$t" >/dev/null || refuse "$t is not installed"; done
  openssl x509 -in "$ROOTS" -noout >/dev/null 2>&1 || refuse "$ROOTS holds no PEM certificate: nothing to check the signatures against"
  # What each file is before the signer has it: its layout and its content's sum.
  LAYOUT=(); SUM=()
  for f in "$@"; do
    [ -f "$f" ] || refuse "$f does not exist"
    l=$(pe_layout "$f") || refuse "$f is not a PE image whose certificate table, if any, is its last part"
    read -r ck dd end <<< "$l"
    LAYOUT+=("$l"); SUM+=("$(content_sum "$f" "$ck" "$dd" "$end")")
  done
  # The signer runs in a PID namespace of its own, so nothing it starts outlives it: whatever
  # is still running when it exits is killed before any file is checked. Its output is kept, not
  # shown; only when it fails are its own lines ("<its name>: ...") shown, and none of those that
  # could name a certificate.
  SAID=$(mktemp -d) || refuse "no scratch folder"
  rc=0
  unshare --pid --fork --kill-child -- "$SIGNER" --name "$DESC" --url "$URL" -- "$@" > "$SAID/out" 2>&1 || rc=$?
  # Its own lines only, and of those none that tools print a certificate's names on: an
  # indented detail line, the line after a label (one ending in ":"), or one that names a
  # subject, an organization, an issuer, a common name, CN= or O=.
  SIGNER_PREFIX="$(basename -- "$(readlink -f -- "$SIGNER")"): " awk '
    BEGIN { p = ENVIRON["SIGNER_PREFIX"]; n = length(p) }
    substr($0, 1, n) != p { label = 0; next }
    { body = substr($0, n + 1); after = label; label = (body ~ /:[[:space:]]*$/) }
    after || body ~ /^[[:space:]]/ { next }
    tolower(body) ~ /subject|organi[sz]ation|issued|common[[:space:]_-]*name|(^|[^a-z])(cn|o)[[:space:]]*=/ { next }
    { print }' "$SAID/out" >&2 || true
  rm -rf -- "$SAID"
  [ "$rc" = 0 ] || refuse "$SIGNER did not sign every file (exit $rc)"
  i=0
  for f in "$@"; do
    read -r ck dd end <<< "${LAYOUT[$i]}"
    signed_as_added "$f" "$ck" "$dd" "$end" "${SUM[$i]}" \
      || refuse "$f does not carry exactly what signing adds: the file handed over, padding, one signature"
    # Revocation is checked online, so one check a little later covers a
    # fetch that failed in passing.
    signed_once "$f" || { sleep "${HUGINN_SIGN_RECHECK_SECONDS:-10}"; signed_once "$f"; } \
      || refuse "$f does not carry exactly one timestamped signature that verifies against $ROOTS"
    why=$(unsigned_parts "$f") || refuse "$f carries more than its timestamp outside what its signature covers: $why"
    echo "signed: $f"
    i=$((i + 1))
  done
  exit 0
fi

if [ ! -r "$KEY" ] || [ ! -r "$CRT" ]; then
  if [ "${HUGINN_SIGN_REQUIRED:-0}" = 1 ]; then refuse "no signer and no signing key in $DIR, and HUGINN_SIGN_REQUIRED=1"; fi
  for f in "$@"; do echo "UNSIGNED (no signer or key in $DIR): $f" >&2; done; exit 0
fi
command -v osslsigncode >/dev/null || refuse "osslsigncode is not installed (apt install osslsigncode)"
for f in "$@"; do
  [ -f "$f" ] || refuse "$f does not exist"
  out="$f.signed.tmp"; rm -f "$out"; ok=""
  for ts in "${TSA[@]}"; do
    # osslsigncode 2.8 crashes (rc 139) when the timestamp request itself
    # fails, so a DNS or network blip looks like a dead server: three tries
    # a few seconds apart before moving to the next one.
    for try in 1 2 3; do
      if osslsigncode sign -h sha256 -certs "$CRT" -ac "$CA" -key "$KEY" -n "$DESC" -i "$URL" \
           -ts "$ts" -in "$f" -out "$out" >/dev/null 2>&1; then ok=1; break 2; fi
      rm -f "$out"; [ "$try" = 3 ] || sleep 3
    done
    echo "  timestamp server $ts failed, trying the next" >&2
  done
  [ -n "$ok" ] || refuse "could not sign $f (every timestamp server failed)"
  # Verify against the CA BEFORE the swap: a bad signature must never replace
  # a good file.
  osslsigncode verify -CAfile "$CA" -in "$out" >/dev/null 2>&1 || { rm -f "$out"; refuse "the signature on $f does not verify"; }
  mv -f "$out" "$f"
  echo "signed: $f"
done
