package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.PricingRule;
import com.lankaautocare.api.repository.PricingRuleRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/pricing-rules")
@CrossOrigin(origins = "*")
public class PricingRuleController {

    @Autowired
    private PricingRuleRepository pricingRuleRepository;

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
    public ResponseEntity<PricingRule> addRule(@RequestBody PricingRule rule) {
        return ResponseEntity.ok(pricingRuleRepository.save(rule));
    }

    @PutMapping("/{id}/toggle")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> toggleRuleStatus(@PathVariable Long id) {
        Optional<PricingRule> ruleOpt = pricingRuleRepository.findById(id);
        if (ruleOpt.isPresent()) {
            PricingRule rule = ruleOpt.get();
            rule.setIsActive(!rule.getIsActive());
            return ResponseEntity.ok(pricingRuleRepository.save(rule));
        }
        return ResponseEntity.badRequest().body("Pricing rule not found.");
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> deleteRule(@PathVariable Long id) {
        pricingRuleRepository.deleteById(id);
        return ResponseEntity.ok("Rule deleted successfully.");
    }
}