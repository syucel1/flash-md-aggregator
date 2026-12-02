package com.turing.md.schema;

import com.turing.md.common.BookAction;
import com.turing.md.common.InstrumentState;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceState;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.schema.raw.RawMdEvent;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoundTripTest {

    private static final int[] ALL_TYPES = {
        MessageTypes.RAW_MD_EVENT, MessageTypes.RAW_SESSION_EVENT,
        MessageTypes.BOOK_SNAPSHOT, MessageTypes.BOOK_DELTA, MessageTypes.QUOTE_LADDER, MessageTypes.QUOTE_CANCEL,
        MessageTypes.SOURCE_STATUS, MessageTypes.INSTRUMENT_STATUS, MessageTypes.TRADE_PRINT, MessageTypes.HEARTBEAT,
        MessageTypes.AGG_BOOK_UPDATE, MessageTypes.AGG_BOOK_SNAPSHOT, MessageTypes.AGG_VIEWS, MessageTypes.TRADE_DATE_ROLL,
    };

    @Test
    void everyTypeSurvivesEncodeDecodeEncode() {
        for (int type : ALL_TYPES) {
            MdMessage original = MessagePool.newInstance(type);
            Fixtures.fill(original);
            byte[] first = encode(original);

            MdMessage copy = MessagePool.newInstance(type);
            copy.decode(ByteArrayBuffer.wrap(first));
            byte[] second = encode(copy);

            assertArrayEquals(first, second, MessageTypes.name(type));
            assertTrue(first.length > 1, MessageTypes.name(type) + " encodes to something");
        }
    }

    @Test
    void decodedFieldsMatch() {
        BookSnapshot s = (BookSnapshot) roundTrip(MessageTypes.BOOK_SNAPSHOT);
        assertEquals(Fixtures.EURUSD_SPOT, s.header().instrument());
        assertEquals(1001, s.header().venueSeq());
        assertTrue(s.header().hasFlag(EventFlags.LAST_IN_BATCH));
        assertTrue(LiquidityAttrs.isFullAmount(s.header().attrs()));
        assertEquals(2, s.bids().count());
        assertEquals(3, s.asks().count());
        assertEquals(993, s.asks().entryId(2));
        assertEquals(1_053_110, s.bids().price(1));

        BookDelta d = (BookDelta) roundTrip(MessageTypes.BOOK_DELTA);
        assertEquals(BookAction.CHANGE, d.action());
        assertEquals(Side.ASK, d.side());
        assertEquals(4_000_000, d.qty());

        QuoteLadder q = (QuoteLadder) roundTrip(MessageTypes.QUOTE_LADDER);
        assertEquals(3, q.asks().count());
        assertEquals(10_000_000, q.asks().maxSize());
        assertEquals(1_053_180, q.asks().price(2));
        assertEquals("1M", q.tenorCode().toString());
        assertEquals(1_051_900, q.spotRef());
        assertEquals(1_250, q.askPoints());

        SourceStatus st = (SourceStatus) roundTrip(MessageTypes.SOURCE_STATUS);
        assertEquals(SourceState.RECOVERING, st.state());
        assertEquals("gap 105 after 103", st.reason().toString());

        RawMdEvent r = (RawMdEvent) roundTrip(MessageTypes.RAW_MD_EVENT);
        assertEquals("EUR/USD", r.symbol().toString());
        assertEquals("BankA", r.lpName().toString());
        assertEquals(2, r.entryCount());
        assertEquals(-5, r.priceExponent(1));
        assertEquals(15, r.sizeMantissa(1));
        assertEquals(1_796_216_001_000_000_000L, r.expiryNs());
        assertTrue(r.isPoints());
        assertTrue(r.hasSpotRef());
        assertEquals(105190, r.spotRefMantissa());
        assertEquals(-5, r.spotRefExponent());

        AggBookUpdate a = (AggBookUpdate) roundTrip(MessageTypes.AGG_BOOK_UPDATE);
        assertEquals(1, a.bids().levelCount());
        assertEquals(2, a.bids().contribCount(0));
        assertEquals(1_000_000, a.bids().cQty(1));
        assertEquals(2, a.asks().levelCount());
        assertEquals(0, a.asks().contribCount(1));
        assertEquals(0, a.asks().rawQty(1));
        assertEquals(5000, a.shardSeq());
    }

    @Test
    void viewsRoundTripAndContentComparison() {
        AggViews v = (AggViews) roundTrip(MessageTypes.AGG_VIEWS);
        assertEquals(2, v.bandCount());
        assertEquals(50_000_000, v.bandSize(1));
        assertEquals(1_053_131, v.sweepVwap(0, 1));
        assertEquals(Prices.NULL, v.sweepVwap(1, 1));
        assertEquals(21_000_000, v.sweepFilled(1, 1));
        assertEquals(SourceIds.of(3, 1), v.faSource2(0, 1));
        assertEquals(Prices.NULL, v.faPrice(0, 0), "unset side stays unknown");
        assertEquals(2, v.allocationCount());
        assertEquals(10_000_000, v.allocQty(1));
        assertTrue(v.isSnapshot());

        AggViews same = new AggViews();
        same.copyFrom(v);
        same.header(1, 78, 5001, v.instrument(), 99, 0);
        assertTrue(same.sameContentAs(v), "sequence / time / flags don't count");
        same.combined(0, 1, 1_053_131, 1_053_131, 1_000_000);
        assertTrue(!same.sameContentAs(v));
    }

    @Test
    void readersSkipFieldsAddedByNewerWriters() {
        BookDelta d = new BookDelta();
        Fixtures.fill(d);
        ByteArrayBuffer buf = new ByteArrayBuffer();
        d.encode(buf);
        // a v2 writer appended two fields we don't know about
        buf.writeLong(0xCAFEBABEL);
        buf.writeInt(7);

        BookDelta read = new BookDelta();
        read.decode(buf);
        assertEquals(0, buf.remaining());
        assertEquals(1_053_130, read.price());
        assertEquals(InstrumentState.OPEN.code(), 0, "sanity");
    }

    @Test
    void rawEventV1WithoutExpiryStillReads() {
        RawMdEvent v2 = new RawMdEvent();
        Fixtures.fill(v2);
        ByteArrayBuffer b = new ByteArrayBuffer();
        v2.encode(b);
        byte[] bytes = b.toByteArray();
        // what a v1 writer produced: version byte 1, no trailing expiry (8) and no v3 forward fields (11)
        byte[] v1 = Arrays.copyOf(bytes, bytes.length - 8 - 11);
        v1[0] = 1;
        RawMdEvent read = new RawMdEvent();
        read.decode(ByteArrayBuffer.wrap(v1));
        assertEquals(0, read.expiryNs());
        assertEquals("EUR/USD", read.symbol().toString());
        assertTrue(!read.isPoints() && !read.hasSpotRef());
    }

    @Test
    void rawEventV2ReadsAsOutrightWithoutSpotRef() {
        RawMdEvent v3 = new RawMdEvent();
        Fixtures.fill(v3);
        ByteArrayBuffer b = new ByteArrayBuffer();
        v3.encode(b);
        byte[] bytes = b.toByteArray();
        byte[] v2 = Arrays.copyOf(bytes, bytes.length - 11);
        v2[0] = 2;
        RawMdEvent read = new RawMdEvent();
        read.decode(ByteArrayBuffer.wrap(v2));
        assertEquals(1_796_216_001_000_000_000L, read.expiryNs());
        assertEquals(RawMdEvent.PRICE_OUTRIGHT, read.priceKind());
        assertTrue(!read.hasSpotRef());
    }

    @Test
    void quoteLadderV1HasNoForwardAttributes() {
        QuoteLadder v2 = new QuoteLadder();
        Fixtures.fill(v2);
        ByteArrayBuffer b = new ByteArrayBuffer();
        v2.encode(b);
        byte[] bytes = b.toByteArray();
        // v2 appended: tenorCode "1M" (u16 length + 2 chars) and three longs
        byte[] v1 = Arrays.copyOf(bytes, bytes.length - (2 + 2) - 3 * 8);
        v1[0] = 1;
        QuoteLadder read = new QuoteLadder();
        read.decode(ByteArrayBuffer.wrap(v1));
        assertEquals(3, read.asks().count());
        assertEquals(0, read.tenorCode().length());
        assertEquals(Prices.NULL, read.spotRef());
        assertEquals(Prices.NULL, read.bidPoints());
    }

    @Test
    void resetClearsEverything() {
        for (int type : ALL_TYPES) {
            MdMessage a = MessagePool.newInstance(type);
            Fixtures.fill(a);
            a.reset();
            assertArrayEquals(encode(MessagePool.newInstance(type)), encode(a), MessageTypes.name(type) + " after reset");
        }
    }

    private static MdMessage roundTrip(int type) {
        MdMessage m = MessagePool.newInstance(type);
        Fixtures.fill(m);
        MdMessage copy = MessagePool.newInstance(type);
        copy.decode(ByteArrayBuffer.wrap(encode(m)));
        return copy;
    }

    private static byte[] encode(MdMessage m) {
        ByteArrayBuffer b = new ByteArrayBuffer();
        m.encode(b);
        return b.toByteArray();
    }
}
