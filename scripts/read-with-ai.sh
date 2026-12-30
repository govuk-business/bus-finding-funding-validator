#!/usr/bin/env bash
#
# Asks a real AI model to read pages from files, and prints what stands once
# the validator's code has checked it, with the cost.
#
#   scripts/read-with-ai.sh test-set/made-up/total-and-share.html
#   scripts/read-with-ai.sh test-set/made-up/*.html
#   AI_READER=gemini scripts/read-with-ai.sh test-set/made-up/*.html
#
# For one of the made-up pages it prints the right answer as well. Each file is
# HTML: a made-up page, or a copy the validator kept. This sends the words of
# the page to Anthropic, or to Google if AI_READER is gemini. It costs money: a
# few US cents a page at most. It does not count towards the validator's
# monthly limit, so set a limit on the account that the key belongs to.
#
# It asks for the key, and does not show it, unless ANTHROPIC_API_KEY or
# GEMINI_API_KEY is set. ANTHROPIC_MODEL or GEMINI_MODEL chooses the model. Use
# a key from a paid Google account, as Google uses what is sent under its free
# use to improve its products.

set -euo pipefail

fail() {
  echo "$1" >&2
  exit 1
}

[ $# -gt 0 ] || fail "Usage: scripts/read-with-ai.sh <page.html> [<page.html> ...]"

pages=()
for page in "$@"; do
  [ -f "$page" ] || fail "There is no file called $page"
  pages+=("$(cd -- "$(dirname -- "$page")" && pwd)/$(basename -- "$page")")
done
cd "$(dirname "$0")/.."

case "${AI_READER:-anthropic}" in
  anthropic) supplier=Anthropic key=ANTHROPIC_API_KEY ;;
  gemini) supplier=Google key=GEMINI_API_KEY ;;
  *) fail "AI_READER must be anthropic or gemini" ;;
esac
export AI_READER="${AI_READER:-anthropic}"
if [ -z "${!key:-}" ]; then
  [ -t 0 ] || fail "Set $key"
  read -rsp "$supplier key (not shown): " "${key?}"
  echo >&2
fi
export "${key?}"

# Gradle takes the pages as one line, so each is quoted.
quoted=""
for page in "${pages[@]}"; do
  case "$page" in *\"*) fail "The name of a file cannot have a quotation mark in it" ;; esac
  quoted+="\"$page\" "
done
./gradlew --quiet --console=plain readWithAi --args="$quoted"
