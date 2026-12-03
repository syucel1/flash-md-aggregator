package com.turing.md.adapter.fix;

import com.turing.md.adapter.AdapterContext;
import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.Secrets;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.pacing.RequestPacer;
import com.turing.md.adapter.fix.pacing.RequestThrottle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.FieldNotFound;
import quickfix.Message;
import quickfix.SessionID;
import quickfix.field.MDReqID;
import quickfix.field.MsgType;
import quickfix.field.Password;
import quickfix.field.ResetSeqNumFlag;
import quickfix.field.SubscriptionRequestType;
import quickfix.field.Username;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * FIX market data adapter for real venues (as opposed to the simulator):
 * <ul>
 *   <li>Logon with Username (553) / Password (554) resolved through {@link Secrets}, optional ResetSeqNumFlag</li>
 *   <li>Every outbound application message goes through a {@link RequestPacer}: token bucket rate,
 *       coalesced per MDReqID + SubscriptionRequestType (or an explicit key, see {@link #sendKeyed})</li>
 *   <li>A timer thread drains the pacer and calls {@link #onTick} for venue housekeeping</li>
 * </ul>
 * Venue properties used: {@code requestsPerSecond} (20), {@code requestBurst} (10),
 * {@code pacerCapacity} (1024), {@code resetSeqNumOnLogon} (true), {@code username[Ref]}, {@code password[Ref]}.
 */
public abstract class PacedFixMdAdapter extends AbstractFixMdAdapter {

    private static final Logger LOG = LoggerFactory.getLogger(PacedFixMdAdapter.class);
    private static final long TICK_MILLIS = 50;

    private final Secrets secrets;
    private RequestPacer<Message> pacer;
    private ScheduledExecutorService timer;

    protected PacedFixMdAdapter(VenueConfig config, Secrets secrets) {
        super(config);
        this.secrets = secrets;
    }

    @Override
    public void start(AdapterContext context) {
        VenueConfig c = config();
        pacer = new RequestPacer<>(new RequestThrottle(Double.parseDouble(c.property("requestsPerSecond", "20")),
                c.intProperty("requestBurst", 10), context.clock().nanos()), c.intProperty("pacerCapacity", 1024));
        beforeStart(context);
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "fix-timer-" + c.name());
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(this::tick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
        super.start(context);
    }

    /** Set up venue state that the FIX callbacks need, before the session can start. */
    protected void beforeStart(AdapterContext context) {
        // hook
    }

    /** Timer callback (adapter timer thread), only while logged on. */
    protected void onTick(long now) {
        // hook
    }

    @Override
    protected void send(Message msg) {
        String key;
        try {
            key = msg.getString(MDReqID.FIELD) + ":" + msg.getChar(SubscriptionRequestType.FIELD);
        } catch (FieldNotFound e) {
            key = "other:" + System.identityHashCode(msg);
        }
        sendKeyed(key, msg);
    }

    /** Queue with an explicit coalescing key: a later message with the same key replaces a queued one. */
    protected void sendKeyed(String key, Message msg) {
        if (!pacer.offer(key, msg)) {
            LOG.error("{}: request queue full ({}), dropped {}", config().name(), pacer.pending(), key);
        }
    }

    private void tick() {
        try {
            if (sessionId() == null) {
                return;
            }
            long now = context().clock().nanos();
            pacer.drain(now, super::send);
            onTick(now);
        } catch (RuntimeException e) {
            LOG.error("{}: timer tick failed", config().name(), e);
        }
    }

    @Override
    public void toAdmin(Message message, SessionID id) {
        try {
            if (MsgType.LOGON.equals(message.getHeader().getString(MsgType.FIELD))) {
                String usr = secrets.resolve(config(), "username").orElse(null);
                String pwd = secrets.resolve(config(), "password").orElse(null);
                if (usr != null) {
                    message.setField(new Username(usr));
                }
                if (pwd != null) {
                    message.setField(new Password(pwd));
                }
                if (config().boolProperty("resetSeqNumOnLogon", true)) {
                    message.setField(new ResetSeqNumFlag(true));
                }
                LOG.info("{}: logon as {} password {}", config().name(), usr, Secrets.mask(pwd));
            }
        } catch (FieldNotFound e) {
            // admin message without MsgType: nothing to add to
        }
    }

    @Override
    public void onLogout(SessionID id) {
        int dropped = pacer.clear();
        if (dropped > 0) {
            LOG.info("{}: {} queued requests dropped on logout", config().name(), dropped);
        }
        super.onLogout(id);
    }

    protected int pendingRequests() {
        return pacer == null ? 0 : pacer.pending();
    }

    /** Health with extra detail appended. */
    protected AdapterHealth healthWith(String extra) {
        AdapterHealth h = super.health();
        return new AdapterHealth(h.state(), h.lastMessageNanos(), h.messages(), h.gaps(), h.recoveries(),
                h.detail() + " pending=" + pendingRequests() + (extra.isEmpty() ? "" : " " + extra));
    }

    @Override
    public void close() {
        if (timer != null) {
            timer.shutdownNow();
        }
        super.close();
    }
}
