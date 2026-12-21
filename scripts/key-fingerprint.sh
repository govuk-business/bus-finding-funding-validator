#!/usr/bin/env bash
#
# Prints the fingerprint of a public key: the first 16 characters of the
# SHA-256 of the key.
#
#   scripts/key-fingerprint.sh local/token-public.pem
#
# The validator accepts the write role only from a key whose fingerprint is in
# its TOKEN_WRITE_KEYS setting. See "The write role" in README.md.
#
# Uses openssl.

set -euo pipefail

fail() {
  echo "$1" >&2
  exit 1
}

[ $# -eq 1 ] || fail "Usage: scripts/key-fingerprint.sh <public key file>"
[ -f "$1" ] || fail "There is no file called $1"
! grep -q "PRIVATE KEY" "$1" || fail "$1 is a private key. Give the public key, token-public.pem"
[ "$(grep -c -- "-----BEGIN PUBLIC KEY-----" "$1")" = 1 ] || fail "$1 must hold exactly one public key"
openssl rsa -pubin -in "$1" -noout 2>/dev/null || fail "$1 is not an RSA public key in PEM format"

openssl pkey -pubin -in "$1" -outform DER | openssl dgst -sha256 -r | cut -c1-16
