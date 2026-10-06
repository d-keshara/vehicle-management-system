package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.entity.FuelDelivery;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.StockMovement;
import com.lankaautocare.api.entity.SupplyRequest;
import com.lankaautocare.api.repository.FuelDeliveryRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import com.lankaautocare.api.repository.SparePartRepository;
import com.lankaautocare.api.repository.StockMovementRepository;
import com.lankaautocare.api.repository.SupplyRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Predicts when each spare part and fuel tank will run out, and the last day to
// order so the delivery lands before it does. The existing low-stock alert only
// fires once stock has already dropped below a fixed minimum; this looks ahead
// using how fast the item is actually being used and how long suppliers take.
@Service
public class StockForecastService {

    public static final String ORDER_NOW = "ORDER_NOW";    // a new order would arrive after it runs out, or only just before
    public static final String ORDER_SOON = "ORDER_SOON";  // order within the next week
    public static final String ON_ORDER = "ON_ORDER";      // would need ordering, but an order is already on its way
    public static final String OK = "OK";
    public static final String NO_USAGE = "NO_USAGE";      // not used in the window, nothing to forecast

    private static final List<String> STATUS_ORDER = List.of(ORDER_NOW, ORDER_SOON, ON_ORDER, OK, NO_USAGE);
    private static final Set<String> CONSUMPTION = Set.of(StockMovement.JOB_USAGE, StockMovement.POS_SALE, StockMovement.WARRANTY_OUT);
    private static final List<String> OPEN_PO = List.of("PENDING_DISPATCH", "DISPATCHED");
    private static final List<String> OPEN_DELIVERY = List.of("ORDERED", "DISPATCHED");

    // How much later usage counts compared with earlier usage (see Stats).
    private static final double HALF_LIFE_DAYS = 7;

    //   key/name          part code and name, or fuel type
    //   dailyUsage        recent-weighted units (or litres) used per day
    //   daysLeft          stock / dailyUsage; null when nothing was used
    //   leadTimeDays      supplier's usual delivery time (from past orders where known)
    //   orderBy           last day to order so it arrives with the safety margin to spare
    //   onOrder           quantity already ordered and not yet received
    //   suggestedOrder    enough for 30 days after the delivery arrives
    //   confidence        LOW / MEDIUM / HIGH, from how much history there is
    public record Forecast(String key, String name, String unit, double stock, double dailyUsage, Double daysLeft,
                           LocalDate runsOutOn, double leadTimeDays, String leadTimeSource, LocalDate orderBy,
                           double onOrder, double suggestedOrder, String status, String confidence, int daysOfHistory) {}

    @Autowired private SparePartRepository sparePartRepository;
    @Autowired private StockMovementRepository stockMovementRepository;
    @Autowired private SupplyRequestRepository supplyRequestRepository;
    @Autowired private FuelTankRepository fuelTankRepository;
    @Autowired private FuelSaleRepository fuelSaleRepository;
    @Autowired private FuelDeliveryRepository fuelDeliveryRepository;

    // How many past days of usage the forecast looks at.
    @Value("${autocare.insight.window-days:30}")
    private int windowDays;

    // Used when a part has never been ordered through the system before.
    @Value("${autocare.insight.parts-lead-days:5}")
    private double defaultPartsLeadDays;

    // Fuel orders don't record when they were placed, so this is a setting.
    @Value("${autocare.insight.fuel-lead-days:2}")
    private double fuelLeadDays;

    // Extra days of stock wanted on top of the delivery time.
    @Value("${autocare.insight.safety-days:2}")
    private double safetyDays;

    private Clock clock = Clock.systemDefaultZone();

    // --- Spare parts ---------------------------------------------------------------

