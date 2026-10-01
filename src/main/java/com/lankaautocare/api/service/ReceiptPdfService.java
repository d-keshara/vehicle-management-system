package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.InvoicePayment;
import com.lankaautocare.api.util.PdfTheme;
import com.lankaautocare.api.util.PdfTheme.Block;
import com.lowagie.text.pdf.PdfPTable;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static com.lankaautocare.api.util.PdfTheme.*;

// Customer invoice / receipt PDF in the shared document theme: bill details,
// line items, totals, every payment with its receipt number, and the balance.
@Service
public class ReceiptPdfService {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");

    public byte[] render(CustomerInvoice inv, List<InvoicePayment> payments) {
        boolean paid = CustomerInvoice.PAID.equals(inv.getStatus());
        return PdfTheme.render(false, paid ? "Receipt" : "Invoice", inv.getInvoiceNumber(), doc -> {
            doc.add(cards(
                    new Block("Billed to",
                            inv.getCustomerName() == null ? "Walk-in customer" : inv.getCustomerName(),
                            inv.getCustomerEmail(),
                            inv.getVehicleRegNo() == null ? null : "Vehicle: " + inv.getVehicleRegNo()),
                    new Block("Details",
                            inv.getDescription(),
                            "Issued: " + inv.getIssuedAt().format(WHEN),
                            inv.getPaidAt() == null ? null : "Paid in full: " + inv.getPaidAt().format(WHEN),
                            inv.getPaidVia() == null ? null : "Paid via: " + inv.getPaidVia())));

            // Line items (the itemised summary recorded at completion / checkout).
            List<String> lines = itemLines(inv.getLineSummary());
            if (!lines.isEmpty()) {
                doc.add(section("Items"));
                int[] aligns = {LEFT};
                PdfPTable items = table(new float[]{1}, new String[]{"Description"}, aligns);
                for (int i = 0; i < lines.size(); i++) row(items, i, aligns, lines.get(i));
                doc.add(items);
            }

            List<String[]> totals = new ArrayList<>();
            totals.add(new String[]{"Subtotal", money(inv.getSubTotal())});
            if (inv.getDiscountAmount().signum() > 0) totals.add(new String[]{"Discount", "- " + money(inv.getDiscountAmount())});
            if (inv.getTaxAmount().signum() > 0) totals.add(new String[]{"Tax", money(inv.getTaxAmount())});
            doc.add(summary(totals.toArray(String[][]::new), "Total", money(inv.getTotalAmount())));

            doc.add(section("Payments"));
            if (payments.isEmpty()) {
                doc.add(note("No payments recorded yet."));
            } else {
                int[] aligns = {LEFT, LEFT, LEFT, LEFT, RIGHT};
                PdfPTable table = table(new float[]{1.9f, 2.2f, 3.2f, 1.8f, 1.8f}, new String[]{"Receipt", "Date", "Method", "Received by", "Amount"}, aligns);
                for (int i = 0; i < payments.size(); i++) {
                    InvoicePayment p = payments.get(i);
                    row(table, i, aligns, p.getReceiptNumber(), p.getPaidAt().format(WHEN), methodText(p),
                            InvoicePayment.ONLINE.equals(p.getMethod()) ? "Online" : p.getReceivedBy(), money(p.getAmount()));
                }
                totalRow(table, aligns, "Total paid", "", "", "", money(inv.getAmountPaid()));
                doc.add(table);
            }

            doc.add(paid
                    ? stamp("PAID IN FULL — thank you for your business.", GREEN)
                    : stamp("BALANCE DUE: " + money(inv.getBalanceDue()), RED));

            if (!paid) {
                doc.add(section("How to pay"));
                int[] aligns = {LEFT, LEFT};
                PdfPTable ways = table(new float[]{1.2f, 3.6f}, new String[]{"Where", "Payment methods"}, aligns);
                row(ways, 0, aligns, "Online", inv.getCustomerUsername() == null
                        ? "Register on our website with the email on this bill to pay online."
                        : "Sign in, open My Garage > My Bills and choose Pay now: debit or credit card, online banking or mobile wallet.");
                row(ways, 1, aligns, "At the counter", "Cash, card or bank transfer — quote " + inv.getInvoiceNumber() + ".");
                row(ways, 2, aligns, "Loyalty points", "Lanka Auto Rewards points can pay part or all of this bill, online or at the counter.");
                doc.add(ways);
            }
            if (paid) doc.add(note("Card payments are processed without storing card numbers. Keep this document for warranty claims — "
                    + "parts are covered from the date of this bill."));
        });
    }

    // One entry per item line; the financial breakdown that follows is shown in the totals box instead.
    private static List<String> itemLines(String lineSummary) {
        List<String> lines = new ArrayList<>();
        if (lineSummary == null) return lines;
        for (String line : lineSummary.split("\n--- FINANCIAL BREAKDOWN ---")[0].split("\n")) {
            if (!line.isBlank()) lines.add(line.trim());
        }
        return lines;
    }

    // The method with its details, plus cash change and the gateway / transfer reference.
    private static String methodText(InvoicePayment p) {
        String base = p.getMethodLabel();
        if (InvoicePayment.CASH.equals(p.getMethod()) && p.getChangeGiven() != null && p.getChangeGiven().signum() > 0) {
            base += " — tendered " + money(p.getAmountTendered()) + ", change " + money(p.getChangeGiven());
        }
        if (p.getReference() != null && (InvoicePayment.ONLINE.equals(p.getMethod()) || InvoicePayment.BANK_TRANSFER.equals(p.getMethod()))) {
            base += " · Ref " + p.getReference();
        }
        return base;
    }
}
