package com.suzuki.sconnect.ble.protocol;

import com.suzuki.sconnect.utils.DebugLogger;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Packet builder with extensive debug logging
 */
public class SuzukiPacketBuilder {
    private static final byte HEADER = (byte) 0xA5;
    private static final byte FOOTER = (byte) 0x7F;
    private static final int PACKET_SIZE = 30;

    /**
     * Sanitizes text for the Suzuki instrument cluster's ASCII display:
     * strips Unicode format/direction chars (e.g. WhatsApp LTR/RTL marks),
     * strips '+' and spaces from phone-number-like strings, replaces
     * punctuation and non-ASCII characters with spaces, collapses whitespace,
     * and truncates to {@code maxLength} ASCII bytes.
     */
    public static String sanitizeForCluster(String text, int maxLength) {
        if (text == null || text.isEmpty() || maxLength <= 0) {
            return "";
        }
        String cleaned = text.replaceAll("\\p{Cf}", "");
        if (cleaned.matches("[0-9+\\- ]{7,}")) {
            cleaned = cleaned.replace("+", "").replace(" ", "");
        } else {
            cleaned = cleaned.replaceAll("[!#&$%'(;)<=>?@`{|}~.^,]", " ");
            StringBuilder ascii = new StringBuilder(cleaned.length());
            for (int i = 0; i < cleaned.length(); i++) {
                char c = cleaned.charAt(i);
                ascii.append((c >= 0x20 && c <= 0x7E) ? c : ' ');
            }
            cleaned = ascii.toString().replaceAll(" +", " ").trim();
        }
        if (cleaned.length() > maxLength) {
            return cleaned.substring(0, maxLength).trim();
        }
        return cleaned;
    }

    private static byte[] toFixedAsciiBytes(String text, int length) {
        byte[] out = new byte[length];
        if (text != null && !text.isEmpty()) {
            byte[] src = text.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(src, 0, out, 0, Math.min(src.length, length));
        }
        return out;
    }

    /**
     * Construct Identification Packet (?6)
     * Sent ONCE after connection
     * 
     * @param userName             The user name to display on cluster
     * @param isNewConnection      true to send 'F' (Fast/First pairing), false to
     *                             send 'R' (Regular reconnection)
     * @param usesInvertedChecksum true for 'A' prefix models, false for 'B' prefix
     *                             models
     */
    public static byte[] buildIdentificationPacket(String userName, boolean isNewConnection,
            boolean usesInvertedChecksum) {
        DebugLogger.i("PacketBuilder", "Building ?6 identification packet");
        DebugLogger.d("PacketBuilder", "  Username: '" + userName + "'");
        DebugLogger.d("PacketBuilder", "  Type: " + (isNewConnection ? "New Connection (F)" : "Reconnection (R)"));
        DebugLogger.d("PacketBuilder", "  Checksum: " + (usesInvertedChecksum ? "INVERTED" : "DIRECT"));

        byte[] packet = new byte[PACKET_SIZE];

        try {
            // Pad username to 22 characters
            String originalName = userName;
            if (userName.length() > 22) {
                userName = userName.substring(0, 22);
                DebugLogger.w("PacketBuilder", "  Username truncated from " + originalName.length() + " to 22 chars");
            }
            while (userName.length() < 22) {
                userName += "\u0000";
            }

            // Build string: "?6" + userName + padding
            String payload = "?6" + userName + "\u0000\u0000\u0000\u0000\u0000";
            byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);

            System.arraycopy(payloadBytes, 0, packet, 0, payloadBytes.length);

            // Set header and footer
            packet[0] = HEADER;

            // Set padding bytes to 0xFF
            for (int i = 22; i <= 26; i++) {
                packet[i] = (byte) 0xFF;
            }

            // Model/Connection flag: 'F' (70) for New Check/Fast, 'R' (82) for
            // Regular/Reconnection
            packet[27] = isNewConnection ? (byte) 70 : (byte) 82;

            // Calculate and set checksum
            packet[28] = calculateChecksum(packet, usesInvertedChecksum);
            packet[29] = FOOTER;

            DebugLogger.d("PacketBuilder", "  Checksum: 0x" + String.format("%02X", packet[28]));
            DebugLogger.logPacket("PacketBuilder", "Built ?6 packet", packet);

        } catch (Exception e) {
            DebugLogger.e("PacketBuilder", "Error building identification packet", e);
        }

