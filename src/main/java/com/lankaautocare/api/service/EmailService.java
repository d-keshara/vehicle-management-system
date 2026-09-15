package com.lankaautocare.api.service;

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

    public void sendEmailWithAttachment(String toEmail, String subject, String body, byte[] pdfBytes, String attachmentName) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            // True indicates we are attaching a multipart file
            MimeMessageHelper helper = new MimeMessageHelper(message, true);

            helper.setFrom("autolankamailserver@gmail.com");
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(body);

            // Attach the PDF dynamically from memory (no need to save it to the hard drive!)
            ByteArrayResource pdfAttachment = new ByteArrayResource(pdfBytes);
            helper.addAttachment(attachmentName, pdfAttachment);

            mailSender.send(message);
            System.out.println("Email sent successfully to: " + toEmail);

        } catch (MessagingException e) {
            System.err.println("Failed to send email to " + toEmail);
            e.printStackTrace();
        }
    }
}