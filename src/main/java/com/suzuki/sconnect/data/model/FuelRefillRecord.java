package com.suzuki.sconnect.data.model;

import io.realm.RealmObject;
import io.realm.annotations.PrimaryKey;

/**
 * Realm model representing a single vehicle fuel refill event.
 */
public class FuelRefillRecord extends RealmObject {

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_HP_PAY = "HP_PAY";

    @PrimaryKey
    private String id;
    private long timestampMs;
    private int odometerKm;
    private float litres;
    private boolean isFullTank;
    private String source;
    private boolean needsOdoConfirmation;
    private String rawMessageHash;

    public FuelRefillRecord() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    public void setTimestampMs(long timestampMs) {
        this.timestampMs = timestampMs;
    }

    public int getOdometerKm() {
        return odometerKm;
    }

    public void setOdometerKm(int odometerKm) {
        this.odometerKm = odometerKm;
    }

    public float getLitres() {
        return litres;
    }

    public void setLitres(float litres) {
        this.litres = litres;
    }

    public boolean isFullTank() {
        return isFullTank;
    }

    public void setFullTank(boolean fullTank) {
        isFullTank = fullTank;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public boolean isNeedsOdoConfirmation() {
        return needsOdoConfirmation;
    }

    public void setNeedsOdoConfirmation(boolean needsOdoConfirmation) {
        this.needsOdoConfirmation = needsOdoConfirmation;
    }

    public String getRawMessageHash() {
        return rawMessageHash;
    }

    public void setRawMessageHash(String rawMessageHash) {
        this.rawMessageHash = rawMessageHash;
    }
}