    public List<Forecast> parts() {
        LocalDate today = LocalDate.now(clock);
        LocalDate windowStart = today.minusDays(windowDays - 1L);

        // Daily usage per part from the stock ledger, and when each part first appears in it.
        Map<Long, double[]> usage = new HashMap<>();
        Map<Long, LocalDate> addedOn = new HashMap<>();
        for (StockMovement m : stockMovementRepository.findByCreatedAtAfter(windowStart.atStartOfDay())) {
            if (m.getPartId() == null || m.getCreatedAt() == null) continue;
            LocalDate day = m.getCreatedAt().toLocalDate();
            if (StockMovement.INITIAL.equals(m.getType())) addedOn.merge(m.getPartId(), day, (a, b) -> a.isBefore(b) ? a : b);
            if (CONSUMPTION.contains(m.getType()) && m.getQuantityChange() < 0) {
                int index = (int) ChronoUnit.DAYS.between(windowStart, day);
                if (index >= 0 && index < windowDays)
                    usage.computeIfAbsent(m.getPartId(), k -> Stats.zeros(windowDays))[index] += -m.getQuantityChange();
            }
        }

        Map<String, List<Double>> leadTimes = partLeadTimes();
        List<Double> allLeadTimes = leadTimes.values().stream().flatMap(List::stream).toList();
        Map<String, Double> onOrder = new HashMap<>();
        for (SupplyRequest po : supplyRequestRepository.findByStatusIn(OPEN_PO)) {
            if (po.getPartCode() != null && po.getQuantityRequested() != null)
                onOrder.merge(po.getPartCode().toUpperCase(), po.getQuantityRequested().doubleValue(), Double::sum);
        }

        List<Forecast> out = new ArrayList<>();
        for (SparePart part : sparePartRepository.findAll()) {
            if (Boolean.FALSE.equals(part.getActive())) continue; // discontinued parts aren't reordered
            String code = part.getPartCode() == null ? "" : part.getPartCode().toUpperCase();

            // A part added part-way through the window is only judged on the days it existed.
            LocalDate from = addedOn.getOrDefault(part.getPartID(), windowStart);
            if (from.isBefore(windowStart)) from = windowStart;
            int offset = (int) ChronoUnit.DAYS.between(windowStart, from);
            double[] daily = usage.getOrDefault(part.getPartID(), Stats.zeros(windowDays));
            double[] observed = Arrays.copyOfRange(daily, offset, windowDays);

            double lead;
            String leadSource;
            List<Double> own = leadTimes.get(code);
            if (own != null && !own.isEmpty()) {
                lead = Stats.median(own);
                leadSource = "this part's past " + own.size() + " order(s)";
            } else if (!allLeadTimes.isEmpty()) {
                lead = Stats.median(allLeadTimes);
                leadSource = "typical for all parts";
            } else {
                lead = defaultPartsLeadDays;
                leadSource = "default setting";
            }

            out.add(forecast(code, part.getName(), "units", part.getCurrentStock() == null ? 0 : part.getCurrentStock(),
                    observed, lead, leadSource, onOrder.getOrDefault(code, 0.0), today, true));
        }
        out.sort(ORDERING);
        return out;
    }

    // Days from placing each purchase order to receiving it, per part code. The
    // receipt is the PURCHASE movement written when the order is received ("PO-00012").
    private Map<String, List<Double>> partLeadTimes() {
        Map<String, LocalDateTime> receivedAt = new HashMap<>();
        for (StockMovement m : stockMovementRepository.findByType(StockMovement.PURCHASE)) {
            if (m.getReference() != null && m.getCreatedAt() != null) receivedAt.putIfAbsent(m.getReference(), m.getCreatedAt());
        }
        Map<String, List<Double>> out = new HashMap<>();
        for (SupplyRequest po : supplyRequestRepository.findByStatusIn(List.of("RECEIVED"))) {
            LocalDateTime received = receivedAt.get(String.format("PO-%05d", po.getId()));
            if (received == null || po.getOrderDate() == null || po.getPartCode() == null) continue;
            double days = ChronoUnit.MINUTES.between(po.getOrderDate(), received) / (60.0 * 24);
            if (days >= 0) out.computeIfAbsent(po.getPartCode().toUpperCase(), k -> new ArrayList<>()).add(days);
        }
        return out;
    }

    // --- Fuel tanks ----------------------------------------------------------------

