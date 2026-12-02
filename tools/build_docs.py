#!/usr/bin/env python3
"""
Build the design documentation: Markdown -> static HTML (+ combined PDF).

Source of truth is Markdown under docs/design and docs/adr. Mermaid diagrams are
pre-rendered to inline SVG in a headless browser, so the generated HTML is fully
self-contained (no CDN at view time) and the PDF matches the HTML exactly.

Requirements:
  - pandoc >= 2.9 on PATH
  - Python 3.10+, `pip install playwright && playwright install chromium`
  - mermaid.min.js (v11): pass --mermaid-js PATH, or set MERMAID_JS,
    or let the script fetch it from jsDelivr at build time.

Usage:
  python tools/build_docs.py                # builds docs/site/*.html and docs/pdf/*.pdf
  python tools/build_docs.py --no-pdf       # HTML only
"""
from __future__ import annotations

import argparse
import datetime as dt
import html
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
SITE = DOCS / "site"
PDF_DIR = DOCS / "pdf"
CSS = Path(__file__).resolve().parent / "doc-style.css"
MERMAID_CDN = "https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.min.js"
TITLE = "Turing MD Aggregator - Design"


def sources() -> list[Path]:
    design = sorted((DOCS / "design").glob("*.md"))
    adrs = sorted((DOCS / "adr").glob("*.md")) if (DOCS / "adr").exists() else []
    return design + adrs


def md_title(path: Path) -> str:
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("# "):
            return line[2:].strip()
    return path.stem


def out_name(path: Path) -> str:
    prefix = "adr-" if path.parent.name == "adr" else ""
    return prefix + path.stem.lower() + ".html"


def rewrite_links(body: str) -> str:
    # ../adr/ADR-001-x.md -> adr-adr-001-x.html ; 01-domain-model.md -> 01-domain-model.html
    def repl(m: re.Match) -> str:
        target, anchor = m.group(1), m.group(2) or ""
        p = Path(target)
        prefix = "adr-" if "adr" in p.parts[:-1] else ""
        return f'href="{prefix}{p.stem.lower()}.html{anchor}"'
    return re.sub(r'href="([^"#:]+?\.md)(#[^"]*)?"', repl, body)


def pandoc_fragment(md_text: str) -> str:
    res = subprocess.run(
        ["pandoc", "-f", "gfm+attributes", "-t", "html5", "--no-highlight"],
        input=md_text.encode("utf-8"), capture_output=True, check=True)
    return rewrite_links(res.stdout.decode("utf-8"))


def nav_html(items: list[tuple[str, str]], current: str | None) -> str:
    lis = []
    for href, title in items:
        cls = ' class="current"' if href == current else ""
        lis.append(f'<li><a href="{href}"{cls}>{html.escape(title)}</a></li>')
    return '<nav class="sidebar"><a class="brand" href="index.html">Turing MD Aggregator</a><ul>' + "".join(lis) + "</ul></nav>"


def page(title: str, body: str, nav: str, css: str, mermaid_src: str) -> str:
    built = dt.datetime.now().strftime("%Y-%m-%d %H:%M")
    return f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{html.escape(title)}</title>
<style>{css}</style></head>
<body>{nav}<main class="content">{body}
<footer>Generated from Markdown sources in <code>docs/</code> on {built}. Edit the Markdown, not this file.</footer>
</main>
<script id="mermaid-loader" src="{mermaid_src}"></script>
<script id="mermaid-init">
document.querySelectorAll('pre.mermaid').forEach(function(pre) {{
  var d = document.createElement('div'); d.className = 'mermaid';
  d.textContent = pre.textContent; pre.replaceWith(d);
}});
mermaid.initialize({{ startOnLoad: false, theme: 'neutral', securityLevel: 'strict',
  flowchart: {{ htmlLabels: false }}, fontFamily: 'Segoe UI, Helvetica, Arial, sans-serif' }});
