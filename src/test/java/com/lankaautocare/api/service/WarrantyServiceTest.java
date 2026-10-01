package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.CustomerInvoiceRepository;
import com.lankaautocare.api.repository.WarrantyClaimRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

// Warranty verification against the invoice lines, and the two ways a claim is settled.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WarrantyServiceTest {

    @Mock private CustomerInvoiceRepository invoiceRepository;
    @Mock private WarrantyClaimRepository claimRepository;
    @Mock private RmaService rmaService;
    @Mock private SparePartService sparePartService;
    @Mock private SupplierService supplierService;
    @Mock private ExpenseService expenseService;
    @Mock private AuditLogService auditLogService;
    @InjectMocks private WarrantyService service;

    private CustomerInvoice invoice;
    private SparePart pads;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "defaultMonths", 6);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("accountant", "n/a", "ACCOUNTS_FINANCE_OFFICER"));

        invoice = new CustomerInvoice();
        invoice.setInvoiceId(12L);
        invoice.setInvoiceNumber("INV-2026-00012");
        invoice.setCustomerName("Nimal Perera");
        invoice.setStatus(CustomerInvoice.PAID);
        invoice.setLineSummary("2x Ceramic Brake Pads (@ Rs.8500.00)\n1x Brake Fluid (@ Rs.1200.00)\n\nService / Labour (Brakes): Rs.4000.00\n\n--- FINANCIAL BREAKDOWN ---\nSubtotal: Rs.22200.00\n");
        ReflectionTestUtils.setField(invoice, "issuedAt", LocalDateTime.now().minusMonths(2));
        when(invoiceRepository.findByInvoiceNumber("INV-2026-00012")).thenReturn(Optional.of(invoice));

        pads = new SparePart();
        pads.setPartID(5L);
        pads.setPartCode("BP-001");
        pads.setName("Ceramic Brake Pads");
        pads.setUnitPrice(new BigDecimal("9000.00"));
        pads.setCostPrice(new BigDecimal("6000.00"));
        pads.setCurrentStock(10);
        when(sparePartService.findByCode("BP-001")).thenReturn(Optional.of(pads));

        Supplier supplier = mock(Supplier.class);
        when(supplier.getId()).thenReturn(3L);
        when(supplier.getCompanyName()).thenReturn("Global Parts");
        when(supplier.supplies(Supplier.SPARE_PARTS)).thenReturn(true);
        when(supplierService.require(3L)).thenReturn(supplier);

        when(claimRepository.save(any(WarrantyClaim.class))).thenAnswer(a -> {
            WarrantyClaim c = a.getArgument(0);
            if (c.getClaimId() == null) c.setClaimId(4L);
            return c;
        });
        RmaRequest raised = new RmaRequest();
        raised.setId(21L);
        when(rmaService.raise(any(), anyInt(), anyString(), any())).thenReturn(raised);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private WarrantyService.ClaimRequest request(int qty, String resolution, Double refund) {
        return new WarrantyService.ClaimRequest("inv-2026-00012", "BP-001", qty, "Pads delaminated after 2,000 km", resolution, 3L, refund, "CASH", null);
    }

    @Test
    void checkReadsQuantityAndPricePaidFromTheInvoice() {
        Map<String, Object> check = service.check(" inv-2026-00012 ", "BP-001");

        assertEquals(true, check.get("valid"));
        assertEquals(2, check.get("quantityPurchased"));
        // The price on the bill, not today's shelf price.
        assertEquals(new BigDecimal("8500.00"), check.get("unitPricePaid"));
        assertEquals(6, check.get("warrantyMonths"));
        assertEquals(2, check.get("quantityClaimable"));
    }

    @Test
    void expiredUnpaidOrMissingPartsAreNotCovered() {
        ReflectionTestUtils.setField(invoice, "issuedAt", LocalDateTime.now().minusMonths(7));
        assertEquals(false, service.check("INV-2026-00012", "BP-001").get("valid"));

        ReflectionTestUtils.setField(invoice, "issuedAt", LocalDateTime.now().minusMonths(1));
        invoice.setStatus(CustomerInvoice.PARTIALLY_PAID);
        assertEquals(false, service.check("INV-2026-00012", "BP-001").get("valid"));

        invoice.setStatus(CustomerInvoice.PAID);
        pads.setWarrantyMonths(0);
        assertEquals(false, service.check("INV-2026-00012", "BP-001").get("valid"));

        pads.setWarrantyMonths(null);
        pads.setName("Wiper Blade");
        Map<String, Object> other = service.check("INV-2026-00012", "BP-001");
        assertEquals(false, other.get("valid"));
        assertEquals(false, other.get("onInvoice"));
    }

    @Test
    void replacementTakesStockAndRaisesTheSupplierReturn() {
        WarrantyClaim claim = service.claim(request(1, "replacement", null));

        assertTrue(claim.getClaimNumber().matches("WC-\\d{4}-00004"));
        assertEquals(WarrantyClaim.REPLACEMENT, claim.getResolution());
        assertEquals(21L, claim.getRmaId());
        assertNull(claim.getRefundAmount());
        verify(sparePartService).deductStock(5L, 1, StockMovement.WARRANTY_OUT, claim.getClaimNumber());
        verify(expenseService, never()).create(any());

        // The faulty unit goes back to the supplier, with the claim quoted in the reason.
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(rmaService).raise(eq(pads), eq(1), reason.capture(), any());
        assertTrue(reason.getValue().startsWith("Warranty claim " + claim.getClaimNumber() + " (INV-2026-00012)"));
    }

    @Test
    void refundIsLoggedAsAnExpenseAndLeavesStockAlone() {
        Expense expense = new Expense();
        expense.setExpenseNumber("EXP-2026-00009");
        when(expenseService.create(any())).thenReturn(expense);

        WarrantyClaim claim = service.claim(request(2, "REFUND", null));

        assertEquals(new BigDecimal("17000.00"), claim.getRefundAmount());
        assertEquals("EXP-2026-00009", claim.getRefundExpenseNumber());
        verify(sparePartService, never()).deductStock(any(), anyInt(), anyString(), anyString());
        ArgumentCaptor<ExpenseService.ExpenseRequest> logged = ArgumentCaptor.forClass(ExpenseService.ExpenseRequest.class);
        verify(expenseService).create(logged.capture());
        assertEquals("CUSTOMER_REFUND", logged.getValue().category());
        assertEquals(17000.0, logged.getValue().amount());
    }

    @Test
    void claimsCannotExceedWhatWasBoughtOrPaid() {
        assertThrows(ResponseStatusException.class, () -> service.claim(request(3, "REPLACEMENT", null)));
        assertThrows(ResponseStatusException.class, () -> service.claim(request(1, "REFUND", 8500.01)));

        // One unit already claimed leaves one.
        WarrantyClaim earlier = new WarrantyClaim();
        earlier.setQuantity(1);
        when(claimRepository.findByInvoiceIdAndPartCode(eq(12L), eq("BP-001"))).thenReturn(List.of(earlier));
        assertEquals(1, service.check("INV-2026-00012", "BP-001").get("quantityClaimable"));
        assertThrows(ResponseStatusException.class, () -> service.claim(request(2, "REPLACEMENT", null)));
        verify(rmaService, never()).raise(any(), anyInt(), anyString(), any());
    }
}
