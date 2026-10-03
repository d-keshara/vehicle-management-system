package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.FuelPass;
import com.lankaautocare.api.repository.FuelPassRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

// Fuel pass & weekly quota: issue a QR pass per vehicle, look a pass up when it
// is scanned at the pump, and make sure a sale stays within what is left of the
// vehicle's quota for the week. The used amount is always worked out from the
// recorded sales, so voiding a sale gives the litres back automatically.
@Service
public class FuelPassService {

    // No look-alike characters (0/O, 1/I), so a code can also be typed by hand.
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private FuelPassRepository passRepository;
    @Autowired private FuelSaleRepository fuelSaleRepository;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private AuditLogService auditLogService;

    // Litres per week by vehicle category. Defaults follow the quotas announced when
    // Sri Lanka's fuel QR system was reintroduced in March 2026; change them in
    // application.properties when the official figures change.
    @Value("#{${autocare.fuelpass.quota:{MOTORCYCLE:5,THREE_WHEELER:15,QUADRICYCLE:5,CAR:15,VAN:40,BUS:60,LORRY:200,LAND_VEHICLE:25,SPECIAL_PURPOSE:40}}}")
    private Map<String, Integer> weeklyQuota;

    public record IssueRequest(String vehicleRegNo, String vehicleCategory, String ownerName) {}

