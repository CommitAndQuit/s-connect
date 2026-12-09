package com.suzuki.sconnect.notifications;

import org.junit.Test;
import static org.junit.Assert.*;

public class CallStateTrackerTest {

    @Test
    public void testDoubleRingingAndAnsweredCall() {
        CallStateTracker tracker = new CallStateTracker();

        // First RINGING with null number (Android 9+ behavior) -> defer
        CallStateTracker.TransitionResult r1 = tracker.onPhoneStateChanged(
                CallStateTracker.State.RINGING, "", 0);
        assertEquals(CallStateTracker.ActionType.DEFER_UNKNOWN_RINGING, r1.action);

        // Second RINGING with resolved caller -> emit incoming
        CallStateTracker.TransitionResult r2 = tracker.onPhoneStateChanged(
                CallStateTracker.State.RINGING, "Alice", 0);
        assertEquals(CallStateTracker.ActionType.EMIT_INCOMING_CALL, r2.action);
        assertEquals("Alice", r2.callerName);

        // Answered -> ongoing
        CallStateTracker.TransitionResult r3 = tracker.onPhoneStateChanged(
                CallStateTracker.State.OFFHOOK, "", 0);
        assertEquals(CallStateTracker.ActionType.EMIT_ONGOING_CALL, r3.action);
        assertEquals("Alice", r3.callerName);

        // Ended -> CALL_ENDED
        CallStateTracker.TransitionResult r4 = tracker.onPhoneStateChanged(
                CallStateTracker.State.IDLE, "", 0);
        assertEquals(CallStateTracker.ActionType.CALL_ENDED, r4.action);
    }

    @Test
    public void testMissedCallTransition() {
        CallStateTracker tracker = new CallStateTracker();

        tracker.onPhoneStateChanged(CallStateTracker.State.RINGING, "Bob", 0);
        CallStateTracker.TransitionResult missed = tracker.onPhoneStateChanged(
                CallStateTracker.State.IDLE, "", 2);
        assertEquals(CallStateTracker.ActionType.EMIT_MISSED_CALL, missed.action);
        assertEquals("Bob", missed.callerName);
        assertEquals(2, missed.missedCount);
    }

    @Test
    public void testOutgoingCallIgnored() {
        CallStateTracker tracker = new CallStateTracker();

        CallStateTracker.TransitionResult outgoing = tracker.onPhoneStateChanged(
                CallStateTracker.State.OFFHOOK, "Charlie", 0);
        assertEquals(CallStateTracker.ActionType.NONE, outgoing.action);
    }
}
