#!/usr/bin/env python3
"""
Build the design documentation: Markdown -> static HTML site (dark) + combined PDF (light).

Source of truth is Markdown under docs/design and docs/adr. Mermaid diagrams are
pre-rendered to inline SVG in a headless browser, so the generated HTML is fully
self-contained (no CDN at view time) and the PDF matches the HTML exactly.

Diagram colours: every Mermaid flowchart tags its nodes with a component class
(venue, adapter, norm, queue, engine, dist, consumer, warn). The classDef lines in
the Markdown use the light palette (for GitHub); at build time they are replaced
by the palette of the target theme (dark for the site, light for the PDF).

Requirements:
  - pandoc >= 2.9 on PATH
  - Python 3.10+, `pip install playwright && playwright install chromium`
  - mermaid.min.js (v11): pass --mermaid-js PATH, or set MERMAID_JS,
    or let the script fetch it from jsDelivr at build time.

Usage:
  python tools/build_docs.py                # docs/site/*.html and docs/pdf/*.pdf
  python tools/build_docs.py --no-pdf       # HTML only
"""
from __future__ import annotations

import argparse
import datetime as dt
import html
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
SITE = DOCS / "site"
PDF_DIR = DOCS / "pdf"
TOOLS = Path(__file__).resolve().parent
SITE_CSS = TOOLS / "site.css"
PRINT_CSS = TOOLS / "doc-style.css"
MERMAID_CDN = "https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.min.js"
PDF_NAME = "turing-md-aggregator-design.pdf"
PROJECT = "Turing MD Aggregator"

# Component palette: (fill, stroke, text) per theme.
PALETTE = {
    "dark": {
        "venue":    ("#3a2a10", "#f5a524", "#ffe4b5"),
        "adapter":  ("#0e3a35", "#2dd4bf", "#ccfbf1"),
        "norm":     ("#122c4d", "#60a5fa", "#dbeafe"),
        "queue":    ("#2b1d4f", "#a78bfa", "#ede9fe"),
        "engine":   ("#46192d", "#f472b6", "#fce7f3"),
        "dist":     ("#12361f", "#4ade80", "#dcfce7"),
        "consumer": ("#232a35", "#94a3b8", "#e2e8f0"),
        "warn":     ("#451a1a", "#f87171", "#fee2e2"),
    },
    "light": {
        "venue":    ("#fff4e0", "#d97706", "#78350f"),
        "adapter":  ("#e6fbf7", "#0d9488", "#134e4a"),
        "norm":     ("#e8f1fe", "#2563eb", "#1e3a8a"),
        "queue":    ("#f1ecfe", "#7c3aed", "#4c1d95"),
        "engine":   ("#fde9f2", "#db2777", "#831843"),
        "dist":     ("#e9fbef", "#16a34a", "#14532d"),
        "consumer": ("#f1f5f9", "#64748b", "#1e293b"),
        "warn":     ("#fef2f2", "#dc2626", "#7f1d1d"),
    },
}

MERMAID_THEME = {
    "dark": {
        "darkMode": True, "background": "#0d1117", "fontFamily": "Inter, Segoe UI, Helvetica, Arial, sans-serif",
        "primaryColor": "#18202c", "primaryTextColor": "#e6edf3", "primaryBorderColor": "#3b4a5e",
        "secondaryColor": "#18202c", "tertiaryColor": "#121924", "lineColor": "#7d8ba0", "textColor": "#c9d4e0",
        "clusterBkg": "#111823", "clusterBorder": "#2a3646", "titleColor": "#9fb0c4", "edgeLabelBackground": "#0d1117",
        "actorBkg": "#122c4d", "actorBorder": "#60a5fa", "actorTextColor": "#dbeafe", "actorLineColor": "#3b4a5e",
        "signalColor": "#c9d4e0", "signalTextColor": "#c9d4e0", "labelBoxBkgColor": "#18202c",
        "labelBoxBorderColor": "#3b4a5e", "labelTextColor": "#e6edf3", "loopTextColor": "#c9d4e0",
        "noteBkgColor": "#3a2a10", "noteBorderColor": "#f5a524", "noteTextColor": "#ffe4b5",
        "activationBkgColor": "#2b1d4f", "activationBorderColor": "#a78bfa", "sequenceNumberColor": "#0d1117",
    },
    "light": {
        "darkMode": False, "background": "#ffffff", "fontFamily": "Inter, Segoe UI, Helvetica, Arial, sans-serif",
        "primaryColor": "#f4f6f9", "primaryTextColor": "#1d2230", "primaryBorderColor": "#c5ccd6",
        "secondaryColor": "#f4f6f9", "tertiaryColor": "#f8fafc", "lineColor": "#6b7686", "textColor": "#334155",
        "clusterBkg": "#f8fafc", "clusterBorder": "#d5dbe3", "titleColor": "#475569", "edgeLabelBackground": "#ffffff",
        "actorBkg": "#e8f1fe", "actorBorder": "#2563eb", "actorTextColor": "#1e3a8a", "actorLineColor": "#94a3b8",
        "signalColor": "#334155", "signalTextColor": "#334155", "labelBoxBkgColor": "#f4f6f9",
        "labelBoxBorderColor": "#c5ccd6", "labelTextColor": "#1d2230", "loopTextColor": "#334155",
        "noteBkgColor": "#fff4e0", "noteBorderColor": "#d97706", "noteTextColor": "#78350f",
        "activationBkgColor": "#f1ecfe", "activationBorderColor": "#7c3aed", "sequenceNumberColor": "#ffffff",
    },
}