    public Map<String, Object> settings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("qrPrefix", FuelPass.QR_PREFIX);
        out.put("weeklyQuota", new TreeMap<>(weeklyQuota));
        out.put("weekStart", weekStart().toLocalDate().toString());
        out.put("resetsAt", weekStart().plusWeeks(1));
        return out;
    }

    // --- At the pump --------------------------------------------------------------------

    // What a scan shows the attendant. Accepts the QR text, the bare code, or (when the
    // camera can't be used) the vehicle number.
    public Map<String, Object> lookup(String scanned) {
        return view(resolve(scanned));
    }

    // Called for a fuel sale on our own pass (see LocalPassQuotaProvider): returns the
    // pass to record against it, or throws when the sale isn't allowed.
    public FuelPass authorise(String scanned, double litres) {
        FuelPass found = resolve(scanned);
        FuelPass pass = passRepository.lockById(found.getPassId()).orElse(found);
        if (!FuelPass.ACTIVE.equals(pass.getStatus())) throw bad("The fuel pass for " + pass.getVehicleRegNo() + " is suspended.");
        double remaining = quotaOf(pass) - usedThisWeek(pass);
        if (litres > remaining + 0.0001) {
            throw bad(pass.getVehicleRegNo() + " has only " + trimmed(Math.max(0, remaining)) + " L left of this week's "
                    + quotaOf(pass) + " L quota.");
        }
        return pass;
    }

    // --- Issuing ------------------------------------------------------------------------

    @Transactional
    public Map<String, Object> issue(IssueRequest req) {
        return view(create(req.vehicleRegNo(), req.vehicleCategory(), req.ownerName(), null));
    }

    // A customer's own passes (one per vehicle on their account).
    public List<Map<String, Object>> mine(String username) {
        return passRepository.findByCustomerUsernameOrderByPassIdAsc(username).stream().map(this::view).toList();
    }

    // A customer gets a pass for the vehicle on their profile.
    @Transactional
    public Map<String, Object> issueMine(String username, String vehicleCategory) {
        CustomerProfile profile = customerProfileService.findForUser(username)
                .orElseThrow(() -> bad("Add your vehicle to your profile first, then get its fuel pass."));
        return view(create(profile.getVehicleRegNo(), vehicleCategory, profile.getName(), username));
    }

    public List<Map<String, Object>> all() {
        return passRepository.findAllByOrderByPassIdDesc().stream().map(this::view).toList();
    }

    @Transactional
    public Map<String, Object> setStatus(Long passId, boolean active) {
        FuelPass pass = passRepository.findById(passId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Fuel pass not found."));
        pass.setStatus(active ? FuelPass.ACTIVE : FuelPass.SUSPENDED);
        passRepository.save(pass);
        auditLogService.logAction(active ? "FUEL_PASS_REACTIVATED" : "FUEL_PASS_SUSPENDED", "Fuel pass for " + pass.getVehicleRegNo() + " by " + currentUser());
        return view(pass);
    }

    // --- helpers ------------------------------------------------------------------------

    private FuelPass create(String vehicleRegNo, String vehicleCategory, String ownerName, String customerUsername) {
        String vehicle = vehicleRegNo == null ? "" : vehicleRegNo.trim().toUpperCase().replaceAll("\\s+", " ");
        if (!vehicle.matches("[A-Z0-9 -]{3,15}")) throw bad("Enter a valid vehicle number (e.g. CAB-4521).");
        String category = vehicleCategory == null ? "" : vehicleCategory.trim().toUpperCase();
        if (!weeklyQuota.containsKey(category)) throw bad("Choose the vehicle category.");
        if (passRepository.findByVehicleRegNoIgnoreCase(vehicle).isPresent()) throw bad(vehicle + " already has a fuel pass.");

        FuelPass pass = new FuelPass();
        pass.setCode(newCode());
        pass.setVehicleRegNo(vehicle);
        pass.setVehicleCategory(category);
        pass.setOwnerName(ownerName == null || ownerName.isBlank() ? null : ownerName.trim());
        pass.setCustomerUsername(customerUsername);
        pass.setIssuedBy(currentUser());
        FuelPass saved = passRepository.save(pass);
        auditLogService.logAction("FUEL_PASS_ISSUED", "Fuel pass issued for " + vehicle + " (" + category + ", " + weeklyQuota.get(category) + " L/week) by " + currentUser());
        return saved;
    }

    private FuelPass resolve(String scanned) {
        String text = scanned == null ? "" : scanned.trim();
        if (text.isEmpty()) throw bad("Scan a fuel pass QR code.");
        String code = (text.toUpperCase().startsWith(FuelPass.QR_PREFIX) ? text.substring(FuelPass.QR_PREFIX.length()) : text).trim().toUpperCase();
        return passRepository.findByCode(code)
                .or(() -> passRepository.findByVehicleRegNoIgnoreCase(code))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "That QR code isn't a fuel pass registered here. Ask the driver to register the vehicle for a fuel pass."));
    }

    private Map<String, Object> view(FuelPass pass) {
        int quota = quotaOf(pass);
        double used = usedThisWeek(pass);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("passId", pass.getPassId());
        m.put("code", pass.getCode());
        m.put("qrText", pass.getQrText());
        m.put("vehicleRegNo", pass.getVehicleRegNo());
        m.put("vehicleCategory", pass.getVehicleCategory());
        m.put("ownerName", pass.getOwnerName());
        m.put("customerUsername", pass.getCustomerUsername());
        m.put("status", pass.getStatus());
        m.put("weeklyQuota", quota);
        m.put("usedThisWeek", round(used));
        m.put("remaining", round(Math.max(0, quota - used)));
        m.put("resetsAt", weekStart().plusWeeks(1));
        m.put("issuedAt", pass.getIssuedAt());
        return m;
    }

    private int quotaOf(FuelPass pass) {
        return weeklyQuota.getOrDefault(pass.getVehicleCategory(), 0);
    }

    private double usedThisWeek(FuelPass pass) {
        Double used = fuelSaleRepository.sumLitersForPassSince(pass.getPassId(), weekStart());
        return used == null ? 0 : used;
    }

    // The quota week runs Monday 00:00 to Sunday midnight.
    static LocalDateTime weekStart() {
        return LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay();
    }

    private String newCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            if (passRepository.findByCode(sb.toString()).isEmpty()) return sb.toString();
        }
        throw new IllegalStateException("Couldn't generate a unique fuel pass code.");
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String trimmed(double v) {
        return round(v) == Math.rint(v) ? String.valueOf((long) Math.rint(v)) : String.valueOf(round(v));
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
