# 03: Aggregation engine

> **Status:** Draft v0.1 · **Depends on:** [01](01-domain-model.md), [02](02-venue-adapters-normalisation.md) · **Feeds:** [04 Messaging and distribution](04-messaging-distribution.md)

The engine consumes `md.normalised`, keeps a book per source, and publishes aggregated books and derived views. It is the core of the component. It has to be correct, deterministic and fast, in that order of priority.

## 1. Internal structure

```mermaid
flowchart TB
  IN[(md.normalised)]:::queue --> R{Tailer filter<br/>by CcyPair}:::norm
  R --> S1
  R --> S2
  subgraph S1[Shard 1 - pinned thread - G10]
    direction LR
    SB1[Source books]:::engine --> AB1[Aggregated books]:::engine --> V1[View calculators]:::engine --> P1[Publisher]:::dist
  end
  subgraph S2[Shard 2 - pinned thread - other pairs]
    direction LR
    SB2[Source books]:::engine --> AB2[Aggregated books]:::engine --> V2[View calculators]:::engine --> P2[Publisher]:::dist
  end
  P1 --> O1[(md.aggregated.s1)]:::queue
  P2 --> O2[(md.aggregated.s2)]:::queue
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
  classDef warn fill:#fef2f2,stroke:#dc2626,color:#7f1d1d
```

- **Sharding by currency pair.** Each shard owns all instruments (spot and every forward date) for its pairs. It runs on one pinned, busy-spinning thread with a Chronicle tailer over `md.normalised`, skipping events for other shards. Reading a shared, memory-mapped queue is cheap, so no router process is needed. The "router" is a filter in each tailer.
- **Single writer.** Every book is owned by exactly one shard thread, so there are no locks on the hot path.
- **One output queue per shard** keeps each output queue single-writer as well. Consumers subscribe to the shards that hold the pairs they need. The shard map is published in config and in a control message.
- Default sharding (phase 1): 2 shards (G10 majors | everything else). Pairs can be reassigned by config with a restart.

## 2. Source books

Each `(source, instrument)` pair has one source book. There are two kinds, selected by `EntryKind`:

| Kind | Used for | Structure | Update cost |
|---|---|---|---|
| `DepthBook` | Sweepable MBP/MBO feeds | Per side: sorted primitive array of price levels (best first), each with `qty`, `orderCount`, and for MBO an intrusive list of orders (`entryId → slot` in an Agrona `Long2LongHashMap`) | O(log L) find + O(L) shift for insert/delete, with L ≤ ~50 in practice |
| `LadderBook` | `QuoteLadder` FA streams | Per side: fixed array of rungs `(size, price)`, sorted by size, replaced on every message | O(R), R ≤ ~10 rungs |

Both expose the same read interface to the aggregation layer:

```java
interface SourceBookView {
    int sourceId(); SourceState state(); long lastUpdateNs();
    LiquidityType liquidityType(); Firmness firmness(); int lpId();
    int levelCount(Side s);
    long price(Side s, int i);          // best first
    long rawQty(Side s, int i);         // displayed size at that price
    long cumEffectiveQty(Side s, int i); // dealable from THIS source at price(i) or better
}
```

`cumEffectiveQty` is where additivity is handled:

- `DepthBook`: running sum of `rawQty`.
- `LadderBook`: **the largest rung priced at `price(i)` or better**, because only one rung can be dealt (01 §3.1).

## 3. Aggregated book

### 3.1 Level structure

For each instrument and side, the aggregated book is a sorted array of `AggLevel` (01 §7). Each level holds a small array of `Contribution` entries (pre-allocated, typical size 1–8).

```text
per level:   rawQty       = Σ contributions.rawQty
             effectiveQty = Σ contributions.effQty                  (after §3.2 and §6)
             sweepableQty = Σ rawQty where SWEEPABLE
             firmQty      = Σ effQty where FIRM
contribution.effQty = cumEffective_s(level) − cumEffective_s(previous better level that s quotes at)
```

Defining each source's effective contribution as the **increment of its cumulative effective size** has two useful properties:

- Summing `effectiveQty` down the book gives the correct **cumulative dealable size** at any depth.
- A full-amount ladder `1m@.15 / 5m@.16 / 10m@.18` shows raw `1, 5, 10` and effective `1, 4, 5`. The cumulative dealable is 10m, which is right.

### 3.2 Incremental maintenance

When an event changes source book `s` for instrument `i`:

