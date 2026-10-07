package com.lankaautocare.api.service;

import com.lankaautocare.api.security.SignupRules;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.ComplaintRepository;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.LoyaltyTransactionRepository;
import com.lankaautocare.api.repository.ServiceBookingRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class CustomerProfileService {

    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ()-]{9,20}$");
    private static final List<String> BILLED_STATUSES = List.of("COMPLETED", "PAID");

    @Autowired
    private CustomerProfileRepository customerProfileRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private ServiceBookingRepository serviceBookingRepository;

    @Autowired
    private ComplaintRepository complaintRepository;

    @Autowired
    private LoyaltyTransactionRepository loyaltyTransactionRepository;

    @Autowired
    private AuditLogService auditLogService;

    // --- CRO: register / edit customers ------------------------------------

    public CustomerProfile registerCustomer(CustomerProfile customer) {
        String email = validEmail(customer.getEmail());
        if (customerProfileRepository.findFirstByEmailIgnoreCase(email).isPresent()) {
            throw new IllegalArgumentException("A customer with this email already exists.");
        }

        CustomerProfile profile = new CustomerProfile();
        profile.setName(validName(customer.getName()));
        profile.setEmail(email);
        profile.setVehicleRegNo(uniqueVehicle(customer.getVehicleRegNo(), null));
        profile.setContactNumber(validPhone(customer.getContactNumber()));

        // If this customer already has a web login, link it so their tickets,
        // bookings and points all land on this profile.
        userAccountRepository.findFirstByEmailIgnoreCase(email)
                .filter(u -> "CUSTOMER".equals(u.getRole()))
                .filter(u -> customerProfileRepository.findFirstByUsername(u.getUsername()).isEmpty())
                .ifPresent(u -> profile.setUsername(u.getUsername()));

        CustomerProfile saved = customerProfileRepository.save(profile);
        auditLogService.logAction("CUSTOMER_REGISTERED", "Registered customer " + saved.getName() + " (" + saved.getVehicleRegNo() + ")");
        return saved;
    }

    public CustomerProfile updateCustomer(Long id, CustomerProfile changes) {
        CustomerProfile profile = customerProfileRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Customer not found."));

        if (changes.getName() != null) profile.setName(validName(changes.getName()));
        if (changes.getContactNumber() != null) profile.setContactNumber(validPhone(changes.getContactNumber()));
        if (changes.getVehicleRegNo() != null) profile.setVehicleRegNo(uniqueVehicle(changes.getVehicleRegNo(), profile.getCustomerID()));
        if (changes.getEmail() != null) {
            String email = validEmail(changes.getEmail());
            Optional<CustomerProfile> clash = customerProfileRepository.findFirstByEmailIgnoreCase(email);
            if (clash.isPresent() && !clash.get().getCustomerID().equals(id)) {
                throw new IllegalArgumentException("Another customer already uses this email.");
            }
            profile.setEmail(email);
        }

        CustomerProfile saved = customerProfileRepository.save(profile);
        auditLogService.logAction("CUSTOMER_UPDATED", "Updated customer profile #" + id + " (" + saved.getName() + ")");
        return saved;
    }

    public List<CustomerProfile> getAllCustomers() {
        return customerProfileRepository.findAll();
    }

    // --- Customer self-service ----------------------------------------------

    // The profile that belongs to a signed-in customer. Profiles the CRO created
    // before the customer signed up are matched on email and linked on first use.
    @Transactional
    public Optional<CustomerProfile> findForUser(String username) {
        Optional<CustomerProfile> linked = customerProfileRepository.findFirstByUsername(username);
        if (linked.isPresent()) return linked;

        Optional<UserAccount> account = userAccountRepository.findByUsername(username);
        if (account.isEmpty()) return Optional.empty();

        Optional<CustomerProfile> byEmail = customerProfileRepository.findFirstByEmailIgnoreCase(account.get().getEmail());
        byEmail.filter(p -> p.getUsername() == null).ifPresent(p -> {
            p.setUsername(username);
            customerProfileRepository.save(p);
        });
        return byEmail.filter(p -> username.equals(p.getUsername()));
    }

    @Transactional
    public CustomerProfile createOwnProfile(String username, String vehicleRegNo, String contactNumber) {
        if (findForUser(username).isPresent()) {
            throw new IllegalArgumentException("Your customer profile already exists.");
        }
        UserAccount account = userAccountRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("Account not found."));
        if (customerProfileRepository.findFirstByEmailIgnoreCase(account.getEmail()).isPresent()) {
            throw new IllegalArgumentException("A customer profile with your email is linked to another account. Please contact the Customer Relations desk.");
        }

        CustomerProfile profile = new CustomerProfile();
        profile.setName(account.getFullName());
        profile.setEmail(account.getEmail().toLowerCase());
        profile.setUsername(username);
        profile.setVehicleRegNo(uniqueVehicle(vehicleRegNo, null));
        profile.setContactNumber(validPhone(contactNumber));

        CustomerProfile saved = customerProfileRepository.save(profile);
        auditLogService.logAction("CUSTOMER_REGISTERED", "Customer " + username + " completed their profile (" + saved.getVehicleRegNo() + ")");
        return saved;
    }

    public CustomerProfile updateOwnProfile(String username, CustomerProfile changes) {
        CustomerProfile profile = findForUser(username)
                .orElseThrow(() -> new IllegalArgumentException("Complete your customer profile first."));

        if (changes.getName() != null) profile.setName(validName(changes.getName()));
        if (changes.getContactNumber() != null) profile.setContactNumber(validPhone(changes.getContactNumber()));
        if (changes.getVehicleRegNo() != null) profile.setVehicleRegNo(uniqueVehicle(changes.getVehicleRegNo(), profile.getCustomerID()));
        // Email stays tied to the login and is changed through the account, not here.

        return customerProfileRepository.save(profile);
    }

    // --- Service history (CRM 360° view) --------------------------------------

    public Map<String, Object> getHistory(Long customerId) {
        CustomerProfile profile = customerProfileRepository.findById(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Customer not found."));

        List<ServiceBooking> bookings = serviceBookingRepository
                .findByCustomerUsernameOrVehicleRegNoIgnoreCaseOrderByPreferredDateDesc(profile.getUsername(), profile.getVehicleRegNo());
        double totalSpent = bookings.stream()
                .filter(b -> BILLED_STATUSES.contains(b.getStatus()))
                .mapToDouble(b -> b.getNetTotal() == null ? 0.0 : b.getNetTotal())
                .sum();

        Map<String, Object> history = new LinkedHashMap<>();
        history.put("profile", profile);
        history.put("bookings", bookings);
        history.put("complaints", complaintRepository.findByCustomerCustomerIDOrderByDateReportedDesc(customerId));
        history.put("loyaltyTransactions", loyaltyTransactionRepository.findByCustomerCustomerIDOrderByCreatedAtDesc(customerId));
        history.put("completedServices", bookings.stream().filter(b -> BILLED_STATUSES.contains(b.getStatus())).count());
        history.put("totalSpent", Math.round(totalSpent * 100.0) / 100.0);
        return history;
    }

    // --- validation helpers ------------------------------------------------------

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required.");
        return value.trim();
    }

    // Same name and email rules as sign-up (SignupRules).
    private static String validName(String name) {
        String value = SignupRules.tidyName(required(name, "Name"));
        String problem = SignupRules.problemWithFullName(value);
        if (problem != null) throw new IllegalArgumentException(problem);
        return value;
    }

    private static String validEmail(String email) {
        String value = SignupRules.tidyEmail(required(email, "Email"));
        String problem = SignupRules.problemWithEmail(value);
        if (problem != null) throw new IllegalArgumentException(problem);
        return value;
    }

    private static String validPhone(String phone) {
        String value = required(phone, "Contact number");
        if (!PHONE.matcher(value).matches()) {
            throw new IllegalArgumentException("Enter a valid contact number (e.g. +94 77 123 4567).");
        }
        return value;
    }

    // Vehicle numbers are stored upper-case with single spaces so "cab 1234" and
    // "CAB  1234" are treated as the same car.
    private String uniqueVehicle(String regNo, Long ownerId) {
        String value = required(regNo, "Vehicle registration").toUpperCase().replaceAll("\\s+", " ");
        if (value.length() > 20) throw new IllegalArgumentException("Vehicle registration is too long.");
        if (!value.matches("[A-Z0-9 -]{3,20}")) throw new IllegalArgumentException("Vehicle registration can only use letters, numbers, spaces and dashes (e.g. CAB-1234).");
        Optional<CustomerProfile> clash = customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(value);
        if (clash.isPresent() && !clash.get().getCustomerID().equals(ownerId)) {
            throw new IllegalArgumentException("This vehicle is already registered to another customer.");
        }
        return value;
    }
}
