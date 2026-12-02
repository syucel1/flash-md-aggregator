# 02: Venue adapters and normalisation

> **Status:** Draft v0.1 · **Depends on:** [01 Domain model](01-domain-model.md) · **Feeds:** [03 Aggregation engine](03-aggregation-engine.md)

## 1. Responsibilities

| Layer | Owns | Does **not** own |
|---|---|---|
| **Venue adapter** | Session (logon, heartbeats, resend), subscriptions, venue protocol decoding, venue sequence/gap detection, venue snapshot recovery, symbology mapping, raw capture | Price scaling rules, tenor/date resolution, liquidity semantics |
| **Normaliser** | Canonical events (01 §4), price/qty scaling, pair direction, value-date resolution, liquidity/firmness attributes, sanity filters, staleness timers, `SourceStatus` | Book building, aggregation |

The two layers are separated so that adding a venue only means writing a decoder. The rules about what the data means stay in one place.

## 2. Process topology

```mermaid
flowchart TB
  subgraph P1[adapter process: venue-360t]
    direction LR
    S1[FIX session<br/>QuickFIX/J]:::adapter --> D1[Decoder]:::adapter --> RQ1[(raw.360t)]:::queue
  end
  subgraph P2[adapter process: venue-lseg]
    direction LR
    S2[FIX session<br/>QuickFIX/J]:::adapter --> D2[Decoder]:::adapter --> RQ2[(raw.lseg)]:::queue
  end
  subgraph PN[normaliser process]
    direction LR
    T[Tailers<br/>one per raw queue]:::norm --> NM[Normaliser pipeline]:::norm --> NQ[(md.normalised)]:::queue
  end
  RQ1 --> T
  RQ2 --> T
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
  classDef warn fill:#fef2f2,stroke:#dc2626,color:#7f1d1d
```

- **One adapter process per venue** (or per venue session). A crash, GC pause or bad release in one venue's adapter cannot affect the others, and each can be restarted and deployed on its own.
- Each adapter writes **venue-decoded but un-normalised** events to its own `raw.<venue>` Chronicle Queue. Keeping this raw layer means:
  - Normalisation can be replayed after a bug fix or ref-data change without reconnecting to the venue.
  - Every decision the normaliser makes can be audited back to the original message.
- The normaliser is a single process, with one pinned thread per adapter queue when throughput needs it, writing to **one `md.normalised` queue**. The single output queue gives the engine a total order of events, which keeps replay deterministic.

> **Latency note.** The raw-queue hop costs a few microseconds on the same host (memory-mapped). If later latency targets require it, the adapter and normaliser can be **co-located in one process** behind the same interfaces while keeping the raw queue as an asynchronous side-recording. That is a deployment choice; the code doesn't change.

## 3. Adapter SPI

```java
/** Implemented once per venue. Runs on the adapter's own I/O thread. */
public interface VenueAdapter extends AutoCloseable {
    VenueId venueId();
    void start(AdapterContext ctx);            // connect, logon, subscribe
    void onSubscriptionChange(SubscriptionSet desired);  // instruments x tenors wanted
    AdapterHealth health();
}

/** Supplied by the framework; the adapter writes decoded events through it. */
public interface AdapterContext {
    RawEventWriter writer();                   // garbage-free writer into raw.<venue>
    Clock clock();                             // tsRecv source (nanos)
    SymbolMapper symbols();                    // venue symbol <-> CcyPair/tenor
    VenueConfig config();
    void reportStatus(SourceState state, String reason);
}
```

Every adapter goes through the same contract tests (see 05 §5): session recovery, gap handling, snapshot/incremental merge, and symbol mapping.

## 4. Feed handling patterns

Venues fall into three feed patterns. The adapter's job is to turn each into a correct stream of `BookSnapshot` and `BookDelta`, or `QuoteLadder`, events.

### 4.1 Incremental book (FIX `35=W` snapshot + `35=X` incremental, or ITCH)

```mermaid
sequenceDiagram
  participant V as Venue
  participant A as Adapter
  participant N as Normaliser
  A->>V: MarketDataRequest (263=1 snapshot+updates)
  V-->>A: 35=W full refresh (seq 100)
  A->>N: BookSnapshot (SNAPSHOT_PART ... isLastPart)
  V-->>A: 35=X incremental (seq 101, 102 ...)
  A->>N: BookDelta x n
  Note over A: gap detected (seq 105 after 103)
  A->>N: SourceStatus RECOVERING
  A->>V: re-request snapshot
  V-->>A: 35=W (seq 140)
  A->>N: BookSnapshot (replaces book)
  A->>N: SourceStatus UP
```

Rules:

- **Gap means distrust the book.** On any sequence gap, the adapter publishes `RECOVERING`. From that moment the engine **excludes the source from aggregated views** while keeping its last state for diagnostics. It returns to `UP` only after a fresh snapshot.
- Incrementals that arrive during recovery are buffered and applied after the snapshot only if the venue's sequence semantics allow it. Otherwise they are dropped and the adapter waits for the snapshot.
- Venues that send MBO send deltas keyed by order ID. MBP venues use the price as the entry ID (01 §4.2).

### 4.2 Streamed full-amount ladders (bank streams, multi-bank platforms)

- Usually FIX `35=W` or `35=S` (Quote), with each message a **complete replacement** of the LP's ladder for that instrument.
- The adapter emits a `QuoteLadder` per message. There are no deltas, which avoids ever merging ladder state incorrectly.
- **Quote expiry:** if the stream specifies a validity (e.g. `ValidUntilTime`), the normaliser schedules an expiry. Otherwise the per-source staleness timeout applies (§7).
- An empty ladder or an explicit cancel becomes `QuoteCancel`.

