#!/usr/bin/env python3
"""Measure a packaged CrawlSight CLI against a generated localhost site."""

import argparse
import functools
import json
import re
import shutil
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

HEAP_COLUMNS = ("S0U", "S1U", "EU", "OU")
BODY_TEXT = "<p>" + "CrawlSight benchmark content. " * 72 + "</p>"


class Fixture(BaseHTTPRequestHandler):
    def __init__(self, *args, page_count, menu_links=0, **kwargs):
        self.menu_links = menu_links
        self.page_count = page_count
        self.width = max(1, min(1980, (page_count - 1) // 5))
        super().__init__(*args, **kwargs)

    def do_GET(self):
        if self.path == "/robots.txt":
            self.respond("text/plain", "User-agent: *\nDisallow:\n")
            return

        if self.path == "/":
            index = 0
            links = range(1, self.width + 1)
        else:
            match = re.fullmatch(r"/page/(\d+)", self.path)
            if not match or not 0 < int(match[1]) < self.page_count:
                self.send_error(404)
                return
            index = int(match[1])
            links = sorted({
                target
                for start in (index + 1, index + self.width)
                for target in range(start, min(start + 6, self.page_count))
            })

        heading = f"Benchmark page {index}"
        navigation = "".join(f'<a href="/page/{target}">Page {target}</a>' for target in links)
        if self.menu_links:
            navigation += "".join(
                f'<a href="/page/{target}">Related product {target}</a>'
                for target in range(1, min(1 + self.menu_links, self.page_count))
            )
        title = f"<title>{heading}</title>" if index % 100 else ""
        html = (
            f'<html><head>{title}<meta name="description" '
            f'content="Synthetic metadata for benchmark page {index}.">'
            f'</head><body><h1>{heading}</h1><h2>Sample section</h2>{BODY_TEXT}{navigation}</body></html>'
        )
        self.respond("text/html", html)

    def respond(self, content_type, content):
        body = content.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", content_type + "; charset=UTF-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


def peak_heap_kib(samples):
    columns = {}
    observations = []
    for line in samples.splitlines():
        fields = line.split()
        if all(column in fields for column in HEAP_COLUMNS):
            columns = {column: fields.index(column) for column in HEAP_COLUMNS}
        elif fields and columns:
            try:
                observations.append(sum(float(fields[index]) for index in columns.values()))
            except (ValueError, IndexError):
                continue
    if not observations:
        raise RuntimeError("No jstat heap samples. Use java and jstat from the same local JDK.")
    return max(observations), len(observations)


def measure(java, jstat, jar, origin, pages, export_json):
    with tempfile.TemporaryDirectory(prefix="crawlsight-benchmark-") as temporary:
        scratch = Path(temporary)
        report = scratch / "audit.json"
        command = [
            java, "-Xms64m", "-Xmx512m", "-XX:+UseG1GC", "-XX:ActiveProcessorCount=4",
            "-jar", str(jar), "crawl", origin, str(pages), "--delay-ms", "1",
        ]
        if export_json:
            command.extend(("--json", str(report)))

        log = scratch / "cli.log"
        heap = scratch / "heap.tsv"
        elapsed_start = time.monotonic()
        peak_rss = 0
        with log.open("w") as cli_log, heap.open("w") as heap_log:
            child = subprocess.Popen(command, stdout=cli_log, stderr=subprocess.STDOUT)
            sampler = None
            try:
                sampler = subprocess.Popen(
                    [jstat, "-gc", str(child.pid), "100ms"], stdout=heap_log, stderr=subprocess.STDOUT,
                )
                while child.poll() is None:
                    sample = subprocess.run(["ps", "-o", "rss=", "-p", str(child.pid)],
                                            capture_output=True, text=True, check=False).stdout.strip()
                    if sample.isdecimal():
                        peak_rss = max(peak_rss, int(sample))
                    time.sleep(0.1)
                elapsed = time.monotonic() - elapsed_start
            finally:
                if child.poll() is None:
                    child.kill()
                    child.wait()
                if sampler:
                    if sampler.poll() is None:
                        sampler.terminate()
                    sampler.wait(timeout=5)

        summary = log.read_text(encoding="utf-8").splitlines()
        expected = {
            f"URLs attempted: {pages}", "Fetch errors: 0", "Discovered URLs left unvisited: 0",
            f"Unique URLs discovered: {pages}", "Hreflang reciprocity findings: 0",
        }
        if (child.returncode or not expected.issubset(summary)
                or any("Discovery truncated" in line for line in summary)):
            raise RuntimeError(f"Benchmark crawl was incomplete (exit {child.returncode}): {summary[-12:]}")
        if not peak_rss:
            raise RuntimeError("No RSS samples. Check that ps can read the Java process.")
        peak_heap, samples = peak_heap_kib(heap.read_text(encoding="utf-8"))
        if export_json:
            audit = json.loads(report.read_text(encoding="utf-8"))
            expected_sources = {origin if index == 0 else f"{origin}page/{index}"
                                for index in range(0, pages, 100)}
            actual_sources = [finding["key"]["source"] for finding in audit["findings"]
                              if finding["key"]["rule"] == "MISSING_PAGE_TITLE"]
            coverage = audit["coverage"]
            if (set(actual_sources) != expected_sources or len(actual_sources) != len(expected_sources)
                    or len(coverage["urls"]) != pages
                    or any(item["state"] != "FETCHED" or item["statusCode"] != 200 for item in coverage["urls"])):
                raise RuntimeError("Unexpected report coverage or missing-title finding set.")
        return elapsed, peak_heap / 1024, peak_rss / 1024, report.stat().st_size if export_json else 0, samples


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path, help="built CrawlSight executable JAR")
    parser.add_argument("--java", default=shutil.which("java"), help="path to java")
    parser.add_argument("--jstat", default=shutil.which("jstat"), help="path to the matching JDK's jstat")
    parser.add_argument("--menu-links", type=int, default=0, choices=range(501), metavar="0-500", help="repeat product links on every page")
    parser.add_argument("--sizes", nargs="+", type=int, default=[100, 500, 1000, 5000, 10000])
    parser.add_argument("--repeats", type=int, default=2)
    options = parser.parse_args()
    if not options.java or not options.jstat or not options.jar.is_file():
        parser.error("provide a built JAR and a JDK containing java and jstat")
    if any(not 2 <= size <= 10_000 for size in options.sizes) or options.repeats < 1:
        parser.error("use 2–10,000 pages per fixture and at least one repeat")

    print("pages,export_json,trial,elapsed_seconds,sampled_peak_heap_mib,sampled_peak_rss_mib,json_bytes,heap_samples,verified_missing_titles",
          flush=True)
    for pages in options.sizes:
        handler = functools.partial(Fixture, page_count=pages, menu_links=options.menu_links)
        with HTTPServer(("127.0.0.1", 0), handler) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            origin = f"http://127.0.0.1:{server.server_port}/"
            try:
                for trial in range(1, options.repeats + 1):
                    for mode in ((False, True) if trial % 2 else (True, False)):
                        elapsed, heap, rss, size, samples = measure(
                            options.java, options.jstat, options.jar.resolve(), origin, pages, mode,
                        )
                        print(f"{pages},{str(mode).lower()},{trial},{elapsed:.2f},{heap:.2f},{rss:.2f},{size},{samples},{(pages + 99) // 100 if mode else ''}",
                              flush=True)
            finally:
                server.shutdown()
                thread.join()


if __name__ == "__main__":
    main()
