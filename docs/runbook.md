# Runbook

How to look after the funding validator when it is running.

> **The validator is not deployed yet**, so this has only what is true of it anywhere. Deploying, going back to an earlier version, keys, backups and contacts are to be written with the first deployment.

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

These lines need no action:

| Message | What it means |
| ------- | ------------- |
| `GET /v1/checks 200 in 12 ms`, and the like | One request |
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
| `A draft kept changing, so it was not read again` | While drafts were read again, something else changed one of them twice, such as a page being added | Ask for the drafts to be read again |
| `Old copies of pages could not be removed` | A removal failed. It is tried again every six hours | If it goes on, copies are being kept for longer than was agreed. Read the error |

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
- `DATABASE_URL` cannot be read. The message never repeats the password
