import contextlib
import copy
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from unittest import mock

import pebbleos_changelog as pc

TESTDATA = os.path.join(os.path.dirname(__file__), "testdata")
REAL_PAGE = os.path.join(TESTDATA, "changelog-page-2026-09-26.json")
REAL_CHUNKS = [os.path.join(TESTDATA, f"changelog-page-2026-12-10-chunk{n}.json") for n in (0, 1)]
FRAME = {"table": "block", "id": "25efbb55-ea84-801d-a04b-fcf73c9346e1", "index": 19,
         "spaceId": "00000000-0000-0000-0000-000000000000"}


def _row(date, version, notes, nested=True):
    value = {"type": "table_row", "properties": {"d": [[date]], "v": version, "n": [[notes]]}}
    return {"value": {"value": value}} if nested else {"value": value}


def _page(rows, nested=True, second_table=(("x", [["PebbleOS v4.9.9-core59"]], "-"),), extra_tables=()):
    blocks = {"page": {"value": {"value": {"type": "page", "content": ["t1", "t2"]}}}}
    tables = [("t1", rows), ("t2", list(second_table))] + list(extra_tables)
    for table_id, table_rows in tables:
        ids = []
        for i, row in enumerate(table_rows):
            row_id = f"{table_id}-r{i}"
            blocks[row_id] = _row(*row, nested=nested)
            ids.append(row_id)
        table = {"type": "table", "format": {"table_block_column_order": ["d", "v", "n"]}, "content": ids}
        blocks[table_id] = {"value": {"value": table}} if nested else {"value": table}
    return {"cursor": {"stack": []}, "recordMap": {"block": blocks}}


def _load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def _main_rows(count=20, start_minor=40):
    return [(f"day {i}", [[f"PebbleOS v4.{start_minor - i}.0"]], "- notes") for i in range(count)]


def _versions(count=20, start_minor=40):
    return [f"4.{start_minor - i}.0" for i in range(count)]