    public List<Forecast> fuel() {
        LocalDate today = LocalDate.now(clock);
        LocalDate windowStart = today.minusDays(windowDays - 1L);

        Map<String, double[]> usage = new HashMap<>();
        LocalDate firstSale = null;
        for (FuelSale s : fuelSaleRepository.findBySaleDateBetween(windowStart.atStartOfDay(), today.plusDays(1).atStartOfDay())) {
            if ("VOIDED".equals(s.getStatus()) || s.getSaleDate() == null || s.getFuelType() == null) continue;
            LocalDate day = s.getSaleDate().toLocalDate();
            if (firstSale == null || day.isBefore(firstSale)) firstSale = day;
            int index = (int) ChronoUnit.DAYS.between(windowStart, day);
            if (index >= 0 && index < windowDays)
                usage.computeIfAbsent(s.getFuelType(), k -> Stats.zeros(windowDays))[index] += s.getLitersPumped() == null ? 0 : s.getLitersPumped();
        }
        // Before the first recorded sale the station wasn't selling through the system yet.
        int offset = firstSale == null ? 0 : (int) ChronoUnit.DAYS.between(windowStart, firstSale);

        List<Forecast> out = new ArrayList<>();
        for (FuelTank tank : fuelTankRepository.findAll()) {
            double[] daily = usage.getOrDefault(tank.getFuelType(), Stats.zeros(windowDays));
            double[] observed = Arrays.copyOfRange(daily, offset, windowDays);
            double coming = 0;
            for (FuelDelivery d : fuelDeliveryRepository.findByFuelTypeAndStatusIn(tank.getFuelType(), OPEN_DELIVERY))
                coming += d.getLitersOrdered() == null ? 0 : d.getLitersOrdered();
            out.add(forecast(tank.getFuelType(), tank.getFuelType(), "litres",
                    tank.getCurrentStock() == null ? 0 : tank.getCurrentStock(), observed, fuelLeadDays, "setting", coming, today, false));
        }
        out.sort(ORDERING);
        return out;
    }

    // --- Shared ----------------------------------------------------------------------

    private Forecast forecast(String key, String name, String unit, double stock, double[] observed, double lead,
                              String leadSource, double onOrder, LocalDate today, boolean wholeUnits) {
        double rate = Stats.recentWeightedDailyRate(observed, HALF_LIFE_DAYS);
        int usedDays = 0;
        for (double v : observed) if (v > 0) usedDays++;
        String confidence = observed.length < 7 || usedDays < 3 ? "LOW" : observed.length < 21 ? "MEDIUM" : "HIGH";
        double leadRounded = Math.round(lead * 10) / 10.0;

        if (rate <= 0) {
            return new Forecast(key, name, unit, stock, 0, null, null, leadRounded, leadSource, null,
                    onOrder, 0, NO_USAGE, confidence, observed.length);
        }

        double daysLeft = stock / rate;
        double buffer = lead + safetyDays;
        String status;
        if (daysLeft <= buffer + 7) {
            boolean urgent = daysLeft <= buffer;
            status = onOrder > 0 ? ON_ORDER : urgent ? ORDER_NOW : ORDER_SOON;
        } else {
            status = OK;
        }
        LocalDate orderBy = today.plusDays((long) Math.max(0, Math.floor(daysLeft - buffer)));
        double suggested = Math.max(0, rate * (buffer + 30) - stock - onOrder);
        suggested = wholeUnits ? Math.ceil(suggested) : Math.ceil(suggested / 100) * 100; // fuel in 100 L steps

        return new Forecast(key, name, unit, stock, round(rate), round(daysLeft),
                today.plusDays((long) Math.floor(daysLeft)), leadRounded, leadSource, orderBy,
                onOrder, suggested, status, confidence, observed.length);
    }

    private static final Comparator<Forecast> ORDERING = Comparator
            .comparingInt((Forecast f) -> STATUS_ORDER.indexOf(f.status()))
            .thenComparing(f -> f.daysLeft() == null ? Double.MAX_VALUE : f.daysLeft());

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
