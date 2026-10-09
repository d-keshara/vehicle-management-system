package com.lankaautocare.api.service;

import com.lankaautocare.api.util.EmailTemplates;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    @Autowired
    private JavaMailSender mailSender;


    public boolean sendPlainEmail(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank()) return false;
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom("autolankamailserver@gmail.com", "Lanka Auto Care");
            helper.setTo(toEmail);
            helper.setSubject(subject);
            // Same branded layout as the other emails, with the text as the plain alternative.
            helper.setText(body, EmailTemplates.plainAsHtml(subject, body));
            mailSender.send(message);
            return true;
        } catch (Exception e) {
            System.err.println("Failed to send email to " + toEmail + ": " + e.getMessage());
            return false;
        }
    }

    public boolean sendHtmlEmail(String toEmail, String subject, String html, String plainText) {
        if (toEmail == null || toEmail.isBlank()) return false;
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom("autolankamailserver@gmail.com", "Lanka Auto Care");
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(plainText, html);
            mailSender.send(message);
            return true;
        } catch (Exception e) {
            System.err.println("Failed to send email to " + toEmail + ": " + e.getMessage());
            return false;
        }
    }

    public void sendEmailWithAttachment(String toEmail, String subject, String body, byte[] pdfBytes, String attachmentName) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            // True indicates we are attaching a multipart file
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom("autolankamailserver@gmail.com", "Lanka Auto Care");
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(body, EmailTemplates.plainAsHtml(subject, body));

            // Attach the PDF dynamically from memory (no need to save it to the hard drive!)
            ByteArrayResource pdfAttachment = new ByteArrayResource(pdfBytes);
            helper.addAttachment(attachmentName, pdfAttachment);

            mailSender.send(message);
            System.out.println("Email sent successfully to: " + toEmail);

        } catch (MessagingException | java.io.UnsupportedEncodingException e) {
            System.err.println("Failed to send email to " + toEmail);
            e.printStackTrace();
        }
    }
}