class ParseVersionsTest(unittest.TestCase):
    def test_reads_the_real_page(self):
        with open(REAL_PAGE, encoding="utf-8") as f:
            versions = pc.parse_versions(json.load(f))
        self.assertEqual(len(versions), 32)
        self.assertEqual(versions[:4], ["4.38.1", "4.36.0", "4.33.2", "4.31.2"])
        self.assertIn("4.19.2", versions)
        self.assertIn("4.9.153", versions)
        self.assertNotIn("4.9.9", versions)

    def test_reads_the_real_page_from_its_two_chunks(self):
        chunks = [_load(path) for path in REAL_CHUNKS]
        versions = pc.parse_versions(pc.merge_chunks(chunks))
        self.assertEqual(len(versions), 36)
        self.assertEqual(versions[:3], ["4.48.1", "4.47.1", "4.44.3"])
        self.assertNotIn("4.9.9", versions)
        with self.assertRaisesRegex(pc.ParseError, "incomplete"):
            pc.parse_versions(chunks[0])

    def test_allows_whitespace_next_to_the_dots(self):
        page = _page([("x", [["PebbleOS v4. 48.1"]], "-"), ("y", [["PebbleOS v4 .47 . 1/2"]], "-"),
                      ("z", [["PebbleOS v4.\t46.\xa00"]], "-")])
        self.assertEqual(pc.parse_versions(page), ["4.48.1", "4.47.2", "4.47.1", "4.46.0"])

    def test_reads_version_cells_newest_first(self):
        page = _page([
            ("Sept 22", [["PebbleOS v4.38.1"]], "- fixes"),
            ("Aug 24", [["PebbleOS v4.36.0"]], "- more"),
            ("Jul 4", [["PebbleOS v4.19.1/2"]], "- small bugfixes"),
        ])
        self.assertEqual(pc.parse_versions(page), ["4.38.1", "4.36.0", "4.19.2", "4.19.1"])

    def test_joins_formatted_segments_and_whitespace(self):
        page = _page([("x", [["PebbleOS", [["b"]]], ["\nv4.9.152/153"], []], "-")])
        self.assertEqual(pc.parse_versions(page), ["4.9.153", "4.9.152"])

    def test_normalizes_leading_zeros(self):
        page = _page([("x", [["PebbleOS v4.040.01"]], "-")])
        self.assertEqual(pc.parse_versions(page), ["4.40.1"])

    def test_refuses_a_version_part_above_nine_digits(self):
        self.assertEqual(pc.parse_versions(_page([("x", [["PebbleOS v4.999999999.0"]], "-")])), ["4.999999999.0"])
        for cell in ("PebbleOS v4.1000000000.0", "PebbleOS v4.1.0/1000000000"):
            with self.subTest(cell=cell), self.assertRaisesRegex(pc.ParseError, "above"):
                pc.parse_versions(_page([("x", [[cell]], "-")]))

    def test_skips_build_suffixes_and_ignores_notes_that_mention_versions(self):
        page = _page([
            ("x", [["PebbleOS v4.9.71-stop0"]], "-"),
            ("y", [["PebbleOS v4.30.0"]], "Fixes a crash seen on PebbleOS v4.37.0"),
        ])
        self.assertEqual(pc.parse_versions(page), ["4.30.0"])

    def test_accepts_the_single_level_record_nesting(self):
        page = _page([("x", [["PebbleOS v4.38.1"]], "-")], nested=False,
                     second_table=[("y", [["PebbleOS v4.9.100"]], "-")])
        self.assertEqual(pc.parse_versions(page), ["4.38.1", "4.9.100"])

    def test_sorts_numerically(self):
        page = _page([("x", [["PebbleOS v4.9.100"]], "-"), ("y", [["PebbleOS v4.10.0"]], "-")])
        self.assertEqual(pc.parse_versions(page), ["4.10.0", "4.9.100"])

    def test_refuses_a_response_without_blocks(self):
        with self.assertRaises(pc.ParseError):
            pc.parse_versions({"cursor": {}})

    def test_refuses_an_incomplete_response_or_one_without_a_cursor(self):
        page = _page([("x", [["PebbleOS v4.38.1"]], "-")])
        for cursor in ({"stack": [[{"table": "block", "id": "t2", "index": 0}]]}, {}, {"stack": None},
                       {"stack": [], "next": 1}, {"other": [[FRAME]]}):
            with self.subTest(cursor=cursor):
                page["cursor"] = cursor
                with self.assertRaisesRegex(pc.ParseError, "incomplete"):
                    pc.parse_versions(page)
        del page["cursor"]
        with self.assertRaisesRegex(pc.ParseError, "no cursor"):
            pc.parse_versions(page)

    def test_refuses_another_number_of_tables(self):
        with self.assertRaisesRegex(pc.ParseError, "3 tables"):
            pc.parse_versions(_page([("x", [["PebbleOS v4.38.1"]], "-")],
                                    extra_tables=[("t3", [("y", [["PebbleOS v4.40.0"]], "beta")])]))
        page = _page([("x", [["PebbleOS v4.38.1"]], "-")])
        del page["recordMap"]["block"]["t2"]
        with self.assertRaisesRegex(pc.ParseError, "1 tables"):
            pc.parse_versions(page)

    def test_refuses_a_row_missing_from_the_response(self):
        page = _page([("x", [["PebbleOS v4.38.1"]], "-"), ("y", [["PebbleOS v4.36.0"]], "-")])
        page["recordMap"]["block"]["t1-r1"] = {"value": {"role": "none"}}
        with self.assertRaisesRegex(pc.ParseError, "row 2 of table 1 is missing"):
            pc.parse_versions(page)
        del page["recordMap"]["block"]["t1-r1"]
        with self.assertRaisesRegex(pc.ParseError, "missing"):
            pc.parse_versions(page)

    def test_refuses_a_row_without_exactly_one_version_cell(self):
        for cell in ("PebbleOS v4.40.0 (beta)", "PebbleOS 4.40.0", "PebbleOS v4.40", "PebbleOS v4.4 8.1",
                     "PebbleOS v4.48.1 /2"):
            with self.subTest(cell=cell), self.assertRaisesRegex(pc.ParseError, "0 version cells"):
                pc.parse_versions(_page([("x", [[cell]], "-")]))
        with self.assertRaisesRegex(pc.ParseError, "2 version cells"):
            pc.parse_versions(_page([("x", [["PebbleOS v4.40.0"]], "PebbleOS v4.38.0")]))


