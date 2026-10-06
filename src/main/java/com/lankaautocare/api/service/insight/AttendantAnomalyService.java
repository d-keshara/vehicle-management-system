package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Spots fuel attendants whose habits stand out from everyone else's. The existing
// checks look at one shift at a time against a fixed tolerance, so someone who stays
// just inside it every shift is never flagged. This compares each attendant's
// pattern over the last weeks with the other attendants':
//   - how often they void sales
//   - how much cash they are short per shift
//   - how many litres leave the pump per shift without being recorded as a sale
// It only raises a question for Finance to look into; it doesn't accuse anyone.
@Service
public class AttendantAnomalyService {

    // Above this modified z-score a value counts as an outlier (Iglewicz & Hoaglin).
    static final double OUTLIER_Z = 3.5;
    // With few attendants the spread can't be measured reliably, so instead an
    // attendant is compared with the median of the others: this many times higher.
    static final double OUTLIER_RATIO = 3.0;
    // The robust z-score needs at least this many attendants to compare.
    static final int MIN_GROUP_FOR_Z = 4;

    public record Finding(String attendant, String metric, double value, double typical, int sample,
                          String method, double score, String severity) {}

    @Autowired private FuelSaleRepository fuelSaleRepository;
    @Autowired private ShiftHandoverRepository shiftHandoverRepository;

    @Value("${autocare.insight.anomaly-window-days:30}")
    private int windowDays;

    // Below these the difference isn't worth anyone's time, however unusual.
    @Value("${autocare.insight.min-void-rate:0.05}")
    private double minVoidRate;

    @Value("${autocare.insight.min-shortfall-per-shift:300}")
    private double minShortfallPerShift;

    @Value("${autocare.insight.min-unrecorded-liters-per-shift:2}")
    private double minUnrecordedLitersPerShift;

    // Fewer than this and one bad day would decide the result.
    @Value("${autocare.insight.min-sales:10}")
    private int minSales;

    @Value("${autocare.insight.min-shifts:3}")
    private int minShifts;

    private Clock clock = Clock.systemDefaultZone();

    public List<Finding> findings() {
        LocalDateTime since = LocalDate.now(clock).minusDays(windowDays).atStartOfDay();
        List<Finding> out = new ArrayList<>();

        // 1. Void rate per attendant.
        Map<String, int[]> sales = new HashMap<>(); // attendant -> {total, voided}
        for (FuelSale s : fuelSaleRepository.findBySaleDateBetween(since, LocalDateTime.now(clock))) {
            if (s.getAttendantName() == null || s.getAttendantName().isBlank()) continue;
            int[] counts = sales.computeIfAbsent(s.getAttendantName(), k -> new int[2]);
            counts[0]++;
            if ("VOIDED".equals(s.getStatus())) counts[1]++;
        }
        Map<String, Double> voidRate = new LinkedHashMap<>();
        Map<String, Integer> saleCount = new HashMap<>();
        sales.forEach((who, c) -> {
            if (c[0] >= minSales) {
                voidRate.put(who, (double) c[1] / c[0]);
                saleCount.put(who, c[0]);
            }
        });
        out.addAll(compare("VOID_RATE", voidRate, saleCount, minVoidRate));

        // 2 and 3. Cash short and unrecorded litres per shift.
        Map<String, List<Double>> shortfalls = new HashMap<>();
        Map<String, List<Double>> unrecorded = new HashMap<>();
        for (ShiftHandover h : shiftHandoverRepository.findByShiftStartedAtAfter(since)) {
            if (h.getAttendantUsername() == null || h.getVariance() == null) continue; // shift not counted yet
            double variance = h.getVariance().doubleValue(); // declared - expected, negative = cash short
            shortfalls.computeIfAbsent(h.getAttendantUsername(), k -> new ArrayList<>()).add(Math.max(0, -variance));
            if (h.getLiterVariance() != null) // meter litres - recorded litres, positive = fuel not rung up
                unrecorded.computeIfAbsent(h.getAttendantUsername(), k -> new ArrayList<>()).add(Math.max(0, h.getLiterVariance()));
        }
        out.addAll(compare("CASH_SHORT", perShiftAverage(shortfalls), shiftCounts(shortfalls), minShortfallPerShift));
        out.addAll(compare("UNRECORDED_LITERS", perShiftAverage(unrecorded), shiftCounts(unrecorded), minUnrecordedLitersPerShift));

        out.sort(Comparator.comparing((Finding f) -> !"HIGH".equals(f.severity())).thenComparing(f -> -f.score()));
        return out;
    }

    public record ShiftRow(Long id, LocalDateTime startedAt, LocalDateTime endedAt, Integer pump, Object expectedCash,
                           Object declaredCash, Object variance, Double meterLiters, Double recordedLiters, Double unrecordedLiters, String status) {}

    public record VoidRow(Long saleId, LocalDateTime saleDate, String fuelType, Double liters, Object amount, String reason, String voidedBy) {}

