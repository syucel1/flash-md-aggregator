# 00: Overview and scope

> **Status:** Draft v0.1 · **Scope of this document:** why the component exists, what it does and does not do, who consumes it, and the shape of the solution. Later documents go into the detail.

## 1. Context

Turing is an electronic FX trading platform. Its first component is the **market data aggregator (MDA)**. It holds the platform's single, consistent view of the external market. Everything built later (pricing, smart order routing, algos, TCA) depends on this view.

The platform has accounts with several liquidity venues, which reach us through different protocols:

| Venue type | Examples | Typical protocol | Liquidity style |
|---|---|---|---|
| Multi-dealer ECN / central limit order book | LSEG Matching, Cboe FX, LMAX, EBS Market | FIX 4.4 / ITCH / proprietary binary | Sweepable, mostly firm |
| Multi-bank platform | 360T, LSEG FXall streaming, Bloomberg FXGO streams | FIX 4.4 | Full-amount streams, often last look |
| Direct bank / non-bank streams | Tier-1 bank FIX streams, XTX, Citadel Sec. | FIX 4.4 (bank-specific dialect) | Full-amount ladders, often last look |

Each venue publishes its own book. The MDA turns these into one **aggregated book**. Within that book, liquidity is ordered **by price, then by a configurable ranking**, and every price level keeps its **composition**: which source contributes how much.

```text
EUR/USD SPOT  (value date 2026-12-04)                                   BID side
 price     total(raw)  total(effective)  composition
 1.05312     3.0m          3.0m          LSEG 2.0m [S,firm]  | 360T:BankA 1.0m [FA,LL]
 1.05311     6.0m          5.0m          CboeFX 1.0m [S]     | BankB 5.0m [FA,LL] (ladder 1/5)
 1.05310    12.0m         10.0m          ...
 S = sweepable, FA = full amount, LL = last look
```

The raw total and the effective total differ because full-amount ladders, and the same LP appearing through several venues, cannot simply be added together. See [01 Domain model](01-domain-model.md) and [03 Aggregation engine](03-aggregation-engine.md).

## 2. How this compares with industry practice

This design follows the established FX aggregator pattern. Commercial examples include smartTrade LiquidityFX, Integral, MarketFactory, FlexTrade, BidFX and Currenex, and many banks build their own. The parts that are standard:

1. A single price-ordered book across all sources, keeping per-source detail at each level.
2. **Explicit modelling of liquidity type.** Sweepable central-limit-order-book liquidity can be summed across levels. Full-amount (FA) quotes cannot: a 1/5/10m FA ladder from one LP means at most 10m from that LP, not 16m.
3. **Price first, then a configurable ranking, rather than strict time priority across venues.** Venue clocks and latencies differ and many sources send quotes rather than orders, so "time" between venues is not meaningful. Strict price-time order still applies inside each venue's own book.
4. Attributes for **firm vs last-look**, **staleness** and **duplicate liquidity** (one LP streaming via several venues).

## 3. Goals

| ID | Requirement |
|---|---|
| FR-1 | Connect to N configurable venues through pluggable adapters (FIX and proprietary). |
| FR-2 | Normalise every venue's market data into one canonical model: instrument, value date, price, size, side, liquidity type, firmness, source. |
| FR-3 | Keep an accurate per-venue book for each instrument and value date, including recovery from sequence gaps and disconnects. |
| FR-4 | Publish an **aggregated level book** for FX spot and outright forwards, with per-source composition at every price level. |
| FR-5 | Support **sweepable** and **full-amount** liquidity, including correct "effective" totals. |
| FR-6 | Publish derived views: sweep VWAP for size, full-amount ladder by size band, and best executable price for size (combined). |
| FR-7 | Serve a **browser trader view** with conflated real-time updates and the ability to drill into a level's composition. |
| FR-8 | Serve **quant models and algos** with full-fidelity, sequenced, timestamped updates, with no conflation unless they ask for it. |
| FR-9 | Record every normalised event so any book state can be **replayed deterministically**. |
| FR-10 | Flag stale, crossed and off-market data, and stop showing it according to policy, without losing it from the record. |

## 4. Non-goals (phase 1)

