package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.InvoicePayment;
import com.lankaautocare.api.entity.TechnicianSalary;
import com.lankaautocare.api.repository.TechnicianSalaryRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// Renders one of every document the system produces into target/document-samples
// so the shared theme can be checked by eye, and asserts each file is well-formed.
class DocumentSamplesTest {

    private static final Path OUT = Path.of("target", "document-samples");

    @BeforeAll
    static void prepare() throws Exception {
        Files.createDirectories(OUT);
    }

    private static void save(String name, byte[] bytes) throws Exception {
        Files.write(OUT.resolve(name), bytes);
    }

    private static void assertPdf(byte[] bytes) {
        assertTrue(bytes.length > 1000, "PDF is suspiciously small");
        assertEquals("%PDF", new String(bytes, 0, 4, StandardCharsets.ISO_8859_1));
    }

    private static CustomerInvoice invoice(boolean paid) {
        CustomerInvoice inv = new CustomerInvoice();
        inv.setInvoiceId(42L);
        inv.setInvoiceNumber("INV-2026-00042");
        inv.setSourceType(CustomerInvoice.SERVICE_JOB);
        inv.setSourceId(17L);
        inv.setCustomerName("Nimal Perera");
        inv.setCustomerEmail("nimal.perera@example.com");
        inv.setVehicleRegNo("CAB-4521");
        inv.setDescription("Brake Pad & Rotor Servicing — JOB-17");
        inv.setLineSummary("2x Brake Pad Set - Front (@ Rs.4500.00)\n1x Brake Fluid DOT4 1L (@ Rs.1850.00)\n"
                + "1x Brake Rotor - Ventilated, front axle pair for Toyota Aqua / Prius C (2012-2019) with a deliberately long description to prove wrapping (@ Rs.12400.00)\n"
                + "\nService / Labour (Brake Pad & Rotor Servicing): Rs.9500.00\n"
                + "\n--- FINANCIAL BREAKDOWN ---\nSubtotal: Rs.32750.00\n");
        inv.setSubTotal(new BigDecimal("32750.00"));
        inv.setDiscountAmount(new BigDecimal("1637.50"));
        inv.setTaxAmount(new BigDecimal("5600.25"));
        inv.setTotalAmount(new BigDecimal("36712.75"));
        inv.setAmountPaid(paid ? new BigDecimal("36712.75") : new BigDecimal("12000.00"));
        inv.setBalanceDue(paid ? new BigDecimal("0.00") : new BigDecimal("24712.75"));
        inv.setStatus(paid ? CustomerInvoice.PAID : CustomerInvoice.PARTIALLY_PAID);
        ReflectionTestUtils.setField(inv, "issuedAt", LocalDateTime.of(2026, 9, 28, 16, 45));
        if (paid) inv.setPaidAt(LocalDateTime.of(2026, 10, 1, 10, 12));
        return inv;
    }

    private static InvoicePayment payment(CustomerInvoice inv, String receipt, String method, String amount, LocalDateTime when) {
        InvoicePayment p = new InvoicePayment();
        p.setInvoice(inv);
        p.setReceiptNumber(receipt);
        p.setMethod(method);
        p.setAmount(new BigDecimal(amount));
        p.setReceivedBy("accountant");
        ReflectionTestUtils.setField(p, "paidAt", when);
        return p;
    }

    @Test
    void receiptAndInvoice() throws Exception {
        ReceiptPdfService service = new ReceiptPdfService();

        CustomerInvoice paid = invoice(true);
        InvoicePayment points = payment(paid, "RCT-2026-00090", InvoicePayment.LOYALTY_POINTS, "712.75", LocalDateTime.of(2026, 9, 28, 17, 0));
        points.setPointsRedeemed(712);
        InvoicePayment cash = payment(paid, "RCT-2026-00091", InvoicePayment.CASH, "12000.00", LocalDateTime.of(2026, 9, 28, 17, 2));
        cash.setAmountTendered(new BigDecimal("15000.00"));
        cash.setChangeGiven(new BigDecimal("3000.00"));
        InvoicePayment online = payment(paid, "RCT-2026-00104", InvoicePayment.ONLINE, "24000.00", LocalDateTime.of(2026, 10, 1, 10, 12));
        online.setOnlineChannel(SimulatedGateway.BANK);
        online.setProvider("City Commercial Bank");
        online.setAccountMask("5678");
        online.setReference("SIM-8F3A21C9D0");
        paid.setPaidVia("Loyalty points, Cash, Online banking");
        byte[] receipt = service.render(paid, List.of(points, cash, online));
        assertPdf(receipt);
        save("receipt.pdf", receipt);

        CustomerInvoice open = invoice(false);
        byte[] invoicePdf = service.render(open, List.of(payment(open, "RCT-2026-00091", InvoicePayment.CASH, "12000.00", LocalDateTime.of(2026, 9, 28, 17, 2))));
        assertPdf(invoicePdf);
        save("invoice.pdf", invoicePdf);
    }

