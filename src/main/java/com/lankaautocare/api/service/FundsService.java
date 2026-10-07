package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FundsOpening;
import com.lankaautocare.api.repository.FundsOpeningRepository;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

// Available company funds (cash on hand + bank): the opening balance Finance
// entered, plus everything received, minus everything paid out since then —
// expenses included. Uses the same money flow as the Financial Summary report.
@Service
public class FundsService {

    // With no opening balance yet, every recorded movement counts from zero.
    private static final LocalDate BEGINNING = LocalDate.of(2000, 1, 1);
    private static final BigDecimal MAX_BALANCE = new BigDecimal("10000000000");

    @Autowired private FundsOpeningRepository openingRepository;
    @Autowired private ReportService reportService;
    @Autowired private AuditLogService auditLogService;

    public record OpeningRequest(Double openingBalance, String asOfDate, String note) {}

    public Map<String, Object> current() {
        FundsOpening opening = openingRepository.findTopByOrderByOpeningIdDesc().orElse(null);
        BigDecimal start = opening == null ? Money.ZERO : opening.getOpeningBalance();
        LocalDate from = opening == null ? BEGINNING : opening.getAsOfDate();
        ReportService.MoneyFlow flow = reportService.moneyFlow(from, LocalDate.now());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("openingBalance", start);
        out.put("asOfDate", opening == null ? null : opening.getAsOfDate().toString());
        out.put("openingSetBy", opening == null ? null : opening.getSetBy());
        out.put("serviceCenter", flow.serviceCenter());
        out.put("retailPos", flow.retailPos().add(flow.legacyPos()));
        out.put("fuelSales", flow.fuelSales());
        out.put("supplierRefunds", flow.supplierRefunds());
        out.put("moneyIn", flow.moneyIn());
        out.put("expenses", flow.expenses());
        out.put("supplierPayments", flow.supplierPayments());
        out.put("payroll", flow.payroll());
        out.put("moneyOut", flow.moneyOut());
        out.put("available", start.add(flow.moneyIn()).subtract(flow.moneyOut()));
        return out;
    }

    @Transactional
    public Map<String, Object> setOpening(OpeningRequest req) {
        if (req.openingBalance() == null) throw bad("Enter the opening balance.");
        BigDecimal balance = BigDecimal.valueOf(req.openingBalance()).setScale(2, RoundingMode.HALF_UP);
        if (balance.abs().compareTo(MAX_BALANCE) > 0) throw bad("That opening balance is too large.");
        LocalDate asOf;
        try {
            asOf = req.asOfDate() == null || req.asOfDate().isBlank() ? LocalDate.now() : LocalDate.parse(req.asOfDate());
        } catch (DateTimeParseException e) {
            throw bad("Enter a valid date.");
        }
        if (asOf.isAfter(LocalDate.now())) throw bad("The opening balance can't be dated in the future.");
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (note != null && note.length() > 200) note = note.substring(0, 200);

        FundsOpening o = new FundsOpening();
        o.setOpeningBalance(balance);
        o.setAsOfDate(asOf);
        o.setNote(note);
        o.setSetBy(SecurityContextHolder.getContext().getAuthentication().getName());
        o.setSetAt(LocalDateTime.now());
        openingRepository.save(o);
        auditLogService.logAction("FUNDS_OPENING_SET", "Opening balance Rs." + balance + " as of " + asOf + (note == null ? "" : " — " + note));
        return current();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