# Accent per document (matches the component palette).
DOC_ACCENT = {"00": "consumer", "01": "norm", "02": "adapter", "03": "engine", "04": "queue", "05": "dist", "ADR": "venue"}


@dataclass
class Doc:
    src: Path
    out: str
    title: str
    group: str            # "Design" or "Decisions"
    num: str              # "00".."05" or "ADR-001"
    summary: str = ""
    body: str = ""
    toc: list[tuple[int, str, str]] = field(default_factory=list)


# ---------------------------------------------------------------- markdown -> html

def pandoc_fragment(md_text: str) -> str:
    res = subprocess.run(
        ["pandoc", "-f", "gfm+attributes", "-t", "html5", "--highlight-style=pygments"],
        input=md_text.encode("utf-8"), capture_output=True, check=True)
    return rewrite_links(res.stdout.decode("utf-8"))


def rewrite_links(body: str) -> str:
    def repl(m: re.Match) -> str:
        p = Path(m.group(1))
        prefix = "adr-" if "adr" in p.parts[:-1] else ""
        return f'href="{prefix}{p.stem.lower()}.html{m.group(2) or ""}"'
    return re.sub(r'href="([^"#:]+?\.md)(#[^"]*)?"', repl, body)


def strip_tags(s: str) -> str:
    return html.unescape(re.sub(r"<[^>]+>", "", s)).strip()


def extract_toc(body: str) -> list[tuple[int, str, str]]:
    return [(int(m.group(1)), m.group(2), strip_tags(m.group(3)))
            for m in re.finditer(r'<h([23]) id="([^"]+)"[^>]*>(.*?)</h\1>', body, re.S)]


def readme_summaries() -> dict[str, str]:
    text = (DOCS / "README.md").read_text(encoding="utf-8")
    out = {}
    for m in re.finditer(r"^\|\s*[^|]*\|\s*\[([^\]]+)\]\(([^)]+\.md)\)\s*\|\s*([^|]+?)\s*\|", text, re.M):
        out[Path(m.group(2)).stem.lower()] = m.group(3).strip()
    return out


def load_docs() -> list[Doc]:
    summaries = readme_summaries()
    docs: list[Doc] = []
    for src in sorted((DOCS / "design").glob("*.md")):
        docs.append(Doc(src, src.stem.lower() + ".html", "", "Design", src.stem[:2]))
    if (DOCS / "adr").exists():
        for src in sorted((DOCS / "adr").glob("*.md")):
            docs.append(Doc(src, "adr-" + src.stem.lower() + ".html", "", "Decisions", "-".join(src.stem.split("-")[:2])))
    for d in docs:
        md = d.src.read_text(encoding="utf-8")
        d.title = next((l[2:].strip() for l in md.splitlines() if l.startswith("# ")), d.src.stem)
        d.summary = summaries.get(d.src.stem.lower(), "")
        d.body = pandoc_fragment(md)
        d.toc = extract_toc(d.body)
    return docs


# ---------------------------------------------------------------- page chrome

def short_title(d: Doc) -> str:
    t = re.sub(r"^\d\d:\s*", "", d.title)
    return re.sub(r"^ADR-\d+:\s*", "", t)


def accent(d: Doc) -> str:
    return DOC_ACCENT.get("ADR" if d.group == "Decisions" else d.num, "norm")


