package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.PricingRule;
import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.repository.PricingRuleRepository;
import com.lankaautocare.api.repository.ServiceBookingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Service
public class ServiceBookingService {

    @Autowired
    private ServiceBookingRepository serviceBookingRepository;

    @Autowired
    private SparePartService sparePartService;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private PricingRuleRepository pricingRuleRepository;

    @Autowired
    private LoyaltyService loyaltyService;

    public ServiceBooking createBooking(ServiceBooking booking) {
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        String currentPrincipalName = (auth != null && auth.getName() != null) ? auth.getName() : "Unknown";

        boolean isCustomer = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("CUSTOMER"));

        // Must be set before saving: it was set afterwards and never persisted, so
        // "my bookings" and CRM service history always came back empty.
        booking.setCustomerUsername(isCustomer ? currentPrincipalName : booking.getCustomerUsername());
        ServiceBooking saved = serviceBookingRepository.save(booking);

        if (isCustomer) {
            auditLogService.logAction("ONLINE_BOOKING", "Customer " + currentPrincipalName + " scheduled a new service appointment via web portal for vehicle: " + saved.getVehicleRegNo());
        } else {
            auditLogService.logAction("JOB_CREATED", "Staff " + currentPrincipalName + " manually created a walk-in job card for vehicle: " + saved.getVehicleRegNo());
        }

