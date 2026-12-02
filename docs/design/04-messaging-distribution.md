# 04: Messaging and distribution

> **Status:** Draft v0.1 · **Depends on:** [03 Aggregation engine](03-aggregation-engine.md) · **Decisions:** [ADR-001](../adr/ADR-001-messaging-chronicle-queue.md), [ADR-002](../adr/ADR-002-normalise-then-aggregate.md)

## 1. Messaging choice in one paragraph

Phase 1 uses **Chronicle Queue** for all inter-process messaging. It is persisted, memory-mapped, microsecond-latency, and every message has an index, so the queues are the transport, the recording and the replay source all at once. **Cross-host distribution requires Chronicle Queue Enterprise replication**: the open-source edition only works on one host and does not support network file systems. The licence question is OQ-3. All messaging goes through an internal transport API so that the planned **migration to Aeron** (with Aeron Archive for recording) affects infrastructure modules only. Full rationale and alternatives are in [ADR-001](../adr/ADR-001-messaging-chronicle-queue.md).

## 2. Queue inventory

| Queue | Writer (single) | Readers | Content | Retention (phase 1) |
|---|---|---|---|---|
| `raw.<venue>` | Adapter for that venue | Normaliser, raw recorder | Venue-decoded events (02 §2) | 10 days on host, then archive |
| `md.normalised` | Normaliser | Engine shards, research export | Canonical events (01 §4) | 30 days on host, then archive |
| `md.aggregated.s<n>` | Engine shard *n* | GUI gateway, algos, quant models, export | `AggBookUpdate`, `AggBookSnapshot`, views (03 §8) | 30 days on host, then archive |
| `ctl.config` | Config service / ops CLI | All | Subscription set, ranking/policy changes, shard map | Indefinite (small) |
| `ctl.events` | Normaliser | All | `TradeDateRoll`, source state summaries | Indefinite (small) |

Conventions:

- **Exactly one writer per queue.** The design never relies on Chronicle's multi-appender locking.
- **Daily roll cycle** (`RollCycles.FAST_DAILY`) at 00:00 UTC. The FX trade-date roll (17:00 NY) is a business event in `ctl.events`, not a queue roll.
- Queue directories are on **local NVMe**, never on a network file system (this is unsupported by Chronicle).
- Archiving copies completed cycle files to object storage. Export jobs convert them to Parquet for research (§7).

## 3. Deployment topology

```mermaid
flowchart TB
  subgraph HA[Host A - md-primary]
    direction LR
    AD[Venue adapters]:::adapter --> RQ[(raw.*)]:::queue --> NO[Normaliser]:::norm --> NQ[(md.normalised)]:::queue --> EN[Engine shards]:::engine --> AQ[(md.aggregated.*)]:::queue
  end
  subgraph HG[GUI tier]
    direction LR
    GW[GUI gateway<br/>conflation]:::dist -- WebSocket --> BR[Trader browsers]:::consumer
  end
  subgraph HB[Host B - algo / quant]
    direction LR
    AQB[(md.aggregated.*<br/>replica)]:::queue --> ALG[Algos / quant models]:::consumer
  end
  subgraph HC[Host C - DR / research]
    direction LR
    NQC[(md.normalised<br/>replica)]:::queue ~~~ AQC[(md.aggregated.*<br/>replica)]:::queue
  end
  HA -- tail md.aggregated --> HG
  HA == CQ Enterprise replication ==> HB
  HA == replication ==> HC
  classDef venue fill:#fff4e0,stroke:#d97706,color:#78350f
  classDef adapter fill:#e6fbf7,stroke:#0d9488,color:#134e4a
  classDef norm fill:#e8f1fe,stroke:#2563eb,color:#1e3a8a
  classDef queue fill:#f1ecfe,stroke:#7c3aed,color:#4c1d95
  classDef engine fill:#fde9f2,stroke:#db2777,color:#831843
  classDef dist fill:#e9fbef,stroke:#16a34a,color:#14532d
  classDef consumer fill:#f1f5f9,stroke:#64748b,color:#1e293b
  classDef warn fill:#fef2f2,stroke:#dc2626,color:#7f1d1d
```

