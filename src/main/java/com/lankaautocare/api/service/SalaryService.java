package com.lankaautocare.api.service;

import com.lankaautocare.api.security.SignupRules;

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

    private static final double MAX_HOURS_IN_MONTH = 744;      // 31 days x 24 h
    private static final double MAX_HOURLY_RATE = 100_000;
    private static final double MAX_PAYOUT = 10_000_000;
    // Older rows store the month as "September 2026"; new ones as "2026-09".
    private static final DateTimeFormatter LONG_MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH);

    public TechnicianSalary calculateAndSaveSalary(TechnicianSalary salary) {
        // Always a new payslip: an id in the request used to overwrite an existing one.
        salary.setSalaryId(null);

        String name = salary.getTechnicianName() == null ? "" : salary.getTechnicianName().trim();
        if (name.length() < 2 || name.length() > 80) throw new RuntimeException("Enter the employee's name.");
        salary.setTechnicianName(name);
        String email = SignupRules.tidyEmail(salary.getTechnicianEmail() == null ? "" : salary.getTechnicianEmail());
        String emailProblem = SignupRules.problemWithEmail(email);
        if (emailProblem != null) throw new RuntimeException(emailProblem);
        salary.setTechnicianEmail(email);

        java.time.YearMonth month = parseMonth(salary.getMonth());
        if (month.isAfter(java.time.YearMonth.now())) throw new RuntimeException("A future month can't be paid yet.");
        if (month.isBefore(java.time.YearMonth.now().minusMonths(24))) throw new RuntimeException("That month is more than two years ago. Check the month.");
        salary.setMonth(month.toString());

        Double hours = salary.getHoursWorked(), rate = salary.getHourlyRate(), total = salary.getTotalSalary();
        if (hours == null || !Double.isFinite(hours) || hours < 0 || hours > MAX_HOURS_IN_MONTH)
            throw new RuntimeException("Hours worked must be between 0 and " + (int) MAX_HOURS_IN_MONTH + ".");
        if (rate == null || !Double.isFinite(rate) || rate <= 0 || rate > MAX_HOURLY_RATE)
            throw new RuntimeException("Hourly rate must be greater than Rs. 0 and at most Rs. " + (int) MAX_HOURLY_RATE + ".");
        if (total == null || !Double.isFinite(total) || total < 0 || total > MAX_PAYOUT)
            throw new RuntimeException("The net salary must be between Rs. 0 and Rs. " + (long) MAX_PAYOUT + ".");
        salary.setTotalSalary(Math.round(total * 100.0) / 100.0);

        if (salary.getPaymentDate() == null) salary.setPaymentDate(java.time.LocalDate.now());
        if (salary.getPaymentDate().isAfter(java.time.LocalDate.now())) throw new RuntimeException("The payment date can't be in the future.");

        // Same person and month in either stored format = already paid.
        if (repository.existsByTechnicianEmailAndMonth(email, month.toString())
                || repository.existsByTechnicianEmailAndMonth(email, month.format(LONG_MONTH))) {
            throw new RuntimeException("Salary for " + name + " for " + month.format(LONG_MONTH) + " has already been processed.");
        }
        return repository.save(salary);
    }

    // "2026-09" (the month picker) or "September 2026" (older records).
    private static java.time.YearMonth parseMonth(String raw) {
        String v = raw == null ? "" : raw.trim();
        try {
            return java.time.YearMonth.parse(v);
        } catch (java.time.format.DateTimeParseException e) {
            try {
                return java.time.YearMonth.parse(v, LONG_MONTH);
            } catch (java.time.format.DateTimeParseException e2) {
                throw new RuntimeException("Choose the pay month.");
            }
        }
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
