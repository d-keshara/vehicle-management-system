package com.lankaautocare.api.service.insight;

import java.util.List;

// The small amount of statistics the insight services need. Kept separate and
// side-effect free so each formula can be tested and explained on its own.
final class Stats {

    private Stats() {}

    // Average per day where recent days count more: a day `halfLifeDays` old counts
    // half as much as today, twice that old a quarter, and so on. dailyTotals[0] is
    // the oldest day, the last entry is today. Reacts to a change in demand within
    // about a week, while one unusual day doesn't swing the forecast.
    static double recentWeightedDailyRate(double[] dailyTotals, double halfLifeDays) {
        if (dailyTotals.length == 0) return 0;
        double weighted = 0, weights = 0;
        int newest = dailyTotals.length - 1;
        for (int i = 0; i < dailyTotals.length; i++) {
            double weight = Math.pow(0.5, (newest - i) / halfLifeDays);
            weighted += weight * dailyTotals[i];
            weights += weight;
        }
        return weighted / weights;
    }

    static double median(List<Double> values) {
        if (values.isEmpty()) return 0;
        double[] sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        int mid = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
    }

    // Median absolute deviation: the typical distance from the median. Unlike the
    // standard deviation, one extreme value (the very thing we look for) can't
    // inflate it and so hide itself.
    static double medianAbsoluteDeviation(List<Double> values) {
        double median = median(values);
        return median(values.stream().map(v -> Math.abs(v - median)).toList());
    }

    // How unusual `value` is among `values` (Iglewicz & Hoaglin's modified z-score).
    // Above 3.5 is the usual line for "outlier". NaN when the group has no spread.
    static double robustZ(double value, List<Double> values) {
        double mad = medianAbsoluteDeviation(values);
        if (mad == 0) return Double.NaN;
        return 0.6745 * (value - median(values)) / mad;
    }

    static double[] zeros(int days) {
        return new double[Math.max(days, 0)];
    }
}
