package com.suzuki.sconnect.utils;

import android.location.Location;
import android.util.Log;

import com.mappls.sdk.geojson.Point;
import com.mappls.sdk.geojson.utils.PolylineUtils;
import com.mappls.sdk.services.api.directions.models.DirectionsRoute;
import com.mappls.sdk.services.api.directions.models.LegStep;
import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;

import java.util.List;

/**
 * Manages the state of an active navigation session.
 * Tracks current step, calculates distance, and determines next instruction.
 */
public class NavigationSession {

    private static final String TAG = "NavigationSession";
    private DirectionsRoute currentRoute;
    private List<LegStep> steps;
    private int currentStepIndex = 0;
    private boolean isNavigating = false;

    public interface NavigationUpdateListener {
        void onNavigationUpdate(int distanceMeters, int totalDistanceRemaining, int turnIconId, String instruction, String etaStr);

        void onDestinationReached();
    }

    private NavigationUpdateListener listener;

    public void startSession(DirectionsRoute route, NavigationUpdateListener listener) {
        this.currentRoute = route;
        this.listener = listener;
        if (route.legs() != null && !route.legs().isEmpty()) {
            // Flatten steps from the first leg (assuming single leg for now)
            this.steps = route.legs().get(0).steps();
            this.currentStepIndex = 0;
            this.isNavigating = true;
            Log.d(TAG, "Navigation Session Started. Total steps: " + (steps != null ? steps.size() : 0));

            // Initial update
            updateNavigationState(null);
        } else {
            Log.e(TAG, "No legs in route!");
        }
    }

    public void stopSession() {
        this.isNavigating = false;
        this.currentRoute = null;
        this.steps = null;
    }

    public void onLocationChanged(Location location) {
        if (!isNavigating || steps == null || steps.isEmpty())
            return;
        updateNavigationState(location);
    }

    private void updateNavigationState(Location currentUserLocation) {
        if (steps == null || steps.isEmpty()) {
            Log.e(TAG, "updateNavigationState: steps null or empty!");
            return;
        }

        if (currentStepIndex >= steps.size()) {
            Log.d(TAG, "updateNavigationState: End reached. index=" + currentStepIndex);
            if (listener != null)
                listener.onDestinationReached();
            isNavigating = false;
            return;
        }

        LegStep currentStep = steps.get(currentStepIndex);
        double distanceToManeuver = 0.0;
        LegStep upcomingStep = null;
        int iconId;
        String instruction;

        if (currentStepIndex < steps.size() - 1) {
            upcomingStep = steps.get(currentStepIndex + 1);
            Point targetPoint = (upcomingStep.maneuver() != null) ? upcomingStep.maneuver().location() : null;

            if (currentUserLocation != null && targetPoint != null) {
                float[] results = new float[1];
                Location.distanceBetween(currentUserLocation.getLatitude(), currentUserLocation.getLongitude(),
                        targetPoint.latitude(), targetPoint.longitude(), results);
                distanceToManeuver = results[0];
            } else {
                distanceToManeuver = currentStep.distance();
            }

            if (currentUserLocation != null && distanceToManeuver < 30) {
                Log.d(TAG, "Approaching maneuver at step " + (currentStepIndex + 1) + " (<30m), advancing...");
                currentStepIndex++;
                currentStep = steps.get(currentStepIndex);

                if (currentStepIndex < steps.size() - 1) {
                    upcomingStep = steps.get(currentStepIndex + 1);
                    targetPoint = (upcomingStep.maneuver() != null) ? upcomingStep.maneuver().location() : null;
                    if (currentUserLocation != null && targetPoint != null) {
                        float[] results = new float[1];
                        Location.distanceBetween(currentUserLocation.getLatitude(), currentUserLocation.getLongitude(),
                                targetPoint.latitude(), targetPoint.longitude(), results);
                        distanceToManeuver = results[0];
                    } else {
                        distanceToManeuver = currentStep.distance();
                    }
                } else {
                    upcomingStep = null;
                }
            }
        }

        if (currentStepIndex == steps.size() - 1) {
            // Final leg: target destination
            Point targetPoint = (currentStep.maneuver() != null) ? currentStep.maneuver().location() : null;
            if (currentUserLocation != null && targetPoint != null) {
                float[] results = new float[1];
                Location.distanceBetween(currentUserLocation.getLatitude(), currentUserLocation.getLongitude(),
                        targetPoint.latitude(), targetPoint.longitude(), results);
                distanceToManeuver = results[0];
            } else {
                distanceToManeuver = currentStep.distance();
            }

            iconId = SuzukiPacketBuilder.TurnIcon.DESTINATION;
            instruction = (currentStep.maneuver() != null && currentStep.maneuver().instruction() != null)
                    ? currentStep.maneuver().instruction() : "Arrive at destination";

            if (currentUserLocation != null && distanceToManeuver < 30) {
                Log.d(TAG, "Destination reached within 30m");
                if (listener != null) {
                    listener.onDestinationReached();
                }
                isNavigating = false;
                return;
            }
        } else {
            // Approaching upcomingStep
            iconId = mapManeuverToIcon(upcomingStep);
            instruction = (upcomingStep.maneuver() != null) ? upcomingStep.maneuver().instruction() : null;
            if (instruction == null) {
                instruction = upcomingStep.name();
            }
            if (instruction == null) {
                instruction = "Continue";
            }
        }

        double totalDistanceRemaining = distanceToManeuver;
        for (int i = currentStepIndex + 1; i < steps.size(); i++) {
            LegStep s = steps.get(i);
            if (s != null) {
                totalDistanceRemaining += s.distance();
            }
        }

        String etaStr = calculateETA();

        if (listener != null) {
            listener.onNavigationUpdate((int) distanceToManeuver, (int) totalDistanceRemaining, iconId, instruction, etaStr);
        }
    }

