package com.turing.md.adapter.fix;

import quickfix.field.MDEntryType;
import quickfix.field.MDReqID;
import quickfix.field.MDUpdateType;
import quickfix.field.MarketDepth;
import quickfix.field.SettlType;
import quickfix.field.SubscriptionRequestType;
import quickfix.field.Symbol;
import quickfix.fix44.MarketDataRequest;

/** FIX 4.4 MarketDataRequest (35=V) builders. Venue dialects can post-process the message. */
public final class MarketDataRequests {

    public static final char SUBSCRIBE = '1';      // snapshot + updates
    public static final char UNSUBSCRIBE = '2';    // disable previous snapshot + update request
    public static final char SNAPSHOT_ONLY = '0';  // one-off snapshot, used for recovery

    private MarketDataRequests() {
    }

    /**
     * Full depth, incremental refresh, bids + offers for one symbol.
     *
     * @param depth 0 = full book, 1 = top of book, n = n levels
     */
    public static MarketDataRequest subscribe(String reqId, String symbol, int depth) {
        MarketDataRequest req = new MarketDataRequest(new MDReqID(reqId), new SubscriptionRequestType(SUBSCRIBE), new MarketDepth(depth));
        req.set(new MDUpdateType(1)); // incremental refresh
        addEntryTypes(req);
        MarketDataRequest.NoRelatedSym sym = new MarketDataRequest.NoRelatedSym();
        sym.set(new Symbol(symbol));
        req.addGroup(sym);
        return req;
    }

    /**
     * Streamed forward for one tenor: as {@link #subscribe} plus SettlType (63) in the symbol group,
     * FIX 4.4 tenor form ("M1", "W1", "C" for SN). Not in the 4.4 group definition, but where FX
     * venues expect it; venue dialects move it if theirs differs (OQ-8).
     */
    public static MarketDataRequest subscribeForward(String reqId, String symbol, String settlType, int depth) {
        MarketDataRequest req = new MarketDataRequest(new MDReqID(reqId), new SubscriptionRequestType(SUBSCRIBE), new MarketDepth(depth));
        req.set(new MDUpdateType(0)); // full refresh: forward streams are replaced, not patched
        addEntryTypes(req);
        MarketDataRequest.NoRelatedSym sym = new MarketDataRequest.NoRelatedSym();
        sym.set(new Symbol(symbol));
        sym.setString(SettlType.FIELD, settlType);
        req.addGroup(sym);
        return req;
    }

    public static MarketDataRequest unsubscribeForward(String reqId, String symbol, String settlType) {
        MarketDataRequest req = new MarketDataRequest(new MDReqID(reqId), new SubscriptionRequestType(UNSUBSCRIBE), new MarketDepth(0));
        addEntryTypes(req);
        MarketDataRequest.NoRelatedSym sym = new MarketDataRequest.NoRelatedSym();
        sym.set(new Symbol(symbol));
        sym.setString(SettlType.FIELD, settlType);
        req.addGroup(sym);
        return req;
    }

    public static MarketDataRequest unsubscribe(String reqId, String symbol) {
        MarketDataRequest req = new MarketDataRequest(new MDReqID(reqId), new SubscriptionRequestType(UNSUBSCRIBE), new MarketDepth(0));
        addEntryTypes(req);
        MarketDataRequest.NoRelatedSym sym = new MarketDataRequest.NoRelatedSym();
        sym.set(new Symbol(symbol));
        req.addGroup(sym);
        return req;
    }

    /** One-off 35=W for a symbol, without touching the streaming subscription (recovery). */
    public static MarketDataRequest snapshot(String reqId, String symbol, int depth) {
        MarketDataRequest req = new MarketDataRequest(new MDReqID(reqId), new SubscriptionRequestType(SNAPSHOT_ONLY), new MarketDepth(depth));
        addEntryTypes(req);
        MarketDataRequest.NoRelatedSym sym = new MarketDataRequest.NoRelatedSym();
        sym.set(new Symbol(symbol));
        req.addGroup(sym);
        return req;
    }

    private static void addEntryTypes(MarketDataRequest req) {
        MarketDataRequest.NoMDEntryTypes types = new MarketDataRequest.NoMDEntryTypes();
        types.set(new MDEntryType(FixBookDecoder.ENTRY_BID));
        req.addGroup(types);
        types.set(new MDEntryType(FixBookDecoder.ENTRY_OFFER));
        req.addGroup(types);
    }
}
