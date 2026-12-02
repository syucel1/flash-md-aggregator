# ADR-002: Separate normalisation from aggregation with a persisted queue

> **Status:** Proposed · **Date:** 2026-12-02 · **Related:** [02](../design/02-venue-adapters-normalisation.md), [03](../design/03-aggregation-engine.md)

## Context

Venue protocols differ widely (FIX dialects, ITCH, proprietary), but aggregation logic should be venue-agnostic and testable. Quant users need to reproduce historical books exactly.

## Decision

- Adapters (one process per venue) write venue-decoded events to `raw.<venue>`.
- A normaliser turns these into canonical events in a single, totally ordered `md.normalised` queue.
- The aggregation engine is a **deterministic function of `md.normalised`**. It reads no wall-clock and does no I/O while processing an event. Timers are driven by heartbeat events.

## Consequences

- Any aggregated book at any time can be rebuilt by replay. CI checks this with byte-for-byte golden tests.
- Adding a venue only touches its adapter and config.
- Normaliser fixes can be tested against recorded raw data without connecting to venues.
- Cost: one extra memory-mapped hop (a few µs on the same host). If latency budgets later demand it, adapter and normaliser can be co-located in one process, keeping the raw queue as an asynchronous recording.