class MergeChunksTest(unittest.TestCase):
    def _split(self):
        blocks = _page(_main_rows())["recordMap"]["block"]
        rows = {k: v for k, v in blocks.items() if k.startswith("t1-")}
        first = {"cursor": {"stack": [[FRAME]]}, "recordMap": {"block": dict(rows, page=blocks["page"])}}
        second = {"cursor": {"stack": []}, "recordMap": {"block": {k: v for k, v in blocks.items() if k not in rows}}}
        return blocks, first, second

    def test_merges_the_blocks_and_keeps_the_last_cursor(self):
        blocks, first, second = self._split()
        merged = pc.merge_chunks([first, second])
        self.assertEqual(merged, {"cursor": {"stack": []}, "recordMap": {"block": blocks}})
        self.assertEqual(pc.parse_versions(merged), _versions())
        with self.assertRaisesRegex(pc.ParseError, "incomplete"):
            pc.parse_versions(pc.merge_chunks([second, first]))

    def test_refuses_a_block_that_differs_between_chunks(self):
        _, first, second = self._split()
        changed = copy.deepcopy(second)
        changed["recordMap"]["block"]["page"]["value"]["value"]["content"] = ["t1"]
        with self.assertRaisesRegex(pc.ParseError, "block in response 2 differs"):
            pc.merge_chunks([first, changed])
        first["recordMap"]["block"]["page"]["value"]["value"]["alive"] = 1
        retyped = copy.deepcopy(second)
        retyped["recordMap"]["block"]["page"]["value"]["value"]["alive"] = True
        with self.assertRaisesRegex(pc.ParseError, "block in response 2 differs"):
            pc.merge_chunks([first, retyped])

    def test_merges_a_block_whose_keys_come_back_in_another_order(self):
        _, first, second = self._split()
        reordered = copy.deepcopy(second)
        record = reordered["recordMap"]["block"]["page"]["value"]
        record["value"] = dict(reversed(list(record["value"].items())))
        self.assertEqual(pc.parse_versions(pc.merge_chunks([first, reordered])), _versions())

    def test_refuses_a_chunk_without_blocks(self):
        _, first, _ = self._split()
        with self.assertRaisesRegex(pc.ParseError, "no recordMap.block in response 2"):
            pc.merge_chunks([first, {"cursor": {"stack": []}}])


class RequestTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.body_path = os.path.join(self.dir.name, "body.json")
        self.page_path = os.path.join(self.dir.name, "page.json")

    def tearDown(self):
        self.dir.cleanup()

    def _request(self, chunk_number, after_path=None, cursor=None):
        if cursor is not None:
            with open(self.page_path, "w", encoding="utf-8") as f:
                json.dump({"cursor": cursor, "recordMap": {"block": {}}}, f)
            after_path = self.page_path
        printed = io.StringIO()
        with contextlib.redirect_stdout(printed), contextlib.redirect_stderr(printed):
            code = pc.run_request(chunk_number, after_path, self.body_path)
        self.assertEqual(printed.getvalue(), "")
        body = _load(self.body_path) if os.path.exists(self.body_path) else None
        if body is not None:
            os.remove(self.body_path)
        return code, body

    def test_the_first_request_asks_for_chunk_0(self):
        self.assertEqual(self._request(0), (0, {
            "pageId": "25efbb55-ea84-801d-a04b-fcf73c9346e1", "limit": 100, "cursor": {"stack": []},
            "chunkNumber": 0, "verticalColumns": False}))

    def test_a_later_request_carries_the_previous_cursor(self):
        code, body = self._request(1, REAL_CHUNKS[0])
        self.assertEqual(code, 0)
        self.assertEqual(body, pc.request_body(1, _load(REAL_CHUNKS[0])["cursor"]))
        self.assertEqual(body["cursor"], {"stack": [[FRAME]]})
        self.assertEqual(self._request(pc.MAX_CHUNKS - 1, REAL_CHUNKS[0])[1]["chunkNumber"], pc.MAX_CHUNKS - 1)

    def test_no_request_after_the_last_chunk_or_from_the_cap_on(self):
        self.assertEqual(self._request(2, REAL_CHUNKS[1]), (0, None))
        self.assertEqual(self._request(pc.MAX_CHUNKS, REAL_CHUNKS[0]), (0, None))

    def test_accepts_cursors_within_the_bounds(self):
        frames = [dict(FRAME, index=pc.MAX_CURSOR_INDEX)] * (pc.MAX_CURSOR_FRAMES - 1)
        no_space = {k: v for k, v in FRAME.items() if k != "spaceId"}
        for cursor in ({"stack": [frames, [no_space]]}, {"stack": [[dict(FRAME, index=0)]]}):
            with self.subTest(cursor=cursor):
                self.assertEqual(self._request(1, cursor=cursor)[1]["cursor"], cursor)

    def test_refuses_an_unexpected_cursor(self):
        cursors = [
            {},
            {"stack": [[FRAME]], "next": 1},
            {"stack": "x"},
            {"stack": [FRAME]},
            {"stack": [[]]},
            {"stack": [[FRAME]] * (pc.MAX_CURSOR_FRAMES + 1)},
            {"stack": [[dict(FRAME, table="collection")]]},
            {"stack": [[dict(FRAME, id="25efbb55-ea84-801d-a04b-fcf73c9346e1/x")]]},
            {"stack": [[dict(FRAME, id="25EFBB55-EA84-801D-A04B-FCF73C9346E1")]]},
            {"stack": [[dict(FRAME, id=None)]]},
            {"stack": [[dict(FRAME, index=True)]]},
            {"stack": [[dict(FRAME, index="19")]]},
            {"stack": [[dict(FRAME, index=-1)]]},
            {"stack": [[dict(FRAME, index=pc.MAX_CURSOR_INDEX + 1)]]},
            {"stack": [[dict(FRAME, spaceId="space")]]},
            {"stack": [[dict(FRAME, chunk=2)]]},
            {"stack": [[{k: v for k, v in FRAME.items() if k != "index"}]]},
        ]
        for cursor in cursors:
            with self.subTest(cursor=cursor):
                self.assertEqual(self._request(1, cursor=cursor), (1, None))
                with self.assertRaises(pc.ParseError):
                    pc.next_cursor({"cursor": cursor})
        for text in ("<html>challenge</html>", "[" * 100000 + "]" * 100000, "[]"):
            with self.subTest(page=text[:10]):
                with open(self.page_path, "w", encoding="utf-8") as f:
                    f.write(text)
                self.assertEqual(self._request(1, self.page_path), (1, None))
        self.assertEqual(self._request(1, os.path.join(self.dir.name, "missing.json")), (1, None))

    def test_refuses_a_response_over_the_limit_or_not_in_utf8(self):
        size = os.path.getsize(REAL_CHUNKS[0])
        for limit, expected in ((size - 1, 1), (size, 0)):
            with self.subTest(limit=limit), mock.patch.object(pc, "MAX_RESPONSE_BYTES", limit):
                self.assertEqual(self._request(1, REAL_CHUNKS[0])[0], expected)
        with open(self.page_path, "wb") as f:
            f.write(b'{"cursor": {"stack": []}, "x": "\xff"}')
        self.assertEqual(self._request(1, self.page_path), (1, None))


