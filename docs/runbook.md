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

## It does not start

It stops as it starts, with a message that names the setting, if:

- `TOKEN_PUBLIC_KEY` is missing, is not a public key or has other text in it
- `TOKEN_WRITE_KEYS` has anything that is not a fingerprint, or the fingerprint of a key that is not in `TOKEN_PUBLIC_KEY`
- `DATABASE_URL` cannot be read. The message never repeats the password
