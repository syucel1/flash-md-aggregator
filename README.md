# flash-md-aggregator

A market data aggregator for FX spot and forwards.

## About this repository

A standalone open-source project under the Apache 2.0 licence. It connects to no real venue: it
talks to a built-in simulator and to generic FIX 4.4 adapters configured with local example
values.

- **Created:** 2 December 2026, as a new GitHub repository. Its whole history is here.
- **2-4 December 2026:** design notes, then the code in three phases. Early commits and branch
  names carry ids like `TRNGMD-101`: that's just numbering of those phases, made from the
  project's first working name, "Turing MD".
- **3 December 2026:** renamed from Turing MD to Flash MD.
- **16 December 2026:** venue adapters made generic (no real venue names), the design documents
  and generated PDF / HTML removed, and the remaining phase ids taken out of the code.

## What it does

In FX there is no single place that has the price. Banks, matching venues and multi-dealer
platforms each stream their own prices for every currency pair, each in their own FIX dialect,
with their own sizes, value date conventions and quirks. A trader or a pricing algo looking at
EUR/USD wants one answer to "what is the market right now, and who is showing it?"

This system builds that answer:

1. **Connects to the venues.** One adapter per venue (a central limit order book venue and a
   simulator for development) logs in over FIX, subscribes to spot and forward prices and recovers from gaps
   and disconnects on its own.
2. **Translates everything into one format.** The normaliser turns every venue's messages into
   the same canonical event: same instrument ids, same price scale, same value dates. Forward
   points are turned into outright prices, stale or crossed quotes are flagged.
3. **Builds the consolidated book.** The aggregation engine merges all sources into one order
   book per instrument (EUR/USD spot, EUR/USD 1M, ...). At every price level it keeps who
   contributes and how much, so you can always see *where* a price comes from, not just the
   price. It also works out what a given size would actually cost (sweep the book, or deal the
   whole amount with one bank, or the cheapest mix of the two).
4. **Hands it out.** Traders see it in the browser (depth ladders, size bands, a forwards grid)
   through the gateway; algos and quant models embed `md-client` and get the books in process;
   other hosts (algo servers, DR) receive the same streams through replication.

### Why

- **Best price, with context.** The top of book is only useful if you know who is behind it,
  how firm it is and how much you can really trade there. The book keeps that detail.
- **One feed for everyone.** The trader screen, the pricing engine and the hedging algos all read
  the same numbers, so they can't disagree about the market.
- **Fast and predictable.** The hot path is single threaded per shard with no allocation once
  warm, so latency doesn't wobble when the market gets busy.
- **Replayable.** Every stream is journaled to disk (Chronicle Queue). Any day can be replayed
  through the engine and gives exactly the same output, which is how bugs get reproduced and
  how changes are checked (the golden replay test).

## Architecture

![Architecture](docs/diagrams/01-architecture.png)

Prices flow from top to bottom. Each tier only talks to the next one through named streams
(`raw.<venue>`, `md.normalised`, `md.aggregated.s<N>`), so any process can be restarted,
replayed or moved to another host without the others noticing. Diagram source:
[`docs/diagrams/01-architecture.dot`](docs/diagrams/01-architecture.dot)
(`dot -Tpng -Gdpi=150 01-architecture.dot -o 01-architecture.png`).

## Building

Requires JDK 21. The Gradle wrapper fetches everything else.

```bash
./gradlew build                 # compile, checkstyle, unit tests
./gradlew slowTest              # soak / long replay tests (tagged "slow")
./gradlew :md-bench:jmh         # JMH benchmarks, -Pjmh.include=<regex> to filter
```

Chronicle Queue needs a few `--add-opens/--add-exports` flags on Java 17+. They are defined once in the root `build.gradle.kts` (`chronicleJvmArgs`) and applied to every test and `application` task. Use the same set when running from the IDE.

## Modules

| Module | What it is |
|---|---|
| `md-common` | ids, scaled prices, dates/calendars, primitive collections, no dependencies |
| `md-schema` | message definitions + binary codecs for the `md.*` streams |
| `md-transport-api` | `MdTransport` abstraction (+ in-memory impl for tests) |
| `md-transport-chronicle` | Chronicle Queue implementation |
| `md-adapter-api` | venue adapter SPI |
| `md-adapter-fix-common` | QuickFIX/J glue for FIX venues |
| `md-adapter-sim` | venue simulator + its adapter |
| `md-adapter-clob` | CLOB venue adapter: MBP / MBO, snapshot recovery, silence watchdog |
| `md-normaliser` | raw venue events -> canonical events |
| `md-engine` | aggregation engine |
| `md-replay` | replay tooling, golden tests |
| `md-gateway` | browser gateway: WebSocket + static UI, JWT entitlements, conflation |
| `md-client` | library for algos / quant models: local book mirror, views, implied forward curves, resync, conflation |
| `md-replication` | cross-host replication of md.* streams over TCP (resume, snapshot marks) |
| `md-app` | process entry points: `normaliser`, `engine`, `adapter`, `gateway`, `devstack` |
| `ui/` | trader view (TypeScript, no framework), served by md-gateway |
| `md-test-support` | shared test helpers (allocation gate etc.) |
| `md-bench` | JMH benchmarks |

## Running locally

Everything in one JVM - simulator venue, its adapter, normaliser, engine shard 0, console ladder
and the browser gateway:

```bash
./gradlew -PwithUi :md-app:installDist        # -PwithUi builds ui/ (node 20+ and npm on the PATH)
md-app/build/install/md-app/bin/md-app devstack --config config/md-aggregator.yaml
# trader view: http://localhost:8080/
```

Or one process per component (same jar, different command):

```bash
md-app normaliser --config config/md-aggregator.yaml
md-app engine     --config config/md-aggregator.yaml --shard 0
md-app adapter    --config config/md-aggregator.yaml --venue CLOB
md-app gateway    --config config/md-aggregator.yaml
md-app replicate  --config config/md-aggregator.yaml --role source   # primary; --role sink on the replica
```

Venue connections, credentials (`passwordRef: env:...`, never the secret itself) and dialect
switches live in each venue's `connection:` / `adapter:` block of the config.

```bash
# deterministic replay of a synthetic md.normalised stream through the engine
./gradlew :md-replay:run --args="--synthetic 42 --events 20000"
```

## Trader view (ui/)

```bash
cd ui
npm ci
npm test                 # type checks + unit tests (node:test)
npm run build            # -> ui/dist, picked up by md-gateway's processResources
node scripts/smoke.mjs ws://localhost:8080/ws EURUSD    # headless check against a running gateway
```

During UI work point the gateway at the build output instead of the jar (`gateway.staticDir: ui/dist`)
and just reload the page after `npm run build`. Auth: with `gateway.auth: jwt` open the view as
`http://host:8080/#token=<jwt>`; the token is kept for the browser session only.

The "add" box takes a pair (`AUDUSD`), a pair and tenor for an outright ladder (`EURUSD 3M`) or
`EURUSD fwd` for the forwards grid: outright prices and points per tenor of `gateway.forwardTenors`,
with interpolated (greyed) rows for dates nobody streams. Each ladder can show size bands from the
engine's views (`engine.views.bands`) as best mix, sweep or full amount.

The golden replay pins the engine's output for a fixed input with a SHA-256
(`md-replay/src/test/resources/golden`). If you change engine behaviour on purpose, regenerate it
with the replay command above and say why in the commit message.

