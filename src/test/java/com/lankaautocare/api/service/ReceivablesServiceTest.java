package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.RepaymentPlan;
import com.lankaautocare.api.repository.RepaymentPlanRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

// The instalment schedule is derived from the invoice's payments, so these
// check the arithmetic: rounding, how payments fill instalments, and overdue.
@ExtendWith(MockitoExtension.class)
class ReceivablesServiceTest {

    @Mock private RepaymentPlanRepository planRepository;
    @InjectMocks private ReceivablesService service;

    private static CustomerInvoice invoice(String total, String paid) {
        CustomerInvoice inv = new CustomerInvoice();
        inv.setInvoiceId(7L);
        inv.setTotalAmount(new BigDecimal(total));
        inv.setAmountPaid(new BigDecimal(paid));
        inv.setBalanceDue(new BigDecimal(total).subtract(new BigDecimal(paid)));
        return inv;
    }

    private void plan(CustomerInvoice inv, int installments, String frequency, LocalDate firstDue, String planned, String paidBefore) {
        RepaymentPlan p = new RepaymentPlan();
        p.setInvoice(inv);
        p.setInstallments(installments);
        p.setFrequency(frequency);
        p.setFirstDueDate(firstDue);
        p.setPlannedAmount(new BigDecimal(planned));
        p.setPaidBeforePlan(new BigDecimal(paidBefore));
        p.setCreatedBy("finance");
        p.setCreatedAt(LocalDateTime.now());
        when(planRepository.findByInvoiceInvoiceId(inv.getInvoiceId())).thenReturn(Optional.of(p));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> schedule(Map<String, Object> view) {
        return (List<Map<String, Object>>) view.get("schedule");
    }

    @Test
    void noPlanGivesNull() {
        CustomerInvoice inv = invoice("1000.00", "0.00");
        when(planRepository.findByInvoiceInvoiceId(7L)).thenReturn(Optional.empty());
        assertNull(service.planView(inv));
    }

    @Test
    void lastInstalmentTakesTheRoundingRemainder() {
        CustomerInvoice inv = invoice("10000.00", "0.00");
        plan(inv, 3, RepaymentPlan.MONTHLY, LocalDate.now().plusDays(5), "10000.00", "0.00");

        Map<String, Object> view = service.planView(inv);
        List<Map<String, Object>> rows = schedule(view);

        assertEquals(new BigDecimal("3333.33"), rows.get(0).get("amount"));
        assertEquals(new BigDecimal("3333.33"), rows.get(1).get("amount"));
        assertEquals(new BigDecimal("3333.34"), rows.get(2).get("amount"));
        assertEquals("DUE", rows.get(0).get("status"));
        assertEquals("UPCOMING", rows.get(1).get("status"));
        assertEquals(LocalDate.now().plusDays(5).plusMonths(2).toString(), rows.get(2).get("dueDate"));
        assertEquals(new BigDecimal("3333.33"), view.get("amountDueNow"));
        assertEquals(0, ((BigDecimal) view.get("overdueAmount")).signum());
    }

    @Test
    void paymentsFillInstalmentsOldestFirst() {
        // Rs. 2,000 was paid before the plan; Rs. 4,000 since, on an 8,000 plan of 4 x 2,000.
        CustomerInvoice inv = invoice("10000.00", "6000.00");
        plan(inv, 4, RepaymentPlan.WEEKLY, LocalDate.now().minusDays(15), "8000.00", "2000.00");

        Map<String, Object> view = service.planView(inv);
        List<Map<String, Object>> rows = schedule(view);

        assertEquals("PAID", rows.get(0).get("status"));
        assertEquals("PAID", rows.get(1).get("status"));
        // Third instalment fell due yesterday and nothing has been paid towards it.
        assertEquals("OVERDUE", rows.get(2).get("status"));
        // The overdue one is what's due now, so the one after it is still upcoming.
        assertEquals("UPCOMING", rows.get(3).get("status"));
        assertEquals(2, view.get("installmentsPaid"));
        assertEquals(1, view.get("overdueCount"));
        assertEquals(new BigDecimal("2000.00"), view.get("overdueAmount"));
        assertEquals(new BigDecimal("2000.00"), view.get("amountDueNow"));
        assertEquals(LocalDate.now().minusDays(1).toString(), view.get("nextDueDate"));
    }

    @Test
    void partPaidInstalmentOwesOnlyTheRest() {
        CustomerInvoice inv = invoice("9000.00", "1000.00");
        plan(inv, 3, RepaymentPlan.FORTNIGHTLY, LocalDate.now().plusDays(1), "9000.00", "0.00");

        Map<String, Object> view = service.planView(inv);
        List<Map<String, Object>> rows = schedule(view);

        assertEquals(new BigDecimal("1000.00"), rows.get(0).get("paid"));
        assertEquals("DUE", rows.get(0).get("status"));
        assertEquals(new BigDecimal("2000.00"), view.get("nextDueAmount"));
        assertEquals(LocalDate.now().plusDays(1).plusWeeks(4).toString(), rows.get(2).get("dueDate"));
    }
}