    private String calculateETA() {
        if (steps == null || steps.isEmpty() || currentStepIndex >= steps.size())
            return "1200PM";

        double remainingDurationSeconds = 0;
        for (int i = currentStepIndex; i < steps.size(); i++) {
            LegStep s = steps.get(i);
            if (s != null) {
                remainingDurationSeconds += s.duration();
            }
        }

        long etaMillis = System.currentTimeMillis() + (long) (remainingDurationSeconds * 1000);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(etaMillis);

        int hour = cal.get(java.util.Calendar.HOUR);
        if (hour == 0)
            hour = 12;
        int minute = cal.get(java.util.Calendar.MINUTE);
        String ampm = cal.get(java.util.Calendar.AM_PM) == java.util.Calendar.AM ? "AM" : "PM";

        return String.format(java.util.Locale.US, "%02d%02d%s", hour, minute, ampm);
    }

    /**
     * Maps a step's maneuver to the correct Suzuki cluster icon byte.
     *
     * KEY FINDING from decompiled Suzuki source (w0.java):
     * The original app DIRECTLY reads `maneuver.maneuverId()` from the Mappls API
     * JSON (`maneuver_id` field in the route response) and sends that integer
     * as the cluster icon byte at bArr[2] in the navigation packet.
     *
     * Fallback: if `maneuverId()` is null (older API or missing), we fall back to
     * string mapping.
     */
    private int mapManeuverToIcon(LegStep step) {
        if (step == null) {
            return SuzukiPacketBuilder.TurnIcon.STRAIGHT;
        }
        com.mappls.sdk.services.api.directions.models.StepManeuver maneuver = step.maneuver();
        if (maneuver == null)
            return SuzukiPacketBuilder.TurnIcon.STRAIGHT;

        String type = maneuver.type();

        // PRIMARY: Use the official Mappls SDK maneuverId and remap it to Suzuki icon ID
        Integer maneuverId = maneuver.maneuverId();
        if (maneuverId != null && maneuverId >= 0) {
            Log.d(TAG, "Using API maneuverId: " + maneuverId);

            // Handle roundabout exit directional icons
            if (type != null && (type.equalsIgnoreCase("roundabout") || type.equalsIgnoreCase("rotary"))) {
                int roundaboutIcon = calculateRoundaboutIconId(step);
                if (roundaboutIcon != SuzukiPacketBuilder.TurnIcon.NONE) {
                    return roundaboutIcon;
                }
            }

            int mapped = SuzukiPacketBuilder.mapMapplsToClusterIcon(maneuverId);
            if (mapped != SuzukiPacketBuilder.TurnIcon.NONE) {
                return mapped;
            }
        }

        // FALLBACK: If maneuverId is not provided, use type+modifier strings
        String modifier = maneuver.modifier();
        Log.w(TAG, "maneuverId null, falling back to string mapping: type=" + type + " modifier=" + modifier);

        if (type == null)
            return SuzukiPacketBuilder.TurnIcon.STRAIGHT;

        String typeLower = type.toLowerCase();
        if (typeLower.contains("arrive")) {
            return SuzukiPacketBuilder.TurnIcon.DESTINATION;
        }
        if (typeLower.contains("depart") || typeLower.contains("new name") || typeLower.contains("continue")) {
            return SuzukiPacketBuilder.TurnIcon.STRAIGHT;
        }
        if (typeLower.contains("roundabout") || typeLower.contains("rotary")) {
            int roundaboutIcon = calculateRoundaboutIconId(step);
            if (roundaboutIcon != SuzukiPacketBuilder.TurnIcon.NONE) {
                return roundaboutIcon;
            }
            return SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_ENTER;
        }

        String checkStr = ((modifier != null ? modifier : "") + " " + typeLower).toLowerCase();
        if (checkStr.contains("slight left")) {
            return SuzukiPacketBuilder.TurnIcon.SLIGHT_LEFT;
        }
        if (checkStr.contains("sharp left")) {
            return SuzukiPacketBuilder.TurnIcon.SHARP_LEFT;
        }
        if (checkStr.contains("left")) {
            return SuzukiPacketBuilder.TurnIcon.TURN_LEFT;
        }
        if (checkStr.contains("slight right")) {
            return SuzukiPacketBuilder.TurnIcon.SLIGHT_RIGHT;
        }
        if (checkStr.contains("sharp right")) {
            return SuzukiPacketBuilder.TurnIcon.SHARP_RIGHT;
        }
        if (checkStr.contains("right")) {
            return SuzukiPacketBuilder.TurnIcon.TURN_RIGHT;
        }
        if (checkStr.contains("uturn")) {
            return SuzukiPacketBuilder.TurnIcon.U_TURN;
        }

        return SuzukiPacketBuilder.TurnIcon.STRAIGHT;
    }

    /**
     * Recalculates the roundabout icon ID based on the exit bearing angle.
     * Ported from decompiled mapping logic (c.I and c.u).
     */
    private int calculateRoundaboutIconId(LegStep step) {
        if (steps == null || step == null) {
            return SuzukiPacketBuilder.TurnIcon.NONE;
        }

        int index = steps.indexOf(step);
        if (index == -1) {
            index = currentStepIndex;
        }

        if (index + 1 >= steps.size()) {
            return SuzukiPacketBuilder.TurnIcon.NONE;
        }

        LegStep nextStep = steps.get(index + 1);
        int mapplsId = RoundaboutAngleCalculator.getManeuverId(step, nextStep);

        // Remap to Suzuki cluster icon
        return SuzukiPacketBuilder.mapMapplsToClusterIcon(mapplsId);
    }
}
