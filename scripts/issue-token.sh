#!/usr/bin/env bash
#
# Issues a token that lets a client call the funding validator:
#
#   scripts/issue-token.sh --client funding-admin [--key local/token-private.pem]
#                          [--role FUNDING_VALIDATOR__RO] [--days 90]
#
# --role FUNDING_VALIDATOR__RW gives a token that can also ask for checks and
# change drafts. The validator accepts that role only from a key on its list
# of write keys, and refuses the whole token from any other key.
#
# The token is printed on its own, so it can be put straight into a setting.
#
# The token is signed with the private key made by scripts/create-key.sh. The
# validator checks it with the matching public key. A token cannot be
# withdrawn before it expires, other than by changing the key pair, so keep
# its life short and treat it as a password.
#
# Uses openssl.

set -euo pipefail

key="local/token-private.pem"
client=""
role="FUNDING_VALIDATOR__RO"
days=90
issuer="${TOKEN_ISSUER:-govuk-business}"
audience="${TOKEN_AUDIENCE:-funding-validator}"

fail() {
  echo "$1" >&2
  exit 1
}

while [ $# -gt 0 ]; do
  case "$1" in
    --key | --client | --role | --days) [ $# -ge 2 ] || fail "$1 needs a value" ;;
    *) fail "Unknown option: $1" ;;
  esac
  case "$1" in
    --key) key="$2" ;;
    --client) client="$2" ;;
    --role) role="$2" ;;
    --days) days="$2" ;;
  esac
  shift 2
done

[ -n "$client" ] || fail "Say which client the token is for, for example --client funding-admin"
[ -r "$key" ] || fail "Cannot read the private key $key. Make one with scripts/create-key.sh"

# The values go into JSON as they are, so only plain names are allowed.
for value in "$client" "$role" "$issuer" "$audience"; do
  [[ "$value" =~ ^[A-Za-z0-9_.-]+$ ]] || fail "\"$value\" can only have letters, numbers, dots, hyphens and underscores"
done
# No leading zero: the shell would read "010" as 8, and the token would not last as long as it says.
[[ "$days" =~ ^[1-9][0-9]{0,2}$ ]] && [ "$days" -le 366 ] || fail "--days must be a whole number from 1 to 366"

base64url() {
  openssl base64 -A | tr '+/' '-_' | tr -d '='
}

now="$(date +%s)"
expires="$((now + days * 86400))"
id="$(openssl rand -hex 16)"

header='{"alg":"RS256","typ":"JWT"}'
claims="$(printf '{"iss":"%s","aud":"%s","sub":"%s","roles":["%s"],"iat":%d,"exp":%d,"jti":"%s"}' \
  "$issuer" "$audience" "$client" "$role" "$now" "$expires" "$id")"

unsigned="$(printf '%s' "$header" | base64url).$(printf '%s' "$claims" | base64url)"
signature="$(printf '%s' "$unsigned" | openssl dgst -sha256 -sign "$key" -binary | base64url)"

echo "Token for $client with role $role, valid for $days days" >&2
echo "$unsigned.$signature"
