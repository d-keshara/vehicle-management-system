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

    // NEW: Inject the repository to pull the dynamic email and name from the database
    @Autowired
    private TechnicianSalaryRepository technicianSalaryRepository;

    // 1. Calculate and save a new salary record
    @PostMapping("/process")
    public ResponseEntity<TechnicianSalary> processSalary(@RequestBody TechnicianSalary salary) {
        return ResponseEntity.ok(salaryService.calculateAndSaveSalary(salary));
    }

    // 2. Download the official PDF Pay Slip
    @GetMapping("/{salaryId}/payslip")
    public ResponseEntity<byte[]> downloadPaySlip(@PathVariable Long salaryId) {
        byte[] pdfBytes = salaryService.generatePaySlipPdf(salaryId);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDispositionFormData("attachment", "Payslip_" + salaryId + ".pdf");

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }

    // Add this right under your other endpoints in SalaryController.java
    @GetMapping
    public ResponseEntity<Iterable<TechnicianSalary>> getAllSalaries() {
        return ResponseEntity.ok(technicianSalaryRepository.findAll());
    }


    // 3. Trigger the automated email with the PDF attached (Dynamic Version)
    @PostMapping("/{salaryId}/send-email")
    public ResponseEntity<String> sendPaySlipEmail(@PathVariable Long salaryId) {
        try {
            // 1. Fetch the exact salary record from the database
            TechnicianSalary salary = technicianSalaryRepository.findById(salaryId)
                    .orElseThrow(() -> new RuntimeException("Salary record not found"));

            // 2. Pull the actual email and name you saved in the POST request
            String targetEmail = salary.getTechnicianEmail();
            String technicianName = salary.getTechnicianName();

            // 3. Generate the enterprise PDF in memory
            byte[] pdfBytes = salaryService.generatePaySlipPdf(salaryId);

            // 4. Dispatch the dynamic email
            emailService.sendEmailWithAttachment(
                    targetEmail,
                    "Official Pay Slip - LankaAutoCare",
                    "Hello " + technicianName + ",\n\nPlease find your official automated pay slip attached for the current billing cycle.\n\nThank you,\nLankaAutoCare Management",
                    pdfBytes,
                    "LankaAutoCare_Payslip_" + salaryId + ".pdf"
            );

            return ResponseEntity.ok("Email dispatched successfully to " + targetEmail);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to send email: " + e.getMessage());
        }
    }
}