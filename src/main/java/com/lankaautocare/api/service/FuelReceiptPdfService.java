package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.util.PdfTheme;
import com.lankaautocare.api.util.PdfTheme.Block;
import com.lowagie.text.pdf.PdfPTable;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.Map;

import static com.lankaautocare.api.util.PdfTheme.*;

// Receipt for a fuel purchase at the pump (proposal: "generate bills and
// receipts for completed fuel purchases"), in the shared document theme.
@Service
public class FuelReceiptPdfService {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");
    private static final Map<String, String> METHOD = Map.of("CASH", "Cash", "CARD", "Card", "QR", "QR payment");

    // FR-2026-000123
    public static String receiptNumber(FuelSale sale) {
        int year = sale.getSaleDate() == null ? java.time.Year.now().getValue() : sale.getSaleDate().getYear();
        return String.format("FR-%d-%06d", year, sale.getSaleId());
    }

    public byte[] render(FuelSale sale) {
        String method = METHOD.getOrDefault(sale.getPaymentMethod() == null ? "CASH" : sale.getPaymentMethod(), sale.getPaymentMethod());
        return PdfTheme.render(false, "Fuel Receipt", receiptNumber(sale), doc -> {
            doc.add(cards(
                    new Block("Sale",
                            sale.getSaleDate() == null ? "Date not recorded" : sale.getSaleDate().format(WHEN),
                            "Pump " + sale.getPumpNumber(),
                            sale.getAttendantName() == null ? null : "Served by: " + sale.getAttendantName()),
                    new Block("Payment",
                            method,
                            sale.getVehicleRegNo() == null ? "Vehicle: not recorded" : "Vehicle: " + sale.getVehicleRegNo())));

            doc.add(section("Fuel"));
            int[] aligns = {LEFT, RIGHT, RIGHT, RIGHT};
            PdfPTable table = table(new float[]{3.2f, 1.6f, 2f, 2.2f}, new String[]{"Fuel", "Litres", "Price per litre", "Amount"}, aligns);
            row(table, 0, aligns, sale.getFuelType(), String.format("%,.2f L", sale.getLitersPumped()),
                    sale.getUnitPrice() == null ? "—" : money(sale.getUnitPrice()), money(sale.getTotalCost()));
            doc.add(table);
            doc.add(summary(new String[][]{{"Litres dispensed", String.format("%,.2f L", sale.getLitersPumped())}}, "Total", money(sale.getTotalCost())));

            doc.add(sale.isVoided()
                    ? stamp("VOIDED" + (sale.getVoidReason() == null ? "" : " — " + sale.getVoidReason()) + ". This receipt is not valid.", RED)
                    : stamp("PAID — " + method.toUpperCase() + ". Thank you, drive safely.", GREEN));
            doc.add(note("Prices include all applicable taxes. The quantity shown is the amount recorded for this sale at the pump."));
        });
    }
}
