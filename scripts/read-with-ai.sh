#!/usr/bin/env bash
#
# Asks a real AI model to read pages from files, and prints what stands once
# the validator's code has checked it, with the cost.
#
#   scripts/read-with-ai.sh test-set/made-up/total-and-share.html
#   scripts/read-with-ai.sh test-set/made-up/*.html
#
# For one of the made-up pages it prints the right answer as well. Each file is
# HTML: a made-up page, or a copy the validator kept. This sends the words of
# the page to Anthropic, and costs money: a few US cents a page at most. It
# does not count towards the validator's monthly limit, so set a limit on the
# account that the key belongs to.
#
# It asks for the key, and does not show it, unless ANTHROPIC_API_KEY is set.
# ANTHROPIC_MODEL chooses the model.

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

if [ -z "${ANTHROPIC_API_KEY:-}" ]; then
  [ -t 0 ] || fail "Set ANTHROPIC_API_KEY"
  read -rsp "Anthropic key (not shown): " ANTHROPIC_API_KEY
  echo >&2
fi
export ANTHROPIC_API_KEY

# Gradle takes the pages as one line, so each is quoted.
quoted=""
for page in "${pages[@]}"; do
  case "$page" in *\"*) fail "The name of a file cannot have a quotation mark in it" ;; esac
  quoted+="\"$page\" "
done
./gradlew --quiet --console=plain readWithAi --args="$quoted"
