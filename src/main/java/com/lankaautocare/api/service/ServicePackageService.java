package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ServicePackage;
import com.lankaautocare.api.repository.ServicePackageRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

// Bookable service packages (proposal: "Manage service packages — create, modify
// or remove packages, including pricing and descriptions").
@Service
public class ServicePackageService {

    @Autowired private ServicePackageRepository packageRepository;
    @Autowired private AuditLogService auditLogService;

    public List<ServicePackage> active() {
        return packageRepository.findByActiveTrueOrderByPriceAsc();
    }

    public List<ServicePackage> all() {
        return packageRepository.findAllByOrderByActiveDescNameAsc();
    }

    public ServicePackage get(Long id) {
        return packageRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Service package not found."));
    }

    public ServicePackage create(ServicePackage input) {
        ServicePackage p = new ServicePackage();
        apply(p, input);
        ServicePackage saved = packageRepository.save(p);
        auditLogService.logAction("PACKAGE_CREATED", describe(saved));
        return saved;
    }

    public ServicePackage update(Long id, ServicePackage input) {
        ServicePackage p = get(id);
        String before = describe(p);
        apply(p, input);
        ServicePackage saved = packageRepository.save(p);
        auditLogService.logAction("PACKAGE_UPDATED", before + " -> " + describe(saved));
        return saved;
    }

    // Packages are retired rather than deleted so past bookings keep their reference.
    public ServicePackage setActive(Long id, boolean active) {
        ServicePackage p = get(id);
        p.setActive(active);
        ServicePackage saved = packageRepository.save(p);
        auditLogService.logAction(active ? "PACKAGE_ACTIVATED" : "PACKAGE_RETIRED", p.getName());
        return saved;
    }

    // First run: the packages that used to be hard-coded in the booking forms.
    @EventListener(ApplicationReadyEvent.class)
    public void seedDefaults() {
        if (packageRepository.count() > 0) return;
        seed("Basic Mileage Service", "Oil top-up, fluid levels, tyre pressure and a 25-point safety inspection.", 4500.0, 60);
        seed("Synthetic Oil & Filter Replacement", "Fully synthetic engine oil and a new oil filter.", 6500.0, 60);
        seed("Hybrid Battery Health Check", "Diagnostic scan and capacity test of the hybrid battery pack.", 7500.0, 60);
        seed("Brake Pad & Rotor Servicing", "Inspect, clean and replace brake pads; skim or replace rotors as needed.", 9500.0, 90);
        seed("Full Engine Diagnostic & Tuning", "Computer diagnostic, spark plugs, filters and engine tune-up.", 12000.0, 120);
    }

    private void seed(String name, String description, Double price, int minutes) {
        ServicePackage p = new ServicePackage();
        p.setName(name);
        p.setDescription(description);
        p.setPrice(price);
        p.setDurationMinutes(minutes);
        packageRepository.save(p);
    }

    private void apply(ServicePackage p, ServicePackage input) {
        String name = input.getName() == null ? "" : input.getName().trim();
        if (name.length() < 3 || name.length() > 100) throw new IllegalArgumentException("Package name must be 3–100 characters.");
        Optional<ServicePackage> clash = packageRepository.findFirstByNameIgnoreCase(name);
        if (clash.isPresent() && !clash.get().getPackageId().equals(p.getPackageId())) {
            throw new IllegalArgumentException("A package called \"" + name + "\" already exists.");
        }
        if (input.getPrice() == null || input.getPrice() <= 0 || input.getPrice() > 1_000_000) {
            throw new IllegalArgumentException("Price must be between Rs. 1 and Rs. 1,000,000.");
        }
        Integer minutes = input.getDurationMinutes();
        if (minutes == null || minutes < 15 || minutes > 480 || minutes % 15 != 0) {
            throw new IllegalArgumentException("Duration must be 15 minutes to 8 hours, in 15-minute steps.");
        }
        String description = input.getDescription() == null ? null : input.getDescription().trim();
        if (description != null && description.length() > 500) throw new IllegalArgumentException("Description is too long (500 characters max).");

        p.setName(name);
        p.setDescription(description == null || description.isEmpty() ? null : description);
        p.setPrice(Math.round(input.getPrice() * 100) / 100.0);
        p.setDurationMinutes(minutes);
    }

    private static String describe(ServicePackage p) {
        return p.getName() + " (Rs." + p.getPrice() + ", " + p.getDurationMinutes() + " min)";
    }
}
