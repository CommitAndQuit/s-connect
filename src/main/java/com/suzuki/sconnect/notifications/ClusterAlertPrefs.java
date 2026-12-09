package com.suzuki.sconnect.notifications;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists user preferences for cluster notification forwarding.
 */
public final class ClusterAlertPrefs {

    public static final String PREFS_NAME = "SConnectPrefs";
    public static final String KEY_MASTER_ENABLED = "notif_master_enabled";
    public static final String KEY_INCOMING_CALLS = "notif_calls_enabled";
    public static final String KEY_MISSED_CALLS = "notif_missed_calls_enabled";
    public static final String KEY_WHATSAPP_CALLS = "notif_whatsapp_calls_enabled";
    public static final String KEY_WHATSAPP_MSGS = "notif_whatsapp_msgs_enabled";
    public static final String KEY_CONTACTS_ONLY = "notif_contacts_only";
    public static final String KEY_INVERTED_CHECKSUM = "usesInvertedChecksum";

    private ClusterAlertPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isMasterEnabled(Context context) {
        return prefs(context).getBoolean(KEY_MASTER_ENABLED, true);
    }

    public static boolean isIncomingCallsEnabled(Context context) {
        return isMasterEnabled(context) && prefs(context).getBoolean(KEY_INCOMING_CALLS, true);
    }

    public static boolean isMissedCallsEnabled(Context context) {
        return isMasterEnabled(context) && prefs(context).getBoolean(KEY_MISSED_CALLS, true);
    }

    public static boolean isWhatsAppCallsEnabled(Context context) {
        return isMasterEnabled(context) && prefs(context).getBoolean(KEY_WHATSAPP_CALLS, true);
    }

    public static boolean isWhatsAppMessagesEnabled(Context context) {
        return isMasterEnabled(context) && prefs(context).getBoolean(KEY_WHATSAPP_MSGS, true);
    }

    public static boolean isSavedContactsOnly(Context context) {
        return prefs(context).getBoolean(KEY_CONTACTS_ONLY, false);
    }

    public static boolean usesInvertedChecksum(Context context) {
        return prefs(context).getBoolean(KEY_INVERTED_CHECKSUM, false);
    }

    public static void setBoolean(Context context, String key, boolean value) {
        prefs(context).edit().putBoolean(key, value).apply();
    }
}