- **Phase-1 minimum (no Enterprise licence):** everything, including algos, runs on Host A, and research reads archived files. This works, but means algos share a host with the market data pipeline.
- **Target (with Enterprise):** algos and quants read **local replicas** on their own hosts. Replication is asynchronous and adds a network hop, but the reader still uses the same local memory-mapped tailer API. Algo code is identical either way.
- **DR:** Host C keeps replicas of `md.normalised` and `md.aggregated.*`. If Host A fails, adapters and the engine start on Host C, rebuilding engine state by replaying `md.normalised` from the last snapshot point. Details in 05 §3.

## 4. Message encoding and schemas

- **Chronicle Wire binary**, using the `MethodWriter`/`MethodReader` pattern. Each queue has a Java interface whose methods are the message types, for example:

```java
public interface AggregatedOut {
    void aggUpdate(AggBookUpdate u);       // delta: changed levels + views
    void aggSnapshot(AggBookSnapshot s);   // full state of one instrument
    void sourceState(SourceStateMsg m);
    void heartbeat(Heartbeat h);
}
```

- DTOs are **mutable, reusable** and implement `BytesMarshallable` with explicit fixed-layout `readMarshallable`/`writeMarshallable`. That is garbage-free and avoids reflection on the hot path.
- **Schema evolution:** every DTO starts with a `schemaVersion` byte. Fields are only ever **appended**. Readers ignore trailing fields they don't know and default fields that are missing. Removing or re-typing a field needs a new message type.
- **Index side-table:** each engine shard also writes the queue index of every `AggBookSnapshot` into a tiny companion queue `md.aggregated.s<n>.snapidx`. A new consumer looks up the latest snapshot index, starts its tailer there, and is consistent after reading one snapshot per instrument. No request/response path is needed.

## 5. Transport abstraction (preparing for Aeron)

```java
/** All components depend on these, never on Chronicle or Aeron classes directly. */
public interface MdTransport {
    <T> T publisher(String stream, Class<T> api);                       // returns a MethodWriter-style proxy
    MdSubscription subscribe(String stream, Object handler, StartPosition from);
}
public sealed interface StartPosition permits Latest, Earliest, AtIndex, AtLatestSnapshot {}
```

| Concept | Chronicle Queue (phase 1) | Aeron (target) |
|---|---|---|
| Stream | Queue directory | Channel + stream id (IPC on host, UDP/multicast across hosts) |
| Persistence / replay | Built-in (queue files) | Aeron Archive recordings + replay |
| Position | Queue index | Archive recording position |
| Cross-host | Enterprise replication | Native UDP unicast/multicast |
| Encoding | Chronicle Wire binary | **SBE** (schemas generated from the same message definitions) |

To keep the migration cheap:

- Message definitions live in **one schema module** (`md-schema`). Phase 1 generates Chronicle DTOs from it, and SBE codecs will be generated from it later. Hand-written DTOs are acceptable to start, but field order and types must follow a written schema file.
- Components never depend on queue indices for business logic. Only `StartPosition` crosses the API.
- The determinism and replay tests (05 §5) run against the abstraction, so they validate both implementations.

## 6. Consumer interfaces

### 6.1 Algos and quant models: `md-client` Java library

```java
MdClient client = MdClient.builder()
    .transport(transport)
    .instruments(Set.of(spot("EURUSD"), outright("EURUSD", "1M")))
    .profile(FilterProfile.EFFECTIVE)
    .waitStrategy(WaitStrategy.BUSY_SPIN)      // or YIELDING / BACKOFF for research
    .build();

client.onBook((InstrumentKey key, AggBookView book) -> { ... });   // flyweight, valid during callback only
client.onView((InstrumentKey key, ViewsView views) -> { ... });    // VWAP, FA ladder, combined
client.onSourceState(...);
client.start(StartPosition.atLatestSnapshot());
```

