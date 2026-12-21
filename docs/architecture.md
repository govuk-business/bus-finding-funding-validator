# Architecture

What the funding validator is for, how it fits with the other services, and why it is built this way. The design of the whole is on Confluence: [Funding data: the parts we need and how data moves between them](https://gov-uk.atlassian.net/wiki/spaces/GDSBU/pages/6126501906).

## What it is for

The team is good at finding funding. The slow part is reading each site for the details that decide who can apply. The validator will do the first reading. A member of staff gives it the address of a page, and it prepares a draft of the scheme, with each value beside the text it came from. The person corrects the draft, then approves or rejects it.

```mermaid
flowchart LR
    staff([Staff]) --> admin["Funding admin<br/>staff website"]
    admin -- "asks for a check,<br/>reads the draft" --> validator["Funding validator<br/>this repository"]
    validator --> database[("Postgres<br/>the working database")]
    validator -. "fetches the page" .-> site["A funding provider's site"]
    validator -. "reads schemes and lists" .-> api["Funding data API"]
    admin -- "publishes what a person<br/>has approved" --> api
```

This is the intended shape. The service, and the part that fetches a page and keeps a copy, are built. Nothing asks for a check yet. Each part comes with a story under [FF-226](https://gov-uk.atlassian.net/browse/FF-226).

Two rules follow from the design:

- **The validator suggests and a person decides.** It never writes to the funding data API.
- **Unchecked data stays here.** Copies of pages, evidence and drafts are held in the working database, which no other service can read.

## What is built

| Part | What it is |
| ---- | ---------- |
| Language and framework | Java 25 and Spring Boot 4 |
| Database | PostgreSQL 18, changed by Flyway |
| Fetching pages | Apache HttpClient, with jsoup to read the markup and crawler-commons to read a site's rules |
| Specification | OpenAPI 3.1, produced from the code |
| Tests | JUnit, against a real Postgres database started by Testcontainers |
| Hosting | None yet. Container images are built and checked by GitHub Actions |

## How a request passes through

1. **The request log** (`config/RequestLogFilter`) gives the request an identifier, and writes one line when it ends.
2. **The filters** (`config/ResponseHeadersFilter`, `config/HttpsOnlyFilter`) add the headers every response has, and refuse plain HTTP when `HTTPS_ONLY` is on.
3. **Spring Security** (`config/ResourceServerConfiguration`) checks the token. Every path needs one unless it is in `OPEN_PATHS`. Any request that is not a read needs the write role, and is refused before its contents are read.
4. **The endpoint** states the role it needs with `@PreAuthorize`, and calls a service. There are none yet.
5. **Errors** are turned into responses by `resource/ApiExceptionHandler`. A refusal by a filter or by Spring Security is written by `config/ProblemWriter`.

## How a page is fetched

1. `service/PageFetchService` asks `page/PageReader` for a page. It is not in a transaction, because a page can take minutes.
2. `page/PageAddress` checks how the address is written.
3. The site's `robots.txt` is read, and the page is not fetched if it says not to.
4. `page/SiteClient` makes each request. `SitePace` keeps requests to one site apart, and `PublicAddressResolver` finds the network address to connect to and refuses any that is not public.
5. A redirect goes back to step 2.
6. `page/PageCopy` makes the copy, `ContactDetails` finds the email addresses and telephone numbers to take out of it, and `PersonNames` and `PageData` the names of people.
7. What came of it is saved to `page_fetches`, whether or not the page was read. `service/PageCopyRemover` removes old copies.

## Profiles

| Profile | What it changes | Used |
| ------- | --------------- | ---- |
| `dev` | Runs migrations at start-up, uses port 8081, connects to the local database without encryption, writes plain log lines | On a laptop |
| `test` | Runs migrations at start-up, for the tests | By the tests |
| `release` | Runs the migrations, serves nothing, and stops | In the release step |

## Decisions

| Decision | Why |
| -------- | --- |
| Java and Spring Boot, with the funding data API's structure | It is the team's choice for back-end services ([ADR-001](https://gov-uk.atlassian.net/wiki/spaces/GDSBU/pages/6109790217), [ADR-002](https://gov-uk.atlassian.net/wiki/spaces/GDSBU/pages/6110281729)). A developer who knows one can work on the other |
| Shared code copied from the funding data API, not made into a library | There are two services, and the token code goes when tokens come from a managed service on AWS. A library would be one more thing to release and keep in step |
| A service and database of its own, not part of the funding data API | It will fetch pages from outside sites and hold unchecked data. The API that Find funding relies on should do neither |
| The check for inside addresses is made in the connection's own address look-up | A check made before connecting can be got round: the name can lead somewhere else a moment later, or a redirect can lead inside. Java's own HTTP client does not allow this, so Apache's is used |
| A copy keeps the page's structure, not only its words | A label, a heading or a table cell says what a value is. Plain text would lose that, and later steps read only from the copy |
| People's names are found by what is around them, not by a list of names | A list finds common English names and misses others, and it damages the names of organisations such as a foundation named after a person. Labels, titles and contact details show a person whatever the name. Names in ordinary sentences are missed |
| No browser, and no scripts are run | It is simpler and safer. A page that has no text until its scripts run is recorded as one we cannot read yet |
| The time between requests is held in memory | There is one running copy of the validator. A second would need it to be in the database |
| CSRF protection is off | It protects a site that a browser signs in to with a cookie. This service has no cookies and no sessions, and a test checks that |

The design of the validator itself is being agreed in [FF-248](https://gov-uk.atlassian.net/browse/FF-248).
