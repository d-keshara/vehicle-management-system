package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.LoyaltyTransaction;
import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.LoyaltyTransactionRepository;
import com.lankaautocare.api.repository.ServiceBookingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

// Loyalty & membership: earning points on paid service bills and on fuel bought
// with the rewards card, CRO adjustments,
// the points ledger, and the membership overview for the CRM desk.
@Service
public class LoyaltyService {

    private static final List<String> TIERS = List.of("BRONZE", "SILVER", "GOLD", "PLATINUM");
    private static final int MAX_ADJUSTMENT = 10_000;

    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private LoyaltyTransactionRepository transactionRepository;
    @Autowired private ServiceBookingRepository serviceBookingRepository;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private AuditLogService auditLogService;
    @Autowired private LoyaltySettingsService settingsService;

    // --- Earning -----------------------------------------------------------------

    // Called when a service bill is paid. Each booking is credited at most once, so
    // this is also safe to re-run from the sync below. Returns the points awarded
    // (0 when already credited, too small, or not matched to a customer).
    @Transactional
    public int awardServicePoints(ServiceBooking booking) {
        return awardServicePoints(booking, booking.getNetTotal());
    }

    // eligibleAmount = what the customer paid in money (points spent don't earn points).
    @Transactional
    public int awardServicePoints(ServiceBooking booking, Double eligibleAmount) {
        // Earn rate set by the CRO (loyalty_settings); applies at the time the bill is paid.
        int rupeesPerPoint = settingsService.rupeesPerPoint();
        if (booking.getBookingID() == null || eligibleAmount == null || rupeesPerPoint <= 0) return 0;
        if (transactionRepository.existsByBookingIdAndType(booking.getBookingID(), LoyaltyTransaction.EARNED)) return 0;

        Optional<CustomerProfile> profile = matchCustomer(booking);
        int points = (int) Math.floor(eligibleAmount / rupeesPerPoint);
        if (profile.isEmpty() || points <= 0) return 0;

        apply(profile.get(), LoyaltyTransaction.EARNED, points, booking.getBookingID(), null,
                "Paid service bill for Job #" + booking.getBookingID() + " (Rs. " + String.format("%.2f", eligibleAmount) + ")");
        return points;
    }

    // Fuel bought with the rewards card: points per litre as set by the CRO. Each sale
    // is credited at most once. Returns the points awarded.
    @Transactional
    public int awardFuelPoints(FuelSale sale, CustomerProfile customer) {
        int perLitre = settingsService.get().getFuelPointsPerLitre();
        if (sale.getSaleId() == null || customer == null || perLitre <= 0) return 0;
        if (transactionRepository.findFirstByFuelSaleIdAndType(sale.getSaleId(), LoyaltyTransaction.FUEL_EARNED).isPresent()) return 0;
        int points = (int) Math.floor(sale.getLitersPumped() * perLitre);
        if (points <= 0) return 0;

        CustomerProfile profile = customerProfileRepository.findByIdForUpdate(customer.getCustomerID()).orElse(customer);
        apply(profile, LoyaltyTransaction.FUEL_EARNED, points, null, sale.getSaleId(),
                "Fuel sale #" + sale.getSaleId() + ": " + sale.getLitersPumped() + " L of " + sale.getFuelType());
        return points;
    }

    // A voided fuel sale takes its points back. Points already spent can't be taken
    // back, so at most the current balance is removed.
    @Transactional
    public void reverseFuelPoints(FuelSale sale) {
        Optional<LoyaltyTransaction> earned = transactionRepository.findFirstByFuelSaleIdAndType(sale.getSaleId(), LoyaltyTransaction.FUEL_EARNED);
        if (earned.isEmpty() || transactionRepository.findFirstByFuelSaleIdAndType(sale.getSaleId(), LoyaltyTransaction.FUEL_REVERSED).isPresent()) return;
        CustomerProfile profile = customerProfileRepository.findByIdForUpdate(earned.get().getCustomerId()).orElse(null);
        if (profile == null) return;
        int points = Math.min(earned.get().getPoints(), profile.getLoyaltyPoints());
        if (points <= 0) return;
        apply(profile, LoyaltyTransaction.FUEL_REVERSED, -points, null, sale.getSaleId(), "Fuel sale #" + sale.getSaleId() + " was voided");
    }

