package com.turing.md.adapter.t360;

import com.turing.md.adapter.AdapterContext;
import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.Secrets;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.PacedFixMdAdapter;
import com.turing.md.adapter.fix.QuoteRequests;
import com.turing.md.adapter.fix.rfs.QuoteLadderAssembler;
import com.turing.md.adapter.fix.rfs.RfsQuoteDecoder;
import com.turing.md.adapter.fix.rfs.RfsStreams;
import com.turing.md.adapter.fix.view.QfjFixView;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.TradeDateTracker;
import com.turing.md.common.forward.ForwardPoints;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.FieldNotFound;
import quickfix.Group;
import quickfix.Message;
import quickfix.SessionID;
import quickfix.UnsupportedMessageType;
import quickfix.field.PartyID;
import quickfix.field.PartyIDSource;
import quickfix.field.PartyRole;

import java.util.List;

/**
 * 360T market data: subscribe per pair, receive one full amount ladder (35=W) per LP stream.
 * Ladders are QUOTE raw events with the LP name; empty or fully indicative ladders withdraw the
 * stream; a session drop withdraws every live stream at once ({@link LpStreams}).
 *
 * <p>Gap recovery doesn't apply: every ladder is a full replacement, so a lost message is healed
 * by the next one (or the quote expires). RptSeq is not tracked.
 *
 * <p>Forwards (TRNGMD-103) are request-for-stream by default: a QuoteRequest per tenor and amount,
 * quotes (35=S) assembled back into one ladder per LP, streams renewed / retried by
 * {@link RfsStreams} and re-requested at the 17:00 New York roll, when every tenor moves to a new
 * date. {@code forwardsVia: MD} uses market data requests like spot instead.
 */
public final class T360Adapter extends PacedFixMdAdapter {

    private static final Logger LOG = LoggerFactory.getLogger(T360Adapter.class);
    private static final int NO_PARTY_IDS = 453;

    private final T360Settings settings;
    private final T360Dialect dialect;
    private final LpStreams streams = new LpStreams();
    private long lastQuietReportNanos;
    private final T360ForwardSettings fwd;
    // RFS state: touched by the FIX thread (quotes) and the timer (actions, expiry), hence the lock
    private final Object rfsLock = new Object();
    private RfsStreams rfs;
    private QuoteLadderAssembler rfsLadders;
    private RfsQuoteDecoder rfsDecoder;
    private TradeDateTracker tradeDates;

    public T360Adapter(VenueConfig config) {
        this(config, Secrets.system());
    }

    public T360Adapter(VenueConfig config, Secrets secrets) {
        super(config, secrets);
        this.settings = T360Settings.from(config);
        this.fwd = T360ForwardSettings.from(config, settings.quoteSizes());
        this.dialect = new T360Dialect(settings, new LpDirectory(settings.lpMap(),
                id -> LOG.warn("{}: ladder from unmapped provider '{}' dropped - add it to lpMap", config.name(), id)));
        if (dialect.directory().passThrough()) {
            LOG.warn("{}: lpMap is empty, provider ids are used as LP names as-is", config.name());
        }
    }

    @Override
    protected BookDecoder.Options decoderOptions() {
        return dialect.decoderOptions();
    }

    @Override
    protected void beforeStart(AdapterContext context) {
        rfs = new RfsStreams(config().name(), fwd.timings());
        rfsLadders = new QuoteLadderAssembler(context.writer());
        rfsDecoder = new RfsQuoteDecoder(rfsLadders, rfs, dialect.lpResolver(), fwd.pointsUnit(),
                symbol -> ForwardPoints.pipDecimals(context.symbols().ccyPair(symbol)), settings.quoteValidityNanos());
        tradeDates = new TradeDateTracker(new TradeDateClock());
        tradeDates.onTime(context.clock().nanos());
    }

    @Override
    public void start(AdapterContext context) {
        super.start(context);
        decoder().decoder().ladderListener((symbol, lp, live, ts) -> {
            synchronized (streams) {
                streams.onLadder(symbol, lp, live, ts);
            }
        });
        LOG.info("{}: sizes [{}], validity {} ms, firm conditions {}", config().name(), settings.quoteSizes(),
                settings.quoteValidityNanos() / 1_000_000, settings.firmConditions());
    }

    @Override
    protected void customiseRequest(Message request, Subscription subscription) {
        if (settings.sizesTag() > 0 && !settings.quoteSizes().isEmpty()) {
            request.setString(settings.sizesTag(), settings.quoteSizes().format());
        }
        if (settings.providersInRequest()) {
            for (String id : dialect.directory().allVenueIds()) {
                Group g = new Group(NO_PARTY_IDS, PartyID.FIELD, new int[] {PartyID.FIELD, PartyIDSource.FIELD, PartyRole.FIELD});
                g.setString(PartyID.FIELD, id);
                g.setChar(PartyIDSource.FIELD, 'D'); // proprietary / custom code
                g.setInt(PartyRole.FIELD, settings.lpRole());
                request.addGroup(g);
            }
        }
    }

