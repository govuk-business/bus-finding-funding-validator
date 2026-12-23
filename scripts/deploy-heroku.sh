#!/usr/bin/env bash
#
# Deploys the current commit to Heroku as container images, using Heroku's
# container registry and Platform API:
#
#   1. builds the web and release images from the Dockerfile, for x86_64,
#      which is the only kind Heroku runs
#   2. pushes them to Heroku's container registry
#   3. releases them. Heroku first runs the release image, which brings the
#      database up to date. If that fails, Heroku keeps the live release
#   4. checks the new release starts, stays up, answers /health, and shows
#      the commit that was deployed at /info
#
# If the new release fails the checks in step 4, the app is rolled back to
# the release that was live before. A rollback does not undo a database
# migration, which is why a migration must work with the code that was live
# before it (see "Changing the database" in guidelines.md).
#
# Needs:
#   HEROKU_API_KEY   an API key allowed to deploy the app
#   HEROKU_APP_NAME  the Heroku app to deploy to
#   BUILD_NUMBER     the build number, shown at /info
#   GIT_BRANCH       the branch, shown at /info
#
# When run by GitHub Actions, it gives the address of the
# validator's documentation as the step's "url" output.
#
# Uses git, docker with buildx, curl and jq, which are all on GitHub's
# Ubuntu runners.

set -euo pipefail

: "${HEROKU_API_KEY:?HEROKU_API_KEY is not set}"
: "${HEROKU_APP_NAME:?HEROKU_APP_NAME is not set}"
: "${BUILD_NUMBER:?BUILD_NUMBER is not set}"
: "${GIT_BRANCH:?GIT_BRANCH is not set}"
api="${HEROKU_API_URL:-https://api.heroku.com}"
app_api="$api/apps/$HEROKU_APP_NAME"
registry="registry.heroku.com"

# Heroku stops a web dyno that has not started serving within 60 seconds.
boot_timeout_seconds=60

fail() {
  echo "::error::$1"
  exit 1
}

heroku_api() {
  curl --fail-with-body --silent --show-error \
    --header "Accept: application/vnd.heroku+json; version=3" \
    --header @"$work/heroku-header" \
    "$@"
}

# Puts the release that was live before this deploy back. Only used once the
# new release is live: a failed build or release step never replaces it.
#
# A rollback also puts back that release's settings. So if anyone has made a
# later release since this deploy's, for example by changing a setting, the
# rollback is not done, because it would undo their change.
roll_back() {
  if [ -z "$previous_release" ]; then
    echo "::warning::There is no earlier release to roll back to."
    return 0
  fi
  local latest
  latest="$(heroku_api --header "Range: version ..; order=desc,max=1" "$app_api/releases" | jq -c 'first')"
  if [ "$(jq -r '.version' <<<"$latest")" != "$release_version" ]; then
    echo "::warning::Not rolled back: release v$(jq -r '.version' <<<"$latest") (\"$(jq -r '.description' <<<"$latest")\") was made after this deploy's release v$release_version, and a rollback would undo it. Check the app, and roll back by hand if needed: heroku releases -a $HEROKU_APP_NAME"
    return 0
  fi
  echo "Rolling back to release $previous_release"
  heroku_api --request POST --header "Content-Type: application/json" \
    --data "$(jq -n --arg release "$previous_release" '{release: $release}')" \
    "$app_api/releases" >/dev/null ||
    echo "::warning::The rollback failed. Roll back by hand with: heroku rollback -a $HEROKU_APP_NAME"
}

fail_and_roll_back() {
  roll_back
  fail "$1"
}

GIT_REF="$(git rev-parse HEAD)"
work="$(mktemp -d)"
builder="heroku-deploy-$$"

