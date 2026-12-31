# Runbook

How to look after the funding validator when it is running.

> **This is still being written.** The validator has only just been set up to deploy to Heroku. Sections marked "to be written" are filled in once there is experience of running it. Remove this note when none are left.

## The service at a glance

| | |
| --- | --- |
| What it does | Reads web pages about funding schemes, and prepares drafts for a person to review |
| Who uses it | The Funding admin, the staff website, and nothing else |
| What it needs | The funding data API, to build drafts |
| What happens if it is down | Staff cannot ask for checks or review drafts. Published schemes, Find funding and the rest of the Funding admin are not affected |
| Who owns it | The GOV.UK Business Find funding team (`@govuk-business/govuk-business-finding-funding-dev`) |
| Where it runs | The Heroku app `bus-find-funding-validator`, on one Basic dyno. Its address is on the `heroku` environment in GitHub (**Code > Deployments**) |
| Where its database is | Heroku Postgres, attached to the same app |
| Hours of support | To be written. It is a prototype, with no out of hours support |

## Is it healthy?

These need no token.

| Check | Healthy answer | What it tells you |
| ----- | -------------- | ----------------- |
| `GET /health` | Status 200, with `"status":"UP"` | It is running and can reach its database |
| `GET /health/liveness` | Status 200 | It is running |
| `GET /health/readiness` | Status 200 | It is ready for requests |
| `GET /info` | Status 200 | Which build is running |

## Logs

