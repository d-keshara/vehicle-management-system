package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// The executive figures come from the records: each rupee counted once, in the right day.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnalyticsServiceTest {

    @Mock private InvoicePaymentRepository paymentRepository;
    @Mock private CustomerInvoiceRepository invoiceRepository;
    @Mock private RetailTransactionRepository retailTransactionRepository;
    @Mock private FuelSaleRepository fuelSaleRepository;
    @Mock private FuelTankRepository fuelTankRepository;
    @Mock private ServiceBookingRepository bookingRepository;
    @Mock private AccountsPayableRepository payableRepository;
    @Mock private SparePartService sparePartService;
    @InjectMocks private AnalyticsService service;

    private final LocalDateTime now = LocalDate.now().atTime(9, 30);

    private static InvoicePayment payment(String sourceType, String method, String amount, LocalDateTime when) {
        CustomerInvoice inv = new CustomerInvoice();
        inv.setSourceType(sourceType);
        InvoicePayment p = new InvoicePayment();
        p.setInvoice(inv);
        p.setMethod(method);
        p.setAmount(new BigDecimal(amount));
        ReflectionTestUtils.setField(p, "paidAt", when);
        return p;
    }

    private static RetailTransaction counterSale(double net, LocalDateTime when) {
        RetailTransaction t = new RetailTransaction();
        t.setNetTotal(net);
        t.setTotalRevenue(net);
        ReflectionTestUtils.setField(t, "transactionDate", when);
        return t;
    }

    private static FuelSale fuel(String type, double liters, String cost, LocalDateTime when, boolean voided) {
        FuelSale s = new FuelSale();
        s.setFuelType(type);
        s.setLitersPumped(liters);
        s.setTotalCost(new BigDecimal(cost));
        s.setSaleDate(when);
        if (voided) s.setStatus("VOIDED");
        return s;
    }

    private static ServiceBooking job(String status) {
        ServiceBooking b = new ServiceBooking();
        b.setStatus(status);
        return b;
    }

    private static AccountsPayable bill(double amount, double paid, LocalDate due) {
        AccountsPayable ap = new AccountsPayable();
        ap.setTotalInvoiceAmount(amount);
        ap.setAmountPaid(paid);
        ap.setDueDate(due);
        return ap;
    }

    @BeforeEach
    void setUp() {
        when(paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(any(), any())).thenReturn(List.of(
                payment(CustomerInvoice.SERVICE_JOB, InvoicePayment.CASH, "10000.00", now),
                payment(CustomerInvoice.SERVICE_JOB, InvoicePayment.LOYALTY_POINTS, "500.00", now),   // points are not money
                payment(CustomerInvoice.POS_SALE, InvoicePayment.CASH, "5400.00", now),               // counted from the POS sale instead
                payment(CustomerInvoice.SERVICE_JOB, InvoicePayment.ONLINE, "3000.00", now.minusDays(1))));
        when(retailTransactionRepository.findByTransactionDateBetween(any(), any())).thenReturn(List.of(counterSale(5400.0, now)));
        when(fuelSaleRepository.findBySaleDateBetween(any(), any())).thenReturn(List.of(
                fuel("Petrol 92", 20.0, "7300.00", now.withHour(8), false),
                fuel("Diesel", 10.0, "3000.00", now.withHour(9), false),
                fuel("Petrol 92", 99.0, "36135.00", now, true),                                        // voided
                fuel("Petrol 92", 5.0, "1825.00", now.minusDays(1), false)));
        when(bookingRepository.findAll()).thenReturn(List.of(job(ServiceBooking.PENDING), job(ServiceBooking.CONFIRMED),
                job(ServiceBooking.IN_PROGRESS), job(ServiceBooking.COMPLETED), job(ServiceBooking.COMPLETED), job(ServiceBooking.CANCELLED)));
        when(payableRepository.findByStatusNot("PAID")).thenReturn(List.of(
                bill(100000, 50000, LocalDate.now().minusDays(3)),   // overdue 50,000
                bill(5000, 0, LocalDate.now().plusDays(2)),          // due this week
                bill(85000, 0, LocalDate.now().plusDays(20))));
        when(invoiceRepository.findByStatusInOrderByIssuedAtAsc(any())).thenReturn(List.of());
        when(fuelTankRepository.findAll()).thenReturn(List.of());
        when(sparePartService.lowStock()).thenReturn(List.of());
    }

    @SuppressWarnings("unchecked")
    @Test
    void summaryCountsEachSourceOnceAndByDay() {
        Map<String, Object> summary = service.executiveSummary();

        Map<String, Object> revenue = (Map<String, Object>) summary.get("revenue");
        assertEquals(new BigDecimal("10000.00"), revenue.get("workshop"));
        assertEquals(new BigDecimal("5400.00"), revenue.get("pos"));
        assertEquals(new BigDecimal("10300.00"), revenue.get("fuel"));
        assertEquals(new BigDecimal("25700.00"), revenue.get("today"));
        assertEquals(new BigDecimal("4825.00"), revenue.get("yesterday"));
        assertEquals(new BigDecimal("30525.00"), revenue.get("weekTotal"));

        List<Map<String, Object>> week = (List<Map<String, Object>>) summary.get("week");
        assertEquals(7, week.size());
        assertEquals(LocalDate.now().toString(), week.get(6).get("date"));

        Map<String, Object> workshop = (Map<String, Object>) summary.get("workshop");
        assertEquals(2L, workshop.get("active"));
        assertEquals(1L, workshop.get("awaitingConfirmation"));
        assertEquals(2L, workshop.get("awaitingPayment"));

        Map<String, Object> suppliers = (Map<String, Object>) summary.get("suppliers");
        assertEquals(new BigDecimal("140000.00"), suppliers.get("owed"));
        assertEquals(new BigDecimal("50000.00"), suppliers.get("overdue"));
        assertEquals(new BigDecimal("5000.00"), suppliers.get("dueThisWeek"));

        Map<String, Object> fuel = (Map<String, Object>) summary.get("fuel");
        assertEquals(30.0, fuel.get("litersToday"));
        assertEquals(5.0, fuel.get("litersYesterday"));
        assertEquals(List.of("Diesel", "Petrol 92"), fuel.get("types"));
    }

    @Test
    void intradayAddsWorkshopPaymentsToCounterAndFuelSales() {
        when(paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(any(), any())).thenReturn(List.of(
                payment(CustomerInvoice.SERVICE_JOB, InvoicePayment.CASH, "10000.00", now),
                payment(CustomerInvoice.POS_SALE, InvoicePayment.CASH, "5400.00", now)));
        when(fuelSaleRepository.findBySaleDateBetween(any(), any())).thenReturn(List.of(fuel("Diesel", 10.0, "3000.00", now, false)));

        List<Map<String, Object>> hours = service.intradayCashflow();

        // 09:00 — workshop 10,000 + counter 5,400 (once) + fuel 3,000
        assertEquals(18400.0, hours.get(9).get("amount"));
        assertEquals(0.0, hours.get(10).get("amount"));
    }
}
