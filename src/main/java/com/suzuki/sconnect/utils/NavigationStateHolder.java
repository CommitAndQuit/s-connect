package com.suzuki.sconnect.utils;

/**
 * Holds live navigation state mirrored from Google Maps notifications.
 */
public class NavigationStateHolder {
    private static NavigationStateHolder instance;

    private boolean isNavigating = false;
    private boolean isRerouting = false;
    private int lastDistance = -1;
    private int lastRemainingDistance = 0;
    private int lastTurnIcon = 46;
    private String lastInstruction = "";
    private String lastEta = "1200PM";

    private NavigationStateHolder() {
    }

    public static synchronized NavigationStateHolder getInstance() {
        if (instance == null) {
            instance = new NavigationStateHolder();
        }
        return instance;
    }

    public synchronized void setNavigationUpdate(int distance, int remainingDistance, int turnIcon,
            String instruction, String eta, boolean rerouting) {
        this.isNavigating = true;
        this.isRerouting = rerouting;
        this.lastDistance = distance;
        this.lastRemainingDistance = remainingDistance;
        this.lastTurnIcon = turnIcon;
        this.lastInstruction = instruction != null ? instruction : "";
        this.lastEta = eta != null ? eta : "1200PM";
    }

    public synchronized boolean isNavigating() {
        return isNavigating;
    }

    public synchronized boolean isRerouting() {
        return isRerouting;
    }

    public synchronized int getLastDistance() {
        return lastDistance;
    }

    public synchronized int getLastRemainingDistance() {
        return lastRemainingDistance;
    }

    public synchronized int getLastTurnIcon() {
        return lastTurnIcon;
    }

    public synchronized String getLastInstruction() {
        return lastInstruction;
    }

    public synchronized String getLastEta() {
        return lastEta;
    }

    public synchronized void clear() {
        isNavigating = false;
        isRerouting = false;
        lastDistance = -1;
        lastRemainingDistance = 0;
        lastTurnIcon = 46;
        lastInstruction = "";
        lastEta = "1200PM";
    }
}
