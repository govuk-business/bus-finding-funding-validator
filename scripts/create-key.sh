#!/usr/bin/env bash
#
# Makes the key pair that tokens are signed and checked with:
#
#   scripts/create-key.sh [folder]
#
# It writes token-private.pem and token-public.pem to the folder, which is
# local/ unless you give another. local/ is not committed.
#
# The private key signs tokens (scripts/issue-token.sh). Keep it secret and
# never put it in the repository, a pull request or a ticket. The validator
# only needs the public key, in its TOKEN_PUBLIC_KEY setting. Do not use the
# funding data API's key pair: each service has its own.
#
# Uses openssl.

set -euo pipefail

folder="${1:-local}"
private_key="$folder/token-private.pem"
public_key="$folder/token-public.pem"

if [ -e "$private_key" ]; then
  echo "$private_key already exists. Move it away first, so a key in use is not lost." >&2
  exit 1
fi

mkdir -p "$folder"
umask 077
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out "$private_key" 2>/dev/null
openssl pkey -in "$private_key" -pubout -out "$public_key"
chmod 600 "$private_key"
chmod 644 "$public_key"

echo "Private key (keep secret): $private_key"
echo "Public key (for TOKEN_PUBLIC_KEY): $public_key"
echo "Fingerprint of the key (for TOKEN_WRITE_KEYS): $("$(dirname "$0")/key-fingerprint.sh" "$public_key")"