    // --- Redeeming ------------------------------------------------------------------

    public double pointValue() {
        return settingsService.get().getPointValue();
    }

    // Spend points against a bill. Only the available balance goes down — lifetime
    // points (which decide the tier) are untouched, so redeeming never costs a tier.
    @Transactional
    public void redeem(CustomerProfile customer, int points, String reference) {
        if (points <= 0) throw new IllegalArgumentException("Enter the number of points to redeem.");
        // Re-read under a row lock so the balance check and the deduction can't interleave.
        CustomerProfile profile = customerProfileRepository.findByIdForUpdate(customer.getCustomerID())
                .orElseThrow(() -> new IllegalArgumentException("Customer not found."));
        if (points > profile.getLoyaltyPoints()) {
            throw new IllegalArgumentException(profile.getName() + " only has " + profile.getLoyaltyPoints() + " points.");
        }
        profile.setLoyaltyPoints(profile.getLoyaltyPoints() - points);
        customerProfileRepository.save(profile);

        LoyaltyTransaction tx = new LoyaltyTransaction();
        tx.setCustomer(profile);
        tx.setType(LoyaltyTransaction.REDEEMED);
        tx.setPoints(-points);
        tx.setBalanceAfter(profile.getLoyaltyPoints());
        tx.setReason("Redeemed against " + reference);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        tx.setPerformedBy(auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName()) ? auth.getName() : "SYSTEM_AUTO");
        transactionRepository.save(tx);
        auditLogService.logAction("LOYALTY_REDEEMED", profile.getName() + " redeemed " + points + " points against " + reference);
    }

    // Credits paid bookings from before the points ledger existed (or that were
    // paid before the customer had a profile).
    @Transactional
    public Map<String, Object> syncPaidBookings() {
        int checked = 0, awardedBookings = 0, points = 0, unmatched = 0;
        for (ServiceBooking b : serviceBookingRepository.findByStatusIn(List.of("PAID"))) {
            if (transactionRepository.existsByBookingIdAndType(b.getBookingID(), LoyaltyTransaction.EARNED)) continue;
            checked++;
            int awarded = awardServicePoints(b);
            if (awarded > 0) { awardedBookings++; points += awarded; }
            else if (matchCustomer(b).isEmpty()) unmatched++;
        }
        auditLogService.logAction("LOYALTY_SYNC", "Credited " + points + " points for " + awardedBookings + " previously paid bookings");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("bookingsChecked", checked);
        result.put("bookingsCredited", awardedBookings);
        result.put("pointsAwarded", points);
        result.put("unmatchedBookings", unmatched);
        return result;
    }

    // --- CRO adjustments -----------------------------------------------------------

    // Goodwill bonus (e.g. compensation for a complaint) or a correction. Positive
    // adjustments count towards membership tier; negative ones reverse it.
    @Transactional
    public CustomerProfile adjust(Long customerId, int points, String reason) {
        CustomerProfile profile = customerProfileRepository.findByIdForUpdate(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Customer not found."));
        if (points == 0) throw new IllegalArgumentException("Enter a non-zero number of points.");
        if (Math.abs(points) > MAX_ADJUSTMENT) throw new IllegalArgumentException("A single adjustment can't exceed " + MAX_ADJUSTMENT + " points.");
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 5) throw new IllegalArgumentException("Please give a reason for the adjustment.");
        if (why.length() > 300) throw new IllegalArgumentException("Reason is too long (300 characters max).");
        if (points < 0 && profile.getLoyaltyPoints() + points < 0) {
            throw new IllegalArgumentException("Customer only has " + profile.getLoyaltyPoints() + " points.");
        }

        apply(profile, LoyaltyTransaction.ADJUSTMENT, points, null, null, why);
        return profile;
    }

    // --- Reads -----------------------------------------------------------------------

    public List<LoyaltyTransaction> transactionsFor(Long customerId) {
        return transactionRepository.findByCustomerCustomerIDOrderByCreatedAtDesc(customerId);
    }

    public List<LoyaltyTransaction> myTransactions(String username) {
        return customerProfileService.findForUser(username)
                .map(p -> transactionsFor(p.getCustomerID()))
                .orElse(List.of());
    }

    public Map<String, Object> summary() {
        List<CustomerProfile> members = customerProfileRepository.findAll();

        Map<String, Long> tierCounts = new LinkedHashMap<>();
        TIERS.forEach(t -> tierCounts.put(t, 0L));
        members.forEach(m -> tierCounts.merge(m.getMembershipTier(), 1L, Long::sum));

        List<CustomerProfile> top = members.stream()
                .filter(m -> m.getLifetimePoints() > 0)
                .sorted(Comparator.comparingInt(CustomerProfile::getLifetimePoints).reversed())
                .limit(10).toList();

        // Within 10% of the next tier's threshold: worth a nudge from the CRO.
        List<CustomerProfile> nearNext = members.stream()
                .filter(m -> m.getNextTierAt() != null && m.getLifetimePoints() > 0
                        && m.getPointsToNextTier() <= m.getNextTierAt() / 10)
                .sorted(Comparator.comparingInt(CustomerProfile::getPointsToNextTier))
                .limit(10).toList();

        long unsynced = serviceBookingRepository.findByStatusIn(List.of("PAID")).stream()
                .filter(b -> !transactionRepository.existsByBookingIdAndType(b.getBookingID(), LoyaltyTransaction.EARNED))
                .count();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalMembers", members.size());
        out.put("tierCounts", tierCounts);
        out.put("pointsOutstanding", members.stream().mapToLong(CustomerProfile::getLoyaltyPoints).sum());
        out.put("lifetimePointsIssued", members.stream().mapToLong(CustomerProfile::getLifetimePoints).sum());
        out.put("pointsIssuedLast30Days", transactionRepository.sumCreditsSince(LocalDateTime.now().minusDays(30)));
        out.put("topMembers", top);
        out.put("nearNextTier", nearNext);
        out.put("recentActivity", transactionRepository.findTop25ByOrderByCreatedAtDesc());
        out.put("unsyncedPaidBookings", unsynced);
        out.put("settings", settingsService.get());
        return out;
    }

    // --- helpers -------------------------------------------------------------------------

    private Optional<CustomerProfile> matchCustomer(ServiceBooking booking) {
        Optional<CustomerProfile> profile = Optional.empty();
        if (booking.getCustomerUsername() != null) {
            profile = customerProfileService.findForUser(booking.getCustomerUsername());
        }
        if (profile.isEmpty() && booking.getVehicleRegNo() != null) {
            profile = customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(booking.getVehicleRegNo().trim());
        }
        return profile;
    }

    private void apply(CustomerProfile profile, String type, int points, Long bookingId, Long fuelSaleId, String reason) {
        String tierBefore = profile.getMembershipTier();
        profile.setLoyaltyPoints(profile.getLoyaltyPoints() + points);
        profile.setLifetimePoints(Math.max(0, profile.getLifetimePoints() + points));
        customerProfileRepository.save(profile);

        LoyaltyTransaction tx = new LoyaltyTransaction();
        tx.setCustomer(profile);
        tx.setType(type);
        tx.setPoints(points);
        tx.setBalanceAfter(profile.getLoyaltyPoints());
        tx.setBookingId(bookingId);
        tx.setFuelSaleId(fuelSaleId);
        tx.setReason(reason);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        tx.setPerformedBy(auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName()) ? auth.getName() : "SYSTEM_AUTO");
        transactionRepository.save(tx);

        boolean earned = LoyaltyTransaction.EARNED.equals(type) || LoyaltyTransaction.FUEL_EARNED.equals(type);
        auditLogService.logAction(earned ? "LOYALTY_EARNED" : "LOYALTY_ADJUSTED",
                profile.getName() + ": " + (points > 0 ? "+" : "") + points + " points (" + reason + ")");
        if (!tierBefore.equals(profile.getMembershipTier())) {
            auditLogService.logAction("MEMBERSHIP_CHANGED", profile.getName() + " moved from " + tierBefore + " to " + profile.getMembershipTier());
        }
    }
}