    @Override
    protected void subscribeForward(Subscription s) {
        if (fwd.via() == T360ForwardSettings.Via.MD) {
            super.subscribeForward(s);
            return;
        }
        replanForwards();
    }

    @Override
    protected void unsubscribeForward(Subscription s) {
        if (fwd.via() == T360ForwardSettings.Via.MD) {
            super.unsubscribeForward(s);
            return;
        }
        replanForwards();
    }

    /** Desired RFS streams from the current subscription set; requests go out on the next tick. */
    private void replanForwards() {
        synchronized (rfsLock) {
            rfs.desired(ForwardStreamPlan.streams(subscribed().forwards(), fwd.sizes(), p -> context().symbols().venueSymbol(p)));
        }
    }

    @Override
    protected void onOtherMessage(Message message, String msgType) throws FieldNotFound, UnsupportedMessageType {
        if (rfsDecoder != null) {
            synchronized (rfsLock) {
                if (rfsDecoder.onMessage(QfjFixView.of(message), context().clock().nanos())) {
                    return;
                }
            }
        }
        super.onOtherMessage(message, msgType);
    }

    /** Ladders are full replacements: "recovery" is simply waiting for the next one. */
    @Override
    protected synchronized void requestSnapshot(String symbol) {
        LOG.debug("{}: snapshot request for {} ignored, ladders are full refreshes", config().name(), symbol);
    }

    @Override
    public void onLogout(SessionID id) {
        int n;
        synchronized (streams) {
            n = streams.withdrawAll(context().writer(), context().clock().nanos(), "session down");
        }
        if (rfs != null) {
            synchronized (rfsLock) {
                n += rfsLadders.withdrawAll(context().clock().nanos());
                rfs.onSessionLost();
            }
        }
        LOG.warn("{}: session down, withdrew {} LP streams", config().name(), n);
        super.onLogout(id);
    }

    @Override
    protected void onTick(long now) {
        tickForwards(now);
        if (now - lastQuietReportNanos < settings.quietLpNanos()) {
            return;
        }
        lastQuietReportNanos = now;
        List<LpStreams.Stream> quiet;
        synchronized (streams) {
            quiet = streams.quietFor(now, settings.quietLpNanos());
        }
        for (LpStreams.Stream s : quiet) {
            LOG.warn("{}: {} {} silent for {} ms (no withdrawal received)", config().name(), s.symbol(), s.lp(),
                    (now - s.lastNanos()) / 1_000_000);
        }
    }

    private void tickForwards(long now) {
        if (rfs == null || fwd.via() != T360ForwardSettings.Via.RFS) {
            return;
        }
        List<RfsStreams.Action> actions;
        synchronized (rfsLock) {
            if (tradeDates.onTime(now) != 0) {
                LOG.info("{}: trade date roll, re-requesting {} forward streams", config().name(), rfs.size());
                rfs.onRoll();
            }
            rfsLadders.expire(now);
            actions = rfs.due(now);
        }
        for (RfsStreams.Action a : actions) {
            if (a instanceof RfsStreams.Request r) {
                String settlType = TenorCodes.toFixSettlType(TenorCodes.parse(r.key().tenor()));
                sendKeyed("rfs:" + r.reqId(), QuoteRequests.stream(r.reqId(), r.key(), settlType, fwd.timings().lifetimeNanos(), now));
            } else if (a instanceof RfsStreams.Cancel c) {
                sendKeyed("rfs-cancel:" + c.reqId(), QuoteRequests.cancel(c.reqId()));
            }
        }
    }

    @Override
    public AdapterHealth health() {
        int live;
        synchronized (streams) {
            live = streams.liveCount();
        }
        BookDecoder.Stats st = decoder() == null ? null : decoder().decoder().stats();
        String extra = "liveStreams=" + live + (st == null ? "" : " ladders=" + st.ladders() + " withdrawals=" + st.withdrawals()
                + " unknownLp=" + st.unknownLp() + " indicative=" + st.filtered());
        if (rfs != null) {
            synchronized (rfsLock) {
                extra += " rfsStreams=" + rfs.size() + " rfsActive=" + rfs.active() + " rfsRenewals=" + rfs.renewals()
                        + " rfsRetries=" + rfs.retries() + " rfsLadders=" + rfsLadders.ladderCount();
            }
        }
        return healthWith(extra);
    }
}
