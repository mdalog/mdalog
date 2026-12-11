#!/usr/bin/env python3
"""Render mdalog's GitHub Releases as the website's releases page and Atom feed.

Usage: python3 scripts/site-releases.py <releases.json> <out-dir> <site-template>

<releases.json> is the output of

    gh api --paginate --slurp -H "Accept: application/vnd.github.html+json" \
        repos/mdalog/mdalog/releases

that is, a JSON array of pages, each an array of releases (a flat array of
releases is accepted too). The html+json media type makes GitHub include
``body_html``, the release notes rendered the way the GitHub Release shows
them (emoji shortcodes included).

Writes <out-dir>/releases/index.html, built from <site-template> by replacing
its ``<!-- RELEASES -->`` placeholder, and <out-dir>/releases/feed.xml, an Atom
feed. Draft releases are skipped. Standard library only, so the Pages workflow
needs no setup step.
"""

import datetime
import json
import os
import sys
from html import escape
from xml.sax.saxutils import escape as xml_escape

SITE = "https://mdalog.com"
PAGE_URL = SITE + "/releases/"
FEED_URL = SITE + "/releases/feed.xml"
PLACEHOLDER = "<!-- RELEASES -->"


def load_releases(path):
    with open(path, encoding="utf-8") as f:
        data = json.load(f)
    if not isinstance(data, list):
        raise SystemExit(f"{path}: expected a JSON array")
    # --slurp wraps each page in an array; flatten those.
    flat = []
    for item in data:
        flat.extend(item if isinstance(item, list) else [item])
    releases = [r for r in flat if not r.get("draft")]
    for r in releases:
        if not r.get("tag_name"):
            raise SystemExit(f"{path}: release without tag_name: {r.get('html_url')}")
    releases.sort(key=timestamp, reverse=True)
    return releases


def timestamp(release):
    """The release's publication time as an RFC 3339 string (UTC, 'Z')."""
    return release.get("published_at") or release.get("created_at") or ""


def render_release(r):
    tag = r["tag_name"]
    name = r.get("name") or tag
    ts = timestamp(r)
    date = ts[:10]
    badge = ' <span class="pill pre">pre-release</span>' if r.get("prerelease") else ""
    date_html = f' <time class="date" datetime="{escape(ts)}">{escape(date)}</time>' if ts else ""
    body = (r.get("body_html") or "").strip() or "<p>No release notes.</p>"
    return (
        f'    <article class="release" id="{escape(tag)}">\n'
        f'      <h2><a href="#{escape(tag)}">{escape(name)}</a>{date_html}{badge}</h2>\n'
        f'      <div class="body">\n{body}\n      </div>\n'
        f'      <p class="gh"><a href="{escape(r["html_url"])}">{escape(tag)} on GitHub</a>'
        f" · downloads and checksums</p>\n"
        f"    </article>"
    )


def render_page(releases, template):
    if template.count(PLACEHOLDER) != 1:
        raise SystemExit(f"template must contain {PLACEHOLDER} exactly once")
    if releases:
        items = "\n".join(render_release(r) for r in releases)
    else:
        items = '    <p class="empty">No releases yet.</p>'
    return template.replace(PLACEHOLDER, items)


def render_feed(releases):
    now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    updated = max((timestamp(r) for r in releases), default="") or now
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<feed xmlns="http://www.w3.org/2005/Atom">',
        "  <title>mdalog releases</title>",
        "  <subtitle>Release notes for every mdalog version.</subtitle>",
        f"  <id>{PAGE_URL}</id>",
        f"  <updated>{updated}</updated>",
        f'  <link rel="self" type="application/atom+xml" href="{FEED_URL}"/>',
        f'  <link rel="alternate" type="text/html" href="{PAGE_URL}"/>',
        "  <author><name>mdalog</name><uri>https://github.com/mdalog/mdalog</uri></author>",
        f"  <icon>{SITE}/favicon.svg</icon>",
    ]
    for r in releases:
        tag = r["tag_name"]
        title = r.get("name") or tag
        if r.get("prerelease"):
            title += " (pre-release)"
        ts = timestamp(r) or updated
        body = r.get("body_html") or ""
        attr = {'"': "&quot;"}
        lines += [
            "  <entry>",
            f"    <title>mdalog {xml_escape(title)}</title>",
            f'    <link rel="alternate" type="text/html" href="{xml_escape(PAGE_URL + "#" + tag, attr)}"/>',
            f'    <link rel="related" type="text/html" href="{xml_escape(r["html_url"], attr)}"/>',
            f"    <id>{xml_escape(r['html_url'])}</id>",
            f"    <published>{ts}</published>",
            f"    <updated>{ts}</updated>",
            f'    <content type="html">{xml_escape(body)}</content>',
            "  </entry>",
        ]
    lines.append("</feed>")
    return "\n".join(lines) + "\n"


def main(argv):
    if len(argv) != 4:
        print(__doc__.split("\n\n")[1], file=sys.stderr)
        return 2
    releases_json, out_dir, template_path = argv[1:]
    releases = load_releases(releases_json)
    with open(template_path, encoding="utf-8") as f:
        template = f.read()
    target = os.path.join(out_dir, "releases")
    os.makedirs(target, exist_ok=True)
    with open(os.path.join(target, "index.html"), "w", encoding="utf-8") as f:
        f.write(render_page(releases, template))
    with open(os.path.join(target, "feed.xml"), "w", encoding="utf-8") as f:
        f.write(render_feed(releases))
    print(f"wrote {len(releases)} release(s) to {target}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
