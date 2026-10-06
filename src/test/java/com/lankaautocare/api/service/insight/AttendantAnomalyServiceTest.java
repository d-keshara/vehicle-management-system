package com.lankaautocare.api.service.insight;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import com.lankaautocare.api.service.insight.AttendantAnomalyService.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttendantAnomalyServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 4);

    private final List<FuelSale> sales = new ArrayList<>();
    private final List<ShiftHandover> shifts = new ArrayList<>();
    private AttendantAnomalyService service;

    @BeforeEach
    void setUp() {
        FuelSaleRepository saleRepo = mock(FuelSaleRepository.class);
        ShiftHandoverRepository shiftRepo = mock(ShiftHandoverRepository.class);
        when(saleRepo.findBySaleDateBetween(any(), any())).thenReturn(sales);
        when(shiftRepo.findByShiftStartedAtAfter(any())).thenReturn(shifts);

        service = new AttendantAnomalyService();
        ReflectionTestUtils.setField(service, "fuelSaleRepository", saleRepo);
        ReflectionTestUtils.setField(service, "shiftHandoverRepository", shiftRepo);
        ReflectionTestUtils.setField(service, "windowDays", 30);
        ReflectionTestUtils.setField(service, "minVoidRate", 0.05);
        ReflectionTestUtils.setField(service, "minShortfallPerShift", 300.0);
        ReflectionTestUtils.setField(service, "minUnrecordedLitersPerShift", 2.0);
        ReflectionTestUtils.setField(service, "minSales", 10);
        ReflectionTestUtils.setField(service, "minShifts", 3);
        ReflectionTestUtils.setField(service, "clock",
                Clock.fixed(TODAY.atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault()));
    }

    private void sales(String attendant, int total, int voided) {
        for (int i = 0; i < total; i++) {
            FuelSale s = new FuelSale();
            s.setAttendantName(attendant);
            s.setSaleDate(TODAY.minusDays(i % 20).atTime(10, 0));
            s.setStatus(i < voided ? "VOIDED" : null);
            sales.add(s);
        }
    }

    private void shift(String attendant, double cashVariance, Double literVariance) {
        ShiftHandover h = new ShiftHandover();
        h.setAttendantUsername(attendant);
        h.setShiftStartedAt(TODAY.minusDays(shifts.size() % 20).atTime(6, 0));
        h.setVariance(BigDecimal.valueOf(cashVariance));
        h.setLiterVariance(literVariance);
        shifts.add(h);
    }

    @Test
    void attendantVoidingFarMoreThanEveryoneElseIsFlagged() {
        sales("amal", 100, 2);
        sales("kasun", 100, 3);
        sales("sunil", 100, 2);
        sales("ruwan", 100, 3);
        sales("nimal", 100, 15);

        List<Finding> found = service.findings();
        assertEquals(1, found.size());
        Finding f = found.get(0);
        assertEquals("nimal", f.attendant());
        assertEquals("VOID_RATE", f.metric());
        assertEquals("ROBUST_Z", f.method(), "5 attendants is enough for the robust z-score");
        assertEquals(0.15, f.value(), 1e-9);
    }

    @Test
    void smallStationFallsBackToComparingWithTheOthersMedian() {
        sales("amal", 50, 1);
        sales("nimal", 50, 10);

        Finding f = service.findings().get(0);
        assertEquals("nimal", f.attendant());
        assertEquals("RATIO", f.method());
        assertEquals(10.0, f.score(), 0.01);
        assertEquals("HIGH", f.severity());
    }

    @Test
    void unusualButTinyDifferencesAreIgnored() {
        sales("amal", 100, 0);
        sales("kasun", 100, 0);
        sales("nimal", 100, 3); // 3% is above the others but below the 5% that matters
        assertTrue(service.findings().isEmpty());
    }

    @Test
    void tooFewSalesOrShiftsAreNotJudged() {
        sales("amal", 50, 1);
        sales("nimal", 5, 4); // 80%, but only 5 sales
        for (int i = 0; i < 2; i++) shift("nimal", -5000, 0.0); // only 2 shifts
        for (int i = 0; i < 5; i++) shift("amal", 0, 0.0);
        assertTrue(service.findings().isEmpty());
    }

    @Test
    void repeatedCashShortagesAndUnrecordedLitresAreFlagged() {
        for (int i = 0; i < 6; i++) {
            shift("amal", i % 2 == 0 ? -50 : 20, 0.2);
            shift("kasun", -80, 0.0);
            shift("nimal", -1200, 9.0); // short Rs. 1,200 and 9 L unaccounted every shift
        }

        List<Finding> found = service.findings();
        assertTrue(found.stream().anyMatch(f -> f.attendant().equals("nimal") && f.metric().equals("CASH_SHORT")));
        assertTrue(found.stream().anyMatch(f -> f.attendant().equals("nimal") && f.metric().equals("UNRECORDED_LITERS")));
        assertTrue(found.stream().noneMatch(f -> !f.attendant().equals("nimal")));
    }

    @Test
    void cashOverIsNotTreatedAsShort() {
        for (int i = 0; i < 5; i++) {
            shift("amal", -20, null);
            shift("kasun", -30, null);
            shift("nimal", 2000, null); // over, not short
        }
        assertTrue(service.findings().isEmpty());
    }

    @Test
    void evidenceListsThatAttendantsVoidsAndShiftsOnly() {
        sales("amal", 50, 1);
        sales("nimal", 50, 10);
        for (int i = 0; i < 4; i++) { shift("nimal", -900, 5.0); shift("amal", -20, 0.1); }

        Map<String, Object> e = service.evidence("nimal");
        assertEquals(50, e.get("totalSales"));
        assertEquals(10, ((List<?>) e.get("voidedSales")).size());
        assertEquals(4, ((List<?>) e.get("shifts")).size());
        assertFalse(((List<?>) e.get("findings")).isEmpty());
    }

    @Test
    void alertsUseTheRiskAlertShapeAndReadPlainly() {
        sales("amal", 50, 1);
        sales("nimal", 50, 10);

        Map<String, Object> alert = service.alerts().get(0);
        assertEquals("HIGH", alert.get("severity"));
        assertEquals("ATTENDANT_VOID_RATE", alert.get("code"));
        assertEquals("/attendant-review?name=nimal&focus=voids", alert.get("link"));
        String detail = (String) alert.get("detail");
        assertTrue(detail.contains("nimal voided 20% of 50 sales"), detail);
        assertTrue(detail.contains("10.0× the other attendants"), detail);
    }
}
