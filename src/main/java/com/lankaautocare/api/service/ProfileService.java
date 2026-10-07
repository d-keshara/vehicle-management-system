package com.lankaautocare.api.service;

import com.lankaautocare.api.security.SignupRules;
import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

// A user's profile page in one read: who they are and how to reach them, plus
// what matters for their role — a customer's vehicles, spending and payment
// history; a staff member's shifts, pay and jobs; a supplier's company.
@Service
public class ProfileService {

    private static final int HISTORY_LIMIT = 100;
    private static final int UPCOMING_SHIFT_DAYS = 14;

    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private InvoicePaymentRepository paymentRepository;
    @Autowired private ServiceBookingRepository bookingRepository;
    @Autowired private FuelSaleService fuelSaleService;
    @Autowired private TechnicianSalaryRepository salaryRepository;
    @Autowired private StaffShiftRepository shiftRepository;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuditLogService auditLogService;

    public record UpdateRequest(String fullName, String phone, String addressLine, String city) {}

    public Map<String, Object> view(String username) {
        UserAccount account = find(username);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", accountView(account));

        String role = account.getRole();
        if ("CUSTOMER".equals(role)) {
            out.put("customer", customerView(account));
        } else if ("SUPPLIER".equals(role)) {
            out.put("supplier", supplierView(account));
        } else {
            out.put("staff", staffView(account));
        }
        out.put("activity", auditLogRepository.findTop15ByPerformedByOrderByTimestampDesc(account.getUsername()).stream().map(a -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("action", a.getAction());
            row.put("description", a.getDescription());
            row.put("timestamp", a.getTimestamp());
            return row;
        }).toList());
        return out;
    }

    // Contact details the user may change themselves. The sign-in name, email and
    // role are not editable here — those go through an administrator.
    @Transactional
    public Map<String, Object> update(String username, UpdateRequest req) {
        UserAccount account = find(username);
        // Same rules as sign-up (SignupRules), so a profile edit can't store e.g. a phone number as a name.
        String fullName = SignupRules.tidyName(req.fullName() == null ? "" : req.fullName());
        String nameProblem = SignupRules.problemWithFullName(fullName);
        if (nameProblem != null) throw bad(nameProblem);
        String rawPhone = clean(req.phone(), 20);
        String phone = rawPhone == null ? null : SignupRules.tidyPhone(rawPhone);
        String phoneProblem = SignupRules.problemWithPhone(phone);
        if (phoneProblem != null) throw bad(phoneProblem);
        String address = clean(req.addressLine(), 200);
        String city = clean(req.city(), 80);

        account.setFullName(fullName);
        account.setPhone(phone);
        account.setAddressLine(address);
        account.setCity(city);
        userAccountRepository.save(account);

        // A customer's CRM profile carries the same name and phone: keep them in step.
        if ("CUSTOMER".equals(account.getRole())) {
            customerProfileService.findForUser(username).ifPresent(p -> {
                p.setName(fullName);
                if (phone != null) p.setContactNumber(phone);
                customerProfileRepository.save(p);
            });
        }
        auditLogService.logAction("PROFILE_UPDATED", username + " updated their contact details");
        return view(username);
    }

    // --- sections ---------------------------------------------------------------------

    private Map<String, Object> accountView(UserAccount a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", a.getUsername());
        m.put("fullName", a.getFullName());
        m.put("email", a.getEmail());
        m.put("phone", a.getPhone());
        m.put("addressLine", a.getAddressLine());
        m.put("city", a.getCity());
        m.put("role", a.getRole());
        m.put("active", a.isAccountEnabled());
        m.put("createdAt", a.getCreatedAt());
        m.put("lastLoginAt", a.getLastLoginAt());
        m.put("passwordChangedAt", a.getPasswordChangedAt());
        return m;
    }

    private Map<String, Object> customerView(UserAccount account) {
        String username = account.getUsername();
        Optional<CustomerProfile> profile = customerProfileService.findForUser(username);
        List<CustomerInvoice> invoices = invoiceRepository.findByCustomerUsernameOrderByIssuedAtDesc(username);
        List<InvoicePayment> payments = paymentRepository.findByInvoiceCustomerUsernameOrderByPaidAtDesc(username);
        List<ServiceBooking> bookings = bookingRepository.findByCustomerUsernameOrderByPreferredDateDesc(username);
        List<FuelSale> fuel = fuelSaleService.mySales(username).stream().filter(s -> !s.isVoided()).toList();

        BigDecimal paid = payments.stream().filter(p -> !InvoicePayment.LOYALTY_POINTS.equals(p.getMethod()))
                .map(InvoicePayment::getAmount).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal outstanding = invoices.stream().filter(i -> !CustomerInvoice.PAID.equals(i.getStatus()))
                .map(CustomerInvoice::getBalanceDue).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal fuelSpend = fuel.stream().filter(s -> s.getTotalCost() != null).map(FuelSale::getTotalCost).reduce(Money.ZERO, BigDecimal::add);
        List<ServiceBooking> finished = bookings.stream().filter(b -> Set.of(ServiceBooking.COMPLETED, ServiceBooking.PAID).contains(b.getStatus())).toList();

        // Every vehicle seen on the profile or on a booking, with its last visit.
        Map<String, Map<String, Object>> vehicles = new LinkedHashMap<>();
        profile.map(CustomerProfile::getVehicleRegNo).ifPresent(v -> vehicles.put(v.toUpperCase(), vehicle(v, true)));
        for (ServiceBooking b : bookings) {
            Map<String, Object> v = vehicles.computeIfAbsent(b.getVehicleRegNo().toUpperCase(), k -> vehicle(b.getVehicleRegNo(), false));
            v.put("visits", (int) v.get("visits") + 1);
            if (v.get("lastService") == null && finished.contains(b)) {
                v.put("lastService", b.getPreferredDate());
                v.put("lastServiceName", b.getServicePackage());
            }
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hasProfile", profile.isPresent());
        m.put("memberSince", profile.map(CustomerProfile::getRegisteredAt).orElse(account.getCreatedAt()));
        m.put("contactNumber", profile.map(CustomerProfile::getContactNumber).orElse(null));
        m.put("membershipTier", profile.map(CustomerProfile::getMembershipTier).orElse(null));
        m.put("loyaltyPoints", profile.map(CustomerProfile::getLoyaltyPoints).orElse(0));
        m.put("lifetimePoints", profile.map(CustomerProfile::getLifetimePoints).orElse(0));
        m.put("nextTier", profile.map(CustomerProfile::getNextTier).orElse(null));
        m.put("pointsToNextTier", profile.map(CustomerProfile::getPointsToNextTier).orElse(null));
        m.put("totalPaid", paid);
        m.put("outstanding", outstanding);
        m.put("unpaidInvoices", invoices.stream().filter(i -> !CustomerInvoice.PAID.equals(i.getStatus())).count());
        m.put("servicesCompleted", finished.size());
        m.put("upcomingBookings", bookings.stream().filter(b -> Set.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED).contains(b.getStatus())).count());
        m.put("fuelPurchases", fuel.size());
        m.put("fuelSpend", fuelSpend);
        m.put("vehicles", new ArrayList<>(vehicles.values()));
        m.put("payments", payments.stream().limit(HISTORY_LIMIT).map(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("paymentId", p.getPaymentId());
            row.put("receiptNumber", p.getReceiptNumber());
            row.put("paidAt", p.getPaidAt());
            row.put("invoiceId", p.getInvoice().getInvoiceId());
            row.put("invoiceNumber", p.getInvoice().getInvoiceNumber());
            row.put("description", p.getInvoice().getDescription());
            row.put("method", p.getMethodLabel());
            row.put("amount", p.getAmount());
            return row;
        }).toList());
        return m;
    }

    private static Map<String, Object> vehicle(String regNo, boolean primary) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("regNo", regNo.toUpperCase());
        v.put("primary", primary);
        v.put("visits", 0);
        v.put("lastService", null);
        v.put("lastServiceName", null);
        return v;
    }

    private Map<String, Object> staffView(UserAccount account) {
        String username = account.getUsername();
        LocalDate today = LocalDate.now();
        Map<String, Object> m = new LinkedHashMap<>();

        // Pay (payslips are filed under the sign-in name).
        List<TechnicianSalary> salaries = salaryRepository.findByTechnicianNameOrderBySalaryIdDesc(username);
        m.put("payslipCount", salaries.size());
        m.put("totalPaid", salaries.stream().map(s -> money(s.getTotalSalary())).reduce(Money.ZERO, BigDecimal::add));
        m.put("payslips", salaries.stream().limit(6).map(s -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("salaryId", s.getSalaryId());
            row.put("month", s.getMonth());
            row.put("paymentDate", s.getPaymentDate());
            row.put("hoursWorked", s.getHoursWorked());
            row.put("totalSalary", money(s.getTotalSalary()));
            return row;
        }).toList());

        // Roster: what is coming up, and this month's attendance.
        List<StaffShift> upcoming = shiftRepository.findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(username, today, today.plusDays(UPCOMING_SHIFT_DAYS))
                .stream().filter(s -> !Set.of(StaffShift.CANCELLED, StaffShift.ABSENT).contains(s.getStatus())).toList();
        m.put("upcomingShifts", upcoming.stream().limit(8).map(s -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("shiftDate", s.getShiftDate());
            row.put("shiftType", s.getShiftType());
            row.put("assignment", s.getAssignment());
            row.put("status", s.getStatus());
            return row;
        }).toList());
        List<StaffShift> thisMonth = shiftRepository.findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(username, today.withDayOfMonth(1), today);
        m.put("shiftsThisMonth", thisMonth.stream().filter(s -> s.getClockInAt() != null).count());
        m.put("lateThisMonth", thisMonth.stream().filter(s -> s.getLateMinutes() != null && s.getLateMinutes() > 0).count());

        // Workshop jobs, for technicians.
        if ("TECHNICIAN".equals(account.getRole())) {
            List<ServiceBooking> jobs = bookingRepository.findByAssignedTechnicianUsernameOrderByPreferredDateAsc(username);
            m.put("activeJobs", jobs.stream().filter(ServiceBooking::isActive).count());
            m.put("completedJobs", jobs.stream().filter(b -> Set.of(ServiceBooking.COMPLETED, ServiceBooking.PAID).contains(b.getStatus())).count());
        }
        return m;
    }

    private Map<String, Object> supplierView(UserAccount account) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (account.getSupplierId() == null) return m;
        supplierRepository.findById(account.getSupplierId()).ifPresent(s -> {
            m.put("companyName", s.getCompanyName());
            m.put("supplierCode", s.getSupplierCode());
            m.put("categories", new TreeSet<>(s.getCategories()));
            m.put("status", s.getStatus());
            m.put("contactPerson", s.getContactPerson());
            m.put("phone", s.getPhone());
            m.put("email", s.getEmail());
            m.put("address", s.getAddress());
            m.put("paymentTermsDays", s.getPaymentTermsDays());
        });
        return m;
    }

    // --- helpers ----------------------------------------------------------------------

    private UserAccount find(String username) {
        return userAccountRepository.findByUsername(username == null ? "" : username.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such user."));
    }

    private static String clean(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim().replaceAll("\\s+", " ");
        if (v.length() > max) throw bad("That's too long — keep it under " + max + " characters.");
        return v;
    }

    private static BigDecimal money(Double v) {
        return BigDecimal.valueOf(v == null ? 0.0 : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
