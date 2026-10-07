package com.lankaautocare.api.util;

import org.springframework.web.util.HtmlUtils;

// Account emails: a branded HTML version plus a plain-text alternative for
// mail clients that don't render HTML. Every value that comes from user
// input is HTML-escaped before it goes into the markup.
public final class EmailTemplates {

    public record Email(String subject, String html, String text) {}

    private static final String BRAND = "Lanka Auto Care";

    private EmailTemplates() {}

    // --- Supplier portal: login details ------------------------------------
    // loginUrl is null while the app isn't hosted at a public address; the
    // email then refers to the portal without a link that would lead nowhere.
    public static Email supplierLogin(String fullName, String companyName, String supplierCode, String username,
                                      String temporaryPassword, String loginUrl, boolean isReset) {
        String subject = isReset
                ? BRAND + " supplier portal: your password has been reset"
                : "Welcome to the " + BRAND + " supplier portal";

        String intro = isReset
                ? "Your " + BRAND + " supplier portal password has been reset. Use the temporary password below to sign in."
                : "A supplier portal account has been created for you on behalf of <strong>" + esc(companyName) + "</strong> ("
                  + esc(supplierCode) + "). Through the portal you can view purchase orders, confirm dispatches and prices, "
                  + "handle warranty returns and see the status of payments due to your company.";

        String signIn = loginUrl != null
                ? "<a href=\"" + esc(loginUrl) + "\" style=\"color:#2563eb;\">" + esc(loginUrl) + "</a>"
                : "The " + BRAND + " portal (address provided by " + BRAND + ")";

        String body = p("Dear " + esc(fullName) + ",")
                + p(intro)
                + detailsTable(new String[][]{
                        {"Sign-in page", signIn},
                        {"Username", "<strong>" + esc(username) + "</strong>"},
                        {"Temporary password", "<code style=\"font-size:15px;background:#f1f5f9;padding:3px 8px;border-radius:4px;\">"
                                + esc(temporaryPassword) + "</code>"}})
                + (loginUrl != null ? button("Sign in to the portal", loginUrl) : "")
                + p("<strong>For your security</strong>, you will be asked to choose your own password the first time you sign in. "
                    + "The temporary password stops working once you do.")
                + p("If you forget your password later, choose <strong>Forgot password?</strong> on the sign-in page and we will email you a reset code.")
                + small("If you did not expect this email, please contact " + BRAND + " and do not use these details.");

        String text = "Dear " + fullName + ",\n\n"
                + (isReset ? "Your " + BRAND + " supplier portal password has been reset.\n\n"
                           : "A supplier portal account has been created for you on behalf of " + companyName + " (" + supplierCode + ").\n\n")
                + (loginUrl != null ? "Sign-in page:       " + loginUrl + "\n" : "")
                + "Username:           " + username + "\n"
                + "Temporary password: " + temporaryPassword + "\n\n"
                + "You will be asked to choose your own password the first time you sign in.\n"
                + "If you forget it later, choose \"Forgot password?\" on the sign-in page.\n\n"
                + "If you did not expect this email, please contact " + BRAND + ".\n\n"
                + BRAND;

        return new Email(subject, wrap(subject, body), text);
    }

    // --- Forgot password: 6-digit code (+ one-click link once hosted) --------
    public static Email passwordResetCode(String fullName, String username, String code, int minutesValid, String link) {
        String subject = code + " is your " + BRAND + " password reset code";
        String body = p("Dear " + esc(fullName) + ",")
                + p("We received a request to reset the password for your " + BRAND + " account (<strong>" + esc(username) + "</strong>). "
                    + "Enter this code on the password reset page:")
                + "<p style=\"margin:8px 0 20px;text-align:center;\"><span style=\"display:inline-block;font-size:30px;font-weight:700;"
                + "letter-spacing:8px;background:#f1f5f9;border:1px solid #e2e8f0;border-radius:10px;padding:14px 24px;"
                + "font-family:Consolas,Menlo,monospace;color:#0f172a;\">" + esc(code) + "</span></p>"
                + (link != null ? p("Or reset it in one step:") + button("Reset my password", link) : "")
                + p("The code expires in <strong>" + minutesValid + " minutes</strong> and can be used once. "
                    + "Never share it with anyone — " + BRAND + " staff will never ask you for it.")
                + small("If you didn't ask to reset your password, you can ignore this email — your password will not change.");

        String text = "Dear " + fullName + ",\n\n"
                + "Your " + BRAND + " password reset code for account " + username + " is:\n\n"
                + "    " + code + "\n\n"
                + (link != null ? "Or reset it in one step: " + link + "\n\n" : "")
                + "The code expires in " + minutesValid + " minutes and can be used once. Never share it with anyone.\n"
                + "If you didn't ask to reset your password, you can ignore this email.\n\n"
                + BRAND;
        return new Email(subject, wrap(subject, body), text);
    }

