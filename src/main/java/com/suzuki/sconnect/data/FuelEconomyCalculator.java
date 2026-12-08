package com.suzuki.sconnect.data;

import com.suzuki.sconnect.data.model.FuelRefillRecord;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Computes fuel efficiency (km/L) and consumption aggregates from refill records.
 * Uses exact full-tank-to-full-tank cycles (accumulating intermediate partial top-ups)
 * with an estimated span fallback when fewer than two full-tank entries exist.
 */
public final class FuelEconomyCalculator {

    private FuelEconomyCalculator() {
    }

    public static final class RefillInput {
        public final String id;
        public final long timestampMs;
        public final int odometerKm;
        public final float litres;
        public final boolean isFullTank;

        public RefillInput(String id, long timestampMs, int odometerKm, float litres, boolean isFullTank) {
            this.id = id;
            this.timestampMs = timestampMs;
            this.odometerKm = odometerKm;
            this.litres = litres;
            this.isFullTank = isFullTank;
        }
    }

    public static final class EntryMetrics {
        public final int distanceDeltaKm;
        public final float cycleMileageKmL;

        public EntryMetrics(int distanceDeltaKm, float cycleMileageKmL) {
            this.distanceDeltaKm = distanceDeltaKm;
            this.cycleMileageKmL = cycleMileageKmL;
        }
    }

    public static final class CyclePoint {
        public final String label;
        public final float mileageKmL;
        public final int distanceKm;
        public final float fuelLitres;
        public final long endTimestampMs;

        public CyclePoint(String label, float mileageKmL, int distanceKm, float fuelLitres, long endTimestampMs) {
            this.label = label;
            this.mileageKmL = mileageKmL;
            this.distanceKm = distanceKm;
            this.fuelLitres = fuelLitres;
            this.endTimestampMs = endTimestampMs;
        }
    }

    public static final class MonthlyBucket {
        public final String label;
        public float fuelLitres;
        public int distanceKm;

        public MonthlyBucket(String label) {
            this.label = label;
        }
    }

    public static final class Summary {
        public final float avgMileageKmL;
        public final float latestCycleMileageKmL;
        public final boolean isEstimated;
        public final int trackedDistanceKm;
        public final float totalFuelLitres;
        public final int refillCount;
        public final int openCycleDistanceKm;
        public final float openCycleFuelLitres;
        public final List<CyclePoint> cyclePoints;
        public final List<MonthlyBucket> monthlyBuckets;
        public final Map<String, EntryMetrics> metricsById;

        public Summary(float avgMileageKmL, float latestCycleMileageKmL, boolean isEstimated,
                int trackedDistanceKm, float totalFuelLitres, int refillCount,
                int openCycleDistanceKm, float openCycleFuelLitres,
                List<CyclePoint> cyclePoints, List<MonthlyBucket> monthlyBuckets,
                Map<String, EntryMetrics> metricsById) {
            this.avgMileageKmL = avgMileageKmL;
            this.latestCycleMileageKmL = latestCycleMileageKmL;
            this.isEstimated = isEstimated;
            this.trackedDistanceKm = trackedDistanceKm;
            this.totalFuelLitres = totalFuelLitres;
            this.refillCount = refillCount;
            this.openCycleDistanceKm = openCycleDistanceKm;
            this.openCycleFuelLitres = openCycleFuelLitres;
            this.cyclePoints = cyclePoints;
            this.monthlyBuckets = monthlyBuckets;
            this.metricsById = metricsById;
        }
    }

    public static List<RefillInput> fromRecords(List<FuelRefillRecord> records) {
        if (records == null || records.isEmpty()) {
            return Collections.emptyList();
        }
        List<RefillInput> inputs = new ArrayList<>(records.size());
        for (FuelRefillRecord r : records) {
            inputs.add(new RefillInput(
                    r.getId(),
                    r.getTimestampMs(),
                    r.getOdometerKm(),
                    r.getLitres(),
                    r.isFullTank()));
        }
        return inputs;
    }

