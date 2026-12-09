package com.suzuki.sconnect.notifications;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class ClusterNotificationParserTest {

    @Test
    public void testWhatsAppCallsAndVideoExclusion() {
        ClusterNotificationParser.ParsedNotification incoming = ClusterNotificationParser.classify(
                "com.whatsapp", "call", 0, false, true,
                "Alice", "Incoming voice call", "", false, false);
        assertEquals(ClusterNotificationParser.EventKind.WHATSAPP_INCOMING_CALL, incoming.kind);
        assertEquals("Alice", incoming.senderName);

        ClusterNotificationParser.ParsedNotification ongoing = ClusterNotificationParser.classify(
                "com.whatsapp", "call", 0, false, true,
                "Alice", "Ongoing voice call", "", false, false);
        assertEquals(ClusterNotificationParser.EventKind.WHATSAPP_ONGOING_CALL, ongoing.kind);

        ClusterNotificationParser.ParsedNotification video = ClusterNotificationParser.classify(
                "com.whatsapp", "call", 0, false, true,
                "Alice", "Incoming video call", "", false, true);
        assertEquals(ClusterNotificationParser.EventKind.NONE, video.kind);

        ClusterNotificationParser.ParsedNotification groupCall = ClusterNotificationParser.classify(
                "com.whatsapp", "call", 0, false, true,
                "Friends", "Group voice call", "", true, false);
        assertEquals(ClusterNotificationParser.EventKind.NONE, groupCall.kind);
    }

    @Test
    public void testWhatsAppGroupMessageExtractsSender() {
        ClusterNotificationParser.ParsedNotification msg = ClusterNotificationParser.classify(
                "com.whatsapp", "msg", 0, false, false,
                "Riding Group (4 messages)", "See you at 6am", "Vikram", false, false);
        assertEquals(ClusterNotificationParser.EventKind.WHATSAPP_MESSAGE, msg.kind);
        assertEquals("Vikram", msg.senderName);
    }

    @Test
    public void testUnreadCounterRetainsAndClears() {
        ClusterNotificationParser.UnreadCounter counter = new ClusterNotificationParser.UnreadCounter();
        int c1 = counter.recalculate(Arrays.asList(
                new ClusterNotificationParser.ActiveMessageEntry("k1", 100L, Arrays.asList("m1", "m2")),
                new ClusterNotificationParser.ActiveMessageEntry("k2", 200L, Collections.singletonList("m3"))
        ));
        assertEquals(3, c1);

        int c2 = counter.recalculate(Collections.emptyList());
        assertEquals(0, c2);
    }

    @Test
    public void testWhatsAppStatusNotificationIsNotAMessage() {
        ClusterNotificationParser.ParsedNotification status = ClusterNotificationParser.classify(
                "com.whatsapp", "status", 0, false, false,
                "Alice", "Alice is online", "", false, false);
        assertEquals(ClusterNotificationParser.EventKind.NONE, status.kind);
    }

    @Test
    public void testDialerMissedCallWinsOverCallCategory() {
        ClusterNotificationParser.ParsedNotification missed = ClusterNotificationParser.classify(
                "com.android.dialer", "call", 0, false, false,
                "John", "Missed call", "", false, false);
        assertEquals(ClusterNotificationParser.EventKind.DIALER_MISSED_CALL, missed.kind);
        assertEquals("John", missed.senderName);
    }

    @Test
    public void testDialerIncomingCallIsActive() {
        ClusterNotificationParser.ParsedNotification incoming = ClusterNotificationParser.classify(
                "com.android.dialer", "call", 0, false, false,
                "John", "Incoming call", "", false, false);
        assertEquals(ClusterNotificationParser.EventKind.DIALER_ACTIVE_CALL, incoming.kind);
    }
}
