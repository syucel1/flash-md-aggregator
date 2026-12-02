# Turing MD Aggregator: design documentation

**Status:** Draft v0.1 (design phase) · **Component:** market data aggregation, the first building block of the Turing electronic trading platform.

The aggregator connects to every FX venue the platform has an account with: FIX ECNs, bank streams and proprietary APIs. It normalises their books and publishes one **aggregated FX spot and forward book**. At each price level the book shows how much liquidity each source contributes. Two consumers use it: a browser-based trader view, and the platform's quant models and algorithms.

## Document map

| # | Document | What it covers |
|---|----------|----------------|
| 00 | [Overview and scope](design/00-overview.md) | Goals, non-goals, consumers, architecture at a glance, design principles, glossary |
| 01 | [Domain model](design/01-domain-model.md) | Instruments, value dates, liquidity types, normalised events, book structures |
| 02 | [Venue adapters and normalisation](design/02-venue-adapters-normalisation.md) | Adapter SPI, FIX sessions, snapshot/incremental handling, tenor resolution, staleness |
| 03 | [Aggregation engine](design/03-aggregation-engine.md) | Per-venue books, aggregated views, algorithms, ranking, crossed and stale markets |
| 04 | [Messaging and distribution](design/04-messaging-distribution.md) | Chronicle Queue topology, message schemas, low-latency bus, GUI gateway, recording/replay |
| 05 | [Non-functional requirements, operations and roadmap](design/05-nfr-ops-roadmap.md) | Latency budget, HA, monitoring, testing, simulator, delivery phases |

### Architecture decision records

| ADR | Decision | Status |
|-----|----------|--------|
| [ADR-001](adr/ADR-001-messaging-chronicle-queue.md) | Chronicle Queue for messaging in phase 1 (Enterprise replication across hosts), Aeron as the target | Proposed |
| [ADR-002](adr/ADR-002-normalise-then-aggregate.md) | Separate normalisation from aggregation with a persisted queue, so the engine is deterministic | Proposed |

## Building the HTML and PDF

The Markdown files are the source of truth. GitHub renders them directly, Mermaid diagrams included. The generated outputs are committed so people can read them without a toolchain:

- `docs/site/index.html`: static, self-contained HTML site (diagrams pre-rendered to SVG)
- `docs/pdf/turing-md-aggregator-design.pdf`: all documents combined into one PDF

To regenerate:

```bash
pip install playwright && playwright install chromium   # once
python tools/build_docs.py                              # needs pandoc on PATH
```

## Conventions

- Requirements are tagged `FR-n` (functional) and `NFR-n` (non-functional) so later documents and tests can trace back to them.
- Open questions are tagged `OQ-n`. They are listed at the end of each document and collected in document 05.
- Diagrams are written in Mermaid inside the Markdown, so they stay reviewable in pull requests.
