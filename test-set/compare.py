#!/usr/bin/env python3
"""
Puts what code read from each scheme's page beside what is published, for the amount, the areas and the sectors:

  test-set/compare.py ~/FF-287-test-set

It reads what fetch-pages.py saved in that folder, and writes comparison.csv there, which opens in Excel. A person who
knows the schemes fills in the last three columns. It also prints how many published values code alone read. Run it
again after fetching the pages again: it will not write over a table that is already there.
"""

import csv
import json
import sys
from html.parser import HTMLParser
from pathlib import Path

HERE = Path(__file__).resolve().parent
LISTS = json.loads((HERE.parent / "src/test/resources/funding-data/lists.json").read_text())
AREA_NAMES = {area["code"]: area["name"] for area in LISTS["areas"]}
SECTOR_NAMES = {sector["code"]: sector["name"] for sector in LISTS["sectors"]}
ITEMS = ("amount", "areas", "sectors")
MARKS = {
    "clear": "Clear",
    "unclear": "Unclear",
    "page-does-not-say": "Not found",
    "for-person-to-decide": "Left for a person",
}


class Words(HTMLParser):
    """
    Finds whether a page has any words of its own, so not in its menus or its footer, which a reader is not given. A
    page that its site builds in the browser has none
    """

    def __init__(self):
        super().__init__()
        self.inside = []
        self.any = False

    def handle_starttag(self, tag, attrs):
        if tag in ("body", "script", "style", "nav", "footer"):
            self.inside.append(tag)

    def handle_endtag(self, tag):
        if self.inside and self.inside[-1] == tag:
            self.inside.pop()

    def handle_data(self, data):
        if self.inside == ["body"] and data.strip():
            self.any = True


def has_words(copy):
    words = Words()
    words.feed(copy)
    return words.any


def plain(item, value):
    """A value with nothing in it left out, in a set order, so that two of them can be compared"""
    if not value:
        return None
    if item == "sectors":
        return sorted(value)
    # A least amount of nothing is kept, as it is not the same as none given
    kept = {key: sorted(part) if isinstance(part, list) else part for key, part in value.items() if part not in (None, [])}
    return kept or None


def pounds(number):
    return f"£{number:,}"


def in_words(item, value):
    if not value:
        return ""
    if item == "sectors":
        return ", ".join(SECTOR_NAMES.get(code, code) for code in value)
    if item == "areas":
        return "; ".join(", ".join(AREA_NAMES.get(place, place) for place in places) for places in value.values())
    least, most = value.get("min"), value.get("max")
    if least is not None and most is not None:
        return pounds(least) if least == most else f"{pounds(least)} to {pounds(most)}"
    return f"Up to {pounds(most)}" if most is not None else f"From {pounds(least)}"


def for_excel(text):
    """Words from an outside page, so that Excel shows them and never runs them as a formula"""
    return "'" + text if text.startswith(("=", "+", "-", "@", "\t", "\r")) else text


def compared(published, read, mark):
    """What came of code's reading of one data item, as one of the kinds that are counted"""
    if mark == "clear":
        return "the same" if read == [published] else "different"
    if published and published in read:
        return "the same, but not sure"
    return "not sure" if read else "none"


def main():
    if len(sys.argv) != 2:
        sys.exit("Give the folder that fetch-pages.py saved to")
    folder = Path(sys.argv[1]).expanduser()
    checks = json.loads((folder / "checks.json").read_text())
    schemes = json.loads((HERE / "published-schemes.json").read_text())["schemes"]
    rows, without = [], []
    counts = {item: {} for item in ITEMS}
    for scheme in schemes:
        check = checks.get(scheme["id"])
        if check is None or check["state"] not in ("ready-for-review", "could-not-be-checked"):
            sys.exit(f"{scheme['id']} has not been checked yet. Run fetch-pages.py again")
        if check["state"] != "ready-for-review":
            without.append((scheme, check.get("reason") or check["state"]))
            continue
        if not has_words((folder / "pages" / f"{scheme['id']}.html").read_text()):
            without.append((scheme, "the page has no words until a browser builds it"))
            continue
        draft = json.loads((folder / "drafts" / f"{scheme['id']}.json").read_text())
        address = draft["pages"][0]["address"]
        for item in ITEMS:
            found = draft["items"][item]
            published = plain(item, scheme[item])
            read = [plain(item, one["value"]) for one in found["values"]]
            result = compared(published, read, found["mark"])
            tally = counts[item].setdefault("published" if published else "not published", {})
            tally[result] = tally.get(result, 0) + 1
            rows.append(
                {
                    "Scheme": scheme["name"],
                    "ID": scheme["id"],
                    "Page": address,
                    "Sent on from": scheme["url"] if address != scheme["url"] else "",
                    "Data item": item.capitalize(),
                    "Published": in_words(item, published) or "Nothing published",
                    "Read by code": " / ".join(
                        in_words(item, one) or found_value["asRead"] or "Does not fit"
                        for one, found_value in zip(read, found["values"])
                    )
                    or "Nothing",
                    "Mark": MARKS.get(found["mark"], found["mark"]),
                    "Words code read": " / ".join(e["text"] or "" for one in found["values"] for e in one["evidence"]),
                    "To decide": "No" if result == "the same" else "Yes",
                    "What the page says": "",
                    "Is the published value out of date?": "",
                    "Notes": "",
                }
            )

    print(f"{len(schemes) - len(without)} of {len(schemes)} schemes have a page to use. These do not:")
    for scheme, reason in without:
        print(f"  {scheme['id']}: {reason}: {scheme['url']}")
    for item in ITEMS:
        for kind, tally in sorted(counts[item].items(), reverse=True):
            print(f"{item.capitalize()}, {kind} ({sum(tally.values())}): ", end="")
            print(", ".join(f"{result} {count}" for result, count in sorted(tally.items())))

    if not rows:
        sys.exit("No scheme has a page to use, so there is no table")
    table = folder / "comparison.csv"
    if table.exists():
        sys.exit(f"{table} is there already, and may have a person's decisions in it. Move it first for a new one")
    # Excel needs the mark at the start of the file to show a pound sign
    with table.open("w", encoding="utf-8-sig", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows({column: for_excel(text) for column, text in row.items()} for row in rows)
    print(f"{len(rows)} rows are in {table}, {sum(row['To decide'] == 'Yes' for row in rows)} of them to decide")


if __name__ == "__main__":
    main()
