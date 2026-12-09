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
#     This script then checks every file again itself: exactly one signature,
#     verified against signer-root.crt, with an RFC 3161 timestamp verified
#     against it too. Such a certificate can be valid for only a few days, and
#     a signature without a timestamp would stop being valid with it.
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

if [ -e "$SIGNER" ] || [ -L "$SIGNER" ]; then
  # A signer that is there but cannot run is refused, never passed over for
  # the key files: that would ship the other certificate without a word.
  if [ ! -f "$SIGNER" ] || [ ! -x "$SIGNER" ]; then refuse "$SIGNER is there but is not a program that can run"; fi
  if [ ! -f "$ROOTS" ] || [ ! -r "$ROOTS" ]; then refuse "$SIGNER is there but $ROOTS is not: nothing to check its signatures against"; fi
  command -v osslsigncode >/dev/null || refuse "osslsigncode is not installed (apt install osslsigncode)"
  for f in "$@"; do [ -f "$f" ] || refuse "$f does not exist"; done
  rc=0; "$SIGNER" --name "$DESC" --url "$URL" -- "$@" || rc=$?
  [ "$rc" = 0 ] || refuse "$SIGNER did not sign every file (exit $rc)"
  for f in "$@"; do
    # Revocation is checked online, so one check a little later covers a
    # fetch that failed in passing.
    signed_once "$f" || { sleep "${HUGINN_SIGN_RECHECK_SECONDS:-10}"; signed_once "$f"; } \
      || refuse "$f does not carry exactly one timestamped signature that verifies against $ROOTS"
    echo "signed: $f"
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
