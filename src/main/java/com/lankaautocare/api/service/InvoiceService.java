package com.lankaautocare.api.service;

import com.lankaautocare.api.util.Money;
import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

// Billing & receipts (proposal Function 5 "Process Billing"): an invoice for each
// completed job and POS sale, payments by cash / card / bank transfer / online
// (simulated gateway) / loyalty points, receipt numbers, PDF receipts by email.
//
// Deliberately doesn't depend on ServiceBookingService (which creates invoices
// on job completion) — it settles the booking through the repository instead,
// so the two services don't form a dependency cycle.
@Service
public class InvoiceService {

    private static final Set<String> COLLECTORS = Set.of("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN");
    private static final Set<String> VIEWERS = Set.of("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER",
            "SERVICE_CENTER_MANAGER", "INVENTORY_MANAGER", "CUSTOMER_RELATIONS_OFFICER");
    private static final Set<String> STAFF_METHODS = Set.of(InvoicePayment.CASH, InvoicePayment.CARD, InvoicePayment.BANK_TRANSFER);

    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private InvoicePaymentRepository paymentRepository;
    @Autowired private ServiceBookingRepository bookingRepository;
    @Autowired private BookingEventRepository bookingEventRepository;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private LoyaltyService loyaltyService;
    @Autowired private ReceiptPdfService receiptPdfService;
    @Autowired private ReceivablesService receivablesService;
    @Autowired private EmailService emailService;
    @Autowired private AuditLogService auditLogService;

    public record PaymentRequest(String method, Double amount, Double amountTendered, String reference, Integer pointsToRedeem) {}
    // amount: null pays the whole balance; a smaller amount is accepted only on a repayment plan.
    public record OnlinePaymentRequest(String cardNumber, String expiry, String cvc, String cardholderName, Integer pointsToRedeem, Double amount) {}

    // --- Creating invoices -------------------------------------------------------------

    // A completed workshop job gets one invoice (idempotent).
    @Transactional
    public CustomerInvoice ensureInvoiceForBooking(ServiceBooking b) {
        Optional<CustomerInvoice> existing = invoiceRepository.findBySourceTypeAndSourceId(CustomerInvoice.SERVICE_JOB, b.getBookingID());
        if (existing.isPresent()) return existing.get();

        CustomerInvoice inv = new CustomerInvoice();
        inv.setSourceType(CustomerInvoice.SERVICE_JOB);
        inv.setSourceId(b.getBookingID());
        inv.setVehicleRegNo(b.getVehicleRegNo());
        inv.setDescription(b.getServicePackage() + " — JOB-" + b.getBookingID());
        inv.setLineSummary(b.getPartsUsedSummary());
        inv.setSubTotal(money(b.getSubTotal()));
        inv.setDiscountAmount(money(b.getDiscountAmount()));
        inv.setTaxAmount(money(b.getTaxAmount()));
        inv.setTotalAmount(money(b.getNetTotal()));
        inv.setAmountPaid(Money.ZERO);
        inv.setBalanceDue(inv.getTotalAmount());
        inv.setStatus(CustomerInvoice.UNPAID);

        Optional<CustomerProfile> profile = b.getCustomerUsername() != null ? customerProfileService.findForUser(b.getCustomerUsername()) : Optional.empty();
        if (profile.isEmpty()) profile = customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(b.getVehicleRegNo());
        inv.setCustomerUsername(profile.map(CustomerProfile::getUsername).orElse(b.getCustomerUsername()));
        inv.setCustomerName(profile.map(CustomerProfile::getName).orElse(b.getCustomerUsername() != null ? b.getCustomerUsername() : "Walk-in customer"));
        inv.setCustomerEmail(profile.map(CustomerProfile::getEmail)
                .or(() -> b.getCustomerUsername() == null ? Optional.empty() : userAccountRepository.findByUsername(b.getCustomerUsername()).map(UserAccount::getEmail))
                .orElse(null));

        CustomerInvoice saved = number(invoiceRepository.save(inv));
        auditLogService.logAction("INVOICE_ISSUED", saved.getInvoiceNumber() + " for JOB-" + b.getBookingID() + " — Rs." + saved.getTotalAmount());
        if (saved.getTotalAmount().signum() == 0) settleIfPaid(saved); // nothing to pay
        return saved;
    }