    public static Summary compute(List<RefillInput> rawInputs) {
        if (rawInputs == null || rawInputs.isEmpty()) {
            return new Summary(0f, 0f, false, 0, 0f, 0, 0, 0f,
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());
        }

        List<RefillInput> allSorted = new ArrayList<>(rawInputs);
        allSorted.sort(Comparator.comparingLong((RefillInput r) -> r.timestampMs)
                .thenComparingInt(r -> r.odometerKm));

        float totalFuel = 0f;
        for (RefillInput r : allSorted) {
            if (r.litres > 0f) {
                totalFuel += r.litres;
            }
        }

        // Only entries with valid positive odometer participate in distance/efficiency math
        List<RefillInput> odoSorted = new ArrayList<>();
        for (RefillInput r : allSorted) {
            if (r.odometerKm > 0 && r.litres > 0f) {
                odoSorted.add(r);
            }
        }

        Map<String, EntryMetrics> metricsById = new HashMap<>();
        Map<String, Integer> deltaById = new HashMap<>();
        for (int i = 0; i < odoSorted.size(); i++) {
            RefillInput curr = odoSorted.get(i);
            int delta = 0;
            if (i > 0) {
                int diff = curr.odometerKm - odoSorted.get(i - 1).odometerKm;
                if (diff > 0) {
                    delta = diff;
                }
            }
            deltaById.put(curr.id, delta);
            metricsById.put(curr.id, new EntryMetrics(delta, 0f));
        }

        // Compute exact full-tank-to-full-tank cycles
        SimpleDateFormat cycleDateFormat = new SimpleDateFormat("dd MMM", Locale.US);
        List<CyclePoint> cyclePoints = new ArrayList<>();
        int exactDistanceSum = 0;
        float exactFuelSum = 0f;

        int lastFullIdx = -1;
        for (int i = 0; i < odoSorted.size(); i++) {
            RefillInput curr = odoSorted.get(i);
            if (!curr.isFullTank) {
                continue;
            }
            if (lastFullIdx >= 0) {
                RefillInput startFull = odoSorted.get(lastFullIdx);
                int cycleDist = curr.odometerKm - startFull.odometerKm;
                float cycleFuel = 0f;
                for (int j = lastFullIdx + 1; j <= i; j++) {
                    cycleFuel += odoSorted.get(j).litres;
                }
                if (cycleDist > 0 && cycleFuel > 0f) {
                    float cycleKmL = cycleDist / cycleFuel;
                    exactDistanceSum += cycleDist;
                    exactFuelSum += cycleFuel;
                    cyclePoints.add(new CyclePoint(
                            cycleDateFormat.format(new Date(curr.timestampMs)),
                            cycleKmL,
                            cycleDist,
                            cycleFuel,
                            curr.timestampMs));
                    int delta = deltaById.getOrDefault(curr.id, 0);
                    metricsById.put(curr.id, new EntryMetrics(delta, cycleKmL));
                }
            }
            lastFullIdx = i;
        }

        // Open partial cycle progress since last full tank
        int openDist = 0;
        float openFuel = 0f;
        if (lastFullIdx >= 0 && lastFullIdx < odoSorted.size() - 1) {
            RefillInput lastFull = odoSorted.get(lastFullIdx);
            RefillInput latest = odoSorted.get(odoSorted.size() - 1);
            int diff = latest.odometerKm - lastFull.odometerKm;
            if (diff > 0) {
                openDist = diff;
            }
            for (int j = lastFullIdx + 1; j < odoSorted.size(); j++) {
                openFuel += odoSorted.get(j).litres;
            }
        }

        float avgMileage = 0f;
        float latestMileage = 0f;
        boolean isEstimated = false;
        int trackedDistance = 0;

        if (!cyclePoints.isEmpty() && exactFuelSum > 0f) {
            avgMileage = exactDistanceSum / exactFuelSum;
            latestMileage = cyclePoints.get(cyclePoints.size() - 1).mileageKmL;
            trackedDistance = exactDistanceSum + openDist;
        } else if (odoSorted.size() >= 2) {
            // Estimated span fallback: fuel added before the final refill powered the span distance
            int spanDist = odoSorted.get(odoSorted.size() - 1).odometerKm - odoSorted.get(0).odometerKm;
            float spanFuel = 0f;
            for (int i = 0; i < odoSorted.size() - 1; i++) {
                spanFuel += odoSorted.get(i).litres;
            }
            if (spanDist > 0 && spanFuel > 0f) {
                avgMileage = spanDist / spanFuel;
                latestMileage = avgMileage;
                isEstimated = true;
                trackedDistance = spanDist;
            }
        }

        List<MonthlyBucket> monthlyBuckets = buildMonthlyBuckets(allSorted, deltaById);

        return new Summary(
                avgMileage,
                latestMileage,
                isEstimated,
                trackedDistance,
                totalFuel,
                allSorted.size(),
                openDist,
                openFuel,
                cyclePoints,
                monthlyBuckets,
                metricsById);
    }

    private static List<MonthlyBucket> buildMonthlyBuckets(
            List<RefillInput> allSorted, Map<String, Integer> deltaById) {
        SimpleDateFormat keyFmt = new SimpleDateFormat("yyyy-MM", Locale.US);
        SimpleDateFormat labelFmt = new SimpleDateFormat("MMM", Locale.US);
        TreeMap<String, MonthlyBucket> byMonth = new TreeMap<>();

        for (RefillInput r : allSorted) {
            Date d = new Date(r.timestampMs);
            String key = keyFmt.format(d);
            MonthlyBucket bucket = byMonth.get(key);
            if (bucket == null) {
                bucket = new MonthlyBucket(labelFmt.format(d));
                byMonth.put(key, bucket);
            }
            if (r.litres > 0f) {
                bucket.fuelLitres += r.litres;
            }
            bucket.distanceKm += deltaById.getOrDefault(r.id, 0);
        }

        List<MonthlyBucket> all = new ArrayList<>(byMonth.values());
        if (all.size() > 6) {
            return new ArrayList<>(all.subList(all.size() - 6, all.size()));
        }
        return all;
    }
}
