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
            byte[] pdfBytes = salaryService.generatePaySlipPdf(salaryId);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDispositionFormData("attachment", "LankaAutoCare_Payslip_" + salaryId + ".pdf");

            return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
        } catch (RuntimeException e) {
            // ENTERPRISE FIX: Prevents downloading a corrupted 0-byte file if generation fails
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to construct the PDF document.");
        }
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