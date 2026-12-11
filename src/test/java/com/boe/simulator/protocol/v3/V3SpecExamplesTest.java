package com.boe.simulator.protocol.v3;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.boe.simulator.protocol.v3.V3Layout.Direction;

/** Every message example of the BOEv3 specification v1.1.30 (session pp.33-38, Appendix A pp.123-160). */
class V3SpecExamplesTest {

    static Stream<Arguments> examples() {
        return Stream.of(
            Arguments.of(LOGIN_REQUEST, 33,
                    "B0 E3 23 00 01 00 00 00 00 00 00 00 54 45 53 54 30 30 30 31 54 45 53 54 "
                    + "49 4E 47 00 00 00 46 01 02 3F 15 00 00"),
            Arguments.of(LOGOUT_REQUEST, 34,
                    "B0 E3 0A 00 02 00 00 00 00 00 00 00"),
            Arguments.of(CLIENT_HEARTBEAT, 34,
                    "B0 E3 0A 00 03 00 00 00 00 00 00 00"),
            Arguments.of(LOGIN_RESPONSE, 36,
                    "B0 E3 51 00 F5 01 00 00 00 00 00 00 41 54 45 53 54 49 4E 47 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 01 00 00 00 01 02 3F 15 00 00"),
            Arguments.of(REPLAY_COMPLETE, 36,
                    "B0 E3 0A 00 F6 01 00 00 00 00 00 00"),
            Arguments.of(LOGOUT_RESPONSE, 37,
                    "B0 E3 47 00 F7 01 00 00 00 00 00 00 55 54 45 53 54 49 4E 47 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00"),
            Arguments.of(SERVER_HEARTBEAT, 38,
                    "B0 E3 0A 00 F8 01 00 00 00 00 00 00"),
            Arguments.of(NEW_ORDER, 123,
                    "b0 e3 cb 00 d1 07 00 00 b0 01 00 00 5a 5a 2d 34 33 32 31 20 61 62 63 64 "
                    + "00 00 00 00 00 00 00 00 32 dc 05 00 00 00 00 00 00 00 00 00 00 58 86 03 "
                    + "00 00 00 00 00 00 32 36 00 00 00 00 00 00 00 00 34 33 32 31 00 00 00 00 "
                    + "41 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 28 18 14 cf 13 84 32 17 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 12 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(NEW_ORDER_SHORT, 124,
                    "b0 e3 7f 00 d2 07 00 00 b1 01 00 00 5a 5a 2d 34 33 32 31 20 61 62 63 64 "
                    + "00 00 00 00 00 00 00 00 32 dc 05 00 00 00 00 00 00 00 00 00 00 58 86 03 "
                    + "00 00 00 00 00 00 32 36 00 00 00 00 00 00 00 00 34 33 32 31 00 00 00 00 "
                    + "41 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 12 "
                    + "00 00 00 00 00 00 00 00 00"),
            Arguments.of(CANCEL_ORDER, 134,
                    "b0 e3 28 00 da 07 00 00 b7 01 00 00 5a 5a 2d 34 33 32 32 20 61 61 61 61 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(MODIFY_ORDER, 134,
                    "b0 e3 7f 00 db 07 00 00 b8 01 00 00 5a 5a 2d 34 33 32 31 20 61 62 63 64 "
                    + "00 00 00 00 00 00 00 00 5a 5a 2d 34 33 32 32 20 61 61 61 61 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 dc 05 00 00 58 86 03 00 00 00 00 00 "
                    + "32 00 00 00 00 00 00 00 00 00 00 00 00 59 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00"),
            Arguments.of(QUOTE_UPDATE, 135,
                    "b0 e3 72 00 dc 07 00 00 b9 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 12 00 00 00 00 00 00 00 00 00 50 00 00 00 00 02 "
                    + "00 00 00 00 00 00 32 00 58 86 03 00 00 00 00 00 dc 05 00 00 00 00 00 00 "
                    + "00 00 00 00 32 00 58 86 03 00 00 00 00 00 dc 05 00 00 00 00"),
            Arguments.of(QUOTE_UPDATE_SHORT, 136,
                    "b0 e3 52 00 dd 07 00 00 ba 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 12 00 00 00 00 00 00 00 00 00 50 00 "
                    + "00 00 00 02 00 00 00 00 00 00 32 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 32 00 00 00 00 00 00 00 00 00"),
            Arguments.of(RESET_RISK, 139,
                    "b0 e3 31 00 de 07 00 00 bb 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 12 "
                    + "00 00 00"),
            Arguments.of(MASS_CANCEL_ORDER, 139,
                    "b0 e3 3e 00 df 07 00 00 bc 01 00 00 6d 61 73 73 63 78 6c 2d 35 35 34 34 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(PURGE_ORDERS, 140,
                    "b0 e3 44 00 e5 07 00 00 bd 01 00 00 6d 61 73 73 63 78 6c 2d 35 35 34 34 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 02 12 00 1e 01"),
            Arguments.of(ORDER_ACKNOWLEDGEMENT, 142,
                    "b0 e3 67 00 c5 09 01 00 f1 fb 09 00 00 00 28 a8 4a 1c 88 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 3d 07 7a 13 ee 0e "
                    + "34 02 32 58 86 03 00 00 00 00 00 34 33 32 31 00 00 00 00 00 00 00 00 f4 "
                    + "01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 41 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00"),
            Arguments.of(ORDER_REJECTED, 144,
                    "b0 e3 6d 00 c7 09 00 00 00 00 00 00 00 00 28 3c 80 93 88 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 41 45 78 61 6d 70 6c 65 20 74 65 78 74 20 66 69 65 6c 64 2e 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(ORDER_MODIFIED, 147,
                    "b0 e3 92 00 cb 09 01 00 f4 fb 09 00 00 00 28 64 eb 81 89 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 5a 5a 2d 34 33 32 "
                    + "32 20 61 61 61 61 00 00 00 00 00 00 00 00 3d 07 7a 13 ee 0e 34 02 00 00 "
                    + "00 00 00 00 00 00 34 33 32 31 00 00 00 00 dc 05 00 00 58 86 03 00 00 00 "
                    + "00 00 32 00 00 00 00 00 00 00 00 00 00 00 00 f4 01 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 41 e6 9c 83 13 ee 0e 34 02 00 00 00 00 "
                    + "00 00 00 00"),
            Arguments.of(MODIFY_REJECTED, 147,
                    "b0 e3 81 00 cc 09 00 00 00 00 00 00 00 00 28 2e 86 bd 89 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 5a 5a 2d 34 33 32 32 20 61 61 61 61 00 00 00 00 00 00 00 00 41 45 "
                    + "78 61 6d 70 6c 65 20 74 65 78 74 20 66 69 65 6c 64 2e 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(ORDER_RESTATED, 148,
                    "b0 e3 76 00 cd 09 01 00 f5 fb 09 00 00 00 28 f8 20 f9 89 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 3d 07 7a 13 ee 0e "
                    + "34 02 00 00 00 00 00 00 00 00 34 33 32 31 00 00 00 00 00 dc 05 00 00 58 "
                    + "86 03 00 00 00 00 00 f4 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 41 e6 9c 83 13 ee 0e 34 02 20 03 00 00 40 8a 03 00 00 00 00 00"),
            Arguments.of(CARRIED_RESTATEMENT, 149,
                    "b0 e3 fa 00 ce 09 01 00 f6 fb 09 00 00 00 28 c2 bb 34 8a 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 3d 07 7a 13 ee 0e "
                    + "34 02 32 58 86 03 00 00 00 00 00 00 32 36 00 00 00 00 34 33 32 31 00 00 "
                    + "00 00 41 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 dc 05 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 f4 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 28 fc 1f 23 16 84 32 17 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(DONE_FOR_DAY, 150,
                    "b0 e3 38 00 cf 09 01 00 f7 fb 09 00 00 00 28 8c 56 70 8a 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 34 33 32 31 00 00 00 00"),
            Arguments.of(ORDER_CANCELLED, 151,
                    "b0 e3 42 00 d0 09 01 00 f8 fb 09 00 00 00 28 56 f1 ab 8a 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 41 00 00 00 00 00 "
                    + "00 00 00 00 34 33 32 31 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(CANCEL_REJECTED, 152,
                    "b0 e3 6d 00 d2 09 00 00 00 00 00 00 00 00 28 ea 26 23 8b 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 41 45 78 61 6d 70 6c 65 20 74 65 78 74 20 66 69 65 6c 64 2e 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(ORDER_EXECUTION, 152,
                    "b0 e3 7e 00 d3 09 01 00 fa fb 09 00 00 00 28 b4 c1 5e 8b 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 79 57 de 3e 12 00 "
                    + "00 00 20 03 00 00 40 8a 03 00 00 00 00 00 f4 01 00 00 41 00 00 00 00 00 "
                    + "32 34 33 32 31 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00"),
            Arguments.of(TRADE_CANCEL_CORRECT, 154,
                    "b0 e3 84 00 d4 09 01 00 fb fb 09 00 00 00 28 7e 5c 9a 8b 83 32 17 5a 5a "
                    + "2d 34 33 32 31 20 61 62 63 64 00 00 00 00 00 00 00 00 3d 07 7a 13 ee 0e "
                    + "34 02 79 57 de 3e 12 00 00 00 32 41 00 00 00 00 00 00 00 00 00 20 03 00 "
                    + "00 40 8a 03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 34 33 32 31 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 41 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(QUOTE_UPDATE_REJECTED, 156,
                    "b0 e3 25 00 d6 09 00 00 00 00 00 00 00 00 28 12 92 11 8c 83 32 17 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(RESET_RISK_ACKNOWLEDGEMENT, 158,
                    "b0 e3 25 00 da 09 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"),
            Arguments.of(MASS_CANCEL_ACKNOWLEDGEMENT, 158,
                    "b0 e3 34 00 db 09 00 00 00 00 00 00 00 00 28 3a fd ff 8c 83 32 17 6d 61 "
                    + "73 73 63 78 6c 2d 35 35 34 34 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00"),
            Arguments.of(MASS_CANCEL_REJECTED, 159,
                    "b0 e3 65 00 dc 09 00 00 00 00 00 00 00 00 28 04 98 3b 8d 83 32 17 6d 61 "
                    + "73 73 63 78 6c 2d 35 35 34 34 00 00 00 00 00 00 00 00 00 45 78 61 6d 70 "
                    + "6c 65 20 74 65 78 74 20 66 69 65 6c 64 2e 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00"),
            Arguments.of(PURGE_ACKNOWLEDGEMENT, 159,
                    "b0 e3 35 00 dd 09 00 00 00 00 00 00 00 00 28 ce 32 77 8d 83 32 17 6d 61 "
                    + "73 73 63 78 6c 2d 35 35 34 34 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00"),
            Arguments.of(PURGE_REJECTED, 160,
                    "b0 e3 65 00 de 09 00 00 00 00 00 00 00 00 28 98 cd b2 8d 83 32 17 6d 61 "
                    + "73 73 63 78 6c 2d 35 35 34 34 00 00 00 00 00 00 00 00 41 45 78 61 6d 70 "
                    + "6c 65 20 74 65 78 74 20 66 69 65 6c 64 2e 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00"),
            Arguments.of(PURGE_NOTIFICATION, 160,
                    "b0 e3 38 00 df 09 00 00 00 00 00 00 00 00 28 62 68 ee 8d 83 32 17 6d 61 "
                    + "73 73 63 78 6c 2d 35 35 34 34 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
                    + "00 00 00 00 00 00 00 00 00 00")
        );
    }

