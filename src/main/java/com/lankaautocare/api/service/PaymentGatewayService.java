package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.InvoicePayment;
import com.lankaautocare.api.entity.PaymentSession;
import com.lankaautocare.api.repository.PaymentSessionRepository;
import com.lankaautocare.api.util.PdfTheme;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

// The demo payment gateway. It works the way a hosted checkout does: the
// merchant side creates a session for an amount, the customer is sent to the
// gateway page with the session token, picks a method (card, online banking
// or mobile wallet) and pays; the result comes back to the invoice.
// No real money moves — SimulatedGateway decides approvals.
@Service
public class PaymentGatewayService {

    @Autowired private PaymentSessionRepository sessionRepository;
    @Autowired private InvoiceService invoiceService;
    @Autowired private AuditLogService auditLogService;

    // How long a checkout stays open, and how many declines it tolerates.
    @Value("${autocare.gateway.session-minutes:15}")
    private int sessionMinutes;

    @Value("${autocare.gateway.max-attempts:3}")
    private int maxAttempts;

    public record CheckoutRequest(Double amount, Integer pointsToRedeem) {}

    public record PayRequest(String method, String cardType, String cardNumber, String expiry, String cvc, String cardholderName,
                             String bankCode, String accountType, String accountNumber, String accountHolder,
                             String walletProvider, String mobileNumber, String otp) {}

    // Start a checkout for the signed-in customer's bill. When loyalty points
    // cover everything there is nothing to charge, so the bill is settled at once.
    public Map<String, Object> createSession(Long invoiceId, CheckoutRequest req) {
        InvoiceService.Checkout checkout = invoiceService.prepareOnlineCheckout(invoiceId, req.amount(), req.pointsToRedeem());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoiceNumber", checkout.invoice().getInvoiceNumber());
        if (checkout.charge().signum() == 0) {
            invoiceService.recordGatewayPayment(invoiceId, checkout.charge(), checkout.points(), null);
            out.put("paid", true);
            return out;
        }

        // Only one open checkout per bill: starting again abandons the earlier one.
        for (PaymentSession old : sessionRepository.findByInvoiceIdAndStatus(invoiceId, PaymentSession.PENDING)) {
            old.setStatus(PaymentSession.CANCELLED);
            old.setCompletedAt(LocalDateTime.now());
            sessionRepository.save(old);
        }

        PaymentSession s = new PaymentSession();
        s.setToken(UUID.randomUUID().toString().replace("-", ""));
        s.setInvoiceId(invoiceId);
        s.setInvoiceNumber(checkout.invoice().getInvoiceNumber());
        s.setCustomerUsername(currentUser());
        s.setAmount(checkout.charge());
        s.setPointsToRedeem(checkout.points());
        s.setCreatedAt(LocalDateTime.now());
        s.setExpiresAt(LocalDateTime.now().plusMinutes(sessionMinutes));
        sessionRepository.save(s);

        out.put("paid", false);
        out.put("token", s.getToken());
        return out;
    }

    // What the gateway page shows. Never includes payment details.
    public Map<String, Object> view(String token) {
        return describe(expireIfDue(find(token)));
    }

