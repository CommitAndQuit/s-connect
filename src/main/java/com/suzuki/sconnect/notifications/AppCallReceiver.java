package com.suzuki.sconnect.notifications;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.telephony.TelephonyManager;

import androidx.core.content.ContextCompat;

import com.suzuki.sconnect.ble.BleConnectionService;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.utils.DebugLogger;

/**
 * Receiver for cellular phone state changes (Incoming, Answered, Missed calls).
 */
public class AppCallReceiver extends BroadcastReceiver {

    private static final String TAG = "CallReceiver";
    private static final long MISSED_CALL_FALLBACK_CLEAR_MS = 60_000L;
    private static final CallStateTracker tracker = new CallStateTracker();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static Runnable pendingUnknownRingingRunnable;
    private static Runnable missedCallPollRunnable;
    private static Runnable missedCallFallbackRunnable;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(intent.getAction())) {
            return;
        }
        String stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
        if (stateStr == null) {
            return;
        }

        CallStateTracker.State newState;
        if (TelephonyManager.EXTRA_STATE_RINGING.equals(stateStr)) {
            newState = CallStateTracker.State.RINGING;
        } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(stateStr)) {
            newState = CallStateTracker.State.OFFHOOK;
        } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(stateStr)) {
            newState = CallStateTracker.State.IDLE;
        } else {
            return;
        }

        String incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
        String resolvedName = resolveCallerDisplay(context, incomingNumber);
        DebugLogger.d(TAG, "State=" + newState + " number=" + incomingNumber + " resolved=" + resolvedName);

        int missedCountPreview = (newState == CallStateTracker.State.IDLE
                && tracker.getState() == CallStateTracker.State.RINGING)
                ? queryUnreadMissedCallCount(context)
                : 0;

        CallStateTracker.TransitionResult result =
                tracker.onPhoneStateChanged(newState, resolvedName, missedCountPreview);

        ClusterAlertState alertState = ClusterAlertState.getInstance();
        boolean usesInverted = ClusterAlertPrefs.usesInvertedChecksum(context);

        switch (result.action) {
            case DEFER_UNKNOWN_RINGING:
                cancelPendingUnknownRinging();
                pendingUnknownRingingRunnable = () -> {
                    if (tracker.getState() != CallStateTracker.State.RINGING) {
                        return;
                    }
                    String dialerFallback = alertState.getRecentDialerCaller(System.currentTimeMillis());
                    String name = dialerFallback.isEmpty() ? "Unknown" : dialerFallback;
                    emitIncomingCall(context, alertState, name, usesInverted);
                };
                mainHandler.postDelayed(pendingUnknownRingingRunnable, 150L);
                break;

            case EMIT_INCOMING_CALL:
                cancelPendingUnknownRinging();
                emitIncomingCall(context, alertState, result.callerName, usesInverted);
                break;

            case EMIT_ONGOING_CALL:
                cancelPendingUnknownRinging();
                alertState.setCallGuardActive(false);
                if (BleConnectionService.isClusterReady
                        && ClusterAlertPrefs.isIncomingCallsEnabled(context)) {
                    byte[] packet = SuzukiPacketBuilder.buildCallPacket(
                            result.callerName, 'N', 2, usesInverted);
                    sendPacket(context, packet, 3);
                }
                break;

            case EMIT_MISSED_CALL:
                cancelPendingUnknownRinging();
                mainHandler.postDelayed(() -> alertState.setCallGuardActive(false), 1000L);
                int count = alertState.incrementCellularMissedCount();
                if (missedCountPreview > count) {
                    count = missedCountPreview;
                    alertState.setCellularMissedCount(count);
                }
                if (BleConnectionService.isClusterReady
                        && ClusterAlertPrefs.isMissedCallsEnabled(context)) {
                    byte[] packet = SuzukiPacketBuilder.buildMissedCallPacket(
                            result.callerName, count, 'N', usesInverted);
                    sendPacket(context, packet, 3);
                    startMissedCallClearWatcher(
                            context.getApplicationContext(), result.callerName, usesInverted);
                }
                break;

            case CALL_ENDED:
                cancelPendingUnknownRinging();
                mainHandler.postDelayed(() -> alertState.setCallGuardActive(false), 1000L);
                break;

            case NONE:
            default:
                break;
        }
    }

    private void emitIncomingCall(Context context, ClusterAlertState alertState,
            String callerName, boolean usesInverted) {
        alertState.setCallGuardActive(true);
        if (BleConnectionService.isClusterReady && ClusterAlertPrefs.isIncomingCallsEnabled(context)) {
            byte[] packet = SuzukiPacketBuilder.buildCallPacket(callerName, 'N', 1, usesInverted);
            sendPacket(context, packet, 3);
        }
    }

    private static void cancelPendingUnknownRinging() {
        if (pendingUnknownRingingRunnable != null) {
            mainHandler.removeCallbacks(pendingUnknownRingingRunnable);
            pendingUnknownRingingRunnable = null;
        }
    }

    private static void startMissedCallClearWatcher(
            Context appContext, String callerName, boolean usesInverted) {
        cancelMissedCallWatchers();

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            startFallbackMissedCallClear(appContext);
            return;
        }

        final int[] consecutiveZeroReads = {0};
        missedCallPollRunnable = new Runnable() {
            @Override
            public void run() {
                ClusterAlertState state = ClusterAlertState.getInstance();
                if (!BleConnectionService.isClusterReady || state.getCellularMissedCount() <= 0) {
                    missedCallPollRunnable = null;
                    return;
                }
                int unread = queryUnreadMissedCallCount(appContext);
                if (unread > 0) {
                    consecutiveZeroReads[0] = 0;
                    if (unread != state.getCellularMissedCount()) {
                        // CallLog is authoritative; correct a stale/partial preview.
                        state.setCellularMissedCount(unread);
                        sendPacket(appContext, SuzukiPacketBuilder.buildMissedCallPacket(
                                callerName, unread, 'N', usesInverted), 3);
                    }
                    mainHandler.postDelayed(this, 2000L);
                    return;
                }

                // Require two consecutive zero reads so a CallLog write race cannot
                // clear the indicator immediately after a new missed call.
                consecutiveZeroReads[0]++;
                if (consecutiveZeroReads[0] < 2) {
                    mainHandler.postDelayed(this, 2000L);
                    return;
                }

                state.setCellularMissedCount(0);
                boolean inverted = ClusterAlertPrefs.usesInvertedChecksum(appContext);
                state.pulseClearMissedCall(inverted);
                sendPacket(appContext, SuzukiPacketBuilder.buildMissedCallPacket("", 0, 'N', inverted), 3);
                missedCallPollRunnable = null;
            }
        };
        mainHandler.postDelayed(missedCallPollRunnable, 2000L);
    }

    /**
     * Without READ_CALL_LOG we cannot know when the user read the missed call,
     * so avoid leaving the cluster indicator up forever.
     */
    private static void startFallbackMissedCallClear(final Context appContext) {
        missedCallFallbackRunnable = () -> {
            missedCallFallbackRunnable = null;
            ClusterAlertState state = ClusterAlertState.getInstance();
            if (state.getCellularMissedCount() <= 0) {
                return;
            }
            state.setCellularMissedCount(0);
            boolean inverted = ClusterAlertPrefs.usesInvertedChecksum(appContext);
            state.pulseClearMissedCall(inverted);
            sendPacket(appContext, SuzukiPacketBuilder.buildMissedCallPacket("", 0, 'N', inverted), 3);
        };
        mainHandler.postDelayed(missedCallFallbackRunnable, MISSED_CALL_FALLBACK_CLEAR_MS);
    }

    private static void cancelMissedCallWatchers() {
        if (missedCallPollRunnable != null) {
            mainHandler.removeCallbacks(missedCallPollRunnable);
            missedCallPollRunnable = null;
        }
        if (missedCallFallbackRunnable != null) {
            mainHandler.removeCallbacks(missedCallFallbackRunnable);
            missedCallFallbackRunnable = null;
        }
    }

    private static int queryUnreadMissedCallCount(Context context) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            return 0;
        }
        try (Cursor cursor = context.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls._ID},
                CallLog.Calls.TYPE + "=? AND " + CallLog.Calls.IS_READ + "=?",
                new String[]{String.valueOf(CallLog.Calls.MISSED_TYPE), "0"},
                CallLog.Calls.DATE + " DESC")) {
            return cursor != null ? cursor.getCount() : 0;
        } catch (Exception e) {
            DebugLogger.e(TAG, "Error querying CallLog", e);
            return 0;
        }
    }

    private static String resolveCallerDisplay(Context context, String phoneNumber) {
        if (phoneNumber == null || phoneNumber.trim().isEmpty()) {
            return "";
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED) {
            Uri uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber));
            String[] projection = new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME};
            try (Cursor cursor = context.getContentResolver().query(uri, projection, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME);
                    if (idx != -1) {
                        String display = cursor.getString(idx);
                        if (display != null && !display.trim().isEmpty()) {
                            return display.trim();
                        }
                    }
                }
            } catch (Exception e) {
                DebugLogger.e(TAG, "Error resolving contact", e);
            }
        }
        return phoneNumber.trim();
    }

    private static void sendPacket(Context context, byte[] packet, int repeatCount) {
        if (packet == null) {
            return;
        }
        Intent packetIntent = new Intent(BleConnectionService.ACTION_SEND_PACKET);
        packetIntent.putExtra(BleConnectionService.EXTRA_PACKET, packet);
        packetIntent.putExtra(BleConnectionService.EXTRA_REPEAT_COUNT, repeatCount);
        packetIntent.putExtra(BleConnectionService.EXTRA_REPEAT_INTERVAL_MS, 200L);
        packetIntent.setPackage(context.getPackageName());
        context.sendBroadcast(packetIntent);
    }
}
