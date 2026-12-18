package com.suzuki.sconnect.ble;

import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;

import org.junit.Test;

import static org.junit.Assert.*;

public class BleWriteQueueTest {

    private static byte[] navPacket(int distanceMeters) {
        return SuzukiPacketBuilder.buildNavigationPacket(
                distanceMeters, distanceMeters + 500, SuzukiPacketBuilder.TurnIcon.TURN_RIGHT,
                "1200PM", "1", true, false);
    }

    private static byte[] heartbeatPacket(boolean clearMsg, boolean clearMissed) {
        return SuzukiPacketBuilder.buildHeartbeatPacket(
                "3N", "000", "2", "120000", clearMsg, clearMissed, false);
    }

    private static byte[] callPacket(String name) {
        return SuzukiPacketBuilder.buildCallPacket(name, 'N', 1, false);
    }

    @Test
    public void enqueue_firstPacketExecutesImmediatelyAndSubsequentQueue() {
        BleWriteQueue q = new BleWriteQueue();
        byte[] p1 = navPacket(500);
        byte[] p2 = navPacket(400);

        assertTrue(q.enqueue(p1));
        assertTrue(q.isWritePending());
        assertEquals(0, q.size());

        assertFalse(q.enqueue(p2));
        assertEquals(1, q.size());

        assertSame(p2, q.pollNext());
        assertTrue(q.isWritePending());
        assertNull(q.pollNext());
        assertFalse(q.isWritePending());
    }

    @Test
    public void enqueue_latestNavReplacesStaleQueuedNavAndPreemptsHeartbeat() {
        BleWriteQueue q = new BleWriteQueue();
        byte[] inFlight = callPacket("Alice");
        byte[] hb = heartbeatPacket(false, false);
        byte[] navOld = navPacket(300);
        byte[] navNew = navPacket(150);

        assertTrue(q.enqueue(inFlight));
        assertFalse(q.enqueue(hb));
        assertFalse(q.enqueue(navOld));
        assertFalse(q.enqueue(navNew));

        // Only navNew and hb should remain, with navNew ahead of hb.
        assertEquals(2, q.size());
        assertSame(navNew, q.pollNext());
        assertSame(hb, q.pollNext());
        assertNull(q.pollNext());
    }

    @Test
    public void enqueue_navStaysBehindUrgentCallAndMessageAlerts() {
        BleWriteQueue q = new BleWriteQueue();
        byte[] inFlight = heartbeatPacket(false, false);
        byte[] call = callPacket("Bob");
        byte[] msg = SuzukiPacketBuilder.buildNotificationPacket("Carol", 1, 'W', false, false);
        byte[] nav = navPacket(100);

        assertTrue(q.enqueue(inFlight));
        assertFalse(q.enqueue(call));
        assertFalse(q.enqueue(msg));
        assertFalse(q.enqueue(nav));

        assertSame(call, q.pollNext());
        assertSame(msg, q.pollNext());
        assertSame(nav, q.pollNext());
        assertNull(q.pollNext());
    }

    @Test
    public void enqueue_heartbeatCoalescesWhilePreservingClearFlags() {
        BleWriteQueue q = new BleWriteQueue();
        byte[] inFlight = navPacket(500);
        byte[] hbPlain1 = heartbeatPacket(false, false);
        byte[] hbPlain2 = heartbeatPacket(false, false);
        byte[] hbClearMsg = heartbeatPacket(true, false);
        byte[] hbPlain3 = heartbeatPacket(false, false);
        byte[] hbClearMissed = heartbeatPacket(false, true);

        assertTrue(q.enqueue(inFlight));
        assertFalse(q.enqueue(hbPlain1));
        assertFalse(q.enqueue(hbPlain2));
        assertEquals(1, q.size()); // hbPlain2 replaced hbPlain1

        assertFalse(q.enqueue(hbClearMsg));
        assertEquals(1, q.size()); // hbClearMsg replaced hbPlain2

        assertFalse(q.enqueue(hbPlain3));
        assertEquals(1, q.size()); // hbPlain3 skipped so hbClearMsg keeps its 'Y' flag

        assertFalse(q.enqueue(hbClearMissed));
        assertEquals(2, q.size()); // disjoint 'Y' flags both preserved

        assertSame(hbClearMsg, q.pollNext());
        assertSame(hbClearMissed, q.pollNext());
        assertNull(q.pollNext());
    }

    @Test
    public void clear_emptiesQueueAndResetsPending() {
        BleWriteQueue q = new BleWriteQueue();
        assertTrue(q.enqueue(navPacket(200)));
        assertFalse(q.enqueue(navPacket(100)));
        assertEquals(1, q.size());

        q.clear();
        assertEquals(0, q.size());
        assertFalse(q.isWritePending());
        assertTrue(q.enqueue(navPacket(50)));
    }
}