### 4.3 Request-for-stream / RFQ-style forwards

Some venues stream forwards only **after a request** per tenor or amount. The adapter keeps active stream requests for the tenors in the **subscription set** (§6) and renews them before they expire. Each response becomes a `QuoteLadder` like any other stream.

## 5. Normaliser pipeline

The normaliser applies the same stages to every raw event, in this order. Each stage is a garbage-free function on a mutable flyweight.

| # | Stage | Detail |
|---|---|---|
| 1 | **Sequence check** | `adapterSeq` contiguous per raw queue. A gap here is an internal fault: alert, and resync the source. |
| 2 | **Symbol and direction** | Venue symbol → `CcyPair`. If the venue quotes the inverse pair, flip the sides and invert the price (rare in FX; flagged by config). |
| 3 | **Value-date resolution** | Spot date from pair conventions plus holiday calendars. Tenor → date (§5.1). Venue-supplied `SettlDate`/`FutSettDate` wins if present, and a mismatch with our own calculation is logged. |
| 4 | **Scaling** | Price string or decimal → scaled `long` per pair scale. Size → base-currency units (some venues quote in millions or in the quote currency). |
| 5 | **Attribute enrichment** | `LiquidityType`, `Firmness`, `LpId`, `MinQty` from the venue/LP registry. |
| 6 | **Sanity filters** | Off-market check against a reference mid (§8), zero or negative size, price not on the venue's tick, locked or crossed **within one source**. |
| 7 | **Publish** | Stamp `tsNorm` and append to `md.normalised`. |

### 5.1 Tenor and value-date resolution

```text
spotDate(pair, tradeDate):
    lag = pair in {USDCAD, USDTRY, USDRUB, USDPHP} ? 1 : 2
    d = tradeDate
    repeat lag times: d = nextGoodBusinessDay(d, base, quote)   // both ccy calendars
    // USD holiday rule: for non-USD pairs, the spot date must also not be a USD holiday
    if pair has no USD leg and isHoliday(USD, d): d = nextGoodBusinessDay(d, base, quote, USD)
    return d

tenorDate(pair, tradeDate, tenor):
    ON -> tradeDate (if good), TN -> next good day, SN -> next good day after spot
    nW -> spot + 7n days, roll Following
    nM / nY -> spot + n months; roll Modified Following; end-end rule if spot is last good day of month
```

- **Trade date** rolls at **17:00 New York** (the FX market convention). The normaliser holds the current trade date and publishes a `TradeDateRoll` control event. Instruments roll value dates on that event, and the engine drops books for expired dates.
- The holiday-calendar source is configuration (OQ-6). The calculator gets its own golden-file test suite (see 05).

## 6. Subscription management

The **subscription set** is the list of `(CcyPair, product, tenor)` the platform wants. It is driven by config in phase 1, and later by demand from GUI users and algos.

- Spot: subscribe on every venue that lists the pair.
- Forwards: subscribe to the configured tenor set per pair (OQ-7) on venues that offer it.
- Changes to the set are published on a control queue. Adapters subscribe and unsubscribe without restarting.

## 7. Staleness and source health

| Condition | Detection | Action |
|---|---|---|
| Session down | FIX logout or heartbeat failure | `SourceStatus DOWN` for all of that adapter's sources |
| Book gap / recovery | §4.1 | `RECOVERING`. Source excluded until a new snapshot. |
| Quiet stream | No update for `staleAfter` (per source, e.g. 2–5 s for spot streams). Driven by heartbeat time, not wall-clock. | `STALE`. Shown greyed in the GUI and excluded from effective views by default (policy in 03). |
| Quote expiry | `ValidUntilTime` passed | Ladder removed (`QuoteCancel` with reason `EXPIRED`) |
| Instrument halt | Venue status message | `InstrumentStatus HALTED` |

## 8. Off-market filter

Each event is checked against a **reference mid** per pair. That is the median of mids across `UP` sources, refreshed on every aggregated update and kept by the normaliser from its own sampling. If a price is more than `k × typicalSpread` from the reference (k configurable per pair, e.g. 20), the event is still published but flagged `OFF_MARKET`. The engine then excludes it from views. Nothing is dropped silently: it stays in the record and is counted per source.

## 9. Phase-1 venue notes

| Venue | Feed | Liquidity | Adapter notes |
|---|---|---|---|
| **Simulator** (in-house) | FIX 4.4 server, configurable | Both types | First adapter built. Drives all integration tests and can replay recorded raw queues as a venue. |
| **LSEG Matching** | FIX 4.4 / proprietary | Sweepable CLOB, firm | Incremental book. Snapshot recovery path is critical. |
| **360T** | FIX 4.4 market data | FA streams per LP, mostly last look | LP identity per stream → `SourceId` per LP. Forwards via stream request. |

Venue specifications (rules of engagement, certification) have to be obtained under the venue agreements. The adapter design above is intentionally protocol-neutral.

## 10. Open questions

| ID | Question |
|---|---|
| OQ-8 | Will venues certify us against the simulator-tested adapter? Lead time to get UAT environments? |
| OQ-9 | Raw capture format: keep the original FIX wire messages as well as the decoded raw events? (Proposed: yes, in a separate low-priority queue, for venue disputes.) |
| OQ-10 | Default staleness thresholds per venue and pair, to agree with trading. |
