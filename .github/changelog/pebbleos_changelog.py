"""Turns Core's public PebbleOS changelog page into the version list for the app.

fetch_and_update.sh fetches the page with Notion's loadPageChunk call, one chunk per request, and
runs `update` on the saved responses. `request` writes each request body, from the second chunk on
with the cursor the previous response returned, and writes none once that response cannot be read,
its cursor is empty or unexpected, or MAX_CHUNKS chunks have been fetched. The page has
EXPECTED_TABLES tables, and each of their rows names one version in a cell whose trimmed text is
"PebbleOS vX.Y.Z" (whitespace next to the dots allowed), optionally with "/N" patch suffixes
("v4.19.1/2" is 4.19.1 and 4.19.2) or a build suffix ("-core59"). Versions with a build suffix are
skipped. Responses over MAX_RESPONSE_BYTES or not in UTF-8, whose last cursor is not the empty one,
in which a block differs between chunks, with another number of tables, or with a row that is
missing, lacks exactly one such cell or names a version part above MAX_VERSION_PART are refused.

`update` keeps the previous list when the fetch or parse fails, when more than MAX_REMOVED versions
would disappear from it, or when the new list would be over MAX_LIST_BYTES. It then exits 0 with a
warning while the last successful update is at most FAIL_AFTER old, and 1 otherwise. `publish`
checks the list `update` produced again, against the list on the branch and the clock, and writes
it. Messages name rows and chunks by position, and `request` prints nothing, so no text from the
page reaches the run log.
"""

import argparse
import json
import re
import sys
from datetime import datetime, timedelta, timezone

SOURCE = "https://ndocs.repebble.com/pebbleos-changelog"
SCHEMA = 1
EXPECTED_TABLES = 2
MIN_VERSIONS = 20
MAX_REMOVED = 2
FAIL_AFTER = timedelta(hours=36)
PAGE_ID = "25efbb55-ea84-801d-a04b-fcf73c9346e1"
CHUNK_LIMIT = 100
MAX_CHUNKS = 4
# Bounds on a cursor the workflow sends back to Core's server.
MAX_CURSOR_FRAMES = 8
MAX_CURSOR_INDEX = 9999
# Saved responses are bounded again here: see the curl call in fetch_and_update.sh.
MAX_RESPONSE_BYTES = 5 * 1024 * 1024
UUID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

VERSION_CELL = re.compile(r"PebbleOS\s*v(\d+)\s*\.\s*(\d+)\s*\.\s*(\d+)((?:/\d+)*)(-[A-Za-z0-9]+)?")
LISTED_VERSION = re.compile(r"(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})")
# The app reads version parts as 32-bit integers.
MAX_VERSION_PART = 999_999_999
TIMESTAMP = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")
TIMESTAMP_FORMAT = "%Y-%m-%dT%H:%M:%SZ"
CLOCK_SKEW = timedelta(minutes=10)
# The app refuses a list file over this size (MAX_LIST_BYTES in PebbleOsChangelogList.kt).
MAX_LIST_BYTES = 64 * 1024


class ParseError(Exception):
    pass


def _record(entry):
    # Records arrive as {"value": {"value": {...}}}; a single level is accepted as well.
    value = entry.get("value") if isinstance(entry, dict) else None
    if isinstance(value, dict) and isinstance(value.get("value"), dict):
        return value["value"]
    return value if isinstance(value, dict) else {}


def _cell_text(row, column):
    segments = row.get("properties", {}).get(column, [])
    return "".join(s[0] for s in segments if isinstance(s, list) and s and isinstance(s[0], str)).strip()


def _version_key(version):
    return tuple(int(part) for part in version.split("."))


def _is_uuid(value):
    return isinstance(value, str) and UUID.fullmatch(value) is not None


def _is_cursor_frame(frame):
    return (isinstance(frame, dict) and {"table", "id", "index"} <= set(frame) <= {"table", "id", "index", "spaceId"}
            and frame["table"] == "block" and _is_uuid(frame["id"])
            and type(frame["index"]) is int and 0 <= frame["index"] <= MAX_CURSOR_INDEX
            and ("spaceId" not in frame or _is_uuid(frame["spaceId"])))


def _load_response(path, number):
    with open(path, "rb") as f:
        data = f.read(MAX_RESPONSE_BYTES + 1)
    if len(data) > MAX_RESPONSE_BYTES:
        raise ParseError(f"response {number} is over {MAX_RESPONSE_BYTES} bytes")
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        raise ParseError(f"response {number} is not UTF-8")
    return json.loads(text)


def next_cursor(chunk):
    """The cursor that requests the chunk after `chunk`, or None when the page has ended."""
    cursor = chunk.get("cursor") if isinstance(chunk, dict) else None
    if not isinstance(cursor, dict) or set(cursor) != {"stack"} or not isinstance(cursor["stack"], list):
        raise ParseError("unexpected cursor")
    stack = cursor["stack"]
    if not stack:
        return None
    if not all(isinstance(level, list) and level for level in stack):
        raise ParseError("unexpected cursor")
    frames = [frame for level in stack for frame in level]
    if len(frames) > MAX_CURSOR_FRAMES or not all(map(_is_cursor_frame, frames)):
        raise ParseError("unexpected cursor")
    return {"stack": stack}


def request_body(chunk_number, cursor):
    return {"pageId": PAGE_ID, "limit": CHUNK_LIMIT, "cursor": cursor, "chunkNumber": chunk_number,
            "verticalColumns": False}


