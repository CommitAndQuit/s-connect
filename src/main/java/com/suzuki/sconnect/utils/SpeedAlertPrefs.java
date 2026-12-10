package com.suzuki.sconnect.utils;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists the cluster "Speed Exceeding" settings.
 *
 * <p>The instrument cluster compares its own measured speed against the limit
 * sent in bytes [4..6] of the {@code ?3} heartbeat packet and shows a warning
 * when the vehicle crosses it. A value of {@code 0} disables the warning
 * (the packet builder encodes it as {@code FF FF FF}).
 */
public final class SpeedAlertPrefs {

    public static final String PREFS_NAME = "SConnectPrefs";
    public static final String KEY_ENABLED = "speed_alert_enabled";
    public static final String KEY_LIMIT_KMH = "speed_limit_kmh";

    public static final int MIN_LIMIT_KMH = 10;
    public static final int MAX_LIMIT_KMH = 180;
    public static final int DEFAULT_LIMIT_KMH = 60;

    private SpeedAlertPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static int getLimitKmh(Context context) {
        return clamp(prefs(context).getInt(KEY_LIMIT_KMH, DEFAULT_LIMIT_KMH));
    }

    public static void setLimitKmh(Context context, int limitKmh) {
        prefs(context).edit().putInt(KEY_LIMIT_KMH, clamp(limitKmh)).apply();
    }

    /**
     * Limit to embed in the {@code ?3} heartbeat, or {@code 0} when the alert
     * is disabled. The packet builder turns {@code 0} into {@code FF FF FF}.
     */
    public static int getHeartbeatLimitKmh(Context context) {
        return isEnabled(context) ? getLimitKmh(context) : 0;
    }

    private static int clamp(int limitKmh) {
        return Math.max(MIN_LIMIT_KMH, Math.min(MAX_LIMIT_KMH, limitKmh));
    }
}
