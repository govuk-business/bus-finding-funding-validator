# Requests for calling the validator

`validator.http` holds requests for the HTTP Client built into IntelliJ IDEA. Each checks its own answer.

1. Start the validator, as [Getting started](../docs/getting-started.md) shows.
2. Run `scripts/local-token.sh`, or `scripts/local-token.sh --write` for a token that can change things. It saves the token in `http/http-client.private.env.json`, which git ignores and only you can read. The token lasts a day.
3. Open `validator.http` in IntelliJ, choose the environment `local` at the top of the editor, and run the requests.
