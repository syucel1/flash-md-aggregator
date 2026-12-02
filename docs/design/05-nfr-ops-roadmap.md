# 05: Non-functional requirements, operations and roadmap

> **Status:** Draft v0.1 · **Depends on:** all previous documents · This document closes the initial design, and its §8 is the hand-over into implementation.

## 1. Latency budget

Phase-1 targets for an on-prem deployment with kernel networking (no kernel bypass). Measured from **NIC receive in the adapter** (`tsRecv`), using the timestamps defined in 01 §6.

| Hop | p50 | p99 | Notes |
|---|---|---|---|
| FIX decode in adapter | 10 µs | 40 µs | QuickFIX/J is the main cost. Re-evaluate Chronicle FIX or Artio if it dominates (00 §8). |
| `raw.<venue>` hop (same host) | 1 µs | 5 µs | Memory-mapped write and tail |
| Normaliser | 3 µs | 10 µs | |
| `md.normalised` hop | 1 µs | 5 µs | |
| Engine, event → update published | 3 µs | 15 µs | 03 §10 |
| `md.aggregated` hop, local algo | 1 µs | 5 µs | |
| **Algo path, same host (total)** | **~20 µs** | **< 80 µs** | NFR-1 |
| + Enterprise replication to algo host (10/25GbE LAN) | +15–30 µs | +100 µs | NFR-2. Measured during phase 2. |
| GUI: engine → browser | ≤ conflation tick + 5 ms | tick + 50 ms | NFR-3. Dominated by the conflation interval (default 200 ms). |

If OQ-2 lands on **colocation / sub-10 µs** targets, the plan changes in known ways: adapter and normaliser co-located in one process, a lighter FIX engine, kernel bypass (e.g. Onload), and an earlier Aeron migration. None of these change the domain or engine design.

## 2. Throughput and capacity

| Item | Phase-1 sizing assumption |
|---|---|
| Spot pairs | ~40 (G10 plus main EM) |
| Forward instruments | ~15 pairs × 8 tenors = 120 value dates |
| Sources | 2–3 venues, 10–25 LP streams |
| Normalised event rate | avg 5k/s, peak 150k/s (news, fixings) |
| Design headroom | 3× peak = 500k/s per engine shard (03 §10) |

**Disk:** about 150 bytes per raw and per normalised event, and about 400 bytes per aggregated update (≈ 2k/s after batching). At the average rate that is roughly 2.3 MB/s, or **~200 GB/day** per host across all queues, with peaks absorbed by NVMe. Phase 1 provisions **2 × 3.84 TB NVMe** per market data host. That holds the 10-day raw retention comfortably. The 30-day retention for normalised and aggregated in 04 §2 needs about 4.5 TB, so either reduce it to ~15 days on host or add capacity. Revisit once real venue rates are measured.

## 3. Availability and DR

Market data can always be **re-derived from the venues** (reconnect and snapshot). Recovery is therefore about **time to resume**, not data loss. The only state that cannot be recovered is the recording, which is why it is replicated.

| ID | Requirement | Phase-1 approach |
|---|---|---|
| NFR-4 | Venue/adapter failure isolated | One process per venue (02 §2). Other venues are unaffected. |
| NFR-5 | Engine restart without venue reconnect | Engine rebuilds state by replaying `md.normalised` from the last snapshot index. Target < 5 s. |
| NFR-6 | Host failure, RTO | Active/passive: Host C starts adapters and engine. RTO ≤ 2 min (session logons dominate). Venue sessions mustn't be active on both hosts at once, so failover is operator-confirmed in phase 1. |
| NFR-7 | Recording RPO | Asynchronous replication: up to a few ms of normalised/aggregated history can be lost on host failure. Raw venue capture on the DR host covers audit needs. |
| NFR-8 | Planned maintenance | Daily maintenance window around the FX weekend close (Fri 17:00 NY – Sun open). Intraday adapter restarts are allowed per venue. |

## 4. Runtime and host tuning

- **JVM:** Java 21. The hot-path threads produce no garbage in steady state, so collector choice only affects off-hot-path threads. Use **Generational ZGC** with a fixed heap (`-Xms = -Xmx`) and pre-touch, and run allocation-rate gates in CI.
- **Threads:** hot-path threads (adapter I/O, normaliser, engine shards, gateway tailer) are **pinned** to isolated cores (`isolcpus`/`nohz_full`, OpenHFT Affinity) and **busy-spin**. Admin, metrics and logging run on shared cores.
- **OS:** huge pages for queue files, THP disabled, NUMA-local memory and NIC, CPU governor set to `performance`, IRQ affinity away from isolated cores.
- **Clock:** PTP-disciplined clocks on market data hosts (target ±1 µs). NTP (±1 ms) is acceptable in phase 1 if PTP isn't available. The skew between hosts is published as a metric, so cross-host latency numbers can be trusted.

## 5. Testing strategy

