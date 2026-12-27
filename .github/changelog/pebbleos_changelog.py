"""Turns Core's public PebbleOS changelog page into the version list for the app.

fetch_and_update.sh fetches the page and runs `update` on it. The page has one <article> per
version: its <h2> reads "PebbleOS X.Y.Z", and its <aside> holds the date, followed by "Shipped in
X.Y.Z" when the version reached the public as part of a later one. The list is the page's LIST_SIZE
highest versions. A page is refused when it is over MAX_PAGE_BYTES, not in UTF-8 or not readable as
HTML, when an entry reads differently, repeats a version or is not closed, when it has fewer than
LIST_SIZE entries, or when its highest version is marked as shipped in another.

`update` keeps the previous list when the fetch or parse fails, or when more than MAX_REMOVED
versions are gone from the range the new list covers. It then exits 1, except that a network failure
(NETWORK_EXITS) or a 5xx status exits 0 with a warning while the last successful update is at most
FAIL_AFTER old. `publish` checks the list `update` produced again, against the list on the
branch and the clock, and writes it. Messages name entries by position and quote nothing from the
page but version numbers.
"""

import argparse
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from html.parser import HTMLParser

# The page's earlier address, the only source the app accepts (SOURCE in PebbleOsChangelogList.kt).
SOURCE = "https://ndocs.repebble.com/pebbleos-changelog"
SCHEMA = 1
# The app compares the list with GitHub's 20 newest releases (PAGE_SIZE in GithubReleases.kt).
LIST_SIZE = 20
MAX_REMOVED = 2
FAIL_AFTER = timedelta(hours=36)
# The saved page is bounded again here: see the curl call in fetch_and_update.sh.
MAX_PAGE_BYTES = 5 * 1024 * 1024
# curl's exit codes for a failed lookup, connection, TLS handshake or transfer, and for a timeout
# (tag curl-8_18_0, docs/cmdline-opts/_EXITCODES.md).
NETWORK_EXITS = {6, 7, 16, 18, 28, 35, 52, 55, 56, 92}

# The app reads version parts as 32-bit integers.
VERSION_PART = r"(?:0|[1-9][0-9]{0,8})"
VERSION = rf"{VERSION_PART}\.{VERSION_PART}\.{VERSION_PART}"
LISTED_VERSION = re.compile(VERSION)
HEADING = re.compile(rf"PebbleOS ({VERSION})")
DATE_AND_LABEL = re.compile(rf"[A-Z][a-z]+ [0-9]{{1,2}}, [0-9]{{4}} ?(Shipped in {VERSION})?")
TIMESTAMP = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")
TIMESTAMP_FORMAT = "%Y-%m-%dT%H:%M:%SZ"
CLOCK_SKEW = timedelta(minutes=10)
# The app refuses a list file over this size (MAX_LIST_BYTES in PebbleOsChangelogList.kt).
MAX_LIST_BYTES = 64 * 1024


class ParseError(Exception):
    pass


class FetchError(Exception):
    """The fetch failed in the network or with a 5xx status."""


class _EntryReader(HTMLParser):
    """Collects the <h2> and <aside> text of each <article>."""

    def __init__(self):
        super().__init__()
        self.entries = []
        self._entry = None
        self._field = None

    def handle_starttag(self, tag, attrs):
        if tag == "article":
            self._refuse_open_entry()
            self._entry = {"h2": [], "aside": []}
        elif self._entry is not None and tag in self._entry:
            self._field = tag

    def handle_endtag(self, tag):
        if tag == "article" and self._entry is not None:
            self.entries.append({field: " ".join("".join(texts).split()) for field, texts in self._entry.items()})
            self._entry = None
        if tag in ("article", self._field):
            self._field = None

    def handle_data(self, data):
        if self._field is not None:
            self._entry[self._field].append(data)

    def close(self):
        super().close()
        self._refuse_open_entry()

    def _refuse_open_entry(self):
        if self._entry is not None:
            raise ParseError(f"entry {len(self.entries) + 1} is not closed")


def _version_key(version):
    return tuple(int(part) for part in version.split("."))


def _load_page(path):
    with open(path, "rb") as f:
        data = f.read(MAX_PAGE_BYTES + 1)
    if len(data) > MAX_PAGE_BYTES:
        raise ParseError(f"the page is over {MAX_PAGE_BYTES} bytes")
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        raise ParseError("the page is not UTF-8")


def parse_versions(html):
    """The LIST_SIZE highest versions the page names, or all of them if fewer, newest first."""
    reader = _EntryReader()
    try:
        reader.feed(html)
        reader.close()
    except AssertionError:
        # Its message can quote the page (CPython v3.12.3, Lib/_markupbase.py, parse_marked_section).
        raise ParseError("the page's HTML cannot be read")
    labels = {}
    for number, entry in enumerate(reader.entries, 1):
        heading = HEADING.fullmatch(entry["h2"])
        date_and_label = DATE_AND_LABEL.fullmatch(entry["aside"])
        if not heading:
            raise ParseError(f"entry {number} has an unexpected heading")
        if not date_and_label:
            raise ParseError(f"entry {number} has an unexpected date or label")
        version = heading.group(1)
        if version in labels:
            raise ParseError(f"entry {number} repeats a version")
        labels[version] = date_and_label.group(1)
    versions = sorted(labels, key=_version_key, reverse=True)[:LIST_SIZE]
    if versions and labels[versions[0]]:
        raise ParseError("the highest version is marked as shipped in another")
    return versions


