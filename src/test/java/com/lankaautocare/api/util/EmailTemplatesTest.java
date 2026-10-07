package com.lankaautocare.api.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmailTemplatesTest {

    @Test
    void plainTextGetsTheBrandedLayoutWithParagraphsAndLineBreaks() {
        String html = EmailTemplates.plainAsHtml("Your receipt INV-2026-00001",
                "Dear Nimal,\n\nYour receipt is attached.\nTotal paid: Rs. 5,400.00\n\nLanka Auto Care");

        assertTrue(html.contains("Lanka Auto Care"));
        assertTrue(html.contains("Dear Nimal,"));
        assertTrue(html.contains("Your receipt is attached.<br>Total paid: Rs. 5,400.00"));
        // Three blank-line separated paragraphs in the text -> three body paragraphs.
        assertEquals(3, html.split("<p style=\"margin:0 0 16px;\">", -1).length - 1);
    }

    @Test
    void textFromUsersIsEscaped() {
        String html = EmailTemplates.plainAsHtml("Leave", "Note: <script>alert(1)</script> & more");

        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("&amp; more"));
    }
}
