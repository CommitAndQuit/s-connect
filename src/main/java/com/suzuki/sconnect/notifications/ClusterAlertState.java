package com.suzuki.sconnect.notifications;

import java.util.HashMap;
import java.util.Map;

/**
 * Thread-safe in-process state for cluster notification clear pulses,
 * active-call removal guards, and Dialer caller fallback.
 */
public final class ClusterAlertState {

    /**
     * A ringing/answered call should always resolve well within this window.
     * If a call notification disappears without a matching state transition,
     * the guard must not block notification removals forever.
     */
    private static final long CALL_GUARD_TIMEOUT_MS = 90_000L;

    private static ClusterAlertState instance;

    private int msgClearPulseTicks = 0;
    private int missedCallClearPulseTicks = 0;
    private boolean callGuardActive = false;
    private long callGuardSetAtMs = 0L;
    private int cellularMissedCount = 0;
    private int whatsAppMissedCount = 0;
    private final Map<String, Integer> whatsAppMissedByKey = new HashMap<>();
    private String lastDialerCaller = "";
    private long lastDialerCallerTimeMs = 0L;

    private ClusterAlertState() {
    }

    public static synchronized ClusterAlertState getInstance() {
        if (instance == null) {
            instance = new ClusterAlertState();
        }
        return instance;
    }

    public synchronized void pulseClearMessages() {
        msgClearPulseTicks = 3;
    }

    public synchronized void clearMessagePulse() {
        msgClearPulseTicks = 0;
    }

    public synchronized boolean consumeMessageClearFlag() {
        if (msgClearPulseTicks > 0) {
            msgClearPulseTicks--;
            return true;
        }
        return false;
    }

    public synchronized void pulseClearMissedCall(boolean usesInvertedChecksum) {
        missedCallClearPulseTicks = usesInvertedChecksum ? 1 : 3;
    }

    public synchronized void clearMissedCallPulse() {
        missedCallClearPulseTicks = 0;
    }

    public synchronized boolean consumeMissedCallClearFlag() {
        if (missedCallClearPulseTicks > 0) {
            missedCallClearPulseTicks--;
            return true;
        }
        return false;
    }

    public synchronized void setCallGuardActive(boolean active) {
        this.callGuardActive = active;
        this.callGuardSetAtMs = active ? System.currentTimeMillis() : 0L;
    }

    public synchronized boolean isCallGuardActive() {
        return isCallGuardActive(System.currentTimeMillis());
    }

    /**
     * Package-visible for deterministic tests. Expires the guard automatically so
     * a missed OFFHOOK/IDLE event cannot permanently suppress removal handling.
     */
    synchronized boolean isCallGuardActive(long nowMs) {
        if (callGuardActive && callGuardSetAtMs > 0L
                && nowMs - callGuardSetAtMs > CALL_GUARD_TIMEOUT_MS) {
            callGuardActive = false;
            callGuardSetAtMs = 0L;
        }
        return callGuardActive;
    }

    public synchronized int incrementCellularMissedCount() {
        cellularMissedCount++;
        missedCallClearPulseTicks = 0;
        return cellularMissedCount;
    }

    public synchronized void setCellularMissedCount(int count) {
        cellularMissedCount = Math.max(0, count);
        if (cellularMissedCount > 0) {
            missedCallClearPulseTicks = 0;
        }
    }

    public synchronized int getCellularMissedCount() {
        return cellularMissedCount;
    }

    public synchronized int addWhatsAppMissedCall(String notificationKey) {
        whatsAppMissedCount++;
        if (notificationKey != null) {
            whatsAppMissedByKey.merge(notificationKey, 1, Integer::sum);
        }
        missedCallClearPulseTicks = 0;
        return whatsAppMissedCount;
    }

    /**
     * Removes the entire count associated with a dismissed notification key.
     * WhatsApp collapses multiple missed calls for one conversation under a
     * single notification key, so subtracting only one would leave the counter
     * stuck at a non-zero value forever.
     */
    public synchronized int removeWhatsAppMissedCall(String notificationKey) {
        Integer removed = notificationKey != null ? whatsAppMissedByKey.remove(notificationKey) : null;
        whatsAppMissedCount = Math.max(0, whatsAppMissedCount - (removed != null ? removed : 1));
        return whatsAppMissedCount;
    }

    public synchronized int getWhatsAppMissedCount() {
        return whatsAppMissedCount;
    }

    public synchronized void setLastDialerCaller(String caller, long nowMs) {
        if (caller != null && !caller.trim().isEmpty()) {
            this.lastDialerCaller = caller.trim();
            this.lastDialerCallerTimeMs = nowMs;
        }
    }

    public synchronized String getRecentDialerCaller(long nowMs) {
        if (!lastDialerCaller.isEmpty() && (nowMs - lastDialerCallerTimeMs) <= 5000L) {
            return lastDialerCaller;
        }
        return "";
    }

    public synchronized void reset() {
        msgClearPulseTicks = 0;
        missedCallClearPulseTicks = 0;
        callGuardActive = false;
        callGuardSetAtMs = 0L;
        cellularMissedCount = 0;
        whatsAppMissedCount = 0;
        whatsAppMissedByKey.clear();
        lastDialerCaller = "";
        lastDialerCallerTimeMs = 0L;
    }
}
