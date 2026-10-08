package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.FuelPassRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.util.*;

// Fuel rewards card: issue a QR card per vehicle and look it up when it is scanned
// at the pump, so the litres bought earn loyalty points for the card's owner.
// The card carries no fuel quota — that is the government's National Fuel Pass.
@Service
public class FuelPassService {

    private static final Logger log = LoggerFactory.getLogger(FuelPassService.class);

    // No look-alike characters (0/O, 1/I), so a code can also be typed by hand.
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private FuelPassRepository passRepository;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private LoyaltySettingsService loyaltySettingsService;
    @Autowired private AuditLogService auditLogService;
    @Autowired private JdbcTemplate jdbcTemplate;

    public record IssueRequest(String vehicleRegNo, String ownerName) {}

    // The card used to carry a weekly quota by vehicle category. Hibernate's schema
    // update never drops a column, and the old NOT NULL column would refuse new cards.
    @EventListener(ApplicationReadyEvent.class)
    void dropQuotaCategoryColumn() {
        try {
            Integer found = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                            + "AND table_name = 'fuel_pass' AND column_name = 'vehicle_category'", Integer.class);
            if (found != null && found > 0) {
                jdbcTemplate.execute("ALTER TABLE fuel_pass DROP COLUMN vehicle_category");
                log.info("Removed the old fuel quota category column from fuel_pass.");
            }
        } catch (RuntimeException e) {
            log.warn("Couldn't remove fuel_pass.vehicle_category: {}", e.getMessage());
        }
    }

    public Map<String, Object> settings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("qrPrefix", FuelPass.QR_PREFIX);
        out.put("pointsPerLitre", loyaltySettingsService.get().getFuelPointsPerLitre());
        return out;
    }

    // --- At the pump --------------------------------------------------------------------

    // What a scan shows the attendant. Accepts the QR text, the bare code, or (when the
    // camera can't be used) the vehicle number.
    public Map<String, Object> lookup(String scanned) {
        return view(resolve(scanned));
    }

    // The card to record a sale against. A suspended card is refused so the attendant
    // clears it; the sale itself can still go ahead without a card.
    public FuelPass forSale(String scanned) {
        FuelPass pass = resolve(scanned);
        if (!FuelPass.ACTIVE.equals(pass.getStatus()))
            throw bad("The rewards card for " + pass.getVehicleRegNo() + " is suspended. Clear it to sell without points.");
        return pass;
    }

    // Who earns the points: the customer account the card was issued to, or else the
    // customer whose profile has this vehicle.
    public Optional<CustomerProfile> customerFor(FuelPass pass) {
        Optional<CustomerProfile> profile = Optional.empty();
        if (pass.getCustomerUsername() != null) profile = customerProfileService.findForUser(pass.getCustomerUsername());
        if (profile.isEmpty()) profile = customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(pass.getVehicleRegNo());
        return profile;
    }

    // --- Issuing ------------------------------------------------------------------------

    @Transactional
    public Map<String, Object> issue(IssueRequest req) {
        return view(create(req.vehicleRegNo(), req.ownerName(), null));
    }

    // A customer's own cards (one per vehicle on their account).
    public List<Map<String, Object>> mine(String username) {
        return passRepository.findByCustomerUsernameOrderByPassIdAsc(username).stream().map(this::view).toList();
    }

    // A customer gets a card for the vehicle on their profile.
    @Transactional
    public Map<String, Object> issueMine(String username) {
        CustomerProfile profile = customerProfileService.findForUser(username)
                .orElseThrow(() -> bad("Add your vehicle to your profile first, then get its rewards card."));
        return view(create(profile.getVehicleRegNo(), profile.getName(), username));
    }

    public List<Map<String, Object>> all() {
        return passRepository.findAllByOrderByPassIdDesc().stream().map(this::view).toList();
    }

    @Transactional
    public Map<String, Object> setStatus(Long passId, boolean active) {
        FuelPass pass = passRepository.findById(passId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rewards card not found."));
        pass.setStatus(active ? FuelPass.ACTIVE : FuelPass.SUSPENDED);
        passRepository.save(pass);
        auditLogService.logAction(active ? "FUEL_PASS_REACTIVATED" : "FUEL_PASS_SUSPENDED", "Fuel rewards card for " + pass.getVehicleRegNo() + " by " + currentUser());
        return view(pass);
    }

    // --- helpers ------------------------------------------------------------------------

    private FuelPass create(String vehicleRegNo, String ownerName, String customerUsername) {
        String vehicle = vehicleRegNo == null ? "" : vehicleRegNo.trim().toUpperCase().replaceAll("\\s+", " ");
        if (!vehicle.matches("[A-Z0-9 -]{3,15}")) throw bad("Enter a valid vehicle number (e.g. CAB-4521).");
        if (passRepository.findByVehicleRegNoIgnoreCase(vehicle).isPresent()) throw bad(vehicle + " already has a rewards card.");

        FuelPass pass = new FuelPass();
        pass.setCode(newCode());
        pass.setVehicleRegNo(vehicle);
        pass.setOwnerName(ownerName == null || ownerName.isBlank() ? null : ownerName.trim());
        pass.setCustomerUsername(customerUsername);
        pass.setIssuedBy(currentUser());
        FuelPass saved = passRepository.save(pass);
        auditLogService.logAction("FUEL_PASS_ISSUED", "Fuel rewards card issued for " + vehicle + " by " + currentUser());
        return saved;
    }

    private FuelPass resolve(String scanned) {
        String text = scanned == null ? "" : scanned.trim();
        if (text.isEmpty()) throw bad("Scan a rewards card QR code.");
        String code = (text.toUpperCase().startsWith(FuelPass.QR_PREFIX) ? text.substring(FuelPass.QR_PREFIX.length()) : text).trim().toUpperCase();
        return passRepository.findByCode(code)
                .or(() -> passRepository.findByVehicleRegNoIgnoreCase(code))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "That QR code isn't a rewards card registered here. The sale can go ahead without it."));
    }

    private Map<String, Object> view(FuelPass pass) {
        Optional<CustomerProfile> customer = customerFor(pass);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("passId", pass.getPassId());
        m.put("code", pass.getCode());
        m.put("qrText", pass.getQrText());
        m.put("vehicleRegNo", pass.getVehicleRegNo());
        m.put("ownerName", pass.getOwnerName());
        m.put("customerUsername", pass.getCustomerUsername());
        m.put("status", pass.getStatus());
        // Points go to a customer account; a card with none still records the vehicle.
        m.put("earnsPoints", customer.isPresent());
        m.put("customerName", customer.map(CustomerProfile::getName).orElse(null));
        m.put("membershipTier", customer.map(CustomerProfile::getMembershipTier).orElse(null));
        m.put("issuedAt", pass.getIssuedAt());
        return m;
    }

    private String newCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            if (passRepository.findByCode(sb.toString()).isEmpty()) return sb.toString();
        }
        throw new IllegalStateException("Couldn't generate a unique rewards card code.");
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
