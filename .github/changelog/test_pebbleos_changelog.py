import contextlib
import io
import json
import os
import subprocess
import sys
import tempfile
import time
import unittest
from datetime import datetime, timedelta, timezone
from html.parser import HTMLParser
from unittest import mock

import pebbleos_changelog as pc

# Core's page as served on 2026-12-27, trimmed: notes and footer replaced, a script naming a version added.
REAL_PAGE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "testdata", "changelog-page-2026-12-27.html")
# The list on the firmware-list branch on 2026-12-23, made from the previous changelog page.
LIST_2026_12_23 = [
    "4.48.1", "4.47.1", "4.44.3", "4.41.1", "4.38.4", "4.36.0", "4.33.2", "4.31.2", "4.30.0", "4.23.0", "4.19.2",
    "4.19.1", "4.19.0", "4.17.0", "4.12.0", "4.11.0", "4.9.183", "4.9.178", "4.9.175", "4.9.171", "4.9.163",
    "4.9.157", "4.9.153", "4.9.152", "4.9.135", "4.9.127", "4.9.125", "4.9.121", "4.9.111", "4.9.108", "4.9.100",
    "4.9.91", "4.9.88", "4.9.83", "4.9.76", "4.9.63"]


def _entry(version, label="", date="December 26, 2026", heading=None, notes="<p>notes</p>"):
    heading = heading if heading is not None else f"PebbleOS<!-- --> <!-- -->{version}"
    label = f"<span>{label}</span>" if label else ""
    return (f'<article id="x"><aside><div><span></span><a href="#x">{date}</a>{label}</div></aside>'
            f'<div><h2><a href="#x">{heading}</a></h2>{notes}</div></article>')


def _page(entries):
    return f"<!DOCTYPE html><html><body><main><h1>Release notes</h1>{''.join(entries)}</main></body></html>"


def _versions(count=pc.LIST_SIZE, start_minor=40):
    return [f"4.{start_minor - i}.0" for i in range(count)]


def _entries(count=pc.LIST_SIZE, start_minor=40):
    return [_entry(version) for version in _versions(count, start_minor)]


def _read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


