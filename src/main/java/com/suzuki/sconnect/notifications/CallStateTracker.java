package com.suzuki.sconnect.notifications;

/**
 * Pure-Java state machine for cellular call transitions:
 * IDLE -> RINGING -> OFFHOOK -> IDLE (answered call)
 * IDLE -> RINGING -> IDLE (missed/rejected call)
 * IDLE -> OFFHOOK -> IDLE (outgoing call, ignored on cluster)
 */
public final class CallStateTracker {

    public enum State {
        IDLE,
        RINGING,
        OFFHOOK
    }

    public enum ActionType {
        NONE,
        DEFER_UNKNOWN_RINGING,
        EMIT_INCOMING_CALL,
        EMIT_ONGOING_CALL,
        EMIT_MISSED_CALL,
        CALL_ENDED
    }

    public static final class TransitionResult {
        public final ActionType action;
        public final String callerName;
        public final int missedCount;

        public TransitionResult(ActionType action, String callerName, int missedCount) {
            this.action = action;
            this.callerName = callerName;
            this.missedCount = missedCount;
        }
    }

    private State state = State.IDLE;
    private String lastCallerName = "";

    public synchronized State getState() {
        return state;
    }

    public synchronized String getLastCallerName() {
        return lastCallerName;
    }

    public synchronized TransitionResult onPhoneStateChanged(
            State newState, String resolvedCallerName, int currentMissedCount) {

        if (newState == State.RINGING) {
            boolean hasCaller = resolvedCallerName != null && !resolvedCallerName.trim().isEmpty();
            if (state == State.RINGING) {
                if (hasCaller && !resolvedCallerName.equals(lastCallerName)) {
                    lastCallerName = resolvedCallerName;
                    return new TransitionResult(ActionType.EMIT_INCOMING_CALL, lastCallerName, 0);
                }
                return new TransitionResult(ActionType.NONE, lastCallerName, 0);
            }
            state = State.RINGING;
            if (hasCaller) {
                lastCallerName = resolvedCallerName;
                return new TransitionResult(ActionType.EMIT_INCOMING_CALL, lastCallerName, 0);
            }
            lastCallerName = "";
            return new TransitionResult(ActionType.DEFER_UNKNOWN_RINGING, "", 0);
        }

        if (newState == State.OFFHOOK) {
            if (state == State.RINGING) {
                state = State.OFFHOOK;
                String caller = lastCallerName.isEmpty() ? "Unknown" : lastCallerName;
                return new TransitionResult(ActionType.EMIT_ONGOING_CALL, caller, 0);
            }
            // Outgoing call (IDLE -> OFFHOOK) or duplicate OFFHOOK: ignore on cluster
            state = State.OFFHOOK;
            return new TransitionResult(ActionType.NONE, "", 0);
        }

        // newState == State.IDLE
        if (state == State.RINGING) {
            state = State.IDLE;
            String caller = lastCallerName.isEmpty() ? "Unknown" : lastCallerName;
            int count = Math.max(1, currentMissedCount);
            lastCallerName = "";
            return new TransitionResult(ActionType.EMIT_MISSED_CALL, caller, count);
        }

        if (state == State.OFFHOOK) {
            state = State.IDLE;
            lastCallerName = "";
            return new TransitionResult(ActionType.CALL_ENDED, "", 0);
        }

        return new TransitionResult(ActionType.NONE, "", 0);
    }

    public synchronized void reset() {
        state = State.IDLE;
        lastCallerName = "";
    }
}
