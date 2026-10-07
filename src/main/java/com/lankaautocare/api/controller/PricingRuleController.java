package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.PricingRule;
import com.lankaautocare.api.repository.PricingRuleRepository;
import com.lankaautocare.api.service.AuditLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/pricing-rules")
public class PricingRuleController {

    @Autowired
    private PricingRuleRepository pricingRuleRepository;

    @Autowired
    private AuditLogService auditLogService;

    // Active discounts are added together on every job and POS bill; at 100% or more a
    // bill would be free or negative.
    private static final double MAX_TOTAL_DISCOUNT = 100;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SERVICE_CENTER_MANAGER', 'INVENTORY_MANAGER')")
    public ResponseEntity<List<PricingRule>> getAllRules() {
        return ResponseEntity.ok(pricingRuleRepository.findAll());
    }

    @GetMapping("/active")
    public ResponseEntity<List<PricingRule>> getActiveRules() {
        return ResponseEntity.ok(pricingRuleRepository.findByIsActiveTrue());
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> addRule(@RequestBody PricingRule rule) {
        String name = rule.getRuleName() == null ? "" : rule.getRuleName().trim().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 60) return ResponseEntity.badRequest().body("Give the rule a name (2 to 60 characters).");
        String type = rule.getRuleType() == null ? "" : rule.getRuleType().trim().toUpperCase();
        if (!type.equals("TAX") && !type.equals("DISCOUNT")) return ResponseEntity.badRequest().body("Rule type must be TAX or DISCOUNT.");
        Double pct = rule.getPercentage();
        if (pct == null || !Double.isFinite(pct) || pct <= 0 || pct > 100) return ResponseEntity.badRequest().body("The rate must be more than 0% and at most 100%.");
        if (pricingRuleRepository.findAll().stream().anyMatch(r -> r.getRuleName().equalsIgnoreCase(name)))
            return ResponseEntity.badRequest().body("A rule called \"" + name + "\" already exists.");
        if (type.equals("DISCOUNT") && activeDiscountTotal() + pct >= MAX_TOTAL_DISCOUNT)
            return ResponseEntity.badRequest().body("Active discounts would add up to " + (activeDiscountTotal() + pct) + "% - bills would be free or negative.");

        PricingRule saved = new PricingRule();   // never an id from the request (that overwrote an existing rule)
        saved.setRuleName(name);
        saved.setRuleType(type);
        saved.setPercentage(Math.round(pct * 100.0) / 100.0);
        saved.setIsActive(true);                  // live on new bills straight away, as the dashboard says
        saved = pricingRuleRepository.save(saved);
        auditLogService.logAction("PRICING_RULE_ADDED", String.format("%s %s %.2f%% added and active", type, name, saved.getPercentage()));
        return ResponseEntity.ok(saved);
    }

    private double activeDiscountTotal() {
        return pricingRuleRepository.findByIsActiveTrue().stream()
                .filter(r -> "DISCOUNT".equalsIgnoreCase(r.getRuleType()))
                .mapToDouble(PricingRule::getPercentage).sum();
    }

    @PutMapping("/{id}/toggle")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> toggleRuleStatus(@PathVariable Long id) {
        Optional<PricingRule> ruleOpt = pricingRuleRepository.findById(id);
        if (ruleOpt.isPresent()) {
            PricingRule rule = ruleOpt.get();
            boolean turningOn = !Boolean.TRUE.equals(rule.getIsActive());
            if (turningOn && "DISCOUNT".equalsIgnoreCase(rule.getRuleType()) && activeDiscountTotal() + rule.getPercentage() >= MAX_TOTAL_DISCOUNT)
                return ResponseEntity.badRequest().body("Turning this on would make active discounts add up to "
                        + (activeDiscountTotal() + rule.getPercentage()) + "% - bills would be free or negative.");
            rule.setIsActive(turningOn);
            PricingRule saved = pricingRuleRepository.save(rule);
            auditLogService.logAction("PRICING_RULE_TOGGLED", rule.getRuleType() + " " + rule.getRuleName() + " " + rule.getPercentage() + "% is now " + (turningOn ? "active" : "inactive"));
            return ResponseEntity.ok(saved);
        }
        return ResponseEntity.badRequest().body("Pricing rule not found.");
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> deleteRule(@PathVariable Long id) {
        Optional<PricingRule> rule = pricingRuleRepository.findById(id);
        if (rule.isEmpty()) return ResponseEntity.badRequest().body("Pricing rule not found.");
        pricingRuleRepository.deleteById(id);
        auditLogService.logAction("PRICING_RULE_DELETED", rule.get().getRuleType() + " " + rule.get().getRuleName() + " " + rule.get().getPercentage() + "% deleted");
        return ResponseEntity.ok("Rule deleted successfully.");
    }
}