class CheckListedTest(unittest.TestCase):
    def _listed(self, **changes):
        listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": "2026-09-26T09:22:00Z", "versions": _versions()}
        listed.update(changes)
        return listed

    def test_accepts_what_update_writes(self):
        pc.check_listed(self._listed())
        pc.check_listed(self._listed(versions=["4.999999999.0"]))

    def test_refuses_other_shapes(self):
        bad = [
            self._listed(schema=2),
            self._listed(source="https://example.com"),
            self._listed(checkedAt="yesterday"),
            self._listed(versions=["4.38.1", "4.40.0"]),
            self._listed(versions=["4.38.1", "4.38.1"]),
            self._listed(versions=["4.38.1-core1"]),
            self._listed(versions="4.38.1"),
            self._listed(versions=[4, 38, 1]),
            self._listed(versions=["099.0.0"]),
            self._listed(versions=["4.1000000000.0"]),
            self._listed(versions=["\u0664.\u0663\u0668.\u0661"]),
            self._listed(schema=True),
            self._listed(schema=1.0),
            self._listed(checkedAt="2026-9-1T1:2:3Z"),
            self._listed(checkedAt="\u0662026-09-26T09:22:00Z"),
            self._listed(checkedAt=None),
            dict(self._listed(), extra=1),
            [],
        ]
        for listed in bad:
            with self.subTest(listed=listed), self.assertRaises(pc.ParseError):
                pc.check_listed(listed)


