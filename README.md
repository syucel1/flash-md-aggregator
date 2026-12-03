# turing-md-aggregator

Market data aggregator for the Turing electronic FX trading platform. It connects to FX venues (FIX ECNs, bank streams, proprietary APIs) and publishes an aggregated spot and forward book that shows, at every price level, how much liquidity each source contributes.

**Design:** [docs](docs/README.md) · [HTML](docs/site/index.html) · [PDF](docs/pdf/turing-md-aggregator-design.pdf)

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
| `md-adapter-lseg` | LSEG Matching (CLOB) adapter: MBP / MBO, snapshot recovery, silence watchdog |
| `md-adapter-360t` | 360T multi-bank adapter: per LP full amount ladders, LP directory |
| `md-normaliser` | raw venue events -> canonical events |
| `md-engine` | aggregation engine |
| `md-replay` | replay tooling, golden tests |
| `md-gateway` | browser gateway: WebSocket + static UI, JWT entitlements, conflation |
| `md-client` | library for algos / quant models: local book mirror, views, implied forward curves, resync, conflation |
| `md-replication` | cross-host replication of md.* streams over TCP (resume, snapshot marks), until OQ-3 is decided |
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

Or one process per component, as deployed (same jar, different command):

```bash
md-app normaliser --config config/md-aggregator.yaml
md-app engine     --config config/md-aggregator.yaml --shard 0
md-app adapter    --config config/md-aggregator.yaml --venue LSEG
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

Branches follow `feature/TRNGMD-<n>_<Summary>`; see the roadmap in design doc 05 §9.1.
