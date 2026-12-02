package com.turing.md.adapter.fix.view;

import quickfix.FieldMap;
import quickfix.FieldNotFound;
import quickfix.Group;
import quickfix.Message;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** {@link FixView} over a QuickFIX/J message or group. Thin, no copying. */
public final class QfjFixView implements FixView {

    private final FieldMap map;
    private final Message message;

    private QfjFixView(FieldMap map, Message message) {
        this.map = map;
        this.message = message;
    }

    public static QfjFixView of(Message m) {
        return new QfjFixView(m, m);
    }

    @Override
    public String msgType() {
        if (message == null) {
            return "";
        }
        try {
            return message.getHeader().getString(35);
        } catch (FieldNotFound e) {
            return "";
        }
    }

    @Override
    public boolean isSet(int tag) {
        return map.isSetField(tag);
    }

    @Override
    public String getString(int tag) {
        try {
            return map.getString(tag);
        } catch (FieldNotFound e) {
            throw new FixFieldMissing(tag);
        }
    }

    @Override
    public int msgSeqNum() {
        if (message == null) {
            return 0;
        }
        try {
            return message.getHeader().getInt(34);
        } catch (FieldNotFound e) {
            return 0;
        }
    }

    @Override
    public long sendingTimeNanos() {
        if (message == null) {
            return 0;
        }
        try {
            LocalDateTime t = message.getHeader().getUtcTimeStamp(52);
            return t.toEpochSecond(ZoneOffset.UTC) * 1_000_000_000L + t.getNano();
        } catch (FieldNotFound e) {
            return 0;
        }
    }

    @Override
    public int groupCount(int countTag) {
        List<Group> g = map.getGroups(countTag);
        return g == null ? 0 : g.size();
    }

    @Override
    public FixView group(int countTag, int index) {
        List<Group> g = map.getGroups(countTag);
        if (g == null || index >= g.size()) {
            throw new FixFieldMissing(countTag, "no group instance " + index);
        }
        return new QfjFixView(g.get(index), null);
    }
}
