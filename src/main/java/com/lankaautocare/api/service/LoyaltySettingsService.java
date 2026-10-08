package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.LoyaltySettings;
import com.lankaautocare.api.entity.MembershipTiers;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.LoyaltySettingsRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// The loyalty programme's rules (earn rate + tier thresholds), stored in the
// database so the CRO can change them without a code change or restart.
@Service
public class LoyaltySettingsService {

    private static final int MAX_RUPEES_PER_POINT = 100_000;
    private static final int MAX_THRESHOLD = 10_000_000;
    private static final int MAX_FUEL_POINTS_PER_LITRE = 100;

    @Autowired private LoyaltySettingsRepository settingsRepository;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private AuditLogService auditLogService;

    // Only used to create the settings row the first time the app starts.
    @Value("${autocare.crm.rupees-per-point:100}") private int defaultRupeesPerPoint;
    @Value("${autocare.crm.tier.silver:1000}") private int defaultSilver;
    @Value("${autocare.crm.tier.gold:5000}") private int defaultGold;
    @Value("${autocare.crm.tier.platinum:15000}") private int defaultPlatinum;

    @PostConstruct
    void loadThresholds() {
        LoyaltySettings s = get();
        MembershipTiers.update(s.getSilverPoints(), s.getGoldPoints(), s.getPlatinumPoints());
    }

    public LoyaltySettings get() {
        return settingsRepository.findById(LoyaltySettings.SINGLETON_ID).orElseGet(() -> {
            LoyaltySettings s = new LoyaltySettings();
            s.setRupeesPerPoint(defaultRupeesPerPoint);
            s.setSilverPoints(defaultSilver);
            s.setGoldPoints(defaultGold);
            s.setPlatinumPoints(defaultPlatinum);
            s.setUpdatedBy("SYSTEM_DEFAULT");
            s.setUpdatedAt(LocalDateTime.now());
            return settingsRepository.save(s);
        });
    }

    public int rupeesPerPoint() {
        return get().getRupeesPerPoint();
    }

    // Rate changes apply to bills paid from now on. Threshold changes re-tier every
    // customer immediately (tiers are derived from lifetime points, not stored).
    @Transactional
    public Map<String, Object> update(LoyaltySettings changes) {
        int rate = changes.getRupeesPerPoint();
        int silver = changes.getSilverPoints();
        int gold = changes.getGoldPoints();
        int platinum = changes.getPlatinumPoints();

        if (rate < 1 || rate > MAX_RUPEES_PER_POINT) {
            throw new IllegalArgumentException("Earn rate must be between Rs. 1 and Rs. " + MAX_RUPEES_PER_POINT + " per point.");
        }
        if (silver < 1 || platinum > MAX_THRESHOLD) {
            throw new IllegalArgumentException("Tier thresholds must be between 1 and " + MAX_THRESHOLD + " points.");
        }
        if (!(silver < gold && gold < platinum)) {
            throw new IllegalArgumentException("Thresholds must increase: Silver < Gold < Platinum.");
        }
        double pointValue = changes.getPointValue();
        if (pointValue < 0.01 || pointValue > 1000) {
            throw new IllegalArgumentException("A point must be worth between Rs. 0.01 and Rs. 1,000 when redeemed.");
        }

        // Older clients don't send the fuel rate: keep the current one.
        LoyaltySettings s = get();
        int fuelRate = changes.fuelPointsPerLitreOrNull() == null ? s.getFuelPointsPerLitre() : changes.fuelPointsPerLitreOrNull();
        if (fuelRate < 0 || fuelRate > MAX_FUEL_POINTS_PER_LITRE) {
            throw new IllegalArgumentException("Fuel points must be between 0 and " + MAX_FUEL_POINTS_PER_LITRE + " per litre (0 turns fuel points off).");
        }
        String before = describe(s);

        List<CustomerProfile> members = customerProfileRepository.findAll();
        long upgraded = 0, downgraded = 0;
        for (CustomerProfile m : members) {
            int oldRank = rank(MembershipTiers.tierFor(m.getLifetimePoints(), s.getSilverPoints(), s.getGoldPoints(), s.getPlatinumPoints()));
            int newRank = rank(MembershipTiers.tierFor(m.getLifetimePoints(), silver, gold, platinum));
            if (newRank > oldRank) upgraded++;
            else if (newRank < oldRank) downgraded++;
        }

        s.setRupeesPerPoint(rate);
        s.setSilverPoints(silver);
        s.setGoldPoints(gold);
        s.setPlatinumPoints(platinum);
        s.setPointValue(Math.round(pointValue * 100) / 100.0);
        s.setFuelPointsPerLitre(fuelRate);
        s.setUpdatedBy(SecurityContextHolder.getContext().getAuthentication().getName());
        s.setUpdatedAt(LocalDateTime.now());
        LoyaltySettings saved = settingsRepository.save(s);
        MembershipTiers.update(silver, gold, platinum);

        auditLogService.logAction("LOYALTY_SETTINGS_CHANGED", "Loyalty rules changed from [" + before + "] to [" + describe(saved)
                + "]; " + upgraded + " customers moved up a tier, " + downgraded + " moved down.");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("settings", saved);
        result.put("customersUpgraded", upgraded);
        result.put("customersDowngraded", downgraded);
        return result;
    }

    private static int rank(String tier) {
        return List.of("BRONZE", "SILVER", "GOLD", "PLATINUM").indexOf(tier);
    }

    private static String describe(LoyaltySettings s) {
        return "Rs." + s.getRupeesPerPoint() + "/pt, Silver " + s.getSilverPoints()
                + ", Gold " + s.getGoldPoints() + ", Platinum " + s.getPlatinumPoints()
                + ", 1pt = Rs." + s.getPointValue() + " when redeemed"
                + ", " + s.getFuelPointsPerLitre() + "pt per litre of fuel";
    }
}
