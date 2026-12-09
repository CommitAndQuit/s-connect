package com.suzuki.sconnect.notifications;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java classifier and unread counter for WhatsApp messages,
 * WhatsApp voice calls, WhatsApp missed calls, and Dialer/Telecom call notifications.
 */
public final class ClusterNotificationParser {

    public static final Set<String> WHATSAPP_PACKAGES = new HashSet<>(Arrays.asList(
            "com.whatsapp",
            "com.whatsapp.w4b"
    ));

    public static final Set<String> DIALER_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.server.telecom",
            "com.android.dialer",
            "com.android.incallui",
            "com.google.android.dialer",
            "com.samsung.android.dialer",
            "com.samsung.android.incallui",
            "com.miui.dialer",
            "com.oneplus.dialer",
            "com.coloros.phone",
            "com.oplus.phone"
    ));

    /** Categories that are never regular incoming messages. */
    private static final Set<String> NON_MESSAGE_CATEGORIES = new HashSet<>(Arrays.asList(
            "call",
            "email",
            "event",
            "missed_call",
            "navigation",
            "news",
            "progress",
            "promo",
            "recommendation",
            "reminder",
            "service",
            "social",
            "status",
            "stopwatch",
            "system",
            "transport"
    ));

    public enum EventKind {
        NONE,
        WHATSAPP_INCOMING_CALL,
        WHATSAPP_ONGOING_CALL,
        WHATSAPP_MISSED_CALL,
        WHATSAPP_MESSAGE,
        DIALER_ACTIVE_CALL,
        DIALER_MISSED_CALL
    }

    public static final class ParsedNotification {
        public final EventKind kind;
        public final String senderName;

        public ParsedNotification(EventKind kind, String senderName) {
            this.kind = kind;
            this.senderName = senderName != null ? senderName : "";
        }
    }

    private ClusterNotificationParser() {
    }

    public static boolean isWhatsAppPackage(String packageName) {
        return packageName != null && WHATSAPP_PACKAGES.contains(packageName);
    }

    public static boolean isDialerPackage(String packageName) {
        return packageName != null && DIALER_PACKAGES.contains(packageName);
    }

    public static ParsedNotification classify(
            String packageName,
            String category,
            int flags,
            boolean isGroupSummary,
            boolean isOngoing,
            String title,
            String text,
            String latestMessagingSender,
            boolean hasGroupCallExtra,
            boolean hasVideoCallExtra) {

        if (packageName == null || isGroupSummary) {
            return new ParsedNotification(EventKind.NONE, "");
        }

        String safeTitle = stripGroupCountSuffix(title);
        String safeText = text != null ? text.trim() : "";
        String lowerText = safeText.toLowerCase(Locale.US);
        String lowerTitle = safeTitle.toLowerCase(Locale.US);

        if (isDialerPackage(packageName)) {
            if ("missed_call".equals(category)
                    || lowerTitle.contains("missed call") || lowerText.contains("missed call")) {
                return new ParsedNotification(EventKind.DIALER_MISSED_CALL, safeTitle);
            }
            if ("call".equals(category) || lowerText.contains("incoming") || lowerText.contains("ringing")) {
                return new ParsedNotification(EventKind.DIALER_ACTIVE_CALL, safeTitle);
            }
            return new ParsedNotification(EventKind.NONE, "");
        }

        if (!isWhatsAppPackage(packageName)) {
            return new ParsedNotification(EventKind.NONE, "");
        }

        // Ignore WhatsApp video calls and group voice calls (matches official app)
        if (hasGroupCallExtra || hasVideoCallExtra
                || lowerText.contains("video call")
                || lowerText.contains("group voice call")
                || lowerTitle.contains("video call")) {
            return new ParsedNotification(EventKind.NONE, "");
        }

        // Missed call
        if (lowerText.contains("missed call") || lowerText.contains("missed voice call")
                || lowerTitle.contains("missed call") || lowerTitle.contains("missed voice call")) {
            return new ParsedNotification(EventKind.WHATSAPP_MISSED_CALL, safeTitle);
        }

        // Voice calls (checked BEFORE ongoing flag rejection)
        if (lowerText.contains("ongoing") && lowerText.contains("call")) {
            return new ParsedNotification(EventKind.WHATSAPP_ONGOING_CALL, safeTitle);
        }
        if ("call".equals(category) || (lowerText.contains("incoming") && lowerText.contains("call"))) {
            return new ParsedNotification(EventKind.WHATSAPP_INCOMING_CALL, safeTitle);
        }

        if (isOngoing) {
            return new ParsedNotification(EventKind.NONE, "");
        }

        // Avoid treating status/story/system notifications as chat messages.
        if (category != null && NON_MESSAGE_CATEGORIES.contains(category)) {
            return new ParsedNotification(EventKind.NONE, "");
        }

        // Regular WhatsApp message (prefer individual sender from MessagingStyle in group chats)
        String sender = (latestMessagingSender != null && !latestMessagingSender.trim().isEmpty())
                ? latestMessagingSender.trim()
                : safeTitle;
        if (sender.isEmpty()) {
            return new ParsedNotification(EventKind.NONE, "");
        }
        return new ParsedNotification(EventKind.WHATSAPP_MESSAGE, sender);
    }

    public static String stripGroupCountSuffix(String title) {
        if (title == null) {
            return "";
        }
        String trimmed = title.trim();
        return trimmed.replaceAll("\\s*\\(\\d+\\s+messages?\\)$", "").trim();
    }

    /**
     * Tracks active WhatsApp message notifications by notification key to compute
     * accurate unread counts and latest remaining sender on dismissal.
     */
    public static final class UnreadCounter {
        private final Map<String, Set<String>> activeKeys = new HashMap<>();

        public synchronized int recalculate(List<ActiveMessageEntry> activeEntries) {
            Set<String> presentKeys = new HashSet<>();
            for (ActiveMessageEntry entry : activeEntries) {
                if (entry == null || entry.key == null) {
                    continue;
                }
                presentKeys.add(entry.key);
                Set<String> fingerprints = activeKeys.get(entry.key);
                if (fingerprints == null) {
                    fingerprints = new HashSet<>();
                    activeKeys.put(entry.key, fingerprints);
                }
                if (entry.fingerprints != null && !entry.fingerprints.isEmpty()) {
                    fingerprints.addAll(entry.fingerprints);
                } else {
                    fingerprints.add("single:" + entry.postTimeMs);
                }
            }
            activeKeys.keySet().retainAll(presentKeys);

            int total = 0;
            for (Set<String> set : activeKeys.values()) {
                total += set.size();
            }
            return total;
        }

        public synchronized void clear() {
            activeKeys.clear();
        }
    }

    public static final class ActiveMessageEntry {
        public final String key;
        public final long postTimeMs;
        public final List<String> fingerprints;

        public ActiveMessageEntry(String key, long postTimeMs, List<String> fingerprints) {
            this.key = key;
            this.postTimeMs = postTimeMs;
            this.fingerprints = fingerprints;
        }
    }
}
