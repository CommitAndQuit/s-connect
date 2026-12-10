package com.suzuki.sconnect.ble.protocol;

import org.junit.Test;
import static org.junit.Assert.*;

public class SuzukiPacketBuilderTest {

    @Test
    public void testBuildNavigationPacket() {
        int distance = 500;
        int totalDistance = 1500;
        int iconId = 5;
        String eta = "1230PM";
        String status = "1";

        byte[] packet = SuzukiPacketBuilder.buildNavigationPacket(distance, totalDistance, iconId, eta, status, false);

        assertNotNull(packet);
        assertEquals(30, packet.length);
        assertEquals((byte) 0xA5, packet[0]);
        assertEquals((byte) iconId, packet[2]);
        assertEquals((byte) 0xFF, packet[3]);

        // Distance is 500m -> "0500"
        assertEquals('0', packet[4]);
        assertEquals('5', packet[5]);
        assertEquals('0', packet[6]);
        assertEquals('0', packet[7]);

        assertEquals('M', packet[8]);

        // ETA is "1230PM"
        assertEquals('1', packet[9]);
        assertEquals('2', packet[10]);
        assertEquals('3', packet[11]);
        assertEquals('0', packet[12]);
        assertEquals('P', packet[13]);
        assertEquals('M', packet[14]);

        assertEquals((byte) 0xFF, packet[15]);
        assertEquals((byte) 0xFF, packet[16]);
        assertEquals((byte) 0xFF, packet[17]);

        // Total distance is 1500m -> "01.5" K
        assertEquals('0', packet[18]);
        assertEquals('1', packet[19]);
        assertEquals('.', packet[20]);
        assertEquals('5', packet[21]);
        assertEquals('K', packet[22]);

        // Status 1
        assertEquals('1', packet[23]);

        assertEquals((byte) 0xFF, packet[25]);
        assertEquals((byte) 0xFF, packet[26]);
        assertEquals((byte) 0xFF, packet[27]);

        assertEquals((byte) 0x7F, packet[29]);
    }

    @Test
    public void testBuildNavigationPacket_overrideIcon() {
        // When status is not '1', '3', or '5', icon should be overridden to NONE
        byte[] packet = SuzukiPacketBuilder.buildNavigationPacket(500, 1500, 5, "1230PM", "2", false);
        assertEquals((byte) SuzukiPacketBuilder.TurnIcon.NONE, packet[2]);
    }

    @Test
    public void testBuildNavigationPacket_inactiveExitStatus() {
        byte[] packet = SuzukiPacketBuilder.buildNavigationPacket(0, 0, 46, "1200PM", "5", false, false);
        assertEquals('5', packet[23]);
        assertEquals('0', packet[24]);
    }

    @Test
    public void testMapMapplsToClusterIcon() {
        assertEquals(1, SuzukiPacketBuilder.mapMapplsToClusterIcon(0));
        assertEquals(4, SuzukiPacketBuilder.mapMapplsToClusterIcon(3));
        assertEquals(8, SuzukiPacketBuilder.mapMapplsToClusterIcon(7));
        assertEquals(9, SuzukiPacketBuilder.mapMapplsToClusterIcon(8));
        assertEquals(15, SuzukiPacketBuilder.mapMapplsToClusterIcon(53));
        assertEquals(38, SuzukiPacketBuilder.mapMapplsToClusterIcon(73));
        assertEquals(39, SuzukiPacketBuilder.mapMapplsToClusterIcon(41));
        assertEquals(40, SuzukiPacketBuilder.mapMapplsToClusterIcon(50));
        assertEquals(43, SuzukiPacketBuilder.mapMapplsToClusterIcon(36));
        assertEquals(44, SuzukiPacketBuilder.mapMapplsToClusterIcon(74));
        assertEquals(45, SuzukiPacketBuilder.mapMapplsToClusterIcon(72));
        assertEquals(47, SuzukiPacketBuilder.mapMapplsToClusterIcon(59));
        assertEquals(52, SuzukiPacketBuilder.mapMapplsToClusterIcon(64));
        assertEquals(SuzukiPacketBuilder.TurnIcon.NONE, SuzukiPacketBuilder.mapMapplsToClusterIcon(999));
        assertEquals("RAMP_LEFT", SuzukiPacketBuilder.getTurnIconLabel(SuzukiPacketBuilder.TurnIcon.RAMP_LEFT));
        assertEquals("U_TURN_CW_LHT", SuzukiPacketBuilder.getTurnIconLabel(SuzukiPacketBuilder.TurnIcon.U_TURN_ALT));
    }

    @Test
    public void testDistanceFormatting() {
        // 500m -> "0500" M
        SuzukiPacketBuilder.FormattedDistance d500 = SuzukiPacketBuilder.formatDistance(500);
        assertEquals("0500", d500.value);
        assertEquals("M", d500.unit);

        // 1200m -> "01.2" K
        SuzukiPacketBuilder.FormattedDistance d1200 = SuzukiPacketBuilder.formatDistance(1200);
        assertEquals("01.2", d1200.value);
        assertEquals("K", d1200.unit);

        // 15400m -> "15.4" K
        SuzukiPacketBuilder.FormattedDistance d15400 = SuzukiPacketBuilder.formatDistance(15400);
        assertEquals("15.4", d15400.value);
        assertEquals("K", d15400.unit);

        // 150000m -> "0150" K
        SuzukiPacketBuilder.FormattedDistance d150k = SuzukiPacketBuilder.formatDistance(150000);
        assertEquals("0150", d150k.value);
        assertEquals("K", d150k.unit);

        // Packet byte check for 1200m distance and 500m total distance
        byte[] packet = SuzukiPacketBuilder.buildNavigationPacket(1200, 500, 1, "1200PM", "1", false);
        assertEquals('0', packet[4]);
        assertEquals('1', packet[5]);
        assertEquals('.', packet[6]);
        assertEquals('2', packet[7]);
        assertEquals('K', packet[8]);

        assertEquals('0', packet[18]);
        assertEquals('5', packet[19]);
        assertEquals('0', packet[20]);
        assertEquals('0', packet[21]);
        assertEquals('M', packet[22]);
    }