    // --- Security notice after a password change ---------------------------
    public static Email passwordChanged(String fullName, String forgotUrl) {
        String subject = "Your " + BRAND + " password was changed";
        String body = p("Dear " + esc(fullName) + ",")
                + p("This is a confirmation that the password for your " + BRAND + " account was just changed.")
                + p("If you made this change, no further action is needed.")
                + p("<strong>If you did not change your password</strong>, reset it immediately using "
                    + (forgotUrl != null ? "<a href=\"" + esc(forgotUrl) + "\" style=\"color:#2563eb;\">Forgot password</a>" : "<strong>Forgot password?</strong> on the sign-in page")
                    + " and contact " + BRAND + ".");
        String text = "Dear " + fullName + ",\n\n"
                + "The password for your " + BRAND + " account was just changed.\n"
                + "If this wasn't you, reset it immediately with \"Forgot password?\" on the sign-in page"
                + (forgotUrl != null ? " (" + forgotUrl + ")" : "") + " and contact " + BRAND + ".\n\n"
                + BRAND;
        return new Email(subject, wrap(subject, body), text);
    }

    // --- CRM: support ticket status update to the customer --------------------
    // headline/message are fixed wording from the caller; note is staff input.
    public static Email ticketUpdate(String customerName, String ticketRef, String headline, String message,
                                     String status, String department, String note) {
        String subject = "[" + ticketRef + "] " + headline;
        String body = p("Dear " + esc(customerName) + ",")
                + p(esc(message))
                + detailsTable(new String[][]{
                        {"Ticket", "<strong>" + esc(ticketRef) + "</strong>"},
                        {"Status", esc(status)},
                        {"Handled by", esc(department)}})
                + (note != null && !note.isBlank()
                        ? p("<strong>Note from our team:</strong><br>" + esc(note).replace("\n", "<br>")) : "")
                + small("You can follow this ticket at any time from the Support page of your " + BRAND + " account. "
                        + "Please quote " + esc(ticketRef) + " if you contact us about it.");

        String text = "Dear " + customerName + ",\n\n"
                + message + "\n\n"
                + "Ticket:     " + ticketRef + "\n"
                + "Status:     " + status + "\n"
                + "Handled by: " + department + "\n"
                + (note != null && !note.isBlank() ? "\nNote from our team:\n" + note + "\n" : "")
                + "\nYou can follow this ticket from the Support page of your account.\n\n"
                + BRAND;
        return new Email(subject, wrap(subject, body), text);
    }

    // --- Workshop: booking / job progress update to the customer ---------------
    // headline/message are fixed wording from the caller; note is staff input.
    public static Email bookingUpdate(String customerName, String jobRef, String headline, String message,
                                      String[][] details, String note) {
        String subject = "[" + jobRef + "] " + headline;
        String[][] rows = new String[details.length][];
        for (int i = 0; i < details.length; i++) rows[i] = new String[]{esc(details[i][0]), esc(details[i][1])};

        String body = p("Dear " + esc(customerName) + ",")
                + p(esc(message))
                + detailsTable(rows)
                + (note != null && !note.isBlank()
                        ? p("<strong>Note from the workshop:</strong><br>" + esc(note).replace("\n", "<br>")) : "")
                + small("You can follow this job, reschedule or cancel from the My Garage page of your " + BRAND + " account.");

        StringBuilder text = new StringBuilder("Dear " + customerName + ",\n\n" + message + "\n\n");
        for (String[] d : details) text.append(d[0]).append(": ").append(d[1]).append("\n");
        if (note != null && !note.isBlank()) text.append("\nNote from the workshop:\n").append(note).append("\n");
        text.append("\nYou can follow this job from the My Garage page of your account.\n\n").append(BRAND);
        return new Email(subject, wrap(subject, body), text.toString());
    }

