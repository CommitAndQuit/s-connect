package com.suzuki.sconnect.notifications;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.ContactsContract;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Captures app notifications and live Google Maps turn-by-turn navigation notifications
 * to forward updates to the Suzuki instrument cluster.
 */
public class AppNotificationService extends NotificationListenerService {

    private static final String TAG = "NotificationService";
    private static final String FUEL_CHANNEL_ID = "fuel_refill_channel";
    private static final int FUEL_NOTIFICATION_ID = 4201;

    /** NotificationListenerService.REASON_BUNDLE_DISMISSED (added in API 37). */
    private static final int REASON_BUNDLE_DISMISSED_API_37 = 24;
    private static final long RECENT_POST_TTL_MS = 10_000L;
    private static final int RECENT_POST_MAX_ENTRIES = 200;

    private static volatile boolean listenerConnected = false;

    private final ClusterNotificationParser.UnreadCounter unreadCounter =
            new ClusterNotificationParser.UnreadCounter();
    private final Map<String, Long> recentPostedKeys = new HashMap<>();
    private final Set<String> activeWhatsAppMissedKeys = new HashSet<>();
    private final Set<String> activeDialerMissedKeys = new HashSet<>();
    private final Map<String, Boolean> contactCache = new HashMap<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long lastWhatsAppMissedEmitMs = 0L;

    private boolean hasLastDispatchedNav = false;
    private int lastNavDistance = -1;
    private int lastNavRemaining = -1;
    private int lastNavIcon = -1;
    private String lastNavEta = "";
    private boolean lastNavRerouting = false;
    private String lastNavInstruction = "";

    private boolean isBleReceiverRegistered = false;