| Level | What | Tooling |
|---|---|---|
| Unit | Book structures, tenor/date calculator, scaling, ranking | JUnit 5 |
| **Property-based** | Invariants: `effective ≤ raw`; cumulative effective is monotonic; FA source cumulative ≤ its max rung; aggregated = f(source books) whatever the event order within a batch; no crossed book inside a single source | jqwik |
| **Golden replay** | Recorded `md.normalised` → engine → byte-for-byte equality with the expected `md.aggregated` (ADR-002) | `md-replay`, run in CI on every PR |
| Date calculator | Golden file of spot and tenor dates per pair across holiday and month-end edge cases | JUnit, parameterised |
| Adapter contract | Every adapter against the **simulator**: logon/logout, heartbeats, resend, gaps, snapshot during incrementals, ladder replacement, expiry | Simulator + JUnit |
| Venue certification | Each real venue's UAT and conformance scripts | Manual + scripted |
| Performance | Micro: JMH for engine operations. Macro: end-to-end latency harness using the simulator at 1×/3× peak. Allocation gate: zero bytes/event. | JMH, HdrHistogram, JFR |
| Soak and chaos | 24h soak at peak; kill or restart each process; inject gaps, stale streams, crossed markets, clock jumps | Scripted in CI-nightly |

The **simulator** is built first (02 §9). It is a FIX 4.4 acceptor that can generate synthetic books (random walk and ladders, configurable rates) and **replay recorded `raw.<venue>` queues** as a venue. Integration testing never depends on venue UAT availability.

## 6. Observability and operations

**Metrics**, kept in HdrHistograms and lock-free counters on the hot path and exported by a low-priority thread (Prometheus format):

- Per source: update rate, state, time since last update, gaps, recoveries, off-market rejects, crossed-with counts.
- Per hop: latency histograms (venue → recv, recv → norm, norm → agg, agg → client).
- Per queue: writer index, lag of each named reader (bytes and messages), disk usage.
- Per GUI session: send rate, conflation drops, lagging/snapshot resets.

**Alerts (initial set):** source `DOWN` or `STALE` beyond threshold · repeated gap recovery · aggregated book crossed > `crossAlertMs` · reader lag > threshold · p99 hop latency beyond 2× budget · disk usage > 70% · clock skew beyond tolerance · trade-date roll not observed by 17:01 NY.

**Logging:** asynchronous, binary-first (Chronicle-based or a dedicated low-priority appender). Never on the hot path. Business events (state changes, policy changes) are also in `ctl.events`.

**Ops control:** an admin CLI and REST endpoint to enable or disable a source, force a re-snapshot, change ranking or source priority, and inspect any book. Every change is written to `ctl.config`, so it is audited and replayable.

## 7. Security and compliance

- GUI: corporate SSO (OIDC), TLS, per-user entitlements on instruments and venues (OQ-15).
- Venue data licensing: some venues restrict redistribution or display. Entitlements are enforced at the gateway and the `md-client` level.
- Venue credentials stay in a secrets manager and are never in config files or queues.
- Record retention follows the firm's regulatory policy (OQ-16). The queues plus the archive give a complete, ordered audit trail.

## 8. Codebase structure (Gradle multi-module)

```text
turing-md-aggregator/
  md-schema/              message definitions (source for Chronicle DTOs now, SBE later)
  md-common/              ids, scaled prices, calendars & tenor calculator, ref-data
  md-transport-api/       MdTransport, StartPosition
  md-transport-chronicle/ Chronicle Queue implementation (+ Enterprise replication config)
  md-adapter-api/         VenueAdapter SPI, AdapterContext
  md-adapter-fix-common/  QuickFIX/J session glue, MD request helpers
  md-adapter-sim/         simulator venue (acceptor) + its adapter
  md-adapter-lseg/        LSEG Matching adapter
  md-adapter-360t/        360T adapter
  md-normaliser/          normaliser pipeline
  md-engine/              source books, aggregated books, views, ranking
  md-client/              Java consumer library for algos / quants
  md-gui-gateway/         WebSocket gateway (Netty)
  md-replay/              replay, golden tests, Parquet export
  md-ops/                 admin CLI / REST
  ui/                     trader browser view
  docs/                   this design
```

## 9. Delivery roadmap

```mermaid
flowchart LR
  P0[Phase 0<br/>Foundations]:::norm --> P1[Phase 1<br/>Spot end-to-end]:::adapter --> P2[Phase 2<br/>Forwards + algos]:::engine --> P3[Phase 3<br/>Production hardening]:::dist --> P4[Phase 4<br/>Evolution]:::queue
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
  classDef warn fill:#fef2f2,stroke:#dc2626,color:#7f1d1d
```