- The client keeps a local mirror of the aggregated book from snapshots plus updates, so algos can read the full book at any moment, not just the deltas.
- **Gap detection:** per-shard publish sequence. On a gap (only possible across replication or after a crash), the client re-bootstraps from the next snapshot and calls `onResync`.
- **No conflation by default.** The client can conflate on request (`conflate(Duration)`) for slower models.
- Back-testing uses the same API with `StartPosition.at(time)` over archived queues. Strategy code doesn't change between live and replay.

### 6.2 Trader browser view: GUI gateway

```mermaid
sequenceDiagram
  participant B as Browser
  participant G as GUI gateway
  participant Q as md.aggregated.*
  B->>G: WebSocket connect (OIDC token)
  B->>G: subscribe {EURUSD SPOT depth 10, EURUSD 1M ladder}
  G-->>B: snapshot (full state)
  loop every conflation tick (default 200 ms)
    Q-->>G: many AggBookUpdates (tailed continuously)
    G-->>B: delta: only levels/views changed since last tick
  end
  B->>G: drill {EURUSD SPOT ask 1.05316}
  G-->>B: composition of that level (per-source detail)
```

- **Conflation:** the gateway keeps the latest state per instrument and a per-session "dirty" set. On each tick it sends one delta per subscribed instrument that changed. The tick rate is configurable per session (100–1000 ms).
- **Back-pressure:** if a session's outbound buffer passes a threshold, it is marked lagging. Pending deltas are dropped and the next tick sends a **fresh snapshot**. A slow browser therefore never grows memory and never sees a corrupt book.
- **Payload:** JSON in phase 1 (simple to debug), with compact field names. A binary format (e.g. MessagePack) is possible later without changing the gateway's structure.

```json
{"t":"d","i":"EURUSD.SP.20261204","s":88123,
 "a":[{"p":"1.05316","r":8000000,"e":7000000,"f":true,
       "c":[{"src":"LSEG","q":3000000,"lt":"S","fm":"F"},
            {"src":"BankA","q":5000000,"eq":4000000,"lt":"FA","fm":"LL"}]}],
 "v":{"vwapAsk":{"5000000":"1.053154","10000000":"1.053165"}},
 "x":false,"ts":1796216000123456789}
```

- Prices are sent as **strings** to avoid floating-point display errors. The browser formats them for display only.
- **Security:** corporate SSO (OIDC) on connect, per-user entitlements on instruments and venues (some venue data may be licensed per user), TLS terminated at the gateway or load balancer.
- **Browser view scope (phase 1):** a spot depth ladder per pair with composition drill-down, a forwards grid (tenor × bid/ask/points), VWAP and FA bands, and source status. Stale, last-look, duplicate and crossed states each get a distinct visual flag. The front-end framework choice is left to the UI design (OQ-14).

## 7. Recording, export and replay

| Function | How |
|---|---|
| Recording | Implicit: the queues are the recording (raw, normalised, aggregated). |
| Archive | Completed daily cycle files are copied to object storage, with checksums. |
| Research export | Batch job: queue → Parquet (one table per event type, partitioned by date and pair). kdb+ loader optional. |
| Deterministic replay | `md-replay` tool: feed `md.normalised` for a time range into an engine in a sandbox. Output must match the archived `md.aggregated.*` byte-for-byte (CI and post-incident check). |
| Re-normalisation | Feed `raw.<venue>` through a new normaliser version to test ref-data or logic fixes before release. |

## 8. Open questions

| ID | Question |
|---|---|
| OQ-3 | (from 00) Chronicle Queue Enterprise licence (replication) in phase 1, or single-host phase 1? |
| OQ-14 | Front-end framework and grid component for the trader view (e.g. React + a canvas-based grid) |
| OQ-15 | Per-user venue entitlement rules: are any venue data licences display-restricted? |
| OQ-16 | Archive target (on-prem object store vs cloud) and retention policy (regulatory record-keeping) |