class RunTest(unittest.TestCase):
    NOW = "2026-09-27T09:22:00Z"

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.page_path = os.path.join(self.dir.name, "page.json")
        self.list_path = os.path.join(self.dir.name, "list.json")

    def tearDown(self):
        self.dir.cleanup()

    def _write_page(self, page):
        with open(self.page_path, "w", encoding="utf-8") as f:
            json.dump(page, f)

    def _write_list(self, checked_at, versions=("4.38.1",)):
        with open(self.list_path, "w", encoding="utf-8") as f:
            json.dump({"schema": 1, "source": pc.SOURCE, "checkedAt": checked_at, "versions": list(versions)}, f)

    def _update(self, status="200", pages=None):
        out = io.StringIO()
        code = pc.run_update(pages or [self.page_path], status, self.list_path, self.NOW, out=out)
        return code, out.getvalue()

    def _publish(self, listed, raw=None):
        out = io.StringIO()
        code = pc.run_publish(raw if raw is not None else json.dumps(listed), self.list_path, self.NOW, out=out)
        return code, out.getvalue()

    def _list(self):
        with open(self.list_path, encoding="utf-8") as f:
            return json.load(f)

    def test_first_update_writes_the_list(self):
        self._write_page(_page(_main_rows()))
        code, _ = self._update()
        self.assertEqual(code, 0)
        self.assertEqual(self._list(), {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW,
                                        "versions": _versions()})

    def test_update_reads_the_real_page_from_its_two_chunks(self):
        self._write_list("2026-09-26T09:22:00Z", versions=("4.47.1",))
        code, out = self._update(pages=REAL_CHUNKS)
        self.assertEqual(code, 0)
        self.assertEqual(out, "36 versions, newest 4.48.1\n")
        self.assertEqual(self._list()["versions"][:2], ["4.48.1", "4.47.1"])

    def test_update_refuses_a_page_whose_last_chunk_has_a_cursor(self):
        self._write_list("2026-09-26T09:22:00Z")
        code, out = self._update(pages=REAL_CHUNKS[:1])
        self.assertEqual(code, 0)
        self.assertIn("::warning::Changelog list not updated (the response has no cursor or is incomplete)", out)
        self.assertEqual(self._list()["versions"], ["4.38.1"])

    def test_update_with_a_new_version_writes_the_list(self):
        self._write_list("2026-09-26T09:22:00Z", versions=_versions(start_minor=39))
        self._write_page(_page(_main_rows(count=21)))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertNotIn("::warning::", out)
        self.assertEqual(self._list()["versions"], _versions(count=21))
        self.assertEqual(self._list()["checkedAt"], self.NOW)

    def test_unchanged_page_updates_the_timestamp(self):
        self._write_list("2026-09-26T09:22:00Z", versions=_versions())
        self._write_page(_page(_main_rows()))
        code, _ = self._update()
        self.assertEqual(code, 0)
        self.assertEqual(self._list()["versions"], _versions())
        self.assertEqual(self._list()["checkedAt"], self.NOW)

    def test_up_to_two_removed_versions_are_published_with_a_warning(self):
        self._write_list("2026-09-26T09:22:00Z", versions=["4.42.0", "4.41.0"] + _versions())
        self._write_page(_page(_main_rows()))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertIn("::warning::No longer on the changelog: 4.42.0, 4.41.0", out)
        self.assertEqual(self._list()["versions"], _versions())

    def test_more_than_two_removed_versions_are_a_failure(self):
        before = ["4.43.0", "4.42.0", "4.41.0"] + _versions()
        self._write_list("2026-09-26T09:22:00Z", versions=before)
        self._write_page(_page(_main_rows()))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertIn("3 listed versions are gone", out)
        self.assertEqual(self._list()["versions"], before)

    def test_failure_within_36_hours_warns_and_keeps_the_list(self):
        self._write_list("2026-09-26T09:22:00Z")
        code, out = self._update(status="403")
        self.assertEqual(code, 0)
        self.assertIn("::warning::", out)
        self.assertEqual(self._list()["checkedAt"], "2026-09-26T09:22:00Z")

    def test_failure_at_exactly_36_hours_still_warns(self):
        self._write_list("2026-09-25T21:22:00Z")
        code, _ = self._update(status="403")
        self.assertEqual(code, 0)

    def test_failure_after_36_hours_fails_the_run(self):
        self._write_list("2026-09-25T21:21:59Z")
        code, out = self._update(status="403")
        self.assertEqual(code, 1)
        self.assertIn("::error::", out)
        self.assertEqual(self._list()["checkedAt"], "2026-09-25T21:21:59Z")

    def test_a_non_200_status_is_a_failure_even_with_a_page(self):
        self._write_list("2026-09-26T09:22:00Z")
        self._write_page(_page(_main_rows()))
        code, out = self._update(status="500")
        self.assertEqual(code, 0)
        self.assertIn("HTTP 500", out)
        self.assertEqual(self._list()["versions"], ["4.38.1"])

    def test_failure_with_no_list_fails_the_run(self):
        code, _ = self._update(status="000")
        self.assertEqual(code, 1)
        self.assertFalse(os.path.exists(self.list_path))

    def test_too_few_versions_is_a_failure(self):
        self._write_list("2026-09-26T09:22:00Z", versions=_versions(count=19, start_minor=36))
        self._write_page(_page(_main_rows(count=19, start_minor=36)))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertIn("only 19 versions", out)

    def test_bad_input_is_a_failure_not_a_crash(self):
        pages = {
            "html": "<html>challenge</html>",
            "shape": json.dumps(self._formatless_page()),
            "block list": json.dumps({"cursor": {"stack": []}, "recordMap": {"block": []}}),
            "nesting": "[" * 100000 + "]" * 100000,
        }
        for name, text in pages.items():
            with self.subTest(page=name):
                self._write_list("2026-09-26T09:22:00Z")
                with open(self.page_path, "w", encoding="utf-8") as f:
                    f.write(text)
                code, out = self._update()
                self.assertEqual(code, 0)
                self.assertIn("::warning::", out)
        os.remove(self.page_path)
        for pages in ([self.page_path], [REAL_CHUNKS[0], self.page_path]):
            with self.subTest(pages=pages):
                code, out = self._update(pages=pages)
                self.assertEqual(code, 0)
                self.assertIn("::warning::", out)

    @staticmethod
    def _formatless_page():
        page = _page(_main_rows())
        page["recordMap"]["block"]["t1"]["value"]["value"]["format"] = None
        return page

    def test_update_refuses_a_response_over_the_limit(self):
        self._write_list("2026-09-26T09:22:00Z")
        self._write_page(_page(_main_rows()))
        size = os.path.getsize(self.page_path)
        for limit, expected in ((size - 1, ["4.38.1"]), (size, _versions())):
            with self.subTest(limit=limit), mock.patch.object(pc, "MAX_RESPONSE_BYTES", limit):
                code, _ = self._update()
                self.assertEqual(code, 0)
                self.assertEqual(self._list()["versions"], expected)

    def test_page_text_does_not_reach_the_log(self):
        text = "x\n::error::injected"
        page = _page(_main_rows())
        page["recordMap"]["block"]["t1"]["value"]["value"]["content"].append(text)
        first = {"cursor": {"stack": [[FRAME]]}, "recordMap": {"block": {"page": {"value": {"value": {}}}}}}
        differing = _page(_main_rows())
        differing["recordMap"]["block"]["page"]["value"]["value"]["content"] = [text]
        cases = {
            "row": [page],
            "differing block": [first, differing],
            "no blocks": [first, {"cursor": {"stack": []}, "note": text}],
            "not UTF-8": b'{"x": "\xff injected"}',
        }
        for name, chunks in cases.items():
            with self.subTest(case=name):
                self._write_list("2026-09-26T09:22:00Z")
                paths = []
                for number, chunk in enumerate(chunks if isinstance(chunks, list) else [chunks]):
                    path = os.path.join(self.dir.name, f"page-{number}.json")
                    with open(path, "wb") as f:
                        f.write(chunk if isinstance(chunk, bytes) else json.dumps(chunk).encode("utf-8"))
                    paths.append(path)
                code, out = self._update(pages=paths)
                self.assertEqual(code, 0)
                self.assertEqual(out.count("\n"), 1)
                self.assertNotIn("injected", out)
                self.assertNotIn("0xff", out)

    def test_publish_writes_a_checked_list(self):
        self._write_list("2026-09-26T09:22:00Z", versions=_versions(start_minor=39))
        listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions(count=21)}
        code, _ = self._publish(listed)
        self.assertEqual(code, 0)
        self.assertEqual(self._list(), listed)

    def test_publish_refuses_a_list_that_fails_the_checks(self):
        def listed(**changes):
            return dict({"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions()}, **changes)
        before = ["4.43.0", "4.42.0", "4.41.0"] + _versions()
        cases = [
            ("removals", before, listed(), None),
            ("shape", _versions(), listed(source="https://example.com"), None),
            ("too few", _versions(count=19), listed(versions=_versions(count=19)), None),
            ("future", _versions(), listed(checkedAt="2026-09-27T09:33:00Z"), None),
            ("not json", _versions(), None, "{"),
            ("nesting", _versions(), None, "[" * 100000 + "]" * 100000),
        ]
        for name, previous, new, raw in cases:
            with self.subTest(case=name):
                self._write_list("2026-09-26T09:22:00Z", versions=previous)
                code, out = self._publish(new, raw)
                self.assertEqual(code, 1)
                self.assertIn("::error::", out)
                self.assertEqual(self._list()["versions"], previous)

    def test_a_list_over_the_apps_limit_keeps_the_previous_one(self):
        self._write_list("2026-09-26T09:22:00Z", versions=_versions())
        patches = "/".join(str(n) for n in range(1, 4500))
        self._write_page(_page(_main_rows() + [("x", [[f"PebbleOS v4.0.0/{patches}"]], "-")]))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertIn("::warning::", out)
        self.assertEqual(self._list()["versions"], _versions())

    def test_publish_refuses_a_list_over_the_apps_limit(self):
        listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions()}
        size = len((json.dumps(listed, indent=2) + "\n").encode("utf-8"))
        for limit, expected in ((size - 1, 1), (size, 0)):
            with self.subTest(limit=limit), mock.patch.object(pc, "MAX_LIST_BYTES", limit):
                self._write_list("2026-09-26T09:22:00Z", versions=_versions(start_minor=39))
                code, _ = self._publish(listed)
                self.assertEqual(code, expected)
        self.assertEqual(os.path.getsize(self.list_path), size)

    def test_publish_leaves_a_newer_list_on_the_branch(self):
        for checked_at in ("2026-09-27T09:22:00Z", "2026-09-27T10:00:00Z"):
            with self.subTest(branch=checked_at):
                self._write_list(checked_at, versions=_versions(start_minor=39))
                listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions()}
                code, out = self._publish(listed)
                self.assertEqual(code, 0)
                self.assertIn("Not published", out)
                self.assertEqual(self._list()["versions"], _versions(start_minor=39))


