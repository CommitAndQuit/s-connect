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
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_4, data.turnIconId);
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
        assertEquals(SuzukiPacketBuilder.TurnIcon.U_TURN_ALT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Make a U-turn at signal"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.U_TURN,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Turn left to make a U-turn"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.STRAIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Head toward 2nd Cross D Block Rd"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.DESTINATION,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Your destination will be on the right"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_2,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("At the roundabout, take the 1st exit"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_6,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("At the roundabout, take the 3rd exit"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_7,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("At the roundabout, take the 8th exit"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_ENTER,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Enter the roundabout"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.MERGE_RIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Merge right onto NH 44"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.MERGE_LEFT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Merge left onto ORR"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.FORK_SLIGHT_LEFT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Keep left at the fork"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.FORK_SLIGHT_RIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Take the right fork"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.FORK_SHARP_LEFT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Sharp left at the fork"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.RAMP_RIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Take the ramp on the right"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.RAMP_LEFT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Take exit 4A on the left"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.RAMP_DEFAULT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Take exit 12 toward Airport"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.FERRY,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Take the ferry across river"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.STRAIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Head north on Albright Rd"));
        assertEquals(SuzukiPacketBuilder.TurnIcon.STRAIGHT,
                GoogleMapsNotificationParser.mapInstructionToTurnIcon("Continue onto Wright Ave"));
    }

    @Test
    public void parseFields_bulletSeparatorOnlyWhenPrefixIsDistance() {
        GoogleMapsNotificationParser.NavTurnData withDist = GoogleMapsNotificationParser.parseFields(
                "250 m • Turn right onto Indiranagar 100 Feet Rd",
                "",
                "Arrive 8:15 PM",
                null,
                "",
                0,
                0,
                Collections.emptyList());
        assertNotNull(withDist);
        assertEquals(250, withDist.distanceMeters);
        assertEquals("Turn right onto Indiranagar 100 Feet Rd", withDist.instruction);
        assertEquals(SuzukiPacketBuilder.TurnIcon.TURN_RIGHT, withDist.turnIconId);
        assertEquals("0815PM", withDist.etaFormatted);

        GoogleMapsNotificationParser.NavTurnData nonDist = GoogleMapsNotificationParser.parseFields(
                "Turn left • Express Lane",
                "",
                "Arrive 8:15 PM",
                null,
                "",
                0,
                0,
                Collections.emptyList());
        assertNotNull(nonDist);
        assertEquals(0, nonDist.distanceMeters);
        assertEquals("Turn left • Express Lane", nonDist.instruction);
        assertEquals(SuzukiPacketBuilder.TurnIcon.TURN_LEFT, nonDist.turnIconId);
    }
}