- **No credit, prime-broker or limit checks.** This is a pure market view: liquidity is shown whether or not we could trade it right now.
- **No order routing or execution.** The aggregator is a read-only component. Smart order routing is a separate, later component that will consume the aggregator's output.
- **No price construction, skew or markup.** No client pricing engine is involved.
- **Products out of scope for now:** FX swaps, NDFs and options. The domain model leaves room for them (see 01).

## 5. Consumers

| Consumer | Needs | Delivery |
|---|---|---|
| Trader browser view | Human-readable depth, composition drill-down, staleness and last-look indicators, 4–10 updates/s per instrument | WebSocket via the GUI gateway, conflated, snapshot plus delta |
| Quant models and algos (Java, in-house) | Every update, gap detection, multiple timestamps, derived views, replay | Chronicle Queue, the same message types as the internal bus |
| Recording / research | Complete history of normalised and aggregated events | Chronicle Queue files, exportable to Parquet or kdb+ |

## 6. Architecture at a glance

### 6.1 Layered view

Each layer depends only on the layer beneath it. Colours are used the same way in every diagram in this design: **amber** = venues, **teal** = connectivity, **blue** = normalisation, **purple** = queues/messaging, **pink** = aggregation, **green** = distribution, **grey** = consumers.

```mermaid
flowchart TB
  subgraph L1[Consumers]
    direction LR
    C1[Trader browser view]:::consumer ~~~ C2[Quant models]:::consumer ~~~ C3[Algos]:::consumer ~~~ C4[Research / back-testing]:::consumer
  end
  subgraph L2[Distribution]
    direction LR
    D1[GUI gateway<br/>WebSocket + conflation]:::dist ~~~ D2[md-client library<br/>full fidelity]:::dist ~~~ D3[Recorder / replay<br/>Parquet export]:::dist
  end
  subgraph L3[Aggregation engine]
    direction LR
    E1[Source books]:::engine ~~~ E2[Aggregated level book<br/>+ composition]:::engine ~~~ E3[Views<br/>VWAP / FA / combined]:::engine ~~~ E4[Ranking + policies]:::engine
  end
  subgraph L4[Messaging - Chronicle Queue]
    direction LR
    Q1[(raw.venue)]:::queue ~~~ Q2[(md.normalised)]:::queue ~~~ Q3[(md.aggregated.sN)]:::queue ~~~ Q4[(ctl.*)]:::queue
  end
  subgraph L5[Normalisation]
    direction LR
    N1[Symbology]:::norm ~~~ N2[Value dates + tenors]:::norm ~~~ N3[Scaling + enrichment]:::norm ~~~ N4[Sanity + staleness]:::norm
  end
  subgraph L6[Connectivity]
    direction LR
    A1[FIX sessions<br/>QuickFIX/J]:::adapter ~~~ A2[Venue decoders]:::adapter ~~~ A3[Gap recovery]:::adapter ~~~ A4[Venue simulator]:::adapter
  end
  subgraph L7[Venues]
    direction LR
    V1[LSEG Matching]:::venue ~~~ V2[360T]:::venue ~~~ V3[Cboe FX / LMAX]:::venue ~~~ V4[Bank streams]:::venue
  end
  L1 ~~~ L2 ~~~ L3 ~~~ L4 ~~~ L5 ~~~ L6 ~~~ L7
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
```

### 6.2 Data flow

```mermaid
flowchart TB
  subgraph Venues[External venues]
    direction LR
    V1[360T<br/>FIX]:::venue
    V2[LSEG Matching<br/>FIX]:::venue
    V3[ECN / CLOB<br/>FIX / ITCH]:::venue
    V4[Bank streams<br/>FIX]:::venue
  end
  subgraph MDA[Market data aggregator]
    A[Venue adapters<br/>one process per venue]:::adapter
    N[Normaliser<br/>canonical events]:::norm
    Q1[(md.normalised<br/>Chronicle Queue)]:::queue
    E[Aggregation engine<br/>source books + views]:::engine
    Q2[(md.aggregated<br/>Chronicle Queue)]:::queue
  end
  G[GUI gateway<br/>conflation + WebSocket]:::dist
  B[Trader browser view]:::consumer
  QM[Quant models / algos]:::consumer
  R[Recorder / replay]:::dist

  V1 & V2 & V3 & V4 --> A --> N --> Q1 --> E --> Q2
  Q2 --> G --> B
  Q2 --> QM
  Q1 -.-> R
  Q2 -.-> R
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
  classDef warn fill:#fef2f2,stroke:#dc2626,color:#7f1d1d
```

