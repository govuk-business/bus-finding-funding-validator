# Funding validator (bus-finding-funding-validator)

A service that will read a web page about a funding scheme, pick out the scheme's details and prepare a draft for a person to review in the [Funding admin](https://github.com/govuk-business/bus-finding-funding-admin). It suggests, and a person decides: it never changes the published list of schemes. It is owned by the GOV.UK Business team (code owners: `@govuk-business/govuk-business-finding-funding-dev`).

This is a prototype, and only the foundations are here so far: the service, its database, its token checks and its tests. It does nothing with funding pages yet. The work is Jira epic [FF-226](https://gov-uk.atlassian.net/browse/FF-226), and this first part is [FF-249](https://gov-uk.atlassian.net/browse/FF-249).

It is written in Java 25 and [Spring Boot](https://spring.io/projects/spring-boot), with the structure and conventions of the [funding data API](https://github.com/govuk-business/bus-finding-funding-api).

## Documentation

New to this repository? Start with [Getting started](docs/getting-started.md), then read the [Architecture](docs/architecture.md). Before you change the code, read the [guidelines](guidelines.md). The [runbook](docs/runbook.md) is for looking after the service when it is running.

This README is the reference for settings, commands and tokens. Links to `gov-uk.atlassian.net` are to the team's own Jira and Confluence, and need an account there.

## What it includes

| Path | Purpose |
| ---- | ------- |
| `/openapi.json` | The OpenAPI 3.1 specification, produced from the code. It has no endpoints in it yet |
| `/docs` | Documentation, using Swagger UI |
| `/` | Redirects to `/docs` |
| `/health` | Health check that returns status 200 with `"status":"UP"`, or status 503 if the database cannot be reached. `/health/liveness` and `/health/readiness` are also there for a platform that wants them |
| `/info` | The build number and commit the service was built from |
| `/robots.txt` | Stops search engines crawling the service |

- Any path not in the table needs a token, so a new endpoint cannot be left open by mistake.
- Errors use the [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem format.
- Every response sends an `X-Robots-Tag: noindex, nofollow` header, and a `Content-Security-Policy` header that allows nothing to load except on the documentation page.

## How the code is organised

| Folder or file | Purpose |
| -------------- | ------- |
| `src/main/java/.../resource` | The endpoints, and the class that turns errors into problem responses |
| `src/main/java/.../service` | The rules. Empty so far |
| `src/main/java/.../jpa` | The classes that map the database's tables, and in `jpa/repository` those that read and write them. Empty so far |
| `src/main/java/.../dto` | The published format of requests and responses |
| `src/main/java/.../constants` | Fixed lists, and the role names |
| `src/main/java/.../config` | Settings: token checking, response headers, the request log, the specification and the database address |
| `src/main/resources/application.yml` | Every setting, with the environment variable it comes from |
| `src/test` | The tests |
| `scripts/` | Make a key pair, show its fingerprint, issue a token, get a token for yourself |
| `http/` | Saved requests for IntelliJ's HTTP Client, which check their own answers |
| `Dockerfile`, `compose.yaml` | The container images, and a local database |

## Run it locally

Requires Java 25 and Docker. Nothing else needs installing: `./gradlew` fetches Gradle itself.

```sh
scripts/create-key.sh
docker compose up -d --wait
export TOKEN_PUBLIC_KEY="$(cat local/token-public.pem)"
export TOKEN_WRITE_KEYS="$(scripts/key-fingerprint.sh local/token-public.pem)"
./gradlew bootRun --args='--spring.profiles.active=dev'
```

Then go to http://localhost:8081/docs. `scripts/create-key.sh` is needed only the first time.

It is set up to run beside the other services on one laptop:

| Service | Port | Database port |
| ------- | ---- | ------------- |
| Funding data API | 8080 | 5433 |
| Funding validator | 8081 | 5434 |
| Find funding or the Funding admin | 3000, or another set with `PORT` | None |

To stop the database, run `docker compose stop`. To delete it and start again, run `docker compose down --volumes`.

## Tokens

A client sends a token with every request, in the `Authorization` header, as the word `Bearer` followed by the token. A token is a signed statement of who the client is, what it may do and when the token expires (a JSON Web Token). We issue tokens ourselves for now, in the same way as for the funding data API: see [application ADR-004](https://gov-uk.atlassian.net/wiki/spaces/GDSBU/pages/6110347265). The validator holds only public keys, so it can check a token but cannot issue one.

It has its own key pairs, and its tokens say they are for `funding-validator`. A token for the funding data API is refused here, and one for the validator is refused there.

The validator refuses a token, with status 401, unless it is signed with one of our private keys, has an expiry time that has not passed, and was issued by us for this service. A valid token without the role an endpoint needs gets status 403.

| Role | What it allows |
| ---- | -------------- |
| `FUNDING_VALIDATOR__RO` | Reading |
| `FUNDING_VALIDATOR__RW` | Reading and changing. Every request that is not a read needs it |

### The write role

The role is written into a token by whoever signs it, so the validator accepts the write role only from a key that is allowed to carry it. `TOKEN_WRITE_KEYS` lists those keys by fingerprint. With none on the list, no token can change anything. A token that carries the role and is signed with any other key is refused altogether, and the attempt is logged. This follows decision 10 of [application ADR-008](https://gov-uk.atlassian.net/wiki/spaces/GDSBU/pages/6125355052).

There is no setting that turns this off. On a laptop, put your local key on the list, as [Run it locally](#run-it-locally) does.

### Get a token

For yourself, on a laptop:

```sh
scripts/local-token.sh            # can read
scripts/local-token.sh --write    # can also change things
```

It lasts a day, and is also saved for the requests in the [http folder](http/README.md).

For another service on a laptop, such as the Funding admin:

```sh
scripts/issue-token.sh --client funding-admin --role FUNDING_VALIDATOR__RW --days 1
```

Treat a token as a password. It cannot be withdrawn before it expires, other than by removing the public key that checks it.

## Settings

All settings are environment variables. `src/main/resources/application.yml` lists them in one place.

| Environment variable | Purpose |
| -------------------- | ------- |
| `TOKEN_PUBLIC_KEY` | The public keys tokens are checked with: the contents of one or more `token-public.pem` files, one after another. The validator does not start without one, or if anything in the setting is not a public key |
| `TOKEN_WRITE_KEYS` | The fingerprints of the public keys that can carry [the write role](#the-write-role), with commas or spaces between them. Each must be the fingerprint of a key in `TOKEN_PUBLIC_KEY`, or the validator does not start |
| `TOKEN_ISSUER`, `TOKEN_AUDIENCE` | Who issues the tokens and who they are for. They are `govuk-business` and `funding-validator` unless set |
| `DATABASE_URL` | The database, in the form Heroku provides: `postgres://user:password@host:port/name` |
| `DATABASE_HOST`, `DATABASE_PORT`, `DATABASE_NAME`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | The database, as separate settings. Not needed when `DATABASE_URL` is set. Unset, they are the local database in `compose.yaml` |
| `DATABASE_SSL_MODE` | `require` unless set, so the connection to the database is encrypted. The local database uses `disable` |
| `DATABASE_POOL_SIZE` | The most connections to the database at once. 5 unless set |
| `PORT` | The port to listen on. 8080 unless set, or 8081 with the `dev` profile |
| `HTTPS_ONLY` | `true` refuses plain HTTP requests with status 403. Set it wherever the service is hosted |
| `LOG_FORMAT` | The format logs are written in: `ecs` unless set. See [Logs](#logs) |
| `BUILD_NUMBER`, `GIT_REF`, `GIT_BRANCH` | What the service was built from, shown at `/info`. The container image sets them |

## Run it in Docker

To build the service as a container image and run it with its database (requires only Docker):

```sh
scripts/create-key.sh
export TOKEN_PUBLIC_KEY="$(cat local/token-public.pem)"
export TOKEN_WRITE_KEYS="$(scripts/key-fingerprint.sh local/token-public.pem)"
docker compose --profile app up --build
```

Then go to http://localhost:8081/docs. A one-off container first runs the release step, which brings the database up to date, and the service starts only if that succeeds. To stop it, run `docker compose --profile app down`.

There are two images, built from the same files: `web` is the service, and `release` runs the release step and stops. They hold only the Java runtime and the service, and run as a user that cannot change their files.

## Checks

| Command | What it does |
| ------- | ------------ |
| `./gradlew spotlessCheck` | Checks the code style. `./gradlew spotlessApply` formats the code to match |
| `./gradlew test` | Runs the tests. They need Docker running, because they start their own Postgres database |
| `./gradlew build` | Checks the style, compiles, runs the tests and builds `build/libs/app.jar` |

GitHub Actions runs these on every pull request and on each change to `main`. It also builds the images, starts the service and checks that it accepts a token and refuses a request without one.

## Database

The validator has a database of its own, which no other service reads or writes. It has no tables yet. They are added by [Flyway](https://documentation.red-gate.com/fd) migrations in `src/main/resources/db/migration`, a folder that comes with the first of them.

Migrations run in the release step, not when the service starts. With the `dev` profile they run at start-up.

## Logs

The validator writes its logs to standard output as JSON, one object to a line, in the [Elastic Common Schema](https://www.elastic.co/guide/en/ecs/current/index.html), as [application ADR-007](https://gov-uk.atlassian.net/wiki/spaces/GDSBU/pages/6119489543) sets out. With the `dev` profile it writes plain lines. It writes one line for each request:

| Field | What it holds |
| ----- | ------------- |
| `http.request.id` | The request's identifier, also on every other line logged during the request. Taken from the `X-Request-Id` header, or made up if there is none, and sent back in the same header |
| `http.request.method`, `url.path` | What was asked for |
| `labels.query_parts_left_out` | How many parts the query string had, if any. Their text is never logged |
| `http.response.status_code` | The status it answered with |
| `event.duration` | How long it took, in nanoseconds |
| `user.name`, `token.id` | The client the token was issued to, and the token's own identifier, when the token was valid |

It never logs a token, what was sent, or the caller's IP address. Health checks that pass are not logged.

## Deployment

It is not deployed anywhere yet. Hosting is one of the decisions in [FF-248](https://gov-uk.atlassian.net/browse/FF-248).

## Acknowledgements

The structure, conventions and several tests follow the Ministry of Justice's open source HMPPS services, mainly [hmpps-incident-reporting-api](https://github.com/ministryofjustice/hmpps-incident-reporting-api), which is MIT licensed, Crown Copyright (Ministry of Justice). Files adapted from them say so at the top.

## Licence

[MIT](LICENCE), Crown Copyright (Government Digital Service).
