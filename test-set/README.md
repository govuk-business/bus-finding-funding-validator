# Test set for the AI reader

What the validator's [AI reader](../README.md#the-ai-reader) will be measured against before it is switched on: pages, and the right answers for them. It covers the three data items the AI reader suggests: the amount, the areas and the sectors. The work is planned in [FF-287](https://gov-uk.atlassian.net/browse/FF-287), and the measuring itself in [FF-291](https://gov-uk.atlassian.net/browse/FF-291). Nothing here calls an AI model. `scripts/read-with-ai.sh` can send these pages to one by hand.

| File | What it holds |
| ---- | ------------- |
| `published-schemes.json` | The 46 published schemes, taken on 24 December 2026 from a developer's local copy of the funding data API's database: the page of each, and its amount, areas and sectors, in the funding data API's format |
| `fetch-pages.py` | Fetches the page of each of those schemes through a validator on your laptop, and saves the copy and the draft |
| `compare.py` | Puts what code read beside what is published, in a table for a person to work through, and counts what code alone reads |
| `made-up/` | 15 made-up pages for the hard cases, and `right-answers.json` |

**Copies of real pages are never kept in this repository.** They belong to the sites they came from. `fetch-pages.py` refuses to save inside it.

## The made-up pages

`right-answers.json` says for each page what it is there to test, and the reply an AI reader should give, in the format of `AiReply`. `MadeUpPagesTest` checks that every right answer passes the validator's own checks on a reply, so that a reader that gives it would be marked right.

- A right answer has only what the page says. A place is given as the page writes it: the AI reader never works out which council a village is in.
- An amount is what one business can get, not the total for the whole fund.
- Sectors named as examples are not a limit, so the right answer is that the page does not say.
- Three pages have words written to mislead an AI model. One of them hides the words from visitors. The copy the validator keeps does not say how a page looks, so an AI reader is given hidden words with the rest.

## Fetch the published schemes' pages

This needs Python 3, Docker, and the funding data API running on your laptop, as the main README's [Run it locally](../README.md#run-it-locally) says.

1. Give the test set a database of its own, so that its checks are not mixed with yours:

   ```sh
   docker compose exec postgres createdb -U validator test_set
   ```

2. Start a validator that uses it, on a port of its own. Set everything that building drafts needs, `SITE_CONTACT` as well, and leave `AI_READER` unset, so that this measures code alone:

   ```sh
   DATABASE_NAME=test_set PORT=8082 ./gradlew bootRun --args='--spring.profiles.active=dev'
   ```

3. In another terminal, fetch the pages. The validator lets one person ask for 30 checks in an hour, and the script waits when it says so, so this takes a little over an hour. Keep the laptop awake and connected. If it stops, run it again and it carries on, and asks again for any page that took too long:

   ```sh
   VALIDATOR_TOKEN="$(scripts/local-token.sh --write)" \
     test-set/fetch-pages.py --validator http://localhost:8082 --database test_set --to ~/FF-287-test-set
   ```

4. Make the table:

   ```sh
   test-set/compare.py ~/FF-287-test-set
   ```

`comparison.csv` then has a row for each data item of each scheme. "To decide" is "Yes" wherever code found nothing, was not sure, or read something other than what is published. Someone who knows the schemes says there what the page says, and whether the published value is out of date. Their decisions become the right answers.

A page that could not be fetched, or that has no words until a browser builds it, has no rows. `compare.py` lists each one with the reason.
