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
| `md-normaliser` | raw venue events -> canonical events |
| `md-engine` | aggregation engine |
| `md-replay` | replay tooling, golden tests |
| `md-test-support` | shared test helpers (allocation gate etc.) |
| `md-bench` | JMH benchmarks |

## Running locally (phase 0)

```bash
# 1. simulator venue (FIX 4.4 acceptor) - synthetic EUR/USD, GBP/USD, USD/JPY books
./gradlew :md-adapter-sim:run --args="--port 9878 --seed 42 --intervalMicros 1000"

# 2. simulator adapter -> queues/raw.sim (Chronicle Queue)
java <chronicle jvm args> -cp ... com.turing.md.sim.SimAdapterMain --port 9878 --queues ./queues

# 3. deterministic replay of a synthetic md.normalised stream through the engine
./gradlew :md-replay:run --args="--synthetic 42 --events 20000"
```

The normaliser and engine processes get their own `main`s and YAML config with the first real venues (TRNGMD-102). Until then they are exercised end to end by `PipelineTest` and `GoldenReplayTest` in md-replay.

The golden replay pins the engine's output for a fixed input with a SHA-256
(`md-replay/src/test/resources/golden`). If you change engine behaviour on purpose, regenerate it
with the replay command above and say why in the commit message.

Branches follow `feature/TRNGMD-<n>_<Summary>`; see the roadmap in design doc 05 §9.1.
