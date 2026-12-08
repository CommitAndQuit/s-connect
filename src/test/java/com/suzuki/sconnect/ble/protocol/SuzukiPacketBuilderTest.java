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
}
