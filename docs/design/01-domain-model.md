# 01: Domain model

> **Status:** Draft v0.1 · **Depends on:** [00 Overview](00-overview.md) · **Feeds:** [02](02-venue-adapters-normalisation.md), [03](03-aggregation-engine.md), [04](04-messaging-distribution.md)

This document defines the canonical model that every component shares. Venue quirks end at the adapter. From the normaliser onwards, everything is expressed in these types.

## 1. Identifiers

| Type | Representation | Notes |
|---|---|---|
| `VenueId` | `short`, from static config | e.g. `1=CLOB_VENUE`, `2=Mdp`, `3=ECN` |
| `SourceId` | `int` = venue + liquidity provider | The **LP behind the venue**, where the venue reveals it. On a multi-dealer platform, `BankA` is a different source from `BankB`. On an anonymous central limit order book, the source is the venue itself. |
| `LpId` | `int`, global LP registry | Lets the engine detect **the same LP across venues** (duplicate-liquidity handling, see 03 §6) |
| `CcyPair` | `int` packed from two ISO-4217 codes (`base<<16 | quote`) | Canonical direction only: EUR/USD, never USD/EUR. Inverted venue pairs are flipped by the normaliser. |
| `InstrumentKey` | `(CcyPair, ProductType, valueDate)` | `ProductType ∈ {SPOT, OUTRIGHT}`. Swaps and NDFs are reserved for later. |
| `BookKey` | `(InstrumentKey, VenueId)` per venue, or `(InstrumentKey)` aggregated | The unit of single-writer ownership |

### 1.1 Why the value date is part of the key

The aggregated book is keyed by **actual value date, not tenor label**:

- A "1M" quote from venue A and a "1M" quote from venue B can settle on **different dates** if the venues use different holiday calendars or roll at different times. Treating them as one instrument would mix prices that aren't comparable.
- Spot itself is a date. Around the 17:00 New York roll and around holidays, venues may briefly disagree about the spot date.
- Broken-date outrights (non-standard dates) then need no special handling.

The tenor label is kept as an **attribute** for display. The trader view can still group by tenor ("1M") and show the resolved date. See 02 §5 for tenor resolution.

## 2. Prices and quantities

| Field | Type | Rule |
|---|---|---|
| Price | `long`, scaled by 10^`priceScale` per pair | EUR/USD scale 6 → `1.053125` = `1053125`. USD/JPY scale 4. Scales cover the finest venue tick plus one digit for forward outrights. |
| Forward points | `long`, scaled by the same factor | Outright = spot + points. Both are carried for forwards, see §5. |
| Quantity | `long`, units of base currency | 1,000,000 EUR = `1_000_000`. No fractional sizes in FX spot. |
| Timestamps | `long` nanoseconds since epoch (UTC) | See §6 |

`double` and `BigDecimal` are not used on the hot path. All arithmetic is integer, and the VWAP views carry an explicit rounding policy (see 03 §4).

## 3. Liquidity attributes

Every piece of liquidity entering the engine carries these attributes. They drive aggregation, ranking and display.

| Attribute | Values | Source |
|---|---|---|
| `LiquidityType` | `SWEEPABLE`, `FULL_AMOUNT` | Static venue/stream config, which a venue can override per message where it signals it |
| `Firmness` | `FIRM`, `LAST_LOOK` | Static per source (venue or LP agreement) |
| `EntryKind` | `ORDER` (MBO), `LEVEL` (MBP), `QUOTE` (stream rung) | Venue feed type |
| `MinQty` | `long`, 0 if none | Venue/LP |
| `Indicative` | `bool` | Some venues mark quotes as non-dealable |
| `QuoteId` | venue string, interned to `long` | Needed later for routing. Carried now so the model doesn't change. |

### 3.1 Additivity rules

These rules matter most for correctness:

| Situation | Additive? | Effective contribution |
|---|---|---|
| Several orders/levels on one sweepable venue at one price | Yes | Sum |
| Sweepable liquidity on different venues at one price | Yes, *unless* the same LP appears on both (see 03 §6) | Sum, adjusted for duplicates |
| FA ladder rungs from one source (1m, 5m, 10m) | **No** | At most one rung per source can be dealt. At a given price, that source contributes **at most its largest rung at that price or better**. |
| FA quotes from different sources at one price | Yes | Sum of each source's single best-fitting rung |
| Mix of sweepable and FA at one price | Yes | Sweepable sum + FA effective sum |

```mermaid
flowchart LR
  subgraph BankB[BankB full-amount ladder - offers]
    R1[1m @ 1.05315]:::venue
    R2[5m @ 1.05316]:::venue
    R3[10m @ 1.05318]:::venue
  end
  R1 -.-> X{{"Raw total shown<br/>1m + 5m + 10m = 16m"}}:::warn
  R2 -.-> X
  R3 -.-> X
  R1 --> Y{{"Dealable from BankB<br/>max ONE rung = 10m"}}:::dist
  R2 --> Y
  R3 --> Y
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
  classDef warn fill:#fef2f2,stroke:#dc2626,color:#7f1d1d
```

