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
#     This script then checks every file again itself. It must still be a
#     regular file with one name (no second link the signer could keep), and
#     exactly the file it handed over (byte for byte, apart from the two header
#     fields signing rewrites), then zero padding, then ONE certificate entry
#     holding one signature and nothing else: osslsigncode ignores bytes hidden
#     after the signature inside that entry, and a Windows that checks
#     certificate padding (CVE-2013-3900) reads such a file as unsigned. The
#     signature's only unsigned attribute must be its RFC 3161 timestamp: one
#     more can carry a blob the signature does not cover, and both osslsigncode
#     and Windows accept it. And it must verify against signer-root.crt, its
#     timestamp too: such a certificate can be valid for only a few days, and a
#     signature without a timestamp would stop being valid with it. Of the
#     signer's output, only its own lines ("<its name>: ...") are passed on,
#     and none of those that could name a certificate: a report of the
#     certificate used can name the publisher in many forms, one of them a name
#     alone on a line.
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
# timestamp_only FILE: the signature's only unsigned attribute is its RFC 3161 timestamp
# (1.3.6.1.4.1.311.3.3.1). In the PKCS#7 the signer's unsigned attributes are the [1] at depth 5
# (ContentInfo, SignedData, signerInfos, SignerInfo) and each one's type the OBJECT at depth 7.
timestamp_only() {
  local w attrs
  w=$(mktemp -d) || return 1
  if ! osslsigncode extract-signature -in "$1" -out "$w/sig.der" >/dev/null 2>&1; then rm -rf -- "$w"; return 1; fi
  attrs=$(openssl asn1parse -inform DER -in "$w/sig.der" 2>/dev/null | awk '
    { d = -1; if (match($0, /:d=[0-9]+/)) d = substr($0, RSTART + 3, RLENGTH - 3) + 0 }
    on && d <= 5 { on = 0 }
    on && d == 7 && / prim: OBJECT / { s = $0; sub(/.*:/, "", s); print s }
    d == 5 && /cons: cont \[ 1 \]/ { on = 1 }')
  rm -rf -- "$w"
  [ "$attrs" = 1.3.6.1.4.1.311.3.3.1 ]
}

if [ -e "$SIGNER" ] || [ -L "$SIGNER" ]; then
  # A signer that is there but cannot run is refused, never passed over for
  # the key files: that would ship the other certificate without a word.
  if [ ! -f "$SIGNER" ] || [ ! -x "$SIGNER" ]; then refuse "$SIGNER is there but is not a program that can run"; fi
  if [ ! -f "$ROOTS" ] || [ ! -r "$ROOTS" ]; then refuse "$SIGNER is there but $ROOTS is not: nothing to check its signatures against"; fi
  for t in osslsigncode openssl od dd sha256sum; do command -v "$t" >/dev/null || refuse "$t is not installed"; done
  openssl x509 -in "$ROOTS" -noout >/dev/null 2>&1 || refuse "$ROOTS holds no PEM certificate: nothing to check the signatures against"
  # What each file is before the signer has it: its layout and its content's sum.
  LAYOUT=(); SUM=()
  for f in "$@"; do
    [ -f "$f" ] || refuse "$f does not exist"
    l=$(pe_layout "$f") || refuse "$f is not a PE image whose certificate table, if any, is its last part"
    read -r ck dd end <<< "$l"
    LAYOUT+=("$l"); SUM+=("$(content_sum "$f" "$ck" "$dd" "$end")")
  done
  # Of its output, only its own lines pass through, and none that could name a certificate.
  SIGNER_NAME=$(basename -- "$(readlink -f -- "$SIGNER")")
  set +e
  "$SIGNER" --name "$DESC" --url "$URL" -- "$@" 2>&1 \
    | awk -v p="$SIGNER_NAME: " 'index($0, p) == 1' \
    | sed -E '/[Ss][Uu][Bb][Jj][Ee][Cc][Tt]|[Cc][Nn][[:space:]]*=|[Cc][Oo][Mm][Mm][Oo][Nn][[:space:]_-]*[Nn][Aa][Mm][Ee]/d'
  rc=${PIPESTATUS[0]}
  set -e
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
    timestamp_only "$f" || refuse "$f carries more than its timestamp outside what its signature covers"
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
