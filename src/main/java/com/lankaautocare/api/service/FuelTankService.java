package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelPriceHistory;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.entity.TankDipReading;
import com.lankaautocare.api.repository.FuelPriceHistoryRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import com.lankaautocare.api.repository.TankDipReadingRepository;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class FuelTankService {

    public static final BigDecimal MAX_PRICE_PER_LITRE = new BigDecimal("5000");

    @Autowired
    private FuelTankRepository fuelTankRepository;

    @Autowired
    private TankDipReadingRepository tankDipReadingRepository;

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private FuelPriceHistoryRepository fuelPriceHistoryRepository;

    // A dip variance is acceptable up to this % of the liters sold since the
    // previous dip (the usual wet-stock rule of thumb is ~0.5% of throughput)...
    @Value("${autocare.fuel.dip-tolerance-percent:0.5}")
    private double dipTolerancePercent;

    // ...but never tighter than this many liters, to allow for dip-stick
    // reading error and temperature expansion on a quiet day.
    @Value("${autocare.fuel.dip-tolerance-min-liters:20}")
    private double dipToleranceMinLiters;

    // READ: Fetch all tanks for live monitoring
    public List<FuelTank> getAllTanks() {
        return fuelTankRepository.findAll();
    }

    // Stock only enters a tank through a received fuel delivery
    // (FuelDeliveryController.receiveDelivery), which also raises the
    // supplier invoice. The old manual "refill" let stock appear with no
    // purchase order and no bill; genuine corrections now go through a dip
    // reading with an audited book-stock adjustment instead.

    // NEW: There was previously no way to create a tank for a new fuel type
    // at all — only GET (list) and POST /refill (top up an EXISTING tank by
    // ID) existed. That's why only Petrol 92 ever showed up: it's whatever
    // was in the original seed data, and Petrol 95 / Auto Diesel / Super
    // Diesel — all of which the POS page's fuel-type dropdown already
    // assumes exist — had no way to ever be added.
    public FuelTank createTank(String fuelType, Double capacity) {
        if (fuelType == null || fuelType.isBlank()) {
            throw new RuntimeException("Fuel type is required.");
        }
        if (capacity == null || capacity <= 0) {
            throw new RuntimeException("Capacity must be greater than zero.");
        }
        if (fuelTankRepository.findByFuelType(fuelType).isPresent()) {
            throw new RuntimeException("A tank for " + fuelType + " already exists.");
        }

        FuelTank tank = new FuelTank();
        tank.setFuelType(fuelType);
        tank.setCapacity(capacity);
        tank.setCurrentStock(0.0);
        tank.setPricePerLiter(Money.ZERO);
        return fuelTankRepository.save(tank);
    }

    // NEW: There was previously no way to ever set a tank's price — it
    // defaulted to 0.0 and stayed there forever, which made every sale
    // attempt fail with "Pricing Error: Fuel price is not configured."
    // Restricted to supervisors at the controller level (@PreAuthorize).
    @Transactional
    public FuelTank updatePrice(Long tankId, BigDecimal newPrice) {
        if (!Money.isPositive(newPrice)) {
            throw new RuntimeException("Price must be greater than zero.");
        }

        FuelTank tank = fuelTankRepository.findByIdForUpdate(tankId)
                .orElseThrow(() -> new RuntimeException("Tank not found in the database."));

        applyPriceChange(tank, newPrice, "MANUAL", null);
        return fuelTankRepository.save(tank);
    }

    // The single way a pump price changes: records the history row and the
    // audit entry, then sets the price. The caller saves the tank (it may be
    // part of a bigger transaction, e.g. receiving a delivery).
    public void applyPriceChange(FuelTank tank, BigDecimal newPrice, String source, String reference) {
        // Catches a slipped digit (e.g. 35000 for 350) from either a manual change or a delivery.
        if (newPrice.compareTo(MAX_PRICE_PER_LITRE) > 0) {
            throw new RuntimeException("That price looks wrong - a litre can't cost more than Rs. " + MAX_PRICE_PER_LITRE.toPlainString() + ".");
        }
        BigDecimal oldPrice = tank.getPricePerLiter();
        if (oldPrice != null && oldPrice.compareTo(newPrice) == 0) return;

        FuelPriceHistory history = new FuelPriceHistory();
        history.setTankId(tank.getTankId());
        history.setFuelType(tank.getFuelType());
        history.setOldPrice(oldPrice);
        history.setNewPrice(newPrice);
        history.setSource(source);
        history.setReference(reference);
        history.setChangedBy(currentUsername());
        history.setChangedAt(LocalDateTime.now());
        fuelPriceHistoryRepository.save(history);

        tank.setPricePerLiter(newPrice);
        auditLogService.logAction("FUEL_PRICE_CHANGED", String.format("%s changed %s pump price from Rs.%s to Rs.%s (%s%s).",
                currentUsername(), tank.getFuelType(), oldPrice == null ? "-" : oldPrice.toPlainString(), newPrice.toPlainString(),
                source, reference == null ? "" : ", " + reference));
    }

    public List<FuelPriceHistory> getPriceHistory() {
        return fuelPriceHistoryRepository.findTop100ByOrderByIdDesc();
    }

    public FuelTank updateReorderLevel(Long tankId, Double reorderLevel) {
        FuelTank tank = fuelTankRepository.findById(tankId)
                .orElseThrow(() -> new RuntimeException("Tank not found in the database."));
        if (reorderLevel == null || reorderLevel < 0 || reorderLevel >= tank.getCapacity())
            throw new RuntimeException("Reorder level must be between 0 and the tank's capacity (" + tank.getCapacity() + "L).");

        tank.setReorderLevel(reorderLevel);
        FuelTank saved = fuelTankRepository.save(tank);
        auditLogService.logAction("TANK_REORDER_LEVEL", String.format(
                "%s set the %s reorder level to %.0fL.", currentUsername(), tank.getFuelType(), reorderLevel));
        return saved;
    }

    public List<TankDipReading> getRecentDips() {
        return tankDipReadingRepository.findTop100ByOrderByIdDesc();
    }

    // Record a physical dip and compare it with book stock. Book stock is
    // only corrected when the supervisor explicitly asks for it, with a
    // reason — a variance is evidence, and silently overwriting it would
    // hide exactly the losses this check exists to catch.
    @Transactional
    public TankDipReading recordDip(Long tankId, Double measuredStock, boolean adjustBookStock, String note) {
        FuelTank tank = fuelTankRepository.findByIdForUpdate(tankId)
                .orElseThrow(() -> new RuntimeException("Tank not found in the database."));

        if (measuredStock == null || !Double.isFinite(measuredStock) || measuredStock < 0)
            throw new RuntimeException("Enter the measured stock in liters (0 or more).");
        if (measuredStock > tank.getCapacity())
            throw new RuntimeException("Measured stock can't exceed the tank's capacity (" + tank.getCapacity() + "L). Re-check the reading.");
        String trimmedNote = note == null || note.isBlank() ? null : note.trim();
        if (adjustBookStock && (trimmedNote == null || trimmedNote.length() < 5))
            throw new RuntimeException("Adjusting book stock writes off the difference — give a reason (at least 5 characters).");

        LocalDateTime now = LocalDateTime.now();
        // Throughput window: since this tank's previous dip, or the last 24h
        // for its first ever dip.
        LocalDateTime since = tankDipReadingRepository.findFirstByTankIdOrderByIdDesc(tankId)
                .map(TankDipReading::getRecordedAt)
                .orElse(now.minusHours(24));
        double soldSince = round2(fuelSaleRepository.sumLitersSoldSince(tank.getFuelType(), since));

        double bookStock = round2(tank.getCurrentStock());
        double variance = round2(measuredStock - bookStock);
        double tolerance = round2(Math.max(dipToleranceMinLiters, soldSince * dipTolerancePercent / 100.0));
        boolean within = Math.abs(variance) <= tolerance;

        TankDipReading dip = new TankDipReading();
        dip.setTankId(tank.getTankId());
        dip.setFuelType(tank.getFuelType());
        dip.setMeasuredStock(measuredStock);
        dip.setBookStock(bookStock);
        dip.setVariance(variance);
        dip.setSalesSinceLastDip(soldSince);
        dip.setTolerance(tolerance);
        dip.setWithinTolerance(within);
        dip.setAdjusted(adjustBookStock);
        dip.setNote(trimmedNote);
        dip.setRecordedBy(currentUsername());
        dip.setRecordedAt(now);
        TankDipReading saved = tankDipReadingRepository.save(dip);

        String summary = String.format("%s dip: measured %.2fL vs book %.2fL (variance %+.2fL, tolerance ±%.2fL, %.2fL sold since last dip).",
                tank.getFuelType(), measuredStock, bookStock, variance, tolerance, soldSince);
        auditLogService.logAction(within ? "TANK_DIP_OK" : "TANK_DIP_VARIANCE", summary);

        if (adjustBookStock) {
            tank.setCurrentStock(measuredStock);
            fuelTankRepository.save(tank);
            auditLogService.logAction("TANK_STOCK_ADJUSTED", String.format(
                    "%s adjusted %s book stock from %.2fL to %.2fL (%+.2fL). Reason: %s",
                    currentUsername(), tank.getFuelType(), bookStock, measuredStock, variance, trimmedNote));
        }
        return saved;
    }

    private static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (auth != null && auth.getName() != null) ? auth.getName() : "SYSTEM_AUTO";
    }

    private static double round2(double d) {
        return Math.round(d * 100.0) / 100.0;
    }
}
