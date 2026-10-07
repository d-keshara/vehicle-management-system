package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.service.ExpenseService;
import com.lankaautocare.api.service.ExpenseService.ExpenseRequest;
import com.lankaautocare.api.service.FinanceControlService;
import com.lankaautocare.api.service.FinanceControlService.CloseRequest;
import com.lankaautocare.api.service.FundsService;
import com.lankaautocare.api.service.FundsService.OpeningRequest;
import com.lankaautocare.api.service.ReportService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.function.Supplier;

// Finance office controls: the daily expense log, end-of-day reconciliation
// and risk alerts. Finance (and the root admin) write; admins and the owner read.
@RestController
@RequestMapping("/api")
public class FinanceControlController {

    private static final String READERS = "'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER'";
    private static final String WRITERS = "'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN'";

    @Autowired private ExpenseService expenseService;
    @Autowired private FinanceControlService financeControlService;
    @Autowired private ReportService reportService;
    @Autowired private FundsService fundsService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (DateTimeParseException e) {
            return ResponseEntity.badRequest().body("Dates must be in YYYY-MM-DD format.");
        } catch (RuntimeException e) {
            return ApiExceptionHandler.toResponse(e);
        }
    }

    private static LocalDate dateOr(String value, LocalDate fallback) {
        return value == null || value.isBlank() ? fallback : LocalDate.parse(value);
    }

    // --- Expenses ---

    // Defaults to the current month.
    @GetMapping("/expenses")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> expenses(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        return run(() -> expenseService.list(dateOr(from, LocalDate.now().withDayOfMonth(1)), dateOr(to, LocalDate.now())));
    }

    @PostMapping("/expenses")
    @PreAuthorize("hasAnyAuthority(" + WRITERS + ")")
    public ResponseEntity<?> addExpense(@RequestBody ExpenseRequest request) {
        return run(() -> expenseService.create(request));
    }

    @PutMapping("/expenses/{id}/void")
    @PreAuthorize("hasAnyAuthority(" + WRITERS + ")")
    public ResponseEntity<?> voidExpense(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return run(() -> expenseService.voidExpense(id, body.get("reason")));
    }

    // --- Available funds (opening balance + money in − money out) ---

    @GetMapping("/finance/funds")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> funds() {
        return run(fundsService::current);
    }

    @PostMapping("/finance/funds/opening")
    @PreAuthorize("hasAnyAuthority(" + WRITERS + ")")
    public ResponseEntity<?> setOpeningBalance(@RequestBody OpeningRequest request) {
        return run(() -> fundsService.setOpening(request));
    }

    // --- Day-close reconciliation ---

    @GetMapping("/finance/reconciliation")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> reconciliation(@RequestParam(required = false) String date) {
        return run(() -> financeControlService.reconciliation(dateOr(date, LocalDate.now())));
    }

    @PostMapping("/finance/reconciliation")
    @PreAuthorize("hasAnyAuthority(" + WRITERS + ")")
    public ResponseEntity<?> closeDay(@RequestBody CloseRequest request) {
        return run(() -> financeControlService.closeDay(request));
    }

    // --- Exportable reports (PDF / Excel) ---

    @GetMapping("/finance/reports")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> reports() {
        return run(reportService::catalogue);
    }

    // format = pdf (default) or xlsx. Defaults to the current month.
    @GetMapping("/finance/reports/{key}")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> report(@PathVariable String key, @RequestParam(required = false) String from,
                                    @RequestParam(required = false) String to, @RequestParam(defaultValue = "pdf") String format) {
        try {
            ReportService.Report report = reportService.build(key, dateOr(from, LocalDate.now().withDayOfMonth(1)), dateOr(to, LocalDate.now()));
            boolean excel = "xlsx".equalsIgnoreCase(format);
            byte[] body = excel ? reportService.toXlsx(report) : reportService.toPdf(report);
            return ResponseEntity.ok()
                    .contentType(excel ? MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") : MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + key + "-report." + (excel ? "xlsx" : "pdf") + "\"")
                    .body(body);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (DateTimeParseException e) {
            return ResponseEntity.badRequest().body("Dates must be in YYYY-MM-DD format.");
        }
    }

    // --- Risk & fraud alerts ---

    @GetMapping("/finance/alerts")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> alerts() {
        return run(financeControlService::alerts);
    }
}
