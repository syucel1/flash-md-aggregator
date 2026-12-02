package com.turing.md.adapter.fix;

import com.turing.md.adapter.VenueConfig;
import quickfix.SessionID;
import quickfix.SessionSettings;

/**
 * Builds QuickFIX/J {@link SessionSettings} from our {@link VenueConfig} so venue setup lives in
 * one place (our config) rather than in per-venue .cfg files.
 *
 * <p>Any {@code VenueConfig} property starting with {@code qfj.} is passed straight through,
 * e.g. {@code qfj.ResetOnLogon=N} for venues that keep sequence numbers across sessions.
 */
public final class FixSettings {

    public static final String BEGIN_STRING = "FIX.4.4";

    private FixSettings() {
    }

    public static SessionID sessionId(VenueConfig cfg) {
        return new SessionID(BEGIN_STRING, cfg.senderCompId(), cfg.targetCompId());
    }

    public static SessionSettings initiator(VenueConfig cfg) {
        SessionSettings s = base(cfg, "initiator");
        SessionID id = sessionId(cfg);
        s.setString(id, "SocketConnectHost", cfg.host());
        s.setLong(id, "SocketConnectPort", cfg.port());
        s.setLong(id, "ReconnectInterval", cfg.intProperty("reconnectSeconds", 5));
        passThrough(cfg, s, id);
        return s;
    }

    /** Acceptor side, used by the simulator. sender/target are from the venue's point of view. */
    public static SessionSettings acceptor(VenueConfig cfg) {
        SessionSettings s = base(cfg, "acceptor");
        SessionID id = sessionId(cfg);
        s.setLong(id, "SocketAcceptPort", cfg.port());
        passThrough(cfg, s, id);
        return s;
    }

    private static SessionSettings base(VenueConfig cfg, String type) {
        SessionSettings s = new SessionSettings();
        SessionID id = sessionId(cfg);
        s.setString(id, "ConnectionType", type);
        s.setString(id, "BeginString", BEGIN_STRING);
        s.setString(id, "SenderCompID", cfg.senderCompId());
        s.setString(id, "TargetCompID", cfg.targetCompId());
        s.setLong(id, "HeartBtInt", cfg.heartbeatSeconds());
        s.setString(id, "StartTime", cfg.property("startTime", "00:00:00"));
        s.setString(id, "EndTime", cfg.property("endTime", "00:00:00"));
        s.setString(id, "UseDataDictionary", "Y");
        s.setString(id, "DataDictionary", "FIX44.xml");
        s.setString(id, "ResetOnLogon", cfg.boolProperty("resetOnLogon", true) ? "Y" : "N");
        s.setString(id, "ValidateUserDefinedFields", "N");
        s.setString(id, "SocketTcpNoDelay", "Y");
        return s;
    }

    private static void passThrough(VenueConfig cfg, SessionSettings s, SessionID id) {
        cfg.properties().forEach((k, v) -> {
            if (k.startsWith("qfj.")) {
                s.setString(id, k.substring(4), v);
            }
        });
    }
}
