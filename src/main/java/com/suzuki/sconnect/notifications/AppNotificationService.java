package com.suzuki.sconnect.notifications;

import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.services.NavigationService;
import com.suzuki.sconnect.utils.DebugLogger;
import com.suzuki.sconnect.utils.NavigationStateHolder;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Captures app notifications and live Google Maps turn-by-turn navigation notifications
 * to forward updates to the Suzuki instrument cluster.
 */
public class AppNotificationService extends NotificationListenerService {

    private static final String TAG = "NotificationService";

    private static final Set<String> ALLOWED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.whatsapp",
            "com.whatsapp.w4b", // WhatsApp Business
            "com.google.android.apps.messaging", // Google Messages
            "com.android.mms", // Default SMS
            "com.samsung.android.messaging" // Samsung SMS
    ));

    private boolean isBleReceiverRegistered = false;

    private final BroadcastReceiver bleStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !BleConnectionService.ACTION_STATE_CHANGE.equals(intent.getAction())) {
                return;
            }
            String state = intent.getStringExtra("state");
            if ("READY".equals(state)) {
                syncActiveGoogleMapsNavigation();
            } else if ("DISCONNECTED".equals(state)) {
                stopNavigationServiceIfRunning();
            }
        }
    };

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        registerBleStateReceiver();
        syncActiveGoogleMapsNavigation();
    }

    @Override
    public void onListenerDisconnected() {
        unregisterBleStateReceiver();
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        unregisterBleStateReceiver();
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) {
            return;
        }
        String packageName = sbn.getPackageName();
        if (packageName == null) {
            return;
        }

        if (GoogleMapsNotificationParser.GOOGLE_MAPS_PACKAGE.equals(packageName)) {
            handleGoogleMapsPosted(sbn);
            return;
        }

        if (!ALLOWED_PACKAGES.contains(packageName)) {
            return;
        }

        Notification notification = sbn.getNotification();
        if (notification == null) {
            return;
        }

        // Ignore ongoing/permanent notifications for messaging apps
        if ((notification.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
            return;
        }

        Bundle extras = notification.extras != null ? notification.extras : Bundle.EMPTY;
        String title = extras.getString(Notification.EXTRA_TITLE);
        String text = extras.getString(Notification.EXTRA_TEXT);

        DebugLogger.d(TAG, "Posted: " + packageName + " - " + title);

        int type = 1; // SMS/Default
        if (packageName.contains("whatsapp")) {
            type = 2;
        } else if (packageName.toLowerCase().contains("calendar")) {
            type = 3;
        }

        SharedPreferences prefs = getSharedPreferences("SConnectPrefs", MODE_PRIVATE);
        boolean usesInvertedChecksum = prefs.getBoolean("usesInvertedChecksum", false);

        int count = 1;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            int c = 0;
            if (active != null) {
                for (StatusBarNotification n : active) {
                    if (packageName.equals(n.getPackageName())) {
                        c++;
                    }
                }
            }
            if (c > 0) {
                count = c;
            }
        } catch (Exception ignored) {
        }

        String display = title != null ? title : (text != null ? text : "Message");
        byte[] packet = SuzukiPacketBuilder.buildNotificationPacket(display, count, type, usesInvertedChecksum);

        Intent intent = new Intent(BleConnectionService.ACTION_SEND_PACKET);
        intent.putExtra(BleConnectionService.EXTRA_PACKET, packet);
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !GoogleMapsNotificationParser.GOOGLE_MAPS_PACKAGE.equals(sbn.getPackageName())) {
            return;
        }
        if (!GoogleMapsNotificationParser.isGoogleMapsNavigationNotification(sbn)
                && hasActiveGoogleMapsNavNotification()) {
            return;
        }

        DebugLogger.i(TAG, "Google Maps navigation notification removed");
        NavigationStateHolder.getInstance().clear();

        if (NavigationService.isRunning()) {
            Intent stopIntent = new Intent(this, NavigationService.class);
            stopIntent.setAction(NavigationService.ACTION_GMAPS_NAV_STOP);
            startService(stopIntent);
        } else {
            Intent arrived = new Intent(NavigationService.ACTION_NAV_ARRIVED);
            arrived.setPackage(getPackageName());
            sendBroadcast(arrived);
        }
    }

    private void handleGoogleMapsPosted(StatusBarNotification sbn) {
        GoogleMapsNotificationParser.NavTurnData turn = GoogleMapsNotificationParser.parse(this, sbn);
        if (turn == null) {
            return;
        }

        DebugLogger.d(TAG, String.format("GMaps Nav: dist=%dm rem=%dm icon=%d eta=%s instr='%s'",
                turn.distanceMeters, turn.remainingRouteMeters, turn.turnIconId, turn.etaFormatted, turn.instruction));

        NavigationStateHolder.getInstance().setNavigationUpdate(
                turn.distanceMeters,
                turn.remainingRouteMeters,
                turn.turnIconId,
                turn.instruction,
                turn.etaFormatted,
                turn.isRerouting);

        Intent uiIntent = new Intent(NavigationService.ACTION_NAV_UPDATE);
        uiIntent.setPackage(getPackageName());
        uiIntent.putExtra(NavigationService.EXTRA_DISTANCE, turn.distanceMeters);
        uiIntent.putExtra(NavigationService.EXTRA_REMAINING_DISTANCE, turn.remainingRouteMeters);
        uiIntent.putExtra(NavigationService.EXTRA_TURN_ICON, turn.turnIconId);
        uiIntent.putExtra(NavigationService.EXTRA_INSTRUCTION, turn.instruction);
        uiIntent.putExtra(NavigationService.EXTRA_ETA, turn.etaFormatted);
        uiIntent.putExtra(NavigationService.EXTRA_REROUTING, turn.isRerouting);
        sendBroadcast(uiIntent);

        if (BleConnectionService.isClusterReady) {
            Intent serviceIntent = new Intent(this, NavigationService.class);
            serviceIntent.setAction(NavigationService.ACTION_GMAPS_NAV_UPDATE);
            serviceIntent.putExtra(NavigationService.EXTRA_DISTANCE, turn.distanceMeters);
            serviceIntent.putExtra(NavigationService.EXTRA_REMAINING_DISTANCE, turn.remainingRouteMeters);
            serviceIntent.putExtra(NavigationService.EXTRA_TURN_ICON, turn.turnIconId);
            serviceIntent.putExtra(NavigationService.EXTRA_INSTRUCTION, turn.instruction);
            serviceIntent.putExtra(NavigationService.EXTRA_ETA, turn.etaFormatted);
            serviceIntent.putExtra(NavigationService.EXTRA_REROUTING, turn.isRerouting);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !NavigationService.isRunning()) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
        }
    }

    private void syncActiveGoogleMapsNavigation() {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) {
                return;
            }
            for (StatusBarNotification sbn : active) {
                if (GoogleMapsNotificationParser.isGoogleMapsNavigationNotification(sbn)) {
                    handleGoogleMapsPosted(sbn);
                    return;
                }
            }
        } catch (Exception e) {
            DebugLogger.w(TAG, "Unable to inspect active notifications: " + e.getMessage());
        }
    }

    private boolean hasActiveGoogleMapsNavNotification() {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) {
                return false;
            }
            for (StatusBarNotification sbn : active) {
                if (GoogleMapsNotificationParser.isGoogleMapsNavigationNotification(sbn)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void stopNavigationServiceIfRunning() {
        if (NavigationService.isRunning()) {
            Intent stopIntent = new Intent(this, NavigationService.class);
            stopIntent.setAction(NavigationService.ACTION_GMAPS_NAV_STOP);
            startService(stopIntent);
        }
    }

    private void registerBleStateReceiver() {
        if (isBleReceiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter(BleConnectionService.ACTION_STATE_CHANGE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bleStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(bleStateReceiver, filter);
        }
        isBleReceiverRegistered = true;
    }

    private void unregisterBleStateReceiver() {
        if (!isBleReceiverRegistered) {
            return;
        }
        try {
            unregisterReceiver(bleStateReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        isBleReceiverRegistered = false;
    }
}
