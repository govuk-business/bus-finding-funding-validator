#!/usr/bin/env python3
"""
Asks a validator on this laptop to check the page of each published scheme, and saves what came of it:

  VALIDATOR_TOKEN="$(scripts/local-token.sh --write)" \
    test-set/fetch-pages.py --validator http://localhost:8082 --database test_set --to ~/FF-287-test-set

The folder given with --to then holds, for each scheme, the copy of its page (pages/ID.html) and the draft built from
it (drafts/ID.json), and checks.json, which says what came of every check. It must be outside this repository, because
copies of other people's pages are not kept in it.

The validator decides what is fetched and how fast, as for any check. One person can ask for 30 checks in an hour, so
this waits when the validator says so, and takes a little over an hour. If it is stopped, run it again: it carries on
from where it was. See README.md in this folder for how to start the validator for it.

Uses only what comes with Python 3, and Docker to read the copies from the validator's local database.
"""

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPOSITORY = HERE.parent
ENDED = ("ready-for-review", "could-not-be-checked")
# Every check would end this way, so there is no use in asking for more
NOT_SET_UP = ("fetching-not-set-up", "funding-data-not-set-up", "funding-data-not-available")


class Validator:
    def __init__(self, address, token):
        self.address = address.rstrip("/")
        self.token = token

    def call(self, path, body=None):
        """The answer, waiting first for as long as the validator asks if there have been too many checks"""
        while True:
            request = urllib.request.Request(self.address + path, headers={"Authorization": f"Bearer {self.token}"})
            if body is not None:
                request.data = json.dumps(body).encode()
                request.add_header("Content-Type", "application/json")
                request.add_header("X-Requested-By", "test-set")
            try:
                with urllib.request.urlopen(request, timeout=30) as answer:
                    return json.load(answer)
            except urllib.error.HTTPError as error:
                if error.code != 429:
                    sys.exit(f"The validator returned {error.code} for {path}: {error.read().decode()[:500]}")
                wait = int(error.headers.get("Retry-After", "60")) + 1
                print(f"The validator says to wait {(wait + 59) // 60} minutes before asking for more", flush=True)
                time.sleep(wait)


def copy_of(check_id, database):
    """The copy of the page a check read. The validator never sends it to anyone, so it comes from the database"""
    query = f"select f.copy from page_fetches f join checks c on c.page_fetch_id = f.id where c.id = '{check_id}'"
    command = ["docker", "compose", "exec", "-T", "postgres"]
    command += ["psql", "-U", "validator", "-d", database, "-At", "-v", "ON_ERROR_STOP=1", "-c", query]
    done = subprocess.run(command, cwd=REPOSITORY, stdin=subprocess.DEVNULL, capture_output=True, text=True, check=True)
    copy = done.stdout.removesuffix("\n")
    if not copy:
        sys.exit(f"The database {database} has no copy for the check {check_id}. Is it this validator's database?")
    return copy


def save(file, text):
    """Saves the whole of a file or none of it, so that stopping part way leaves nothing broken"""
    unfinished = file.with_name(file.name + ".unfinished")
    unfinished.write_text(text)
    unfinished.replace(file)


def in_repository(folder):
    """Compares folders and not their names, as a Mac takes capital and small letters in a name as the same"""
    return any(one.exists() and one.samefile(REPOSITORY) for one in (folder, *folder.parents))


def main():
    options = argparse.ArgumentParser(description="Fetches the page of each published scheme through the validator")
    options.add_argument("--validator", required=True, help="the address of a validator on this laptop")
    options.add_argument("--database", required=True, help="the name of that validator's local database")
    options.add_argument("--to", required=True, type=Path, help="the folder to save to, outside this repository")
    given = options.parse_args()
    folder = given.to.expanduser().resolve()
    if in_repository(folder):
        sys.exit("Copies of pages are not kept in this repository. Give a folder outside it")
    if not os.environ.get("VALIDATOR_TOKEN"):
        sys.exit("Set VALIDATOR_TOKEN to a token with the write role, from scripts/local-token.sh --write")
    validator = Validator(given.validator, os.environ["VALIDATOR_TOKEN"])
    for name in ("pages", "drafts"):
        (folder / name).mkdir(parents=True, exist_ok=True)

    record = folder / "checks.json"
    checks = json.loads(record.read_text()) if record.exists() else {}
    schemes = json.loads((HERE / "published-schemes.json").read_text())["schemes"]
    for number, scheme in enumerate(schemes, 1):
        name = scheme["id"]
        check = checks.get(name)
        # A page that took too long is asked for again, as the laptop may have been asleep or not connected
        if check is None or check.get("reason") == "timed-out":
            check = validator.call("/v1/checks", {"address": scheme["url"]})
        while check["state"] not in ENDED:
            checks[name] = check
            save(record, json.dumps(checks, indent=2) + "\n")
            time.sleep(3)
            check = validator.call(f"/v1/checks/{check['id']}")
        if check.get("reason") in NOT_SET_UP:
            checks.pop(name, None)
            save(record, json.dumps(checks, indent=2) + "\n")
            sys.exit(f"The validator is not ready to build drafts: {check['reason']}. See README.md in this folder")
        page, draft = folder / "pages" / f"{name}.html", folder / "drafts" / f"{name}.json"
        if check["state"] == "ready-for-review" and not (page.exists() and draft.exists()):
            save(page, copy_of(check["id"], given.database))
            save(draft, json.dumps(validator.call(f"/v1/drafts/{check['draftId']}"), indent=2, ensure_ascii=False) + "\n")
        checks[name] = check
        save(record, json.dumps(checks, indent=2) + "\n")
        print(f"{number} of {len(schemes)}: {name}: {check.get('reason') or check['state']}", flush=True)

    failed = [name for name, check in checks.items() if check["state"] != "ready-for-review"]
    print(f"{len(checks) - len(failed)} pages were read and {len(failed)} were not")


if __name__ == "__main__":
    main()
