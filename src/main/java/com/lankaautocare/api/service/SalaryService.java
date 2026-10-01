package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.TechnicianSalary;
import com.lankaautocare.api.repository.TechnicianSalaryRepository;
import com.lankaautocare.api.util.PdfTheme;
import com.lankaautocare.api.util.PdfTheme.Block;
import com.lowagie.text.pdf.PdfPTable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import static com.lankaautocare.api.util.PdfTheme.*;

@Service
public class SalaryService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");

    @Autowired
    private TechnicianSalaryRepository repository;

    public TechnicianSalary calculateAndSaveSalary(TechnicianSalary salary) {
        // ENTERPRISE FIX: Strict duplicate validation to prevent double-payouts
        if (repository.existsByTechnicianEmailAndMonth(salary.getTechnicianEmail(), salary.getMonth())) {
            throw new RuntimeException("Error: Salary for " + salary.getTechnicianName() + " in " + salary.getMonth() + " has already been processed.");
        }
        return repository.save(salary);
    }

    // Pay slip in the shared document theme (same look as receipts and reports).
    public byte[] generatePaySlipPdf(Long salaryId) {
        TechnicianSalary salary = repository.findById(salaryId)
                .orElseThrow(() -> new RuntimeException("Salary record not found in the ledger."));

        LocalDate paidOn = salary.getPaymentDate() == null ? LocalDate.now() : salary.getPaymentDate();
        String slipNumber = String.format("LAC-%05d", salary.getSalaryId());

        return PdfTheme.render(false, "Pay Slip", slipNumber, doc -> {
            doc.add(cards(
                    new Block("Employee", salary.getTechnicianName(), salary.getTechnicianEmail()),
                    new Block("Pay period", salary.getMonth(), "Paid on: " + paidOn.format(DAY), "Slip no: " + slipNumber)));

            doc.add(section("Earnings"));
            int[] aligns = {LEFT, RIGHT, RIGHT, RIGHT};
            PdfPTable earnings = table(new float[]{3.4f, 1.6f, 2f, 2.2f}, new String[]{"Description", "Hours", "Rate per hour", "Amount"}, aligns);
            row(earnings, 0, aligns, "Hours worked", String.format("%,.2f", salary.getHoursWorked()),
                    money(salary.getHourlyRate()), money(salary.getTotalSalary()));
            totalRow(earnings, aligns, "Gross pay", "", "", money(salary.getTotalSalary()));
            doc.add(earnings);

            doc.add(summary(new String[0][], "Net pay", money(salary.getTotalSalary())));

            doc.add(signatures("Authorised by (Finance)", "Employee signature"));
            doc.add(note("This is a system-generated pay slip and does not require a company seal. "
                    + "Raise any query about this payment with the finance office within 14 days."));
        });
    }
}
