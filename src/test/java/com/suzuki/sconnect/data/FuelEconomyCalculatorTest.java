package com.suzuki.sconnect.data;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;

import static org.junit.Assert.*;

public class FuelEconomyCalculatorTest {

    private static long dateMs(int year, int monthZeroBased, int day) {
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(year, monthZeroBased, day, 12, 0, 0);
        return cal.getTimeInMillis();
    }

    @Test
    public void compute_emptyAndSingleRefill() {
        FuelEconomyCalculator.Summary empty = FuelEconomyCalculator.compute(Collections.emptyList());
        assertEquals(0f, empty.avgMileageKmL, 0.001f);
        assertEquals(0, empty.refillCount);

        FuelEconomyCalculator.Summary single = FuelEconomyCalculator.compute(
                Collections.singletonList(new FuelEconomyCalculator.RefillInput(
                        "1", dateMs(2026, Calendar.DECEMBER, 2), 12000, 2.0f, false)));
        assertEquals(0f, single.avgMileageKmL, 0.001f);
        assertEquals(2.0f, single.totalFuelLitres, 0.001f);
        assertEquals(1, single.refillCount);
        assertFalse(single.isEstimated);
    }

    @Test
    public void compute_exactFullTankWithIntermediatePartials() {
        // Full @ 1000 km -> Partial +2.0L @ 1070 km -> Full +2.0L @ 1160 km
        // Cycle distance = 160 km, fuel burned = 2.0 + 2.0 = 4.0 L => 40.0 km/L
        FuelEconomyCalculator.Summary summary = FuelEconomyCalculator.compute(Arrays.asList(
                new FuelEconomyCalculator.RefillInput("1", dateMs(2026, Calendar.DECEMBER, 1), 1000, 8.0f, true),
                new FuelEconomyCalculator.RefillInput("2", dateMs(2026, Calendar.DECEMBER, 2), 1070, 2.0f, false),
                new FuelEconomyCalculator.RefillInput("3", dateMs(2026, Calendar.DECEMBER, 5), 1160, 2.0f, true)
        ));

        assertFalse(summary.isEstimated);
        assertEquals(40.0f, summary.avgMileageKmL, 0.01f);
        assertEquals(40.0f, summary.latestCycleMileageKmL, 0.01f);
        assertEquals(160, summary.trackedDistanceKm);
        assertEquals(12.0f, summary.totalFuelLitres, 0.01f);
        assertEquals(1, summary.cyclePoints.size());
        assertEquals(40.0f, summary.metricsById.get("3").cycleMileageKmL, 0.01f);
        assertEquals(70, summary.metricsById.get("2").distanceDeltaKm);
        assertEquals(90, summary.metricsById.get("3").distanceDeltaKm);
    }

    @Test
    public void compute_multipleFullTankCyclesWeightedAverage() {
        // Cycle 1: 1000 -> 1120 (120 km) / 3.0 L = 40.0 km/L
        // Cycle 2: 1120 -> 1300 (180 km) / 6.0 L = 30.0 km/L
        // Weighted overall = 300 / 9.0 = 33.33 km/L, latest = 30.0 km/L
        FuelEconomyCalculator.Summary summary = FuelEconomyCalculator.compute(Arrays.asList(
                new FuelEconomyCalculator.RefillInput("1", dateMs(2026, Calendar.NOVEMBER, 10), 1000, 5.0f, true),
                new FuelEconomyCalculator.RefillInput("2", dateMs(2026, Calendar.NOVEMBER, 20), 1120, 3.0f, true),
                new FuelEconomyCalculator.RefillInput("3", dateMs(2026, Calendar.DECEMBER, 2), 1300, 6.0f, true)
        ));

        assertFalse(summary.isEstimated);
        assertEquals(33.33f, summary.avgMileageKmL, 0.05f);
        assertEquals(30.0f, summary.latestCycleMileageKmL, 0.01f);
        assertEquals(300, summary.trackedDistanceKm);
        assertEquals(2, summary.cyclePoints.size());
        assertEquals(2, summary.monthlyBuckets.size());
    }

    @Test
    public void compute_partialOnlyFallbackAndBackdatedSorting() {
        // Logged out of order: Dec 6 first, Dec 2 second
        // Span: 1080 - 1000 = 80 km over 2.0 L => estimated 40.0 km/L
        FuelEconomyCalculator.Summary summary = FuelEconomyCalculator.compute(Arrays.asList(
                new FuelEconomyCalculator.RefillInput("late", dateMs(2026, Calendar.DECEMBER, 6), 1080, 3.0f, false),
                new FuelEconomyCalculator.RefillInput("early", dateMs(2026, Calendar.DECEMBER, 2), 1000, 2.0f, false)
        ));

        assertTrue(summary.isEstimated);
        assertEquals(40.0f, summary.avgMileageKmL, 0.01f);
        assertEquals(80, summary.trackedDistanceKm);
        assertEquals(5.0f, summary.totalFuelLitres, 0.01f);
    }

    @Test
    public void compute_ignoresZeroOdoInEfficiencyButKeepsTotalFuel() {
        FuelEconomyCalculator.Summary summary = FuelEconomyCalculator.compute(Arrays.asList(
                new FuelEconomyCalculator.RefillInput("unconfirmed", dateMs(2026, Calendar.DECEMBER, 1), 0, 2.5f, false),
                new FuelEconomyCalculator.RefillInput("valid1", dateMs(2026, Calendar.DECEMBER, 2), 12000, 4.0f, true),
                new FuelEconomyCalculator.RefillInput("valid2", dateMs(2026, Calendar.DECEMBER, 5), 12160, 4.0f, true)
        ));

        assertFalse(summary.isEstimated);
        assertEquals(40.0f, summary.avgMileageKmL, 0.01f);
        assertEquals(160, summary.trackedDistanceKm);
        assertEquals(10.5f, summary.totalFuelLitres, 0.01f);
    }
}