    // --- CRM: SLA breach alert to the Customer Relations desk -------------------
    public static Email ticketEscalated(String ticketRef, String customerName, String category, String priority,
                                        int level, String assignedTo, String reportedAt, String description) {
        String subject = "Escalation L" + level + ": " + ticketRef + " is past its " + priority + " SLA";
        String body = p("A support ticket has not been resolved within its service-level target and has been escalated.")
                + detailsTable(new String[][]{
                        {"Ticket", "<strong>" + esc(ticketRef) + "</strong>"},
                        {"Customer", esc(customerName)},
                        {"Department", esc(category)},
                        {"Priority (after escalation)", "<strong>" + esc(priority) + "</strong>"},
                        {"Escalation level", String.valueOf(level)},
                        {"Assigned to", esc(assignedTo == null ? "Unassigned" : assignedTo)},
                        {"Reported", esc(reportedAt)}})
                + p("<strong>Issue:</strong><br>" + esc(description))
                + small("Open the CRM Ticketing Desk to take action.");

        String text = "Ticket " + ticketRef + " has breached its SLA and was escalated to level " + level + ".\n\n"
                + "Customer:    " + customerName + "\n"
                + "Department:  " + category + "\n"
                + "Priority:    " + priority + "\n"
                + "Assigned to: " + (assignedTo == null ? "Unassigned" : assignedTo) + "\n"
                + "Reported:    " + reportedAt + "\n\n"
                + "Issue: " + description + "\n\n"
                + BRAND;
        return new Email(subject, wrap(subject, body), text);
    }

    // --- building blocks ----------------------------------------------------
    // --- Any plain-text message in the branded layout --------------------------
    // Used for the simpler notices (receipt and payslip covers, leave decisions,
    // low-stock alerts). The text is escaped; blank lines start a new paragraph.
    public static String plainAsHtml(String subject, String text) {
        StringBuilder body = new StringBuilder();
        for (String para : (text == null ? "" : text.trim()).split("\n\\s*\n")) {
            if (!para.isBlank()) body.append(p(esc(para.trim()).replace("\n", "<br>")));
        }
        return wrap(subject, body.toString());
    }

    private static String wrap(String title, String content) {
        return "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>" + esc(title) + "</title></head>"
                + "<body style=\"margin:0;padding:0;background:#f1f5f9;font-family:Segoe UI,Helvetica,Arial,sans-serif;color:#0f172a;\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f1f5f9;padding:32px 12px;\">"
                + "<tr><td align=\"center\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:560px;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e2e8f0;\">"
                + "<tr><td style=\"background:#0f172a;padding:20px 28px;\">"
                + "<span style=\"color:#ffffff;font-size:18px;font-weight:700;letter-spacing:0.5px;\">" + BRAND + "</span>"
                + "<span style=\"color:#94a3b8;font-size:12px;display:block;margin-top:2px;\">Vehicle Service &amp; Fuel Station</span>"
                + "</td></tr>"
                + "<tr><td style=\"padding:28px;font-size:15px;line-height:1.6;\">" + content + "</td></tr>"
                + "<tr><td style=\"padding:16px 28px;background:#f8fafc;border-top:1px solid #e2e8f0;font-size:12px;color:#64748b;\">"
                + "This is an automated message from " + BRAND + ". Please do not reply to this email."
                + "</td></tr></table></td></tr></table></body></html>";
    }

    private static String p(String html) {
        return "<p style=\"margin:0 0 16px;\">" + html + "</p>";
    }

    private static String small(String html) {
        return "<p style=\"margin:0 0 12px;font-size:13px;color:#64748b;\">" + html + "</p>";
    }

    private static String button(String label, String url) {
        return "<p style=\"margin:8px 0 24px;\"><a href=\"" + esc(url) + "\" style=\"display:inline-block;background:#2563eb;color:#ffffff;"
                + "text-decoration:none;font-weight:600;padding:12px 22px;border-radius:8px;\">" + esc(label) + "</a></p>";
    }

    private static String detailsTable(String[][] rows) {
        StringBuilder sb = new StringBuilder("<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"width:100%;margin:0 0 20px;border:1px solid #e2e8f0;border-radius:8px;background:#f8fafc;\">");
        for (String[] row : rows) {
            sb.append("<tr><td style=\"padding:10px 14px;font-size:13px;color:#64748b;width:40%;border-bottom:1px solid #e2e8f0;\">")
              .append(row[0]).append("</td><td style=\"padding:10px 14px;font-size:14px;border-bottom:1px solid #e2e8f0;\">")
              .append(row[1]).append("</td></tr>");
        }
        return sb.append("</table>").toString();
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
