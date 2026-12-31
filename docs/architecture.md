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
    validator -. "reads schemes and lists,<br/>says which pages<br/>have not changed" .-> api["Funding data API"]
    admin -- "publishes what a person<br/>has approved" --> api
```

This is the intended shape. The service takes requests for checks, fetches the pages, keeps copies, builds drafts and looks for schemes that may be the same. It keeps a person's answers and records what they decide. The Funding admin asks for checks, shows drafts for review and publishes the ones a person approves. Each part comes with a story under [FF-226](https://gov-uk.atlassian.net/browse/FF-226).

Two rules follow from the design:

- **The validator suggests and a person decides.** It never adds or changes a scheme in the funding data API. The one thing it records there without a person is the day a scheme's page was read and had not changed. A person confirms anything else, a closure included.
- **Unchecked data stays here.** Copies of pages, evidence and drafts are held in the working database, which no other service can read.

## What is built

| Part | What it is |
| ---- | ---------- |
| Language and framework | Java 25 and Spring Boot 4 |
| Database | PostgreSQL 18, changed by Flyway |
| Fetching pages | Apache HttpClient, with jsoup to read the markup and crawler-commons to read a site's rules |
| Specification | OpenAPI 3.1, produced from the code |
| Tests | JUnit, against a real Postgres database started by Testcontainers |
| Hosting | Heroku, for trying it out, as container images that GitHub Actions builds, checks and deploys. See the [README](../README.md#deploy-to-heroku) |

## How a request passes through

1. **The request log** (`config/RequestLogFilter`) gives the request an identifier, and writes one line when it ends.
2. **The filters** (`config/ResponseHeadersFilter`, `config/HttpsOnlyFilter`) add the headers every response has, and refuse plain HTTP when `HTTPS_ONLY` is on.
3. **Spring Security** (`config/ResourceServerConfiguration`) checks the token. Every path needs one unless it is in `OPEN_PATHS`. Any request that is not a read needs the write role, and is refused before its contents are read.
4. **The endpoint** states the role it needs with `@PreAuthorize`, and calls a service.
5. **Errors** are turned into responses by `resource/ApiExceptionHandler`. An error in the request is an `ApiException`, which is a closed list, so the build fails if one has no response. A refusal by a filter or by Spring Security is written by `config/ProblemWriter`.

## How a check is done

```mermaid
sequenceDiagram
    participant A as Funding admin
    participant V as Funding validator
    participant D as Working database
    participant S as A provider's site
    A->>V: POST /v1/checks, with the address
    V->>D: Saves the check as waiting
    V-->>A: 202, with the check's ID
    Note over V,D: In the background, one check at a time
    V->>D: Takes the next check and marks it as being checked
    V->>S: Fetches the page
    V->>D: Saves the copy
    V->>V: Reads the funding data API's format and lists
    opt The AI reader is switched on
        V->>D: Asks the AI reader to read the copy, and saves its reply
    end
    V->>D: Builds the draft, and records what came of the check
    A->>V: GET /v1/checks/ID
    V-->>A: The check, and how it is getting on