clean_up() {
  docker buildx rm "$builder" >/dev/null 2>&1 || true
  docker logout "$registry" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap clean_up EXIT

# The key is held in a file only this user can read, not put on a command
# line, which other users of a computer can see.
(umask 077 && printf 'Authorization: Bearer %s\n' "$HEROKU_API_KEY" > "$work/heroku-header")

app="$(heroku_api "$app_api")"
web_url="$(jq -r '.web_url' <<<"$app")"
web_url="${web_url%/}"
[ -z "${GITHUB_OUTPUT:-}" ] || echo "url=$web_url/docs" >> "$GITHUB_OUTPUT"

stack="$(jq -r '.build_stack.name' <<<"$app")"
[ "$stack" = container ] ||
  fail "The Heroku app $HEROKU_APP_NAME uses the $stack stack, so it cannot run container images. Change it once with: heroku stack:set container -a $HEROKU_APP_NAME"

# The release that is live now, so a bad deploy can be undone. Also the version
# of the latest release, live or not, so the new release can be told apart
# from it: one that failed its release step is later than the live one.
releases="$(heroku_api --header "Range: version ..; order=desc,max=10" "$app_api/releases")"
previous_release="$(jq -r '[.[] | select(.current)] | first | .id // empty' <<<"$releases")"
previous_version="$(jq -r 'first | .version // 0' <<<"$releases")"

echo "Logging in to Heroku's container registry"
printf '%s' "$HEROKU_API_KEY" | docker login "$registry" --username _ --password-stdin >/dev/null

# Heroku takes a single image in Docker's own format, so the build adds no
# build records to it and does not use the newer OCI format. That needs
# buildx's container builder, which only this script uses.
docker buildx create --name "$builder" --driver docker-container --bootstrap >/dev/null

# Builds one of the Dockerfile's final images and pushes it. The second
# image reuses the build stage of the first.
build_and_push() {
  local target="$1"
  echo "::group::Building and pushing the $target image"
  docker buildx build --builder "$builder" \
    --platform linux/amd64 \
    --target "$target" \
    --build-arg "BUILD_NUMBER=$BUILD_NUMBER" \
    --build-arg "GIT_REF=$GIT_REF" \
    --build-arg "GIT_BRANCH=$GIT_BRANCH" \
    --provenance=false --sbom=false \
    --output "type=registry,name=$registry/$HEROKU_APP_NAME/$target,oci-mediatypes=false" \
    --metadata-file "$work/$target.json" \
    .
  echo "::endgroup::"
}

# Prints the identifier of an image that was pushed, which is what Heroku is
# told to release.
pushed_image() {
  jq -r '."containerimage.config.digest" // empty' "$work/$1.json"
}

build_and_push web
build_and_push release
web_image="$(pushed_image web)"
release_image="$(pushed_image release)"
[[ "$web_image" == sha256:* && "$release_image" == sha256:* ]] ||
  fail "Could not read the identifiers of the images that were pushed"

echo "Releasing $GIT_REF"
updates="$(jq -n --arg web "$web_image" --arg release "$release_image" \
  '{updates: [{type: "web", docker_image: $web}, {type: "release", docker_image: $release}]}')"
curl --fail-with-body --silent --show-error --request PATCH \
  --header "Accept: application/vnd.heroku+json; version=3.docker-releases" \
  --header @"$work/heroku-header" \
  --header "Content-Type: application/json" \
  --data "$updates" "$app_api/formation" >/dev/null

# Prints the newest release, if it is newer than the latest one before this deploy.
new_release() {
  heroku_api --header "Range: version ..; order=desc,max=1" "$app_api/releases" |
    jq -c --argjson previous "$previous_version" 'first | select(.version > $previous)'
}

release=""
for _ in $(seq 1 6); do
  release="$(new_release)"
  [ -n "$release" ] && break
  sleep 5
done
[ -n "$release" ] || fail "Heroku did not create a new release."
release_id="$(jq -r '.id' <<<"$release")"
release_version="$(jq -r '.version' <<<"$release")"
echo "Release v$release_version created. Waiting for the release step."

# The release step brings the database up to date before the new release
# goes live. If it fails, Heroku keeps the live release, so there is nothing
# to roll back.
release_status=pending
for _ in $(seq 1 30); do
  release="$(heroku_api "$app_api/releases/$release_id")"
  release_status="$(jq -r '.status' <<<"$release")"
  [ "$release_status" != pending ] && break
  sleep 10
done

release_log_url="$(jq -r '.output_stream_url // empty' <<<"$release")"
if [ -n "$release_log_url" ]; then
  echo "::group::Release step log"
  curl --silent --show-error --max-time 120 "$release_log_url" || true
  echo "::endgroup::"
fi

case "$release_status" in
  succeeded) ;;
  failed) fail "The release step failed, so the new release was not put live. See the release step log above." ;;
  pending) fail "Timed out waiting for the release step to finish." ;;
  *) fail "Unexpected Heroku release status: $release_status" ;;
esac

echo "Release step succeeded. Waiting for the new release to start."

# Prints how many web dynos are on the new release, or a later one, in the
# given state. A later release is one made during the deploy, for example by
# changing a setting, which runs the same images with the new setting. The
# check of /info below still makes sure the images are this deploy's.
count_web_dynos() {
  heroku_api "$app_api/dynos" | jq --argjson version "$release_version" --arg state "$1" \
    '[.[] | select(.type == "web" and .release.version >= $version)] | map(select(.state == $state)) | length'
}

started=false
for _ in $(seq 1 18); do
  if [ "$(count_web_dynos up)" -gt 0 ]; then
    started=true
    break
  fi
  sleep 10
done
[ "$started" = true ] || fail_and_roll_back "The new release did not start within 3 minutes."

# A web dyno that never starts serving is stopped after the boot timeout,
# so check it is still up once that has passed.
sleep "$boot_timeout_seconds"
[ "$(count_web_dynos crashed)" -eq 0 ] || fail_and_roll_back "The new release crashed after starting. Check the Heroku logs."
[ "$(count_web_dynos up)" -gt 0 ] || fail_and_roll_back "The new release is not running. Check the Heroku logs."

# A running dyno does not prove the validator answers requests, or that the answer
# comes from the new release, so ask for /health and /info.
healthy=false
for _ in $(seq 1 6); do
  if curl --fail --silent --max-time 10 "$web_url/health" | jq -e '.status == "UP"' >/dev/null 2>&1 &&
    curl --fail --silent --max-time 10 "$web_url/info" | jq -e --arg ref "$GIT_REF" '.app."git-ref" == $ref' >/dev/null 2>&1; then
    healthy=true
    break
  fi
  sleep 5
done
[ "$healthy" = true ] ||
  fail_and_roll_back "The new release is running, but $web_url/health did not return status UP, or $web_url/info did not show commit $GIT_REF."

echo "Deployed $GIT_REF to $HEROKU_APP_NAME"