        return saved;
    }

    public List<ServiceBooking> getAllBookings() {
        return serviceBookingRepository.findAll();
    }

    @Transactional
    public ServiceBooking completeService(Long bookingId, Map<Long, Integer> partsUsed, String technicianNotes, Double laborCharge) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        double baseCost = 0.0;
        StringBuilder summaryBuilder = new StringBuilder();

        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        String techName = (auth != null) ? auth.getName() : "Unknown Tech";

        // 1. Calculate Raw Parts Cost
        if (partsUsed != null && !partsUsed.isEmpty()) {
            for (Map.Entry<Long, Integer> entry : partsUsed.entrySet()) {
                Long partId = entry.getKey();
                int qty = entry.getValue();

                SparePart usedPart = sparePartService.deductStock(partId, qty);
                double lineCost = usedPart.getUnitPrice().doubleValue() * qty;
                baseCost += lineCost;

                summaryBuilder.append(qty).append("x ").append(usedPart.getName())
                        .append(" (@ Rs.").append(usedPart.getUnitPrice()).append(")\n");

                auditLogService.logAction("INVENTORY_DEDUCTED", "Workshop used " + qty + "x [" + usedPart.getPartCode() + "] " + usedPart.getName() + " for Job #" + bookingId + ". Pulled by: " + techName);
            }
        }

        // 2. Add Labor Charge to Subtotal
        if (laborCharge != null && laborCharge > 0) {
            baseCost += laborCharge;
            booking.setLaborCharge(laborCharge);
            summaryBuilder.append("\nManual Labor Charge: Rs.").append(String.format("%.2f", laborCharge)).append("\n");
        } else {
            booking.setLaborCharge(0.0);
        }

        // 3. ENTERPRISE PRICING ENGINE (TAX & DISCOUNT CALCULATION)
        List<PricingRule> activeRules = pricingRuleRepository.findByIsActiveTrue();
        double totalDiscountPercent = 0.0;
        double totalTaxPercent = 0.0;

        for (PricingRule rule : activeRules) {
            if ("DISCOUNT".equalsIgnoreCase(rule.getRuleType())) {
                totalDiscountPercent += rule.getPercentage();
            } else if ("TAX".equalsIgnoreCase(rule.getRuleType())) {
                totalTaxPercent += rule.getPercentage();
            }
        }

        // The Math
        double discountAmount = baseCost * (totalDiscountPercent / 100.0);
        double taxableAmount = baseCost - discountAmount;
        double taxAmount = taxableAmount * (totalTaxPercent / 100.0);
        double finalNetTotal = taxableAmount + taxAmount;

        // 4. WRITE STRICT ACCOUNTING COLUMNS TO DATABASE
        booking.setSubTotal(baseCost);
        booking.setDiscountAmount(discountAmount);
        booking.setTaxAmount(taxAmount);
        booking.setNetTotal(finalNetTotal);
        booking.setTotalPartsCost(finalNetTotal); // Kept for backward compatibility with frontend charts

        // 5. Generate Readable Itemized Receipt
        summaryBuilder.append("\n--- FINANCIAL BREAKDOWN ---\n");
        summaryBuilder.append("Subtotal: Rs.").append(String.format("%.2f", baseCost)).append("\n");
        if (totalDiscountPercent > 0) {
            summaryBuilder.append("Discount (").append(totalDiscountPercent).append("%): -Rs.").append(String.format("%.2f", discountAmount)).append("\n");
        }
        if (totalTaxPercent > 0) {
            summaryBuilder.append("Tax (").append(totalTaxPercent).append("%): +Rs.").append(String.format("%.2f", taxAmount)).append("\n");
        }
        summaryBuilder.append("Net Billed Amount: Rs.").append(String.format("%.2f", finalNetTotal)).append("\n");

        booking.setPartsUsedSummary(!summaryBuilder.isEmpty() ? summaryBuilder.toString() : "No parts used.");
        booking.setTechnicianNotes(technicianNotes);
        booking.setStatus("COMPLETED");

        ServiceBooking completed = serviceBookingRepository.save(booking);

        auditLogService.logAction("JOB_COMPLETED", "Completed job #" + bookingId + " for " + booking.getVehicleRegNo() + ". Collected Net Total: Rs." + finalNetTotal);

        return completed;
    }

    @Transactional
    public ServiceBooking settlePayment(Long bookingId) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        if (!"COMPLETED".equals(booking.getStatus())) {
            throw new RuntimeException("Only COMPLETED jobs can be billed.");
        }

        booking.setStatus("PAID");
        ServiceBooking savedBooking = serviceBookingRepository.save(booking);

        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = (auth != null) ? auth.getName() : "System";

        auditLogService.logAction("PAYMENT_COLLECTED",
                "Invoice settled for Job #" + bookingId + " (" + booking.getVehicleRegNo() + "). " +
                        "Amount Collected: Rs." + booking.getNetTotal() + " by " + currentUsername);

        loyaltyService.awardServicePoints(savedBooking);

        return savedBooking;
    }

    public ServiceBooking updateJobStatus(Long bookingId, String newStatus, Long technicianId) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        booking.setStatus(newStatus.toUpperCase());

        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = (auth != null) ? auth.getName() : "Unknown";

        if ("IN_PROGRESS".equalsIgnoreCase(newStatus) && technicianId != null) {
            booking.setAssignedTechnicianID(technicianId);
            booking.setTechnicianName(currentUsername);
            auditLogService.logAction("JOB_STARTED", "Technician " + currentUsername + " started work on vehicle " + booking.getVehicleRegNo());
        }
        else if ("CANCELLED".equalsIgnoreCase(newStatus)) {
            booking.setTechnicianName(currentUsername);
            auditLogService.logAction("JOB_CANCELLED", "User " + currentUsername + " cancelled job for vehicle " + booking.getVehicleRegNo());
        }
        else if ("PENDING".equalsIgnoreCase(newStatus)) {
            booking.setAssignedTechnicianID(null);
            booking.setTechnicianName(null);
        }

        return serviceBookingRepository.save(booking);
    }

    public List<ServiceBooking> getActiveWorkshopJobs() {
        List<String> activeStates = Arrays.asList("IN_BAY", "INSPECTING", "WASHING", "IN_PROGRESS");
        return serviceBookingRepository.findByStatusIn(activeStates);
    }

    public void deleteBooking(Long bookingId) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Error: Booking not found with ID: " + bookingId));

        String regNo = booking.getVehicleRegNo();
        serviceBookingRepository.deleteById(bookingId);

        auditLogService.logAction("JOB_DELETED", "Deleted job card for vehicle: " + regNo);
    }
}