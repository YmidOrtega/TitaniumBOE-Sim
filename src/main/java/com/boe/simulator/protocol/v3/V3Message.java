package com.boe.simulator.protocol.v3;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import com.boe.simulator.protocol.v3.V3Layout.Slot;

public final class V3Message {

    public static final int START_OF_MESSAGE = 0xE3B0; // B0 E3, little endian

    private static final int LENGTH_OFFSET = 2;
    private static final int TYPE_OFFSET = 4;
    private static final int UNIT_OFFSET = 6;
    private static final int SEQUENCE_OFFSET = 8;
    private static final int PRICE_SCALE = 4;

    private final V3Layout layout;
    private final ByteBuffer buf;

    private V3Message(V3Layout layout, byte[] bytes) {
        this.layout = layout;
        this.buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    public static V3Message create(V3Layout layout) {
        return create(layout, 0);
    }

    public static V3Message create(V3Layout layout, int groupEntries) {
        V3Message message = new V3Message(layout, new byte[layout.sizeWith(groupEntries)]);
        message.buf.putShort(0, (short) START_OF_MESSAGE);
        message.buf.putShort(LENGTH_OFFSET, (short) (message.buf.capacity() - 2)); // excludes StartOfMessage
        message.buf.putShort(TYPE_OFFSET, (short) layout.messageType());
        if (layout.groupCount() != null) message.binary(layout.groupCount(), groupEntries);
        return message;
    }

    static V3Message wrap(V3Layout layout, byte[] bytes) {
        return new V3Message(layout, bytes);
    }

    public V3Layout layout() { return layout; }
    public byte[] toBytes() { return buf.array().clone(); }

    public int matchingUnit() { return buf.get(UNIT_OFFSET) & 0xFF; }
    public V3Message matchingUnit(int unit) { buf.put(UNIT_OFFSET, (byte) unit); return this; }

    public int sequenceNumber() { return buf.getInt(SEQUENCE_OFFSET); }
    public V3Message sequenceNumber(int sequence) { buf.putInt(SEQUENCE_OFFSET, sequence); return this; }

    public int groupEntries() {
        return layout.groupCount() == null ? 0 : (int) binary(layout.groupCount());
    }

    // ── fixed fields ─────────────────────────────────────────────────────────

    public String text(V3Field field) { return readText(layout.slot(field), 0); }
    public long binary(V3Field field) { return readBinary(layout.slot(field), 0); }
    public BigDecimal price(V3Field field) { return readPrice(layout.slot(field), 0); }
    public byte character(V3Field field) { return buf.get(layout.slot(field).offset()); }

    public V3Message text(V3Field field, String value) { writeText(layout.slot(field), 0, value); return this; }
    public V3Message binary(V3Field field, long value) { writeBinary(layout.slot(field), 0, value); return this; }
    public V3Message price(V3Field field, BigDecimal value) { writePrice(layout.slot(field), 0, value); return this; }
    public V3Message character(V3Field field, byte value) { buf.put(layout.slot(field).offset(), value); return this; }

    // ── repeating group ──────────────────────────────────────────────────────

    public String text(int entry, V3Field field) { return readText(layout.groupSlot(field), groupBase(entry)); }
    public long binary(int entry, V3Field field) { return readBinary(layout.groupSlot(field), groupBase(entry)); }
    public BigDecimal price(int entry, V3Field field) { return readPrice(layout.groupSlot(field), groupBase(entry)); }

    public V3Message text(int entry, V3Field field, String value) { writeText(layout.groupSlot(field), groupBase(entry), value); return this; }
    public V3Message binary(int entry, V3Field field, long value) { writeBinary(layout.groupSlot(field), groupBase(entry), value); return this; }
    public V3Message price(int entry, V3Field field, BigDecimal value) { writePrice(layout.groupSlot(field), groupBase(entry), value); return this; }

    private int groupBase(int entry) {
        if (entry < 0 || entry >= groupEntries()) throw new IndexOutOfBoundsException(layout.name() + " group entry " + entry);
        return layout.fixedSize() + entry * layout.groupSize();
    }

    /** The first field whose bytes break its data type (p.13), or null when every field is valid. */
    public V3Field invalidField() {
        for (Slot slot : layout.fields()) if (!valid(slot, 0)) return slot.field();
        for (int i = 0; i < groupEntries(); i++) {
            for (Slot slot : layout.group()) if (!valid(slot, groupBase(i))) return slot.field();
        }
        return null;
    }

    private boolean valid(Slot slot, int base) {
        V3Type type = slot.field().type();
        int start = base + slot.offset();
        boolean padding = false;
        for (int i = start; i < start + slot.length(); i++) {
            byte b = buf.get(i);
            if (type == V3Type.RESERVED) {
                if (layout.direction() == V3Layout.Direction.MEMBER_TO_CBOE && b != 0) return false;
                continue;
            }
            if (!type.accepts(b)) return false;
            if (type == V3Type.ALPHA || type == V3Type.ALPHANUMERIC || type == V3Type.TEXT) {
                if (b == 0) padding = true;
                else if (padding) return false; // NUL only on the right
            }
        }
        return true;
    }

    // ── codecs ───────────────────────────────────────────────────────────────

    private String readText(Slot slot, int base) {
        int start = base + slot.offset();
        int end = start;
        while (end < start + slot.length() && buf.get(end) != 0) end++;
        return new String(buf.array(), start, end - start, StandardCharsets.US_ASCII);
    }

    private void writeText(Slot slot, int base, String value) {
        byte[] ascii = value == null ? new byte[0] : value.getBytes(StandardCharsets.US_ASCII);
        if (ascii.length > slot.length())
            throw new IllegalArgumentException(slot.field().specName() + " is " + slot.length() + " bytes: " + value);
        int start = base + slot.offset();
        Arrays.fill(buf.array(), start, start + slot.length(), (byte) 0);
        System.arraycopy(ascii, 0, buf.array(), start, ascii.length);
    }

    private long readBinary(Slot slot, int base) {
        int at = base + slot.offset();
        long value = 0;
        for (int i = slot.length() - 1; i >= 0; i--) value = (value << 8) | (buf.get(at + i) & 0xFF); // little endian
        return value;
    }

    private void writeBinary(Slot slot, int base, long value) {
        int at = base + slot.offset();
        for (int i = 0; i < slot.length(); i++) buf.put(at + i, (byte) (value >>> (8 * i)));
    }

    private BigDecimal readPrice(Slot slot, int base) {
        int at = base + slot.offset();
        long raw = slot.length() == 4 ? buf.getInt(at) : buf.getLong(at);
        return BigDecimal.valueOf(raw, PRICE_SCALE);
    }

    private void writePrice(Slot slot, int base, BigDecimal value) {
        long raw = value == null ? 0 : value.setScale(PRICE_SCALE, RoundingMode.UNNECESSARY).unscaledValue().longValueExact();
        int at = base + slot.offset();
        if (slot.length() == 4) buf.putInt(at, Math.toIntExact(raw));
        else buf.putLong(at, raw);
    }

    @Override
    public String toString() {
        return layout.name() + "{unit=" + matchingUnit() + ", seq=" + Integer.toUnsignedString(sequenceNumber()) + '}';
    }
}