        return packet;
    }

    /**
     * Construct Heartbeat/Status Packet (?3)
     * Sent every 1 second to maintain connection.
     *
     * Byte layout (from decompiled C0704v.java / ViewOnClickListenerC0708z):
     *   [0]    = 0xA5 (Header)
     *   [1]    = '3'
     *   [2-3]  = batteryStatus (e.g. "3N" = 75-100% not charging)
     *   [4-6]  = Speed Exceeding limit, 3-digit ASCII (e.g. "060").
     *            Set to 0xFF×3 when 0 (warning disabled).
     *   [7]    = signal 1-digit ASCII ("0"–"3"). Set to 0x00 if "0" (no signal).
     *   [8-13] = time in HHmmss ASCII. Set to 0xFF×6 if time == "000000".
     *   [14]   = call notification flag (HomeScreenActivity.e0)
     *   [15]   = SMS  notification flag (HomeScreenActivity.f0)
     *   [16-27]= 0xFF padding
     *   [28]   = checksum
     *   [29]   = 0x7F (Footer)
     *
     * @param batteryStatus        Battery status "[0-3][Y/N]"
     * @param speedLimit           3-digit ASCII Speed Exceeding limit ("000" disables)
     * @param signal               1-digit signal level "0"–"3"
     * @param time                 Current time in HHmmss format
     * @param usesInvertedChecksum Checksum type
     */
    public static byte[] buildHeartbeatPacket(String batteryStatus, String speedLimit, String signal,
            String time, boolean usesInvertedChecksum) {
        return buildHeartbeatPacket(batteryStatus, speedLimit, signal, time, false, false, usesInvertedChecksum);
    }

    public static byte[] buildHeartbeatPacket(String batteryStatus, String speedLimit, String signal, String time, boolean clearMessagesFlag, boolean clearMissedCallsFlag, boolean usesInvertedChecksum) {
        DebugLogger.d("PacketBuilder", "Building ?3 heartbeat packet");
        DebugLogger.d("PacketBuilder", "  Battery: " + batteryStatus);
        DebugLogger.d("PacketBuilder", "  SpeedLimit: " + speedLimit);
        DebugLogger.d("PacketBuilder", "  Signal:  " + signal);
        DebugLogger.d("PacketBuilder", "  Time:    " + time);
        DebugLogger.d("PacketBuilder", "  ClearMsg: " + clearMessagesFlag + ", ClearMissed: " + clearMissedCallsFlag);
        DebugLogger.d("PacketBuilder", "  Checksum: " + (usesInvertedChecksum ? "INVERTED" : "DIRECT"));

        if (batteryStatus == null || batteryStatus.length() < 2) batteryStatus = "1N";
        if (speedLimit == null || speedLimit.length() != 3) speedLimit = "000";
        if (signal == null || signal.isEmpty()) signal = "1";
        if (time == null || time.length() != 6) time = "000000";

        byte[] packet = new byte[PACKET_SIZE];

        try {
            String payload = "?3" + batteryStatus + speedLimit + signal + time + "0000000000000000";
            byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
            System.arraycopy(payloadBytes, 0, packet, 0, Math.min(payloadBytes.length, PACKET_SIZE));

            packet[0] = HEADER;

            int speedLimitVal = 0;
            try { speedLimitVal = Integer.parseInt(speedLimit); } catch (NumberFormatException ignored) {}
            if (speedLimitVal == 0) {
                packet[4] = (byte) 0xFF;
                packet[5] = (byte) 0xFF;
                packet[6] = (byte) 0xFF;
            }

            if ("0".equals(signal)) {
                packet[7] = (byte) 0x00;
            }

            if ("000000".equals(time)) {
                for (int i = 8; i <= 13; i++) {
                    packet[i] = (byte) 0xFF;
                }
            }

            packet[14] = clearMessagesFlag ? (byte) 'Y' : (byte) 'N';
            packet[15] = clearMissedCallsFlag ? (byte) 'Y' : (byte) 'N';

            for (int i = 16; i <= 27; i++) {
                packet[i] = (byte) 0xFF;
            }

            packet[28] = calculateChecksum(packet, usesInvertedChecksum);
            packet[29] = FOOTER;

            DebugLogger.logPacket("PacketBuilder", "Built ?3 packet", packet);
        } catch (Exception e) {
            DebugLogger.e("PacketBuilder", "Error building heartbeat packet", e);
        }
        return packet;
    }

    /**
     * Calculate checksum for bytes 1-27
     * Based on decompiled SuzukiApplication.a() logic:
     * - Device names starting with 'A' (Access, Burgman) use: 255 - (sum % 256)
     * [inverted]
     * - Device names starting with 'B' (Avenis, V-Strom, Gixxer) use: sum % 256
     * [direct]
     * 
     * @param packet              The packet data
     * @param useInvertedChecksum true for 'A' prefix models (inverted), false for
     *                            'B' prefix (direct)
     */
    public static byte calculateChecksum(byte[] packet, boolean useInvertedChecksum) {
        int sum = 0;
        for (int i = 1; i <= 27; i++) {
            sum += (packet[i] & 0xFF);
        }

        byte checksum;
        if (useInvertedChecksum) {
            // Inverted checksum for 'A' prefix models (Access 125, Burgman Street)
            checksum = (byte) (255 - (sum % 256));
            DebugLogger.d("Checksum", String.format("Inverted: sum=%d, 255-(sum%%256) = 0x%02X", sum, checksum & 0xFF));
        } else {
            // Direct checksum for 'B' prefix models (Avenis, V-Strom SX, Gixxer, SBM)
            checksum = (byte) (sum % 256);
            DebugLogger.d("Checksum", String.format("Direct: sum=%d, sum%%256 = 0x%02X", sum, checksum & 0xFF));
        }

        return checksum;
    }

    /**
     * Determine if device uses INVERTED checksum based on device name.
     * Device name format: S[A|B][S|M]XX where position 1 determines checksum type.
     * 
     * 'A' prefix (position 1) = Access, Burgman → uses INVERTED checksum (255 -
     * sum)
     * 'B' prefix (position 1) = Avenis, V-Strom, Gixxer, SBM → uses DIRECT checksum
     * (sum)
     * 
     * @return true if device uses inverted checksum ('A' prefix), false for direct
     *         ('B' prefix)
     */
    public static boolean usesInvertedChecksum(String deviceName) {
        if (deviceName == null || deviceName.length() < 2) {
            DebugLogger.w("ModelDetection",
                    "Device name too short: '" + deviceName + "', defaulting to direct checksum");
            return false;
        }

        // Check character at position 1 (0-indexed)
        char prefixChar = deviceName.charAt(1);
        boolean isInverted = (prefixChar == 'A');

        DebugLogger.i("ModelDetection", String.format(
                "Device '%s' prefix char[1]='%c' → %s checksum",
                deviceName, prefixChar, isInverted ? "INVERTED (255-sum)" : "DIRECT (sum)"));

        return isInverted;
    }

    /**
     * @deprecated Use usesInvertedChecksum() instead
     */
    @Deprecated
    public static boolean isDirectSumModel(String deviceName) {
        // For backward compatibility - inverts the result
        return !usesInvertedChecksum(deviceName);
    }

    /**
     * Construct Call Packet (?2)
     * Sent when there is an incoming call or ongoing call updates
     * 
     * Exact byte layout from decompiled CallReceiverBroadcast.d():
     * [0] = 0xA5 (Header)
     * [1] = '2' (0x32, from "?2" string - ? becomes header)
     * [2-21] = name (20 chars, null-padded)
     * [22] = 'N' (0x4E) for normal call, 'W' for WhatsApp call
     * [23] = '1' (0x31) for incoming, '2' (0x32) for offhook
     * [24-27] = 0xFF padding
     * [28] = checksum
     * [29] = 0x7F (Footer)
     *
     * @param name                 Caller name or number
     * @param status               1 = Incoming, 2 = Offhook/Ongoing
     * @param usesInvertedChecksum Checksum type
     */
    public static byte[] buildCallPacket(String name, int status, boolean usesInvertedChecksum) {
        return buildCallPacket(name, 'N', status, usesInvertedChecksum);
    }

    public static byte[] buildCallPacket(String name, char channelType, int status, boolean usesInvertedChecksum) {
        DebugLogger.d("PacketBuilder", "Building ?2 call packet");
        DebugLogger.d("PacketBuilder", "  Name: " + name + ", Channel: " + channelType + ", Status: " + status);

        byte[] packet = new byte[PACKET_SIZE];
        try {
            String sanitized = sanitizeForCluster(name, 20);
            if (sanitized.isEmpty()) {
                sanitized = "Unknown";
            }

            packet[0] = HEADER;
            packet[1] = (byte) '2';
            byte[] nameBytes = toFixedAsciiBytes(sanitized, 20);
            System.arraycopy(nameBytes, 0, packet, 2, 20);

            packet[22] = (byte) channelType; // 'N' = cellular, 'W' = WhatsApp
            packet[23] = (status == 2) ? (byte) '2' : (byte) '1';

            for (int i = 24; i <= 27; i++) {
                packet[i] = (byte) 0xFF;
            }

            packet[28] = calculateChecksum(packet, usesInvertedChecksum);
            packet[29] = FOOTER;

            DebugLogger.logPacket("PacketBuilder", "Built ?2 packet", packet);
        } catch (Exception e) {
            DebugLogger.e("PacketBuilder", "Error building call packet", e);
        }
        return packet;
    }

    /**
     * Construct Missed Call Packet (?4)
     * 
     * Exact byte layout from decompiled CallReceiverBroadcast.e():
     * [0] = 0xA5 (Header)
     * [1] = '4' (from "?4")
     * [2] = 0xFF
     * [3] = count (missed call count / sync ID)
     * [4-25] = name (22 chars, null-padded) - note: some overlap with control
     * [24] = 'N' (0x4E)
     * [25-27] = 0xFF
     * [28] = checksum
     * [29] = 0x7F (Footer)
     *
     * @param name                 Caller name
     * @param count                Missed call count
     * @param usesInvertedChecksum Checksum type
     */
    public static byte[] buildMissedCallPacket(String name, int count, boolean usesInvertedChecksum) {
        return buildMissedCallPacket(name, count, 'N', usesInvertedChecksum);
    }

    public static byte[] buildMissedCallPacket(String name, int count, char channelType, boolean usesInvertedChecksum) {
        DebugLogger.d("PacketBuilder", "Building ?4 missed call packet");
        DebugLogger.d("PacketBuilder", "  Name: " + name + ", Count: " + count + ", Channel: " + channelType);

        byte[] packet = new byte[PACKET_SIZE];
        try {
            String sanitized = sanitizeForCluster(name, 20);
            if (sanitized.isEmpty() && count > 0) {
                sanitized = "Unknown";
            }

            packet[0] = HEADER;
            packet[1] = (byte) '4';
            packet[2] = (byte) 0xFF;
            packet[3] = (byte) Math.max(0, Math.min(255, count));

            byte[] nameBytes = toFixedAsciiBytes(sanitized, 20);
            System.arraycopy(nameBytes, 0, packet, 4, 20);

            packet[24] = (byte) channelType; // 'N' = cellular, 'W' = WhatsApp
            for (int i = 25; i <= 27; i++) {
                packet[i] = (byte) 0xFF;
            }

            packet[28] = calculateChecksum(packet, usesInvertedChecksum);
            packet[29] = FOOTER;

            DebugLogger.logPacket("PacketBuilder", "Built ?4 packet", packet);
        } catch (Exception e) {
            DebugLogger.e("PacketBuilder", "Error building missed call packet", e);
        }
        return packet;
    }

    /**
     * Construct Notification Packet (?5)
     * For SMS, WhatsApp, etc.
     * 
     * Exact byte layout from decompiled NotificationService.i():
     * [0] = 0xA5 (Header)
     * [1] = '5' (0x35, from "?5" string - but ? becomes header)
     * [2] = 0xFF
     * [3] = 0x59 ('Y')
     * [4] = count (notification count)
     * [5-24] = title/sender (20 chars, from original string position)
     * [25] = message type byte
     * [26] = 0xFF
     * [27] = 0xFF
     * [28] = checksum
     * [29] = 0x7F (Footer)
     *
     * @param title Title/Sender (max ~20 chars effectively)
     * @param count Notification count (for badge)
     * @param type  1=SMS, 2=WhatsApp, 3=Calendar
     */
    public static byte[] buildNotificationPacket(String title, int count, int type, boolean usesInvertedChecksum) {
        char channelType;
        switch (type) {
            case 2:
                channelType = 'W';
                break;
            case 3:
                channelType = 'X';
                break;
            default:
                channelType = 'N';
                break;
        }
        return buildNotificationPacket(title, count, channelType, false, usesInvertedChecksum);
    }

    public static byte[] buildNotificationPacket(String title, int count, char channelType, boolean isRemoval,
            boolean usesInvertedChecksum) {
        DebugLogger.d("PacketBuilder", "Building ?5 notification packet");
        DebugLogger.d("PacketBuilder", "  Title: " + title + ", Count: " + count + ", Channel: " + channelType
                + ", Removal: " + isRemoval);

        byte[] packet = new byte[PACKET_SIZE];
        try {
            String sanitized = sanitizeForCluster(title, 20);
            if (sanitized.isEmpty() && !isRemoval && count > 0) {
                sanitized = "Message";
            }

            packet[0] = HEADER;
            packet[1] = (byte) '5';
            packet[2] = (byte) 0xFF;
            packet[3] = isRemoval ? (byte) 'N' : (byte) 'Y';
            packet[4] = (byte) Math.max(0, Math.min(255, count));

            byte[] titleBytes = toFixedAsciiBytes(sanitized, 20);
            System.arraycopy(titleBytes, 0, packet, 5, 20);

            packet[25] = (byte) channelType; // 'N'=SMS, 'W'=WhatsApp, 'X'=Calendar
            packet[26] = (byte) 0xFF;
            packet[27] = (byte) 0xFF;
            packet[28] = calculateChecksum(packet, usesInvertedChecksum);
            packet[29] = FOOTER;

            DebugLogger.logPacket("PacketBuilder", "Built ?5 packet", packet);
        } catch (Exception e) {
            DebugLogger.e("PacketBuilder", "Error building notification packet", e);
        }
        return packet;
    }

    /**
     * Navigation Turn Icon Constants
     * Verified against decompiled Suzuki Ride Connect v8.5 (d2.java, mappls-directions-en_short_instructions.json, ic_step_*).
     */
    public static class TurnIcon {
        public static final int TURN_LEFT = 1;           // Mappls 0: Turn left
        public static final int SHARP_LEFT = 2;          // Mappls 1: Sharp left
        public static final int SLIGHT_LEFT = 3;         // Mappls 2: Slight left / keep left lane
        public static final int TURN_RIGHT = 4;          // Mappls 3: Turn right
        public static final int SHARP_RIGHT = 5;         // Mappls 4: Sharp right
        public static final int SLIGHT_RIGHT = 6;        // Mappls 5: Slight right / keep right lane
        public static final int U_TURN = 7;              // Mappls 6: U-turn (CCW / ic_step_6)
        public static final int STRAIGHT = 8;            // Mappls 7: Continue straight
        public static final int DESTINATION = 9;         // Mappls 8,9,10: Arrive / destination
        public static final int ARRIVE = 9;
        public static final int RAMP_RIGHT = 10;         // Mappls 75: Off-ramp right
        public static final int TURN_LEFT_ALT = 11;      // Mappls 11: Left T/cross variant
        public static final int TURN_RIGHT_ALT = 12;     // Mappls 12: Right T/cross variant
        public static final int END_OF_ROAD_LEFT = 13;   // Mappls 13: End of road left
        public static final int END_OF_ROAD_RIGHT = 14;  // Mappls 14: End of road right
        public static final int DEPART_SOUTHEAST = 15;   // Mappls 53: Head southeast
        public static final int DEPART_SOUTH = 16;       // Mappls 54: Head south
        public static final int DEPART_SOUTHWEST = 17;   // Mappls 55: Head southwest
        public static final int DEPART_WEST = 18;        // Mappls 56: Head west
        public static final int DEPART_NORTHWEST = 19;   // Mappls 57: Head northwest
        public static final int ROUNDABOUT_EXIT_1 = 20;  // Mappls 65: Roundabout LHT exit 1
        public static final int ROUNDABOUT_EXIT_2 = 21;  // Mappls 66: Roundabout LHT exit 2
        public static final int ROUNDABOUT_EXIT_3 = 22;  // Mappls 67: Roundabout LHT exit 3
        public static final int ROUNDABOUT_EXIT_4 = 23;  // Mappls 68: Roundabout LHT exit 4
        public static final int ROUNDABOUT_EXIT_5 = 24;  // Mappls 69: Roundabout LHT exit 5
        public static final int ROUNDABOUT_EXIT_6 = 25;  // Mappls 70: Roundabout LHT exit 6
        public static final int ROUNDABOUT_EXIT_7 = 26;  // Mappls 71: Roundabout LHT exit 7
        public static final int FORK_SLIGHT_LEFT = 27;   // Mappls 19: Fork keep left
        public static final int FORK_SLIGHT_RIGHT = 28;  // Mappls 20: Fork keep right
        public static final int FORK_SHARP_LEFT = 29;    // Mappls 17: Fork sharp left
        public static final int FORK_SHARP_RIGHT = 30;   // Mappls 18: Fork sharp right
        public static final int MERGE_LEFT = 31;         // Mappls 15,26,27,28: Slight continue/merge left
        public static final int MERGE_RIGHT = 32;        // Mappls 16,30,31: Slight continue/merge right
        public static final int CONTINUE_STRAIGHT = 33;  // Mappls 21: Continue straight
        public static final int CURVE_LEFT_LOOP = 34;    // Mappls 22: Winding bend left
        public static final int CURVE_LEFT_S = 35;       // Mappls 23: S-curve left
        public static final int CURVE_RIGHT_LOOP = 36;   // Mappls 24: Winding bend right
        public static final int CURVE_RIGHT_S = 37;      // Mappls 25: S-curve right
        public static final int RAMP_DEFAULT = 38;       // Mappls 73: Off-ramp left on segmented LCD (also 74 on TFT)
        public static final int U_TURN_ALT = 39;         // Mappls 41: U-turn LHT/India (CW / ic_step_41)
        public static final int DEPART_NORTH = 40;       // Mappls 50: Head north
        public static final int DEPART_NORTHEAST = 41;   // Mappls 51: Head northeast
        public static final int DEPART_EAST = 42;        // Mappls 52: Head east
        public static final int FERRY = 43;              // Mappls 36 (and d2 fallback): Take ferry
        public static final int RAMP_LEFT = 44;          // Mappls 74: Off-ramp left (identical to 38 on segmented LCD)
        public static final int ROUNDABOUT_ENTER = 45;   // Mappls 72: Enter roundabout / rotary
        public static final int NONE = 46;               // Blank icon (GPS lost/reroute)
        public static final int ROUNDABOUT_RHT_EXIT_2 = 47; // Mappls 59: TFT-only RHT exit 2 (blank on segmented LCD)
        public static final int ROUNDABOUT_RHT_EXIT_3 = 48; // Mappls 60: TFT-only RHT exit 3 (blank on segmented LCD)
        public static final int ROUNDABOUT_RHT_EXIT_4 = 49; // Mappls 61: TFT-only RHT exit 4 (blank on segmented LCD)
        public static final int ROUNDABOUT_RHT_EXIT_5 = 50; // Mappls 62: TFT-only RHT exit 5 (blank on segmented LCD)
        public static final int ROUNDABOUT_RHT_EXIT_6 = 51; // Mappls 63: TFT-only RHT exit 6 (blank on segmented LCD)
        public static final int ROUNDABOUT_RHT_EXIT_7 = 52; // Mappls 64: TFT-only RHT exit 7 (blank on segmented LCD)

        // Deprecated compatibility aliases
        @Deprecated
        public static final int U_TURN_RIGHT = 39;
    }

    /**
     * Returns a concise human-readable label for a cluster turn icon ID (used in logs and debug tester).
     */
    public static String getTurnIconLabel(int iconId) {
        switch (iconId) {
            case TurnIcon.TURN_LEFT: return "TURN_LEFT";
            case TurnIcon.SHARP_LEFT: return "SHARP_LEFT";
            case TurnIcon.SLIGHT_LEFT: return "SLIGHT_LEFT";
            case TurnIcon.TURN_RIGHT: return "TURN_RIGHT";
            case TurnIcon.SHARP_RIGHT: return "SHARP_RIGHT";
            case TurnIcon.SLIGHT_RIGHT: return "SLIGHT_RIGHT";
            case TurnIcon.U_TURN: return "U_TURN_CCW";
            case TurnIcon.STRAIGHT: return "STRAIGHT";
            case TurnIcon.DESTINATION: return "DESTINATION";
            case TurnIcon.RAMP_RIGHT: return "RAMP_RIGHT";
            case TurnIcon.TURN_LEFT_ALT: return "TURN_LEFT_ALT";
            case TurnIcon.TURN_RIGHT_ALT: return "TURN_RIGHT_ALT";
            case TurnIcon.END_OF_ROAD_LEFT: return "END_OF_ROAD_LEFT";
            case TurnIcon.END_OF_ROAD_RIGHT: return "END_OF_ROAD_RIGHT";
            case TurnIcon.DEPART_SOUTHEAST: return "DEPART_SE";
            case TurnIcon.DEPART_SOUTH: return "DEPART_S";
            case TurnIcon.DEPART_SOUTHWEST: return "DEPART_SW";
            case TurnIcon.DEPART_WEST: return "DEPART_W";
            case TurnIcon.DEPART_NORTHWEST: return "DEPART_NW";
            case TurnIcon.ROUNDABOUT_EXIT_1: return "ROUNDABOUT_1";
            case TurnIcon.ROUNDABOUT_EXIT_2: return "ROUNDABOUT_2";
            case TurnIcon.ROUNDABOUT_EXIT_3: return "ROUNDABOUT_3";
            case TurnIcon.ROUNDABOUT_EXIT_4: return "ROUNDABOUT_4";
            case TurnIcon.ROUNDABOUT_EXIT_5: return "ROUNDABOUT_5";
            case TurnIcon.ROUNDABOUT_EXIT_6: return "ROUNDABOUT_6";
            case TurnIcon.ROUNDABOUT_EXIT_7: return "ROUNDABOUT_7";
            case TurnIcon.FORK_SLIGHT_LEFT: return "FORK_LEFT";
            case TurnIcon.FORK_SLIGHT_RIGHT: return "FORK_RIGHT";
            case TurnIcon.FORK_SHARP_LEFT: return "FORK_SHARP_LEFT";
            case TurnIcon.FORK_SHARP_RIGHT: return "FORK_SHARP_RIGHT";
            case TurnIcon.MERGE_LEFT: return "MERGE_LEFT";
            case TurnIcon.MERGE_RIGHT: return "MERGE_RIGHT";
            case TurnIcon.CONTINUE_STRAIGHT: return "CONTINUE_STRAIGHT";
            case TurnIcon.CURVE_LEFT_LOOP: return "CURVE_LEFT_LOOP";
            case TurnIcon.CURVE_LEFT_S: return "CURVE_LEFT_S";
            case TurnIcon.CURVE_RIGHT_LOOP: return "CURVE_RIGHT_LOOP";
            case TurnIcon.CURVE_RIGHT_S: return "CURVE_RIGHT_S";
            case TurnIcon.RAMP_DEFAULT: return "RAMP_DEFAULT";
            case TurnIcon.U_TURN_ALT: return "U_TURN_CW_LHT";
            case TurnIcon.DEPART_NORTH: return "DEPART_N";
            case TurnIcon.DEPART_NORTHEAST: return "DEPART_NE";
            case TurnIcon.DEPART_EAST: return "DEPART_E";
            case TurnIcon.FERRY: return "FERRY";
            case TurnIcon.RAMP_LEFT: return "RAMP_LEFT";
            case TurnIcon.ROUNDABOUT_ENTER: return "ROUNDABOUT_ENTER";
            case TurnIcon.NONE: return "NONE";
            case TurnIcon.ROUNDABOUT_RHT_EXIT_2: return "ROUNDABOUT_RHT_2";
            case TurnIcon.ROUNDABOUT_RHT_EXIT_3: return "ROUNDABOUT_RHT_3";
            case TurnIcon.ROUNDABOUT_RHT_EXIT_4: return "ROUNDABOUT_RHT_4";
            case TurnIcon.ROUNDABOUT_RHT_EXIT_5: return "ROUNDABOUT_RHT_5";
            case TurnIcon.ROUNDABOUT_RHT_EXIT_6: return "ROUNDABOUT_RHT_6";
            case TurnIcon.ROUNDABOUT_RHT_EXIT_7: return "ROUNDABOUT_RHT_7";
            default: return "UNKNOWN_" + iconId;
        }
    }

    /**
     * Maps Mappls Maneuver ID to Suzuki Instrument Cluster Icon ID.
     * Table verified against decompiled Suzuki Ride Connect v8.5 (d2.java).
     *
     * @param mapplsId The maneuver lookup ID from Mappls SDK
     * @return The remapped Suzuki cluster icon ID (byte value)
     */
    public static int mapMapplsToClusterIcon(int mapplsId) {
        switch (mapplsId) {
            case 0:  return TurnIcon.TURN_LEFT;          // 1
            case 1:  return TurnIcon.SHARP_LEFT;         // 2
            case 2:  return TurnIcon.SLIGHT_LEFT;        // 3
            case 3:  return TurnIcon.TURN_RIGHT;         // 4
            case 4:  return TurnIcon.SHARP_RIGHT;        // 5
            case 5:  return TurnIcon.SLIGHT_RIGHT;       // 6
            case 6:  return TurnIcon.U_TURN;             // 7
            case 7:  return TurnIcon.STRAIGHT;           // 8
            case 8:
            case 9:
            case 10: return TurnIcon.DESTINATION;        // 9
            case 75: return TurnIcon.RAMP_RIGHT;         // 10
            case 11: return TurnIcon.TURN_LEFT_ALT;      // 11
            case 12: return TurnIcon.TURN_RIGHT_ALT;     // 12
            case 13: return TurnIcon.END_OF_ROAD_LEFT;   // 13
            case 14: return TurnIcon.END_OF_ROAD_RIGHT;  // 14
            case 53: return TurnIcon.DEPART_SOUTHEAST;   // 15
            case 54: return TurnIcon.DEPART_SOUTH;       // 16
            case 55: return TurnIcon.DEPART_SOUTHWEST;   // 17
            case 56: return TurnIcon.DEPART_WEST;        // 18
            case 57: return TurnIcon.DEPART_NORTHWEST;   // 19
            case 65: return TurnIcon.ROUNDABOUT_EXIT_1;  // 20
            case 66: return TurnIcon.ROUNDABOUT_EXIT_2;  // 21
            case 67: return TurnIcon.ROUNDABOUT_EXIT_3;  // 22
            case 68: return TurnIcon.ROUNDABOUT_EXIT_4;  // 23
            case 69: return TurnIcon.ROUNDABOUT_EXIT_5;  // 24
            case 70: return TurnIcon.ROUNDABOUT_EXIT_6;  // 25
            case 71: return TurnIcon.ROUNDABOUT_EXIT_7;  // 26
            case 19: return TurnIcon.FORK_SLIGHT_LEFT;   // 27
            case 20: return TurnIcon.FORK_SLIGHT_RIGHT;  // 28
            case 17: return TurnIcon.FORK_SHARP_LEFT;    // 29
            case 18: return TurnIcon.FORK_SHARP_RIGHT;   // 30
            case 15:
            case 26:
            case 27:
            case 28: return TurnIcon.MERGE_LEFT;         // 31
            case 16:
            case 30:
            case 31: return TurnIcon.MERGE_RIGHT;        // 32
            case 21: return TurnIcon.CONTINUE_STRAIGHT;  // 33
            case 22: return TurnIcon.CURVE_LEFT_LOOP;    // 34
            case 23: return TurnIcon.CURVE_LEFT_S;       // 35
            case 24: return TurnIcon.CURVE_RIGHT_LOOP;   // 36
            case 25: return TurnIcon.CURVE_RIGHT_S;      // 37
            case 73: return TurnIcon.RAMP_DEFAULT;       // 38
            case 41: return TurnIcon.U_TURN_ALT;         // 39
            case 50: return TurnIcon.DEPART_NORTH;       // 40
            case 51: return TurnIcon.DEPART_NORTHEAST;   // 41
            case 52: return TurnIcon.DEPART_EAST;        // 42
            case 36: return TurnIcon.FERRY;              // 43
            case 74: return TurnIcon.RAMP_LEFT;          // 44
            case 72: return TurnIcon.ROUNDABOUT_ENTER;   // 45
            case 58: return TurnIcon.NONE;               // 46 (44 on TFT; 46 is also NONE override)
            case 59: return TurnIcon.ROUNDABOUT_RHT_EXIT_2; // 47
            case 60: return TurnIcon.ROUNDABOUT_RHT_EXIT_3; // 48
            case 61: return TurnIcon.ROUNDABOUT_RHT_EXIT_4; // 49
            case 62: return TurnIcon.ROUNDABOUT_RHT_EXIT_5; // 50
            case 63: return TurnIcon.ROUNDABOUT_RHT_EXIT_6; // 51
            case 64: return TurnIcon.ROUNDABOUT_RHT_EXIT_7; // 52
            default: return TurnIcon.NONE;               // 46
        }
    }

    public static class FormattedDistance {
        public final String value;
        public final String unit;

        public FormattedDistance(String value, String unit) {
            this.value = value;
            this.unit = unit;
        }
    }

    /**
     * Safe distance formatting strictly producing 4 characters.
     * Matches decompiled protocol formatting rules.
     */
    public static FormattedDistance formatDistance(int distanceMeters) {
        String distStr;
        String unit;

        if (distanceMeters < 1000) {
            distStr = String.format(Locale.US, "%04d", Math.max(0, distanceMeters));
            unit = "M";
        } else {
            double km = distanceMeters / 1000.0;
            if (km < 9.95) {
                distStr = String.format(Locale.US, "%04.1f", km);
            } else if (km < 99.95) {
                distStr = String.format(Locale.US, "%04.1f", km);
            } else {
                distStr = String.format(Locale.US, "%04d", Math.min(9999, (int) Math.round(km)));
            }
            unit = "K";
        }

        if (distStr.length() > 4) {
            distStr = distStr.substring(0, 4);
        } else {
            while (distStr.length() < 4) {
                distStr = "0" + distStr;
            }
        }

        return new FormattedDistance(distStr, unit);
    }

    /**
     * Construct Navigation Packet (?1)
     * Sent to update turn-by-turn guidance on the cluster
     *
     * REVERSE-ENGINEERED STRUCTURE from decompiled Suzuki app (w0.java):
     * [0] = 0xA5 (Header)
     * [1] = '1' (Navigation packet type)
     * [2] = Maneuver Icon ID (byte)
     * [3] = 0xFF (padding)
     * [4-7] = Distance 1 in meters/km (4 ASCII digits, e.g., "0250")
     * [8] = Unit 1 ('M' for meters, 'K' for km)
     * [9-14] = ETA Time (6 ASCII digits, e.g., "0530PM")
     * [15-17] = 0xFF, 0xFF, 0xFF (padding)
     * [18-21] = Distance 2 (usually same as Distance 1)
     * [22] = Unit 2
     * [23] = Status 1 ('1' = normal, '2' = rerouting, '4' = GPS lost, '5' =
     * arrived)
     * [24] = Status 2 ('1' = active, '0' = exit)
     * [25-27] = 0xFF, 0xFF, 0xFF (padding)
     * [28] = Checksum
     * [29] = Footer (0x7F)
     *
     * @param distanceMeters       Distance to next maneuver
     * @param turnIconId           ID of the turn icon (Binary byte value)
     * @param etaStr               ETA time string (6 chars, e.g. "0530PM")
     * @param statusCode           Status code ("1"=normal, "2"=reroute, "4"=gps
     *                             lost, "5"=arrived)
     * @param usesInvertedChecksum Checksum type
     */
    public static byte[] buildNavigationPacket(int distanceMeters, int totalDistanceRemaining, int turnIconId, String etaStr, String statusCode,
            boolean usesInvertedChecksum) {
        return buildNavigationPacket(distanceMeters, totalDistanceRemaining, turnIconId, etaStr, statusCode, true, usesInvertedChecksum);
    }

    public static byte[] buildNavigationPacket(int distanceMeters, int totalDistanceRemaining, int turnIconId, String etaStr, String statusCode,
            boolean isActive, boolean usesInvertedChecksum) {
        DebugLogger.d("PacketBuilder", "Building ?1 packet: Dist=" + distanceMeters + "m, TotalDist=" + totalDistanceRemaining + "m, Icon=" + turnIconId + ", ETA="
                + etaStr + ", Status=" + statusCode + ", Active=" + isActive);

        byte[] packet = new byte[PACKET_SIZE];
        try {
            // 1. Prepare distance component
            FormattedDistance dist = formatDistance(distanceMeters);
            String distStr = dist.value;
            String unit = dist.unit;

            // Prepare total distance component
            FormattedDistance totalDist = formatDistance(totalDistanceRemaining);
            String totalDistStr = totalDist.value;
            String totalUnit = totalDist.unit;

            // ETA must be 6 chars. Pad if necessary.
            if (etaStr == null || etaStr.length() != 6) {
                etaStr = "1200PM";
            }

            String status1 = statusCode != null ? statusCode : "1";
            String status2 = isActive ? "1" : "0";

            // 2. Build base string (30 chars)
            // Indices: 0123 4567 8 901234 567 8901 2 3 4 567 8 9
            // Content: ?110 dist U ETA--- 000 tdst U S S 000 C F
            String payload = "?110" + distStr + unit + etaStr + "000" + totalDistStr + totalUnit + status1 + status2 + "00000";
            byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);

            // 3. Copy to packet array
            System.arraycopy(payloadBytes, 0, packet, 0, Math.min(payloadBytes.length, PACKET_SIZE));

            // 4. Manual overrides for binary/protocol logic
            packet[0] = HEADER; // 0xA5

            // Override icon to NONE (46) if status is not normal navigating (1, 3, or 5)
            // This prevents old turn arrows from persisting during reroute/gps lost states
            int effectiveIconId = turnIconId;
            if (!"1".equals(statusCode) && !"3".equals(statusCode) && !"5".equals(statusCode)) {
                effectiveIconId = TurnIcon.NONE;
            }

            packet[2] = (byte) effectiveIconId; // Real binary Maneuver Icon ID
            packet[3] = (byte) 0xFF;

            // Padding bytes 15-17
            packet[15] = (byte) 0xFF;
            packet[16] = (byte) 0xFF;
            packet[17] = (byte) 0xFF;

            // Padding bytes 25-27
            for (int i = 25; i <= 27; i++) {
                packet[i] = (byte) 0xFF;
            }

            // 5. Checksum & Footer
            packet[28] = calculateChecksum(packet, usesInvertedChecksum);
            packet[29] = FOOTER;

        } catch (Exception e) {
            DebugLogger.e("PacketBuilder", "Error building navigation packet", e);
        }
        return packet;
    }

}