1. Apply the event to `s`. This records the **price range that changed**, `[pMin, pMax]` per side.
2. For an FA ladder, the effective contributions of `s` can change **at and below** the changed prices (cumulative), down to the deepest rung of `s`. Sweepable books only affect the changed prices.
3. Recompute `s`'s contributions only at the affected aggregated levels. Create levels that appear, remove levels whose last contribution went to zero.
4. Mark those levels dirty for the publisher (§8).

Cost is proportional to the depth of one source's book, not to the number of sources. This matters for keeping p99 latency low when one noisy source updates hundreds of times a second.

### 3.3 Depth limits

- **Inbound:** source books are capped at `maxSourceDepth` (default 20 levels per side). Deeper levels are counted but not aggregated.
- **Outbound:** published aggregated depth `maxAggDepth` (default 20 levels per side). Consumers needing more can read the per-source books.

## 4. Derived views

All views are pure functions of the aggregated and source books. They are computed **after** a batch of events (§8), only for instruments that changed.

| View | Definition | Consumers |
|---|---|---|
| **Top of book (CBBO)** | Best bid and offer across eligible sources, mid, spread, contributing source count | Everything |
| **Aggregated level book** | §3, depth N, with composition | GUI, algos |
| **Sweep VWAP for size** | For each configured size band Q: walk `sweepable` liquidity from the best level until Q is filled. Publishes VWAP (scaled long, rounded away from the trader's favour), worst price, and the fill-able qty if < Q | Algos, GUI ladder |
| **Full-amount ladder** | For each band Q: the best price from any **single FA source** with a rung ≥ Q (and `MinQty ≤ Q`). Publishes price, source, and the 2nd-best source/price | GUI, algos |
| **Best executable for size (combined)** | §4.1 | Algos, quant models |
| **Per-source books** | Pass-through of the normalised source books (for drill-down) | GUI detail, research |

Size bands are configured per pair, e.g. EUR/USD `1, 2, 5, 10, 25, 50m`.

### 4.1 Best executable for size: combined view

This view estimates the best average price to trade quantity `Q` using **all** eligible liquidity, under these constraints:

- Sweepable liquidity is divisible across levels and venues.
- Each FA source contributes **at most one ticket**. For a ticket of size `q` from source `s`, the price is that of `s`'s **smallest rung with size ≥ q**.
- Duplicate-LP policy (§6) applies.

Exact optimisation is a small knapsack problem. Phase 1 uses a **greedy marginal-cost heuristic**, which is O((L + F) log(L + F)) for L sweepable levels and F FA sources:

```text
candidates = sweepable levels (price, qty)                         // divisible
           + for each FA source s: its rungs as "upgrade steps"      // indivisible, one per s
repeat until filled or exhausted:
    take the candidate with the best price that does not break the one-ticket-per-FA-source rule
    for FA sources, allocating a larger rung replaces (not adds to) the source's previous allocation
publish: vwap, worstPrice, filledQty, allocation[] (source, qty, price)
```

> This view is **indicative**. It is the market-data estimate of cost-to-trade. It is not an execution plan: no credit, fees or fill probability. The future smart order router owns execution decisions and can use this view as an input. Fee-adjusted ("net") prices are listed in 05 as a later addition.

## 5. Ranking within a price level

Cross-venue time priority is not meaningful (00 §2), so contributions inside a level are ordered by a **pluggable `RankingPolicy`**. The order is used for display and for allocation tie-breaks in §4.1.

```java
interface RankingPolicy {   // must be deterministic and allocation-free
    long score(Contribution c, RankingContext ctx);   // higher = better
}
```

Default policy (`DefaultRanking`), a lexicographic key:

1. `FIRM` before `LAST_LOOK` (OQ-4 may change this to a display-only flag).
2. Configured **source priority** (trading's preferred LPs and venues).
3. **Fresher quote first** (smaller `now − lastUpdateNs`).
4. Larger effective size first.
5. `sourceId` (stable tie-break, keeps output deterministic).

Inside a single venue's MBO book, the venue's own price-time order is kept as received.

Phase 2 can add a **quality-aware policy** that uses fill and reject ratios from the execution side. That needs execution feedback, so it is out of scope here.

## 6. Duplicate liquidity (same LP via several venues)

When sources on different venues share an `LpId` (01 §1), their liquidity is often the **same inventory** streamed twice.

| Policy | Effective contribution of an LP group at a level | Default for |
|---|---|---|
| `MAX` | Max of the group members' cumulative effective size | FA streams (default) |
| `SUM` | Sum (treat as independent) | Sweepable anonymous CLOBs (LP unknown) |
| `PREFER(venue)` | Only the preferred venue's member counts | Configurable per LP |

Raw quantities are **always** shown in full, and every contribution is still listed. Only `effectiveQty` and the views apply the policy. The GUI marks the duplicates.

## 7. Eligibility, stale and crossed markets

Each contribution has an **eligibility mask**. Views run under a **filter profile**:

| Profile | Excludes | Used by |
|---|---|---|
| `DISPLAY` | `DOWN`, `RECOVERING` sources | GUI depth: everything else shown, with flags (stale, LL, indicative, off-market) |
| `EFFECTIVE` (default for views) | Also `STALE`, `OFF_MARKET`, `INDICATIVE`, halted instruments | VWAP, FA ladder, combined view, algos |
| `FIRM_ONLY` | Also `LAST_LOOK` | Optional, algos |

**Crossed or locked aggregated books** (best bid ≥ best offer across venues) are **normal** in a multi-venue FX view. They usually come from latency, stale quotes or last-look liquidity. The engine does **not** remove the crossing. It publishes `crossed=true`, the crossing sources, and the crossed amount, so the GUI can highlight it and algos can decide for themselves. A crossing that lasts longer than `crossAlertMs` raises an operational alert.

## 8. Event batching and publication

- The adapter or normaliser sets `LAST_IN_BATCH` on the last event of a venue message that produced several events (e.g. a FIX `35=X` carrying 12 entries). The engine applies the whole batch, **then** recomputes views and publishes **once**. Consumers never see half-applied venue messages.
- Output per batch: one `AggBookUpdate` per changed instrument. It contains the changed levels (full level content, including composition), the changed views, and the header with the input `tsRecv` of the triggering event, plus `tsAgg`.
- **Snapshots:** each shard publishes `AggBookSnapshot` for every instrument every `snapshotIntervalMs` (default 1 s), and immediately after a source state change. A late-joining consumer reads from the most recent snapshot index (see 04 §4). Snapshots are what make the delta stream self-healing.
- Timers (staleness, crossing alerts, snapshot cadence) are driven by `Heartbeat` and event timestamps, never by wall-clock (01 §6). Replays are deterministic as a result.

## 9. Worked example: EUR/USD spot, offer side

| Source | Type | Data |
|---|---|---|
| LSEG | Sweepable, firm | 2m @ 1.05315, 3m @ 1.05316 |
| CboeFX | Sweepable, firm | 1m @ 1.05315 |
| 360T:BankA | FA, LL, LpId=7 | 1m @ .05315, 5m @ .05317 |
| BankA direct | FA, LL, LpId=7 | 1m @ .05315, 5m @ .05316, 10m @ .05318 |

Aggregated offers (`EFFECTIVE` profile, duplicate policy `MAX` for LpId 7):

| Price | Raw | Effective | Composition (ranked) |
|---|---|---|---|
| 1.05315 | 5m | 4m | LSEG 2m · CboeFX 1m · BankA 1m · 360T:BankA 1m *(dup, eff 0)* |
| 1.05316 | 8m | 7m | LSEG 3m · BankA 5m (eff +4) |
| 1.05317 | 5m | 0m | 360T:BankA 5m *(dup: LP 7 cumulative already 5m)* |
| 1.05318 | 10m | 5m | BankA 10m (eff +5) |

Cumulative effective is 4 → 11 → 11 → 16m. That matches what is actually dealable: 6m sweepable, plus at most one 10m ticket from LP 7. A naive sum would claim 28m.

## 10. Performance targets (engine only)

| Metric | Target (phase 1, on-prem) |
|---|---|
| Event-in to update-published, p50 / p99 / p99.9 | 3 µs / 15 µs / 50 µs |
| Sustained input rate per shard | 500k events/s |
| Allocation on hot path | 0 bytes/event in steady state (verified by JMH + allocation profiler in CI) |

End-to-end budgets (venue to GUI, venue to algo) are in 05.

## 11. Open questions

| ID | Question |
|---|---|
| OQ-4 | (from 00) Last look: ranking penalty, or display flag only? |
| OQ-11 | Size bands per pair for the VWAP, FA and combined views |
| OQ-12 | Should the combined view's allocations also be published for every band, or only VWAP/worst price? (Size vs usefulness.) |
| OQ-13 | Source priority list for `DefaultRanking`, to agree with trading |