    static byte[] hex(String spaced) {
        return HexFormat.of().parseHex(spaced.replace(" ", ""));
    }

    static V3Codec codecFor(V3Layout layout) {
        return layout.direction() == Direction.MEMBER_TO_CBOE ? V3Codec.exchangeSide() : V3Codec.memberSide();
    }

    @ParameterizedTest(name = "{0} (p.{1})")
    @MethodSource("examples")
    void decodesAndReencodesTheSpecExample(V3Layout layout, int page, String example) throws IOException {
        byte[] bytes = hex(example);

        V3Message message = codecFor(layout).read(new ByteArrayInputStream(bytes));

        assertEquals(layout, message.layout());
        assertArrayEquals(bytes, message.toBytes());
        assertNull(message.invalidField(), "Every field holds a value of its data type");
    }

    @Test
    void everyLayoutIsCheckedAgainstExactlyOneSpecExample() {
        List<Object> covered = examples().map(a -> a.get()[0]).toList();
        assertEquals(Set.copyOf(V3Messages.all()), Set.copyOf(covered));
        assertEquals(covered.size(), Set.copyOf(covered).size());
    }

    @Test
    void newOrder_fieldsMatchTheDescriptionColumn() throws IOException {
        V3Message order = decode(NEW_ORDER);

        assertEquals(432, order.sequenceNumber());
        assertEquals("ZZ-4321 abcd", order.text(CL_ORD_ID));
        assertEquals('2', order.character(SIDE));
        assertEquals(1500, order.binary(ORDER_QTY));
        assertEquals(new BigDecimal("23.1000"), order.price(PRICE));
        assertEquals('2', order.character(ORD_TYPE));
        assertEquals('6', order.character(TIME_IN_FORCE));
        assertEquals("4321", order.text(SYMBOL));
        assertEquals('A', order.character(CAPACITY));
        assertEquals(1_671_543_632_321_321_000L, order.binary(EXPIRE_TIME), "2022-12-20 13:40:32.321321 UTC");
        assertEquals(18, order.binary(CUSTOM_GROUP_ID));
    }

