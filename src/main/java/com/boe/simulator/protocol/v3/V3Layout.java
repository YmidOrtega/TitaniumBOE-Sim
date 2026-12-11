package com.boe.simulator.protocol.v3;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class V3Layout {

    public static final int HEADER_SIZE = 12;

    public record Slot(V3Field field, int offset, int length) {}

    public enum Direction { MEMBER_TO_CBOE, CBOE_TO_MEMBER }

    private final String name;
    private final int messageType;
    private final Direction direction;
    private final boolean sequenced;
    private final List<Slot> fields;
    private final Map<V3Field, Slot> byField = new EnumMap<>(V3Field.class);
    private final int fixedSize;
    private final V3Field groupCount;
    private final List<Slot> group;
    private final Map<V3Field, Slot> groupByField = new EnumMap<>(V3Field.class);
    private final int groupSize;

    private V3Layout(Builder b) {
        this.name = b.name;
        this.messageType = b.messageType;
        this.direction = b.direction;
        this.sequenced = b.sequenced;
        this.fields = List.copyOf(b.fields);
        this.fixedSize = b.offset;
        this.groupCount = b.groupCount;
        this.group = List.copyOf(b.group);
        this.groupSize = b.groupOffset;
        index(fields, byField);
        index(group, groupByField);
        if (groupCount != null && !byField.containsKey(groupCount))
            throw new IllegalStateException(name + ": group count " + groupCount.specName() + " is not a field");
    }

    private void index(List<Slot> slots, Map<V3Field, Slot> into) {
        for (Slot slot : slots) {
            if (slot.field() == V3Field.RESERVED) continue;
            if (into.put(slot.field(), slot) != null) throw new IllegalStateException(name + ": duplicate " + slot.field().specName());
            int size = sizeOf(slot.field().type());
            if (size != 0 && size != slot.length() && !(slot.field().type() == V3Type.PRICE && slot.length() == 4))
                throw new IllegalStateException(name + ": " + slot.field().specName() + " cannot be " + slot.length() + " bytes");
        }
    }

    private static int sizeOf(V3Type type) {
        return switch (type) {
            case PRICE, DATE_TIME -> 8;
            case DATE -> 4;
            default -> 0;
        };
    }

    static Builder builder(String name, int messageType, Direction direction, boolean sequenced) {
        return new Builder(name, messageType, direction, sequenced);
    }

    public String name() { return name; }
    public int messageType() { return messageType; }
    public Direction direction() { return direction; }
    public boolean isSequenced() { return sequenced; }
    public int fixedSize() { return fixedSize; }
    public List<Slot> fields() { return fields; }
    public V3Field groupCount() { return groupCount; }
    public List<Slot> group() { return group; }
    public int groupSize() { return groupSize; }
    public int sizeWith(int groupEntries) { return fixedSize + groupEntries * groupSize; }

    public boolean has(V3Field field) {
        return byField.containsKey(field);
    }

    public int lengthOf(V3Field field) {
        return slot(field).length();
    }

    Slot slot(V3Field field) {
        Slot slot = byField.get(field);
        if (slot == null) throw new IllegalArgumentException(name + " has no " + field.specName());
        return slot;
    }

    Slot groupSlot(V3Field field) {
        Slot slot = groupByField.get(field);
        if (slot == null) throw new IllegalArgumentException(name + " has no repeating " + field.specName());
        return slot;
    }

    @Override
    public String toString() {
        return name + " (0x" + String.format("%04X", messageType) + ")";
    }

    static final class Builder {
        private final String name;
        private final int messageType;
        private final Direction direction;
        private final boolean sequenced;
        private final List<Slot> fields = new ArrayList<>();
        private final List<Slot> group = new ArrayList<>();
        private int offset = HEADER_SIZE;
        private int groupOffset;
        private V3Field groupCount;

        private Builder(String name, int messageType, Direction direction, boolean sequenced) {
            this.name = name;
            this.messageType = messageType;
            this.direction = direction;
            this.sequenced = sequenced;
        }

        Builder field(V3Field field, int length) {
            if (groupCount == null) {
                fields.add(new Slot(field, offset, length));
                offset += length;
            } else {
                group.add(new Slot(field, groupOffset, length));
                groupOffset += length;
            }
            return this;
        }

        // Fields added after this one repeat as many times as the count field says
        Builder group(V3Field count) {
            groupCount = count;
            return this;
        }

        V3Layout build() {
            return new V3Layout(this);
        }
    }
}
