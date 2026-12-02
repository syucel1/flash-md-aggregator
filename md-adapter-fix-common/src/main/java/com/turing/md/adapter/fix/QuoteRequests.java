package com.turing.md.adapter.fix;

import com.turing.md.adapter.fix.rfs.RfsStreamKey;
import quickfix.FieldNotFound;
import quickfix.Group;
import quickfix.field.ExpireTime;
import quickfix.field.OrderQty;
import quickfix.field.QuoteCancelType;
import quickfix.field.QuoteID;
import quickfix.field.QuoteReqID;
import quickfix.field.QuoteType;
import quickfix.field.SettlType;
import quickfix.field.Symbol;
import quickfix.fix44.QuoteCancel;
import quickfix.fix44.QuoteRequest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * FIX 4.4 request-for-stream builders: QuoteRequest (35=R) to start a stream, QuoteCancel (35=Z)
 * to stop it. Two-way (no Side), one amount per request, tenor as SettlType. Venue dialects
 * post-process (currency, account, custom stream tags) - see design doc 02 §4.3 and OQ-8.
 */
public final class QuoteRequests {

    /** QuoteType 0 indicative, 1 tradeable. Market data wants tradeable prices. */
    public static final int TRADEABLE = 1;
    private static final int CANCEL_FOR_QUOTE_REQUEST = 4;

    private QuoteRequests() {
    }

    /**
     * @param lifetimeNanos stream lifetime to ask for (ExpireTime 126), 0 = until cancelled
     * @param nowEpochNanos for ExpireTime
     */
    public static QuoteRequest stream(String reqId, RfsStreamKey key, String settlType, long lifetimeNanos, long nowEpochNanos) {
        QuoteRequest r = new QuoteRequest(new QuoteReqID(reqId));
        QuoteRequest.NoRelatedSym g = new QuoteRequest.NoRelatedSym();
        g.set(new Symbol(key.symbol()));
        g.set(new OrderQty(BigDecimal.valueOf(key.size())));
        g.set(new SettlType(settlType));
        g.set(new QuoteType(TRADEABLE));
        if (lifetimeNanos > 0) {
            long until = nowEpochNanos + lifetimeNanos;
            g.set(new ExpireTime(LocalDateTime.ofEpochSecond(until / 1_000_000_000L, (int) (until % 1_000_000_000L), ZoneOffset.UTC)));
        }
        r.addGroup(g);
        return r;
    }

    /** Stops the stream started with {@code reqId}. QuoteID is required by 4.4; "*" = all of them. */
    public static QuoteCancel cancel(String reqId) {
        QuoteCancel c = new QuoteCancel(new QuoteID("*"), new QuoteCancelType(CANCEL_FOR_QUOTE_REQUEST));
        c.set(new QuoteReqID(reqId));
        return c;
    }

    /** For dialects that need more in the symbol group. */
    public static Group symbolGroup(QuoteRequest r) {
        try {
            return r.getGroup(1, new QuoteRequest.NoRelatedSym());
        } catch (FieldNotFound e) {
            throw new IllegalStateException("QuoteRequest without a symbol group", e);
        }
    }
}
