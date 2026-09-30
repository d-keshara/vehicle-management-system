package com.lankaautocare.api.entity;

// Current tier thresholds, shared with CustomerProfile so every place that
// serialises a profile (tickets, directory, dashboards) shows the live tier.
// Kept up to date by LoyaltySettingsService at startup and whenever the CRO
// changes the thresholds; the defaults here only apply before that runs.
public final class MembershipTiers {

    private static volatile int[] thresholds = {1_000, 5_000, 15_000}; // silver, gold, platinum

    private MembershipTiers() {}

    public static void update(int silver, int gold, int platinum) {
        thresholds = new int[]{silver, gold, platinum};
    }

    public static int silver() { return thresholds[0]; }
    public static int gold() { return thresholds[1]; }
    public static int platinum() { return thresholds[2]; }

    public static String tierFor(int lifetimePoints, int silver, int gold, int platinum) {
        if (lifetimePoints >= platinum) return "PLATINUM";
        if (lifetimePoints >= gold) return "GOLD";
        if (lifetimePoints >= silver) return "SILVER";
        return "BRONZE";
    }

    public static String tierFor(int lifetimePoints) {
        int[] t = thresholds;
        return tierFor(lifetimePoints, t[0], t[1], t[2]);
    }
}