It writes one line for each request, and lines for each step of a check. The [README](../README.md#logs) lists the fields of the line for a request. A line about a check gives the identifier of the check in the `checks` table. Addresses of pages are never logged.

On Heroku, read them with `heroku logs --tail -a bus-find-funding-validator`. Heroku keeps only the most recent 1,500 lines.

These lines need no action:

| Message | What it means |
| ------- | ------------- |
| `GET /v1/checks/by-draft 200 in 12 ms`, and the like | One request |
| `Fetched a page` | The outcome of a fetch, with the identifier of its record in `page_fetches`. The address is in the record |
| `Checked a page` | The check is ready for review. It gives the draft its page is in |
| `A page will be tried again` | The check failed for a reason that may pass, given as `problem`. It is tried again after the time given as `in` |
| `Could not check a page` | The check has ended without the page being read, for the reason given as `problem`. The [README](../README.md#checks) lists the reasons |
| `Stopped part way through a check` | The validator was stopped while it was fetching a page. The check is started again once it is running |
| `A check was taken over part way through` | A check took more than four minutes, so it was started again. The later run records what came of it. If this happens often, the database or the funding data API is slow |
| `A draft was approved, and is being published` | A person approved a draft. The Funding admin is sending the scheme to the funding data API |
| `A draft was published` | The funding data API has the scheme |
| `A draft was not published, and is waiting for review again` | The funding data API refused the scheme. The Funding admin showed the person why |
| `A draft was rejected` | A person rejected a draft. The reason is in the record, not the log |
| `A draft was deleted` or `A check was deleted` | A person deleted it in the Funding admin, whose own log says who. It cannot be brought back |
| `Proposed a change` or `Updated a proposed change` | The page of a published scheme has changed, and a person can review what that means. `data items` can be empty |
| `Proposed closing a scheme, as its page has gone` or `as its closing date has passed` | A person can decide whether to close the scheme. Nothing has been closed |
| `The page of a published scheme has gone` | The site said so on two days. The schemes are given |
| `Withdrew a proposed change` or `Withdrew a proposal to close a scheme` | The reason for it no longer applied before anyone decided. For example, the page went back to what it said, or the scheme was closed or given a later date |
| `A proposed change was approved` | A person approved it, and the Funding admin has changed the scheme. Who it was is in the record, not the log |
| `A proposed change was rejected` | A person rejected it. The reason is in the record, not the log |
| `A proposed change was changed at the same moment` or `Another proposed change was added at the same moment` | A person decided about it as it was being updated, or two copies of the validator were running during a deploy. The page or the scheme is looked at again |
| `Removed copies of pages kept for P90D` | The removal of old copies, every six hours. It says how many were removed |
| `Read the pages of the drafts waiting for review again` | A developer asked for every draft to be built again. It says how many were built and how many were left as they were |

These lines need action:

| Message | What it means | What to do |
| ------- | ------------- | ---------- |
| `Unexpected error` | A request failed inside the validator, and the client was sent status 500. Its `http.request.id` matches the request's own line | Read the error that follows it. It is a fault in the validator |
| `Request failed with an error that nothing else handled` | The same, for an error before the request reached an endpoint | As for `Unexpected error` |
| `Refused a token that carries the write role` | A token was signed with a key that is not allowed to carry the write role. `labels.key_fingerprint` says whose key it was | Find out who holds the key, and why they issued a token with the write role |
| `A check could not be started, or what came of it could not be recorded` | Usually, the database could not be reached. The check is started again by itself | If it goes on, look at `/health` and the database |
| `A page could not be fetched` | `SITE_CONTACT` is not set, so no page is fetched. The check ends with `fetching-not-set-up` | Set `SITE_CONTACT`, and ask for the checks again |
| `Unexpected error in a check` | Fetching a page failed inside the validator. The check is tried again, as `validator-failed` | If it goes on, read the error. It is a fault in the validator |
| `A draft could not be built` | The funding data API could not be read, `FUNDING_DATA_API_ADDRESS` or `FUNDING_DATA_API_TOKEN` is not set, or there was a fault in the validator. The check is tried again in the first and last cases | For the funding data API, see [Checks are not ending](#checks-are-not-ending). For a fault, the check ends with `validator-failed`: if it goes on, read the error |
| `The funding data API could not be read` | A request to read the drafts again, or to keep a person's answers, was answered with status 503, because the API could not be read or is not set up | As for `funding-data-not-set-up` or `funding-data-not-available` in [Checks are not ending](#checks-are-not-ending) |
| `The published list could not be read, so a draft is shown without it` | The funding data API could not be read, or is not set up, when a person opened a draft. They cannot see which published schemes may be the same | As for `funding-data-not-set-up` or `funding-data-not-available` in [Checks are not ending](#checks-are-not-ending). Ask the person to open the draft again once it is fixed |
| `Could not tell the funding data API that a scheme's page has not changed` | The API could not be read, or did not take the day. Status 403 in the error means the token has only the read role. Status 400 means the scheme has just been given another page, which needs nothing doing | For 403, run the API's **Issue a token** workflow for `funding-validator`. Otherwise the next run sends a later day |
| `No change is proposed yet, as the funding data API could not be read` | A page of a published scheme has changed, and the API is down or does not accept the token. It is tried again every ten minutes and nothing is lost | As for `funding-data-not-set-up` or `funding-data-not-available` in [Checks are not ending](#checks-are-not-ending) |
| `No change could be proposed for a page that has changed` | A fault in the validator with one page, or the database could not be reached. That page is tried again after an hour, and later changes to it wait. The others go on | If it goes on, read the error |
| `Closing dates are not looked at yet, as the funding data API could not be read` | The API is down or does not accept the token. It is tried again every ten minutes | As for `funding-data-not-set-up` or `funding-data-not-available` in [Checks are not ending](#checks-are-not-ending) |
| `The closing date of a scheme could not be looked at` or `Closing dates could not be looked at` | A fault in the validator with one scheme, or the database could not be reached. It is tried again every ten minutes. The other schemes go on | If it goes on, read the error |
| `The changed pages of published schemes could not be looked for` | Usually, the database could not be reached. It is tried again by itself | If it goes on, look at `/health` and the database |
| `The funding data API could not be read, so nobody is told whether a proposed change is out of date` | As for a draft shown without the published list | As for a draft shown without the published list |
| `A draft kept changing, so it was not read again` | While drafts were read again, something else changed one of them twice, such as a page being added | Ask for the drafts to be read again |
| `Old copies of pages could not be removed` | A removal failed. It is tried again every six hours | If it goes on, copies are being kept for longer than was agreed. Read the error |

## Common tasks

### Deploy a new version

Merge the change to `main`. The **Test and deploy** workflow deploys it once the checks pass, and puts the previous version back by itself if the new one does not start or answer. To deploy `main` again without a change, run the workflow by hand from the Actions tab. The [README](../README.md#deploy-to-heroku) describes each step.

### Go back to the previous version

Run `heroku releases -a bus-find-funding-validator` to find the version to go back to, then `heroku rollback v<number> -a bus-find-funding-validator`. This puts back that version's images and its settings. So if the key or the token for the funding data API has been replaced since then, set it again as below. A database migration is not undone, which is why a migration must still work with the code that was live before it. See [Guidelines](../guidelines.md#changing-the-database).

Then revert the change on `main`, or the next deploy brings it back.

### Replace a token

| Token | How |
| ----- | --- |
| The Funding admin's, for the validator | Run **Issue the Funding admin's token** in this repository. The [README](../README.md#issue-the-funding-admins-token-on-heroku) has the steps |
| The validator's, for the funding data API | Run **Issue a token** in the funding data API's repository, for `funding-validator` |

The summary of each run gives the date the token expires. To be written: where the team records these dates, and who is reminded.

### The key the validator accepts

The validator on Heroku accepts tokens signed with one key, which can carry the write role. Its private key is the `TOKEN_PRIVATE_KEY` secret of the `write-tokens` environment in GitHub.

| Fingerprint | Added |
| ----------- | ----- |
| `66691b73dbb1bf53` | 23 December 2026 |

To see the fingerprint it has now: `heroku config:get TOKEN_WRITE_KEYS -a bus-find-funding-validator`.

### Replace the key

Do this at once if the private key, or a token signed with it, may have been seen by someone who should not have it. If it is planned, have a second person ready to approve the new token, so that the break is short.

1. Follow step 4 of [Setting it up](../README.md#setting-it-up). Heroku restarts the validator, and every token signed with the old key stops working.
2. Issue the Funding admin a new token. Until it has one, staff cannot ask for checks or review drafts.
3. Change the fingerprint above.

To stop the Funding admin using the validator at once, without waiting for a new key: `heroku config:unset TOKEN_WRITE_KEYS -a bus-find-funding-validator`.

### Backups

The database on Heroku is not backed up. If it is lost, so are the checks, the drafts and what people decided about them. Published schemes are not affected, because the funding data API holds those. Backups are set up when the validator moves to AWS.

Do not make a backup by hand without asking whether you may. The database holds copies of pages, which can have people's names in them, and Heroku stores backups in the United States, wherever the database is.

## A draft stays being published

The Funding admin did not learn whether the funding data API has the scheme, or could not tell the validator. No scheme is lost and none can be published twice. Anyone who can make changes opens the draft in the Funding admin and presses "Finish publishing". If that fails too, look at the funding data API's health check and log.

To list the drafts being published:

```sql
select id, scheme_id, decided_by, decided_at from drafts where state = 'being-published' order by decided_at;
```

## Checks are not ending

- Every check is `waiting`: the worker has stopped, or the validator has. Look for errors in the log, and restart the validator. No check is lost.
- One check is `being-checked` for more than three minutes, which is the longest that fetching the page and reading the funding data API can take: the validator stopped part way through it. It is started again four minutes after it was last started, up to five times in all.
- Every check ends with `fetching-not-set-up`: `SITE_CONTACT` is not set. Set it, and ask for the checks again.
- Every check ends with `funding-data-not-set-up`: `FUNDING_DATA_API_ADDRESS` or `FUNDING_DATA_API_TOKEN` is not set. Set them, and ask for the checks again.
- Checks end with `funding-data-not-available`: the funding data API is down, or does not accept the token. Its health check and its log say which. A token that has expired or lost its read role needs replacing.
- After a data item or a reading rule is added, drafts that are waiting for review are not changed until a developer calls `POST /v1/drafts/read-again`.

## Pages are not being fetched

- `SITE_CONTACT is not set` means just that. Set it to the agreed contact address.
- Many fetches from one site with the outcome `forbidden-by-site` or `refused` mean that the site does not want to be read. Do not try to get round it. Speak to its owner.
- If the owner of a site asks us to stop, stop asking for its pages, and then find out what was fetched from `page_fetches`.

## It does not start

It stops as it starts, with a message that names the setting, if:

- `TOKEN_PUBLIC_KEY` is missing, is not a public key or has other text in it
- `TOKEN_WRITE_KEYS` has anything that is not a fingerprint, or the fingerprint of a key that is not in `TOKEN_PUBLIC_KEY`
- `SITE_CONTACT` is set to something that is not a secure web address or an email address
- `FUNDING_DATA_API_ADDRESS` is not a secure web address with no path
- `FUNDING_DATA_API_TOKEN` has spaces or line breaks in it. The message never repeats the token
- `PAGE_COPIES_KEPT_FOR` is less than a day, or is not a length of time
- `AI_READER` is set to anything but `off`, `made-up`, `anthropic` or `gemini`. Leave it unset on Heroku
- `AI_READER_TIME_LIMIT`, `AI_READER_LONGEST_PAGE` or `AI_READER_MONTHLY_LIMIT` is out of range, or `ANTHROPIC_MODEL` or `GEMINI_MODEL` is not one the validator knows the price of
- `ANTHROPIC_API_KEY` or `GEMINI_API_KEY` has spaces or line breaks in it. The message never repeats the key
- `DATABASE_URL` cannot be read. The message never repeats the password

Heroku also stops it if it has not started listening within 60 seconds. If a migration fails, the release step fails and Heroku keeps the version that was live. The deploy job's log has the release step's log, and `heroku releases:output -a bus-find-funding-validator` shows it too.

## It is slow or runs out of memory

Look for `R14` (over its memory limit) or `R15` (stopped for going far over it) in Heroku's log. To be written, once there are measurements from Heroku.

## Contacts

To be written: who to tell, and where, when the validator is down.
