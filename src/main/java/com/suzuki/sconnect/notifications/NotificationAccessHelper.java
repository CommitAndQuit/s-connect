package com.suzuki.sconnect.notifications;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * Checks and requests Android Notification Listener access for {@link AppNotificationService}.
 */
public final class NotificationAccessHelper {

    private NotificationAccessHelper() {
    }

    /**
     * Checks whether Notification Listener access is granted.
     * Uses NotificationManager.isNotificationListenerAccessGranted on API 27+ because
     * Settings.Secure may omit listeners granted via modern Android permission flows.
     */
    public static boolean isGranted(Context context) {
        if (context == null) {
            return false;
        }
        ComponentName component = new ComponentName(context, AppNotificationService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm != null) {
                return nm.isNotificationListenerAccessGranted(component);
            }
        }
        String flat = Settings.Secure.getString(
                context.getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) {
            return false;
        }
        for (String entry : flat.split(":")) {
            if (component.equals(ComponentName.unflattenFromString(entry))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Opens system Notification Access settings.
     */
    public static void openSettings(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        if (!(context instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }
}