    @Test
    public void testBuildCallPacket_cellularAndWhatsApp() {
        byte[] cellular = SuzukiPacketBuilder.buildCallPacket("+91 98765 43210", 'N', 1, false);
        assertEquals(30, cellular.length);
        assertEquals((byte) 0xA5, cellular[0]);
        assertEquals((byte) '2', cellular[1]);
        assertEquals('9', cellular[2]);
        assertEquals('1', cellular[3]);
        assertEquals((byte) 'N', cellular[22]);
        assertEquals((byte) '1', cellular[23]);
        assertEquals((byte) 0x7F, cellular[29]);

        byte[] waOngoing = SuzukiPacketBuilder.buildCallPacket("Rahul Sharma", 'W', 2, false);
        assertEquals((byte) 'W', waOngoing[22]);
        assertEquals((byte) '2', waOngoing[23]);
        assertEquals('R', waOngoing[2]);
    }

    @Test
    public void testBuildMissedCallPacket_preservesFullNameAndClear() {
        byte[] missed = SuzukiPacketBuilder.buildMissedCallPacket("John", 3, 'N', false);
        assertEquals(30, missed.length);
        assertEquals((byte) 0xA5, missed[0]);
        assertEquals((byte) '4', missed[1]);
        assertEquals((byte) 0xFF, missed[2]);
        assertEquals((byte) 3, missed[3]);
        assertEquals('J', missed[4]);
        assertEquals('o', missed[5]);
        assertEquals('h', missed[6]);
        assertEquals('n', missed[7]);
        assertEquals((byte) 'N', missed[24]);
        assertEquals((byte) 0x7F, missed[29]);

        byte[] waClear = SuzukiPacketBuilder.buildMissedCallPacket("", 0, 'W', false);
        assertEquals((byte) 0, waClear[3]);
        assertEquals((byte) 0, waClear[4]);
        assertEquals((byte) 'W', waClear[24]);
    }

    @Test
    public void testBuildNotificationPacket_preservesSenderAndAsciiType() {
        byte[] waMsg = SuzukiPacketBuilder.buildNotificationPacket("\u200EMom 😊", 2, 'W', false, false);
        assertEquals(30, waMsg.length);
        assertEquals((byte) 0xA5, waMsg[0]);
        assertEquals((byte) '5', waMsg[1]);
        assertEquals((byte) 0xFF, waMsg[2]);
        assertEquals((byte) 'Y', waMsg[3]);
        assertEquals((byte) 2, waMsg[4]);
        assertEquals('M', waMsg[5]);
        assertEquals('o', waMsg[6]);
        assertEquals('m', waMsg[7]);
        assertEquals((byte) 'W', waMsg[25]);
        assertEquals((byte) 0xFF, waMsg[26]);
        assertEquals((byte) 0xFF, waMsg[27]);
        assertEquals((byte) 0x7F, waMsg[29]);

        byte[] cleared = SuzukiPacketBuilder.buildNotificationPacket("", 0, 'W', true, false);
        assertEquals((byte) 'N', cleared[3]);
        assertEquals((byte) 0, cleared[4]);
        assertEquals((byte) 'W', cleared[25]);
    }

    @Test
    public void testBuildHeartbeatPacket_clearFlags() {
        byte[] normal = SuzukiPacketBuilder.buildHeartbeatPacket("3N", "000", "2", "120000", false, false, false);
        assertEquals((byte) 'N', normal[14]);
        assertEquals((byte) 'N', normal[15]);

        byte[] clearBoth = SuzukiPacketBuilder.buildHeartbeatPacket("3N", "000", "2", "120000", true, true, false);
        assertEquals((byte) 'Y', clearBoth[14]);
        assertEquals((byte) 'Y', clearBoth[15]);
    }

    @Test
    public void testBuildHeartbeatPacket_speedLimitField() {
        // 000 means "Speed Exceeding warning disabled" -> encoded as FF FF FF
        byte[] disabled = SuzukiPacketBuilder.buildHeartbeatPacket(
                "3N", "000", "2", "120000", false, false, false);
        assertEquals((byte) 0xFF, disabled[4]);
        assertEquals((byte) 0xFF, disabled[5]);
        assertEquals((byte) 0xFF, disabled[6]);

        // A real limit is sent as 3 ASCII digits in bytes [4..6]
        byte[] limited = SuzukiPacketBuilder.buildHeartbeatPacket(
                "3N", "060", "2", "120000", false, false, false);
        assertEquals((byte) '0', limited[4]);
        assertEquals((byte) '6', limited[5]);
        assertEquals((byte) '0', limited[6]);
    }
}