    // Counter sale: invoice and payment happen together.
    @Transactional
    public Map<String, Object> recordPosSale(RetailTransaction txn, String method, Double amountTendered, String reference) {
        String m = method == null || method.isBlank() ? InvoicePayment.CASH : method.trim().toUpperCase();
        if (!STAFF_METHODS.contains(m)) throw bad("Payment method must be CASH, CARD or BANK_TRANSFER.");

        CustomerInvoice inv = new CustomerInvoice();
        inv.setSourceType(CustomerInvoice.POS_SALE);
        inv.setSourceId(txn.getTransactionId());
        inv.setCustomerName(txn.getCustomerName());
        inv.setDescription("Counter sale — POS-" + txn.getTransactionId());
        inv.setLineSummary(txn.getItemsSummary());
        inv.setSubTotal(money(txn.getSubTotal()));
        inv.setDiscountAmount(money(txn.getDiscountAmount()));
        inv.setTaxAmount(money(txn.getTaxAmount()));
        inv.setTotalAmount(money(txn.getNetTotal()));
        inv.setAmountPaid(Money.ZERO);
        inv.setBalanceDue(inv.getTotalAmount());
        CustomerInvoice saved = number(invoiceRepository.save(inv));

        InvoicePayment payment = addStaffPayment(saved, m, saved.getBalanceDue(), amountTendered, reference);
        settleIfPaid(saved);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoice", saved);
        out.put("payment", payment);
        return out;
    }

    // --- Taking payments -----------------------------------------------------------------

    // Cashier / finance: cash, card or bank transfer, optionally with loyalty points first.
    @Transactional
    public Map<String, Object> recordPayment(Long invoiceId, PaymentRequest req) {
        requireRole(COLLECTORS, "Only the finance office can record payments.");
        CustomerInvoice inv = openInvoice(invoiceId);
        String method = req.method() == null ? "" : req.method().trim().toUpperCase();

        InvoicePayment pointsPayment = null;
        if (req.pointsToRedeem() != null && req.pointsToRedeem() > 0) pointsPayment = redeemPoints(inv, req.pointsToRedeem());

        InvoicePayment moneyPayment = null;
        BigDecimal amount = req.amount() == null ? Money.ZERO : money(req.amount());
        if (amount.signum() > 0) {
            if (!STAFF_METHODS.contains(method)) throw bad("Payment method must be CASH, CARD or BANK_TRANSFER.");
            moneyPayment = addStaffPayment(inv, method, amount, req.amountTendered(), req.reference());
        } else if (pointsPayment == null) {
            throw bad("Enter an amount to collect.");
        }
        settleIfPaid(inv);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoice", inv);
        out.put("payments", paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(invoiceId));
        out.put("changeGiven", moneyPayment != null && moneyPayment.getChangeGiven() != null ? moneyPayment.getChangeGiven() : Money.ZERO);
        return out;
    }

    // Customer pays their own bill online through the simulated card gateway.
    // Only brand, last 4 digits and the gateway reference are kept — never the
    // card number or CVC.
    @Transactional
    public Map<String, Object> payOnline(Long invoiceId, OnlinePaymentRequest req) {
        Authentication auth = auth();
        CustomerInvoice inv = openInvoice(invoiceId);
        if (!auth.getName().equals(inv.getCustomerUsername())) throw forbidden("This isn't your bill.");

        boolean usedPoints = req.pointsToRedeem() != null && req.pointsToRedeem() > 0;
        if (usedPoints) redeemPoints(inv, req.pointsToRedeem());

        // After any points: charge the whole balance, or the instalment amount asked for.
        BigDecimal charge = req.amount() == null ? inv.getBalanceDue() : money(req.amount());
        if (charge.signum() < 0 || (charge.signum() == 0 && !usedPoints)) throw bad("Enter an amount to pay.");
        if (charge.compareTo(inv.getBalanceDue()) > 0) throw bad("That's more than the balance due (Rs. " + inv.getBalanceDue() + ").");
        if (charge.compareTo(inv.getBalanceDue()) < 0 && !receivablesService.hasPlan(invoiceId)) {
            throw bad("This bill has to be paid in full. Ask the finance office about a repayment plan.");
        }

        InvoicePayment card = null;
        if (charge.signum() > 0) {
            SimulatedGateway.Result result = SimulatedGateway.charge(req.cardNumber(), req.expiry(), req.cvc(), req.cardholderName());
            card = new InvoicePayment();
            card.setInvoice(inv);
            card.setMethod(InvoicePayment.ONLINE);
            card.setAmount(charge);
            card.setReference(result.reference());
            card.setCardBrand(result.brand());
            card.setCardLast4(result.last4());
            card.setReceivedBy("ONLINE (" + auth.getName() + ")");
            card = numberPayment(paymentRepository.save(card));
            applyPayment(inv, card.getAmount());
            auditLogService.logAction("ONLINE_PAYMENT", inv.getInvoiceNumber() + " paid online Rs." + card.getAmount() + " by " + auth.getName()
                    + " (" + result.brand() + " •••• " + result.last4() + ", " + result.reference() + ")");
        }
        settleIfPaid(inv);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoice", inv);
        out.put("payment", card);
        return out;
    }