```

1. `service/CheckService` takes the request. It holds other changes to the `checks` table while it looks for the same address and counts the person's requests, so two requests at once cannot get past either rule.
2. `service/BackgroundWorker` runs by itself, a moment after it last ended. It has `service/CheckWorker` do at most one check, which is not in a transaction.
3. `service/CheckQueue` gives it the next check, and records what came of it. Each is a short transaction.
4. A check that is started is held for four minutes, which is longer than a page and its draft can take. If nothing has been recorded by then, it was left part way through, and is started again. Until then, a new version that is taking over from an old one does not start it as well. An AI model is waited for 45 seconds at most, so that it fits within the four minutes.
5. Each check has a version, so only the latest to start it can record what came of it.

## How a page is fetched

1. `service/PageFetchService` asks `page/PageReader` for a page. It is not in a transaction, because a page can take minutes.
2. `page/PageAddress` checks how the address is written.
3. The site's `robots.txt` is read, and the page is not fetched if it says not to.
4. `page/SiteClient` makes each request. `SitePace` keeps requests to one site apart, and `PublicAddressResolver` finds the network address to connect to and refuses any that is not public.
5. A redirect goes back to step 2.
6. `page/PageCopy` makes the copy, `ContactDetails` finds the email addresses and telephone numbers to take out of it, and `PersonNames` and `PageData` the names of people.
7. What came of it is saved to `page_fetches`, whether or not the page was read. `service/PageCopyRemover` removes old copies, and with each copy what the AI reader replied about it, the lines that had changed and the details of a proposed change that has ended.

## How the pages of published schemes are read

1. When there is no check to do, and no [change to propose](#how-a-change-to-a-published-scheme-is-proposed), `service/BackgroundWorker` has `service/ClosingDateChecker` look at the closing dates, if it has not done so today, and then turns to `service/PublishedPageReader`. One thread does it all, so a person's check comes first and no site is read for two things at once.
2. `service/PublishedPageQueue` gives it the next page of the run that is under way. If none is left it ends the run, and says when the next is due.
3. To start a run, the reader asks the funding data API for the published schemes. The run and its pages are then saved in one transaction, so the list of work survives a restart. The database allows only one run that has not ended.
4. Each page is fetched as any other is, and what came of it is saved with the run. The tries, the waits and the time a page is held are those of a check.
5. `reading/PageComparison` compares the copy with the one from the last time the page was read, and the result is saved with the page. Both copies are read by the code as it is now, so a change to the reading rules is never taken for a change to a page. If the site says there is no such page, or sends the reader to its home page, the page is put back for a day and then read again. Only if it has still gone is that its result.
6. If the page has not changed, the reader asks for each of its schemes again, as one could have been closed or given another page since the run began. It leaves out a scheme with an open proposed change, as the page changed before that and nobody has decided what it means. For each other scheme that still has this page, `fundingdata/FundingDataClient` sends the day it was read. This comes after the result is saved, so a failure is logged and nothing is read twice. The API refuses it if the scheme has another page by then.

## How a change to a published scheme is proposed

1. When a page has changed or gone, its row in `reading_run_pages` has no `proposed_at` until this is done. That is the list of work, so neither a restart nor a funding data API that is down can lose a change, and no page is fetched again. Its two copies are kept until then.
2. `service/BackgroundWorker` has `service/ChangeProposer` do one such page, after any check and before the next page of a run. If the API cannot be read, it waits ten minutes. A page that causes an error is left for an hour, so that it does not hold up the others. Later changes to the same page or scheme wait with it, so that they are always looked at in order.
3. It asks the API for each of the page's schemes as it is now. If the scheme has an open proposal, the page is compared with the copy from before it first changed. If not, it is compared with the last time it was read.
4. `change/ProposedChangeBuilder` takes the data items that changed on the page, reads them as `draft/DraftBuilder` does for a draft, and leaves out those that say what is already published.
5. The proposals and `proposed_at` are saved in one transaction. The versions stop a person's decision and an update from undoing each other: if both happen at once, the page is looked at again.
6. For a page that has gone there is nothing to compare. The reason is added to the scheme's open proposal, or to a new one, unless a person has decided about the same page since it was last read.
7. `service/ClosingDateChecker` adds the third reason, a closing date that has passed, straight from the list of published schemes. It is also what takes back a reason to close a scheme once it no longer applies. It looks again the same day when a page that had gone comes back. It remembers only in memory which day it has looked at, because looking twice changes nothing.
8. The proposal holds the whole scheme as it was published. `service/ProposedChangeService` compares it with what the API has each time the proposal is read, to say whether it is out of date.

## How a scheme's details are read

1. `reading/SchemeReader` is given the copy of a page. It works only from that, so a copy can be read again when a rule is added.
2. `PageLine` splits the page into the lines a person would read, with what the tags say about each: a heading, a term in a list, a cell in a table. Menus and footers are left out.
3. `Phrases` holds every label and heading that is looked for. `Dates` and `Amounts` read a value only where the words are a date or an amount and nothing else. `MachineData` reads the data marked up for search engines.
4. What was found for each data item is weighed up. One value is clear, and two different values are both kept and marked unclear. A label that often means something else, such as "Funding available", is used only if there is no better one, and is always unclear.
5. For a site whose scheme pages share a layout, such as GOV.UK's finder or Find a Grant, a class that implements `SiteRules` reads what that layout gives. Its values are weighed up with the rest. A data item the site is known to get wrong, or a value it puts in when it has no real one, is always unclear. The README lists the sites.
6. Parts of the page about who can apply, or what the money is for, are kept for a person to read. There are limits on how many parts and values are kept, and how long each can be, which only a page made to cause trouble would reach.

## How the AI reader fits in

The AI reader is a second reader of the same copy. It is switched off unless `AI_READER` says otherwise. The README says what it is given, what it replies and what code checks.

```mermaid
flowchart LR
    copy["The copy of a page"] --> code["Code<br/>reading/SchemeReader"]
    copy --> text["The words of the page<br/>reading/PageText"]
    text --> reader["The AI reader<br/>aireading/AiReader"]
    reader --> reply[("The reply, as it was given<br/>ai_readings")]
    reply --> check["Checks by code<br/>aireading/AiReplyCheck"]
    text --> check
    code --> builder["draft/DraftBuilder"]
    check -- "suggestions,<br/>never clear" --> builder
    builder --> draft["The draft,<br/>for a person to review"]