mermaid.run({{ querySelector: 'div.mermaid' }}).then(function() {{ window.__mermaidDone = true; }})
  .catch(function(e) {{ console.error(e); window.__mermaidDone = true; }});
</script>
</body></html>"""


def render(pages: dict[Path, str], pdf_page: Path | None, mermaid_js: str | None) -> None:
    from playwright.sync_api import sync_playwright
    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context()
        if mermaid_js:
            js = Path(mermaid_js).read_bytes()
            ctx.route(MERMAID_CDN, lambda r: r.fulfill(body=js, content_type="application/javascript"))
        pg = ctx.new_page()
        for path, raw in pages.items():
            path.write_text(raw, encoding="utf-8")
            pg.goto(path.as_uri())
            pg.wait_for_function("window.__mermaidDone === true", timeout=60000)
            # Freeze: drop the scripts so the saved HTML is static and self-contained.
            pg.evaluate("""() => { ['mermaid-loader','mermaid-init'].forEach(id => {
                const e = document.getElementById(id); if (e) e.remove(); }); }""")
            path.write_text("<!DOCTYPE html>\n" + pg.content(), encoding="utf-8")
            if pdf_page is not None and path == pdf_page:
                PDF_DIR.mkdir(parents=True, exist_ok=True)
                pg.emulate_media(media="print")
                pg.pdf(path=str(PDF_DIR / "turing-md-aggregator-design.pdf"), format="A4",
                       print_background=True, margin={"top": "16mm", "bottom": "16mm", "left": "14mm", "right": "14mm"},
                       display_header_footer=True,
                       header_template="<div></div>",
                       footer_template='<div style="font-size:8px;width:100%;text-align:center;color:#888">'
                                       'Turing MD Aggregator - Design &middot; page <span class="pageNumber"></span> / <span class="totalPages"></span></div>')
        browser.close()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--mermaid-js", default=os.environ.get("MERMAID_JS"))
    ap.add_argument("--no-pdf", action="store_true")
    args = ap.parse_args()

    css = CSS.read_text(encoding="utf-8")
    srcs = sources()
    if not srcs:
        print("no sources found", file=sys.stderr)
        return 1
    SITE.mkdir(parents=True, exist_ok=True)
    nav_items = [(out_name(s), md_title(s)) for s in srcs]
    pages: dict[Path, str] = {}

    # Index page from docs/README.md
    index_md = (DOCS / "README.md").read_text(encoding="utf-8")
    pages[SITE / "index.html"] = page(TITLE, pandoc_fragment(index_md).replace('href="design/', 'href="').replace('href="adr/', 'href="adr-'),
                                      nav_html(nav_items, "index.html"), css, MERMAID_CDN)
    for s in srcs:
        name = out_name(s)
        pages[SITE / name] = page(md_title(s), pandoc_fragment(s.read_text(encoding="utf-8")),
                                  nav_html(nav_items, name), css, MERMAID_CDN)

    # Combined print document (one HTML, one PDF)
    combined_body = ['<section class="cover"><h1>Turing MD Aggregator</h1><p class="subtitle">Market data aggregator &mdash; design</p>'
                     f'<p class="meta">FX spot &amp; forwards &middot; build {dt.date.today().isoformat()}</p></section>']
    toc = "".join(f"<li>{html.escape(t)}</li>" for _, t in nav_items)
    combined_body.append(f'<section class="toc"><h2>Contents</h2><ol>{toc}</ol></section>')
    for s in srcs:
        combined_body.append('<section class="chapter">' + pandoc_fragment(s.read_text(encoding="utf-8")) + "</section>")
    combined = SITE / "design-all.html"
    pages[combined] = page(TITLE, "\n".join(combined_body), "", css, MERMAID_CDN).replace("<body>", '<body class="print-doc">')

    render(pages, None if args.no_pdf else combined, args.mermaid_js)
    print(f"built {len(pages)} HTML pages into {SITE}" + ("" if args.no_pdf else f" and PDF into {PDF_DIR}"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