    // --- Reading -----------------------------------------------------------------------------

    public List<CustomerInvoice> outstanding() {
        requireRole(VIEWERS, "You can't view billing.");
        return invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID));
    }

    public List<CustomerInvoice> recent() {
        requireRole(VIEWERS, "You can't view billing.");
        return invoiceRepository.findTop300ByOrderByIssuedAtDesc();
    }

    public List<CustomerInvoice> myInvoices() {
        return invoiceRepository.findByCustomerUsernameOrderByIssuedAtDesc(auth().getName());
    }

    public Map<String, Object> detail(Long invoiceId) {
        CustomerInvoice inv = viewable(invoiceId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoice", inv);
        out.put("payments", paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(invoiceId));
        // What the customer could redeem right now (for the payment dialog).
        Optional<CustomerProfile> profile = profileFor(inv);
        out.put("loyaltyPoints", profile.map(CustomerProfile::getLoyaltyPoints).orElse(0));
        out.put("pointValue", loyaltyService.pointValue());
        out.put("plan", receivablesService.planView(inv));
        return out;
    }

    // Takings for a day, split by payment method (cash drawer check).
    public Map<String, Object> daySummary(LocalDate day) {
        requireRole(VIEWERS, "You can't view billing.");
        List<InvoicePayment> payments = paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(day.atStartOfDay(), day.plusDays(1).atStartOfDay());
        Map<String, BigDecimal> byMethod = new TreeMap<>();
        payments.forEach(p -> byMethod.merge(p.getMethod(), p.getAmount(), BigDecimal::add));
        BigDecimal outstanding = invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID))
                .stream().map(CustomerInvoice::getBalanceDue).reduce(Money.ZERO, BigDecimal::add);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", day.toString());
        out.put("paymentCount", payments.size());
        out.put("byMethod", byMethod);
        out.put("totalCollected", payments.stream().filter(p -> !InvoicePayment.LOYALTY_POINTS.equals(p.getMethod()))
                .map(InvoicePayment::getAmount).reduce(Money.ZERO, BigDecimal::add));
        out.put("outstandingBalance", outstanding);
        out.put("payments", payments.stream().map(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("payment", p);
            row.put("invoiceNumber", p.getInvoice().getInvoiceNumber());
            row.put("customerName", p.getInvoice().getCustomerName());
            return row;
        }).toList());
        return out;
    }

    public byte[] receiptPdf(Long invoiceId) {
        CustomerInvoice inv = viewable(invoiceId);
        return receiptPdfService.render(inv, paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(invoiceId));
    }

    // Completed jobs from before billing existed get their invoice on startup.
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void backfillInvoices() {
        int created = 0;
        for (ServiceBooking b : bookingRepository.findByStatusIn(List.of(ServiceBooking.COMPLETED))) {
            if (invoiceRepository.findBySourceTypeAndSourceId(CustomerInvoice.SERVICE_JOB, b.getBookingID()).isEmpty()) {
                ensureInvoiceForBooking(b);
                created++;
            }
        }
        if (created > 0) System.out.println("Billing backfill: issued invoices for " + created + " completed jobs awaiting payment.");
    }

    // --- helpers -------------------------------------------------------------------------------

    private InvoicePayment addStaffPayment(CustomerInvoice inv, String method, BigDecimal amount, Double tendered, String reference) {
        if (amount.compareTo(inv.getBalanceDue()) > 0) {
            throw bad("That's more than the balance due (Rs. " + inv.getBalanceDue() + ").");
        }
        InvoicePayment p = new InvoicePayment();
        p.setInvoice(inv);
        p.setMethod(method);
        p.setAmount(amount);
        String ref = reference == null ? null : reference.trim();
        switch (method) {
            case InvoicePayment.CASH -> {
                BigDecimal given = tendered == null ? amount : money(tendered);
                if (given.compareTo(amount) < 0) throw bad("Cash tendered is less than the amount being paid.");
                p.setAmountTendered(given);
                p.setChangeGiven(given.subtract(amount));
            }
            case InvoicePayment.CARD -> {
                // Terminal slip: keep only the last 4 digits if a number was typed.
                if (ref != null && ref.replaceAll("\\D", "").length() >= 4) {
                    String digits = ref.replaceAll("\\D", "");
                    p.setCardLast4(digits.substring(digits.length() - 4));
                    ref = "Terminal slip";
                }
            }
            case InvoicePayment.BANK_TRANSFER -> {
                if (ref == null || ref.length() < 4) throw bad("Enter the bank transfer reference.");
            }
            default -> throw bad("Unsupported payment method.");
        }
        p.setReference(ref == null || ref.isEmpty() ? null : (ref.length() > 60 ? ref.substring(0, 60) : ref));
        p.setReceivedBy(auth().getName());
        InvoicePayment saved = numberPayment(paymentRepository.save(p));
        applyPayment(inv, amount);
        auditLogService.logAction("PAYMENT_RECEIVED", inv.getInvoiceNumber() + ": Rs." + amount + " by " + method + " (" + saved.getReceiptNumber() + ")");
        return saved;
    }

    private InvoicePayment redeemPoints(CustomerInvoice inv, int points) {
        CustomerProfile profile = profileFor(inv)
                .orElseThrow(() -> bad("This bill isn't linked to a loyalty member, so points can't be used."));
        BigDecimal value = BigDecimal.valueOf(points * loyaltyService.pointValue()).setScale(2, RoundingMode.HALF_UP);
        if (value.compareTo(inv.getBalanceDue()) > 0) {
            int maxPoints = (int) Math.floor(inv.getBalanceDue().doubleValue() / loyaltyService.pointValue());
            throw bad("That's worth more than the balance due — use at most " + maxPoints + " points.");
        }
        loyaltyService.redeem(profile, points, inv.getInvoiceNumber());

        InvoicePayment p = new InvoicePayment();
        p.setInvoice(inv);
        p.setMethod(InvoicePayment.LOYALTY_POINTS);
        p.setAmount(value);
        p.setPointsRedeemed(points);
        p.setReceivedBy(auth().getName());
        InvoicePayment saved = numberPayment(paymentRepository.save(p));
        applyPayment(inv, value);
        return saved;
    }

    private void applyPayment(CustomerInvoice inv, BigDecimal amount) {
        inv.setAmountPaid(inv.getAmountPaid().add(amount));
        inv.setBalanceDue(inv.getTotalAmount().subtract(inv.getAmountPaid()).max(Money.ZERO));
        inv.setStatus(inv.getBalanceDue().signum() == 0 ? CustomerInvoice.PAID : CustomerInvoice.PARTIALLY_PAID);
        invoiceRepository.save(inv);
    }

    // When the bill is fully paid: close the job, award loyalty on the money part,
    // and email the receipt.
    private void settleIfPaid(CustomerInvoice inv) {
        if (inv.getBalanceDue().signum() > 0 || inv.getPaidAt() != null) return;
        inv.setStatus(CustomerInvoice.PAID);
        inv.setPaidAt(LocalDateTime.now());
        invoiceRepository.save(inv);

        List<InvoicePayment> payments = paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(inv.getInvoiceId());
        if (CustomerInvoice.SERVICE_JOB.equals(inv.getSourceType())) {
            bookingRepository.findById(inv.getSourceId()).ifPresent(b -> {
                if (ServiceBooking.COMPLETED.equals(b.getStatus())) {
                    b.setStatus(ServiceBooking.PAID);
                    bookingRepository.save(b);
                    BookingEvent e = new BookingEvent();
                    e.setBooking(b);
                    e.setAction("PAID");
                    e.setFromStatus(ServiceBooking.COMPLETED);
                    e.setToStatus(ServiceBooking.PAID);
                    e.setNote(inv.getInvoiceNumber() + " settled");
                    e.setPerformedBy(currentUser());
                    bookingEventRepository.save(e);
                    auditLogService.logAction("PAYMENT_COLLECTED", "Invoice " + inv.getInvoiceNumber() + " settled for JOB-" + b.getBookingID()
                            + " (" + b.getVehicleRegNo() + "). Amount: Rs." + inv.getTotalAmount() + " by " + currentUser());
                    double moneyPaid = payments.stream().filter(p -> !InvoicePayment.LOYALTY_POINTS.equals(p.getMethod()))
                            .map(InvoicePayment::getAmount).reduce(Money.ZERO, BigDecimal::add).doubleValue();
                    loyaltyService.awardServicePoints(b, moneyPaid);
                }
            });
        }
        emailReceipt(inv, payments);
    }

    private void emailReceipt(CustomerInvoice inv, List<InvoicePayment> payments) {
        if (inv.getCustomerEmail() == null || inv.getCustomerEmail().isBlank()) return;
        byte[] pdf = receiptPdfService.render(inv, payments);
        String body = "Dear " + inv.getCustomerName() + ",\n\n"
                + "Thank you for your payment. Your receipt for " + inv.getInvoiceNumber() + " (" + inv.getDescription() + ") is attached.\n\n"
                + "Total paid: Rs. " + String.format("%,.2f", inv.getTotalAmount()) + "\n\n"
                + "Lanka Auto Care";
        emailService.sendEmailWithAttachment(inv.getCustomerEmail(), "Your receipt " + inv.getInvoiceNumber() + " — Lanka Auto Care",
                body, pdf, inv.getInvoiceNumber() + ".pdf");
    }

    private Optional<CustomerProfile> profileFor(CustomerInvoice inv) {
        if (inv.getCustomerUsername() != null) {
            Optional<CustomerProfile> p = customerProfileService.findForUser(inv.getCustomerUsername());
            if (p.isPresent()) return p;
        }
        return inv.getVehicleRegNo() == null ? Optional.empty() : customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(inv.getVehicleRegNo());
    }

    private CustomerInvoice openInvoice(Long id) {
        CustomerInvoice inv = invoiceRepository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found."));
        if (CustomerInvoice.PAID.equals(inv.getStatus())) throw bad(inv.getInvoiceNumber() + " is already paid.");
        return inv;
    }

    // Staff with billing access, or the customer the bill belongs to.
    private CustomerInvoice viewable(Long id) {
        CustomerInvoice inv = invoiceRepository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found."));
        Authentication auth = auth();
        boolean staff = auth.getAuthorities().stream().anyMatch(a -> VIEWERS.contains(a.getAuthority()));
        if (!staff && !auth.getName().equals(inv.getCustomerUsername())) throw forbidden("This isn't your bill.");
        return inv;
    }

    private CustomerInvoice number(CustomerInvoice inv) {
        if (inv.getInvoiceNumber() == null) {
            inv.setInvoiceNumber(String.format("INV-%d-%05d", YearMonth.now().getYear(), inv.getInvoiceId()));
            return invoiceRepository.save(inv);
        }
        return inv;
    }

    private InvoicePayment numberPayment(InvoicePayment p) {
        p.setReceiptNumber(String.format("RCT-%d-%05d", YearMonth.now().getYear(), p.getPaymentId()));
        return paymentRepository.save(p);
    }

    private void requireRole(Set<String> roles, String message) {
        if (auth().getAuthorities().stream().noneMatch(a -> roles.contains(a.getAuthority()))) throw forbidden(message);
    }

    private static BigDecimal money(Double v) {
        return BigDecimal.valueOf(v == null ? 0.0 : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static String currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName()) ? auth.getName() : "SYSTEM_AUTO";
    }

    private static Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    private static ResponseStatusException forbidden(String msg) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, msg);
    }
}