```

1. `aireading/AiReader` is one interface with four versions: switched off, a made-up reader that calls nothing, `AnthropicAiReader`, which asks a model from Anthropic, and `GeminiAiReader`, which asks one from Google. `config/AiReaderConfiguration` chooses one from the setting. Everything that is particular to a supplier is in its own class, so the checks on a reply do not depend on who supplied the model. `GeminiAiReader` is for a developer's computer only, to compare the two. The instructions and the format of the reply are in `AiInstructions`, for any model.
2. `service/AiReadingService` asks the reader once for each copy, when a page is checked, and saves what came of it in `ai_readings`. It is not in a transaction, as a call to a model can take a long time. It never stops a check: if the page is not read, why is saved, and the draft is built from what code read. It sends nothing if the page is too long or the month's spending limit has been reached. What each call cost is saved in `ai_calls`.
3. The reply is saved as the reader gave it. Each time a draft is built, `aireading/AiReplyCheck` checks the saved reply against the words of the copy and the funding data API's list of sectors as it is now. Only what passes reaches the draft. The words for a value must be on the page as whole words, as part of a word or a number can say something else.
4. `draft/DraftBuilder` adds what stands after what code read. A clear value is left as it is. Anything else that gets a suggestion is `unclear`, or stays `for-person-to-decide`. A suggestion does not count as a value that a scheme must have. The draft also says, for each page, what kind of page it is and whether the reading happened.
5. While the reader is switched off, nothing is sent, nothing is saved, and nothing saved earlier is used. A draft is exactly as it was before there was an AI reader. What was saved stays in `ai_readings`, and is used again if the reader is switched back on. The same goes for a change of reader or model: a draft uses only what the one that is set has read.

## How a draft is built

1. Once a page is read, `service/DraftService` asks `fundingdata/FundingDataClient` for the funding data API's specification and its lists of areas and sectors. That is done before any transaction, as it can take seconds. If the API cannot be read, the check is tried again later, and the page fetched again. Then, if the AI reader is switched on, it is asked to read the copy, also before any transaction.
2. In one transaction, the check is added to its draft, or to a new one, and finished.
3. Every page of the draft is read again from its copy by `SchemeReader`, and `draft/DraftBuilder` puts what was read into the API's format, checked against the API's own rules. What the AI reader said about a page is read from `ai_readings` and checked again. The reader is not asked again. What a person has answered is copied from the draft as it was.
4. The result is saved in `drafts` as JSON, in the shape of `draft/DraftContent`.
5. After a data item or a reading rule is added, a developer builds every draft that is waiting for review again with `POST /v1/drafts/read-again`. Each draft is built in a transaction of its own, from the copies of its pages. Nothing is fetched.
6. Two things can change a draft at once, such as a page being added while drafts are read again. The draft's version stops one undoing the other. The one that finds the draft changed builds it once more. If it has changed again, a page being added is tried again later as `validator-failed`, and reading again leaves the draft as it was and counts it in `leftAsTheyWere`.

## How a person's answers are kept

1. The Funding admin sends every answer the person has given so far, with the version of the draft they were looking at.
2. `service/DraftService` reads the funding data API's specification, and refuses an answer for something that is not a data item or is not of its kind.
3. In one transaction, it checks that the draft is still waiting for review at that version, puts the answers in place of any earlier ones, and builds the draft again. So what is missing, the suggested ID and the problems all take account of the answers.

## How a decision is recorded

```mermaid
sequenceDiagram
    participant P as Person
    participant A as Funding admin
    participant V as Funding validator
    participant F as Funding data API
    P->>A: Approves the draft
    A->>V: approve, with the scheme's ID
    V-->>A: The version of this approval
    Note over V: being-published
    A->>F: Adds the scheme
    alt It is added, or was already
        A->>V: published, for that version
        Note over V: approved
    else It is refused
        A->>V: not-published, for that version
        Note over V: waiting-for-review
    else No answer
        Note over V: Stays being-published
        P->>A: Finishes publishing, later
        A->>F: Adds the same scheme, with the same ID
    end
