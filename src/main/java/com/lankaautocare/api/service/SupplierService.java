package com.lankaautocare.api.service;

import com.lankaautocare.api.security.SignupRules;

import com.lankaautocare.api.dto.SupplierDtos.*;
import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import com.lankaautocare.api.security.PasswordPolicy;
import com.lankaautocare.api.util.EmailTemplates;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

// Supplier master + supplier portal logins.
//
// Who does what (segregation of duties, as in a real procurement setup):
//   - The operational owner of a category onboards its suppliers: the Fuel
//     Station Supervisor for FUEL, the Inventory Manager for SPARE_PARTS.
//     System/Super admins can do both. They create the supplier record and
//     its portal logins, and maintain the profile.
//   - Finance sets where and when a supplier is paid (bank details, payment
//     terms), sees every supplier's financial position, and can suspend.
//     Finance never creates supplier logins, and the onboarding managers
//     never see or change bank details — so no single person can both add
//     a payee and direct money to it.
@Service
public class SupplierService {

    private static final Set<String> OPEN_FUEL = Set.of("ORDERED", "DISPATCHED");
    private static final Set<String> OPEN_PARTS = Set.of("PENDING_DISPATCH", "DISPATCHED");
    private static final Set<String> ADMINS = Set.of("SUPER_ADMIN", "SYSTEM_ADMIN");
    private static final Set<String> FINANCE = Set.of("ACCOUNTS_FINANCE_OFFICER", "SUPER_ADMIN");

    @Autowired private SupplierRepository supplierRepository;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private AccountsPayableRepository accountsPayableRepository;
    @Autowired private FuelDeliveryRepository fuelDeliveryRepository;
    @Autowired private SupplyRequestRepository supplyRequestRepository;
    @Autowired private RmaRequestRepository rmaRequestRepository;
    @Autowired private AuditLogService auditLogService;
    @Autowired private EmailService emailService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PasswordResetService passwordResetService;

    // Where suppliers sign in; included in the credentials email.
    @Value("${autocare.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    // ------------------------------------------------------------------
    // Permissions
    // ------------------------------------------------------------------
    private static String currentRole() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return "";
        return auth.getAuthorities().stream().map(a -> a.getAuthority()).findFirst().orElse("");
    }

    // The categories the current user onboards suppliers for.
    public static Set<String> managedCategories() {
        String role = currentRole();
        if (ADMINS.contains(role)) return Supplier.ALL_CATEGORIES;
        if ("FUEL_STATION_SUPERVISOR".equals(role)) return Set.of(Supplier.FUEL);
        if ("INVENTORY_MANAGER".equals(role)) return Set.of(Supplier.SPARE_PARTS);
        return Set.of();
    }

    // May maintain this supplier's profile and logins: it supplies at least
    // one category the user manages.
    private static boolean canManage(Supplier s) {
        Set<String> managed = managedCategories();
        return s.getCategories().stream().anyMatch(managed::contains);
    }

    // Suspending affects every category, so an operational manager may only
    // do it when the supplier is entirely within their area.
    private static boolean canChangeStatus(Supplier s) {
        String role = currentRole();
        if (FINANCE.contains(role) || ADMINS.contains(role)) return true;
        Set<String> managed = managedCategories();
        return !s.getCategories().isEmpty() && managed.containsAll(s.getCategories());
    }

