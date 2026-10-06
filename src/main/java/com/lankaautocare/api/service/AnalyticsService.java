package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.*;

// Figures for the dashboards, worked out from the books rather than typed in:
// money actually received (workshop bills, counter sales, fuel), the state of
// the workshop, what is owed to suppliers and by customers, and fuel volumes.
@Service
public class AnalyticsService {

    private static final int TREND_DAYS = 7;
    // Fuel chart: one point every this many hours.
    private static final int FUEL_STEP_HOURS = 2;

    @Autowired private InvoicePaymentRepository paymentRepository;
    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private RetailTransactionRepository retailTransactionRepository;
    @Autowired private FuelSaleRepository fuelSaleRepository;
    @Autowired private FuelTankRepository fuelTankRepository;
    @Autowired private ServiceBookingRepository bookingRepository;
    @Autowired private AccountsPayableRepository payableRepository;
    @Autowired private SparePartService sparePartService;

    // Money received in a period, by where it came from.
    private record Takings(BigDecimal workshop, BigDecimal pos, BigDecimal fuel) {
        BigDecimal total() {
            return workshop.add(pos).add(fuel);
        }
    }

    public Map<String, Object> executiveSummary() {
        LocalDate today = LocalDate.now();
        LocalDateTime windowStart = today.minusDays(TREND_DAYS - 1L).atStartOfDay();
        LocalDateTime windowEnd = today.plusDays(1).atStartOfDay();

        // One read of each source for the whole week, then bucketed by day.
        List<InvoicePayment> payments = paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(windowStart, windowEnd);
        List<RetailTransaction> sales = retailTransactionRepository.findByTransactionDateBetween(windowStart, windowEnd);
        List<FuelSale> fuelSales = fuelSaleRepository.findBySaleDateBetween(windowStart, windowEnd).stream()
                .filter(s -> !s.isVoided() && s.getSaleDate() != null).toList();

        List<Map<String, Object>> week = new ArrayList<>();
        Takings todayTakings = null, yesterdayTakings = null;
        for (int i = TREND_DAYS - 1; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            Takings t = takings(day, payments, sales, fuelSales);
            if (i == 0) todayTakings = t;
            if (i == 1) yesterdayTakings = t;
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", day.toString());
            point.put("label", day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH));
            point.put("workshop", t.workshop());
            point.put("pos", t.pos());
            point.put("fuel", t.fuel());
            point.put("total", t.total());
            week.add(point);
        }

        Map<String, Object> revenue = new LinkedHashMap<>();
        revenue.put("today", todayTakings.total());
        revenue.put("yesterday", yesterdayTakings.total());
        revenue.put("workshop", todayTakings.workshop());
        revenue.put("pos", todayTakings.pos());
        revenue.put("fuel", todayTakings.fuel());
        revenue.put("weekTotal", week.stream().map(p -> (BigDecimal) p.get("total")).reduce(zero(), BigDecimal::add));

        // Workshop floor.
        List<ServiceBooking> bookings = bookingRepository.findAll();
        Map<String, Object> workshop = new LinkedHashMap<>();
        workshop.put("active", count(bookings, ServiceBooking.CONFIRMED, ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED));
        workshop.put("inProgress", count(bookings, ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED));
        workshop.put("awaitingConfirmation", count(bookings, ServiceBooking.PENDING));
        workshop.put("awaitingPayment", count(bookings, ServiceBooking.COMPLETED));
        workshop.put("toHandOver", bookings.stream().filter(b -> ServiceBooking.PAID.equals(b.getStatus()) && b.getHandedOverAt() == null).count());

        // Owed to suppliers.
        BigDecimal owed = zero(), dueThisWeek = zero(), overdue = zero();
        int openBills = 0;
        for (AccountsPayable ap : payableRepository.findByStatusNot("PAID")) {
            BigDecimal balance = money(ap.getTotalInvoiceAmount()).subtract(money(ap.getAmountPaid()));
            if (balance.signum() <= 0) continue;
            openBills++;
            owed = owed.add(balance);
            if (ap.getDueDate().isBefore(today)) overdue = overdue.add(balance);
            else if (!ap.getDueDate().isAfter(today.plusDays(7))) dueThisWeek = dueThisWeek.add(balance);
        }
        Map<String, Object> suppliers = new LinkedHashMap<>();
        suppliers.put("owed", owed);
        suppliers.put("dueThisWeek", dueThisWeek);
        suppliers.put("overdue", overdue);
        suppliers.put("openBills", openBills);

