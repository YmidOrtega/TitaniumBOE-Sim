package com.boe.simulator.server.session;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.message.BoeV2EventEncoder;
import com.boe.simulator.server.session.BoeSessionState.InboundCheck;

class BoeSessionStateTest {

    private static byte[] encode(int seq) {
        return new byte[]{(byte) seq};
    }

    @Test
    void sendSequenced_numbersFromOneAndJournalsEveryMessage() throws IOException {
        BoeSessionState state = new BoeSessionState("V2/U1/S1", "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        state.sendSequenced(BoeSessionStateTest::encode, wire::write);
        state.sendSequenced(BoeSessionStateTest::encode, wire::write);
        state.sendSequenced(BoeSessionStateTest::encode, null);

        assertArrayEquals(new byte[]{1, 2}, wire.toByteArray());
        assertEquals(3, state.lastSentSequence());
        assertEquals(3, state.messagesAfter(0).size());
    }

    @Test
    void sendSequenced_journalsEvenWhenTheWriteFails() {
        BoeSessionState state = new BoeSessionState("V2/U1/S1", "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);

        assertThrows(IOException.class, () -> state.sendSequenced(BoeSessionStateTest::encode, b -> {
            throw new IOException("socket closed");
        }));

        assertEquals(1, state.lastSentSequence());
        assertArrayEquals(new byte[]{1}, state.messagesAfter(0).get(0));
    }

    @Test
    void messagesAfter_returnsOnlyTheGap() throws IOException {
        BoeSessionState state = new BoeSessionState("V2/U1/S1", "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);
        for (int i = 0; i < 5; i++) state.sendSequenced(BoeSessionStateTest::encode, null);

        List<byte[]> missed = state.messagesAfter(3);

        assertEquals(2, missed.size());
        assertArrayEquals(new byte[]{4}, missed.get(0));
        assertArrayEquals(new byte[]{5}, missed.get(1));
        assertTrue(state.messagesAfter(5).isEmpty());
    }

    @Test
    void checkInbound_acceptsForwardGapsAndUnsequenced() {
        BoeSessionState state = new BoeSessionState("V2/U1/S1", "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);

        assertEquals(InboundCheck.ACCEPTED, state.checkInbound(1));
        assertEquals(InboundCheck.ACCEPTED, state.checkInbound(10), "Gap forward is ignored");
        assertEquals(InboundCheck.UNSEQUENCED, state.checkInbound(0), "Member may send 0");
        assertEquals(10, state.lastProcessedInbound());
    }

    @Test
    void checkInbound_rejectsBackwardAndRepeatedSequence() {
        BoeSessionState state = new BoeSessionState("V2/U1/S1", "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);
        state.checkInbound(5);

        assertEquals(InboundCheck.BACKWARD, state.checkInbound(5), "Same sequence twice is a gap backward");
        assertEquals(InboundCheck.BACKWARD, state.checkInbound(4));
        assertEquals(5, state.lastProcessedInbound());
    }

    @Test
    void registry_keepsStatePerDialectUsernameAndSubIdAcrossBinds() throws IOException {
        BoeSessionRegistry registry = new BoeSessionRegistry();
        BoeSessionState first = registry.bind(BoeDialect.V2, "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);
        first.sendSequenced(BoeSessionStateTest::encode, null);

        assertSame(first, registry.bind(BoeDialect.V2, "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS), "Reconnecting to the same session keeps its sequence");
        assertNotSame(first, registry.bind(BoeDialect.V2, "U1", "S2", BoeV2EventEncoder.NO_RETURN_FIELDS));
        assertNotSame(first, registry.bind(BoeDialect.V3, "U1", "S1", null), "The same SessionSubID on BOEv3 is another session");
        assertEquals("V2/U1/S1", first.key());
        assertSame(first, registry.get("V2/U1/S1"));
    }

    @Test
    void deliver_writesToTheAttachedConnection_orJournalsWhenNoneIsRunning() throws IOException {
        BoeSessionRegistry registry = new BoeSessionRegistry();
        BoeSessionState state = registry.bind(BoeDialect.V2, "U1", "S1", BoeV2EventEncoder.NO_RETURN_FIELDS);
        java.util.List<byte[]> written = new java.util.ArrayList<>();
        BoeConnection live = org.mockito.Mockito.mock(BoeConnection.class);
        org.mockito.Mockito.when(live.isRunning()).thenReturn(true);
        org.mockito.Mockito.doAnswer(inv -> {
            state.sendSequenced(inv.getArgument(0), written::add);
            return null;
        }).when(live).sendSequenced(org.mockito.ArgumentMatchers.any());

        state.deliver(BoeSessionStateTest::encode);
        assertEquals(0, written.size(), "Nobody attached: journaled only");
        assertEquals(java.util.List.of(), registry.connected());

        state.attach(live);
        state.deliver(BoeSessionStateTest::encode);
        assertEquals(1, written.size());
        assertEquals(java.util.List.of(state), registry.connected());

        state.detach(org.mockito.Mockito.mock(BoeConnection.class));
        assertTrue(state.isConnected(), "Only the attached connection detaches");
        state.detach(live);
        state.deliver(BoeSessionStateTest::encode);
        assertEquals(1, written.size());
        assertEquals(3, state.lastSentSequence());
    }
}
