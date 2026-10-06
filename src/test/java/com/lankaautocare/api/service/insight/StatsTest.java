package com.lankaautocare.api.service.insight;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StatsTest {

    @Test
    void steadyUsageGivesThatRate() {
        assertEquals(4.0, Stats.recentWeightedDailyRate(new double[]{4, 4, 4, 4, 4, 4, 4, 4, 4, 4}, 7), 1e-9);
    }

    @Test
    void recentDaysCountMoreThanOldOnes() {
        double[] risingDemand = new double[30];
        for (int i = 20; i < 30; i++) risingDemand[i] = 6; // nothing for 20 days, then 6 a day
        double plainAverage = 2.0;
        double weighted = Stats.recentWeightedDailyRate(risingDemand, 7);
        // The last 10 days carry about two thirds of the weight with a 7-day half-life.
        assertEquals(3.97, weighted, 0.01);
        assertTrue(weighted > 1.9 * plainAverage, "should follow the recent jump, was " + weighted);
    }

    @Test
    void halfLifeMeansAWeekOldDayCountsHalf() {
        double[] onlyToday = {0, 0, 0, 0, 0, 0, 0, 10};
        double[] onlyWeekAgo = {10, 0, 0, 0, 0, 0, 0, 0};
        assertEquals(0.5, Stats.recentWeightedDailyRate(onlyWeekAgo, 7) / Stats.recentWeightedDailyRate(onlyToday, 7), 1e-9);
    }

    @Test
    void medianAndMad() {
        assertEquals(3, Stats.median(List.of(5.0, 1.0, 3.0)), 1e-9);
        assertEquals(2.5, Stats.median(List.of(4.0, 1.0, 3.0, 2.0)), 1e-9);
        // distances from median 3: 2, 2, 0 -> median 2
        assertEquals(2, Stats.medianAbsoluteDeviation(List.of(1.0, 3.0, 5.0)), 1e-9);
    }

    @Test
    void oneExtremeValueStandsOutAndCantHideItself() {
        List<Double> group = List.of(0.02, 0.03, 0.02, 0.025, 0.03, 0.20);
        assertTrue(Stats.robustZ(0.20, group) > 3.5);
        assertTrue(Math.abs(Stats.robustZ(0.025, group)) < 1);
    }

    @Test
    void noSpreadGivesNaN() {
        assertTrue(Double.isNaN(Stats.robustZ(1, List.of(1.0, 1.0, 1.0))));
    }
}
