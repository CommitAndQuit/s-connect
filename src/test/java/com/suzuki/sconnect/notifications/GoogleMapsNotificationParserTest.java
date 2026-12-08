package com.suzuki.sconnect.notifications;

import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class GoogleMapsNotificationParserTest {

    @Test
    public void parseFields_progressStyleWithDistanceChip() {
        GoogleMapsNotificationParser.NavTurnData data = GoogleMapsNotificationParser.parseFields(
                "150\u00a0m · Turn right onto AECS Layout Main Rd",
                "150\u00a0m",
                "Arrive 11:53 AM",
                null,
                "android.app.Notification$ProgressStyle",
                1,
                2564,
                Collections.emptyList());

        assertNotNull(data);
        assertEquals(150, data.distanceMeters);
        assertEquals(2563, data.remainingRouteMeters);
        assertEquals(SuzukiPacketBuilder.TurnIcon.TURN_RIGHT, data.turnIconId);
        assertEquals("Turn right onto AECS Layout Main Rd", data.instruction);
        assertEquals("1153AM", data.etaFormatted);
        assertFalse(data.isStarting);
        assertFalse(data.isRerouting);
    }

    @Test
    public void parseFields_titleDistanceWithoutChipAndKmConversion() {
        GoogleMapsNotificationParser.NavTurnData data = GoogleMapsNotificationParser.parseFields(
                "1.2\u202fkm · Slight left onto Outer Ring Rd",
                "",
                "Arrive 5:05 PM",
                null,
                "android.app.Notification$ProgressStyle",
                500,
                5000,
                Collections.emptyList());

        assertNotNull(data);
        assertEquals(1200, data.distanceMeters);
        assertEquals(4500, data.remainingRouteMeters);
        assertEquals(SuzukiPacketBuilder.TurnIcon.SLIGHT_LEFT, data.turnIconId);
        assertEquals("Slight left onto Outer Ring Rd", data.instruction);
        assertEquals("0505PM", data.etaFormatted);
    }

    @Test
    public void parseFields_immediateTurnWithoutDistancePrefix() {
        GoogleMapsNotificationParser.NavTurnData data = GoogleMapsNotificationParser.parseFields(
                "Turn left onto 2nd Cross D Block Rd",
                "",
                "Arrive 17:30",
                null,
                "android.app.Notification$ProgressStyle",
                100,
                1000,
                Collections.emptyList());

        assertNotNull(data);
        assertEquals(0, data.distanceMeters);
        assertEquals(900, data.remainingRouteMeters);
        assertEquals(SuzukiPacketBuilder.TurnIcon.TURN_LEFT, data.turnIconId);
        assertEquals("Turn left onto 2nd Cross D Block Rd", data.instruction);
        assertEquals("0530PM", data.etaFormatted);
    }

    @Test
    public void parseFields_legacySubTextFallbackWhenNotProgressStyle() {
        GoogleMapsNotificationParser.NavTurnData data = GoogleMapsNotificationParser.parseFields(
                null,
                null,
                "11 min (2.6 km) · 12:07 PM",
                null,
                "",
                0,
                0,
                Arrays.asList("300\u00a0m · Take the 2nd exit at the roundabout"));

        assertNotNull(data);
        assertEquals(300, data.distanceMeters);
        assertEquals(2600, data.remainingRouteMeters);
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_2, data.turnIconId);
        assertEquals("1207PM", data.etaFormatted);
    }

    @Test
    public void parseFields_startingAndReroutingStates() {
        GoogleMapsNotificationParser.NavTurnData starting = GoogleMapsNotificationParser.parseFields(
                "Starting navigation…", null, null, null, null, 0, 0, Collections.emptyList());
        assertNotNull(starting);
        assertTrue(starting.isStarting);
        assertEquals(SuzukiPacketBuilder.TurnIcon.NONE, starting.turnIconId);

        GoogleMapsNotificationParser.NavTurnData rerouting = GoogleMapsNotificationParser.parseFields(
                "Rerouting...", null, null, null, null, 0, 0, Collections.emptyList());
        assertNotNull(rerouting);
        assertTrue(rerouting.isRerouting);
        assertEquals(SuzukiPacketBuilder.TurnIcon.NONE, rerouting.turnIconId);
    }

    @Test
    public void parseEtaToClusterFormat_handles12And24Hour() {
        assertEquals("1153AM", GoogleMapsNotificationParser.parseEtaToClusterFormat("Arrive 11:53 AM"));
        assertEquals("0530PM", GoogleMapsNotificationParser.parseEtaToClusterFormat("Arrive 17:30"));
        assertEquals("1205AM", GoogleMapsNotificationParser.parseEtaToClusterFormat("Arrive 00:05"));
        assertEquals("1200PM", GoogleMapsNotificationParser.parseEtaToClusterFormat("Arrive 12:00"));
        assertEquals("1200PM", GoogleMapsNotificationParser.parseEtaToClusterFormat(null));
    }

    @Test
    public void mapInstructionToTurnIcon_coversMajorManeuvers() {
        assertEquals(SuzukiPacketBuilder.TurnIcon.SHARP_LEFT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Sharp left onto MG Rd"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.SHARP_RIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Sharp right onto Church St"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.U_TURN,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Make a U-turn at signal"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.STRAIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Head toward 2nd Cross D Block Rd"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.DESTINATION,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Your destination will be on the right"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_3,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("At the roundabout, take the 3rd exit"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.MERGE_RIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Merge right onto NH 44"));
    }
}
