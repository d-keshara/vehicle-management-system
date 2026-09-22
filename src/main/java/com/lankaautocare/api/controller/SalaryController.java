package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.TechnicianSalary;
import com.lankaautocare.api.repository.TechnicianSalaryRepository;
import com.lankaautocare.api.service.EmailService;
import com.lankaautocare.api.service.SalaryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/salary")
@CrossOrigin(origins = "*")
public class SalaryController {

    @Autowired
    private SalaryService salaryService;

    @Autowired
    private EmailService emailService;

    @Autowired
    private TechnicianSalaryRepository technicianSalaryRepository;

    @PostMapping("/process")
    public ResponseEntity<?> processSalary(@RequestBody TechnicianSalary salary) {
        try {
            return ResponseEntity.ok(salaryService.calculateAndSaveSalary(salary));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping
    public ResponseEntity<Iterable<TechnicianSalary>> getAllSalaries() {
        return ResponseEntity.ok(technicianSalaryRepository.findAll());
    }

    @GetMapping("/{salaryId}/payslip")
    public ResponseEntity<?> downloadPaySlip(@PathVariable Long salaryId) {
        try {
            // 1. Fetch the requested record
            TechnicianSalary salary = technicianSalaryRepository.findById(salaryId)
                    .orElseThrow(() -> new RuntimeException("Salary record not found."));

            // 2. Enterprise Security Check: Ensure the user owns this payslip (or is Admin/Finance)
            org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            String currentUsername = (auth != null) ? auth.getName() : "";

            boolean isFinanceOrAdmin = auth != null && auth.getAuthorities().stream()
                    .anyMatch(a -> a.getAuthority().equals("ACCOUNTS_FINANCE_OFFICER") ||
                            a.getAuthority().equals("SUPER_ADMIN") ||
                            a.getAuthority().equals("SYSTEM_ADMIN"));

            if (!isFinanceOrAdmin && !currentUsername.equals(salary.getTechnicianName())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Unauthorized: You can only download your own payslips.");
            }

            // 3. Render the PDF
            byte[] pdfBytes = salaryService.generatePaySlipPdf(salaryId);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDispositionFormData("attachment", "LankaAutoCare_Payslip_" + salaryId + ".pdf");

            return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);

        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to construct the PDF document.");
        }
    }

    @GetMapping("/my-salary")
    public ResponseEntity<List<TechnicianSalary>> getMySalaries() {
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = (auth != null) ? auth.getName() : "";

        return ResponseEntity.ok(technicianSalaryRepository.findByTechnicianNameOrderBySalaryIdDesc(currentUsername));
    }

    @PostMapping("/{salaryId}/send-email")
    public ResponseEntity<String> sendPaySlipEmail(@PathVariable Long salaryId) {
        try {
            TechnicianSalary salary = technicianSalaryRepository.findById(salaryId)
                    .orElseThrow(() -> new RuntimeException("Salary record not found."));

            String targetEmail = salary.getTechnicianEmail();
            String technicianName = salary.getTechnicianName();

            // Intercepts the generated PDF in memory
            byte[] pdfBytes = salaryService.generatePaySlipPdf(salaryId);

            // Enterprise SMTP dispatch
            emailService.sendEmailWithAttachment(
                    targetEmail,
                    "Official Pay Slip - LankaAutoCare",
                    "Hello " + technicianName + ",\n\nPlease find your official automated pay slip attached for the current billing cycle.\n\nThank you,\nLankaAutoCare Management",
                    pdfBytes,
                    "LankaAutoCare_Payslip_" + salaryId + ".pdf"
            );

            return ResponseEntity.ok("Email dispatched successfully to " + targetEmail);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("SMTP Dispatch Failed: " + e.getMessage());
        }
    }
}