def sidebar(docs: list[Doc], current: str) -> str:
    parts = ['<nav class="sidebar" aria-label="Documentation">',
             '<div class="search"><input id="q" type="search" placeholder="Search headings..." autocomplete="off">'
             '<ul id="results" class="results"></ul></div>',
             f'<a class="nav-home{" current" if current == "index.html" else ""}" href="index.html">Home</a>']
    for group in ("Design", "Decisions"):
        items = [d for d in docs if d.group == group]
        if not items:
            continue
        parts.append(f'<div class="nav-group">{group}</div><ul>')
        for d in items:
            cls = " current" if d.out == current else ""
            parts.append(f'<li><a class="nav-link{cls} acc-{accent(d)}" href="{d.out}">'
                         f'<span class="num">{html.escape(d.num)}</span><span>{html.escape(short_title(d))}</span></a></li>')
        parts.append("</ul>")
    parts.append(f'<div class="nav-group">Downloads</div><ul><li><a class="nav-link" href="../pdf/{PDF_NAME}">'
                 '<span class="num">PDF</span><span>Full design</span></a></li></ul></nav>')
    return "".join(parts)


def toc_html(toc: list[tuple[int, str, str]]) -> str:
    if not toc:
        return ""
    lis = "".join(f'<li class="l{lvl}"><a href="#{hid}">{html.escape(txt)}</a></li>' for lvl, hid, txt in toc)
    return f'<aside class="toc"><div class="toc-title">On this page</div><ul>{lis}</ul></aside>'


def pager(prev: Doc | None, nxt: Doc | None) -> str:
    def card(d: Doc | None, label: str, cls: str) -> str:
        if d is None:
            return '<span></span>'
        return (f'<a class="pager-card {cls}" href="{d.out}"><span class="pager-label">{label}</span>'
                f'<span class="pager-title">{html.escape(d.title)}</span></a>')
    return f'<div class="pager">{card(prev, "Previous", "prev")}{card(nxt, "Next", "next")}</div>'


def topbar() -> str:
    return ('<header class="topbar"><button class="menu" aria-label="Toggle navigation" '
            'onclick="document.body.classList.toggle(\'nav-open\')">&#9776;</button>'
            f'<a class="logo" href="index.html"><span class="logo-mark"></span>{PROJECT}</a>'
            '<span class="pill">Design &middot; Draft v0.1</span><span class="spacer"></span>'
            f'<a class="top-link" href="../pdf/{PDF_NAME}">Download PDF</a></header>')


def mermaid_script(theme: str) -> str:
    defs = "\n".join(f"  classDef {k} fill:{f},stroke:{s},color:{c},stroke-width:1.5px"
                     for k, (f, s, c) in PALETTE[theme].items())
    defs += ("\n  classDef layer fill:#111823,stroke:#2a3646,color:#9fb0c4" if theme == "dark"
             else "\n  classDef layer fill:#f8fafc,stroke:#d5dbe3,color:#475569")
    cfg = {"startOnLoad": False, "theme": "base", "securityLevel": "strict",
           "themeVariables": MERMAID_THEME[theme],
           "flowchart": {"htmlLabels": False, "curve": "basis", "padding": 12, "nodeSpacing": 34, "rankSpacing": 44},
           "sequence": {"mirrorActors": False, "messageFontSize": 13, "actorFontSize": 14}}
    return f"""<script id="mermaid-loader" src="{MERMAID_CDN}"></script>
<script id="mermaid-init">
(function() {{
  var DEFS = {json.dumps(defs)};
  document.querySelectorAll('pre.mermaid').forEach(function(pre) {{
    var src = pre.textContent;
    if (/^\\s*(flowchart|graph)\\b/.test(src)) {{
      src = src.split('\\n').filter(function(l) {{ return !/^\\s*classDef\\s/.test(l); }}).join('\\n') + '\\n' + DEFS;
      var subs = (src.match(/^\\s*subgraph\\s+([A-Za-z0-9_]+)/gm) || []).map(function(s) {{ return s.trim().split(/\\s+/)[1]; }});
      if (subs.length) src += '\\n  class ' + subs.join(',') + ' layer';
    }}
    var fig = document.createElement('figure'); fig.className = 'diagram';
    var d = document.createElement('div'); d.className = 'mermaid'; d.textContent = src;
    fig.appendChild(d); pre.replaceWith(fig);
  }});
  mermaid.initialize({json.dumps(cfg)});
  mermaid.run({{ querySelector: 'div.mermaid' }})
    .then(function() {{ window.__mermaidDone = true; }})
    .catch(function(e) {{ console.error(e); window.__mermaidDone = true; }});
}})();
</script>"""


