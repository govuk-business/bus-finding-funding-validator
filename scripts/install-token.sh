#!/usr/bin/env bash
#
# Issues the Funding admin's token for the validator and puts it straight
# into the Funding admin's Heroku settings, so that nobody sees it. The
# validator's address is set in the same change, so the Funding admin never
# has one without the other. It is run by the "Issue the Funding admin's
# token" workflow (.github/workflows/issue-token.yml), which gives it:
#
#   DAYS                   how many days the token lasts
#   TOKEN_PRIVATE_KEY      the private key that tokens are signed with
#   HEROKU_API_KEY         a Heroku key that can change the Funding admin's settings
#   FUNDING_VALIDATOR_URL  where the validator runs, for example https://example.herokuapp.com
#   FUNDING_ADMIN_APP      the Funding admin's Heroku app
#
# The token is checked against the validator before the Funding admin is
# given it.
#
# Uses openssl, curl and jq.

set -euo pipefail

fail() {
  echo "$1" >&2
  exit 1
}

for name in DAYS TOKEN_PRIVATE_KEY HEROKU_API_KEY FUNDING_VALIDATOR_URL FUNDING_ADMIN_APP; do
  [ -n "${!name:-}" ] || fail "$name is not set"
done
[[ "$FUNDING_ADMIN_APP" =~ ^[a-z][a-z0-9-]{1,28}[a-z0-9]$ ]] || fail "FUNDING_ADMIN_APP is not the name of a Heroku app"

# The token and the Heroku key are only sent over HTTPS. This computer's own
# address is allowed as well, for testing this script.
validator="${FUNDING_VALIDATOR_URL%/}"
heroku_api="${HEROKU_API_URL:-https://api.heroku.com}"
heroku_api="${heroku_api%/}"
secure='^(https://|http://(localhost|127\.0\.0\.1)(:|/|$))'
[[ "$validator" =~ $secure ]] || fail "FUNDING_VALIDATOR_URL must start with https://"
[[ "$heroku_api" =~ $secure ]] || fail "HEROKU_API_URL must start with https://"

# The key and the token are held in files only this user can read, which are
# removed when the script ends. They are never put on a command line, which
# other users of a computer can see.
umask 077
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

printf '%s\n' "$TOKEN_PRIVATE_KEY" > "$work/private.pem"
token="$("$(dirname "$0")/issue-token.sh" --client funding-admin --key "$work/private.pem" --days "$DAYS" --role FUNDING_VALIDATOR__RW)"

# Tells GitHub Actions to hide the token, should anything print it.
[ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::$token"

printf 'Authorization: Bearer %s\n' "$token" > "$work/token-header"
printf 'Authorization: Bearer %s\n' "$HEROKU_API_KEY" > "$work/heroku-header"

status="$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 30 \
  --header @"$work/token-header" "$validator/v1/checks/by-draft")" ||
  fail "Could not reach the validator at $validator, so the Funding admin has not been given the token"
[ "$status" = 200 ] ||
  fail "The validator at $validator answered the new token with status $status, so the Funding admin has not been given it. Check that TOKEN_PRIVATE_KEY matches the validator's TOKEN_PUBLIC_KEY, and that the key's fingerprint is in its TOKEN_WRITE_KEYS"

# Both settings change in one request, so the Funding admin restarts once, with a
# token and an address that belong together. Heroku's answer lists every
# setting of the app, so it is thrown away.
printf '%s' "$token" | jq --raw-input --slurp \
  --arg url "$validator" \
  '{FUNDING_VALIDATOR_TOKEN: ., FUNDING_VALIDATOR_URL: $url}' > "$work/settings.json"
status="$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 30 --request PATCH \
  --header 'Accept: application/vnd.heroku+json; version=3' \
  --header 'Content-Type: application/json' \
  --header @"$work/heroku-header" \
  --data-binary @"$work/settings.json" \
  "$heroku_api/apps/$FUNDING_ADMIN_APP/config-vars")" ||
  fail "Could not reach Heroku, so the Funding admin has not been given the token"
[ "$status" = 200 ] ||
  fail "Heroku answered with status $status, so the Funding admin has not been given the token. Check that HEROKU_API_KEY can change the settings of $FUNDING_ADMIN_APP"

# When the token expires and its identifier, read from the token itself.
# Neither is secret.
claims="$(printf '%s' "$token" | cut -d . -f 2 | tr '_-' '/+')"
while [ $((${#claims} % 4)) -ne 0 ]; do claims="$claims="; done
claims="$(printf '%s' "$claims" | openssl base64 -d -A)"
expires="$(printf '%s' "$claims" | jq --raw-output '.exp | todate | .[0:10]')"
token_id="$(printf '%s' "$claims" | jq --raw-output '.jti')"

summary="A token for the Funding admin is now in FUNDING_VALIDATOR_TOKEN on $FUNDING_ADMIN_APP, and FUNDING_VALIDATOR_URL is $validator. Heroku restarts $FUNDING_ADMIN_APP to pick them up. The token expires on $expires, so issue the next one before then. The token it replaced still works until its own expiry. Token identifier: $token_id"
echo "$summary"
[ -z "${GITHUB_STEP_SUMMARY:-}" ] || echo "$summary" >> "$GITHUB_STEP_SUMMARY"