    // Try to pay. A decline is not an error for the caller: the session comes
    // back with lastError and one attempt fewer, until it fails for good.
    public Map<String, Object> pay(String token, PayRequest req) {
        PaymentSession s = expireIfDue(find(token));
        if (PaymentSession.PROCESSING.equals(s.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This payment is already being processed. Please wait a moment.");
        if (!PaymentSession.PENDING.equals(s.getStatus())) throw bad("This checkout is no longer open.");
        // A double click used to charge twice (or mark a paid checkout as failed). Only the
        // request that claims the session goes on; the in-memory status stays PENDING, so
        // each outcome below saves the final status over PROCESSING.
        if (sessionRepository.claim(s.getSessionId()) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This payment is already being processed. Please wait a moment.");

        SimulatedGateway.Result result;
        try {
            String method = req.method() == null ? "" : req.method().trim().toUpperCase();
            result = switch (method) {
                case SimulatedGateway.CARD -> SimulatedGateway.charge(req.cardType(), req.cardNumber(), req.expiry(), req.cvc(), req.cardholderName());
                case SimulatedGateway.BANK -> SimulatedGateway.bank(req.bankCode(), req.accountType(), req.accountNumber(), req.accountHolder());
                case SimulatedGateway.WALLET -> SimulatedGateway.wallet(req.walletProvider(), req.mobileNumber(), req.otp());
                default -> throw bad("Choose how you want to pay.");
            };
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() != HttpStatus.PAYMENT_REQUIRED.value()) {
                sessionRepository.release(s.getSessionId()); // a form mistake: nothing is recorded, try again
                throw e;
            }
            return declined(s, e.getReason());
        } catch (RuntimeException e) {
            sessionRepository.release(s.getSessionId());
            throw e;
        }

        // Approved: put the money (and any points) on the invoice. This runs in its own
        // transaction, so if the bill changed meanwhile nothing is half-applied.
        InvoicePayment payment;
        try {
            payment = invoiceService.recordGatewayPayment(s.getInvoiceId(), s.getAmount(), s.getPointsToRedeem(), result);
        } catch (RuntimeException e) {
            // e.g. the bill was paid or changed meanwhile (ResponseStatusException / version conflict)
            String why = e instanceof ResponseStatusException rse ? rse.getReason() : "The bill changed while you were paying.";
            s.setStatus(PaymentSession.FAILED);
            s.setLastError(why + " You have not been charged.");
            s.setCompletedAt(LocalDateTime.now());
            sessionRepository.save(s);
            return describe(s);
        }

        s.setStatus(PaymentSession.PAID);
        s.setLastError(null);
        s.setReference(result.reference());
        s.setReceiptNumber(payment.getReceiptNumber());
        s.setMethodLabel(payment.getMethodLabel());
        s.setCompletedAt(LocalDateTime.now());
        sessionRepository.save(s);
        return describe(s);
    }

    public Map<String, Object> cancel(String token) {
        PaymentSession s = expireIfDue(find(token));
        if (PaymentSession.PENDING.equals(s.getStatus())) {
            s.setStatus(PaymentSession.CANCELLED);
            s.setCompletedAt(LocalDateTime.now());
            sessionRepository.save(s);
        }
        return describe(s);
    }

    // --- helpers ----------------------------------------------------------------------

    private Map<String, Object> declined(PaymentSession s, String reason) {
        s.setFailedAttempts(s.getFailedAttempts() + 1);
        s.setLastError(reason);
        if (s.getFailedAttempts() >= maxAttempts) {
            s.setStatus(PaymentSession.FAILED);
            s.setCompletedAt(LocalDateTime.now());
            auditLogService.logAction("ONLINE_PAYMENT_FAILED", s.getInvoiceNumber() + ": checkout by " + s.getCustomerUsername()
                    + " failed after " + s.getFailedAttempts() + " declined attempts");
        }
        sessionRepository.save(s);
        return describe(s);
    }

    // The signed-in customer may only open their own checkout.
    private PaymentSession find(String token) {
        PaymentSession s = sessionRepository.findByToken(token == null ? "" : token.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This payment link isn't valid."));
        if (!s.getCustomerUsername().equals(currentUser())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This isn't your payment.");
        return s;
    }

    private PaymentSession expireIfDue(PaymentSession s) {
        // PROCESSING too: a payment interrupted by a server stop must not stay "processing" forever.
        if ((PaymentSession.PENDING.equals(s.getStatus()) || PaymentSession.PROCESSING.equals(s.getStatus()))
                && LocalDateTime.now().isAfter(s.getExpiresAt())) {
            s.setStatus(PaymentSession.EXPIRED);
            s.setCompletedAt(LocalDateTime.now());
            sessionRepository.save(s);
        }
        return s;
    }

    private Map<String, Object> describe(PaymentSession s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", s.getToken());
        out.put("status", s.getStatus());
        out.put("merchant", PdfTheme.COMPANY);
        out.put("invoiceId", s.getInvoiceId());
        out.put("invoiceNumber", s.getInvoiceNumber());
        out.put("description", invoiceService.descriptionOf(s.getInvoiceId()));
        out.put("amount", s.getAmount());
        out.put("pointsToRedeem", s.getPointsToRedeem());
        out.put("secondsLeft", PaymentSession.PENDING.equals(s.getStatus()) ? Math.max(0, ChronoUnit.SECONDS.between(LocalDateTime.now(), s.getExpiresAt())) : 0);
        out.put("attemptsLeft", Math.max(0, maxAttempts - s.getFailedAttempts()));
        out.put("lastError", s.getLastError());
        out.put("reference", s.getReference());
        out.put("receiptNumber", s.getReceiptNumber());
        out.put("methodLabel", s.getMethodLabel());
        out.put("completedAt", s.getCompletedAt());
        out.put("banks", options(SimulatedGateway.BANKS));
        out.put("wallets", options(SimulatedGateway.WALLETS));
        return out;
    }

    private static List<Map<String, String>> options(Map<String, String> source) {
        List<Map<String, String>> list = new ArrayList<>();
        source.forEach((code, name) -> list.add(Map.of("code", code, "name", name)));
        return list;
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