SITE_JS = """<script>
(function() {
  var bar = document.querySelector('.progress');
  function onScroll() {
    var h = document.documentElement, max = h.scrollHeight - h.clientHeight;
    if (bar) bar.style.width = (max > 0 ? (h.scrollTop / max) * 100 : 0) + '%';
  }
  document.addEventListener('scroll', onScroll, { passive: true }); onScroll();
  var links = Array.prototype.slice.call(document.querySelectorAll('.toc a'));
  if (links.length && 'IntersectionObserver' in window) {
    var map = {}; links.forEach(function(a) { map[a.getAttribute('href').slice(1)] = a; });
    var obs = new IntersectionObserver(function(entries) {
      entries.forEach(function(e) {
        if (e.isIntersecting) { links.forEach(function(a) { a.classList.remove('active'); });
          var a = map[e.target.id]; if (a) a.classList.add('active'); }
      });
    }, { rootMargin: '0px 0px -75% 0px' });
    Object.keys(map).forEach(function(id) { var el = document.getElementById(id); if (el) obs.observe(el); });
  }
  var q = document.getElementById('q'), res = document.getElementById('results');
  var IDX = window.__SEARCH_INDEX || [];
  if (q) q.addEventListener('input', function() {
    var v = q.value.trim().toLowerCase(); res.innerHTML = '';
    if (v.length < 2) return;
    IDX.filter(function(e) { return e.t.toLowerCase().indexOf(v) >= 0; }).slice(0, 12).forEach(function(e) {
      var li = document.createElement('li'), a = document.createElement('a');
      a.href = e.u; a.innerHTML = '<span class="r-doc"></span><span class="r-t"></span>';
      a.firstChild.textContent = e.d; a.lastChild.textContent = e.t; li.appendChild(a); res.appendChild(li);
    });
  });
})();
</script>"""


def site_page(title: str, body: str, nav: str, toc: str, css: str, extra_body_cls: str, search_idx: str) -> str:
    built = dt.datetime.now().strftime("%Y-%m-%d %H:%M")
    return f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{html.escape(title)} &middot; {PROJECT}</title>
<style>{css}</style></head>
<body class="{extra_body_cls}"><div class="progress"></div>{topbar()}
<div class="layout">{nav}<main class="content">{body}
<footer>Generated from the Markdown sources in <code>docs/</code> &middot; {built}</footer></main>{toc}</div>
<script>window.__SEARCH_INDEX = {search_idx};</script>
{SITE_JS}
{mermaid_script("dark")}
</body></html>"""


def landing_body(docs: list[Doc]) -> str:
    design = [d for d in docs if d.group == "Design"]
    adrs = [d for d in docs if d.group == "Decisions"]
    def cards(items: list[Doc]) -> str:
        return "".join(
            f'<a class="card acc-{accent(d)}" href="{d.out}"><span class="card-num">{html.escape(d.num)}</span>'
            f'<span class="card-title">{html.escape(short_title(d))}</span>'
            f'<span class="card-desc">{html.escape(d.summary)}</span></a>' for d in items)
    readme = pandoc_fragment((DOCS / "README.md").read_text(encoding="utf-8"))
    tail = readme[readme.find('<h2 id="building'):] if 'id="building' in readme else ""
    legend = "".join(f'<span class="chip acc-{k}">{lbl}</span>' for k, lbl in [
        ("venue", "Venues"), ("adapter", "Connectivity"), ("norm", "Normalisation"), ("queue", "Messaging"),
        ("engine", "Aggregation"), ("dist", "Distribution"), ("consumer", "Consumers")])
    return f"""<section class="hero">
<div class="eyebrow">Turing electronic trading platform &middot; component 1</div>
<h1>Market data aggregator</h1>
<p class="lead">Connects to every FX venue the platform trades with and publishes one aggregated
spot and forward book. Every price level shows how much liquidity each source contributes.
It serves the trader's browser view and the platform's quant models and algos.</p>
<div class="hero-stats"><div><b>FX spot + forwards</b><span>scope</span></div>
<div><b>Sweepable + full amount</b><span>liquidity types</span></div>
<div><b>Java 21 &middot; Chronicle Queue</b><span>stack</span></div>
<div><b>Deterministic replay</b><span>core property</span></div></div>
<div class="legend">{legend}</div></section>
<h2 id="design-documents">Design documents</h2><div class="cards">{cards(design)}</div>
<h2 id="decisions">Architecture decisions</h2><div class="cards">{cards(adrs)}</div>
{tail}"""


def print_page(docs: list[Doc], css: str) -> str:
    toc = "".join(f"<li><span>{html.escape(d.num)}</span>{html.escape(short_title(d))}</li>" for d in docs)
    chapters = "".join(f'<section class="chapter">{d.body}</section>' for d in docs)
    return f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><title>{PROJECT} - Design</title><style>{css}</style></head>
<body class="print-doc">
<section class="cover"><div class="cover-band"></div><div class="eyebrow">Turing electronic trading platform</div>
<h1>{PROJECT}</h1><p class="subtitle">Market data aggregator &mdash; design</p>
<p class="meta">FX spot &amp; forwards &middot; Draft v0.1 &middot; build {dt.date.today().isoformat()}</p></section>
<section class="toc-page"><h2>Contents</h2><ol class="contents">{toc}</ol></section>
{chapters}
{mermaid_script("light")}
</body></html>"""