class ParseVersionsTest(unittest.TestCase):
    def test_reads_the_real_page(self):
        self.assertEqual(pc.parse_versions(_read(REAL_PAGE)), [
            "4.48.4", "4.48.3", "4.48.2", "4.48.1", "4.48.0", "4.47.3", "4.47.2", "4.47.1", "4.47.0", "4.46.0",
            "4.45.0", "4.44.4", "4.44.3", "4.44.2", "4.44.1", "4.44.0", "4.43.0", "4.42.0", "4.41.3", "4.41.2"])

    def test_keeps_the_highest_versions_newest_first(self):
        page = _page([_entry("4.9.100"), _entry("4.10.0")] + _entries())
        self.assertEqual(pc.parse_versions(page), _versions())
        self.assertEqual(pc.parse_versions(_page([_entry("4.9.100"), _entry("4.10.0")])), ["4.10.0", "4.9.100"])

    def test_includes_a_version_shipped_as_part_of_a_later_one(self):
        page = _page([_entry("4.48.2"), _entry("4.48.1", label="Shipped in<!-- --> <!-- -->4.48.2")])
        self.assertEqual(pc.parse_versions(page), ["4.48.2", "4.48.1"])

    def test_refuses_a_highest_version_marked_as_shipped_in_another(self):
        page = _page([_entry("4.48.2"), _entry("4.49.0", label="Shipped in 4.49.1")])
        with self.assertRaisesRegex(pc.ParseError, "highest version is marked"):
            pc.parse_versions(page)

    def test_ignores_versions_named_in_the_notes(self):
        notes = "<h3>PebbleOS 4.51.0</h3><p>Fixes a crash seen on PebbleOS 4.50.0. Shipped in 4.52.0</p>"
        self.assertEqual(pc.parse_versions(_page([_entry("4.48.2", notes=notes)])), ["4.48.2"])

    def test_joins_text_across_elements_and_whitespace(self):
        page = _page([_entry("", heading="\n PebbleOS\n<b>4.48</b>.2 ", date="December\xa026,\n2026"),
                      _entry("4.48.1", label=" Shipped\nin <b>4.48.2</b> ")])
        self.assertEqual(pc.parse_versions(page), ["4.48.2", "4.48.1"])

    def test_refuses_an_unexpected_heading(self):
        for heading in ("PebbleOS 4.40.0 (beta)", "PebbleOS4.40.0", "PebbleOS 4.40", "PebbleOS 4.40.0.1", "4.40.0",
                        "PebbleOS 4.040.0", "PebbleOS 4.40.0-core59", "PebbleOS 4.1000000000.0",
                        "PebbleOS \u0664.40.0", ""):
            with self.subTest(heading=heading), self.assertRaisesRegex(pc.ParseError, "entry 2 .* heading"):
                pc.parse_versions(_page([_entry("4.48.2"), _entry("", heading=heading)]))
        self.assertEqual(pc.parse_versions(_page([_entry("4.999999999.0")])), ["4.999999999.0"])

    def test_refuses_an_unexpected_date_or_label(self):
        cases = [{"label": "Beta"}, {"label": "Shipped in 4.48"}, {"label": "Shipped in 4.48.2 to testers"},
                 {"date": "Coming soon"}, {"date": ""}]
        for case in cases:
            with self.subTest(case=case), self.assertRaisesRegex(pc.ParseError, "entry 2 .* date or label"):
                pc.parse_versions(_page([_entry("4.48.2"), _entry("4.48.1", **case)]))

    def test_refuses_a_repeated_version(self):
        with self.assertRaisesRegex(pc.ParseError, "entry 2 repeats a version"):
            pc.parse_versions(_page([_entry("4.48.2"), _entry("4.48.2")]))

    def test_refuses_an_entry_that_is_not_closed(self):
        unclosed = _entry("4.48.1").replace("</article>", "")
        for entries in ([_entry("4.48.2"), unclosed, _entry("4.48.0")], [_entry("4.48.2"), unclosed]):
            with self.subTest(entries=len(entries)), self.assertRaisesRegex(pc.ParseError, "entry 2 is not closed"):
                pc.parse_versions(_page(entries))

    def test_a_heading_in_many_pieces_takes_linear_time(self):
        started = time.process_time()
        with self.assertRaisesRegex(pc.ParseError, "entry 1 has an unexpected heading"):
            pc.parse_versions(_page([_entry("", heading="<" * 2_000_000)]))
        self.assertLess(time.process_time() - started, 12)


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

    def test_the_source_is_the_one_the_app_accepts(self):
        self.assertEqual(pc.SOURCE, "https://ndocs.repebble.com/pebbleos-changelog")


