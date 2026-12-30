# Guidelines for developers

The conventions to follow when changing the funding validator. They are those of the [funding data API](https://github.com/govuk-business/bus-finding-funding-api/blob/main/guidelines.md), which took them from the Ministry of Justice's HMPPS services. If you know that API, only [What is different here](#what-is-different-here) is new.

## Layers

A request passes through three layers, each in its own package under `uk.gov.business.fundingvalidator`:

| Package | What belongs there |
| ------- | ------------------ |
| `resource` | Endpoints. Read the request, call a service, return the response. No rules, no database |
| `service` | The rules. Marked `@Transactional(readOnly = true)`, with `@Transactional` on any method that changes data |
| `jpa` | The classes that map the database's tables. `jpa/repository` holds those that read and write them |

Alongside them, `page` reads pages from outside sites. It knows nothing of the database, and every connection to an outside site is made through its `SiteClient`. `reading` picks out a scheme's details from the copy of a page, and uses neither the network nor the database. `dto` holds the published format of requests and responses, `constants` the fixed lists and role names, and `config` the Spring configuration.

## Adding an endpoint

1. Give it an access rule: `@PreAuthorize("hasRole('...')")`, using a role from `constants/Roles.java`. `ResourceSecurityTest` fails the build if an endpoint has none.
2. Describe it for the specification: `@Operation` with a summary, the role it needs and every response, including the errors. Add `@SecurityRequirement(name = OpenApiConfiguration.TOKEN_SECURITY_SCHEME)`. `OpenApiDocsTest` checks for it.
3. Do not build error responses in the endpoint. Throw an exception that is a subclass of `ApiException`, and add it to the list that class permits. The build then fails until `ApiExceptionHandler` says which response it gets.
4. Test it over HTTP in a class that extends `IntegrationTestBase`, in three nested groups, as `CheckResourceTest` does: security (start with `assertSecured`), validation, and the working cases.

## Changing the database

- Add a Flyway file to `src/main/resources/db/migration`, named `V<next number>__<what_it_does>.sql`. Never change one that has been merged.
- A migration must still work with the code that was live before it. Add tables and columns rather than renaming or removing them.
- Never let Hibernate change the database. `ddl-auto` is `none`.

## Tests

- The tests need Docker, because they start a real Postgres database.
- `TestOnlyResource` is an endpoint that exists only in the tests. It is for checking what every endpoint relies on, such as tokens and headers. Test a real endpoint through the endpoint itself.
- The tests never call a real site. `StandInSite` is a website on your own machine that stands in for one.
- `JwtAuthorisationHelper` signs tokens. To check a token is refused, change one thing about a good one, for example `token().issuer("someone-else").sign()`.

## Code style

- Run `./gradlew spotlessApply` before you commit.
- The compiler's warnings fail the build. Fix the cause.
- A value is never null unless it is marked `@Nullable`.
- Comments say why, in plain English, for the next developer.

## Tokens, secrets and personal data

- The validator holds only public keys. A private key is never in the repository.
- Never log a token, what was sent in a request, or anything about a person.
- A copy of a page can still have people's names in it. `PersonNames` finds only those the page labels. If a site shows names in another regular way, add that to `PersonNames` with a test. Use made-up names in tests, from more than one culture.
- Do not add a setting, a profile or a test shortcut that turns the token check or the write key check off.

## What is different here

- **It has its own key pairs, token audience and roles.** Nothing is shared with the funding data API.
- **It reads pages written by other people.** Never connect to an outside address in any other way than through `SiteClient`, and never relax `PublicAddressResolver` for a test or a laptop. Never show a copy of a page to a person as a web page: it came from outside.
- **It never guesses a value.** If words could mean two things, mark the value unclear and keep the words. Never have code decide a data item that needs judgement: leaving one out of a scheme means that it is open to all.
- **People are known by a short reference, never an email address.** Take it from the `X-Requested-By` header, with `RequestedBy`.
- **Never hold a transaction open while fetching a page.** It can take minutes, and there are few database connections.
- **Its database is private.** No other service reads or writes it, so its tables can change without anyone else's agreement.
- **It never adds or changes a scheme in the funding data API.** All it records there is that a scheme's page has not changed. If a page has changed, it only proposes a change for a person to decide about. The Funding admin publishes a scheme once a person has approved it.

## Commits and pull requests

- Every branch name, commit message and pull request title starts with its Jira key, for example `FF-249: Set up the funding validator`.
- Commits must be signed. Changes go through a pull request.