class CommandLineTest(unittest.TestCase):
    def _main(self, *args):
        with mock.patch.object(sys, "argv", ["pebbleos_changelog.py", *args]):
            return pc.main()

    def test_request_and_update_read_the_chunks_in_order(self):
        with tempfile.TemporaryDirectory() as tmp:
            body0, body1, body2 = (os.path.join(tmp, f"body-{n}.json") for n in range(3))
            list_path = os.path.join(tmp, "list.json")
            self.assertEqual(self._main("request", "--chunk", "0", "--out", body0), 0)
            self.assertEqual(_load(body0)["chunkNumber"], 0)
            self.assertEqual(self._main("request", "--chunk", "1", "--after", REAL_CHUNKS[0], "--out", body1), 0)
            self.assertEqual(_load(body1)["chunkNumber"], 1)
            self.assertEqual(self._main("request", "--chunk", "2", "--after", REAL_CHUNKS[1], "--out", body2), 0)
            self.assertFalse(os.path.exists(body2))
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                code = self._main("update", "--page", REAL_CHUNKS[0], "--page", REAL_CHUNKS[1], "--status", "200",
                                  "--list", list_path, "--now", "2026-12-10T21:22:00Z")
            self.assertEqual(code, 0)
            self.assertEqual(printed.getvalue(), "36 versions, newest 4.48.1\n")
            self.assertEqual(_load(list_path)["versions"][0], "4.48.1")

    def test_request_needs_after_for_every_chunk_but_the_first(self):
        after = "--after names the response before every chunk but chunk 0"
        cases = ((("--chunk", "1"), after), (("--chunk", "0", "--after", REAL_CHUNKS[0]), after),
                 (("--chunk", "-1", "--after", "x"), "--chunk is 0 or more"))
        for args, message in cases:
            printed = io.StringIO()
            with self.subTest(args=args), contextlib.redirect_stderr(printed), self.assertRaises(SystemExit):
                self._main("request", *args, "--out", os.devnull)
            self.assertIn(message, printed.getvalue())


