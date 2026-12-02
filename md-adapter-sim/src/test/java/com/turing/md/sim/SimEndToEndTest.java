package com.turing.md.sim;

import com.turing.md.adapter.DefaultAdapterContext;
import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.SubscriptionSet;
import com.turing.md.adapter.SymbolMapper;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.common.time.EpochClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real FIX over localhost: simulator acceptor -> SimAdapter -> raw.sim (in memory). */
class SimEndToEndTest {

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    @Test
    void snapshotsIncrementalsAndGapRecovery() throws Exception {
        int port = freePort();
        VenueConfig venueSide = new VenueConfig(99, "SIM", "0.0.0.0", port, "SIMVENUE", "TURINGMD", 5, Map.of());
        VenueConfig clientSide = new VenueConfig(99, "SIM", "localhost", port, "TURINGMD", "SIMVENUE", 5,
                Map.of("reconnectSeconds", "1"));
        InMemoryTransport transport = new InMemoryTransport();

        List<RawSessionEvent.Type> session = new ArrayList<>();
        int[] snapshots = {0};
        int[] incrementals = {0};
        MdSubscription sub = transport.subscribe("raw.sim", (m, p) -> {
            if (m instanceof RawMdEvent e) {
                if (e.kind() == RawMdEvent.Kind.SNAPSHOT) {
                    snapshots[0]++;
                } else if (e.kind() == RawMdEvent.Kind.INCREMENTAL) {
                    incrementals[0]++;
                }
            } else if (m instanceof RawSessionEvent s) {
                session.add(s.type());
            }
        }, StartPosition.earliest());

        try (SimVenue venue = new SimVenue(venueSide, 42, 200);
             SimAdapter adapter = new SimAdapter(clientSide)) {
            venue.start(500);
            RawEventWriter writer = new RawEventWriter(99, transport.publisher("raw.sim"), EpochClock.system());
            adapter.start(new DefaultAdapterContext(writer, EpochClock.system(), new SymbolMapper("SLASH"), clientSide,
                    SubscriptionSet.of(Subscription.spot("EURUSD"), Subscription.spot("USDJPY"))));

            long deadline = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < deadline) {
                sub.poll(1_000);
                if (session.contains(RawSessionEvent.Type.RECOVERED) && incrementals[0] > 500) {
                    break;
                }
                Thread.sleep(10);
            }
        }
        assertTrue(session.contains(RawSessionEvent.Type.LOGON), "logon seen: " + session);
        assertTrue(snapshots[0] >= 2, "initial snapshot per symbol, got " + snapshots[0]);
        assertTrue(incrementals[0] > 500, "incrementals flowing, got " + incrementals[0]);
        assertTrue(session.contains(RawSessionEvent.Type.GAP_DETECTED), "gap injected every 200 updates was detected");
        assertTrue(session.contains(RawSessionEvent.Type.RECOVERED), "recovered via fresh snapshot");
    }
}