def check_update(versions, previous):
    """The previous list's versions that are gone from the range `versions` covers.

    Raises when the update must not go out.
    """
    if len(versions) != LIST_SIZE:
        raise ParseError(f"{len(versions)} versions, expected {LIST_SIZE}")
    before = previous.get("versions", []) if previous else []
    lowest = _version_key(versions[-1])
    removed = [v for v in before if v not in versions and _version_key(v) > lowest]
    if len(removed) > MAX_REMOVED:
        raise ParseError(f"{len(removed)} listed versions are gone from the page: {', '.join(removed)}")
    return removed


def check_listed(listed):
    """Raises unless `listed` has the shape `update` writes."""
    if not isinstance(listed, dict) or set(listed) != {"schema", "source", "checkedAt", "versions"}:
        raise ParseError("unexpected keys in the list")
    if type(listed["schema"]) is not int or listed["schema"] != SCHEMA or listed["source"] != SOURCE:
        raise ParseError("unexpected schema or source in the list")
    if not isinstance(listed["checkedAt"], str) or not TIMESTAMP.fullmatch(listed["checkedAt"]):
        raise ParseError("unexpected checkedAt in the list")
    try:
        _timestamp(listed["checkedAt"])
    except ValueError:
        raise ParseError("unexpected checkedAt in the list")
    versions = listed["versions"]
    if not isinstance(versions, list) or not all(isinstance(v, str) and LISTED_VERSION.fullmatch(v) for v in versions):
        raise ParseError("unexpected versions in the list")
    if versions != sorted(set(versions), key=_version_key, reverse=True):
        raise ParseError("the list's versions are not unique and newest first")


def _timestamp(value):
    return datetime.strptime(value, TIMESTAMP_FORMAT).replace(tzinfo=timezone.utc)


def _load_list(list_path):
    try:
        with open(list_path, encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return None


def _list_text(listed):
    return json.dumps(listed, indent=2) + "\n"


def check_size(listed):
    size = len(_list_text(listed).encode("utf-8"))
    if size > MAX_LIST_BYTES:
        raise ParseError(f"the list would be {size} bytes, over {MAX_LIST_BYTES}")


def _write_list(list_path, listed):
    with open(list_path, "w", encoding="utf-8") as f:
        f.write(_list_text(listed))


def run_update(page_path, curl_exit, status, list_path, now, out=sys.stdout):
    previous = _load_list(list_path)
    try:
        # A transfer that broke off can still report status 200.
        if curl_exit in NETWORK_EXITS:
            raise FetchError(f"curl exit {curl_exit}")
        if curl_exit:
            raise ParseError(f"curl exit {curl_exit}")
        if status.startswith("5"):
            raise FetchError(f"HTTP {status}")
        if status != "200":
            raise ParseError(f"HTTP {status}")
        versions = parse_versions(_load_page(page_path))
        removed = check_update(versions, previous)
    except (FetchError, ParseError, ValueError, OSError, AttributeError, TypeError, KeyError, MemoryError) as e:
        last = previous.get("checkedAt") if previous else None
        if isinstance(e, FetchError) and last and _timestamp(now) - _timestamp(last) <= FAIL_AFTER:
            print(f"::warning::Changelog list not updated ({e}); last updated {last}", file=out)
            return 0
        print(f"::error::Changelog list not updated ({e}); last updated {last or 'never'}", file=out)
        return 1

    if removed:
        print(f"::warning::No longer on the changelog: {', '.join(removed)}", file=out)
    _write_list(list_path, {"schema": SCHEMA, "source": SOURCE, "checkedAt": now, "versions": versions})
    print(f"{len(versions)} versions, newest {versions[0]}", file=out)
    return 0


def run_publish(listed_json, list_path, now, out=sys.stdout):
    previous = _load_list(list_path)
    try:
        listed = json.loads(listed_json)
        check_listed(listed)
        check_size(listed)
        check_update(listed["versions"], previous)
        checked_at = _timestamp(listed["checkedAt"])
        if checked_at > _timestamp(now) + CLOCK_SKEW:
            raise ParseError(f"checkedAt {listed['checkedAt']} is in the future")
    except (ParseError, ValueError, TypeError, KeyError, RecursionError, MemoryError) as e:
        print(f"::error::Changelog list not published ({e})", file=out)
        return 1
    if previous and checked_at <= _timestamp(previous["checkedAt"]):
        print(f"Not published: the branch already has a list from {previous['checkedAt']}", file=out)
        return 0
    _write_list(list_path, listed)
    return 0


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    update = commands.add_parser("update")
    update.add_argument("--page", required=True, help="the saved page")
    update.add_argument("--curl-exit", required=True, type=int)
    update.add_argument("--status", required=True, help="the HTTP status")
    update.add_argument("--list", required=True)
    update.add_argument("--now", required=True)
    publish = commands.add_parser("publish", help="reads the list from stdin")
    publish.add_argument("--list", required=True)
    publish.add_argument("--now", required=True)
    args = parser.parse_args()
    if args.command == "update":
        return run_update(args.page, args.curl_exit, args.status, args.list, args.now, out=sys.stdout)
    return run_publish(sys.stdin.read(), args.list, args.now)


if __name__ == "__main__":
    sys.exit(main())
