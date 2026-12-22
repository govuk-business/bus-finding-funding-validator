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

It writes one line for each request, and the details of any unexpected error. The [README](../README.md#logs) lists the fields. A line containing `Unexpected error` means a request failed inside the validator and the client was sent status 500. Its `http.request.id` matches the request's own line.

A line that says `Refused a token that carries the write role` means a token was signed with a key that is not allowed to carry it. `labels.key_fingerprint` says whose key it was.

A line that starts `Fetched a page` gives the outcome of a fetch and the identifier of its record in `page_fetches`. The address is in the record, not in the log.

`Old copies of pages could not be removed` means a removal failed. It is tried again every six hours. If it goes on, copies are being kept for longer than was agreed.

`The text could not be removed from old drafts` means that removal failed. It is tried again every six hours. If it goes on, text is being kept for longer than was agreed.

`A draft could not be built` means the funding data API could not be read, or `FUNDING_DATA_API_ADDRESS` or `FUNDING_DATA_API_TOKEN` is not set. The check is tried again in the first case.

`Checked a page`, `A page will be tried again` and `Could not check a page` each give the identifier of the check in the `checks` table, and the last two say why.

`A check could not be started, or what came of it could not be recorded` usually means the database could not be reached. The check is started again by itself.

## Checks are not ending

- Every check is `waiting`: the worker has stopped, or the validator has. Look for errors in the log, and restart the validator. No check is lost.
- One check is `being-checked` for more than two minutes: the validator stopped part way through it. It is started again four minutes after it was last started, up to five times in all.
- Every check ends with `fetching-not-set-up`: `SITE_CONTACT` is not set. Set it, and ask for the checks again.
- Every check ends with `funding-data-not-set-up`: `FUNDING_DATA_API_ADDRESS` or `FUNDING_DATA_API_TOKEN` is not set. Set them, and ask for the checks again.
- Checks end with `funding-data-not-available`: the funding data API is down, or does not accept the token. Its health check and its log say which. A token that has expired or lost its read role needs replacing.
- After a data item or a reading rule is added, drafts that are waiting for review are not changed until a developer calls `POST /v1/drafts/read-again`. Drafts whose copies have been removed, after 30 days, stay as they are.
- A member of staff cannot add a page to a draft, with "The copies of the draft's pages have been removed": the draft is over 30 days old. "The text from the draft's pages has been removed" means the same. Start a new draft from its pages.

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
- `PAGE_COPIES_KEPT_FOR`, `DRAFT_PAGE_COPIES_KEPT_FOR` or `DRAFT_TEXT_KEPT_FOR` is less than a day, or is not a length of time
- `DATABASE_URL` cannot be read. The message never repeats the password