def merge_chunks(chunks):
    """One response with every chunk's blocks and the last chunk's cursor."""
    blocks = {}
    for number, chunk in enumerate(chunks, 1):
        try:
            chunk_blocks = chunk["recordMap"]["block"]
        except (KeyError, TypeError):
            raise ParseError(f"no recordMap.block in response {number}")
        for block_id, entry in chunk_blocks.items():
            earlier = blocks.setdefault(block_id, entry)
            if json.dumps(earlier, sort_keys=True) != json.dumps(entry, sort_keys=True):
                raise ParseError(f"a block in response {number} differs from an earlier response")
    return {"cursor": chunks[-1].get("cursor"), "recordMap": {"block": blocks}}


def parse_versions(page):
    """The main-line versions the page's tables name, newest first."""
    try:
        blocks = page["recordMap"]["block"]
    except (KeyError, TypeError):
        raise ParseError("no recordMap.block in the response")
    if page.get("cursor") != {"stack": []}:
        raise ParseError("the response has no cursor or is incomplete")
    tables = [t for t in map(_record, blocks.values()) if t.get("type") == "table"]
    if len(tables) != EXPECTED_TABLES:
        raise ParseError(f"{len(tables)} tables on the page, expected {EXPECTED_TABLES}")
    versions = set()
    for table_number, table in enumerate(tables, 1):
        columns = table.get("format", {}).get("table_block_column_order", [])
        for row_number, row_id in enumerate(table.get("content", []), 1):
            where = f"row {row_number} of table {table_number}"
            row = _record(blocks.get(row_id, {}))
            if row.get("type") != "table_row":
                raise ParseError(f"{where} is missing from the response")
            matches = [m for m in (VERSION_CELL.fullmatch(_cell_text(row, c)) for c in columns) if m]
            if len(matches) != 1:
                raise ParseError(f"{where} has {len(matches)} version cells, expected 1")
            match = matches[0]
            if match.group(5):
                continue
            major, minor = int(match.group(1)), int(match.group(2))
            patches = [int(match.group(3))] + [int(more) for more in filter(None, match.group(4).split("/"))]
            if max([major, minor] + patches) > MAX_VERSION_PART:
                raise ParseError(f"{where} names a version part above {MAX_VERSION_PART}")
            versions.update(f"{major}.{minor}.{patch}" for patch in patches)
    return sorted(versions, key=_version_key, reverse=True)


def check_update(versions, previous):
    """The previous list's versions that the new one drops; raises when the update must not go out."""
    if len(versions) < MIN_VERSIONS:
        raise ParseError(f"only {len(versions)} versions parsed, expected at least {MIN_VERSIONS}")
    before = previous.get("versions", []) if previous else []
    removed = [v for v in before if v not in versions]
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


def run_request(chunk_number, after_path, body_path):
    """Writes the body that requests chunk `chunk_number`: the first chunk when `after_path` is None.

    Returns 0 without writing at the page's end or from MAX_CHUNKS on, and 1 without writing when the
    response at `after_path` cannot be read or has an unexpected cursor.
    """
    if after_path is None:
        cursor = {"stack": []}
    elif chunk_number >= MAX_CHUNKS:
        return 0
    else:
        try:
            cursor = next_cursor(_load_response(after_path, chunk_number))
        except (ParseError, ValueError, OSError, AttributeError, TypeError, KeyError, RecursionError, MemoryError):
            return 1
        if cursor is None:
            return 0
    with open(body_path, "w", encoding="utf-8") as f:
        json.dump(request_body(chunk_number, cursor), f)
    return 0


def run_update(page_paths, status, list_path, now, out=sys.stdout):
    previous = _load_list(list_path)
    try:
        if status != "200":
            raise ParseError(f"HTTP {status}")
        chunks = [_load_response(path, number) for number, path in enumerate(page_paths, 1)]
        versions = parse_versions(merge_chunks(chunks))
        removed = check_update(versions, previous)
        listed = {"schema": SCHEMA, "source": SOURCE, "checkedAt": now, "versions": versions}
        check_size(listed)
    except (ParseError, ValueError, OSError, AttributeError, TypeError, KeyError, RecursionError, MemoryError) as e:
        last = previous.get("checkedAt") if previous else None
        if last and _timestamp(now) - _timestamp(last) <= FAIL_AFTER:
            print(f"::warning::Changelog list not updated ({e}); last updated {last}", file=out)
            return 0
        print(f"::error::Changelog list not updated ({e}); last updated {last or 'never'}", file=out)
        return 1

    if removed:
        print(f"::warning::No longer on the changelog: {', '.join(removed)}", file=out)
    _write_list(list_path, listed)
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
    request = commands.add_parser("request", help="writes the body of the next loadPageChunk request")
    request.add_argument("--chunk", required=True, type=int)
    request.add_argument("--after", help="the saved response of the chunk before; omitted for chunk 0")
    request.add_argument("--out", required=True)
    update = commands.add_parser("update")
    update.add_argument("--page", required=True, action="append", help="a saved response; repeated per chunk, in order")
    update.add_argument("--status", required=True)
    update.add_argument("--list", required=True)
    update.add_argument("--now", required=True)
    publish = commands.add_parser("publish", help="reads the list from stdin")
    publish.add_argument("--list", required=True)
    publish.add_argument("--now", required=True)
    args = parser.parse_args()
    if args.command == "request":
        if args.chunk < 0:
            request.error("--chunk is 0 or more")
        if (args.after is None) != (args.chunk == 0):
            request.error("--after names the response before every chunk but chunk 0")
        return run_request(args.chunk, args.after, args.out)
    if args.command == "update":
        return run_update(args.page, args.status, args.list, args.now, out=sys.stdout)
    return run_publish(sys.stdin.read(), args.list, args.now)


if __name__ == "__main__":
    sys.exit(main())
