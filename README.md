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

Branches follow `feature/TRNGMD-<n>_<Summary>`; see the roadmap in design doc 05 §9.1.