# ---------------------------------------------------------------- render

def render(pages: dict[Path, str], pdf_source: Path | None, mermaid_js: str | None) -> None:
    from playwright.sync_api import sync_playwright
    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        if mermaid_js:
            js = Path(mermaid_js).read_bytes()
            ctx.route(MERMAID_CDN, lambda r: r.fulfill(body=js, content_type="application/javascript"))
        pg = ctx.new_page()
        for path, raw in pages.items():
            path.write_text(raw, encoding="utf-8")
            pg.goto(path.as_uri())
            pg.wait_for_function("window.__mermaidDone === true", timeout=60000)
            errors = pg.evaluate("() => document.querySelectorAll('div.mermaid .error-icon, div.mermaid[data-processed] svg[aria-roledescription=error]').length")
            if errors:
                print(f"WARNING: {errors} Mermaid diagram(s) failed in {path.name}", file=sys.stderr)
            pg.evaluate("""() => ['mermaid-loader','mermaid-init'].forEach(id => {
                const e = document.getElementById(id); if (e) e.remove(); })""")
            path.write_text("<!DOCTYPE html>\n" + pg.content(), encoding="utf-8")
            if pdf_source is not None and path == pdf_source:
                PDF_DIR.mkdir(parents=True, exist_ok=True)
                pg.emulate_media(media="print")
                pg.pdf(path=str(PDF_DIR / PDF_NAME), format="A4", print_background=True,
                       margin={"top": "16mm", "bottom": "16mm", "left": "14mm", "right": "14mm"},
                       display_header_footer=True, header_template="<div></div>",
                       footer_template='<div style="font-size:8px;width:100%;text-align:center;color:#8a94a6">'
                                       f'{PROJECT} &middot; Design &middot; page <span class="pageNumber"></span> / '
                                       '<span class="totalPages"></span></div>')
                pg.emulate_media(media="screen")
        browser.close()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--mermaid-js", default=os.environ.get("MERMAID_JS"))
    ap.add_argument("--no-pdf", action="store_true")
    args = ap.parse_args()

    docs = load_docs()
    if not docs:
        print("no sources found", file=sys.stderr)
        return 1
    SITE.mkdir(parents=True, exist_ok=True)
    for stale in SITE.glob("*.html"):
        stale.unlink()
    site_css, print_css = SITE_CSS.read_text(encoding="utf-8"), PRINT_CSS.read_text(encoding="utf-8")

    index = [{"d": d.num, "t": d.title, "u": d.out} for d in docs]
    index += [{"d": d.num, "t": t, "u": f"{d.out}#{hid}"} for d in docs for _, hid, t in d.toc]
    search_idx = json.dumps(index)

    pages: dict[Path, str] = {}
    pages[SITE / "index.html"] = site_page("Home", landing_body(docs), sidebar(docs, "index.html"), "",
                                           site_css, "home", search_idx)
    order = docs
    for i, d in enumerate(order):
        prev = order[i - 1] if i > 0 else None
        nxt = order[i + 1] if i + 1 < len(order) else None
        crumb = f'<div class="crumb"><span class="chip acc-{accent(d)}">{d.group}</span><span>{html.escape(d.num)}</span></div>'
        body = crumb + d.body + pager(prev, nxt)
        pages[SITE / d.out] = site_page(d.title, body, sidebar(docs, d.out), toc_html(d.toc),
                                        site_css, f"doc acc-{accent(d)}", search_idx)
    combined = SITE / "design-all.html"
    pages[combined] = print_page(docs, print_css)

    render(pages, None if args.no_pdf else combined, args.mermaid_js)
    print(f"built {len(pages)} HTML pages into {SITE}" + ("" if args.no_pdf else f" and PDF into {PDF_DIR}"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