        // Owed by customers.
        List<CustomerInvoice> open = invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID));
        Map<String, Object> customers = new LinkedHashMap<>();
        customers.put("owed", open.stream().map(CustomerInvoice::getBalanceDue).reduce(zero(), BigDecimal::add));
        customers.put("openInvoices", open.size());

        // Fuel: litres today and yesterday, tanks at or under their reorder level, and
        // today's running total per fuel type for the chart.
        List<FuelSale> todaysFuel = fuelSales.stream().filter(s -> s.getSaleDate().toLocalDate().equals(today)).toList();
        Map<String, Object> fuel = new LinkedHashMap<>();
        fuel.put("litersToday", liters(todaysFuel));
        fuel.put("litersYesterday", liters(fuelSales.stream().filter(s -> s.getSaleDate().toLocalDate().equals(today.minusDays(1))).toList()));
        fuel.put("lowTanks", fuelTankRepository.findAll().stream()
                .filter(t -> t.getReorderLevel() != null && t.getCurrentStock() != null && t.getCurrentStock() <= t.getReorderLevel())
                .map(FuelTank::getFuelType).sorted().toList());
        List<String> fuelTypes = todaysFuel.stream().map(FuelSale::getFuelType).distinct().sorted().toList();
        fuel.put("types", fuelTypes);
        fuel.put("cumulative", cumulativeFuel(todaysFuel, fuelTypes));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", LocalDateTime.now());
        out.put("revenue", revenue);
        out.put("week", week);
        out.put("workshop", workshop);
        out.put("suppliers", suppliers);
        out.put("customers", customers);
        out.put("fuel", fuel);
        out.put("lowStockParts", sparePartService.lowStock().size());
        return out;
    }

    // Money received per hour today: workshop bill payments, counter sales and fuel.
    public record DayTakings(BigDecimal workshop, BigDecimal pos, BigDecimal fuel, BigDecimal total) {}

    // Money taken on one day, split as on the dashboard (used by the daily brief).
    public DayTakings takingsOn(LocalDate day) {
        LocalDateTime start = day.atStartOfDay(), end = day.plusDays(1).atStartOfDay();
        Takings t = takings(day,
                paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(start, end),
                retailTransactionRepository.findByTransactionDateBetween(start, end),
                fuelSaleRepository.findBySaleDateBetween(start, end).stream().filter(s -> !s.isVoided() && s.getSaleDate() != null).toList());
        return new DayTakings(t.workshop(), t.pos(), t.fuel(), t.total());
    }

    public List<Map<String, Object>> intradayCashflow() {
        LocalDate today = LocalDate.now();
        LocalDateTime start = today.atStartOfDay(), end = today.plusDays(1).atStartOfDay();
        double[] hourly = new double[24];

        for (FuelSale sale : fuelSaleRepository.findBySaleDateBetween(start, end)) {
            if (sale.getSaleDate() != null && sale.getTotalCost() != null && !sale.isVoided()) {
                hourly[sale.getSaleDate().getHour()] += sale.getTotalCost().doubleValue();
            }
        }
        for (RetailTransaction txn : retailTransactionRepository.findByTransactionDateBetween(start, end)) {
            if (txn.getTransactionDate() != null) hourly[txn.getTransactionDate().getHour()] += posAmount(txn).doubleValue();
        }
        for (InvoicePayment p : paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(start, end)) {
            if (isWorkshopMoney(p)) hourly[p.getPaidAt().getHour()] += p.getAmount().doubleValue();
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (int hour = 0; hour < 24; hour++) result.add(Map.of("hour", hour, "amount", hourly[hour]));
        return result;
    }

    // --- helpers ----------------------------------------------------------------------

    // Counter sales are counted from the POS transaction, so their invoice payments
    // are left out here; only workshop bills are taken from the payment records.
    private static Takings takings(LocalDate day, List<InvoicePayment> payments, List<RetailTransaction> sales, List<FuelSale> fuelSales) {
        BigDecimal workshop = payments.stream()
                .filter(p -> p.getPaidAt().toLocalDate().equals(day) && isWorkshopMoney(p))
                .map(InvoicePayment::getAmount).reduce(zero(), BigDecimal::add);
        BigDecimal pos = sales.stream()
                .filter(t -> t.getTransactionDate() != null && t.getTransactionDate().toLocalDate().equals(day))
                .map(AnalyticsService::posAmount).reduce(zero(), BigDecimal::add);
        BigDecimal fuel = fuelSales.stream()
                .filter(s -> s.getSaleDate().toLocalDate().equals(day) && s.getTotalCost() != null)
                .map(FuelSale::getTotalCost).reduce(zero(), BigDecimal::add);
        return new Takings(workshop, pos, fuel);
    }

    // Real money (not loyalty points) paid on a workshop job's bill.
    private static boolean isWorkshopMoney(InvoicePayment p) {
        return !InvoicePayment.LOYALTY_POINTS.equals(p.getMethod())
                && CustomerInvoice.SERVICE_JOB.equals(p.getInvoice().getSourceType());
    }

    private static BigDecimal posAmount(RetailTransaction t) {
        Double amount = t.getNetTotal() != null && t.getNetTotal() > 0 ? t.getNetTotal() : t.getTotalRevenue();
        return money(amount);
    }

    private static long count(List<ServiceBooking> bookings, String... statuses) {
        Set<String> wanted = Set.of(statuses);
        return bookings.stream().filter(b -> wanted.contains(b.getStatus())).count();
    }

    private static double liters(List<FuelSale> sales) {
        double total = sales.stream().mapToDouble(s -> s.getLitersPumped() == null ? 0 : s.getLitersPumped()).sum();
        return Math.round(total * 100.0) / 100.0;
    }

    // Running litres per fuel type up to each point in the day (up to the current hour).
    private static List<Map<String, Object>> cumulativeFuel(List<FuelSale> todaysFuel, List<String> fuelTypes) {
        List<Map<String, Object>> points = new ArrayList<>();
        int lastHour = LocalDateTime.now().getHour();
        for (int hour = 0; hour <= 24; hour += FUEL_STEP_HOURS) {
            int upTo = hour;
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("time", String.format("%02d:00", hour));
            for (String type : fuelTypes) {
                point.put(type, liters(todaysFuel.stream().filter(s -> type.equals(s.getFuelType()) && s.getSaleDate().getHour() < upTo).toList()));
            }
            points.add(point);
            if (hour > lastHour) break;
        }
        return points;
    }

    private static BigDecimal money(Double v) {
        return BigDecimal.valueOf(v == null ? 0.0 : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return com.lankaautocare.api.util.Money.ZERO;
    }
}