    @Test
    void loginRequest_readsItsUnitGroup() throws IOException {
        V3Message login = decode(LOGIN_REQUEST);

        assertEquals("TEST", login.text(SESSION_ID));
        assertEquals("0001", login.text(SESSION_SUB_ID));
        assertEquals("TESTING", login.text(PASSWORD));
        assertEquals('F', login.character(REPLAY_INSTRUCTION));
        assertEquals(1, login.groupEntries());
        assertEquals(2, login.binary(0, UNIT_NUMBER));
        assertEquals(5439, login.binary(0, UNIT_SEQUENCE));
    }

    @Test
    void purgeOrders_readsItsCustomGroupIds() throws IOException {
        V3Message purge = decode(PURGE_ORDERS);

        assertEquals("masscxl-5544", purge.text(MASS_CANCEL_ID));
        assertEquals(2, purge.groupEntries());
        assertEquals(18, purge.binary(0, CUSTOM_GROUP_ID));
        assertEquals(286, purge.binary(1, CUSTOM_GROUP_ID));
    }

    @Test
    void builtMessages_matchTheSpecBytes() throws IOException {
        V3Message login = V3Message.create(LOGIN_REQUEST, 1)
                .text(SESSION_ID, "TEST").text(SESSION_SUB_ID, "0001").text(PASSWORD, "TESTING")
                .character(REPLAY_INSTRUCTION, (byte) 'F')
                .binary(0, UNIT_NUMBER, 2).binary(0, UNIT_SEQUENCE, 5439);
        assertArrayEquals(exampleOf(LOGIN_REQUEST), login.toBytes());

        V3Message purge = V3Message.create(PURGE_ORDERS, 2).sequenceNumber(445)
                .text(MASS_CANCEL_ID, "masscxl-5544")
                .binary(0, CUSTOM_GROUP_ID, 18).binary(1, CUSTOM_GROUP_ID, 286);
        assertArrayEquals(exampleOf(PURGE_ORDERS), purge.toBytes());

        V3Message order = V3Message.wrap(NEW_ORDER, exampleOf(NEW_ORDER).clone());
        order.price(PRICE, new BigDecimal("23.10"));
        assertArrayEquals(exampleOf(NEW_ORDER), order.toBytes(), "23.10 is 231000 with 4 implied decimals");
    }

    static byte[] exampleOf(V3Layout layout) {
        return hex((String) examples().filter(a -> a.get()[0] == layout).findFirst().orElseThrow().get()[2]);
    }

    private static V3Message decode(V3Layout layout) throws IOException {
        return codecFor(layout).decode(exampleOf(layout));
    }
}
