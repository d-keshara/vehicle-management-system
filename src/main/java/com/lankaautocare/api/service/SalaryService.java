package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.TechnicianSalary;
import com.lankaautocare.api.repository.TechnicianSalaryRepository;
import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;

@Service
public class SalaryService {

    @Autowired
    private TechnicianSalaryRepository repository;

    public TechnicianSalary calculateAndSaveSalary(TechnicianSalary salary) {
        // ENTERPRISE FIX: Strict duplicate validation to prevent double-payouts
        if (repository.existsByTechnicianEmailAndMonth(salary.getTechnicianEmail(), salary.getMonth())) {
            throw new RuntimeException("Error: Salary for " + salary.getTechnicianName() + " in " + salary.getMonth() + " has already been processed.");
        }
        return repository.save(salary);
    }

    public byte[] generatePaySlipPdf(Long salaryId) {
        TechnicianSalary salary = repository.findById(salaryId)
                .orElseThrow(() -> new RuntimeException("Salary record not found in the ledger."));

        // Use try-with-resources or ensure the ByteArrayOutputStream is handled safely
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 30, 30, 40, 40);

        try {
            PdfWriter.getInstance(document, out);
            document.open();

            // --- BRAND COLORS & TYPOGRAPHY ---
            Color brandDarkBlue = new Color(26, 37, 47);
            Color brandAccentBlue = new Color(41, 128, 185);
            Color lightGray = new Color(236, 240, 241);
            Color darkText = new Color(44, 62, 80);

            Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 28, Color.WHITE);
            Font headerSubFont = FontFactory.getFont(FontFactory.HELVETICA, 12, lightGray);
            Font sectionTitleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14, brandAccentBlue);
            Font boldFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, darkText);
            Font normalFont = FontFactory.getFont(FontFactory.HELVETICA, 11, darkText);
            Font tableHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, Color.WHITE);
            Font totalFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, brandDarkBlue);

            // --- FULL-WIDTH COLORED HEADER BANNER ---
            PdfPTable headerBanner = new PdfPTable(1);
            headerBanner.setWidthPercentage(100);

            PdfPCell bannerCell = new PdfPCell();
            bannerCell.setBackgroundColor(brandDarkBlue);
            bannerCell.setPadding(20);
            bannerCell.setBorder(Rectangle.NO_BORDER);

            Paragraph title = new Paragraph("LANKAAUTOCARE", titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            bannerCell.addElement(title);

            Paragraph subTitle = new Paragraph("Automotive Service Excellence | Official Pay Slip", headerSubFont);
            subTitle.setAlignment(Element.ALIGN_CENTER);
            subTitle.setSpacingBefore(5);
            bannerCell.addElement(subTitle);

            headerBanner.addCell(bannerCell);
            document.add(headerBanner);
            document.add(new Paragraph(" "));

            // --- COMPANY & DOCUMENT METADATA ---
            PdfPTable metaTable = new PdfPTable(2);
            metaTable.setWidthPercentage(100);
            metaTable.setSpacingAfter(20);

            PdfPCell companyInfo = new PdfPCell();
            companyInfo.setBorder(Rectangle.NO_BORDER);
            companyInfo.addElement(new Paragraph("COMPANY DETAILS", sectionTitleFont));
            companyInfo.addElement(new Paragraph("LankaAutoCare (Pvt) Ltd.", boldFont));
            companyInfo.addElement(new Paragraph("No 45, Kandy Road,", normalFont));
            companyInfo.addElement(new Paragraph("Malabe, Sri Lanka", normalFont));
            companyInfo.addElement(new Paragraph("Tel: 011-2345678", normalFont));

            PdfPCell slipInfo = new PdfPCell();
            slipInfo.setBorder(Rectangle.NO_BORDER);
            slipInfo.setHorizontalAlignment(Element.ALIGN_RIGHT);
            Paragraph p1 = new Paragraph("PAYMENT DETAILS", sectionTitleFont);
            p1.setAlignment(Element.ALIGN_RIGHT);
            slipInfo.addElement(p1);

            Paragraph p2 = new Paragraph("Slip No: #LAC-" + String.format("%05d", salary.getSalaryId()), boldFont);
            p2.setAlignment(Element.ALIGN_RIGHT);
            slipInfo.addElement(p2);

            String issueDate = new SimpleDateFormat("dd MMM yyyy").format(new Date());
            Paragraph p3 = new Paragraph("Issued On: " + issueDate, normalFont);
            p3.setAlignment(Element.ALIGN_RIGHT);
            slipInfo.addElement(p3);

            metaTable.addCell(companyInfo);
            metaTable.addCell(slipInfo);
            document.add(metaTable);

            // --- EMPLOYEE SUMMARY BOX ---
            PdfPTable empTable = new PdfPTable(2);
            empTable.setWidthPercentage(100);
            empTable.setSpacingAfter(20);

            PdfPCell empLeft = new PdfPCell(new Phrase("Employee Name: " + salary.getTechnicianName(), boldFont));
            empLeft.setBackgroundColor(lightGray);
            empLeft.setPadding(10);
            empLeft.setBorderColor(Color.LIGHT_GRAY);

            PdfPCell empRight = new PdfPCell(new Phrase("Salary Period: " + salary.getMonth(), boldFont));
            empRight.setBackgroundColor(lightGray);
            empRight.setPadding(10);
            empRight.setBorderColor(Color.LIGHT_GRAY);
            empRight.setHorizontalAlignment(Element.ALIGN_RIGHT);

            empTable.addCell(empLeft);
            empTable.addCell(empRight);
            document.add(empTable);

            // --- FINANCIAL BREAKDOWN TABLE ---
            PdfPTable breakdownTable = new PdfPTable(3);
            breakdownTable.setWidthPercentage(100);
            breakdownTable.setWidths(new float[]{3f, 1.5f, 2f});
            breakdownTable.setSpacingAfter(20);

            String[] headers = {"Earnings Description", "Units", "Amount (LKR)"};
            for (String h : headers) {
                PdfPCell th = new PdfPCell(new Phrase(h, tableHeaderFont));
                th.setBackgroundColor(brandAccentBlue);
                th.setPadding(10);
                th.setBorderColor(Color.LIGHT_GRAY);
                if (!h.equals("Earnings Description")) th.setHorizontalAlignment(Element.ALIGN_RIGHT);
                breakdownTable.addCell(th);
            }

            breakdownTable.addCell(createCell("Standard Working Hours", normalFont, Element.ALIGN_LEFT));
            breakdownTable.addCell(createCell(salary.getHoursWorked() + " hrs", normalFont, Element.ALIGN_RIGHT));
            breakdownTable.addCell(createCell(String.format("%.2f", salary.getHourlyRate()) + " /hr", normalFont, Element.ALIGN_RIGHT));

            // Static placeholders to maintain a professional layout
            breakdownTable.addCell(createCell("Performance Allowance", normalFont, Element.ALIGN_LEFT));
            breakdownTable.addCell(createCell("-", normalFont, Element.ALIGN_RIGHT));
            breakdownTable.addCell(createCell("0.00", normalFont, Element.ALIGN_RIGHT));

            document.add(breakdownTable);

            // --- TOTAL PAYOUT SECTION ---
            PdfPTable totalTable = new PdfPTable(2);
            totalTable.setWidthPercentage(100);
            totalTable.setWidths(new float[]{3f, 2f});

            PdfPCell spacer = new PdfPCell(new Phrase(""));
            spacer.setBorder(Rectangle.NO_BORDER);
            totalTable.addCell(spacer);

            PdfPCell totalCell = new PdfPCell();
            totalCell.setBackgroundColor(lightGray);
            totalCell.setPadding(15);
            totalCell.setBorderColor(brandDarkBlue);
            totalCell.setBorderWidth(1.5f);

            // Dynamically pulls the precise total stored in the database
            Paragraph netPay = new Paragraph("NET PAYOUT: Rs. " + String.format("%.2f", salary.getTotalSalary()), totalFont);
            netPay.setAlignment(Element.ALIGN_RIGHT);
            totalCell.addElement(netPay);

            totalTable.addCell(totalCell);
            document.add(totalTable);

            // --- FOOTER & SIGNATURE ---
            document.add(new Paragraph("\n\n\n"));

            PdfPTable sigTable = new PdfPTable(3);
            sigTable.setWidthPercentage(100);

            PdfPCell sigLine = new PdfPCell(new Phrase("__________________________\nAuthorized Manager Signature", normalFont));
            sigLine.setBorder(Rectangle.NO_BORDER);
            sigLine.setHorizontalAlignment(Element.ALIGN_CENTER);

            PdfPCell midSpacer = new PdfPCell(new Phrase(""));
            midSpacer.setBorder(Rectangle.NO_BORDER);

            PdfPCell empSig = new PdfPCell(new Phrase("__________________________\nEmployee Signature", normalFont));
            empSig.setBorder(Rectangle.NO_BORDER);
            empSig.setHorizontalAlignment(Element.ALIGN_CENTER);

            sigTable.addCell(sigLine);
            sigTable.addCell(midSpacer);
            sigTable.addCell(empSig);

            document.add(sigTable);

            Paragraph footer = new Paragraph("\nThis is a system-generated document and does not require a physical seal.", FontFactory.getFont(FontFactory.HELVETICA, 8, Color.GRAY));
            footer.setAlignment(Element.ALIGN_CENTER);
            document.add(footer);

            document.close();
        } catch (DocumentException e) {
            // ENTERPRISE FIX: Hard fail on PDF rendering errors to notify the controller
            throw new RuntimeException("CRITICAL ERROR: Failed to render the PDF byte stream. " + e.getMessage());
        }

        return out.toByteArray();
    }

    private PdfPCell createCell(String content, Font font, int alignment) {
        PdfPCell cell = new PdfPCell(new Phrase(content, font));
        cell.setPadding(10);
        cell.setBorderColor(Color.LIGHT_GRAY);
        cell.setHorizontalAlignment(alignment);
        return cell;
    }
}