#!/usr/bin/env bash
#
# Gives you a token for calling the validator on this laptop, in one step:
#
#   scripts/local-token.sh            # can read
#   scripts/local-token.sh --write    # can also ask for checks and change drafts
#
# It prints the token, and also saves it where the requests in http/ read it
# (http/http-client.private.env.json, which git ignores), so IntelliJ's HTTP
# Client sends it with every request.
#
# Options:
#   --write             give the token the write role. The validator must be
#                       started with your key on its list of write keys:
#                       export TOKEN_WRITE_KEYS="$(scripts/key-fingerprint.sh local/token-public.pem)"
#   --days N            how many days it lasts, 1 unless given. Keep it short
#   --client NAME       who the token says it is for. Your user name unless given
#   --copy              also copy the token to the clipboard
#
# It makes the key pair first if there is none. The validator must be started
# with the matching public key, as docs/getting-started.md shows.
#
# Uses openssl and jq.

set -euo pipefail

cd "$(dirname "$0")/.."

key="local/token-private.pem"
days=1
client="$(id -un | tr -c 'A-Za-z0-9_.\n-' '-')"
copy=false
role="FUNDING_VALIDATOR__RO"

fail() {
  echo "$1" >&2
  exit 1
}

while [ $# -gt 0 ]; do
  case "$1" in
    --copy) copy=true; shift; continue ;;
    --write) role="FUNDING_VALIDATOR__RW"; shift; continue ;;
    --days | --client) [ $# -ge 2 ] || fail "$1 needs a value" ;;
    *) fail "Unknown option: $1. See the top of scripts/local-token.sh" ;;
  esac
  case "$1" in
    --days) days="$2" ;;
    --client) client="$2" ;;
  esac
  shift 2
done

if [ ! -e "$key" ]; then
  echo "There is no key pair on this laptop yet, so making one." >&2
  scripts/create-key.sh >&2
  echo "Start the validator with this key: export TOKEN_PUBLIC_KEY=\"\$(cat local/token-public.pem)\" before ./gradlew bootRun. A validator already running has the old key and will refuse the token." >&2
fi

token="$(scripts/issue-token.sh --client "$client" --days "$days" --key "$key" --role "$role")"

# Saved for IntelliJ's HTTP Client, beside the values in http/http-client.env.json.
# Only this user can read the file, and git ignores it.
saved="http/http-client.private.env.json"
umask 077
[ -s "$saved" ] || echo '{}' > "$saved"
jq --arg token "$token" '.local.token = $token' "$saved" > "$saved.new"
mv "$saved.new" "$saved"
chmod 600 "$saved"

if [ "$copy" = true ]; then
  if command -v pbcopy >/dev/null; then
    printf '%s' "$token" | pbcopy
  elif command -v wl-copy >/dev/null; then
    printf '%s' "$token" | wl-copy
  elif command -v xclip >/dev/null; then
    printf '%s' "$token" | xclip -selection clipboard
  else
    echo "No clipboard tool found, so the token was not copied." >&2
  fi
fi

echo "Token saved in $saved, for the requests in http/. It lasts $days day(s)." >&2
echo "$token"
