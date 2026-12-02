# ADR-001: Chronicle Queue for messaging in phase 1, Aeron as the target

> **Status:** Proposed · **Date:** 2026-12-02 · **Related:** [04 Messaging and distribution](../design/04-messaging-distribution.md)

## Context

The aggregator is a pipeline of processes (adapters → normaliser → engine shards → gateway and algos). The messaging between them needs:

- Microsecond-level latency on one host, with predictable tails.
- **Persistence and deterministic replay.** Recording, back-testing and incident analysis depend on it.
- Independent consumers reading at their own pace (a slow GUI must not slow down algos).
- Cross-host delivery to algo, quant and DR hosts.
- A Java-first, garbage-free API.

The team prefers Chronicle Queue to start with, and plans to evaluate Aeron later.

## Decision

1. Use **Chronicle Queue** for all inter-process streams in phase 1 (queue inventory in doc 04 §2), with **one writer per queue** and Chronicle Wire binary encoding.
2. For **cross-host** distribution, use **Chronicle Queue Enterprise replication**. Network replication is a commercial feature: the open-source edition is single-host, and network file systems are not supported. If the licence isn't in place for phase 1, deploy single-host (doc 04 §3) and add replication later without code changes.
3. Hide the transport behind an internal `MdTransport` API, and define messages in a transport-neutral schema module, so that **Aeron (IPC + UDP) with Aeron Archive and SBE** can replace Chronicle without touching business logic.

## Alternatives considered

| Option | Pros | Cons | Verdict |
|---|---|---|---|
| **Aeron + Aeron Archive now** | Open source, native UDP/multicast, very low latency, SBE | Recording and replay take more assembly work; the team chose Chronicle first | Target state; migrate later |
| **Open-source Chronicle Queue + custom TCP bridge** | No licence cost | We would build and own a replication protocol (ordering, gaps, acks) | Fallback only if no Enterprise licence and single-host isn't acceptable |
| **Kafka / Redpanda** | Mature, durable, wide ecosystem | ms-level latency and tails, GC/broker hops; wrong fit for the algo path | Rejected for the hot path. Possible later for research export. |
| **ZeroMQ / raw sockets** | Simple | No persistence or replay | Rejected |

## Consequences

- **Positive:** recording and replay come built in; very low latency on one host; a simple programming model (method writer/reader); the same tailer API locally and on replicas.
- **Negative:** commercial dependency for cross-host replication; queue files need disk capacity planning and archiving; the queue files are a Chronicle-specific format until exported.
- **Migration cost to Aeron** is limited to: the transport module, codecs (generated from the schema module), archive tooling, and replacing `snapidx` with Archive positions. Business modules and their tests stay unchanged, because they depend only on `MdTransport`.

## Migration triggers (when to revisit)

- Algo consumers need multicast fan-out to many hosts.
- A licensing or cost review of Chronicle Enterprise.
- Latency measurements show the replication hop dominates the algo path budget.
