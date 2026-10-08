package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.entity.ComplaintEvent;
import com.lankaautocare.api.entity.ComplaintSuggestion;
import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.ComplaintEventRepository;
import com.lankaautocare.api.repository.ComplaintRepository;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.util.EmailTemplates;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class ComplaintService {

    public static final List<String> PRIORITIES = List.of("LOW", "MEDIUM", "HIGH", "URGENT");

    // Department routing: ticket category -> the desk label stored in assignedStaff
    // -> the role that works that desk. GENERAL tickets wait for CRO triage.
    private static final Map<String, String> DESK_BY_CATEGORY = Map.of(
            "FUEL", "Fuel Station Supervisor",
            "FINANCE", "Accounts & Finance Officer",
            "SERVICE", "Service Center Manager",
            "WEB", "System Admin");
    private static final String CRO_DESK = "Customer Relations";
    private static final Map<String, String> DESK_BY_ROLE = Map.of(
            "FUEL_STATION_SUPERVISOR", "Fuel Station Supervisor",
            "ACCOUNTS_FINANCE_OFFICER", "Accounts & Finance Officer",
            "SERVICE_CENTER_MANAGER", "Service Center Manager",
            "SYSTEM_ADMIN", "System Admin",
            "CUSTOMER_RELATIONS_OFFICER", CRO_DESK);
    private static final Set<String> ALL_DESKS = Set.copyOf(DESK_BY_ROLE.values());
    // Roles that see and act on every ticket, not just their own desk's.
    private static final Set<String> FULL_ACCESS = Set.of("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER");
    private static final Set<String> CAN_ASSIGN = Set.of("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN", "SYSTEM_ADMIN");

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");

    //------Dependency Injection Pattern--------------------------------
    @Autowired private ComplaintRepository complaintRepository;
    @Autowired private ComplaintEventRepository eventRepository;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private EmailService emailService;
    @Autowired private AuditLogService auditLogService;
    @Autowired private ComplaintTriageService complaintTriageService;

    // Resolution targets per priority, in hours from when the ticket was raised
    // (or last escalated).
    @Value("${autocare.crm.sla-hours.urgent:4}") private int slaUrgent;
    @Value("${autocare.crm.sla-hours.high:24}") private int slaHigh;
    @Value("${autocare.crm.sla-hours.medium:72}") private int slaMedium;
    @Value("${autocare.crm.sla-hours.low:168}") private int slaLow;

    // The desk a category routes to; GENERAL goes to Customer Relations for triage.
    static String deskForCategory(String category) {
        return DESK_BY_CATEGORY.getOrDefault(category, CRO_DESK);
    }

    public static String ref(Complaint c) {
        return "TKT-" + String.format("%05d", c.getTicketId());
    }

    // --- Submit ----------------------------------------------------------------

    @Transactional
    public Complaint submit(Long customerId, Complaint request) {
        Authentication auth = auth();
        boolean isCustomer = hasRole(auth, "CUSTOMER");

        // A customer may only file against their own profile; the URL id is ignored.
        CustomerProfile customer = (isCustomer
                ? customerProfileService.findForUser(auth.getName())
                : customerProfileRepository.findById(customerId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, isCustomer
                        ? "Please complete your customer profile before raising a ticket."
                        : "Customer not found."));

        String description = request.getIssueDescription() == null ? "" : request.getIssueDescription().trim();
        if (description.length() < 10) throw bad("Please describe the issue in at least 10 characters.");
        if (description.length() > 500) throw bad("Description exceeds the 500-character limit.");

        String category = request.getCategory() == null ? "GENERAL" : request.getCategory().trim().toUpperCase();
        if (!DESK_BY_CATEGORY.containsKey(category)) category = "GENERAL";

        // Only staff logging a ticket on a customer's behalf can set the priority.
        String priority = !isCustomer && PRIORITIES.contains(upper(request.getPriority())) ? upper(request.getPriority()) : "MEDIUM";

        //-------CREATE--------------------------------
        Complaint ticket = new Complaint();
        ticket.setCustomer(customer);
        ticket.setCategory(category);
        ticket.setIssueDescription(description);
        ticket.setPriority(priority);
        String desk = DESK_BY_CATEGORY.get(category);
        ticket.setAssignedStaff(desk);
        ticket.setStatus(desk != null ? Complaint.IN_PROGRESS : Complaint.OPEN);
        ticket.setSlaDueAt(LocalDateTime.now().plusHours(slaHours(priority)));
        Complaint saved = complaintRepository.save(ticket);

        record(saved, "SUBMITTED", null, saved.getStatus(),
                desk != null ? "Auto-routed to " + desk : "Awaiting triage by Customer Relations", false);
        auditLogService.logAction("TICKET_SUBMITTED", "New ticket " + ref(saved) + " for " + customer.getName() + " (Category: " + category + ")");
        complaintTriageService.queue(saved.getTicketId()); // AI suggestion, in the background

        notifyCustomer(saved, "We've received your support request",
                "Thank you for contacting us. Your ticket has been logged and "
                        + (desk != null ? "passed to the right team." : "will be reviewed by our Customer Relations team shortly."),
                null);
        return saved;
    }

    // --- READ ------------------------------------------------------------------

    // Full-access roles see every ticket; department desks see only their own.
    public List<Complaint> listForCurrentUser() {
        Authentication auth = auth();
        if (hasAnyRole(auth, FULL_ACCESS)) {
            return complaintRepository.findAll(org.springframework.data.domain.Sort.by(
                    org.springframework.data.domain.Sort.Direction.DESC, "dateReported"));
        }
        String desk = deskOf(auth);
        return desk == null ? List.of() : complaintRepository.findByAssignedStaffOrderByDateReportedDesc(desk);
    }

    public List<Complaint> myTickets() {
        return customerProfileService.findForUser(auth().getName())
                .map(p -> complaintRepository.findByCustomerCustomerIDOrderByDateReportedDesc(p.getCustomerID()))
                .orElse(List.of());
    }

    public List<ComplaintEvent> timeline(Long ticketId) {
        Authentication auth = auth();
        Complaint ticket = find(ticketId);
        List<ComplaintEvent> events = eventRepository.findByComplaintTicketIdOrderByCreatedAtAsc(ticketId);

        if (hasRole(auth, "CUSTOMER")) {
            Long own = customerProfileService.findForUser(auth.getName()).map(CustomerProfile::getCustomerID).orElse(null);
            if (!ticket.getCustomer().getCustomerID().equals(own)) throw forbidden("You can only view your own tickets.");
            return events.stream().filter(e -> !e.isInternalOnly()).toList();
        }
        requireHandler(auth, ticket);
        return events;
    }

    // --- AI suggestions (staff only) ----------------------------------------------

    // Suggestions for the tickets this user may see.
    public List<ComplaintSuggestion> suggestionsForCurrentUser() {
        return complaintTriageService.forTickets(listForCurrentUser().stream().map(Complaint::getTicketId).toList());
    }

    // Asks the AI again, e.g. for a ticket raised while it was switched off.
    @Transactional
    public ComplaintSuggestion requestSuggestion(Long ticketId) {
        Complaint ticket = find(ticketId);
        requireHandler(auth(), ticket);
        if (Complaint.RESOLVED.equals(ticket.getStatus())) throw bad("This ticket is already resolved.");
        return complaintTriageService.queue(ticketId);
    }

    //------UPDATE----------------------------------------------------------------
    @Transactional
    public Complaint assign(Long ticketId, String deskName) {
        Authentication auth = auth();
        if (!hasAnyRole(auth, CAN_ASSIGN)) throw forbidden("Only Customer Relations can route tickets.");
        if (deskName == null || !ALL_DESKS.contains(deskName)) throw bad("Unknown department: " + deskName);

        Complaint ticket = find(ticketId);
        if (Complaint.RESOLVED.equals(ticket.getStatus())) throw bad("Reopen the ticket before reassigning it.");
        String previous = ticket.getAssignedStaff();
        ticket.setAssignedStaff(deskName);
        ticket.setStatus(Complaint.IN_PROGRESS);
        Complaint saved = complaintRepository.save(ticket);

        record(saved, "ASSIGNED", previous, deskName, null, false);
        auditLogService.logAction("TICKET_ASSIGNED", ref(saved) + " for " + saved.getCustomer().getName() + " assigned to: " + deskName);
        notifyCustomer(saved, "Your ticket is being worked on",
                "Good news — your ticket has been assigned and our team is now working on it.", null);
        return saved;
    }

    @Transactional
    public Complaint changePriority(Long ticketId, String priority) {
        Authentication auth = auth();
        Complaint ticket = find(ticketId);
        requireHandler(auth, ticket);

        String value = upper(priority);
        if (!PRIORITIES.contains(value)) throw bad("Priority must be one of " + PRIORITIES);
        if (Complaint.RESOLVED.equals(ticket.getStatus())) throw bad("Resolved tickets can't be re-prioritised.");
        String previous = ticket.getPriority();
        if (previous.equals(value)) return ticket;

        ticket.setPriority(value);
        LocalDateTime clockStart = ticket.getEscalatedAt() != null ? ticket.getEscalatedAt() : ticket.getDateReported();
        ticket.setSlaDueAt(clockStart.plusHours(slaHours(value)));
        Complaint saved = complaintRepository.save(ticket);

        record(saved, "PRIORITY_CHANGED", previous, value, null, true);
        auditLogService.logAction("TICKET_PRIORITY", ref(saved) + " priority changed " + previous + " -> " + value);
        return saved;
    }

    @Transactional
    public Complaint resolve(Long ticketId, String note) {
        Authentication auth = auth();
        Complaint ticket = find(ticketId);
        requireHandler(auth, ticket);

        if (Complaint.RESOLVED.equals(ticket.getStatus())) throw bad("Ticket is already resolved.");
        String resolution = note == null ? "" : note.trim();
        if (resolution.length() < 5) throw bad("Please describe how the issue was resolved.");
        if (resolution.length() > 1000) throw bad("Resolution note exceeds 1000 characters.");

        String previous = ticket.getStatus();
        ticket.setStatus(Complaint.RESOLVED);
        ticket.setResolvedAt(LocalDateTime.now());
        ticket.setResolutionNote(resolution);
        Complaint saved = complaintRepository.save(ticket);

        record(saved, "RESOLVED", previous, Complaint.RESOLVED, resolution, false);
        auditLogService.logAction("TICKET_RESOLVED", ref(saved) + " resolved for: " + saved.getCustomer().getName());
        notifyCustomer(saved, "Your ticket has been resolved",
                "Your support ticket has been marked as resolved. If the problem continues, raise a new request on the Support page and mention " + ref(saved) + ", or contact us and we'll reopen it.",
                resolution);
        return saved;
    }

    @Transactional
    public Complaint reopen(Long ticketId, String reason) {
        Authentication auth = auth();
        Complaint ticket = find(ticketId);
        requireHandler(auth, ticket);
        if (!Complaint.RESOLVED.equals(ticket.getStatus())) throw bad("Only resolved tickets can be reopened.");

        ticket.setStatus(ticket.getAssignedStaff() != null ? Complaint.IN_PROGRESS : Complaint.OPEN);
        ticket.setResolvedAt(null);
        // A reopened ticket gets a fresh SLA window from now.
        ticket.setSlaDueAt(LocalDateTime.now().plusHours(slaHours(ticket.getPriority())));
        Complaint saved = complaintRepository.save(ticket);

        String why = reason == null || reason.isBlank() ? null : reason.trim();
        record(saved, "REOPENED", Complaint.RESOLVED, saved.getStatus(), why, false);
        auditLogService.logAction("TICKET_REOPENED", ref(saved) + " reopened for: " + saved.getCustomer().getName());
        notifyCustomer(saved, "Your ticket has been reopened",
                "Your support ticket has been reopened and our team will continue working on it.", why);
        return saved;
    }

    //--------DELETE----------------------------------------------------
    @Transactional
    public void delete(Long ticketId) {
        Complaint ticket = find(ticketId);
        eventRepository.deleteByTicketId(ticketId);
        complaintTriageService.deleteFor(ticketId);
        complaintRepository.delete(ticket);
        auditLogService.logAction("TICKET_DELETED", "Deleted " + ref(ticket) + " belonging to: " + ticket.getCustomer().getName());
    }

    // --- Automatic escalation ----------------------------------------------------

    // Every 15 minutes: any open ticket past its SLA is escalated — priority goes up
    // one level, a new SLA window starts, and Customer Relations plus the owning
    // desk are emailed. Repeats on every further breach.
    @Scheduled(cron = "0 */15 * * * *")
    @Transactional
    public void escalateOverdueTickets() {
        LocalDateTime now = LocalDateTime.now();
        for (Complaint ticket : complaintRepository.findByStatusNot(Complaint.RESOLVED)) {
            if (ticket.getSlaDueAt() == null) {
                // Tickets from before SLAs existed get a fresh window instead of all
                // escalating (and emailing) at once on the first run.
                LocalDateTime due = ticket.getDateReported().plusHours(slaHours(ticket.getPriority()));
                ticket.setSlaDueAt(due.isBefore(now) ? now.plusHours(slaHours(ticket.getPriority())) : due);
                ticket.setEscalationLevel(ticket.getEscalationLevel()); // null -> 0
                complaintRepository.save(ticket);
                continue;
            }
            if (ticket.getSlaDueAt().isAfter(now)) continue;

            String before = ticket.getPriority();
            String after = PRIORITIES.get(Math.min(PRIORITIES.indexOf(before) + 1, PRIORITIES.size() - 1));
            int level = ticket.getEscalationLevel() + 1;

            ticket.setEscalationLevel(level);
            ticket.setEscalatedAt(now);
            ticket.setPriority(after);
            ticket.setSlaDueAt(now.plusHours(slaHours(after)));
            Complaint saved = complaintRepository.save(ticket);

            record(saved, "ESCALATED", before, after, "SLA breached — escalation level " + level, true);
            auditLogService.logAction("TICKET_ESCALATED", ref(saved) + " breached its SLA; escalated to level " + level + " (" + after + ")");
            alertStaff(saved, level);
        }
    }

    // --- Reports -----------------------------------------------------------------

    public Map<String, Object> report(int days) {
        int window = Math.max(1, Math.min(days, 365));
        LocalDateTime since = LocalDate.now().minusDays(window - 1L).atStartOfDay();
        List<Complaint> tickets = complaintRepository.findByDateReportedAfter(since);
        List<Complaint> backlog = complaintRepository.findByStatusNot(Complaint.RESOLVED);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periodDays", window);
        out.put("since", since.toLocalDate().toString());
        out.put("totalTickets", tickets.size());
        out.put("byStatus", countBy(tickets, Complaint::getStatus));
        out.put("byPriority", countBy(tickets, Complaint::getPriority));

        // Resolution time for tickets raised in the period that are now resolved.
        List<Complaint> resolved = tickets.stream()
                .filter(t -> Complaint.RESOLVED.equals(t.getStatus()) && t.getResolvedAt() != null).toList();
        out.put("resolvedCount", resolved.size());
        out.put("avgResolutionHours", avgHours(resolved));
        out.put("resolvedWithoutEscalation", resolved.stream()
                .filter(t -> t.getEscalationLevel() == 0).count());

        Map<String, Map<String, Object>> byCategory = new TreeMap<>();
        tickets.stream().collect(Collectors.groupingBy(t -> t.getCategory() == null ? "GENERAL" : t.getCategory()))
                .forEach((cat, list) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("count", list.size());
                    row.put("open", list.stream().filter(t -> !Complaint.RESOLVED.equals(t.getStatus())).count());
                    row.put("avgResolutionHours", avgHours(list.stream()
                            .filter(t -> Complaint.RESOLVED.equals(t.getStatus()) && t.getResolvedAt() != null).toList()));
                    byCategory.put(cat, row);
                });
        out.put("byCategory", byCategory);

        // Daily volume, one entry per day including zero days, for a trend chart.
        Map<LocalDate, Long> perDay = tickets.stream()
                .collect(Collectors.groupingBy(t -> t.getDateReported().toLocalDate(), Collectors.counting()));
        List<Map<String, Object>> daily = new ArrayList<>();
        for (int i = 0; i < window; i++) {
            LocalDate d = since.toLocalDate().plusDays(i);
            daily.add(Map.of("date", d.toString(), "count", perDay.getOrDefault(d, 0L)));
        }
        out.put("dailyVolume", daily);

        // Repeat complainants: customers with 2+ tickets in the period.
        List<Map<String, Object>> repeat = tickets.stream()
                .collect(Collectors.groupingBy(t -> t.getCustomer().getCustomerID()))
                .values().stream()
                .filter(list -> list.size() >= 2)
                .sorted((a, b) -> b.size() - a.size())
                .limit(10)
                .map(list -> {
                    CustomerProfile c = list.get(0).getCustomer();
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("customerId", c.getCustomerID());
                    row.put("name", c.getName());
                    row.put("vehicleRegNo", c.getVehicleRegNo());
                    row.put("ticketCount", list.size());
                    row.put("openCount", list.stream().filter(t -> !Complaint.RESOLVED.equals(t.getStatus())).count());
                    return row;
                }).toList();
        out.put("repeatCustomers", repeat);

        // Live backlog (regardless of period).
        out.put("openBacklog", backlog.size());
        out.put("escalatedOpen", backlog.stream().filter(Complaint::isEscalated).count());
        out.put("slaBreachedOpen", backlog.stream().filter(Complaint::isSlaBreached).count());
        out.put("urgentOpen", backlog.stream().filter(t -> "URGENT".equals(t.getPriority())).count());
        out.put("unassignedOpen", backlog.stream().filter(t -> t.getAssignedStaff() == null).count());
        out.put("resolvedToday", complaintRepository.countByResolvedAtAfter(LocalDate.now().atStartOfDay()));
        return out;
    }

    // --- helpers -------------------------------------------------------------------

    private int slaHours(String priority) {
        return switch (priority == null ? "MEDIUM" : priority) {
            case "URGENT" -> slaUrgent;
            case "HIGH" -> slaHigh;
            case "LOW" -> slaLow;
            default -> slaMedium;
        };
    }

    private void record(Complaint ticket, String action, String from, String to, String note, boolean internal) {
        ComplaintEvent e = new ComplaintEvent();
        e.setComplaint(ticket);
        e.setAction(action);
        e.setFromValue(from);
        e.setToValue(to);
        e.setNote(note);
        e.setInternalOnly(internal);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        e.setPerformedBy(auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())
                ? auth.getName() : "SYSTEM_AUTO");
        eventRepository.save(e);
    }

    private void notifyCustomer(Complaint ticket, String headline, String message, String note) {
        CustomerProfile c = ticket.getCustomer();
        String desk = ticket.getAssignedStaff() != null ? ticket.getAssignedStaff() : CRO_DESK;
        EmailTemplates.Email mail = EmailTemplates.ticketUpdate(c.getName(), ref(ticket), headline, message,
                ticket.getStatus().replace('_', ' '), desk, note);
        emailService.sendHtmlEmail(c.getEmail(), mail.subject(), mail.html(), mail.text());
    }

    private void alertStaff(Complaint ticket, int level) {
        Set<String> roles = new HashSet<>(List.of("CUSTOMER_RELATIONS_OFFICER", "SUPER_ADMIN"));
        DESK_BY_ROLE.forEach((role, desk) -> { if (desk.equals(ticket.getAssignedStaff())) roles.add(role); });

        EmailTemplates.Email mail = EmailTemplates.ticketEscalated(ref(ticket), ticket.getCustomer().getName(),
                ticket.getCategory(), ticket.getPriority(), level, ticket.getAssignedStaff(),
                ticket.getDateReported().format(WHEN), ticket.getIssueDescription());
        roles.stream()
                .flatMap(r -> userAccountRepository.findByRoleIgnoreCase(r).stream())
                .filter(UserAccount::isAccountEnabled)
                .map(UserAccount::getEmail)
                .distinct()
                .forEach(email -> emailService.sendHtmlEmail(email, mail.subject(), mail.html(), mail.text()));
    }

    private void requireHandler(Authentication auth, Complaint ticket) {
        if (hasAnyRole(auth, FULL_ACCESS)) return;
        String desk = deskOf(auth);
        if (desk == null || !desk.equals(ticket.getAssignedStaff())) {
            throw forbidden("This ticket is assigned to another department.");
        }
    }

    private static String deskOf(Authentication auth) {
        return auth.getAuthorities().stream()
                .map(a -> DESK_BY_ROLE.get(a.getAuthority()))
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    private Complaint find(Long id) {
        return complaintRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket not found."));
    }

    private static Map<String, Long> countBy(List<Complaint> list, java.util.function.Function<Complaint, String> key) {
        return list.stream().collect(Collectors.groupingBy(t -> Objects.requireNonNullElse(key.apply(t), "UNKNOWN"),
                TreeMap::new, Collectors.counting()));
    }

    private static Double avgHours(List<Complaint> resolved) {
        if (resolved.isEmpty()) return null;
        double avgMinutes = resolved.stream()
                .mapToLong(t -> Duration.between(t.getDateReported(), t.getResolvedAt()).toMinutes())
                .average().orElse(0);
        return Math.round(avgMinutes / 6.0) / 10.0; // hours, 1 decimal place
    }

    private static Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private static boolean hasRole(Authentication auth, String role) {
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(role));
    }

    private static boolean hasAnyRole(Authentication auth, Set<String> roles) {
        return auth.getAuthorities().stream().anyMatch(a -> roles.contains(a.getAuthority()));
    }

    private static String upper(String s) {
        return s == null ? null : s.trim().toUpperCase();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