```

1. `service/DraftDecisionService` records who approved the draft, when, and the scheme's ID, before the scheme is sent anywhere. The database allows an ID on only one draft. The draft's new version says which approval it is, as a draft can be approved again after it is refused. What came of it is taken only for that version.
2. While a draft is being published it takes no answers, pages or other decision, and is not built again. So the scheme can only be sent again as it was, and the funding data API takes an ID once.
3. The draft keeps its pages, and they keep their copies. Those, the answers and the decision are the evidence for what was published.
4. When a draft waiting for review is read, its pages are compared with those of every rejected draft, in the way that likely matches compare pages. A home page counts as the same as itself here.

## How likely matches are found

1. When a draft waiting for review is read, `service/DraftService` asks `fundingdata/FundingDataClient` for the funding data API's published list. That is done before the transaction. A person is waiting, so it gives up after 2 seconds to connect or 4 to answer, well inside the Funding admin's 10 seconds. If the list cannot be read, the draft is given without it.
2. In a read-only transaction, the draft, its pages and the other drafts that are waiting for review or being published are read, with the other drafts' pages in one query.
3. `matching/SameScheme` compares the draft with each published scheme and each other draft: first their pages, then their names and providers. The rules come from the North East spike ([FF-121](https://gov-uk.atlassian.net/browse/FF-121)) and TPX's prototype, and the tests hold the cases they got wrong.
4. That is done after the transaction. The matches go into the answer, most alike first. They are not saved.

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
| A value is read only where the page labels it | A number or a date in a sentence can be about something else, such as a past round or the size of the whole fund. A missing value costs a person a minute. A wrong one that is marked clear may not be noticed |
| No browser, and no scripts are run | It is simpler and safer. A page that has no text until its scripts run is recorded as one we cannot read yet |
| The list of work is a table in the database, not a queue service | It survives a restart, it can be shown to staff as it is, and there is nothing more to run or pay for. It can move to a queue service on AWS if there is ever too much work for one copy |
| The pages of published schemes are not read as checks | A check has a person who asked for it, ends in a draft and is shown to staff. A run has none of those, and would fill the list of checks each week |
| A page is compared by its words, and not only by the values code reads | Code cannot read every value, such as a rule about who can apply. Comparing the words finds those changes too, at the cost of some that do not matter |
| Changes are proposed from a list of work of their own, not as each page is read | The result of a page is saved before anything else. If the proposal had to be made at the same moment, a failure of the API would either lose the change or have the page fetched again |
| Whether a proposed change is out of date is worked out each time it is read | Anyone can change a scheme at any time in the Funding admin, and the validator is not told. A mark that was saved would be wrong until something looked again |
| Approving a proposed change is recorded in one step, after the scheme is changed | A draft needs a step before as well, so that it cannot become two schemes. A change cannot be made twice, because the API takes it only against the version of the scheme the person was shown. If the record is never made, the proposal stays on the list and can be approved again. The cost is that a change can be published for a while with nobody on record here as having approved it |
| The funding data API is read each time a draft is built, not kept | A draft always matches the API as it is now, including a data item added since. It takes two short requests, once for each page read |
| Which details are for which type of funding is read from the funding data API | The API marks each detail that is only for one type of funding, such as the interest rate on a loan, in its published description (`x-for-type`). The validator reads the marks with the rest of the description, so it keeps no copy of the rule that could fall out of step |
| A value that a site puts in when it has no real one is marked unclear, by its exact value | Find a Grant gives grants that are open all year a closing date of 31 March 2030. Matching that date, and not any date far ahead, keeps the dates of real long-running grants clear. Another is added to the site's rules when one is found |
| Likely matches are worked out each time a draft is read, not saved with it or kept for a while | The published list and the other drafts change after a draft is built. A match saved with the draft, or a list kept for a minute, would miss a scheme published since, which is when two people are most likely to publish the same one. It costs one request to the API each time a person opens a draft |
| Likely matches only suggest | The same scheme is often listed under different names, and different schemes can share a page or a name. A wrong match costs a person a moment, and a wrongly joined scheme could hide one from businesses |
| A blank that a person left on purpose is recorded, and is not the same as no answer | In a published scheme, no closing date means no deadline and no area means the whole of the UK. If the two looked the same, a scheme could be published as open to all only because nobody had looked |
| A person's answers are refused if the draft has changed since they read it | A page may have been added, or someone else may have answered. Saving over that would lose it with nobody knowing |
| An approval is recorded before the scheme is published, not only after | If it were recorded only after, a failure between the two would leave a published scheme and an open draft. Someone could then change the ID and publish it again. Recorded first, the worst that can happen is a draft that has to be finished by pressing a button |
| The validator does not check a scheme's ID, or that every question is answered, when a draft is approved | The funding data API holds the rules for a scheme, and the Funding admin knows what a person has to answer. A copy of either here could fall out of step |
| The AI reader only suggests, and a value it read is never marked clear | A model can be wrong in ways that read well. Marked unclear, its value is never filled in for the person, and a scheme cannot be published until they have answered |
| Every value from the AI reader must come with words that are on the page, and one that does not is left out | A suggestion with no evidence asks the person to trust the model. Code can check that a sentence is on the page, and cannot check that a value is right |
| The AI reader is asked once for each copy, and its reply is kept as it was given | A draft is built again many times, sometimes while a person waits, and asking again would cost time and money and could change the draft in front of them. The reply as given shows what a model said, so results can be measured later. Checking it each time a draft is built uses the rules and the list of sectors as they are now |
| Switching the AI reader off also takes what it suggested out of drafts, the next time each is built | If a model starts to suggest badly, one setting must be enough to take its suggestions away from the people reviewing, with no change to the database. The replies stay saved, so switching it back on costs nothing |
| The AI reader is switched off unless a setting says otherwise, and a setting that is not known stops the validator starting | There is no approved route to an AI model yet. A mistake in the setting should not be taken for switched off, or for switched on |
| What each call to a model cost is kept apart from the reading | A reading is deleted with its draft. If its cost went too, deleting drafts would raise the monthly limit without anyone meaning it to |
| A call to a model that fails is not made again | A check has only so long to finish. A person can check the page again, and the draft says why it was not read |
| What the AI reader replied is removed with the copy of its page | The reply has sentences of the page in it, so it is kept no longer than the copy. The record that a call was made, and its size, stays |
| A draft is saved as one JSON document, not a table of values | It is built again whole whenever a page is added or a rule changes, and is read whole. Its shape follows the API's, which is expected to change in January |
| Drafts, their text and the copies of their pages are kept for now | How long to keep them is not agreed yet. Removing them on a guess made the validator harder to follow, as a draft without its copies cannot be built again. The team will decide with data protection colleagues |
| A person can delete a draft, and it is then gone | For now the drafts are an experiment, and failed checks crowd the list. Keeping deleted drafts in an archive may replace this later. An approved draft cannot be deleted, as it is the only record of who approved a scheme |
| A draft has at most 10 pages | Each is read again whenever one is added, so the work a draft can cause has a limit |
| Checks are done one at a time | It keeps to one request at a time for any site with no further rules. A slow site holds up the checks after it for a few minutes at most, and nobody is waiting on a page for them |
| A person is known by their short reference in the Funding admin | We are not approved to hold staff email addresses outside our own AWS account. The reference is enough to show who asked, and to limit how much one person can ask for |
| One running copy of the validator | The worker and the time between requests to a site both rely on it. A second copy would need both to change |
| CSRF protection is off | It protects a site that a browser signs in to with a cookie. This service has no cookies and no sessions, and a test checks that |

The design of the validator itself is being agreed in [FF-248](https://gov-uk.atlassian.net/browse/FF-248).