## 4. Canonical market data events

The normaliser publishes these to `md.normalised`. They are the **only inputs** to the aggregation engine. Every event carries a common header.

### 4.1 Header (all events)

| Field | Type | Meaning |
|---|---|---|
| `msgType` | `byte` | Discriminator |
| `venueId` | `short` | |
| `sourceId` | `int` | |
| `instrument` | `InstrumentKey` (packed: pair `int`, product `byte`, valueDate `int` yyyymmdd) | |
| `venueSeq` | `long` | Venue sequence number, or adapter-assigned when the venue has none |
| `adapterSeq` | `long` | Contiguous per adapter, so gaps between adapter and normaliser are detectable |
| `tsVenue` | `long` ns | Venue's own timestamp (SendingTime / TransactTime), if any |
| `tsRecv` | `long` ns | NIC/socket receive time in the adapter |
| `tsNorm` | `long` ns | Time the normaliser published the event |
| `flags` | `short` bitset | `LAST_IN_BATCH`, `SNAPSHOT_PART`, `INDICATIVE`, … |

### 4.2 Event types

| Event | Purpose | Key payload |
|---|---|---|
| `BookSnapshot` | Full replacement of one source's book for one instrument | `side[]`, entries `(price, qty, entryId, attrs)`, `isLastPart` |
| `BookDelta` | Incremental change | `action ∈ {NEW, CHANGE, DELETE}`, `side`, `entryId`, `price`, `qty`, `attrs` |
| `QuoteLadder` | Full replacement of a streamed FA ladder (typical bank stream) | `quoteId`, `bid[] (size, price)`, `ask[] (size, price)`, `expiry` |
| `QuoteCancel` | LP withdraws its stream for an instrument | `quoteId`, `reason` |
| `SourceStatus` | Source health change | `state ∈ {UP, STALE, DOWN, RECOVERING}`, `reason` |
| `InstrumentStatus` | Venue-level halt or close for an instrument | `state ∈ {OPEN, HALTED, CLOSED}` |
| `TradePrint` *(optional)* | Venue trade tick, where published | `price`, `qty`, `aggressorSide` |
| `Heartbeat` | Liveness per adapter, also the engine's time source | `tsNorm` |

Using **entry IDs** in deltas lets the engine handle MBO and MBP feeds the same way. For MBP, the adapter uses the price itself as the `entryId`.

## 5. Forwards

| Concern | Model |
|---|---|
| Instrument | `ProductType.OUTRIGHT`, `valueDate` = resolved date |
| Price | **Outright** in the main `price` field, so the books and views stay product-agnostic |
| Decomposition | `spotRef` and `points` carried as attributes, when the venue provides them or the normaliser derives them |
| Tenor | `tenorCode` attribute (`ON`, `TN`, `SN`, `1W`, `1M` …, or `BROKEN`), for display only |
| Liquidity | Mostly `QuoteLadder` events (FA, last look) from bank streams and multi-bank platforms |
| Consistency | When a venue sends points only, the normaliser builds the outright from **that venue's own spot** where available (never another venue's), and otherwise marks the event `INDICATIVE` |

## 6. Time

Three timestamps follow every event (`tsVenue`, `tsRecv`, `tsNorm`), and the engine adds `tsAgg` on output. That gives:

- **Latency attribution** per hop and per venue (see 05).
- **Staleness** measured from `tsRecv` (our clock), never `tsVenue`, because venue clocks drift.
- **Determinism.** The engine reads time only from event headers and `Heartbeat` events, never from `System.nanoTime()`. Replays are therefore bit-exact.

Clock discipline (PTP or NTP, accuracy target) is covered in 05.

## 7. Aggregated output model (summary)

Covered in detail in 03. Each aggregated price level publishes:

```text
AggLevel
  price
  rawQty            sum of everything displayed
  effectiveQty      after FA and duplicate-LP rules
  sweepableQty      sweepable part only
  firmQty           firm part only
  sourceCount
  contributions[]   (sourceId, venueId, qty, liquidityType, firmness, ageNs, rank)
```

## 8. Reference data

| Data | Source | Used by |
|---|---|---|
| Currency pairs, price scale, tick sizes per venue | Static config (YAML) in phase 1, a ref-data service later | Normaliser, GUI |
| Holiday calendars per currency | Config file per currency (e.g. from a calendar vendor) | Tenor and spot-date resolution |
| Venue and LP registry, liquidity type, firmness | Config | Normaliser, engine ranking |
| Symbology mapping (venue symbol to `CcyPair`) | Config per adapter | Adapters |

## 9. Open questions

| ID | Question |
|---|---|
| OQ-5 | Does any phase-1 venue reveal the LP identity behind full-amount streams? This decides how far duplicate-LP detection can go. |
| OQ-6 | Holiday calendar source: vendor feed (e.g. Copp Clark) or maintained in-house? |
| OQ-7 | Which forward tenors does the trader view show by default? Proposed: SN, 1W, 2W, 1M, 2M, 3M, 6M, 1Y. |