    @Test
    void paySlip() throws Exception {
        TechnicianSalary salary = new TechnicianSalary();
        salary.setSalaryId(12L);
        salary.setTechnicianName("Kasun Jayawardena");
        salary.setTechnicianEmail("kasun.j@example.com");
        salary.setHoursWorked(176.5);
        salary.setHourlyRate(650.0);
        salary.setTotalSalary(114725.0);
        salary.setMonth("September 2026");
        salary.setPaymentDate(LocalDate.of(2026, 9, 30));
        TechnicianSalaryRepository repository = mock(TechnicianSalaryRepository.class);
        when(repository.findById(12L)).thenReturn(Optional.of(salary));
        SalaryService service = new SalaryService();
        ReflectionTestUtils.setField(service, "repository", repository);

        byte[] pdf = service.generatePaySlipPdf(12L);
        assertPdf(pdf);
        save("payslip.pdf", pdf);
    }

    @Test
    void fuelReceipt() throws Exception {
        FuelSale sale = new FuelSale();
        sale.setSaleId(1234L);
        sale.setFuelType("Petrol 92 Octane");
        sale.setPumpNumber(3);
        sale.setLitersPumped(32.5);
        sale.setUnitPrice(new BigDecimal("365.00"));
        sale.setTotalCost(new BigDecimal("11862.50"));
        sale.setPaymentMethod("CARD");
        sale.setSaleDate(LocalDateTime.of(2026, 10, 1, 8, 20));
        sale.setAttendantName("attendant_ruwan");
        sale.setVehicleRegNo("CAB-4521");
        FuelReceiptPdfService service = new FuelReceiptPdfService();

        byte[] pdf = service.render(sale);
        assertPdf(pdf);
        save("fuel-receipt.pdf", pdf);
        assertEquals("FR-2026-001234", FuelReceiptPdfService.receiptNumber(sale));
    }

    @Test
    void reportAsPdfAndExcel() throws Exception {
        List<Object[]> rows = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        String[] customers = {"Nimal Perera", "Sanduni Wickramasinghe", "Lanka Logistics & Distribution Company (Private) Limited", "Walk-in customer"};
        String[] methods = {"Cash", "Card", "Bank transfer", "Online card"};
        for (int i = 1; i <= 64; i++) {
            BigDecimal amount = new BigDecimal(1250 * i + ".50");
            rows.add(new Object[]{String.format("RCT-2026-%05d", i), String.format("%d Sep 2026, 10:%02d AM", 1 + i % 28, i % 60),
                    String.format("INV-2026-%05d", 40 + i), customers[i % 4], methods[i % 4], i % 3 == 0 ? "Inventry_Manager" : "accountant", amount});
            total = total.add(amount);
        }
        ReportService.Report report = new ReportService.Report("collections", "Collections", "1 Sep 2026 – 30 Sep 2026",
                List.of(new String[]{"Money collected", "Rs. 2,600,032.00"}, new String[]{"Of which cash", "Rs. 650,008.00"},
                        new String[]{"Paid with points", "Rs. 0.00"}, new String[]{"Payments", "64"}),
                new String[]{"Receipt", "Date", "Invoice", "Customer", "Method", "Received by", "Amount (Rs.)"},
                new float[]{1.7f, 2.2f, 1.7f, 2.4f, 1.6f, 1.9f, 1.6f},
                rows, new Object[]{"Total (money and points)", "", "", "", "", "", total}, "No payments were received in this period.");
        ReportService service = new ReportService();

        byte[] pdf = service.toPdf(report);
        assertPdf(pdf);
        save("report.pdf", pdf);

        byte[] xlsx = service.toXlsx(report);
        save("report.xlsx", xlsx);
        List<String> parts = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(xlsx))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) parts.add(e.getName());
        }
        assertTrue(parts.containsAll(List.of("[Content_Types].xml", "xl/workbook.xml", "xl/styles.xml", "xl/worksheets/sheet1.xml")));

        ReportService.Report empty = new ReportService.Report("expenses", "Expenses", "1 Oct 2026",
                List.of(new String[]{"Total spent", "Rs. 0.00"}, new String[]{"Entries", "0"}),
                new String[]{"Number", "Date", "Amount (Rs.)"}, new float[]{2, 2, 2}, List.of(), new Object[]{"Total", "", BigDecimal.ZERO},
                "No expenses were logged in this period.");
        assertPdf(service.toPdf(empty));
        assertTrue(service.toXlsx(empty).length > 500);
    }
}
