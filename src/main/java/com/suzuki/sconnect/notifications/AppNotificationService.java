package com.suzuki.sconnect.notifications;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.data.FuelRefillRepository;
import com.suzuki.sconnect.services.NavigationService;
import com.suzuki.sconnect.ui.activities.FuelEconomyActivity;
import com.suzuki.sconnect.utils.DebugLogger;
import com.suzuki.sconnect.utils.NavigationStateHolder;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Captures app notifications and live Google Maps turn-by-turn navigation notifications
 * to forward updates to the Suzuki instrument cluster.
 */
public class AppNotificationService extends NotificationListenerService {

    private static final String TAG = "NotificationService";
    private static final String FUEL_CHANNEL_ID = "fuel_refill_channel";
    private static final int FUEL_NOTIFICATION_ID = 4201;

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

        boolean isAllowedMessaging = ALLOWED_PACKAGES.contains(packageName);
        boolean isHpPayApp = HpPayNotificationParser.isHpPayPackage(packageName);
        if (!isAllowedMessaging && !isHpPayApp) {
            return;
        }

        Notification notification = sbn.getNotification();
        if (notification == null) {
            return;
        }

        // Ignore ongoing/permanent and group summary notifications
        if ((notification.flags & Notification.FLAG_ONGOING_EVENT) != 0
                || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }

        Bundle extras = notification.extras != null ? notification.extras : Bundle.EMPTY;
        String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
        String body = extractBestNotificationBody(extras);

        handleHpPayNotification(packageName, title, body, sbn.getPostTime());

        if (!isAllowedMessaging) {
            return;
        }

        String text = charSeqToString(extras.getCharSequence(Notification.EXTRA_TEXT));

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

        String display = !title.isEmpty() ? title : (!text.isEmpty() ? text : "Message");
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

    private void handleHpPayNotification(String packageName, String title, String body, long postTimeMs) {
        long eventTimeMs = postTimeMs > 0 ? postTimeMs : System.currentTimeMillis();
        HpPayNotificationParser.ParseResult parsed =
                HpPayNotificationParser.parse(packageName, title, body, eventTimeMs);
        if (parsed == null) {
            return;
        }

        int preferredOdo = FuelRefillRepository.getPreferredOdometer(this);
        if (parsed.type == HpPayNotificationParser.Type.LITRES) {
            String savedId = FuelRefillRepository.saveAutoHpPayRefill(
                    eventTimeMs, preferredOdo, parsed.litres, parsed.dedupKey);
            if (savedId == null) {
                return;
            }
            DebugLogger.i(TAG, String.format(Locale.US,
                    "Auto-logged HP Pay refill: %.2f L at ODO %d km", parsed.litres, preferredOdo));

            Intent broadcast = new Intent(FuelRefillRepository.ACTION_REFILL_UPDATED);
            broadcast.setPackage(getPackageName());
            sendBroadcast(broadcast);

            Intent tapIntent = new Intent(this, FuelEconomyActivity.class);
            tapIntent.putExtra(FuelEconomyActivity.EXTRA_CONFIRM_REFILL_ID, savedId);
            String notifTitle = String.format(Locale.US, "HP Pay Refuel Logged: %.2f L", parsed.litres);
            String notifBody = preferredOdo > 0
                    ? String.format(Locale.US, "ODO pre-filled: %,d km. Tap to confirm or mark Full Tank.", preferredOdo)
                    : "Tap to enter odometer reading or mark Full Tank.";
            postFuelNotification(notifTitle, notifBody, tapIntent);
        } else if (parsed.type == HpPayNotificationParser.Type.PAYMENT_ONLY) {
            if (!FuelRefillRepository.shouldNotifyPaymentOnly(this, parsed.dedupKey, eventTimeMs)) {
                return;
            }
            DebugLogger.i(TAG, String.format(Locale.US,
                    "HP Pay payment detected (Rs %.2f, no litres)", parsed.amountRs));

            Intent tapIntent = new Intent(this, FuelEconomyActivity.class);
            tapIntent.putExtra(FuelEconomyActivity.EXTRA_OPEN_ADD_SHEET, true);
            tapIntent.putExtra(FuelEconomyActivity.EXTRA_PREFILL_TIMESTAMP_MS, eventTimeMs);
            tapIntent.putExtra(FuelEconomyActivity.EXTRA_PREFILL_ODO, preferredOdo);
            String notifTitle = String.format(Locale.US, "HP Pay Refuel Detected (₹%.0f)", parsed.amountRs);
            String notifBody = preferredOdo > 0
                    ? String.format(Locale.US, "ODO pre-filled: %,d km. Tap to enter litres.", preferredOdo)
                    : "Tap to enter litres & odometer.";
            postFuelNotification(notifTitle, notifBody, tapIntent);
        }
    }

    private void postFuelNotification(String title, String body, Intent targetIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    FUEL_CHANNEL_ID,
                    "Fuel Refill Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Notifications for parsed HP Pay fuel refills");
            manager.createNotificationChannel(channel);
        }

        targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                FUEL_NOTIFICATION_ID,
                targetIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, FUEL_CHANNEL_ID)
                .setSmallIcon(com.suzuki.sconnect.R.drawable.ic_fuel)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build();
        manager.notify(FUEL_NOTIFICATION_ID, notification);
    }

    private static String extractBestNotificationBody(Bundle extras) {
        if (extras == null) {
            return "";
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages != null && messages.length > 0 && messages[messages.length - 1] instanceof Bundle) {
                Bundle latest = (Bundle) messages[messages.length - 1];
                String msgText = charSeqToString(latest.getCharSequence("text"));
                if (!msgText.isEmpty()) {
                    return msgText;
                }
            }
        }
        String bigText = charSeqToString(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
        if (!bigText.isEmpty()) {
            return bigText;
        }
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0) {
            String lastLine = charSeqToString(lines[lines.length - 1]);
            if (!lastLine.isEmpty()) {
                return lastLine;
            }
        }
        return charSeqToString(extras.getCharSequence(Notification.EXTRA_TEXT));
    }

    private static String charSeqToString(CharSequence cs) {
        return cs != null ? cs.toString().trim() : "";
    }
}