class FetchScriptTest(unittest.TestCase):
    """Runs fetch_and_update.sh with a fake curl that answers each request from a plan."""

    SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fetch_and_update.sh")
    FAKE_CURL = f"""#!{sys.executable}
import json, os, shutil, sys
args = sys.argv[1:]
try:
    body = open(args[args.index("--data-binary") + 1][1:], encoding="utf-8").read()
except OSError:
    sys.exit(26)
log = os.environ["FAKE_CURL_LOG"]
with open(log, "a", encoding="utf-8") as f:
    f.write(json.dumps({{"argv": args, "body": json.loads(body)}}) + "\\n")
with open(log, encoding="utf-8") as f:
    calls = len(f.readlines())
with open(os.environ["FAKE_CURL_PLAN"], encoding="utf-8") as f:
    plan = json.load(f)
step = plan[min(calls, len(plan)) - 1]
if "page" in step:
    shutil.copy(step["page"], args[args.index("-o") + 1])
sys.stderr.write(step.get("stderr", ""))
sys.stdout.write(step.get("status", "200"))
sys.exit(step.get("exit", 0))
"""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.list_path = os.path.join(self.dir.name, "list.json")
        self.versions = pc.parse_versions(pc.merge_chunks([_load(path) for path in REAL_CHUNKS]))
        checked_at = (datetime.now(timezone.utc) - timedelta(hours=1)).strftime(pc.TIMESTAMP_FORMAT)
        with open(self.list_path, "w", encoding="utf-8") as f:
            json.dump({"schema": 1, "source": pc.SOURCE, "checkedAt": checked_at, "versions": self.versions[1:]}, f)
        bin_dir = os.path.join(self.dir.name, "bin")
        os.mkdir(bin_dir)
        with open(os.path.join(bin_dir, "curl"), "w", encoding="utf-8") as f:
            f.write(self.FAKE_CURL)
        os.chmod(os.path.join(bin_dir, "curl"), 0o755)
        self.env = dict(os.environ, PATH=bin_dir + os.pathsep + os.environ["PATH"],
                        FAKE_CURL_PLAN=os.path.join(self.dir.name, "plan.json"),
                        FAKE_CURL_LOG=os.path.join(self.dir.name, "calls.log"))

    def tearDown(self):
        self.dir.cleanup()

    def _run(self, plan):
        with open(self.env["FAKE_CURL_PLAN"], "w", encoding="utf-8") as f:
            json.dump(plan, f)
        work = tempfile.mkdtemp(dir=self.dir.name)
        result = subprocess.run(["bash", self.SCRIPT, self.list_path], cwd=work, env=self.env,
                                capture_output=True, text=True, timeout=60)
        with open(self.env["FAKE_CURL_LOG"], encoding="utf-8") as f:
            calls = [json.loads(line) for line in f]
        os.remove(self.env["FAKE_CURL_LOG"])
        return result.returncode, result.stdout + result.stderr, calls

    def test_fetches_every_chunk_and_updates_the_list(self):
        code, out, calls = self._run([{"page": REAL_CHUNKS[0]}, {"page": REAL_CHUNKS[1]}])
        self.assertEqual(code, 0, out)
        self.assertEqual(out, "36 versions, newest 4.48.1\n")
        self.assertEqual(calls[0]["argv"], [
            "-s", "--compressed", "--max-time", "60", "--max-filesize", "5M", "-o", "page-0.json",
            "-w", "%{http_code}", "-A", "Gravel-changelog-list (+https://github.com/david-cant-code/pebble-app-degoogled)",
            "-H", "content-type: application/json", "-X", "POST", "https://ndocs.repebble.com/api/v3/loadPageChunk",
            "--data-binary", "@body-0.json"])
        # curl reads 5M as 5 * 1024 * 1024 bytes (tag curl-8_18_0, src/tool_getparam.c, GetSizeParameter).
        self.assertEqual(pc.MAX_RESPONSE_BYTES, 5 * 1024 * 1024)
        self.assertEqual([call["body"] for call in calls], [pc.request_body(0, {"stack": []}),
                                  pc.request_body(1, _load(REAL_CHUNKS[0])["cursor"])])
        self.assertEqual(_load(self.list_path)["versions"], self.versions)

    def test_keeps_the_list_when_the_fetch_stops_early(self):
        bad_cursor = os.path.join(self.dir.name, "bad-cursor.json")
        chunk = _load(REAL_CHUNKS[0])
        chunk["cursor"]["stack"][0][0]["id"] = "not-a-uuid"
        with open(bad_cursor, "w", encoding="utf-8") as f:
            json.dump(chunk, f)
        cases = [
            ("HTTP 500", [{"page": REAL_CHUNKS[0]}, {"page": REAL_CHUNKS[0], "status": "500"}], 2),
            ("incomplete", [{"page": bad_cursor}], 1),
            ("incomplete", [{"page": REAL_CHUNKS[0]}], pc.MAX_CHUNKS),
            ("HTTP 000", [{"status": "000", "exit": 56, "stderr": "curl: (56) x::error::injected"}], 1),
        ]
        for expected, plan, requests in cases:
            with self.subTest(plan=plan):
                code, out, calls = self._run(plan)
                self.assertEqual(code, 0, out)
                self.assertIn("::warning::Changelog list not updated (", out)
                self.assertIn(expected, out)
                self.assertNotIn("injected", out)
                self.assertEqual(len(calls), requests)
                self.assertEqual(_load(self.list_path)["versions"], self.versions[1:])
        self.assertIn("curl exited 56 on response 1", out)


if __name__ == "__main__":
    unittest.main()
