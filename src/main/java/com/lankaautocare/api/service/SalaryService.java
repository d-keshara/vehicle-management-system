package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.TechnicianSalary;
import com.lankaautocare.api.repository.TechnicianSalaryRepository;
import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;

@Service
public class SalaryService {

    @Autowired
    private TechnicianSalaryRepository repository;

    public TechnicianSalary calculateAndSaveSalary(TechnicianSalary salary) {
        return repository.save(salary);
    }

    public byte[] generatePaySlipPdf(Long salaryId) {
        TechnicianSalary salary = repository.findById(salaryId)
                .orElseThrow(() -> new RuntimeException("Salary record not found"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document();

        try {
            PdfWriter.getInstance(document, out);
            document.open();

            // Add Company Header
            Font headerFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 20);
            Paragraph header = new Paragraph("LankaAutoCare - Official Pay Slip", headerFont);
            header.setAlignment(Element.ALIGN_CENTER);
            document.add(header);
            document.add(new Paragraph(" ")); // Blank line

            // Add Salary Details
            Font bodyFont = FontFactory.getFont(FontFactory.HELVETICA, 12);
            document.add(new Paragraph("Technician Name: " + salary.getTechnicianName(), bodyFont));
            document.add(new Paragraph("Month: " + salary.getMonth(), bodyFont));
            document.add(new Paragraph("Date Issued: " + salary.getPaymentDate(), bodyFont));
            document.add(new Paragraph("--------------------------------------------------", bodyFont));
            document.add(new Paragraph("Hours Worked: " + salary.getHoursWorked() + " hrs", bodyFont));
            document.add(new Paragraph("Hourly Rate: Rs. " + salary.getHourlyRate(), bodyFont));
            document.add(new Paragraph("--------------------------------------------------", bodyFont));

            Font totalFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14);
            document.add(new Paragraph("TOTAL NET PAY: Rs. " + salary.getTotalSalary(), totalFont));

            document.close();
        } catch (DocumentException e) {
            e.printStackTrace();
        }

        return out.toByteArray();
    }
}