    private final BroadcastReceiver bleStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !BleConnectionService.ACTION_STATE_CHANGE.equals(intent.getAction())) {
                return;
            }
            String state = intent.getStringExtra("state");
            if ("READY".equals(state)) {
                hasLastDispatchedNav = false;
                syncActiveGoogleMapsNavigation();
            } else if ("DISCONNECTED".equals(state)) {
                // Drop per-notification bookkeeping so stale keys cannot clear a
                // fresh alert after the cluster reconnects.
                activeWhatsAppMissedKeys.clear();
                activeDialerMissedKeys.clear();
                recentPostedKeys.clear();
                hasLastDispatchedNav = false;
                stopNavigationServiceIfRunning();
            }
        }
    };

    /**
     * Asks Android to rebind the notification listener when permission is granted
     * but the system has unbound the service in the background.
     */
    public static void requestRebindIfNeeded(Context context) {
        if (context == null || listenerConnected) {
            return;
        }
        if (!NotificationAccessHelper.isGranted(context)) {
            return;
        }
        try {
            ComponentName component = new ComponentName(context, AppNotificationService.class);
            NotificationListenerService.requestRebind(component);
            DebugLogger.i(TAG, "Requested NotificationListenerService rebind");
        } catch (Exception e) {
            DebugLogger.w(TAG, "Failed to request listener rebind: " + e.getMessage());
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        listenerConnected = true;
        registerBleStateReceiver();
        syncActiveGoogleMapsNavigation();
    }

    @Override
    public void onListenerDisconnected() {
        listenerConnected = false;
        unregisterBleStateReceiver();
        if (NotificationAccessHelper.isGranted(this)) {
            try {
                NotificationListenerService.requestRebind(
                        new ComponentName(this, AppNotificationService.class));
                DebugLogger.w(TAG, "Listener disconnected while access granted; requested rebind");
            } catch (Exception e) {
                DebugLogger.w(TAG, "Failed to request rebind on disconnect: " + e.getMessage());
            }
        }
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        listenerConnected = false;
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

        boolean isWhatsApp = ClusterNotificationParser.isWhatsAppPackage(packageName);
        boolean isDialer = ClusterNotificationParser.isDialerPackage(packageName);
        boolean isHpPayApp = HpPayNotificationParser.isHpPayPackage(packageName);
        if (!isWhatsApp && !isDialer && !isHpPayApp) {
            return;
        }

        Notification notification = sbn.getNotification();
        if (notification == null) {
            return;
        }

        Bundle extras = notification.extras != null ? notification.extras : Bundle.EMPTY;
        String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
        String body = extractBestNotificationBody(extras);
        boolean isGroupSummary = (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        boolean isOngoing = (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0;

        if (isHpPayApp && !isOngoing && !isGroupSummary) {
            handleHpPayNotification(packageName, title, body, sbn.getPostTime());
            return;
        }

        handleClusterNotification(sbn, classifyNotification(sbn));
    }

    private ClusterNotificationParser.ParsedNotification classifyNotification(StatusBarNotification sbn) {
        Notification notification = sbn.getNotification();
        if (notification == null) {
            return new ClusterNotificationParser.ParsedNotification(
                    ClusterNotificationParser.EventKind.NONE, "");
        }
        Bundle extras = notification.extras != null ? notification.extras : Bundle.EMPTY;
        String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
        String body = extractBestNotificationBody(extras);
        boolean isGroupSummary = (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        boolean isOngoing = (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        return ClusterNotificationParser.classify(
                sbn.getPackageName(),
                notification.category,
                notification.flags,
                isGroupSummary,
                isOngoing,
                title,
                body,
                extractLatestMessagingSender(extras),
                extras.containsKey("isGroupCall"),
                extras.containsKey("video_call"));
    }

    private static boolean isCallEvent(ClusterNotificationParser.EventKind kind) {
        return kind == ClusterNotificationParser.EventKind.WHATSAPP_INCOMING_CALL
                || kind == ClusterNotificationParser.EventKind.WHATSAPP_ONGOING_CALL
                || kind == ClusterNotificationParser.EventKind.WHATSAPP_MISSED_CALL
                || kind == ClusterNotificationParser.EventKind.DIALER_ACTIVE_CALL
                || kind == ClusterNotificationParser.EventKind.DIALER_MISSED_CALL;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap, int reason) {
        if (sbn == null) {
            return;
        }
        String packageName = sbn.getPackageName();
        if (GoogleMapsNotificationParser.GOOGLE_MAPS_PACKAGE.equals(packageName)) {
            boolean bundleDismissed = Build.VERSION.SDK_INT >= 37
                    && reason == REASON_BUNDLE_DISMISSED_API_37;
            if (!bundleDismissed) {
                onNotificationRemoved(sbn);
            }
            return;
        }

        ClusterAlertState state = ClusterAlertState.getInstance();
        ClusterNotificationParser.ParsedNotification removed = classifyNotification(sbn);
        boolean callRemoval = isCallEvent(removed.kind);

        // A dismissed call notification is itself a definitive end-of-ring event.
        // Clear the guard instead of letting it suppress every later removal.
        if (state.isCallGuardActive() && !callRemoval) {
            return;
        }
        if (callRemoval) {
            state.setCallGuardActive(false);
        }

        boolean bundleDismissed = Build.VERSION.SDK_INT >= 37
                && reason == REASON_BUNDLE_DISMISSED_API_37;
        if (bundleDismissed) {
            return;
        }

        String key = sbn.getKey();
        if (key != null && activeWhatsAppMissedKeys.remove(key)) {
            int remaining = state.removeWhatsAppMissedCall(key);
            if (remaining == 0 && BleConnectionService.isClusterReady) {
                boolean usesInverted = ClusterAlertPrefs.usesInvertedChecksum(this);
                state.pulseClearMissedCall(usesInverted);
                sendClusterPacket(SuzukiPacketBuilder.buildMissedCallPacket("", 0, 'W', usesInverted), 3);
            }
            return;
        }

        if (key != null && activeDialerMissedKeys.remove(key)) {
            state.setCellularMissedCount(0);
            if (BleConnectionService.isClusterReady) {
                boolean usesInverted = ClusterAlertPrefs.usesInvertedChecksum(this);
                state.pulseClearMissedCall(usesInverted);
                sendClusterPacket(SuzukiPacketBuilder.buildMissedCallPacket("", 0, 'N', usesInverted), 3);
            }
            return;
        }

        // Only an actual message notification should update/clear the message display.
        if (removed.kind == ClusterNotificationParser.EventKind.WHATSAPP_MESSAGE
                && ClusterNotificationParser.isWhatsAppPackage(packageName)
                && BleConnectionService.isClusterReady
                && ClusterAlertPrefs.isWhatsAppMessagesEnabled(this)) {
            int remainingCount = recalculateActiveWhatsAppCount();
            String latestSender = findLatestActiveWhatsAppSender();
            boolean usesInverted = ClusterAlertPrefs.usesInvertedChecksum(this);
            sendClusterPacket(SuzukiPacketBuilder.buildNotificationPacket(
                    latestSender, remainingCount, 'W', true, usesInverted), 1);
            if (remainingCount == 0) {
                ClusterAlertState.getInstance().pulseClearMessages();
            }
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !GoogleMapsNotificationParser.GOOGLE_MAPS_PACKAGE.equals(sbn.getPackageName())) {
            return;
        }
        // Only stop navigation if no other valid Google Maps navigation notification remains.
        if (hasActiveGoogleMapsNavNotification(sbn.getKey())) {
            return;
        }

        DebugLogger.i(TAG, "Google Maps navigation notification removed");
        hasLastDispatchedNav = false;
        NavigationStateHolder.getInstance().clear();

        if (NavigationService.isRunning()) {
            Intent stopIntent = new Intent(this, NavigationService.class);
            stopIntent.setAction(NavigationService.ACTION_GMAPS_NAV_STOP);
            try {
                startService(stopIntent);
            } catch (Exception e) {
                DebugLogger.w(TAG, "Unable to stop NavigationService: " + e.getMessage());
            }
        } else {
            Intent arrived = new Intent(NavigationService.ACTION_NAV_ARRIVED);
            arrived.setPackage(getPackageName());
            sendBroadcast(arrived);
        }
    }

    private void handleClusterNotification(StatusBarNotification sbn,
            ClusterNotificationParser.ParsedNotification parsed) {
        if (parsed.kind == ClusterNotificationParser.EventKind.NONE) {
            return;
        }

        ClusterAlertState alertState = ClusterAlertState.getInstance();
        boolean usesInverted = ClusterAlertPrefs.usesInvertedChecksum(this);

        switch (parsed.kind) {
            case DIALER_ACTIVE_CALL:
                alertState.setLastDialerCaller(parsed.senderName, System.currentTimeMillis());
                break;

            case DIALER_MISSED_CALL:
                if (sbn.getKey() != null) {
                    activeDialerMissedKeys.add(sbn.getKey());
                }
                break;

            case WHATSAPP_INCOMING_CALL:
                alertState.setCallGuardActive(true);
                if (BleConnectionService.isClusterReady
                        && ClusterAlertPrefs.isWhatsAppCallsEnabled(this)) {
                    sendClusterPacket(SuzukiPacketBuilder.buildCallPacket(
                            parsed.senderName, 'W', 1, usesInverted), 3);
                }
                break;

            case WHATSAPP_ONGOING_CALL:
                alertState.setCallGuardActive(false);
                if (BleConnectionService.isClusterReady
                        && ClusterAlertPrefs.isWhatsAppCallsEnabled(this)) {
                    sendClusterPacket(SuzukiPacketBuilder.buildCallPacket(
                            parsed.senderName, 'W', 2, usesInverted), 3);
                }
                break;

            case WHATSAPP_MISSED_CALL:
                mainHandler.postDelayed(() -> alertState.setCallGuardActive(false), 1000L);
                long now = System.currentTimeMillis();
                if (now - lastWhatsAppMissedEmitMs < 1000L) {
                    return;
                }
                lastWhatsAppMissedEmitMs = now;
                String missedKey = sbn.getKey();
                if (missedKey != null) {
                    activeWhatsAppMissedKeys.add(missedKey);
                }
                int missedCount = alertState.addWhatsAppMissedCall(missedKey);
                if (BleConnectionService.isClusterReady
                        && ClusterAlertPrefs.isWhatsAppCallsEnabled(this)
                        && ClusterAlertPrefs.isMissedCallsEnabled(this)) {
                    sendClusterPacket(SuzukiPacketBuilder.buildMissedCallPacket(
                            parsed.senderName, missedCount, 'W', usesInverted), 3);
                }
                break;

            case WHATSAPP_MESSAGE:
                if (!BleConnectionService.isClusterReady
                        || !ClusterAlertPrefs.isWhatsAppMessagesEnabled(this)) {
                    return;
                }
                if (ClusterAlertPrefs.isSavedContactsOnly(this) && !isSavedContact(parsed.senderName)) {
                    DebugLogger.d(TAG, "Ignoring unsaved WhatsApp sender: " + parsed.senderName);
                    return;
                }
                String key = sbn.getKey();
                if (key != null) {
                    long nowMsg = System.currentTimeMillis();
                    Long lastPost = recentPostedKeys.get(key);
                    if (lastPost != null && (nowMsg - lastPost) < 1000L) {
                        return;
                    }
                    pruneRecentPostedKeys(nowMsg);
                    recentPostedKeys.put(key, nowMsg);
                }
                alertState.clearMessagePulse();
                int totalCount = Math.max(1, recalculateActiveWhatsAppCount());
                sendClusterPacket(SuzukiPacketBuilder.buildNotificationPacket(
                        parsed.senderName, totalCount, 'W', false, usesInverted), 1);
                break;

            case NONE:
            default:
                break;
        }
    }

    private int recalculateActiveWhatsAppCount() {
        List<ClusterNotificationParser.ActiveMessageEntry> entries = new ArrayList<>();
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (!ClusterNotificationParser.isWhatsAppPackage(sbn.getPackageName())) {
                        continue;
                    }
                    Notification n = sbn.getNotification();
                    if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                            || (n.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
                        continue;
                    }
                    Bundle extras = n.extras != null ? n.extras : Bundle.EMPTY;
                    String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
                    String body = extractBestNotificationBody(extras);
                    ClusterNotificationParser.ParsedNotification p = ClusterNotificationParser.classify(
                            sbn.getPackageName(), n.category, n.flags, false, false,
                            title, body, extractLatestMessagingSender(extras),
                            extras.containsKey("isGroupCall"), extras.containsKey("video_call"));
                    if (p.kind != ClusterNotificationParser.EventKind.WHATSAPP_MESSAGE) {
                        continue;
                    }
                    entries.add(new ClusterNotificationParser.ActiveMessageEntry(
                            sbn.getKey(), sbn.getPostTime(), extractMessageFingerprints(extras, sbn.getPostTime())));
                }
            }
        } catch (Exception e) {
            DebugLogger.w(TAG, "Error recalculating WhatsApp unread count: " + e.getMessage());
        }
        return unreadCounter.recalculate(entries);
    }

    private String findLatestActiveWhatsAppSender() {
        long latestPost = 0L;
        String latestSender = "";
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (!ClusterNotificationParser.isWhatsAppPackage(sbn.getPackageName())) {
                        continue;
                    }
                    Notification n = sbn.getNotification();
                    if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                            || (n.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
                        continue;
                    }
                    Bundle extras = n.extras != null ? n.extras : Bundle.EMPTY;
                    String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
                    String sender = extractLatestMessagingSender(extras);
                    String resolved = !sender.isEmpty() ? sender
                            : ClusterNotificationParser.stripGroupCountSuffix(title);
                    if (!resolved.isEmpty() && sbn.getPostTime() > latestPost) {
                        latestPost = sbn.getPostTime();
                        latestSender = resolved;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return latestSender;
    }

    private List<String> extractMessageFingerprints(Bundle extras, long postTimeMs) {
        List<String> list = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages != null && messages.length > 0) {
                for (Parcelable p : messages) {
                    if (p instanceof Bundle) {
                        Bundle b = (Bundle) p;
                        list.add("msg:" + charSeqToString(b.getCharSequence("text")) + "@" + b.getLong("time"));
                    }
                }
                if (!list.isEmpty()) {
                    return list;
                }
            }
        }
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0) {
            for (CharSequence line : lines) {
                list.add("line:" + charSeqToString(line));
            }
            return list;
        }
        int unread = extras.getInt("android.conversationUnreadMessageCount", 0);
        if (unread > 0) {
            for (int i = 0; i < unread; i++) {
                list.add("conv:" + i);
            }
            return list;
        }
        list.add("single:" + postTimeMs + ":" + charSeqToString(extras.getCharSequence(Notification.EXTRA_TEXT)));
        return list;
    }

    private boolean isSavedContact(String nameOrNumber) {
        if (nameOrNumber == null || nameOrNumber.trim().isEmpty()) {
            return false;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        String key = nameOrNumber.trim();
        Boolean cached = contactCache.get(key);
        if (cached != null) {
            return cached;
        }
        if (contactCache.size() > 500) {
            contactCache.clear();
        }
        boolean found = false;
        try {
            Uri lookupUri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(key));
            try (Cursor c = getContentResolver().query(
                    lookupUri, new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    found = true;
                }
            }
            if (!found) {
                try (Cursor c = getContentResolver().query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER},
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                        new String[]{"%" + key + "%"},
                        null)) {
                    if (c != null && c.moveToFirst()) {
                        found = true;
                    }
                }
            }
        } catch (Exception e) {
            DebugLogger.w(TAG, "Contact lookup failed: " + e.getMessage());
            return true;
        }
        contactCache.put(key, found);
        return found;
    }

    private static String extractLatestMessagingSender(Bundle extras) {
        if (extras == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return "";
        }
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0) {
            return "";
        }
        Parcelable last = messages[messages.length - 1];
        if (!(last instanceof Bundle)) {
            return "";
        }
        Bundle msg = (Bundle) last;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Parcelable personParcel = msg.getParcelable("sender_person");
            if (personParcel instanceof Person) {
                CharSequence name = ((Person) personParcel).getName();
                if (name != null && !name.toString().trim().isEmpty()) {
                    return name.toString().trim();
                }
            }
        }
        return charSeqToString(msg.getCharSequence("sender"));
    }

    private void pruneRecentPostedKeys(long nowMs) {
        recentPostedKeys.entrySet().removeIf(entry -> nowMs - entry.getValue() > RECENT_POST_TTL_MS);
        if (recentPostedKeys.size() > RECENT_POST_MAX_ENTRIES) {
            recentPostedKeys.clear();
        }
    }

    private void sendClusterPacket(byte[] packet, int repeatCount) {
        if (packet == null) {
            return;
        }
        Intent intent = new Intent(BleConnectionService.ACTION_SEND_PACKET);
        intent.putExtra(BleConnectionService.EXTRA_PACKET, packet);
        intent.putExtra(BleConnectionService.EXTRA_REPEAT_COUNT, repeatCount);
        intent.putExtra(BleConnectionService.EXTRA_REPEAT_INTERVAL_MS, 200L);
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }

    private boolean handleGoogleMapsPosted(StatusBarNotification sbn) {
        long tStartMs = SystemClock.elapsedRealtime();
        GoogleMapsNotificationParser.NavTurnData turn = GoogleMapsNotificationParser.parse(this, sbn);
        if (turn == null) {
            return false;
        }

        boolean stateUnchanged = hasLastDispatchedNav
                && turn.distanceMeters == lastNavDistance
                && turn.remainingRouteMeters == lastNavRemaining
                && turn.turnIconId == lastNavIcon
                && turn.isRerouting == lastNavRerouting
                && Objects.equals(turn.etaFormatted, lastNavEta)
                && Objects.equals(turn.instruction, lastNavInstruction);
        if (stateUnchanged && (!BleConnectionService.isClusterReady || NavigationService.isRunning())) {
            return true;
        }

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

        boolean dispatchedDirect = false;
        boolean dispatchSucceeded = true;
        if (BleConnectionService.isClusterReady) {
            dispatchedDirect = NavigationService.onLiveNavigationUpdate(
                    turn.distanceMeters,
                    turn.remainingRouteMeters,
                    turn.turnIconId,
                    turn.instruction,
                    turn.etaFormatted,
                    turn.isRerouting);
            if (!dispatchedDirect) {
                Intent serviceIntent = new Intent(this, NavigationService.class);
                serviceIntent.setAction(NavigationService.ACTION_GMAPS_NAV_UPDATE);
                serviceIntent.putExtra(NavigationService.EXTRA_DISTANCE, turn.distanceMeters);
                serviceIntent.putExtra(NavigationService.EXTRA_REMAINING_DISTANCE, turn.remainingRouteMeters);
                serviceIntent.putExtra(NavigationService.EXTRA_TURN_ICON, turn.turnIconId);
                serviceIntent.putExtra(NavigationService.EXTRA_INSTRUCTION, turn.instruction);
                serviceIntent.putExtra(NavigationService.EXTRA_ETA, turn.etaFormatted);
                serviceIntent.putExtra(NavigationService.EXTRA_REROUTING, turn.isRerouting);

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent);
                    } else {
                        startService(serviceIntent);
                    }
                } catch (Exception e) {
                    dispatchSucceeded = false;
                    DebugLogger.e(TAG, "Failed to start NavigationService for GMaps update", e);
                }
            }
        }

        if (dispatchSucceeded) {
            hasLastDispatchedNav = true;
            lastNavDistance = turn.distanceMeters;
            lastNavRemaining = turn.remainingRouteMeters;
            lastNavIcon = turn.turnIconId;
            lastNavRerouting = turn.isRerouting;
            lastNavEta = turn.etaFormatted;
            lastNavInstruction = turn.instruction;
        }

        DebugLogger.d(TAG, String.format(
                "GMaps Nav: dist=%dm rem=%dm icon=%d eta=%s instr='%s' (direct=%s, ok=%s, dispatchMs=%d)",
                turn.distanceMeters, turn.remainingRouteMeters, turn.turnIconId,
                turn.etaFormatted, turn.instruction, dispatchedDirect, dispatchSucceeded,
                SystemClock.elapsedRealtime() - tStartMs));
        return true;
    }

    private void syncActiveGoogleMapsNavigation() {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) {
                return;
            }
            for (StatusBarNotification sbn : active) {
                if (GoogleMapsNotificationParser.isGoogleMapsNavigationNotification(sbn)
                        && handleGoogleMapsPosted(sbn)) {
                    return;
                }
            }
        } catch (Exception e) {
            DebugLogger.w(TAG, "Unable to inspect active notifications: " + e.getMessage());
        }
    }

    private boolean hasActiveGoogleMapsNavNotification(String excludedKey) {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) {
                return false;
            }
            for (StatusBarNotification sbn : active) {
                if (excludedKey != null && excludedKey.equals(sbn.getKey())) {
                    continue;
                }
                if (GoogleMapsNotificationParser.parse(this, sbn) != null) {
                    return true;
                }
            }
        } catch (Exception e) {
            DebugLogger.w(TAG, "Unable to verify active Google Maps notifications: " + e.getMessage());
        }
        return false;
    }

    private void stopNavigationServiceIfRunning() {
        if (NavigationService.isRunning()) {
            Intent stopIntent = new Intent(this, NavigationService.class);
            stopIntent.setAction(NavigationService.ACTION_GMAPS_NAV_STOP);
            try {
                startService(stopIntent);
            } catch (Exception e) {
                DebugLogger.w(TAG, "Unable to stop NavigationService: " + e.getMessage());
            }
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
