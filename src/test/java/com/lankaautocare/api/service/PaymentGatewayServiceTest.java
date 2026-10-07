package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.InvoicePayment;
import com.lankaautocare.api.entity.PaymentSession;
import com.lankaautocare.api.repository.PaymentSessionRepository;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

// The checkout session lifecycle and the three sandbox payment methods.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentGatewayServiceTest {

    @Mock private PaymentSessionRepository sessionRepository;
    @Mock private InvoiceService invoiceService;
    @Mock private AuditLogService auditLogService;
    @InjectMocks private PaymentGatewayService service;

    private final Map<String, PaymentSession> store = new HashMap<>();
    private long nextSessionId = 1;
    private CustomerInvoice invoice;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "sessionMinutes", 15);
        ReflectionTestUtils.setField(service, "maxAttempts", 3);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("nimal", "n/a", "CUSTOMER"));

        invoice = new CustomerInvoice();
        invoice.setInvoiceId(42L);
        invoice.setInvoiceNumber("INV-2026-00042");
        invoice.setDescription("Brake service — JOB-17");
        when(invoiceService.descriptionOf(42L)).thenReturn(invoice.getDescription());

        when(sessionRepository.save(any(PaymentSession.class))).thenAnswer(a -> {
            PaymentSession s = a.getArgument(0);
            if (s.getSessionId() == null) s.setSessionId(nextSessionId++);
            store.put(s.getToken(), s);
            return s;
        });
        // Like the database UPDATE: a claim succeeds only on a PENDING session. (The real
        // UPDATE doesn't touch the loaded object, so the mock leaves its status alone too.)
        when(sessionRepository.claim(any())).thenAnswer(a -> store.values().stream()
                .anyMatch(s -> a.getArgument(0).equals(s.getSessionId()) && PaymentSession.PENDING.equals(s.getStatus())) ? 1 : 0);
        when(sessionRepository.release(any())).thenReturn(1);
        when(sessionRepository.findByToken(anyString())).thenAnswer(a -> Optional.ofNullable(store.get(a.<String>getArgument(0))));
        when(sessionRepository.findByInvoiceIdAndStatus(anyLong(), anyString())).thenAnswer(a ->
                store.values().stream().filter(s -> s.getInvoiceId().equals(a.getArgument(0)) && s.getStatus().equals(a.getArgument(1))).toList());

        when(invoiceService.recordGatewayPayment(anyLong(), any(), anyInt(), any())).thenAnswer(a -> {
            SimulatedGateway.Result r = a.getArgument(3);
            InvoicePayment p = new InvoicePayment();
            p.setReceiptNumber("RCT-2026-00104");
            p.setMethod(InvoicePayment.ONLINE);
            if (r != null) {
                p.setOnlineChannel(r.channel());
                p.setProvider(r.provider());
                if (SimulatedGateway.CARD.equals(r.channel())) {
                    p.setCardBrand(r.brand());
                    p.setCardLast4(r.mask());
                } else {
                    p.setAccountMask(r.mask());
                }
            }
            return p;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private String openSession(String charge, int points) {
        when(invoiceService.prepareOnlineCheckout(eq(42L), any(), any())).thenReturn(new InvoiceService.Checkout(invoice, new BigDecimal(charge), points));
        return (String) service.createSession(42L, new PaymentGatewayService.CheckoutRequest(null, points)).get("token");
    }

    private static PaymentGatewayService.PayRequest card(String number) {
        // Every test card starts with 4, so the customer picked Visa.
        return new PaymentGatewayService.PayRequest("CARD", "VISA", number, "12/40", "123", "Nimal Perera", null, null, null, null, null, null, null);
    }

    private static PaymentGatewayService.PayRequest bank(String account) {
        return new PaymentGatewayService.PayRequest("BANK", null, null, null, null, null, "CITY", "SAVINGS", account, "Nimal Perera", null, null, null);
    }

    private static PaymentGatewayService.PayRequest wallet(String mobile, String otp) {
        return new PaymentGatewayService.PayRequest("WALLET", null, null, null, null, null, null, null, null, null, "QUICKCASH", mobile, otp);
    }

    @Test
    void approvedCardPaysTheInvoiceAndClosesTheSession() {
        String token = openSession("24000.00", 100);

        Map<String, Object> view = service.view(token);
        assertEquals(PaymentSession.PENDING, view.get("status"));
        assertEquals(new BigDecimal("24000.00"), view.get("amount"));
        assertEquals(3, view.get("attemptsLeft"));

        Map<String, Object> result = service.pay(token, card("4242 4242 4242 4242"));

        assertEquals(PaymentSession.PAID, result.get("status"));
        assertEquals("RCT-2026-00104", result.get("receiptNumber"));
        assertEquals("Online card — VISA ending 4242", result.get("methodLabel"));
        assertTrue(String.valueOf(result.get("reference")).startsWith("SIM-"));
        ArgumentCaptor<SimulatedGateway.Result> charged = ArgumentCaptor.forClass(SimulatedGateway.Result.class);
        verify(invoiceService).recordGatewayPayment(eq(42L), eq(new BigDecimal("24000.00")), eq(100), charged.capture());
        assertEquals("4242", charged.getValue().mask());

        // A finished checkout can't be paid twice.
        assertThrows(ResponseStatusException.class, () -> service.pay(token, card("4242 4242 4242 4242")));
    }

    @Test
    void bankAndWalletAreRecordedWithTheirProvider() {
        Map<String, Object> viaBank = service.pay(openSession("5000.00", 0), bank("0012345678"));
        assertEquals("Online banking — City Commercial Bank · Savings ending 5678", viaBank.get("methodLabel"));

        Map<String, Object> viaWallet = service.pay(openSession("5000.00", 0), wallet("0771234567", SimulatedGateway.SANDBOX_OTP));
        assertEquals("Mobile wallet — QuickCash ending 4567", viaWallet.get("methodLabel"));
    }

    @Test
    void declinesUseUpAttemptsThenTheSessionFails() {
        String token = openSession("5000.00", 0);

        Map<String, Object> first = service.pay(token, card("4000 0000 0000 0002"));
        assertEquals(PaymentSession.PENDING, first.get("status"));
        assertEquals(2, first.get("attemptsLeft"));
        assertNotNull(first.get("lastError"));

        service.pay(token, wallet("0771234567", "000000"));        // wrong OTP
        Map<String, Object> third = service.pay(token, bank("0012340000")); // bank rejects
        assertEquals(PaymentSession.FAILED, third.get("status"));
        assertEquals(0, third.get("attemptsLeft"));
        verify(invoiceService, never()).recordGatewayPayment(anyLong(), any(), anyInt(), any());
    }

    @Test
    void formMistakesAreRejectedWithoutUsingAnAttempt() {
        String token = openSession("5000.00", 0);

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> service.pay(token, card("1234 5678 9012 3456")));
        assertEquals(HttpStatus.BAD_REQUEST.value(), e.getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> service.pay(token, wallet("12345", SimulatedGateway.SANDBOX_OTP)));
        assertEquals(3, service.view(token).get("attemptsLeft"));
    }

    @Test
    void pointsOnlyCheckoutSettlesWithoutAGatewaySession() {
        when(invoiceService.prepareOnlineCheckout(eq(42L), any(), any())).thenReturn(new InvoiceService.Checkout(invoice, new BigDecimal("0.00"), 500));

        Map<String, Object> out = service.createSession(42L, new PaymentGatewayService.CheckoutRequest(null, 500));

        assertEquals(true, out.get("paid"));
        assertNull(out.get("token"));
        verify(invoiceService).recordGatewayPayment(eq(42L), eq(new BigDecimal("0.00")), eq(500), isNull());
        assertTrue(store.isEmpty());
    }

    @Test
    void expiredCancelledAndOtherPeoplesSessionsCannotBePaid() {
        String expired = openSession("5000.00", 0);
        store.get(expired).setExpiresAt(LocalDateTime.now().minusMinutes(1));
        assertEquals(PaymentSession.EXPIRED, service.view(expired).get("status"));
        assertThrows(ResponseStatusException.class, () -> service.pay(expired, card("4242 4242 4242 4242")));

        String cancelled = openSession("5000.00", 0);
        assertEquals(PaymentSession.CANCELLED, service.cancel(cancelled).get("status"));
        assertThrows(ResponseStatusException.class, () -> service.pay(cancelled, card("4242 4242 4242 4242")));

        // Starting a new checkout for the same bill abandons the one still open.
        String first = openSession("5000.00", 0);
        String second = openSession("5000.00", 0);
        assertEquals(PaymentSession.CANCELLED, store.get(first).getStatus());
        assertEquals(PaymentSession.PENDING, store.get(second).getStatus());

        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("someone_else", "n/a", "CUSTOMER"));
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> service.view(second));
        assertEquals(HttpStatus.FORBIDDEN.value(), e.getStatusCode().value());
    }

    @Test
    void aSecondClickWhileTheFirstIsChargingIsRefused() {
        String token = openSession("5000.00", 0);
        // The first click has claimed the session in the database; this one gets 0 rows back.
        doReturn(0).when(sessionRepository).claim(any());

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> service.pay(token, card("4242 4242 4242 4242")));
        assertEquals(HttpStatus.CONFLICT.value(), e.getStatusCode().value());
        verify(invoiceService, never()).recordGatewayPayment(anyLong(), any(), anyInt(), any());
    }

    @Test
    void anApprovedChargeThatCannotBeAppliedFailsTheSession() {
        String token = openSession("5000.00", 0);
        when(invoiceService.recordGatewayPayment(anyLong(), any(), anyInt(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "INV-2026-00042 is already paid."));

        Map<String, Object> result = service.pay(token, card("4242 4242 4242 4242"));

        assertEquals(PaymentSession.FAILED, result.get("status"));
        assertTrue(String.valueOf(result.get("lastError")).contains("already paid"));
        assertEquals(List.of(PaymentSession.FAILED), store.values().stream().map(PaymentSession::getStatus).toList());
    }
}