| Phase | Scope | Exit criteria |
|---|---|---|
| **0 Foundations** | `md-schema`, `md-common` (incl. tenor calculator), transport API + Chronicle impl, simulator, normaliser, engine for **spot sweepable**, `md-replay` golden tests, CI with perf/alloc gates | Simulator → aggregated spot book, deterministic replay green, engine p99 within budget |
| **1 Spot end-to-end** | FA ladders and duplicate-LP logic; LSEG + 360T adapters in UAT; GUI gateway; first trader view (spot depth + composition) | Traders validate the spot view against venue GUIs in UAT |
| **2 Forwards and algos** | Forward subscriptions, outrights, forwards grid; VWAP/FA/combined views; `md-client`; replication to algo host (OQ-3) | Quant team consumes live and replayed data through `md-client` |
| **3 Production hardening** | DR host and failover runbook; full metrics and alerts; soak and chaos; venue production certification | Go-live readiness review |
| **4 Evolution** | Aeron migration evaluation (ADR-001 triggers); fee-adjusted views; quality-aware ranking from execution feedback; swaps/NDF; input to the smart order router | Per-item ADRs |

### 9.1 Commit-level plan

Each phase is delivered on its own feature branch, named `feature/TRNGMD-<n>_<Summary>` (101 for phase 0, 102 for phase 1, and so on), in 5–6 reviewable commits of roughly 1.5–2.5K lines each. The line counts are estimates for production code, tests excluded.

| Phase | Branch | # | Commit |
|---|---|---|---|
| 0 Foundations (~15K) | `TRNGMD-101_Foundations` | 1 | Gradle multi-module skeleton, CI, code style, benchmark module and zero-allocation test gate |
| | | 2 | `md-common` + `md-schema`: IDs, scaled prices, message classes and binary codecs |
| | | 3 | Holiday calendars, spot and tenor date calculator, trade-date clock, with golden tests |
| | | 4 | Transport API + Chronicle Queue implementation (and in-memory one for tests), snapshot index |
| | | 5 | Adapter SPI, FIX common, venue simulator (acceptor) and simulator adapter |
| | | 6 | Normaliser, engine for sweepable spot, deterministic replay test |
| 1 Spot end-to-end (~13K) | `TRNGMD-102_SpotEndToEnd` | 1 | Full-amount ladder book, effective sizes, duplicate-LP policies |
| | | 2 | Ranking policy, filter profiles, stale/crossed handling, snapshots |
| | | 3 | LSEG Matching adapter |
| | | 4 | 360T adapter |
| | | 5 | GUI gateway: WebSocket, conflation, back-pressure, authentication |
| | | 6 | Trader view: spot depth ladder with composition drill-down |
| 2 Forwards and algos (~12K) | `TRNGMD-103_ForwardsAndAlgos` | 1 | Forward subscriptions, outright model, tenor resolution, trade-date roll |
| | | 2 | Request-for-stream forwards in the adapters |
| | | 3 | Views: sweep VWAP, full-amount ladder, combined best price for size |
| | | 4 | `md-client` library: local mirror, bootstrap, resync, optional conflation |
| | | 5 | Cross-host replication set-up and tests; forwards grid and size bands in the trader view |
| 3 Production hardening (~8K) | `TRNGMD-104_Hardening` | 1 | Per-hop latency metrics, Prometheus export |
| | | 2 | Alerts, admin CLI/REST, audited config changes |
| | | 3 | DR failover and engine restart from replay |
| | | 4 | Soak and chaos test suites |
| | | 5 | Archive and Parquet export, performance tuning, go-live checklist |
| 4 Evolution | `TRNGMD-105_…` onwards | – | One branch per item, each with its own ADR: Aeron transport, SBE codecs, fee-adjusted views, quality-aware ranking, swaps/NDF |

## 10. Consolidated open questions

| ID | Question | Doc |
|---|---|---|
| OQ-1 | Final phase-1 venue list and order | 00, 02 |
| OQ-2 | Latency target: colocation vs on-prem/cloud | 00, 05 |
| OQ-3 | Chronicle Queue Enterprise licence (replication) in phase 1? | 00, 04, ADR-001 |
| OQ-4 | Last look: ranking penalty or display flag only | 00, 03 |
| OQ-5 | Which venues reveal LP identity behind FA streams | 01 |
| OQ-6 | Holiday calendar source | 01 |
| OQ-7 | Default forward tenor set | 01 |
| OQ-8 | Venue certification and UAT lead times | 02 |
| OQ-9 | Also keep original FIX wire messages? | 02 |
| OQ-10 | Staleness thresholds per venue/pair | 02 |
| OQ-11 | Size bands per pair | 03 |
| OQ-12 | Publish combined-view allocations for every band? | 03 |
| OQ-13 | Source priority list for ranking | 03 |
| OQ-14 | Front-end framework and grid | 04 |
| OQ-15 | Display-restricted venue data / entitlements | 04, 05 |
| OQ-16 | Archive target and retention policy | 04, 05 |

## 11. Next steps

1. Review this design. Close OQ-2, OQ-3 and OQ-4 first, because they change architecture rather than configuration.
2. Turn `md-schema` into a concrete schema file (fields, types, versions) as the first implementation commit.
3. Set up the Gradle multi-module skeleton and CI (build, unit tests, golden replay, perf and allocation gates).
4. Build the simulator and the tenor/date calculator in parallel. Both are on the critical path and depend on nothing else.
