# Getting started

This takes you from a new laptop to the validator running locally with its tests passing. If you already run the [funding data API](https://github.com/govuk-business/bus-finding-funding-api), you have everything you need.

## 1. What you need

| You need | How to check |
| -------- | ------------ |
| Java 25. On a Mac: `brew install --cask temurin@25` | `java -version` shows 25 |
| Docker, running | `docker info` gives no error |
| `jq`, for `scripts/local-token.sh` | `jq --version` |

Commits must be signed. See [GitHub's guide to signing commits](https://docs.github.com/en/authentication/managing-commit-signature-verification/signing-commits).

## 2. Build it

```sh
git clone git@github.com:govuk-business/bus-finding-funding-validator.git
cd bus-finding-funding-validator
./gradlew build
```

This checks the code style, compiles, and runs the tests, which start their own Postgres database in Docker. It ends with `BUILD SUCCESSFUL`.

## 3. Run it

```sh
# A Postgres database in Docker, on port 5434
docker compose up -d --wait

# A key pair for your laptop, written to the local/ folder, which is never committed
scripts/create-key.sh

# The validator, on port 8081
export TOKEN_PUBLIC_KEY="$(cat local/token-public.pem)"
export TOKEN_WRITE_KEYS="$(scripts/key-fingerprint.sh local/token-public.pem)"
./gradlew bootRun --args='--spring.profiles.active=dev'
```

It is ready when it prints `Started FundingValidator`.

## 4. Call it

Check that it is healthy and that it knows your token. In a second terminal, in the same folder:

| Request | What you should see |
| ------- | ------------------- |
| `curl http://localhost:8081/health` | `"status":"UP"` |
| `curl http://localhost:8081/v1/no-such-path` | Status 401, "Token required" |
| `curl -H "Authorization: Bearer $(scripts/local-token.sh)" http://localhost:8081/v1/no-such-path` | Status 404, "Not found": the token was accepted |

Then ask it to check a page, with the example in the [README](../README.md#checks), and see how it got on:

```sh
curl -H "Authorization: Bearer $(scripts/local-token.sh)" http://localhost:8081/v1/checks/by-draft
```

The check ends with `fetching-not-set-up`, unless you started the validator with `SITE_CONTACT` set to an address where the owner of a site can reach you. Only do that to read a real page, and choose the page with care: it is someone else's site. It then ends with `funding-data-not-set-up`, unless the funding data API is running too: see the [README](../README.md#run-it-locally).

The documentation page is at http://localhost:8081/docs.

## When something goes wrong

| What you see | What to do |
| ------------ | ---------- |
| Tests fail with `Could not find a valid Docker environment` | Start Docker and run the build again |
| It stops as it starts with `TOKEN_PUBLIC_KEY is not set` | Run the `export` lines in this terminal, then start it again |
| Every request gets status 401, "Token not recognised" | It was started with a different key, or the token has expired. Restart it after the `export` lines, and get a new token |
| The build fails at `spotlessJavaCheck` | Run `./gradlew spotlessApply` |

Next, read [Architecture](architecture.md) and the [guidelines](../guidelines.md).