The key choice is to **separate normalisation from aggregation with a persisted queue**, which has these consequences:

- Each venue adapter runs and fails independently.
- The aggregation engine is a **deterministic function of the `md.normalised` stream**. Replaying the queue reproduces every aggregated book exactly. Debugging, back-testing and regression tests all rely on this.
- Consumers read from the published queue at their own pace. A slow GUI never slows down an algo.

## 7. Design principles

1. **Single writer per book.** Each instrument and value-date book is mutated by exactly one thread, so the hot path needs no locks.
2. **Event-sourced.** Queues are the system of record. All state can be rebuilt from them.
3. **Determinism.** The engine never reads wall-clock time or does I/O while processing an event. Time enters only as event timestamps, and timers are themselves events.
4. **Garbage-free hot path.** Use pre-allocated, mutable flyweights, primitive collections (Agrona) and prices as scaled `long`s. Never use `double` or `BigDecimal` on the hot path.
5. **A venue-agnostic core.** Venue quirks stay in the adapters. The engine only sees canonical events.
6. **Views are pure functions of the books.** Adding a new view (a new size band, a new ranking policy) must never require changes to adapters.
7. **A transport abstraction.** Messaging goes through a thin internal API, so the planned migration from Chronicle Queue to Aeron changes infrastructure code only (see [04](04-messaging-distribution.md)).

## 8. Technology baseline

| Concern | Choice (phase 1) | Notes |
|---|---|---|
| Language / runtime | Java 21 LTS | Virtual threads only off the hot path. Pinned platform threads with busy-spin on the hot path. |
| Inter-process messaging | **Chronicle Queue** (Enterprise replication for cross-host) | Aeron migration path: [ADR-001](../adr/ADR-001-messaging-chronicle-queue.md) |
| Serialisation | Chronicle Wire, binary, with fixed-layout `BytesMarshallable` | SBE is the target format on Aeron |
| FIX engine | QuickFIX/J for phase 1 | Re-evaluate Chronicle FIX or Artio when latency targets are set |
| Collections | Agrona, plus custom primitive price-level structures | |
| GUI transport | WebSocket (Netty), JSON first, binary later | |
| Build | Gradle (Kotlin DSL), multi-module | |

## 9. Glossary

| Term | Meaning |
|---|---|
| **Sweepable** | Liquidity that can be hit across several levels and orders at once (central limit order book). Sizes are additive. |
| **Full amount (FA)** | A quote that must be traded in a single ticket up to its size. Ladders from one LP are not additive. |
| **Last look (LL)** | The LP may reject a trade after receiving it. Firm liquidity cannot be rejected. |
| **Value date** | Settlement date. Spot is T+2 for most pairs and T+1 for USD/CAD, USD/TRY, USD/RUB and USD/PHP. |
| **Outright forward** | Forward rate = spot + forward points, for a value date after spot. |
| **Tenor** | Named period (ON, TN, SN, 1W, 1M …) that resolves to a value date using holiday calendars. |
| **Level book** | Market-by-price: one entry per price per side. |
| **MBO** | Market-by-order: one entry per order. |
| **Effective size** | Size at a level after applying non-additivity rules (FA ladders, duplicate LPs). |
| **Conflation** | Merging several updates into the latest state before sending, to protect slow consumers. |

## 10. Open questions

| ID | Question | Owner | Needed by |
|---|---|---|---|
| OQ-1 | Final list and order of phase-1 venues (proposed: 360T and LSEG Matching, plus a simulator) | Business | Doc 02 |
| OQ-2 | Latency target for the algo path: colocation (sub-100µs) or on-prem/cloud (low ms)? | Business / Infra | Doc 05 |
| OQ-3 | Chronicle Queue Enterprise licence for cross-host replication, or a single-host deployment in phase 1? | Infra / Procurement | Doc 04 |
| OQ-4 | Show last-look liquidity in the main view, or flagged and lower-ranked? | Trading | Doc 03 |