    // What the review page shows for one attendant: the findings about them and the
    // records behind them, from the same window the findings were worked out on.
    public Map<String, Object> evidence(String attendant) {
        LocalDateTime since = LocalDate.now(clock).minusDays(windowDays).atStartOfDay();
        List<FuelSale> sales = fuelSaleRepository.findBySaleDateBetween(since, LocalDateTime.now(clock)).stream()
                .filter(s -> attendant.equalsIgnoreCase(s.getAttendantName())).toList();
        List<VoidRow> voids = sales.stream().filter(s -> "VOIDED".equals(s.getStatus()))
                .sorted(Comparator.comparing(FuelSale::getSaleDate).reversed())
                .map(s -> new VoidRow(s.getSaleId(), s.getSaleDate(), s.getFuelType(), s.getLitersPumped(), s.getTotalCost(), s.getVoidReason(), s.getVoidedBy()))
                .toList();
        List<ShiftRow> shifts = shiftHandoverRepository.findByShiftStartedAtAfter(since).stream()
                .filter(h -> attendant.equalsIgnoreCase(h.getAttendantUsername()))
                .sorted(Comparator.comparing(ShiftHandover::getShiftStartedAt).reversed())
                .map(h -> new ShiftRow(h.getId(), h.getShiftStartedAt(), h.getShiftEndedAt(), h.getPumpNumber(), h.getExpectedCash(),
                        h.getDeclaredCash(), h.getVariance(), h.getMeterLiters(), h.getRecordedLiters(), h.getLiterVariance(), h.getStatus()))
                .toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("attendant", attendant);
        out.put("windowDays", windowDays);
        out.put("findings", findings().stream().filter(f -> f.attendant().equalsIgnoreCase(attendant)).toList());
        out.put("totalSales", sales.size());
        out.put("voidedSales", voids);
        out.put("shifts", shifts);
        return out;
    }

    // In the same shape as FinanceControlService's risk alerts, so they appear in that list.
    public List<Map<String, Object>> alerts() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Finding f : findings()) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("severity", f.severity());
            a.put("code", "ATTENDANT_" + f.metric());
            a.put("title", title(f));
            a.put("detail", detail(f));
            // The attendant review page, opened at the evidence for this finding.
            a.put("link", "/attendant-review?name=" + java.net.URLEncoder.encode(f.attendant(), java.nio.charset.StandardCharsets.UTF_8)
                    + "&focus=" + ("VOID_RATE".equals(f.metric()) ? "voids" : "shifts"));
            out.add(a);
        }
        return out;
    }

    // Flags each attendant whose value is both unusual among the group and big enough to matter.
    List<Finding> compare(String metric, Map<String, Double> values, Map<String, Integer> samples, double materiality) {
        List<Finding> out = new ArrayList<>();
        if (values.size() < 2) return out; // nobody to compare with
        List<Double> all = new ArrayList<>(values.values());

        for (Map.Entry<String, Double> e : values.entrySet()) {
            double value = e.getValue();
            if (value < materiality) continue;

            List<Double> others = new ArrayList<>(all);
            others.remove(value);
            double typical = Stats.median(others);

            double z = values.size() >= MIN_GROUP_FOR_Z ? Stats.robustZ(value, all) : Double.NaN;
            String method;
            double score;
            boolean outlier;
            if (!Double.isNaN(z)) {
                method = "ROBUST_Z";
                score = z;
                outlier = z >= OUTLIER_Z;
            } else {
                method = "RATIO";
                score = typical > 0 ? value / typical : Double.POSITIVE_INFINITY;
                outlier = score >= OUTLIER_RATIO;
            }
            if (!outlier) continue;

            boolean severe = "ROBUST_Z".equals(method) ? score >= 2 * OUTLIER_Z : score >= 2 * OUTLIER_RATIO;
            out.add(new Finding(e.getKey(), metric, value, typical, samples.getOrDefault(e.getKey(), 0),
                    method, Double.isInfinite(score) ? 999 : Math.round(score * 10) / 10.0, severe ? "HIGH" : "MEDIUM"));
        }
        return out;
    }

    private Map<String, Double> perShiftAverage(Map<String, List<Double>> perShift) {
        Map<String, Double> out = new LinkedHashMap<>();
        perShift.forEach((who, list) -> {
            if (list.size() >= minShifts) out.put(who, list.stream().mapToDouble(Double::doubleValue).average().orElse(0));
        });
        return out;
    }

    private static Map<String, Integer> shiftCounts(Map<String, List<Double>> perShift) {
        Map<String, Integer> out = new HashMap<>();
        perShift.forEach((who, list) -> out.put(who, list.size()));
        return out;
    }

    private String title(Finding f) {
        return switch (f.metric()) {
            case "VOID_RATE" -> "Unusually many voided fuel sales";
            case "CASH_SHORT" -> "Cash repeatedly short at shift end";
            default -> "Fuel leaving the pump without a sale";
        };
    }

    private String detail(Finding f) {
        String compared = "ROBUST_Z".equals(f.method())
                ? "far outside the usual range for the station"
                : (f.typical() > 0 ? String.format("%.1f× the other attendants", f.value() / f.typical()) : "while the other attendants are at zero");
        String period = "in the last " + windowDays + " days";
        return switch (f.metric()) {
            case "VOID_RATE" -> String.format("%s voided %.0f%% of %d sales %s; the others' median is %.0f%% (%s). Worth checking the void reasons.",
                    f.attendant(), f.value() * 100, f.sample(), period, f.typical() * 100, compared);
            case "CASH_SHORT" -> String.format("%s was short Rs. %,.0f per shift on average over %d shifts %s; the others' median is Rs. %,.0f (%s).",
                    f.attendant(), f.value(), f.sample(), period, f.typical(), compared);
            default -> String.format("On %s's shifts the pump meter showed %.1f L more than was rung up, per shift on average over %d shifts %s; the others' median is %.1f L (%s).",
                    f.attendant(), f.value(), f.sample(), period, f.typical(), compared);
        };
    }
}