    private static void requireManage(Supplier s) {
        if (!canManage(s))
            throw new SecurityException(s.getCompanyName() + " isn't one of your suppliers.");
    }

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------
    // Full records incl. bank details — Finance / owner.
    public List<Supplier> getAll() {
        return supplierRepository.findAll().stream()
                .sorted(Comparator.comparing(Supplier::getCompanyName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    // Staff directory: every supplier (so a manager can find a company that
    // already exists under another category), without bank account numbers.
    public List<SupplierDirectoryEntry> getDirectory() {
        Map<Long, Long> activeLogins = userAccountRepository.findByRoleIgnoreCase("SUPPLIER").stream()
                .filter(u -> u.getSupplierId() != null && u.isAccountEnabled())
                .collect(Collectors.groupingBy(UserAccount::getSupplierId, Collectors.counting()));
        return getAll().stream().map(s -> new SupplierDirectoryEntry(
                s.getId(), s.getSupplierCode(), s.getCompanyName(), s.getCategories(), s.getStatus(),
                s.getContactPerson(), s.getPhone(), s.getEmail(), s.getAddress(), s.getTaxId(), s.getNotes(),
                s.getPaymentTermsDays(), s.getBankAccountNumber() != null,
                activeLogins.getOrDefault(s.getId(), 0L), s.getCreatedAt(), s.getCreatedBy(),
                canManage(s), canChangeStatus(s))).toList();
    }

    // Active suppliers approved for one category — the only suppliers an
    // ordering screen may offer.
    public List<SupplierOption> getOptions(String category) {
        String cat = normalizeCategory(category);
        return getAll().stream()
                .filter(Supplier::isActive)
                .filter(s -> cat == null || s.supplies(cat))
                .map(SupplierOption::of)
                .toList();
    }

    // ------------------------------------------------------------------
    // Onboarding (operational managers / admins)
    // ------------------------------------------------------------------
    @Transactional
    public Supplier create(SupplierRequest req) {
        Set<String> managed = managedCategories();
        if (managed.isEmpty()) throw new SecurityException("You can't add suppliers.");
        Set<String> requested = parseCategories(req.categories());
        if (requested.isEmpty())
            throw new RuntimeException("Select what the supplier is approved to supply.");
        if (!managed.containsAll(requested))
            throw new SecurityException("You can only add suppliers for: " + describe(managed) + ".");

        String name = requireName(req.companyName());
        supplierRepository.findByCompanyNameIgnoreCase(name).ifPresent(existing -> {
            throw new RuntimeException(existing.getCompanyName() + " is already registered (" + existing.getSupplierCode()
                    + ", supplies " + describe(existing.getCategories()) + "). Open it and add your category instead of creating a duplicate.");
        });

        Supplier s = new Supplier();
        s.setCompanyName(name);
        s.getCategories().addAll(requested);
        applyProfile(s, req);
        s.setCreatedBy(currentUsername());
        s = supplierRepository.save(s);
        s.setSupplierCode(String.format("SUP-%04d", s.getId()));
        s = supplierRepository.save(s);
        auditLogService.logAction("SUPPLIER_CREATED", String.format("%s onboarded supplier %s (%s) for %s.",
                currentUsername(), s.getSupplierCode(), s.getCompanyName(), describe(s.getCategories())));
        return s;
    }

    // Profile + categories. A manager may change only the categories they
    // manage — e.g. the inventory manager can add SPARE_PARTS to a company
    // already registered as a fuel supplier, but can't remove FUEL from it.
    @Transactional
    public Supplier update(Long id, SupplierRequest req) {
        Supplier s = require(id);
        Set<String> managed = managedCategories();
        Set<String> requested = parseCategories(req.categories());
        boolean addingMine = requested.stream().anyMatch(c -> managed.contains(c) && !s.supplies(c));
        if (!canManage(s) && !addingMine)
            throw new SecurityException(s.getCompanyName() + " isn't one of your suppliers.");

        Set<String> finalCats = new HashSet<>();
        for (String c : s.getCategories()) if (!managed.contains(c)) finalCats.add(c);   // others' categories stay as they are
        for (String c : requested) if (managed.contains(c)) finalCats.add(c);            // mine follow the request
        if (finalCats.isEmpty())
            throw new RuntimeException("A supplier must supply at least one category. Suspend it instead if it should no longer be used.");

        String name = requireName(req.companyName());
        supplierRepository.findByCompanyNameIgnoreCase(name)
                .filter(other -> !other.getId().equals(s.getId()))
                .ifPresent(other -> { throw new RuntimeException("Another supplier is already named " + name + " (" + other.getSupplierCode() + ")."); });

        Set<String> before = new HashSet<>(s.getCategories());
        s.setCompanyName(name);
        s.getCategories().clear();
        s.getCategories().addAll(finalCats);
        applyProfile(s, req);
        Supplier saved = supplierRepository.save(s);
        auditLogService.logAction("SUPPLIER_UPDATED", String.format("%s updated supplier %s (%s). Categories %s -> %s.",
                currentUsername(), saved.getSupplierCode(), saved.getCompanyName(), before, saved.getCategories()));
        return saved;
    }

    // ------------------------------------------------------------------
    // Finance
    // ------------------------------------------------------------------
    @Transactional
    public Supplier updatePaymentDetails(Long id, PaymentDetailsRequest req) {
        if (!FINANCE.contains(currentRole())) throw new SecurityException("Only Finance can change payment details.");
        Supplier s = require(id);
        int terms = req.paymentTermsDays() == null ? 30 : req.paymentTermsDays();
        if (terms < 0 || terms > 180) throw new RuntimeException("Payment terms must be between 0 and 180 days.");

        String before = describePaymentDetails(s) + ", " + s.getPaymentTermsDays() + " days";
        s.setBankName(blankToNull(req.bankName()));
        s.setBankAccountNumber(blankToNull(req.bankAccountNumber()));
        s.setPaymentTermsDays(terms);
        s.setPaymentDetailsSetBy(currentUsername());
        s.setPaymentDetailsSetAt(LocalDateTime.now());
        Supplier saved = supplierRepository.save(s);
        // Bank-detail changes are the classic payment-fraud vector: own audit entry.
        auditLogService.logAction("SUPPLIER_BANK_CHANGED", String.format("%s changed payment details of %s (%s): [%s] -> [%s, %d days].",
                currentUsername(), saved.getSupplierCode(), saved.getCompanyName(), before, describePaymentDetails(saved), terms));
        return saved;
    }

    @Transactional
    public Supplier setStatus(Long id, String status, String reason) {
        String st = status == null ? "" : status.trim().toUpperCase();
        if (!st.equals("ACTIVE") && !st.equals("SUSPENDED"))
            throw new RuntimeException("Status must be ACTIVE or SUSPENDED.");
        if (reason == null || reason.trim().length() < 5)
            throw new RuntimeException("Give a reason (at least 5 characters).");
        Supplier s = require(id);
        if (!canChangeStatus(s))
            throw new SecurityException(s.getCompanyName() + " also supplies other areas — ask Finance or an admin to change its status.");
        s.setStatus(st);
        supplierRepository.save(s);
        auditLogService.logAction("SUPPLIER_" + st, String.format("%s set %s (%s) to %s. Reason: %s",
                currentUsername(), s.getSupplierCode(), s.getCompanyName(), st, reason.trim()));
        return s;
    }

    // ------------------------------------------------------------------
    // Portal logins — created by whoever onboards the supplier.
    // ------------------------------------------------------------------
    public List<LoginView> getLogins(Long supplierId) {
        Supplier s = require(supplierId);
        // Finance may look (read-only); managers of the supplier and admins too.
        if (!canManage(s) && !FINANCE.contains(currentRole()) && !"EXECUTIVE_OWNER".equals(currentRole()))
            throw new SecurityException(s.getCompanyName() + " isn't one of your suppliers.");
        return userAccountRepository.findBySupplierId(supplierId).stream().map(LoginView::of).toList();
    }

    // Creates a SUPPLIER account tied to this company with a one-time
    // temporary password. The supplier must change it at first sign-in.
    @Transactional
    public LoginCredentials createLogin(Long supplierId, CreateLoginRequest req) {
        Supplier s = require(supplierId);
        requireManage(s);
        String username = req.username() == null ? "" : req.username().trim();
        String fullName = req.fullName() == null ? "" : req.fullName().trim();
        String email = req.email() == null ? "" : req.email().trim();
        if (!username.matches("[A-Za-z0-9._-]{3,40}"))
            throw new RuntimeException("Username must be 3-40 characters: letters, numbers, dot, dash or underscore.");
        if (fullName.length() < 2) throw new RuntimeException("Enter the person's full name.");
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw new RuntimeException("Enter a valid email address.");
        if (userAccountRepository.existsByUsername(username)) throw new RuntimeException("The username " + username + " is already taken.");
        if (userAccountRepository.existsByEmail(email)) throw new RuntimeException("An account with this email already exists.");

        String temporary = PasswordPolicy.generateTemporary();
        UserAccount u = new UserAccount();
        u.setUsername(username);
        u.setFullName(fullName);
        u.setEmail(email);
        u.setRole("SUPPLIER");
        u.setSupplierId(s.getId());
        u.setActive(true);
        u.setMustChangePassword(true);
        u.setPassword(passwordEncoder.encode(temporary));
        u = userAccountRepository.save(u);

        auditLogService.logAction("SUPPLIER_LOGIN_CREATED", String.format("%s created portal login %s for %s (%s).",
                currentUsername(), username, s.getCompanyName(), s.getSupplierCode()));
        return new LoginCredentials(LoginView.of(u), temporary, false, loginUrl());
    }

    @Transactional
    public LoginCredentials resetLoginPassword(Long userId) {
        UserAccount u = requireSupplierLogin(userId);
        Supplier s = require(u.getSupplierId());
        requireManage(s);
        String temporary = PasswordPolicy.generateTemporary();
        u.setPassword(passwordEncoder.encode(temporary));
        u.setMustChangePassword(true);
        userAccountRepository.save(u);
        auditLogService.logAction("SUPPLIER_LOGIN_RESET", String.format("%s reset the password of portal login %s (%s).",
                currentUsername(), u.getUsername(), s.getCompanyName()));
        return new LoginCredentials(LoginView.of(u), temporary, false, loginUrl());
    }

    // For someone who left the supplier company: blocks sign-in and any
    // session they already have, but keeps the account for the audit trail.
    @Transactional
    public LoginView setLoginActive(Long userId, boolean active) {
        UserAccount u = requireSupplierLogin(userId);
        Supplier s = require(u.getSupplierId());
        requireManage(s);
        u.setActive(active);
        userAccountRepository.save(u);
        auditLogService.logAction(active ? "SUPPLIER_LOGIN_ENABLED" : "SUPPLIER_LOGIN_DISABLED", String.format("%s %s portal login %s (%s).",
                currentUsername(), active ? "reactivated" : "deactivated", u.getUsername(), s.getCompanyName()));
        return LoginView.of(u);
    }

    private UserAccount requireSupplierLogin(Long userId) {
        UserAccount u = userAccountRepository.findById(userId).orElseThrow(() -> new RuntimeException("Login not found."));
        if (!"SUPPLIER".equalsIgnoreCase(u.getRole()) || u.getSupplierId() == null)
            throw new RuntimeException(u.getUsername() + " isn't a supplier portal login.");
        return u;
    }

    // "Send login details by email" button. The manager sends back the
    // temporary password they were just shown; it is emailed only if it
    // still matches the account's current password AND the account hasn't
    // replaced it yet — so this can't be used to email any other value, and
    // it can't leak a password the supplier has already changed.
    public String emailCredentials(Long userId, String temporaryPassword, boolean isReset) {
        UserAccount u = requireSupplierLogin(userId);
        Supplier s = require(u.getSupplierId());
        requireManage(s);
        if (!u.isAccountEnabled())
            throw new RuntimeException("This login is deactivated. Reactivate it before sending login details.");
        if (!u.isPasswordChangeRequired() || temporaryPassword == null || !passwordEncoder.matches(temporaryPassword, u.getPassword()))
            throw new RuntimeException("That temporary password is no longer valid (it was already changed or replaced). Use Reset password to issue a new one.");

        // The sign-in link is only included once the portal is hosted at a
        // public address; a localhost link would lead nowhere for the supplier.
        EmailTemplates.Email email = EmailTemplates.supplierLogin(u.getFullName(), s.getCompanyName(), s.getSupplierCode(),
                u.getUsername(), temporaryPassword, passwordResetService.isPublicUrl() ? loginUrl() : null, isReset);
        if (!emailService.sendHtmlEmail(u.getEmail(), email.subject(), email.html(), email.text()))
            throw new RuntimeException("The email could not be sent (mail server unavailable). Give the details to the supplier directly, or try again later.");

        auditLogService.logAction("SUPPLIER_LOGIN_EMAILED", String.format("%s emailed login details for %s (%s) to %s.",
                currentUsername(), u.getUsername(), s.getCompanyName(), u.getEmail()));
        return u.getEmail();
    }

    private String frontendBase() {
        return frontendUrl.replaceAll("/+$", "");
    }

    private String loginUrl() {
        return frontendBase() + "/login";
    }

    // ------------------------------------------------------------------
    // Rules used by the procurement controllers
    // ------------------------------------------------------------------
    public Supplier require(Long id) {
        if (id == null) throw new RuntimeException("Select a supplier.");
        return supplierRepository.findById(id).orElseThrow(() -> new RuntimeException("Supplier not found."));
    }

    // A new order may only go to an ACTIVE supplier approved for the category.
    public Supplier requireOrderable(Long supplierId, String category) {
        Supplier s = require(supplierId);
        if (!s.isActive())
            throw new RuntimeException(s.getCompanyName() + " is suspended and can't receive new orders.");
        if (!s.supplies(category))
            throw new RuntimeException(s.getCompanyName() + " isn't approved to supply "
                    + (Supplier.FUEL.equals(category) ? "fuel" : "spare parts") + ".");
        return s;
    }

    public LocalDate dueDateFor(Supplier s) {
        return LocalDate.now().plusDays(s.getPaymentTermsDays() == null ? 30 : s.getPaymentTermsDays());
    }

    public static boolean isSupplier(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "SUPPLIER".equals(a.getAuthority()));
    }

    // The supplier company the current portal login belongs to.
    public Supplier currentSupplier() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        UserAccount u = userAccountRepository.findByUsername(auth.getName())
                .orElseThrow(() -> new RuntimeException("Login not found."));
        if (u.getSupplierId() == null)
            throw new RuntimeException("Your login isn't linked to a supplier company. Please contact Lanka Auto Care.");
        return require(u.getSupplierId());
    }

    // For supplier-portal writes: the record must belong to the caller's company.
    public void assertOwnedByCurrentSupplier(Long recordSupplierId) {
        Long mine = currentSupplier().getId();
        if (!mine.equals(recordSupplierId))
            throw new SecurityException("This record belongs to a different supplier.");
    }

    // Bills entered manually by Finance with a free-text payee: link them if
    // the name matches a registered supplier.
    public Optional<Supplier> findByName(String name) {
        return name == null ? Optional.empty() : supplierRepository.findByCompanyNameIgnoreCase(name.trim());
    }

    // ------------------------------------------------------------------
    // Financials (Finance / owner) — computed from the payables ledger,
    // which is the single source of truth for money owed.
    // ------------------------------------------------------------------
    public FinancialsResponse getFinancials() {
        List<AccountsPayable> payables = accountsPayableRepository.findAll();
        List<FuelDelivery> fuel = fuelDeliveryRepository.findAll();
        List<SupplyRequest> parts = supplyRequestRepository.findAll();
        List<RmaRequest> rmas = rmaRequestRepository.findAll();

        Map<Long, List<AccountsPayable>> payBySupplier = groupBySupplier(payables, AccountsPayable::getSupplierId);
        Map<Long, List<FuelDelivery>> fuelBySupplier = groupBySupplier(fuel, FuelDelivery::getSupplierId);
        Map<Long, List<SupplyRequest>> partsBySupplier = groupBySupplier(parts, SupplyRequest::getSupplierId);
        Map<Long, List<RmaRequest>> rmaBySupplier = groupBySupplier(rmas, RmaRequest::getSupplierId);

        List<SupplierFinancials> rows = getAll().stream().map(s -> summarize(s,
                payBySupplier.getOrDefault(s.getId(), List.of()),
                fuelBySupplier.getOrDefault(s.getId(), List.of()),
                partsBySupplier.getOrDefault(s.getId(), List.of()),
                rmaBySupplier.getOrDefault(s.getId(), List.of()))).toList();

        List<AccountsPayable> other = payables.stream().filter(p -> p.getSupplierId() == null).toList();
        OtherPayeesSummary otherSummary = new OtherPayeesSummary(other.size(),
                sum(other, p -> money(p.getTotalInvoiceAmount())),
                sum(other, SupplierService::balance),
                sum(other.stream().filter(SupplierService::isOverdue).toList(), SupplierService::balance));

        BigDecimal totalOutstanding = rows.stream().map(SupplierFinancials::outstanding).reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(otherSummary.outstanding());
        BigDecimal totalOverdue = rows.stream().map(SupplierFinancials::overdue).reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(otherSummary.overdue());
        BigDecimal totalOpen = rows.stream().map(SupplierFinancials::openOrdersValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalCredit = rows.stream().map(SupplierFinancials::pendingRefundCredit).reduce(BigDecimal.ZERO, BigDecimal::add);

        return new FinancialsResponse(rows, otherSummary, totalOutstanding, totalOverdue, totalOpen, totalCredit);
    }

    public SupplierStatement getStatement(Long supplierId, boolean forSupplierPortal) {
        Supplier s = require(supplierId);
        List<AccountsPayable> invoices = sortDesc(accountsPayableRepository.findBySupplierId(supplierId), AccountsPayable::getInvoiceId);
        List<FuelDelivery> fuel = sortDesc(fuelDeliveryRepository.findBySupplierId(supplierId), FuelDelivery::getId);
        List<SupplyRequest> parts = sortDesc(supplyRequestRepository.findBySupplierId(supplierId), SupplyRequest::getId);
        List<RmaRequest> rmas = sortDesc(rmaRequestRepository.findBySupplierId(supplierId), RmaRequest::getId);
        return new SupplierStatement(forSupplierPortal ? SupplierPortalView.of(s) : s,
                summarize(s, invoices, fuel, parts, rmas), invoices, fuel, parts, rmas);
    }

    private SupplierFinancials summarize(Supplier s, List<AccountsPayable> invoices, List<FuelDelivery> fuel,
                                         List<SupplyRequest> parts, List<RmaRequest> rmas) {
        BigDecimal invoiced = sum(invoices, p -> money(p.getTotalInvoiceAmount()));
        BigDecimal paid = sum(invoices, p -> money(p.getAmountPaid()));
        BigDecimal outstanding = sum(invoices, SupplierService::balance);
        List<AccountsPayable> overdueList = invoices.stream().filter(SupplierService::isOverdue).toList();
        BigDecimal overdue = sum(overdueList, SupplierService::balance);
        BigDecimal fuelInv = sum(invoices.stream().filter(p -> "FUEL".equals(p.getSupplyCategory())).toList(), p -> money(p.getTotalInvoiceAmount()));
        BigDecimal partsInv = sum(invoices.stream().filter(p -> "SPARE_PARTS".equals(p.getSupplyCategory())).toList(), p -> money(p.getTotalInvoiceAmount()));

        List<FuelDelivery> openFuel = fuel.stream().filter(d -> OPEN_FUEL.contains(d.getStatus())).toList();
        List<SupplyRequest> openParts = parts.stream().filter(r -> OPEN_PARTS.contains(r.getStatus())).toList();
        BigDecimal openValue = sum(openFuel, d -> d.getTotalExpectedValue() == null ? BigDecimal.ZERO : d.getTotalExpectedValue())
                .add(sum(openParts, r -> money(r.getTotalExpectedValue())));

        BigDecimal credit = sum(rmas.stream()
                .filter(r -> "APPROVED_REFUND".equals(r.getStatus()) && !"SETTLED".equals(r.getFinancialStatus()))
                .toList(), r -> money(r.getTotalValue()));

        return new SupplierFinancials(s.getId(), s.getSupplierCode(), s.getCompanyName(), s.getCategories(), s.getStatus(),
                s.getPaymentTermsDays(), s.getBankAccountNumber() != null, invoiced, paid, outstanding, overdue,
                overdueList.size(), fuelInv, partsInv, openValue, openFuel.size() + openParts.size(), credit, outstanding.subtract(credit));
    }

    // ------------------------------------------------------------------
    // One-time migration of existing data (idempotent; runs at startup).
    // ------------------------------------------------------------------
    @Transactional
    public String backfill() {
        int created = 0, linkedLogins = 0, linkedRows = 0, categorized = 0;

        // 1. Every SUPPLIER login gets a company record (matched by name, or created).
        for (UserAccount u : userAccountRepository.findByRoleIgnoreCase("SUPPLIER")) {
            if (u.getSupplierId() != null) continue;
            String name = u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName().trim() : u.getUsername();
            Supplier s = supplierRepository.findByCompanyNameIgnoreCase(name).orElse(null);
            if (s == null) {
                s = new Supplier();
                s.setCompanyName(name);
                s.setEmail(u.getEmail());
                s.setCreatedBy("SYSTEM_MIGRATION");
                s.setNotes("Created automatically from login '" + u.getUsername() + "'. Review categories and contact details; Finance to add bank details.");
                s = supplierRepository.save(s);
                s.setSupplierCode(String.format("SUP-%04d", s.getId()));
                s = supplierRepository.save(s);
                created++;
            }
            u.setSupplierId(s.getId());
            userAccountRepository.save(u);
            linkedLogins++;
        }

        // 2. Old rows stored the supplier as free text (username OR full
        // name, depending on the screen). Resolve both to the company id.
        Map<String, Long> byName = new HashMap<>();
        for (Supplier s : supplierRepository.findAll()) byName.put(s.getCompanyName().toLowerCase(Locale.ROOT), s.getId());
        for (UserAccount u : userAccountRepository.findByRoleIgnoreCase("SUPPLIER")) {
            if (u.getSupplierId() == null) continue;
            byName.putIfAbsent(u.getUsername().toLowerCase(Locale.ROOT), u.getSupplierId());
            if (u.getFullName() != null) byName.putIfAbsent(u.getFullName().trim().toLowerCase(Locale.ROOT), u.getSupplierId());
        }
        Function<String, Long> resolve = n -> n == null ? null : byName.get(n.trim().toLowerCase(Locale.ROOT));

        for (FuelDelivery d : fuelDeliveryRepository.findBySupplierIdIsNull()) {
            Long id = resolve.apply(d.getSupplierName());
            if (id != null) { d.setSupplierId(id); fuelDeliveryRepository.save(d); linkedRows++; }
        }
        for (SupplyRequest r : supplyRequestRepository.findBySupplierIdIsNull()) {
            Long id = resolve.apply(r.getSupplierName());
            if (id != null) { r.setSupplierId(id); supplyRequestRepository.save(r); linkedRows++; }
        }
        for (RmaRequest r : rmaRequestRepository.findBySupplierIdIsNull()) {
            Long id = resolve.apply(r.getSupplierName());
            if (id != null) { r.setSupplierId(id); rmaRequestRepository.save(r); linkedRows++; }
        }
        // Bills that match no supplier (electricity, water...) stay unlinked
        // and show up under "other payees".
        for (AccountsPayable p : accountsPayableRepository.findBySupplierIdIsNull()) {
            Long id = resolve.apply(p.getSupplierName());
            if (id != null) { p.setSupplierId(id); accountsPayableRepository.save(p); linkedRows++; }
        }

        // 3. Suppliers with no categories yet: infer them from their history.
        for (Supplier s : supplierRepository.findAll()) {
            if (!s.getCategories().isEmpty()) continue;
            Long id = s.getId();
            if (!fuelDeliveryRepository.findBySupplierId(id).isEmpty()
                    || accountsPayableRepository.findBySupplierId(id).stream().anyMatch(p -> "FUEL".equals(p.getSupplyCategory())))
                s.getCategories().add(Supplier.FUEL);
            if (!supplyRequestRepository.findBySupplierId(id).isEmpty() || !rmaRequestRepository.findBySupplierId(id).isEmpty()
                    || accountsPayableRepository.findBySupplierId(id).stream().anyMatch(p -> "SPARE_PARTS".equals(p.getSupplyCategory())))
                s.getCategories().add(Supplier.SPARE_PARTS);
            if (!s.getCategories().isEmpty()) { supplierRepository.save(s); categorized++; }
        }

        if (created + linkedLogins + linkedRows + categorized == 0) return null;
        String summary = String.format("Supplier migration: %d supplier records created, %d logins linked, %d orders/returns/bills linked, %d suppliers categorized.",
                created, linkedLogins, linkedRows, categorized);
        auditLogService.logAction("SUPPLIER_MIGRATION", summary);
        return summary;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    public static String normalizeCategory(String c) {
        if (c == null || c.isBlank()) return null;
        String n = c.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
        return Supplier.ALL_CATEGORIES.contains(n) ? n : null;
    }

    private static Set<String> parseCategories(Set<String> raw) {
        Set<String> cats = new HashSet<>();
        if (raw != null) {
            for (String c : raw) {
                String n = normalizeCategory(c);
                if (n == null) throw new RuntimeException("Unknown category: " + c + ". Use FUEL or SPARE_PARTS.");
                cats.add(n);
            }
        }
        return cats;
    }

    private static String describe(Set<String> cats) {
        return cats.stream().map(c -> Supplier.FUEL.equals(c) ? "fuel" : "spare parts").sorted().collect(Collectors.joining(" and "));
    }

    private static String requireName(String raw) {
        if (raw == null || raw.isBlank()) throw new RuntimeException("Company name is required.");
        String name = raw.trim().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 100) throw new RuntimeException("Company name must be 2 to 100 characters.");
        return name;
    }

    // Contact details are optional, but when given they must be usable (same email and
    // Sri Lankan phone rules as sign-up), and within the column sizes.
    private static void applyProfile(Supplier s, SupplierRequest req) {
        String email = blankToNull(req.email());
        if (email != null) {
            email = SignupRules.tidyEmail(email);
            String problem = SignupRules.problemWithEmail(email);
            if (problem != null) throw new RuntimeException(problem);
        }
        String phone = blankToNull(req.phone());
        if (phone != null) {
            phone = SignupRules.tidyPhone(phone);
            String problem = SignupRules.problemWithPhone(phone);
            if (problem != null) throw new RuntimeException(problem);
        }
        s.setContactPerson(limit(blankToNull(req.contactPerson()), 80, "Contact person"));
        s.setPhone(phone);
        s.setEmail(email);
        s.setAddress(limit(blankToNull(req.address()), 200, "Address"));
        s.setTaxId(limit(blankToNull(req.taxId()), 30, "Tax ID"));
        s.setNotes(limit(blankToNull(req.notes()), 500, "Notes"));
    }

    private static String limit(String value, int max, String field) {
        if (value != null && value.length() > max) throw new RuntimeException(field + " must be at most " + max + " characters.");
        return value;
    }

    private static String describePaymentDetails(Supplier s) {
        return (s.getBankName() == null ? "-" : s.getBankName()) + " / " + (s.getBankAccountNumber() == null ? "-" : s.getBankAccountNumber());
    }

    private static <T> Map<Long, List<T>> groupBySupplier(List<T> rows, Function<T, Long> key) {
        return rows.stream().filter(r -> key.apply(r) != null).collect(Collectors.groupingBy(key));
    }

    private static <T> List<T> sortDesc(List<T> rows, Function<T, Long> id) {
        return rows.stream().sorted(Comparator.comparing(id, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    private static <T> BigDecimal sum(List<T> rows, Function<T, BigDecimal> value) {
        return rows.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(Double d) {
        return d == null ? BigDecimal.ZERO : BigDecimal.valueOf(d);
    }

    // Remaining balance of a bill, never negative.
    private static BigDecimal balance(AccountsPayable p) {
        BigDecimal b = money(p.getTotalInvoiceAmount()).subtract(money(p.getAmountPaid()));
        return b.compareTo(new BigDecimal("0.005")) > 0 ? b : BigDecimal.ZERO;
    }

    private static boolean isOverdue(AccountsPayable p) {
        return p.getDueDate() != null && p.getDueDate().isBefore(LocalDate.now()) && balance(p).signum() > 0;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (auth != null && auth.getName() != null) ? auth.getName() : "SYSTEM_AUTO";
    }
}
