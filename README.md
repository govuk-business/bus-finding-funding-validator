# Funding validator (bus-finding-funding-validator)

A service that reads a web page about a funding scheme, picks out the scheme's details and prepares a draft for a person to review in the [Funding admin](https://github.com/govuk-business/bus-finding-funding-admin). It suggests, and a person decides: it never changes the published list of schemes. It is owned by the GOV.UK Business team (code owners: `@govuk-business/govuk-business-finding-funding-dev`).

This is a prototype. It takes [requests to check a page](#checks). In the background it [fetches the page and keeps a copy](#fetching-a-page), [reads the scheme's details from the copy](#reading-a-schemes-details) by code, and [builds a draft](#drafts) in the funding data API's format, with each value beside the text it came from. More pages can be added to the same draft. It does not use AI yet. Staff use it through the Funding admin. The work is Jira epic [FF-226](https://gov-uk.atlassian.net/browse/FF-226).

It is written in Java 25 and [Spring Boot](https://spring.io/projects/spring-boot), with the structure and conventions of the [funding data API](https://github.com/govuk-business/bus-finding-funding-api).

## Documentation

New to this repository? Start with [Getting started](docs/getting-started.md), then read the [Architecture](docs/architecture.md). Before you change the code, read the [guidelines](guidelines.md). The [runbook](docs/runbook.md) is for looking after the service when it is running.

This README is the reference for settings, commands and tokens. Links to `gov-uk.atlassian.net` are to the team's own Jira and Confluence, and need an account there.

## What it includes

| Path | Purpose |
| ---- | ------- |
| `/openapi.json` | The OpenAPI 3.1 specification, produced from the code |
| `/v1/checks` | Ask for a page to be checked, and see how checks are getting on. See [Checks](#checks) |
| `/v1/drafts` | See the draft scheme built from the pages that were read. See [Drafts](#drafts) |
| `/v1/proposed-changes` | See the changes to published schemes that wait for a person, and record what they decide. See [Proposed changes](#proposed-changes) |
| `/docs` | Documentation, using Swagger UI |
| `/` | Redirects to `/docs` |
| `/health` | Health check that returns status 200 with `"status":"UP"`, or status 503 if the database cannot be reached. `/health/liveness` and `/health/readiness` are also there for a platform that wants them |
| `/info` | The build number and commit the service was built from |
| `/robots.txt` | Stops search engines crawling the service |

- `/v1/checks`, `/v1/drafts` and `/v1/proposed-changes` need a token. So does any path not in the table, so a new endpoint cannot be left open by mistake. The others in the table need none.
- Errors use the [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem format.
- Every response sends an `X-Robots-Tag: noindex, nofollow` header, and a `Content-Security-Policy` header that allows nothing to load except on the documentation page.

## How the code is organised

| Folder or file | Purpose |
| -------------- | ------- |
| `src/main/java/.../resource` | The endpoints, and the class that turns errors into problem responses |
| `src/main/java/.../service` | The rules: taking requests for checks, doing them in the background, fetching a page and recording what came of it, asking the AI reader about a page and keeping its reply, building drafts, proposing changes to published schemes, recording decisions, and removing old copies |
| `src/main/java/.../page` | Reads a page from an outside site, safely and politely, and makes the copy that is kept |
| `src/main/java/.../reading` | Picks out a scheme's details from the copy of a page, by code |
| `src/main/java/.../aireading` | The [AI reader](#the-ai-reader): a second reader that suggests values for a person to check, the set format of its reply, and the checks that code makes on every reply. It is switched off unless a setting says otherwise |
| `src/main/java/.../draft` | Puts what was read from a draft's pages into the funding data API's format, and weighs it up |
| `src/main/java/.../change` | Works out what a change to a scheme's page could mean for the scheme as it is published |
| `src/main/java/.../fundingdata` | Reads the funding data API's specification and its lists of areas and sectors, which a draft is checked against |
| `src/main/java/.../jpa` | The classes that map the database's tables, and in `jpa/repository` those that read and write them |
| `src/main/java/.../dto` | The published format of requests and responses |
| `src/main/java/.../constants` | Fixed lists, and the role names |
| `src/main/java/.../config` | Settings: token checking, response headers, the request log, the specification and the database address |
| `src/main/resources/application.yml` | Every setting, with the environment variable it comes from |
| `src/test` | The tests |
| `test-set/` | What the [AI reader](#the-ai-reader) is to be measured against: the published schemes, and made-up pages with their right answers. See its [README](test-set/README.md) |
| `scripts/` | Send a page to an AI model by hand, make a key pair, show its fingerprint, issue a token, get a token for yourself, deploy to Heroku, give the Funding admin its token there |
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

To see what the [AI reader](#the-ai-reader) adds to a draft, start the validator with `AI_READER=made-up`. It calls nothing.

To build drafts, run the funding data API too, and start the validator with `FUNDING_DATA_API_ADDRESS=http://localhost:8080` and `FUNDING_DATA_API_TOKEN` set to a token from the API's own `scripts/local-token.sh`, which has its read role. That is enough for drafts. To record that a page has not changed, it needs the role in [Settings](#settings) instead. Without them, each check ends with `funding-data-not-set-up`.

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

### Issue the Funding admin's token on Heroku

On Heroku the Funding admin's token is issued by a workflow, so that nobody sees the token or the private key it is signed with. The Funding admin is the only client.

1. In GitHub, go to **Actions > Issue the Funding admin's token > Run workflow**, and leave the branch as `main`.
2. Choose how many days the token lasts.
3. Another member of the team approves the run.

The workflow signs a token with the write role and checks that the validator accepts it. It then sets the token and the validator's address on the Funding admin in one go, and Heroku restarts the Funding admin. If the validator refuses the token, nothing is changed. The summary of the run gives the date the token expires. Issue the next one before then.

[Setting it up](#setting-it-up) has the steps to do once. No developer's key is ever added to the validator on Heroku, so its API can be called there only by the Funding admin.

## Checks

A check is one page that a member of staff has asked for. The Funding admin asks for it, and the validator does the work in the background.

| Request | Role | What it does |
| ------- | ---- | ------------ |
| `POST /v1/checks` | `FUNDING_VALIDATOR__RW` | Asks for a page to be checked. Answers at once with status 202 and the check |
| `GET /v1/checks/{id}` | `FUNDING_VALIDATOR__RO` | One check, and how it is getting on |
| `GET /v1/checks/by-draft` | `FUNDING_VALIDATOR__RO` | The checks, with those for one draft together, 25 groups to a page. `page` says which page, from 1, and `search` finds part of an address or of a scheme's name |
| `DELETE /v1/checks/{id}` | `FUNDING_VALIDATOR__RW` | [Deletes](#deleting) a check whose page could not be read |

For example, on a laptop:

```sh
curl --request POST http://localhost:8081/v1/checks \
  --header "Authorization: Bearer $(scripts/local-token.sh --write)" \
  --header "X-Requested-By: team-1" --json '{"address": "https://www.example.org/"}'
```

- **Who asked** goes in the `X-Requested-By` header. It is the short reference the person has in the Funding admin's list of staff, never their email address. We are not approved to hold staff email addresses outside our own AWS account, so anything but a short reference is refused, by the database as well.
- **The address** must be a secure web address. Any other is refused at once, with a reason that can be shown to the person. Where it leads is checked when the page is fetched.
- **The same address** is not checked twice at once. If it is already waiting or being checked, the answer is that check, with status 200.
- **The draft.** Once the page is read, it starts a new draft. To add it to a draft instead, such as a scheme's page on who can apply, send the draft's ID as `draftId`. See [Drafts](#drafts).
- **The list** has one group for each draft, with every check for it in the order they were asked for, and one for each check that has no draft. It is for a page that shows one row for each scheme. The group last asked for a check is first. Each group, and each check in it, has the scheme's name as `schemeName`, once there is one: what a person gave, or else the first name read from the pages. A group can have a check that could not be read, and a later one of the same address that could.
- **Search and pages** work on groups. `GET /v1/checks/by-draft?search=growth&page=2` is the second page of the groups with "growth" in any of their addresses or in the name of their scheme. Capital and small letters are the same. A group is found whole, and is never split between two pages. The list gives the total number of groups and of pages.
- **One person** can ask for 30 checks in an hour. After that the answer is status 429, and `Retry-After` says how long to wait.

| State | What it means |
| ----- | ------------- |
| `waiting` | It has not been started, or it will be tried again |
| `being-checked` | The page is being fetched |
| `ready-for-review` | The page has been read, and the draft built. `draftId` says which draft, and `draftState` [where it has got to](#drafts), such as `rejected`. The check stays `ready-for-review` once a person has decided |
| `could-not-be-checked` | It has ended without the page being read. `reason` says why |

The reason is one of the [outcomes of fetching a page](#fetching-a-page), or one of these:

| Reason | What it means |
| ------ | ------------- |
| `fetching-not-set-up` | `SITE_CONTACT` is not set, so no page is fetched |
| `interrupted` | The check was started five times without ending, because the validator kept stopping |
| `funding-data-not-set-up` | `FUNDING_DATA_API_ADDRESS` or `FUNDING_DATA_API_TOKEN` is not set, so no draft can be built |
| `funding-data-not-available` | The funding data API could not be read, so the draft could not be built |
| `validator-failed` | There was an error in the validator. Its log has the details |

Checks are done one after another, so no site is read for two at once. After `timed-out`, `site-failed`, `funding-data-not-available` or `validator-failed`, a page is tried again a minute later, and again five minutes after that. After any other reason it is not, because the answer would be the same. A check that was under way when the validator stopped is started again, four minutes after it was last started. That counts as one of its tries.

## Fetching a page

`PageFetchService` fetches one page and records what came of it. It is careful in four ways.

**Where it will connect.** Only secure web addresses on the public internet. An address that leads to our own network, to the machine itself or to a cloud provider's own services is refused. The check is made on the network address that is then connected to, for every request, so a redirect or a change to where a name leads cannot get round it.

**How it treats a site.** It follows the site's rules for automated reading (`robots.txt`), by the name `GOVUK-Business-Funding-Validator`. If the site cannot say what its rules are, the page is not read. It makes at most one request a second to a site, or fewer if the rules ask for that. It says who we are, with `SITE_CONTACT`.

**How much it will take.** Up to 3 megabytes, 20 seconds for each request, and two minutes for a page altogether. It follows up to five redirects. A site that fails or takes too long is tried once more.

**What it keeps.** The text of the page, with its headings, lists, tables, labels and links, and any data the page marks up for machines. Later steps need those to tell what each part of the text is. Scripts, styles, images and form fields are taken out, and so are email addresses and telephone numbers. People's names are taken out where the page shows that a name is a person's: after a label such as "Key contact" or a title such as "Dr", beside a contact detail, and in the data that says who wrote the page. A name in an ordinary sentence is not taken out, because code cannot tell it from the name of a scheme or a place. So a copy can still have some people's names in it, and must be treated as holding personal data. The copy of one of a draft's pages is kept, whether or not the draft has been approved or rejected, so that the draft can always be built again. How long to keep it is still to be agreed. Any other copy is removed after 90 days. A fingerprint of the text stays, to tell whether the page has changed.

A page that cannot be read is a result to record, not an error:

| Outcome | What it means |
| ------- | ------------- |
| `read` | The page was read and a copy kept |
| `address-not-allowed` | Not a secure web address on the public internet, or a redirect led to one that is not |
| `forbidden-by-site` | The site's rules say not to read the page, or ask for more than 30 seconds between requests |
| `not-found` | There is no such page or no such site |
| `refused` | The site would not give us the page |
| `timed-out` | It took too long |
| `site-failed` | The site could not be reached, or answered with an error |
| `too-large` | The page is over the limit, or its copy would be over twice the limit |
| `not-readable` | Not a web page, such as a PDF, or a page with no text until its scripts run |
| `too-many-redirects` | More than five |

## Reading the pages of published schemes

The validator can go through the pages of the published schemes by itself, and tell which have changed since the time before. If a page has not changed, it records the day with the funding data API. If it has changed or gone, it [proposes a change](#proposed-changes) for a person to decide about. Once a day it also looks for schemes whose closing date has passed. It never changes a scheme. The rest is in stories under [FF-227](https://gov-uk.atlassian.net/browse/FF-227).

It is off unless `PUBLISHED_PAGES_READ_EVERY` is set, so that a developer's computer does not read outside sites by accident. `P7D` reads them every week. It also needs `SITE_CONTACT` and the settings for the funding data API.

- **A run** starts with the list of schemes from the funding data API. It leaves out any that have closed for good. A page that several schemes share is read once. The first run starts as soon as the setting is given, and each later one that long after the one before it started. Only one is under way at once.
- **Each page** is fetched as [any other](#fetching-a-page), one at a time, and tried again as a [check](#checks) is. A check that a person has asked for comes first, so it waits for one page at most.
- **If the validator stops** part way through a run, it carries on where it stopped.
- **If there is no list of schemes**, because the API cannot be read or nothing is published, it asks again ten minutes later.
- **What came of each page** is one of these:

  | Result | What it means |
  | ------ | ------------- |
  | `first-reading` | There is nothing to compare it with. It does not mean that what is published about the scheme is right |
  | `no-change` | Nothing that could matter to a business is different |
  | `changed` | The words of the page, or the values code reads from it, are different. The lines that differ are kept, and so are the names of the data items that code reads differently |
  | `gone` | The site says there is no such page (status 404 or 410), or sends the reader from the scheme's page to its own home page, and still did a day later |
  | `could-not-be-read` | The page could not be read this time, for example because the site refused us, was too slow or was not working. It says nothing about whether the page is still there. The next time, it is compared with the last time it was read |

- **A page that seems to have gone** is read again a day later before that is its result, because a page can be missing for an hour. The run stays open until then. There is no wait if the page had gone the last time as well. If the name of the site cannot be looked up, the result is `could-not-be-read`, because the fault could be ours. An address that has always led to the home page has not gone either.

- **What does not count as a change** is a difference in the menus, the site's own header, the footer or the layout, in the date the page was last updated or viewed, or in how many reviews a provider has. Anything else in the page's own words counts, such as a list of news or a customer's quote. A change that is missed does more harm than one that did not matter.
- **When the result is `no-change`**, the validator sends the day to the funding data API for each scheme with that page, and the API publishes it as `pageUnchangedOn`. That is not the same as `checkedOn`, which says when a person last checked the details with the provider. Nothing is sent for any other result, or while an earlier change to the page is waiting for a person to decide about it. If the API does not take it, the log has a warning, the result here stays, and the next run sends a later day.
- **Where it is kept** is in the tables `reading_runs` and `reading_run_pages`, and the log has a line as each run ends. The latest copy of each page is kept for as long as its scheme is in the latest run, to compare the next one with. Earlier copies are kept for as long as any other, unless an open [proposed change](#proposed-changes) needs them: see `PAGE_COPIES_KEPT_FOR`. The lines that differ are removed with the copies they are from. If the setting is taken away, the latest copies stay.

## Proposed changes

The validator puts a proposed change on a list for a person to review when there is something to decide about a published scheme. They do so in the [Funding admin](https://github.com/govuk-business/bus-finding-funding-admin#changes-to-published-schemes).

| Reason | What has happened | When it is found |
| ------ | ----------------- | ---------------- |
| `page-changed` | The result of reading its page is `changed` | As its page is read |
| `page-gone` | The result is `gone`. `pageGone` says how that is known | As its page is read |
| `closing-date-passed` | The scheme is not closed, and the closing date that is published for it was yesterday or earlier. `closingDatePassed` has the date | Once a day, soon after midnight in the UK. No page is read for it |

The last two are reasons to close the scheme. They are never given for one that is closed already. All three need `PUBLISHED_PAGES_READ_EVERY` to be set.

- **Each scheme with that page gets its own**, unless it has closed for good, been removed or been given another page since.
- **`items`** has each data item that code reads differently from before and that differs from what is published, with the published value, what the page says now and the words it came from. If the page no longer gives a value, `values` is empty. A data item that already differed from the page before it changed is left out, because a person chose to publish it that way.
- **`linesRemoved` and `linesAdded`** are the lines of the page that differ. They are always there, even if `items` is empty, because a rule about who can apply is often in an ordinary sentence that code does not read. They are the words of an outside page, so show them as plain text only.
- **A scheme has at most one open proposal**, which can have more than one of the `reasons`. If the page changes again before a person has decided, the same one is updated. It shows everything since the page first changed. A reason is taken away when it no longer applies: the page goes back to what it said or comes back, or the scheme is closed or given a later date. When none is left, the proposal is `withdrawn`, and keeps the last ones on its record.
- **A change that was approved or rejected does not come back** while the page stays the same. If the page changes again, there is a new proposal, compared with the last time the page was read. So a page that shows a different quote each time can be on the list each week.
- **A reason to close a scheme does not come back** once a person has approved or rejected the proposal, unless the closing date is changed and passes again, or the page is read again and then goes.
- **`lastRead`** is what the page said the last time it was read, for a person who has to decide about closing the scheme. It is worked out from the copy each time, so it is not kept anywhere else.
- **`outOfDate`** is true if the scheme has been changed or removed in the funding data API since the proposal was made or last updated. It is null if the API could not be read, or if the proposal is no longer waiting for review.
- **Nothing here changes a published scheme.** The AI reader is not used.

`GET /v1/proposed-changes` lists those waiting for review, and `GET /v1/proposed-changes/{id}` gives one with its details. To reject one:

```sh
curl --request POST http://localhost:8081/v1/proposed-changes/ID-OF-THE-CHANGE/reject \
  --header "Authorization: Bearer $(scripts/local-token.sh --write)" \
  --header "X-Requested-By: team-1" \
  --json '{"version": 0, "reason": "The page has only been reworded"}'
```

To approve one, change the scheme in the funding data API first, against the version of the scheme the person was shown. Then record it here:

```sh
curl --request POST http://localhost:8081/v1/proposed-changes/ID-OF-THE-CHANGE/approve \
  --header "Authorization: Bearer $(scripts/local-token.sh --write)" \
  --header "X-Requested-By: team-1" \
  --json '{"version": 0}'
```

The validator does not change the scheme, or check that it was changed. This is one step, where approving a [draft](#decisions) is two, because the API refuses a second change against the same version of a scheme. If the scheme is changed and this is never sent, the proposal stays on the list, marked as out of date, and can be approved again. Sending it again changes nothing.

The rules for the reason and the person are those of a [draft](#decisions). If the proposal has changed since `version`, or is no longer waiting for review, the answer is status 409, "Proposed change not decided", unless it is approved already and is being approved again.

## Reading a scheme's details

`SchemeReader` picks out a scheme's details from the copy of any funding page. It uses code only, and fetches nothing. What it reads goes into a [draft](#drafts).

Every data item gets one of four marks:

| Mark | Meaning |
| ---- | ------- |
| `clear` | The page gives one value |
| `unclear` | The page says something that cannot be read with certainty, or says two different things. Both are kept |
| `page-does-not-say` | Code found nothing. A person may still find it in an ordinary sentence. It never means "does not apply". Take most care with the area, the closing date and the amount: in the funding data API, a scheme with no area covers the whole UK, one with no closing date has no deadline, and one with no amount has no limit |
| `for-person-to-decide` | It needs judgement, so code never decides it: sectors, purposes, stages of business, types of organisation, types of spending and eligibility. Where a site with rules of its own lists them, such as "Industry: Construction", its words are kept as evidence for the person. Who can apply is marked this way if the page has a part about it but no short value |

- **What is read:** the name, provider and summary from the page's headings, title and description; values with a label, such as "Closing date"; and funding described in the data a page marks up for search engines (JSON-LD).
- **Evidence:** each value has the address of the page, the words it came from, how it was read, and when the page was fetched. The time is that of the fetch, so reading a copy again gives the same result.
- **Parts to read:** parts of the page with a heading such as "Who can apply" are kept as text, with the data items they may help to decide.
- **Never guessed:** a date with no year, an amount that could be the least or the most, and a date or amount within a longer sentence are all unclear.

Expect few values from most pages, as they give amounts, dates and eligibility in ordinary sentences.

To add a label or a heading, add it to `Phrases`, with a test.

### Sites with rules of their own

Some sites lay out every scheme page the same way, so more can be read from them. Each has a class in `reading` that reads what the site's layout gives. What it reads is added to what the general rules read, so if the two differ, the value is unclear.

| Site | Pages | What else is read | Known faults, always unclear |
| ---- | ----- | ----------------- | ---------------------------- |
| GOV.UK business finance support finder (`GovukFinder`) | `www.gov.uk/business-finance-support/...` | The finder's tags: type of support, region, industry, business stage and number of employees. The organisation's page, from the "Find out more" button | Region: some tags are wrong, such as a fund in Hampshire tagged as in the North East |
| Find a Grant (`FindAGrant`) | `www.find-government-grants.service.gov.uk/grants/...` | The grant's details, from the data the page carries for its own script: funder, summary, locations, who can apply, least and most award, where to apply, and whether it is open, worked out from its dates | The closing date 31 March 2030, which the site gives to grants that are open all year |
| North East Growth Hub (`NorthEastGrowthHub`) | `growthhub.northeast-ca.gov.uk/resource/...` | Categories, business stage, whether it is open, and the provider's link. The general rules already read its area, "Open to", grant size and deadline | Whether it is open: every scheme says "Open", including pages not updated for years |
| Tees Valley business support directory (`TeesValley`) | `teesvalley-ca.gov.uk/business/business-support/...` | Location, business stage, sector, and the "Visit Website" and "Apply here" links | None known |

The faults are those found by the spike on North East sources in November 2026 ([FF-121](https://gov-uk.atlassian.net/browse/FF-121)). The sites' types and categories, such as "Finance and Loan", are not the funding data API's types, so a person always checks them. Links to a provider's website are unclear on the Growth Hub and Tees Valley, as they usually go to the provider's home page.

On these sites the site's own name is not taken for the provider, because each tells people about other organisations' schemes.

To add a site:

1. Write a class in `reading` that implements `SiteRules`. `covers` says which addresses are the site's scheme pages. `read` returns what the page says, using `SiteRules.add` so that each value keeps its evidence and blank values and links that are not to web pages are left out. Read only what the general rules miss. `oftenWrong` names any data item the site is known to get wrong, and `isPlaceholder` any value the site puts in when it has no real one.
2. Add it to `SiteRules.SITES`.
3. Add a test to `SiteRulesTest` with a made-up page in the shape of the site's own. Do not copy a real page: it may name people.
4. Add a row to the table above.

If the site's layout changes, its rules find nothing and the general rules still read the page. Nothing fails, so look out for a site whose pages suddenly give fewer values.

## The AI reader

A second reader, beside the code. It reads the words of one page that the validator already holds, and suggests values for a person to check. It fetches nothing, follows no links and decides nothing. The work is planned in [FF-228](https://gov-uk.atlassian.net/browse/FF-228).

It is switched off unless `AI_READER` says otherwise, and stays off on Heroku until there is an approved route to a model ([FF-286](https://gov-uk.atlassian.net/browse/FF-286)). There are four readers behind one interface, `aireading/AiReader`:

| `AI_READER` | Reader | What it does |
| ----------- | ------ | ------------ |
| `off`, or not set | `SwitchedOffAiReader` | Nothing is sent, nothing is saved, and nothing saved earlier is used. A draft is exactly as it was before there was an AI reader |
| `made-up` | `MadeUpAiReader` | Calls nothing. It reads with a few fixed rules, for tests and for trying the validator on a developer's computer. What it suggests is often wrong, and it is recorded as the model `made-up` |
| `anthropic` | `AnthropicAiReader` | Sends the words of the page to a model from Anthropic, through Anthropic's own Java library. It costs money. Without `ANTHROPIC_API_KEY` it is off, and the log says so |
| `gemini` | `GeminiAiReader` | The same with a Gemini model from Google, by calling Google's service directly. It is for a developer's computer only, to compare models from two suppliers. Without `GEMINI_API_KEY` it is off, and the log says so |

One reader is used at a time. Two never vote on an answer.

Everything particular to a supplier is in its own reader. The instructions and the format of the reply are in `aireading/AiInstructions`, and are the same for any model. Change its version with any change to them.

**What it is given.** The words of the page as code reads them (`reading/PageText`), so not its menus or its footer, and the funding data API's list of sectors. The list of areas is not sent, as code matches the names of places.

**What it replies.** A set format, `aireading/AiReply`, with one part for each data item it reads and nothing else: no comment, no explanation and no score.

| Part | What it holds |
| ---- | ------------- |
| Kind of page | `one-scheme`, `several-schemes` or `not-funding`, with the words that show it. Only a page about one scheme gives values |
| Amount | `given` or `not-said`. The least and the most in pounds, and the sentence that gives them |
| Areas | `given`, `no-limit` for the whole of the UK, or `not-said`. Each place as the page writes it, with its sentence |
| Sectors | `given`, `no-limit` for a scheme open to all, or `not-said`. Each sector's code from the API's list, with its sentence |

**What code checks.** Nothing in a reply is used as it stands. `aireading/AiReplyCheck` checks every part against the page:

- Every value needs its sentence, of 500 characters at most, and the sentence must be on the page. The kinds of space, quotation mark and hyphen are ignored in the comparison, and nothing else is. A value whose words are not on the page is left out and counted.
- The sentence must start and end with whole words of the page. Part of a word or a number can say something else: "Grants of £50" is not in "Grants of £50,000", nor "Up to £5" in "Up to £5 million". Punctuation alone is not a sentence.
- Every figure of an amount must be in its sentence, as an amount in pounds. A number with no pound sign counts only as the other end of a range, so not the year in "£25,000 to 2027" or the share in "£10,000 and 50% of the cost". If a figure is not there, the sentence is kept with no figure, so a person still sees where the page talks about money.
- The name of a place must be in its sentence, as whole words: "Bury" is not in "Shrewsbury". It is then matched to the API's list of areas as a name read by code is. One that does not match is kept as words.
- A sector must be on the API's list. One that is not is left out and counted.
- "No limit" stands only with the sentence that says so. Without it, the draft has `not-said`. The two are never the same, as a blank has a meaning in the API.

**How it joins what code read.** `draft/DraftBuilder` puts what stands beside what code read, and never in its place:

| Code found | The draft has |
| ---------- | ------------- |
| A clear value | The clear value, as before. The suggestion stays with the saved reply, for measuring, and is not in the draft |
| Something unclear | Both, with the suggestion after what code read. Still `unclear` |
| Nothing | The suggestion, and the mark `unclear` |
| A data item that needs judgement, such as sectors | The suggestions after the site's own words. Still `for-person-to-decide` |

A value read by AI is never `clear`. Its evidence has `readBy` of `ai`, where what code read has `code`. The Funding admin never fills in a value that is not clear, so a person answers for each one. A suggestion is not a value the scheme has, so a data item the API requires is still in `missing` until a person answers.

**What is kept.** Each reply is saved in `ai_readings` with the copy it was read from: the reply as it was given, the model's name, the version of the instructions, the time taken, and the size of the request and of the reply.

- The reader is asked once for each copy, when the page is checked. Building a draft again uses the saved reply, checked again against the copy, and asks the reader nothing. A page with no words of its own is not sent.
- If the page is not read, the check goes on. The draft is built from what code read, and its `aiReadings` says why: see [When a page is not read](#when-a-page-is-not-read).
- A reply is saved under the reader that was asked, which for a model is the model's name. A draft uses only what the reader that is set has read. So after a change of reader or model, what the last one suggested is not in a draft the next time it is built. To have the new one read a page, check the page again.
- Switching the reader off stops pages being sent, and takes what it suggested out of each draft the next time the draft is built. `POST /v1/drafts/read-again` does that for every draft that is waiting for review. What was saved is kept, so switching the reader back on brings the suggestions back and asks it nothing.
- When the copy of a page is removed, the reply is removed with it, as it has sentences of the page in it. The rest of the record is kept.

### When a page is not read

| `outcome` | What happened |
| --------- | ------------- |
| `took-too-long` | The model did not answer within `AI_READER_TIME_LIMIT` |
| `busy` | The supplier would not take the request just then |
| `declined` | The model would not read the page |
| `cut-short` | The reply was too long to finish |
| `page-too-long` | The page is longer than `AI_READER_LONGEST_PAGE`. It was not sent |
| `monthly-limit-reached` | `AI_READER_MONTHLY_LIMIT` had been spent. The page was not sent |
| `failed` | Anything else, such as a key that is wrong. The log says what |

A call is not made again. To try again, check the page again.

### What it costs

The cost of each call is worked out from the supplier's prices, which are in `AnthropicAiReader` and `GeminiAiReader`, and saved in `ai_calls`. When the total for the month, in UTC, reaches `AI_READER_MONTHLY_LIMIT`, no more calls are made until the next month. Checks are done one at a time, so the most that can be spent over the limit is the cost of one call. A call that took too long is counted as the most it could have cost, as nothing says what was charged. Deleting a draft does not take away what was spent on it.

The limit is the validator's own count. Set a limit on the supplier's account as well.

### Try a model on a laptop

Use a key made only for the validator, in a workspace with a spending limit. Never put it in a file in this repository.

To send one page or more by hand, and print what stands with the cost:

```sh
scripts/read-with-ai.sh test-set/made-up/total-and-share.html
```

It asks for the key and does not show it. For a [made-up page](test-set/README.md#the-made-up-pages) it prints the right answer as well. What it spends does not count towards the validator's monthly limit.

To read the same pages with a Gemini model, put `AI_READER=gemini` before the command. `ANTHROPIC_MODEL` and `GEMINI_MODEL` choose another model.

To have the validator use it, set the key in the terminal the validator is started from:

```sh
read -s ANTHROPIC_API_KEY && export ANTHROPIC_API_KEY
export AI_READER=anthropic
```

For a Gemini model, use `GEMINI_API_KEY` and `AI_READER=gemini`.

The words of every page that is checked are then sent to that supplier. Whether that is allowed for pages from outside sites is one of the questions in FF-286. Until it is answered, send only the made-up pages.

**Before you use a Google key,** check that its project has billing switched on, and set a monthly spend cap for the project in Google AI Studio. Google says that content sent under its free use is used to improve its products, and can be read by people. For paid use it says that content is not used to improve its products, and that it keeps prompts and replies for up to 55 days to look for misuse. The reader asks Google not to add them to the account's own logs as well.

To read one more data item, add a part to `AiReply`, its check to `AiReplyCheck` and its line to `DraftBuilder`, each by name and with tests.

## Drafts

A draft is one scheme, built from up to 10 pages that were read, in the format the funding data API takes. A person checks it, corrects it, and approves or rejects it in the Funding admin.

| Request | Role | What it does |
| ------- | ---- | ------------ |
| `GET /v1/drafts/{id}` | `FUNDING_VALIDATOR__RO` | One draft: its pages, each data item with its mark, values and evidence, and the [schemes that may be the same](#likely-matches) |
| `PUT /v1/drafts/{id}/answers` | `FUNDING_VALIDATOR__RW` | Keeps [what a person has answered](#a-persons-answers) about the draft so far |
| `POST /v1/drafts/{id}/approve` | `FUNDING_VALIDATOR__RW` | Records that a person has [approved](#decisions) the draft, before it is published |
| `POST /v1/drafts/{id}/published`, `POST /v1/drafts/{id}/not-published` | `FUNDING_VALIDATOR__RW` | Records whether the funding data API took the scheme |
| `POST /v1/drafts/{id}/reject` | `FUNDING_VALIDATOR__RW` | Records that a person has rejected the draft, and why |
| `DELETE /v1/drafts/{id}` | `FUNDING_VALIDATOR__RW` | [Deletes](#deleting) the draft and everything it was built from |
| `POST /v1/drafts/read-again` | `FUNDING_VALIDATOR__RW` | Builds every draft that is waiting for review again from the copies of its pages. For a developer, after a data item or a reading rule is added |

Each time a page is added, the draft is built again from all of its pages. The validator first reads the funding data API's specification and its lists of areas and sectors, so a draft always has every data item the API has, with the names and values the API uses. A data item added to the API is in the next draft, marked `for-person-to-decide` until a rule reads it.

| Draft state | What it means |
| ----------- | ------------- |
| `waiting-for-review` | A person has not decided yet. Pages can be added |
| `being-published` | A person has approved it, and the funding data API is not yet known to have the scheme. Nothing about the draft can change |
| `approved` | It is published |
| `rejected` | A person has rejected it, and said why |

For each data item the draft has:

- **`mark`**: one of the [four marks](#reading-a-schemes-details). Where pages give the same value, it is one value with the evidence from each. Where they differ, both are kept and the mark is `unclear`. It is also `unclear` where one page gives a short value and another has a part about it for a person to read.
- **`values`**: each with `value`, in the API's format, `asRead`, the site's own words, and `evidence`. `value` is `null` where it does not fit the API, and the mark is then `unclear`. What the [AI reader](#the-ai-reader) suggests comes after what code read, with `readBy` of `ai` in its evidence. Each place and each sector it suggests is a value of its own, and a sector is a list of one code.
- **`problems`**: why a value does not fit, in words that can be shown to the person.
- **`answered`**: whether a person has answered it.
- **`correction`**: the value the person gave. If `answered` is `true` and this is `null`, they left it blank on purpose.

A value fits only where it is exactly what the API takes:

- **Types and other lists of codes**: the site's words must be one of the codes, such as `grant`.
- **Areas**: every area named must be on the API's list, named in full. "North East and North West" and "Redcar and Cleveland" are both read. A county is given as its districts, as the API needs. "North East England" is not read.
- **Web addresses**: must start with `https://`.
- **Amounts**: the least cannot be more than the most.
- **Details for one type of funding**, such as the interest rate on a loan: where the type is clear and is another, the detail is `unclear`. The API publishes which details are for which type.
- **Data items that need judgement**, such as sectors, keep the site's words with no value, for the person.

The draft also has:

- **`parts`**: the parts of the pages to read, such as "Who can apply", with the data items each may help to decide.
- **`suggestedId`**: an ID made from the provider and the name, such as `example-council-growth-grant`, at most 60 characters. A person checks that it is not taken.
- **`missing`**: the data items the API requires that have no value yet, from a page or a person. One that a person has left blank is missing, whatever the pages say. So is one that has only what the AI reader suggests.
- **`aiReadings`**: what came of the [AI reader](#the-ai-reader) reading each page. It has the `outcome`, which is `read` or `failed`, when it was asked and the model. For a page that was read it has the kind of page (`pageKind`), and for the amount, the areas and the sectors whether the page gives it, says there is no limit, or does not say (`said`, with the sentence in `words` where there is no limit). `notOnPage` counts the times the reader gave words that are not on the page, and `notOnList` the sectors it gave that are not on the API's list. Each of those was left out. It is left out altogether while the AI reader is switched off, and for a draft with no page that the reader was asked to read.
- **`version`**: goes up with every change to the draft.
- **`likelyMatches`**: schemes that may be the same, described below.
- **`rejectedBefore`**: earlier drafts read from one of the same pages that were rejected, with who, when and why. The latest is first, and there are at most 10.
- **`decision`**: who decided, when, and the scheme's ID or the reason. `null` while the draft is waiting for review.

### A person's answers

A blank can mean two things: nobody has looked yet, or the scheme has no such limit. Publishing a scheme with no closing date says that it has no deadline, so the two must not be confused. So an answer is either a value or `null`, for a blank left on purpose, and a data item with no answer is left out:

```sh
curl --request PUT http://localhost:8081/v1/drafts/ID-OF-THE-DRAFT/answers \
  --header "Authorization: Bearer $(scripts/local-token.sh --write)" \
  --json '{"version": 3, "answers": {"type": "grant", "closesOn": null, "amount": {"min": 1000, "max": null}}}'
```

- In an amount, a `min` or `max` of `null` is no limit at that end. One that is left out has no answer yet.
- Send every answer each time: they take the place of any earlier ones. They are kept whenever the draft is built again, such as when a page is added.
- `version` is the one that came with the draft. If the draft has changed since, or is no longer waiting for review, the answer is status 409, "Draft not changed", and nothing is saved.
- An answer must be for a data item the API has, and of the kind it takes, such as a list or a whole number. An empty text or list is not taken, as a blank is always `null`. Otherwise the answer is status 400, "Answers not accepted". The API checks the rest of its rules when the scheme is published.

### Decisions

The validator records decisions. It does not publish: the Funding admin sends the scheme to the funding data API, which checks it against its rules. One draft must never become two schemes, even if a button is pressed twice or an answer never comes. So an approval has two steps:

1. **`approve`**, before anything is published. It gives the draft's `version` and the `schemeId` to publish it with. The draft is then `being-published`, and nothing about it can change. The answer has the draft's new `version`.
2. **What came of it**, once the scheme has been sent to the API. It gives that new `version`, so that a message about an earlier approval that arrives late cannot undo a later one:
   - **`published`**: the API has the scheme. The draft is `approved`. Sending this again changes nothing.
   - **`not-published`**: the API refused it. The approval is forgotten, and the draft is `waiting-for-review` again.

If it is not known whether the API has the scheme, send neither. Send the scheme to the API again. It has the same ID, and the API takes an ID only once.

```sh
curl --request POST http://localhost:8081/v1/drafts/ID-OF-THE-DRAFT/approve \
  --header "Authorization: Bearer $(scripts/local-token.sh --write)" \
  --header "X-Requested-By: team-1" \
  --json '{"version": 4, "schemeId": "example-council-growth-grant"}'
```

- `reject` takes the `version` and a `reason` of at most 500 characters. A later draft from any of the same pages has it in `rejectedBefore`. A reason can be read by anyone who can read drafts, so it should not have personal information in it.
- Who decided goes in `X-Requested-By`, as for a [check](#checks). The service and its token are recorded too.
- With no reason or no `schemeId`, or with one that another draft was approved with, the answer is status 400, "Decision not accepted".
- If the draft has changed since `version`, has been approved again since, or is not in the state the request needs, the answer is status 409, "Draft not changed".
- Whether every question has an answer is for the Funding admin to check, before it sends `approve`.

### Deleting

A person can delete what they no longer want in the list. It cannot be undone. If a page was tried more than once, the records of the earlier tries stay, and any copy they have is removed with other old copies.

- `DELETE /v1/checks/{id}` deletes a check that ended as `could-not-be-checked`. If the page was for a draft, the draft stays as it is.
- `DELETE /v1/drafts/{id}` deletes a draft that is `waiting-for-review` or `rejected`, with all of its checks, the copies of its pages and what the AI reader replied about them. A rejection that is deleted is no longer in `rejectedBefore` of a later draft from the same page.
- A draft that has been approved cannot be deleted, because it is the record of who approved a scheme and what it was read from. Nor can a draft that a page is still being checked for, or a check that has not ended. The answer is status 409, "Not deleted".
- A check that is deleted no longer counts towards the 30 a person can ask for in an hour.

### Likely matches

Each time a draft waiting for review is read, the validator looks for schemes that may be the same as it, so that a person does not publish a scheme twice. It looks at the funding data API's published list, which it reads at that moment, and at the other drafts that are waiting for review or being published. Nothing is joined or dropped: the person decides.

`likelyMatches` has two lists, `published` and `waitingForReview`. Each has the most alike first, and at most 10. Each match has a `reason`:

| Reason | What it means |
| ------ | ------------- |
| `same-address` | One of the draft's pages, or the page the draft gives as the scheme's own, is the other scheme's page. Addresses are compared without `www.`, a final slash or the part after `#`. A home page is not used, as it names a provider rather than a scheme |
| `same-provider-and-similar-name` | The names are nearly the same, and so are the providers |
| `similar-name` | The names are nearly the same, but the providers differ or one is not known |

Names are nearly the same when they share most of their words, and most of the words that say which scheme it is. Words that many names share, such as "business", "fund" or "north", are left out of the second count. So "Growth Guarantee Scheme (GGS)" and "Growth Guarantee Scheme" are nearly the same, and "North East Commercial Property Investment Fund" and "North East Property Fund" are not. A name made only of such words, such as "The North East Fund", matches only the same name from the same provider. Where a person has corrected the name, the provider or the scheme's page, the correction is compared.

If the published list cannot be read within a few seconds, `published` is `null` and the rest of the draft is given as usual. Once a person has decided, `likelyMatches` and `rejectedBefore` are `null`.

To add a page to a draft:

```sh
curl --request POST http://localhost:8081/v1/checks \
  --header "Authorization: Bearer $(scripts/local-token.sh --write)" \
  --header "X-Requested-By: team-1" \
  --json '{"address": "https://www.example.org/who-can-apply", "draftId": "ID-OF-THE-DRAFT"}'
```

- If the page is already one of the draft's, the answer is the check that read it, and it is not fetched again.
- A draft that is no longer waiting for review, or that has 10 pages, gets status 409, "Page not added". So does a page that is being checked for another draft at the time.
- If a person decides about the draft while the page is being fetched, the page starts a new draft.

A draft holds text from its pages: the site's words for each value, the evidence and the parts to read. Like a copy, it can have people's names in it. Nothing removes drafts, their text or their copies yet: how long to keep them is still to be agreed with the team and data protection colleagues.

## Settings

All settings are environment variables. `src/main/resources/application.yml` lists them in one place.

| Environment variable | Purpose |
| -------------------- | ------- |
| `TOKEN_PUBLIC_KEY` | The public keys tokens are checked with: the contents of one or more `token-public.pem` files, one after another. The validator does not start without one, or if anything in the setting is not a public key |
| `TOKEN_WRITE_KEYS` | The fingerprints of the public keys that can carry [the write role](#the-write-role), with commas or spaces between them. Each must be the fingerprint of a key in `TOKEN_PUBLIC_KEY`, or the validator does not start |
| `TOKEN_ISSUER`, `TOKEN_AUDIENCE` | Who issues the tokens and who they are for. They are `govuk-business` and `funding-validator` unless set |
| `SITE_CONTACT` | How the owner of a site can reach us: a secure web address or an email address. It is sent with every request for a page. The validator starts without it, but fetches nothing |
| `FUNDING_DATA_API_ADDRESS` | Where the funding data API is, such as `https://funding-data.example`, with no path. It must be a secure web address, except `http://localhost` on a laptop. The validator starts without it, but builds no draft |
| `FUNDING_DATA_API_TOKEN` | A token for the funding data API with the role `FUNDING_DATA__PAGE_UNCHANGED__RW`, and no other. It can read, and record that a scheme's page has not changed. It cannot change a scheme. With the read role, `FUNDING_DATA__RO`, everything works but that. It is never logged. On Heroku the API's **Issue a token** workflow sets it, with the address. Elsewhere, whoever holds the API's private key issues it with the API's `scripts/issue-token.sh --client funding-validator --role FUNDING_DATA__PAGE_UNCHANGED__RW`, with a key that the API's `TOKEN_WRITE_KEYS` setting allows |
| `PUBLISHED_PAGES_READ_EVERY` | How often to [read the pages of the published schemes](#reading-the-pages-of-published-schemes), such as `P7D` for every week. A day at least. They are not read unless it is set |
| `PAGE_COPIES_KEPT_FOR` | How long the copy of a page is kept, unless it is one of a draft's pages, which are kept until it is agreed how long to keep them, the latest copy of a published scheme's page, or one that an open [proposed change](#proposed-changes) was made from. `P90D`, 90 days, unless set. What is removed cannot be put back, so the validator does not start if it is less than a day. What the AI reader replied about a page is removed with its copy, and so are the details of a proposed change that has ended |
| `AI_READER` | Whether an [AI reader](#the-ai-reader) reads each page as well as code. `off` unless set. `made-up` chooses the reader that calls nothing, for a developer's computer. `anthropic` and `gemini` choose one that asks a model. The validator does not start with any other value. Leave it unset on Heroku until there is an approved route to a model |
| `ANTHROPIC_API_KEY` | The key for `AI_READER=anthropic`, which is off without it. It is never logged. On its own it switches nothing on |
| `ANTHROPIC_MODEL` | The model to ask: `claude-opus-5-5` unless set. The validator does not start with a model whose price it does not know. Check how long the supplier keeps what it is sent before choosing another: `claude-opus-5-6` needs it to be kept for 30 days |
| `GEMINI_API_KEY` | The key for `AI_READER=gemini`, which is off without it. It is never logged. On its own it switches nothing on. For a developer's computer only |
| `GEMINI_MODEL` | The Gemini model to ask: `gemini-4-carbon` unless set. The validator does not start with a model whose price it does not know |
| `AI_READER_TIME_LIMIT` | The longest to wait for a model: `40s` unless set, and `45s` at most, as a check has only so long to finish |
| `AI_READER_LONGEST_PAGE` | The most characters of a page that are sent: 100000 unless set, and 150000 at most. A longer page is not sent |
| `AI_READER_MONTHLY_LIMIT` | The most to spend on a model in a month, in US dollars: 10 unless set. See [What it costs](#what-it-costs) |
| `DATABASE_URL` | The database, in the form Heroku provides: `postgres://user:password@host:port/name` |
| `DATABASE_HOST`, `DATABASE_PORT`, `DATABASE_NAME`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | The database, as separate settings. Not needed when `DATABASE_URL` is set. Unset, they are the local database in `compose.yaml` |
| `DATABASE_SSL_MODE` | `require` unless set, so the connection to the database is encrypted. The local database uses `disable` |
| `DATABASE_POOL_SIZE` | The most connections to the database at once. 5 unless set |
| `PORT` | The port to listen on. 8080 unless set, or 8081 with the `dev` profile |
| `HTTPS_ONLY` | `true` refuses plain HTTP requests with status 403. Set it wherever the service is hosted |
| `JAVA_TOOL_OPTIONS` | Options for Java. On Heroku it must set the memory limit. See [Setting it up](#setting-it-up) |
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

## Build and tests

| Command | What it does |
| ------- | ------------ |
| `./gradlew spotlessCheck` | Checks the code style. `./gradlew spotlessApply` formats the code to match |
| `./gradlew test` | Runs the tests. They need Docker running, because they start their own Postgres database |
| `./gradlew build` | Checks the style, compiles, runs the tests and builds `build/libs/app.jar` |

GitHub Actions runs these on every pull request and on each change to `main`. It also builds the images, starts the service and checks that it accepts a token and refuses a request without one.

## Database

The validator has a database of its own, which no other service reads or writes. Its tables are made by [Flyway](https://documentation.red-gate.com/fd) migrations in `src/main/resources/db/migration`.

| Table | What it holds |
| ----- | ------------- |
| `checks` | Each check that was asked for: who asked, how it is getting on and what came of it. It is also the list of work to do |
| `page_fetches` | Each attempt to fetch a page: what came of it, and the copy if the page was read |
| `drafts` | Each draft, what was built from its pages, as JSON, and what a person decided. A check's `draft_id` says which draft its page is in |
| `reading_runs` and `reading_run_pages` | Each run through the pages of the published schemes, and what came of each page |
| `proposed_changes` | Each change proposed to a published scheme, or proposal to close one: why, what differs, as JSON, and what a person decided |
| `ai_readings` | What came of asking the AI reader to read the copy of a page, with its reply. There are none while the AI reader is switched off |
| `ai_calls` | What each call to an AI model cost, for the monthly limit. It says nothing of the page |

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

## Deploy to Heroku

The validator runs on the Heroku app `bus-find-funding-validator`, as container images, with its own Heroku Postgres database. It is there for trying out what it does. Like the funding data API, it moves to the GOV.UK Business platform on AWS before it is used in production.

### How a deploy works

Every change merged to `main` is deployed once the `test` and `docker` checks pass. The `deploy` job in `.github/workflows/test.yml` runs `scripts/deploy-heroku.sh`, which:

1. builds the `web` and `release` images from the `Dockerfile`, for `x86_64`, the only kind Heroku runs
2. pushes them to Heroku's container registry
3. releases them. Heroku runs the `release` image first, which brings the database up to date. If that fails, the version that was live stays live
4. checks the new version starts, is still running after Heroku's 60 second limit to start, answers `/health` with `"status":"UP"`, and shows the commit that was deployed at `/info`

If a check in step 4 fails, the script puts back the version that was live before, with that version's settings. A database migration is not undone. If a setting was changed while the deploy was running, the script does not go back, because that would undo the change: it fails and says so, and someone checks the app by hand.

A check of a page that is under way when a deploy stops the validator is started again by itself. To deploy again without a code change, run the **Test and deploy** workflow by hand on `main`.

### Setting it up

This only needs doing once, by someone with access to the Heroku apps and admin access to this repository. Do steps 1 to 5 before the first deploy.

1. Set the app to run container images, and add its database. Heroku sets `DATABASE_URL`.

   ```sh
   heroku stack:set container -a bus-find-funding-validator
   heroku addons:create heroku-postgresql:essential-0 --wait -a bus-find-funding-validator
   ```

2. In this repository, go to **Settings > Environments** and create two environments, each limited to the `main` branch:
   - `heroku`, for deploys
   - `write-tokens`, for the Funding admin's token. Add the team as required reviewers and turn on **Prevent self-review**, so that each token needs a second person. Add two environment variables: `FUNDING_VALIDATOR_URL`, the validator's address with no path, which `heroku apps:info -a bus-find-funding-validator` shows as the web URL, and `FUNDING_ADMIN_APP`, the name of the Funding admin's Heroku app
3. Give each environment a Heroku key of its own. The key goes straight to GitHub, so nobody sees it:

   ```sh
   heroku authorizations:create --description "bus-finding-funding-validator deploy" --short | gh secret set HEROKU_API_KEY --env heroku --repo govuk-business/bus-finding-funding-validator
   heroku authorizations:create --description "bus-finding-funding-validator write-tokens" --short | gh secret set HEROKU_API_KEY --env write-tokens --repo govuk-business/bus-finding-funding-validator
   ```

   Each can do anything that your own Heroku account can. They are listed, and can be revoked, under **Account settings > Applications** in Heroku.
4. Make the key pair, store the private key as a secret, give the validator the public key, then delete your copy:

   ```sh
   scripts/create-key.sh ~/funding-validator-key
   gh secret set TOKEN_PRIVATE_KEY --env write-tokens --repo govuk-business/bus-finding-funding-validator < ~/funding-validator-key/token-private.pem
   heroku config:set TOKEN_PUBLIC_KEY="$(cat ~/funding-validator-key/token-public.pem)" TOKEN_WRITE_KEYS="$(scripts/key-fingerprint.sh ~/funding-validator-key/token-public.pem)" -a bus-find-funding-validator
   rm -r ~/funding-validator-key
   ```

   GitHub does not show a secret to anyone once it is stored, so after this the private key exists only there. Put the key's fingerprint in the [runbook](docs/runbook.md#the-key-the-validator-accepts), by pull request.
5. Set the other settings. `SITE_CONTACT` is the agreed address for the owners of sites to reach us. The Java options are the limits Heroku's own Java support uses for a 512 MB dyno, because Java cannot see a dyno's memory limit for itself.

   ```sh
   heroku config:set HTTPS_ONLY=true JAVA_TOOL_OPTIONS="-Xmx300m -Xss512k -XX:CICompilerCount=2" SITE_CONTACT="<the agreed address>" -a bus-find-funding-validator
   ```

6. Run the **Test and deploy** workflow on `main`, or merge a change. Then make sure that one Basic dyno runs. An Eco dyno sleeps, and checks stop while it does. Never run more than one: see [Decisions](docs/architecture.md#decisions).

   ```sh
   heroku ps:scale web=1:basic -a bus-find-funding-validator
   ```

   Heroku should start one dyno by itself at the first deploy. If the deploy says that the new release did not start, run that command, then run the workflow again.

7. In the [funding data API's repository](https://github.com/govuk-business/bus-finding-funding-api), run the **Issue a token** workflow for `funding-validator`. It sets `FUNDING_DATA_API_ADDRESS` and `FUNDING_DATA_API_TOKEN`.
8. [Issue the Funding admin's token](#issue-the-funding-admins-token-on-heroku). The Funding admin offers checks of funding pages once it has it.

The first deploy cannot be rolled back, because there is no earlier version on the app to go back to.

## Acknowledgements

The structure, conventions and several tests follow the Ministry of Justice's open source HMPPS services, mainly [hmpps-incident-reporting-api](https://github.com/ministryofjustice/hmpps-incident-reporting-api), which is MIT licensed, Crown Copyright (Ministry of Justice). Files adapted from them say so at the top.

## Licence

[MIT](LICENCE), Crown Copyright (Government Digital Service).
