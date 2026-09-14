package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.TechnicianSalary;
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
}