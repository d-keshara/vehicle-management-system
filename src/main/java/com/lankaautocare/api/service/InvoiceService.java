package com.lankaautocare.api.service;

import com.lankaautocare.api.util.Money;
import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import com.lankaautocare.api.security.SignupRules;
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
    // Shown on a bill nobody has put a name on yet.
    public static final String WALK_IN = "Walk-in customer";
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
    // What a customer is about to pay online: the money to charge and the points to spend.
    public record Checkout(CustomerInvoice invoice, BigDecimal charge, int points) {}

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
        BigDecimal total = billTotal(b);
        inv.setSubTotal(b.getSubTotal() != null ? money(b.getSubTotal()) : total);
        inv.setDiscountAmount(money(b.getDiscountAmount()));
        inv.setTaxAmount(money(b.getTaxAmount()));
        inv.setTotalAmount(total);
        inv.setAmountPaid(Money.ZERO);
        inv.setBalanceDue(inv.getTotalAmount());
        inv.setStatus(CustomerInvoice.UNPAID);

        Optional<CustomerProfile> profile = b.getCustomerUsername() != null ? customerProfileService.findForUser(b.getCustomerUsername()) : Optional.empty();
        if (profile.isEmpty()) profile = customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(b.getVehicleRegNo());
        inv.setCustomerUsername(profile.map(CustomerProfile::getUsername).orElse(b.getCustomerUsername()));
        // Account name first, then the name the workshop took down for a walk-in.
        inv.setCustomerName(profile.map(CustomerProfile::getName)
                .orElse(b.getWalkInName() != null ? b.getWalkInName() : b.getCustomerUsername() != null ? b.getCustomerUsername() : WALK_IN));
        inv.setCustomerPhone(b.getWalkInPhone() != null ? b.getWalkInPhone()
                : b.getCustomerUsername() == null ? null : userAccountRepository.findByUsername(b.getCustomerUsername()).map(UserAccount::getPhone).orElse(null));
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

    // --- Walk-in customer details ------------------------------------------------------------

    public record CustomerDetails(String name, String phone) {}

    // Puts a name (and phone) on a walk-in's bill, e.g. one issued before the job
    // card asked for them. Bills tied to a web account take the account's name.
    @Transactional
    public CustomerInvoice setWalkInCustomer(Long invoiceId, CustomerDetails req) {
        requireRole(COLLECTORS, "Only the finance office can change a bill's customer.");
        CustomerInvoice inv = invoiceRepository.findById(invoiceId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found."));
        if (inv.getCustomerUsername() != null)
            throw bad("This bill belongs to a registered customer — the name comes from their account.");

        String name = SignupRules.tidyName(req.name());
        String phone = SignupRules.tidyPhone(req.phone());
        if (name == null || name.isEmpty()) throw bad("Enter the customer's name.");
        String problem = SignupRules.problemWithFullName(name);
        if (problem == null) problem = SignupRules.problemWithPhone(phone);
        if (problem != null) throw bad(problem);

        String before = inv.getCustomerName();
        inv.setCustomerName(name);
        inv.setCustomerPhone(phone == null || phone.isEmpty() ? null : phone);
        CustomerInvoice saved = invoiceRepository.save(inv);

        // Keep the job card in step, so a re-issued bill gets the same name.
        if (CustomerInvoice.SERVICE_JOB.equals(inv.getSourceType())) {
            bookingRepository.findById(inv.getSourceId()).ifPresent(b -> {
                b.setWalkInName(saved.getCustomerName());
                b.setWalkInPhone(saved.getCustomerPhone());
                bookingRepository.save(b);
            });
        }
        auditLogService.logAction("INVOICE_CUSTOMER_SET", saved.getInvoiceNumber() + ": customer \"" + before + "\" -> \"" + name + "\" by " + auth().getName());
        return saved;
    }

    // --- Taking payments -----------------------------------------------------------------

    // Cashier / finance: cash, card or bank transfer, optionally with loyalty points first.
    @Transactional
    public Map<String, Object> recordPayment(Long invoiceId, PaymentRequest req) {
        requireRole(COLLECTORS, "Only the finance office can record payments.");
        CustomerInvoice inv = lockedOpenInvoice(invoiceId);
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
        // Paid in full: the receipt email goes out above. A part payment is confirmed
        // to the customer too, so nothing is recorded against their bill unseen.
        if (inv.getBalanceDue().signum() > 0) notifyPartPayment(inv, pointsPayment, moneyPayment);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invoice", inv);
        out.put("payments", paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(invoiceId));
        out.put("changeGiven", moneyPayment != null && moneyPayment.getChangeGiven() != null ? moneyPayment.getChangeGiven() : Money.ZERO);
        return out;
    }

    // Online payment, step 1: check what the signed-in customer wants to pay before
    // a gateway session is opened. amount is the money to charge after points
    // (null = whatever is left of the balance); less than the full balance is
    // accepted only on a repayment plan.
    public Checkout prepareOnlineCheckout(Long invoiceId, Double amount, Integer pointsToRedeem) {
        CustomerInvoice inv = openInvoice(invoiceId);
        if (!auth().getName().equals(inv.getCustomerUsername())) throw forbidden("This isn't your bill.");

        int points = pointsToRedeem == null ? 0 : pointsToRedeem;
        if (points < 0) throw bad("Points can't be negative.");
        BigDecimal pointsValue = Money.ZERO;
        if (points > 0) {
            CustomerProfile profile = profileFor(inv).orElseThrow(() -> bad("This bill isn't linked to a loyalty member, so points can't be used."));
            if (points > profile.getLoyaltyPoints()) throw bad("You only have " + profile.getLoyaltyPoints() + " points.");
            pointsValue = BigDecimal.valueOf(points * loyaltyService.pointValue()).setScale(2, RoundingMode.HALF_UP);
            if (pointsValue.compareTo(inv.getBalanceDue()) > 0) throw bad("Those points are worth more than the balance due.");
        }

        BigDecimal remaining = inv.getBalanceDue().subtract(pointsValue);
        BigDecimal charge = amount == null ? remaining : money(amount);
        if (charge.signum() < 0 || (charge.signum() == 0 && points == 0)) throw bad("Enter an amount to pay.");
        if (charge.compareTo(remaining) > 0) throw bad("That's more than the balance due (Rs. " + remaining + ").");
        if (charge.compareTo(remaining) < 0 && !receivablesService.hasPlan(invoiceId)) {
            throw bad("This bill has to be paid in full. Ask the finance office about a repayment plan.");
        }
        return new Checkout(inv, charge, points);
    }

    // Online payment, step 2: the gateway approved the charge (result is null when
    // points alone cover the bill). Only the method, provider, masked account and
    // gateway reference are kept — never a card number, CVC or OTP.
    @Transactional
    public InvoicePayment recordGatewayPayment(Long invoiceId, BigDecimal charge, int points, SimulatedGateway.Result result) {
        Authentication auth = auth();
        CustomerInvoice inv = lockedOpenInvoice(invoiceId);
        if (!auth.getName().equals(inv.getCustomerUsername())) throw forbidden("This isn't your bill.");
        if (charge.compareTo(inv.getBalanceDue()) > 0) throw bad(inv.getInvoiceNumber() + " now has only Rs. " + inv.getBalanceDue() + " left to pay.");

        InvoicePayment payment = points > 0 ? redeemPoints(inv, points) : null;
        if (charge.signum() > 0) {
            InvoicePayment online = new InvoicePayment();
            online.setInvoice(inv);
            online.setMethod(InvoicePayment.ONLINE);
            online.setAmount(charge);
            online.setReference(result.reference());
            online.setOnlineChannel(result.channel());
            online.setProvider(result.provider());
            if (SimulatedGateway.CARD.equals(result.channel())) {
                online.setCardBrand(result.brand());
                online.setCardLast4(result.mask());
            } else {
                online.setAccountMask(result.mask());
            }
            online.setReceivedBy("ONLINE (" + auth.getName() + ")");
            payment = numberPayment(paymentRepository.save(online));
            applyPayment(inv, charge);
            auditLogService.logAction("ONLINE_PAYMENT", inv.getInvoiceNumber() + " paid online Rs." + charge + " by " + auth.getName()
                    + " (" + payment.getMethodLabel() + ", " + result.reference() + ")");
        }
        settleIfPaid(inv);
        return payment;
    }

    public String descriptionOf(Long invoiceId) {
        return invoiceRepository.findById(invoiceId).map(CustomerInvoice::getDescription).orElse("");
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
    @org.springframework.core.annotation.Order(1)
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

        // Repair: the first backfill billed older jobs from netTotal only, which they
        // never had, so they were issued at Rs. 0 and closed as paid with no payment.
        // Re-issue those for the amount on the job card and put them back to unpaid.
        int reopened = 0;
        for (CustomerInvoice inv : invoiceRepository.findAll()) {
            if (!CustomerInvoice.SERVICE_JOB.equals(inv.getSourceType()) || inv.getTotalAmount().signum() != 0) continue;
            if (!paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(inv.getInvoiceId()).isEmpty()) continue;
            ServiceBooking b = bookingRepository.findById(inv.getSourceId()).orElse(null);
            if (b == null || b.getNetTotal() != null) continue; // a real no-charge job
            BigDecimal owed = billTotal(b);
            if (owed.signum() <= 0) continue;

            inv.setSubTotal(owed);
            inv.setTotalAmount(owed);
            inv.setBalanceDue(owed);
            inv.setStatus(CustomerInvoice.UNPAID);
            inv.setPaidAt(null);
            if (inv.getLineSummary() == null) inv.setLineSummary(b.getPartsUsedSummary());
            invoiceRepository.save(inv);
            if (ServiceBooking.PAID.equals(b.getStatus())) {
                b.setStatus(ServiceBooking.COMPLETED);
                bookingRepository.save(b);
                BookingEvent e = new BookingEvent();
                e.setBooking(b);
                e.setAction("PAYMENT_REOPENED");
                e.setFromStatus(ServiceBooking.PAID);
                e.setToStatus(ServiceBooking.COMPLETED);
                e.setNote(inv.getInvoiceNumber() + " re-issued for Rs. " + owed + " — it had been closed at Rs. 0 with no payment");
                e.setPerformedBy("SYSTEM_AUTO");
                bookingEventRepository.save(e);
            }
            auditLogService.logAction("INVOICE_CORRECTED", inv.getInvoiceNumber() + " for JOB-" + b.getBookingID()
                    + " re-issued for Rs." + owed + " and reopened: it was closed at Rs.0 without any payment");
            reopened++;
        }
        if (reopened > 0) System.out.println("Billing repair: " + reopened + " job invoices closed at Rs. 0 were re-issued and reopened.");

        // Invoices paid before the "paid via" summary existed.
        for (CustomerInvoice inv : invoiceRepository.findAll()) {
            if (inv.getPaidVia() == null && inv.getAmountPaid().signum() > 0) {
                String used = methodsUsed(inv.getInvoiceId());
                if (used != null) {
                    inv.setPaidVia(used);
                    invoiceRepository.save(inv);
                }
            }
        }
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
                if (tendered == null) throw bad("Enter the cash the customer handed over.");
                BigDecimal given = money(tendered);
                if (given.compareTo(amount) < 0) throw bad("Cash tendered is less than the amount being paid.");
                p.setAmountTendered(given);
                p.setChangeGiven(given.subtract(amount));
            }
            case InvoicePayment.CARD -> {
                // The card terminal prints a slip for every approved sale: its number is the proof.
                if (ref == null || ref.length() < 4) throw bad("Enter the approval / slip number printed by the card terminal.");
                ref = "Slip " + ref;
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
        inv.setPaidVia(methodsUsed(inv.getInvoiceId()));
        invoiceRepository.save(inv);
    }

    // "Loyalty points, Online card" — each method once, in the order first used.
    private String methodsUsed(Long invoiceId) {
        String joined = paymentRepository.findByInvoiceInvoiceIdOrderByPaidAtAsc(invoiceId).stream()
                .map(InvoicePayment::getMethodName).distinct().collect(Collectors.joining(", "));
        return joined.isEmpty() ? null : (joined.length() > 120 ? joined.substring(0, 120) : joined);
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

    private void notifyPartPayment(CustomerInvoice inv, InvoicePayment... recorded) {
        if (inv.getCustomerEmail() == null || inv.getCustomerEmail().isBlank()) return;
        StringBuilder lines = new StringBuilder();
        for (InvoicePayment p : recorded) {
            if (p == null) continue;
            lines.append("  ").append(p.getReceiptNumber()).append(" — Rs. ").append(String.format("%,.2f", p.getAmount()))
                    .append(" by ").append(p.getMethodLabel()).append(", recorded by ").append(p.getReceivedBy()).append("\n");
        }
        String text = "Dear " + inv.getCustomerName() + ",\n\n"
                + "A payment was recorded on your bill " + inv.getInvoiceNumber() + " (" + inv.getDescription() + "):\n\n" + lines
                + "\nBalance still due: Rs. " + String.format("%,.2f", inv.getBalanceDue()) + "\n\n"
                + "If you did not make this payment, please contact us straight away.\n\nLanka Auto Care";
        emailService.sendHtmlEmail(inv.getCustomerEmail(), "Payment received on " + inv.getInvoiceNumber() + " — Lanka Auto Care",
                "<pre style=\"font-family:Arial,sans-serif;font-size:14px;white-space:pre-wrap\">" + text.replace("&", "&amp;").replace("<", "&lt;") + "</pre>", text);
    }

    private void emailReceipt(CustomerInvoice inv, List<InvoicePayment> payments) {
        if (inv.getCustomerEmail() == null || inv.getCustomerEmail().isBlank()) return;
        byte[] pdf = receiptPdfService.render(inv, payments);
        String body = "Dear " + inv.getCustomerName() + ",\n\n"
                + "Thank you for your payment. Your receipt for " + inv.getInvoiceNumber() + " (" + inv.getDescription() + ") is attached.\n\n"
                + "Total paid: Rs. " + String.format("%,.2f", inv.getTotalAmount()) + "\n\n"
                + "If you did not make this payment, please contact us straight away.\n\n"
                + "Lanka Auto Care";
        emailService.sendEmailWithAttachment(inv.getCustomerEmail(), "Your receipt " + inv.getInvoiceNumber() + " — Lanka Auto Care",
                body, pdf, inv.getInvoiceNumber() + ".pdf");
    }

    // What a job is billed for. Jobs completed before the pricing breakdown existed
    // only recorded their total in totalPartsCost.
    private static BigDecimal billTotal(ServiceBooking b) {
        if (b.getNetTotal() != null) return money(b.getNetTotal());
        double legacy = (b.getTotalPartsCost() == null ? 0.0 : b.getTotalPartsCost());
        return money(legacy);
    }

    private Optional<CustomerProfile> profileFor(CustomerInvoice inv) {
        if (inv.getCustomerUsername() != null) {
            Optional<CustomerProfile> p = customerProfileService.findForUser(inv.getCustomerUsername());
            if (p.isPresent()) return p;
        }
        return inv.getVehicleRegNo() == null ? Optional.empty() : customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(inv.getVehicleRegNo());
    }

    private CustomerInvoice openInvoice(Long id) {
        return requireUnpaid(invoiceRepository.findById(id));
    }

    // Same, with the bill row locked until the payment is saved (call inside a transaction).
    private CustomerInvoice lockedOpenInvoice(Long id) {
        return requireUnpaid(invoiceRepository.findByIdForUpdate(id));
    }

    private CustomerInvoice requireUnpaid(Optional<CustomerInvoice> found) {
        CustomerInvoice inv = found.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found."));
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
