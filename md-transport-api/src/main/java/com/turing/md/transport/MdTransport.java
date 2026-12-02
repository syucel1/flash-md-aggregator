package com.turing.md.transport;

/**
 * Persisted, indexed publish/subscribe of {@link com.turing.md.schema.MdMessage}s by stream name.
 *
 * <p>Everything outside the transport modules depends on this interface only (ADR-001). Phase 1
 * implementation: Chronicle Queue. Target: Aeron + Aeron Archive. The semantics every
 * implementation must provide are pinned down by {@code TransportContract} in md-test-support:
 * <ul>
 *   <li>one writer per stream; positions increase monotonically with each publish</li>
 *   <li>any number of independent subscribers, each at its own pace</li>
 *   <li>messages survive the publisher (persisted) and can be read again from any position</li>
 *   <li>a stream's snapshot index records positions a late joiner can start from</li>
 * </ul>
 *
 * <p>The design doc sketches a MethodWriter-style typed proxy API. We went with
 * {@code publish(MdMessage)} instead: same zero-allocation behaviour, and the schema module stays
 * free of transport annotations.
 */
public interface MdTransport extends AutoCloseable {

    /** Publisher for {@code stream}. Only one publisher per stream per process; never share it across threads. */
    MdPublisher publisher(String stream);

    /** Independent subscription; the caller drives it by calling {@link MdSubscription#poll}. */
    MdSubscription subscribe(String stream, MdMessageHandler handler, StartPosition from);

    /** Positions of snapshot cycles for {@code stream}, see {@link StartPosition.AtLatestSnapshot}. */
    SnapshotIndex snapshotIndex(String stream);

    @Override
    void close();
}
