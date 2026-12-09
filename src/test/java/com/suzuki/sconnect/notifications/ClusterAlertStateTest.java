package com.suzuki.sconnect.notifications;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClusterAlertStateTest {

    private ClusterAlertState state;

    @Before
    public void setUp() {
        state = ClusterAlertState.getInstance();
        state.reset();
    }

    @Test
    public void testWhatsAppMissedCountClearsEntireNotificationKey() {
        state.addWhatsAppMissedCall("chat-a");
        state.addWhatsAppMissedCall("chat-a");
        state.addWhatsAppMissedCall("chat-b");
        assertEquals(3, state.getWhatsAppMissedCount());

        assertEquals(1, state.removeWhatsAppMissedCall("chat-a"));
        assertEquals(0, state.removeWhatsAppMissedCall("chat-b"));
        assertEquals(0, state.getWhatsAppMissedCount());
    }

    @Test
    public void testCallGuardExpiresWithoutExplicitClear() {
        state.setCallGuardActive(true);
        assertTrue(state.isCallGuardActive());

        long safelyExpired = System.currentTimeMillis() + 120_000L;
        assertFalse(state.isCallGuardActive(safelyExpired));
        assertFalse(state.isCallGuardActive());
    }

    @Test
    public void testResetClearsCallGuardAndCounts() {
        state.setCallGuardActive(true);
        state.addWhatsAppMissedCall("chat-a");
        assertEquals(1, state.getWhatsAppMissedCount());

        state.reset();

        assertFalse(state.isCallGuardActive());
        assertEquals(0, state.getWhatsAppMissedCount());
        assertEquals(0, state.getCellularMissedCount());
    }
}
