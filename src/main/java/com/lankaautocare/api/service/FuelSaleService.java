package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaClearance;
import com.lankaautocare.api.service.quota.FuelQuotaProvider.QuotaRequest;
import com.lankaautocare.api.service.quota.FuelQuotaService;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.entity.PumpAssignment;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import com.lankaautocare.api.repository.PumpAssignmentRepository;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class FuelSaleService {

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private FuelTankRepository fuelTankRepository;

    @Autowired
    private PumpAssignmentRepository pumpAssignmentRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private CustomerProfileService customerProfileService;

    @Autowired
    private FuelReceiptPdfService fuelReceiptPdfService;

    @Autowired
    private FuelQuotaService fuelQuotaService;

    @Autowired
    private FuelPassService fuelPassService;

    @Autowired
    private LoyaltyService loyaltyService;

    // Sanity cap on a single pump transaction — well above any real vehicle
    // tank, low enough to catch a slipped decimal point.
    @Value("${autocare.fuel.max-liters-per-sale:1000}")
    private double maxLitersPerSale;

    public static final Set<String> PAYMENT_METHODS = Set.of("CASH", "CARD", "QR");

    private static boolean isAttendant(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "FUEL_ATTENDANT".equals(a.getAuthority()));
    }

    // Newest first, one page at a time. Management sees the full ledger; an
    // attendant only ever receives their own sales.
    public Page<FuelSale> getSalesPage(Authentication auth, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100),
                Sort.by(Sort.Direction.DESC, "saleId"));
        if (isAttendant(auth)) {
            return fuelSaleRepository.findByAttendantName(auth.getName(), request);
        }
        return fuelSaleRepository.findAll(request);
    }

    // Today's totals, computed server-side so dashboards don't have to
    // download every sale to add them up. Voided sales are excluded.
    public Map<String, Object> getTodaySummary(Authentication auth) {
        LocalDate today = LocalDate.now();
        List<FuelSale> sales = fuelSaleRepository.findBySaleDateBetween(today.atStartOfDay(), today.plusDays(1).atStartOfDay())
                .stream()
                .filter(s -> !s.isVoided())
                .filter(s -> !isAttendant(auth) || auth.getName().equals(s.getAttendantName()))
                .toList();

        BigDecimal cash = Money.ZERO;
        BigDecimal nonCash = Money.ZERO;
        double liters = 0;
        for (FuelSale s : sales) {
            if (s.isCash()) cash = cash.add(Money.nz(s.getTotalCost()));
            else nonCash = nonCash.add(Money.nz(s.getTotalCost()));
            liters += s.getLitersPumped() == null ? 0 : s.getLitersPumped();
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("date", today.toString());
        summary.put("transactions", sales.size());
        summary.put("liters", Math.round(liters * 100.0) / 100.0);
        summary.put("revenue", cash.add(nonCash));
        summary.put("cashRevenue", cash);
        summary.put("nonCashRevenue", nonCash);
        return summary;
    }

    // Kept for callers that don't deal with the National Fuel Pass.
    @Transactional
    public FuelSale processFuelSale(String fuelType, Integer requestedPump, Double litersPumped, String paymentMethod, String vehicleRegNo, String fuelPassCode) {
        return processFuelSale(fuelType, requestedPump, litersPumped, paymentMethod, vehicleRegNo, fuelPassCode, false, null);
    }

    // The sale needs a quota clearance (see FuelQuotaService): nationalConfirmed means the
    // attendant deducted the litres in the official National Fuel Pass app; vehicleRegNo
    // and the optional nationalReference are recorded.
    // fuelPassCode is our own rewards card QR, optional: it fills in the vehicle number and
    // earns the card's owner loyalty points on the litres. It never limits the sale.
    @Transactional
    public FuelSale processFuelSale(String fuelType, Integer requestedPump, Double litersPumped, String paymentMethod, String vehicleRegNo,
                                    String fuelPassCode, boolean nationalConfirmed, String nationalReference) {
        String vehicle = vehicleRegNo == null || vehicleRegNo.isBlank() ? null : vehicleRegNo.trim().toUpperCase();
        if (vehicle != null && !vehicle.matches("[A-Z0-9 -]{3,15}"))
            throw new RuntimeException("Vehicle number looks wrong — use letters, digits and dashes (e.g. CAB-4521).");
        if (fuelType == null || fuelType.isBlank())
            throw new RuntimeException("Select a fuel type.");
        String method = paymentMethod == null || paymentMethod.isBlank() ? "CASH" : paymentMethod.trim().toUpperCase();
        if (!PAYMENT_METHODS.contains(method))
            throw new RuntimeException("Payment method must be CASH, CARD or QR.");
        if (litersPumped == null || !Double.isFinite(litersPumped) || litersPumped <= 0)
            throw new RuntimeException("Liters pumped must be greater than zero.");
        if (litersPumped > maxLitersPerSale)
            throw new RuntimeException("A single sale can't exceed " + maxLitersPerSale + "L. Check the amount entered.");

        QuotaClearance quota;
        FuelPass card;
        try {
            quota = fuelQuotaService.authorise(new QuotaRequest(vehicle, litersPumped, nationalConfirmed, nationalReference));
            card = fuelPassCode == null || fuelPassCode.isBlank() ? null : fuelPassService.forSale(fuelPassCode);
        } catch (org.springframework.web.server.ResponseStatusException e) {
            throw new RuntimeException(e.getReason());
        }
        if (quota != null) vehicle = quota.vehicleRegNo();
        if (card != null) vehicle = card.getVehicleRegNo();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = auth.getName();
        boolean isAttendant = auth.getAuthorities().stream().anyMatch(a -> "FUEL_ATTENDANT".equals(a.getAuthority()));

        // 1. Every sale belongs to an open shift. An attendant can only sell
        // on the pump they're assigned to — the pump number is taken from
        // their shift, not from the request. A supervisor covering a pump
        // records the sale into that pump's open shift.
        PumpAssignment shift;
        if (isAttendant) {
            List<PumpAssignment> mine = pumpAssignmentRepository.findActiveByAttendantForShare(currentUsername);
            if (mine.isEmpty())
                throw new RuntimeException("You don't have an open shift. Ask your supervisor to assign you to a pump.");
            shift = mine.get(0);
        } else {
            if (requestedPump == null)
                throw new RuntimeException("Select the pump this sale was made on.");
            List<PumpAssignment> onPump = pumpAssignmentRepository.findActiveByPumpForShare(requestedPump);
            if (onPump.isEmpty())
                throw new RuntimeException("Pump " + requestedPump + " has no open shift. Assign an attendant first.");
            shift = onPump.get(0);
        }

        // 2. Fetch and LOCK the tank to prevent simultaneous overdrafts
        FuelTank tank = fuelTankRepository.findByFuelTypeForUpdate(fuelType)
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + fuelType));

        if (tank.getCurrentStock() < litersPumped) {
            throw new RuntimeException("Pump Error: Insufficient stock. Only " + tank.getCurrentStock() + "L remaining.");
        }

        // 3. SECURE PRICING: Backend calculates the cost natively, ignoring frontend manipulation
        if (!Money.isPositive(tank.getPricePerLiter())) {
            throw new RuntimeException("Pricing Error: Fuel price is not configured for " + tank.getFuelType());
        }
        BigDecimal unitPrice = tank.getPricePerLiter();
        BigDecimal secureTotalCost = Money.times(litersPumped, unitPrice);

        // 4. Deduct inventory safely
        tank.setCurrentStock(tank.getCurrentStock() - litersPumped);
        fuelTankRepository.save(tank);

        // 5. Build the record server-side — nothing from the client except
        // fuel type, pump and liters ever reaches the entity.
        FuelSale sale = new FuelSale();
        sale.setFuelType(tank.getFuelType());
        sale.setPumpNumber(shift.getPumpNumber());
        sale.setLitersPumped(litersPumped);
        sale.setTotalCost(secureTotalCost);
        sale.setUnitPrice(unitPrice);
        sale.setPaymentMethod(method);
        sale.setVehicleRegNo(vehicle);
        if (card != null) sale.setFuelPassId(card.getPassId());
        if (quota != null) {
            sale.setQuotaSource(quota.source());
            sale.setQuotaReference(quota.reference());
        }
        sale.setShiftId(shift.getId());
        sale.setAttendantName(shift.getAttendantUsername());
        sale.setRecordedBy(currentUsername);
        sale.setStatus("COMPLETED");
        sale.setSaleDate(LocalDateTime.now());

        FuelSale savedSale = fuelSaleRepository.save(sale);

        String coverNote = currentUsername.equals(shift.getAttendantUsername()) ? "" : " (recorded by " + currentUsername + ")";
        auditLogService.logAction("FUEL_SALE", "Attendant " + shift.getAttendantUsername() + " sold " + litersPumped + "L of "
                + tank.getFuelType() + " at Pump " + shift.getPumpNumber() + " for Rs." + secureTotalCost + " (" + method + ")" + coverNote);

        if (card != null) {
            savedSale.setPointsEarned(fuelPassService.customerFor(card)
                    .map(customer -> loyaltyService.awardFuelPoints(savedSale, customer)).orElse(0));
        }
        return savedSale;
    }

    // Fuel purchases linked to the signed-in customer's vehicle.
    public List<FuelSale> mySales(String username) {
        String vehicle = customerProfileService.findForUser(username).map(p -> p.getVehicleRegNo()).orElse(null);
        if (vehicle == null || vehicle.isBlank()) return List.of();
        return fuelSaleRepository.findTop50ByVehicleRegNoIgnoreCaseOrderBySaleIdDesc(vehicle.trim());
    }

    // Receipt PDF. Attendants get only their own sales; customers only sales for their vehicle.
    public byte[] receiptPdf(Long saleId, Authentication auth) {
        FuelSale sale = fuelSaleRepository.findById(saleId)
                .orElseThrow(() -> new RuntimeException("Sale record not found."));
        boolean isCustomer = auth.getAuthorities().stream().anyMatch(a -> "CUSTOMER".equals(a.getAuthority()));
        if (isCustomer && mySales(auth.getName()).stream().noneMatch(s -> s.getSaleId().equals(saleId)))
            throw new SecurityException("This isn't your fuel purchase.");
        if (isAttendant(auth) && !auth.getName().equals(sale.getAttendantName()))
            throw new SecurityException("You can only print receipts for your own sales.");
        return fuelReceiptPdfService.render(sale);
    }

    // Voiding keeps the row (status VOIDED) for the audit trail, and is only
    // allowed while the sale's shift is still open — once a shift has been
    // counted and sent to Finance, changing its sales would silently break
    // an already-reconciled handover.
    @Transactional
    public FuelSale voidFuelSale(Long saleId, String voidReason) {
        if (voidReason == null || voidReason.trim().length() < 5)
            throw new RuntimeException("A void reason of at least 5 characters is required.");

        FuelSale sale = fuelSaleRepository.findById(saleId)
                .orElseThrow(() -> new RuntimeException("Error: Sale record not found."));
        if (sale.isVoided())
            throw new RuntimeException("This sale has already been voided.");

        PumpAssignment shift = findShiftOf(sale);
        if (shift == null || !"ACTIVE".equals(shift.getStatus()))
            throw new RuntimeException("This sale's shift has already been closed, so it can't be voided. "
                    + "Raise the correction with Finance against that shift's handover instead.");

        // Use the same locked fetch as processFuelSale — restoring stock is
        // still a write to currentStock, so it needs the same protection
        // against a concurrent sale on this tank reading a stale value.
        FuelTank tank = fuelTankRepository.findByFuelTypeForUpdate(sale.getFuelType())
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + sale.getFuelType()));

        tank.setCurrentStock(tank.getCurrentStock() + sale.getLitersPumped());
        fuelTankRepository.save(tank);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = (auth != null && auth.getName() != null) ? auth.getName() : "System";

        sale.setStatus("VOIDED");
        sale.setVoidReason(voidReason.trim());
        sale.setVoidedBy(currentUsername);
        sale.setVoidedAt(LocalDateTime.now());
        FuelSale saved = fuelSaleRepository.save(sale);
        loyaltyService.reverseFuelPoints(saved);

        auditLogService.logAction("FUEL_SALE_VOIDED", "Supervisor " + currentUsername + " voided sale #" + saleId
                + ". Reason: " + voidReason.trim() + ". " + sale.getLitersPumped() + "L restored.");
        return saved;
    }

    // Locked (shared) read of the shift, so a void can't race a shift close.
    private PumpAssignment findShiftOf(FuelSale sale) {
        if (sale.getShiftId() != null) {
            return pumpAssignmentRepository.findByIdForShare(sale.getShiftId()).orElse(null);
        }
        // Legacy sale recorded before shiftId existed: it belongs to the
        // attendant's currently open shift only if it was made during it.
        if (sale.getAttendantName() == null || sale.getSaleDate() == null) return null;
        return pumpAssignmentRepository.findActiveByAttendantForShare(sale.getAttendantName()).stream()
                .filter(a -> !sale.getSaleDate().isBefore(a.getShiftStartedAt()))
                .findFirst()
                .orElse(null);
    }
}