class RunTest(unittest.TestCase):
    NOW = "2026-09-27T09:22:00Z"
    RECENT = "2026-09-26T09:22:00Z"

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.page_path = os.path.join(self.dir.name, "page.html")
        self.list_path = os.path.join(self.dir.name, "list.json")

    def tearDown(self):
        self.dir.cleanup()

    def _write_page(self, page):
        with open(self.page_path, "wb") as f:
            f.write(page if isinstance(page, bytes) else page.encode("utf-8"))

    def _write_list(self, checked_at, versions=("4.38.1",)):
        with open(self.list_path, "w", encoding="utf-8") as f:
            json.dump({"schema": 1, "source": pc.SOURCE, "checkedAt": checked_at, "versions": list(versions)}, f)

    def _update(self, status="200", curl_exit=0, page_path=None):
        out = io.StringIO()
        code = pc.run_update(page_path or self.page_path, curl_exit, status, self.list_path, self.NOW, out=out)
        return code, out.getvalue()

    def _publish(self, listed, raw=None):
        out = io.StringIO()
        code = pc.run_publish(raw if raw is not None else json.dumps(listed), self.list_path, self.NOW, out=out)
        return code, out.getvalue()

    def _list(self):
        return json.loads(_read(self.list_path))

    def test_first_update_writes_the_list(self):
        self._write_page(_page(_entries()))
        self.assertEqual(self._update(), (0, "20 versions, newest 4.40.0\n"))
        self.assertEqual(self._list(), {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW,
                                        "versions": _versions()})

    def test_the_real_page_replaces_the_list_from_the_previous_page(self):
        self._write_list(self.RECENT, versions=LIST_2026_12_23)
        self.assertEqual(self._update(page_path=REAL_PAGE), (0, "20 versions, newest 4.48.4\n"))
        listed = self._list()
        self._write_list(self.RECENT, versions=LIST_2026_12_23)
        self.assertEqual(self._publish(listed), (0, ""))
        self.assertEqual(self._list(), listed)

    def test_a_new_version_pushes_the_lowest_one_off_the_list(self):
        self._write_list(self.RECENT, versions=_versions(start_minor=39))
        self._write_page(_page(_entries(count=pc.LIST_SIZE + 5)))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertNotIn("::warning::", out)
        self.assertEqual(self._list()["versions"], _versions())

    def test_unchanged_page_updates_the_timestamp(self):
        self._write_list(self.RECENT, versions=_versions())
        self._write_page(_page(_entries()))
        code, _ = self._update()
        self.assertEqual(code, 0)
        self.assertEqual(self._list()["versions"], _versions())
        self.assertEqual(self._list()["checkedAt"], self.NOW)

    def test_up_to_two_removed_versions_are_published_with_a_warning(self):
        self._write_list(self.RECENT, versions=["4.42.0", "4.41.0"] + _versions(count=18))
        self._write_page(_page(_entries()))
        code, out = self._update()
        self.assertEqual(code, 0)
        self.assertIn("::warning::No longer on the changelog: 4.42.0, 4.41.0", out)
        self.assertEqual(self._list()["versions"], _versions())

    def test_more_than_two_removed_versions_fail_the_run(self):
        before = ["4.42.0", "4.41.0", "4.39.1"] + _versions(count=17)
        self._write_list(self.RECENT, versions=before)
        self._write_page(_page(_entries()))
        code, out = self._update()
        self.assertEqual(code, 1)
        self.assertIn("::error::Changelog list not updated (3 listed versions are gone from the page", out)
        self.assertEqual(self._list()["versions"], before)

    def test_too_few_versions_fail_the_run(self):
        self._write_list(self.RECENT, versions=_versions())
        self._write_page(_page(_entries(count=pc.LIST_SIZE - 1)))
        code, out = self._update()
        self.assertEqual(code, 1)
        self.assertIn("19 versions, expected 20", out)
        self.assertEqual(self._list()["checkedAt"], self.RECENT)

    def test_a_network_failure_or_a_server_error_only_warns_for_36_hours(self):
        network = [(dict(curl_exit=n, status=status), f"curl exit {n}")
                   for n in (6, 7, 16, 18, 28, 35, 52, 55, 56, 92) for status in ("000", "200")]
        server = [(dict(status=status), f"HTTP {status}") for status in ("500", "503", "520")]
        for fetch, reason in network + server:
            for checked_at, code, kind in ((self.RECENT, 0, "warning"), ("2026-09-25T21:22:00Z", 0, "warning"),
                                           ("2026-09-25T21:21:59Z", 1, "error")):
                with self.subTest(fetch=fetch, checked_at=checked_at):
                    self._write_list(checked_at)
                    self._write_page(_page(_entries()))
                    self.assertEqual(self._update(**fetch), (
                        code, f"::{kind}::Changelog list not updated ({reason}); last updated {checked_at}\n"))
                    self.assertEqual(self._list()["checkedAt"], checked_at)

    def test_any_other_status_or_curl_failure_fails_the_run_at_once(self):
        statuses = [(dict(status=status), f"HTTP {status}") for status in ("301", "403", "404", "405", "204")]
        # A write error, a certificate that does not verify, a bad encoding and a page over --max-filesize.
        exits = [(dict(curl_exit=n), f"curl exit {n}") for n in (23, 60, 61, 63)]
        for fetch, reason in statuses + exits:
            with self.subTest(fetch=fetch):
                self._write_list(self.RECENT)
                self._write_page(_page(_entries()))
                self.assertEqual(self._update(**fetch), (
                    1, f"::error::Changelog list not updated ({reason}); last updated {self.RECENT}\n"))
                self.assertEqual(self._list()["versions"], ["4.38.1"])

    def test_failure_with_no_list_fails_the_run(self):
        code, out = self._update(curl_exit=28, status="000")
        self.assertEqual(code, 1)
        self.assertIn("last updated never", out)
        self.assertFalse(os.path.exists(self.list_path))

    def test_an_unreadable_page_fails_the_run_without_quoting_it(self):
        injected = "injected\n::error::injected"
        pages = {
            "challenge": f"<html><title>{injected}</title></html>",
            "heading": _page([_entry("", heading=injected)] + _entries()),
            "label": _page([_entry("4.41.0", label=injected)] + _entries()),
            "marked section": f"<![{injected}[x]]>",
            "not UTF-8": _page([_entry("4.41.0", notes="injected ?")] + _entries()).encode().replace(b"?", b"\xff"),
            "empty": "",
        }
        for name, page in pages.items():
            with self.subTest(page=name):
                self._write_list(self.RECENT)
                self._write_page(page)
                self._assert_refused_without_quoting()
        self._write_page(_page(_entries()))
        parser_error = mock.patch.object(HTMLParser, "feed", side_effect=AssertionError(injected))
        with self.subTest(page="parser error"), parser_error:
            self._assert_refused_without_quoting()
        with self.subTest(page="missing"):
            os.remove(self.page_path)
            self._assert_refused_without_quoting()

    def _assert_refused_without_quoting(self):
        code, out = self._update()
        self.assertEqual(code, 1)
        self.assertTrue(out.startswith("::error::Changelog list not updated ("), out)
        self.assertEqual(out.count("\n"), 1)
        self.assertNotIn("injected", out)
        self.assertNotIn("0xff", out)
        self.assertEqual(self._list()["versions"], ["4.38.1"])

    def test_update_refuses_a_page_over_the_limit(self):
        page = _page(_entries())
        for limit, expected in ((len(page) - 1, (1, ["4.38.1"])), (len(page), (0, _versions()))):
            with self.subTest(limit=limit), mock.patch.object(pc, "MAX_PAGE_BYTES", limit):
                self._write_list(self.RECENT)
                self._write_page(page)
                code, _ = self._update()
                self.assertEqual((code, self._list()["versions"]), expected)

    def test_publish_writes_a_checked_list(self):
        self._write_list(self.RECENT, versions=_versions(start_minor=39))
        listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions()}
        code, _ = self._publish(listed)
        self.assertEqual(code, 0)
        self.assertEqual(self._list(), listed)

    def test_publish_refuses_a_list_that_fails_the_checks(self):
        def listed(**changes):
            return dict({"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions()}, **changes)
        before = ["4.43.0", "4.42.0", "4.41.0"] + _versions(count=17)
        cases = [
            ("removals", before, listed(), None),
            ("shape", _versions(), listed(source="https://example.com"), None),
            ("too few", _versions(), listed(versions=_versions(count=19)), None),
            ("too many", _versions(), listed(versions=_versions(count=21)), None),
            ("future", _versions(), listed(checkedAt="2026-09-27T09:33:00Z"), None),
            ("not json", _versions(), None, "{"),
            ("nesting", _versions(), None, "[" * 100000 + "]" * 100000),
        ]
        for name, previous, new, raw in cases:
            with self.subTest(case=name):
                self._write_list(self.RECENT, versions=previous)
                code, out = self._publish(new, raw)
                self.assertEqual(code, 1)
                self.assertIn("::error::", out)
                self.assertEqual(self._list()["versions"], previous)

    def test_publish_refuses_a_list_over_the_apps_limit(self):
        listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": self.NOW, "versions": _versions()}
        size = len((json.dumps(listed, indent=2) + "\n").encode("utf-8"))
        for limit, expected in ((size - 1, 1), (size, 0)):
            with self.subTest(limit=limit), mock.patch.object(pc, "MAX_LIST_BYTES", limit):
                self._write_list(self.RECENT, versions=_versions(start_minor=39))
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
    def test_publish_reads_the_list_from_stdin_and_writes_it(self):
        now = "2026-09-27T09:22:00Z"
        listed = {"schema": 1, "source": pc.SOURCE, "checkedAt": now, "versions": _versions()}
        with tempfile.TemporaryDirectory() as tmp:
            list_path = os.path.join(tmp, "list.json")
            for text, code in (("{}", 1), (json.dumps(listed), 0)):
                result = subprocess.run([sys.executable, pc.__file__, "publish", "--list", list_path, "--now", now],
                                        input=text, capture_output=True, text=True, timeout=60)
                self.assertEqual(result.returncode, code, result.stdout + result.stderr)
                self.assertEqual(os.path.exists(list_path), code == 0)
            self.assertEqual(json.loads(_read(list_path)), listed)


class FetchScriptTest(unittest.TestCase):
    """Runs fetch_and_update.sh with a fake curl."""

    SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fetch_and_update.sh")
    FAKE_CURL = f"""#!{sys.executable}
import json, os, shutil, sys
args = sys.argv[1:]
with open(os.environ["FAKE_CURL_LOG"], "a", encoding="utf-8") as f:
    f.write(json.dumps(args) + "\\n")
answer = json.loads(os.environ["FAKE_CURL_ANSWER"])
if "page" in answer:
    shutil.copy(answer["page"], args[args.index("-o") + 1])
sys.stderr.write(answer.get("stderr", ""))
sys.stdout.write(answer.get("status", "200"))
sys.exit(answer.get("exit", 0))
"""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.list_path = os.path.join(self.dir.name, "list.json")
        self.log_path = os.path.join(self.dir.name, "calls.log")
        checked_at = (datetime.now(timezone.utc) - timedelta(hours=1)).strftime(pc.TIMESTAMP_FORMAT)
        with open(self.list_path, "w", encoding="utf-8") as f:
            json.dump({"schema": 1, "source": pc.SOURCE, "checkedAt": checked_at, "versions": LIST_2026_12_23}, f)
        bin_dir = os.path.join(self.dir.name, "bin")
        os.mkdir(bin_dir)
        with open(os.path.join(bin_dir, "curl"), "w", encoding="utf-8") as f:
            f.write(self.FAKE_CURL)
        os.chmod(os.path.join(bin_dir, "curl"), 0o755)
        self.env = dict(os.environ, PATH=bin_dir + os.pathsep + os.environ["PATH"], FAKE_CURL_LOG=self.log_path)

    def tearDown(self):
        self.dir.cleanup()

    def _run(self, **answer):
        work = tempfile.mkdtemp(dir=self.dir.name)
        result = subprocess.run(["bash", self.SCRIPT, self.list_path], cwd=work,
                                env=dict(self.env, FAKE_CURL_ANSWER=json.dumps(answer)),
                                capture_output=True, text=True, timeout=60)
        return result.returncode, result.stdout + result.stderr

    def test_fetches_the_page_once_and_updates_the_list(self):
        self.assertEqual(self._run(page=REAL_PAGE), (0, "20 versions, newest 4.48.4\n"))
        self.assertEqual([json.loads(line) for line in _read(self.log_path).splitlines()], [[
            "-s", "--compressed", "--max-time", "60", "--max-filesize", "5M", "-o", "page.html", "-w", "%{http_code}",
            "-A", "Gravel-changelog-list (+https://github.com/david-cant-code/pebble-app-degoogled)",
            "https://repebble.com/changelog/pebbleos"]])
        # curl reads 5M as 5 * 1024 * 1024 bytes (tag curl-8_18_0, src/tool_getparam.c, GetSizeParameter).
        self.assertEqual(pc.MAX_PAGE_BYTES, 5 * 1024 * 1024)
        self.assertEqual(json.loads(_read(self.list_path))["versions"][0], "4.48.4")

    def test_keeps_the_list_when_the_fetch_fails(self):
        cases = [
            (dict(page=REAL_PAGE, exit=18, stderr="curl: (18) x::error::injected"), 0,
             "::warning::Changelog list not updated (curl exit 18)"),
            (dict(status="000", exit=28), 0, "::warning::Changelog list not updated (curl exit 28)"),
            (dict(page=REAL_PAGE, exit=63), 1, "::error::Changelog list not updated (curl exit 63)"),
            (dict(page=REAL_PAGE, status="502"), 0, "::warning::Changelog list not updated (HTTP 502)"),
            (dict(page=REAL_PAGE, status="301"), 1, "::error::Changelog list not updated (HTTP 301)"),
            (dict(), 1, "::error::Changelog list not updated ("),
        ]
        for answer, code, expected in cases:
            with self.subTest(answer=answer):
                actual_code, out = self._run(**answer)
                self.assertEqual(actual_code, code, out)
                self.assertTrue(out.startswith(expected), out)
                self.assertNotIn("injected", out)
                self.assertEqual(json.loads(_read(self.list_path))["versions"], LIST_2026_12_23)


if __name__ == "__main__":
    unittest.main()
