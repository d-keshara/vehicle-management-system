package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import com.lankaautocare.api.security.SignupRules;
import com.lankaautocare.api.util.EmailTemplates;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

// Service Booking & Job Management (proposal Function 2): slot-based booking,
// technician/bay assignment tied to the roster, a strict job status flow with a
// timeline and customer emails, cancel/reschedule, and vehicle service history.
@Service
public class ServiceBookingService {

    private static final Set<String> MANAGERS = Set.of("SERVICE_CENTER_MANAGER", "SUPER_ADMIN", "SYSTEM_ADMIN");
    // Front desk can book, cancel and reschedule on a customer's behalf.
    private static final Set<String> FRONT_DESK = Set.of("CUSTOMER_RELATIONS_OFFICER");
    private static final List<String> ACTIVE = List.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED, ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED);
    private static final int LONGEST_JOB_HOURS = 8;
    // A customer can hold this many upcoming bookings at once (one per vehicle), so a
    // single account can't fill the workshop's slots. Staff walk-ins aren't limited.
    private static final int MAX_OPEN_CUSTOMER_BOOKINGS = 3;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a");

    @Autowired private ServiceBookingRepository serviceBookingRepository;
    @Autowired private BookingEventRepository eventRepository;
    @Autowired private ServicePackageRepository packageRepository;
    @Autowired private SparePartService sparePartService;
    @Autowired private AuditLogService auditLogService;
    @Autowired private PricingRuleRepository pricingRuleRepository;
    @Autowired private InvoiceService invoiceService;
    @Autowired private CustomerProfileService customerProfileService;
    @Autowired private CustomerProfileRepository customerProfileRepository;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private StaffShiftRepository shiftRepository;
    @Autowired private StaffLeaveRepository leaveRepository;
    @Autowired private EmailService emailService;

    @Value("${autocare.roster.bays:Bay 1 - Hydraulic Lift,Bay 2 - Alignment & Suspension,Bay 3 - Electrical Diagnostics,Bay 4 - Quick Express Lube}")
    private List<String> bays;
    @Value("${autocare.booking.open-hour:8}") private int openHour;
    @Value("${autocare.booking.close-hour:18}") private int closeHour;
    @Value("${autocare.booking.slot-minutes:60}") private int slotMinutes;
    @Value("${autocare.booking.min-lead-minutes:60}") private int minLeadMinutes;
    @Value("${autocare.booking.max-days-ahead:60}") private int maxDaysAhead;
    @Value("${autocare.booking.change-cutoff-hours:12}") private int changeCutoffHours;

    public record BookingRequest(String vehicleRegNo, Long packageId, String preferredDate, String customerNotes,
                                 String managerNotes, String assignedServiceBay, String technicianUsername,
                                 String customerName, String customerPhone) {}
    public record AssignRequest(String technicianUsername, String bay, String managerNotes) {}

    public static String ref(ServiceBooking b) {
        return "JOB-" + b.getBookingID();
    }

    // --- Booking ------------------------------------------------------------------

    @Transactional
    public ServiceBooking createBooking(BookingRequest req) {
        Authentication auth = auth();
        boolean isCustomer = hasRole(auth, "CUSTOMER");
        ServicePackage pkg = packageRepository.findById(req.packageId() == null ? -1L : req.packageId())
                .filter(ServicePackage::isActive)
                .orElseThrow(() -> bad("Please choose an available service package."));

        ServiceBooking b = new ServiceBooking();
        b.setVehicleRegNo(normaliseVehicle(req.vehicleRegNo()));
        b.setServicePackage(pkg.getName());
        b.setPackageId(pkg.getPackageId());
        b.setQuotedPrice(pkg.getPrice());
        b.setDurationMinutes(pkg.getDurationMinutes());
        b.setStatus(ServiceBooking.PENDING);

        if (isCustomer) {
            LocalDateTime when = parseWhen(req.preferredDate());
            requireBookableSlot(when, pkg.getDurationMinutes(), null);
            // Another car (e.g. a family one) is fine, but not one registered to a different
            // customer: the job, bill and points would land on the wrong account.
            customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(b.getVehicleRegNo())
                    .filter(owner -> !auth.getName().equals(owner.getUsername()))
                    .ifPresent(owner -> { throw bad(b.getVehicleRegNo() + " is registered to another customer. Book your own vehicle, or ask the service center for help."); });
            List<ServiceBooking> open = serviceBookingRepository.findByCustomerUsernameOrderByPreferredDateDesc(auth.getName()).stream()
                    .filter(o -> Set.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED).contains(o.getStatus())).toList();
            if (open.stream().anyMatch(o -> b.getVehicleRegNo().equalsIgnoreCase(o.getVehicleRegNo())))
                throw bad(b.getVehicleRegNo() + " already has an upcoming booking. Change that one instead of booking again.");
            if (open.size() >= MAX_OPEN_CUSTOMER_BOOKINGS)
                throw bad("You already have " + open.size() + " upcoming bookings. Please wait until one is done, or cancel one, before booking another.");
            b.setPreferredDate(when);
            b.setCustomerUsername(auth.getName());
            b.setCustomerNotes(trim(req.customerNotes(), 500));
        } else {
            // Walk-in / phone booking by staff: any time (defaults to now), no slot grid.
            LocalDateTime when = isBlank(req.preferredDate()) ? LocalDateTime.now().withSecond(0).withNano(0) : parseWhen(req.preferredDate());
            if (when.isBefore(LocalDateTime.now().minusHours(1))) throw bad("A job can't be booked in the past.");
            b.setPreferredDate(when);
            b.setCustomerNotes(trim(req.customerNotes(), 500));
            b.setManagerNotes(trim(req.managerNotes(), 1000));
            // Link to the customer's web account when the vehicle is on file, so it
            // shows in their garage, history and loyalty points.
            customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(b.getVehicleRegNo())
                    .map(CustomerProfile::getUsername).ifPresent(b::setCustomerUsername);

            // Without an account the name typed here is the only way to tell
            // whose car it is, so it's required; the phone is optional.
            String name = SignupRules.tidyName(req.customerName());
            String phone = SignupRules.tidyPhone(req.customerPhone());
            if (b.getCustomerUsername() == null && isBlank(name))
                throw bad("Enter the customer's name — this vehicle isn't linked to a registered customer.");
            if (!isBlank(name)) {
                String problem = SignupRules.problemWithFullName(name);
                if (problem != null) throw bad(problem);
                b.setWalkInName(name);
            }
            if (!isBlank(phone)) {
                String problem = SignupRules.problemWithPhone(phone);
                if (problem != null) throw bad(problem);
                b.setWalkInPhone(phone);
            }
        }

        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "BOOKED", null, saved.getStatus(), isCustomer ? "Booked online" : "Job card opened by " + auth.getName());
        auditLogService.logAction(isCustomer ? "ONLINE_BOOKING" : "JOB_CREATED",
                (isCustomer ? "Customer " : "Staff ") + auth.getName() + " booked " + ref(saved) + " (" + saved.getServicePackage() + ") for " + saved.getVehicleRegNo()
                        + " on " + saved.getPreferredDate().format(WHEN));

        // Staff can confirm straight away by assigning a technician and bay.
        if (!isCustomer && hasAnyRole(auth, MANAGERS) && !isBlank(req.technicianUsername()) && !isBlank(req.assignedServiceBay())) {
            return assign(saved.getBookingID(), new AssignRequest(req.technicianUsername(), req.assignedServiceBay(), null));
        }
        notifyCustomer(saved, "We've received your booking",
                "Thank you for booking with us. The workshop will confirm your appointment and assign a technician shortly.", null);
        return saved;
    }

    // For the new-job form: is this vehicle a registered customer's? Then the
    // job links to their account and no name needs typing.
    public Map<String, Object> vehicleOwner(String vehicleRegNo) {
        String v = vehicleRegNo == null ? "" : vehicleRegNo.trim().toUpperCase().replaceAll("\\s+", " ");
        Optional<CustomerProfile> owner = v.length() < 3 ? Optional.empty() : customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(v);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("registered", owner.isPresent());
        owner.ifPresent(p -> out.put("name", p.getName()));
        return out;
    }

    // Free slots for a day, for the customer booking page.
    public List<Map<String, Object>> availability(LocalDate date, Long packageId) {
        ServicePackage pkg = packageRepository.findById(packageId == null ? -1L : packageId)
                .orElseThrow(() -> bad("Choose a service package first."));
        List<Map<String, Object>> slots = new ArrayList<>();
        LocalDateTime earliest = LocalDateTime.now().plusMinutes(minLeadMinutes);
        for (LocalDateTime t = date.atTime(openHour, 0); !t.plusMinutes(pkg.getDurationMinutes()).isAfter(date.atTime(closeHour, 0)); t = t.plusMinutes(slotMinutes)) {
            int used = overlapping(t, t.plusMinutes(pkg.getDurationMinutes()), null).size();
            int remaining = Math.max(0, bays.size() - used);
            Map<String, Object> slot = new LinkedHashMap<>();
            slot.put("time", t.toString());
            slot.put("remaining", remaining);
            slot.put("available", remaining > 0 && !t.isBefore(earliest) && !date.isAfter(LocalDate.now().plusDays(maxDaysAhead)));
            slots.add(slot);
        }
        return slots;
    }

    public Map<String, Object> bookingRules() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("openHour", openHour);
        out.put("closeHour", closeHour);
        out.put("slotMinutes", slotMinutes);
        out.put("maxDaysAhead", maxDaysAhead);
        out.put("changeCutoffHours", changeCutoffHours);
        out.put("bays", bays);
        return out;
    }

    // --- Reading --------------------------------------------------------------------

    public List<ServiceBooking> getAllBookings() {
        return serviceBookingRepository.findAll();
    }

    public List<ServiceBooking> myBookings() {
        return serviceBookingRepository.findByCustomerUsernameOrderByPreferredDateDesc(auth().getName());
    }

    // A technician's assigned jobs (active ones plus the last few finished).
    public List<ServiceBooking> myJobs() {
        return serviceBookingRepository.findByAssignedTechnicianUsernameOrderByPreferredDateAsc(auth().getName());
    }

    public List<ServiceBooking> getActiveWorkshopJobs() {
        return serviceBookingRepository.findByStatusIn(List.of(ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED, "IN_BAY", "INSPECTING", "WASHING"));
    }

    // Past completed work on a vehicle, for diagnosis (proposal: technician views service history).
    public List<ServiceBooking> vehicleHistory(String regNo) {
        return serviceBookingRepository.findByVehicleRegNoIgnoreCaseAndStatusInOrderByPreferredDateDesc(
                normaliseVehicle(regNo), List.of(ServiceBooking.COMPLETED, ServiceBooking.PAID));
    }

    public List<BookingEvent> timeline(Long id) {
        ServiceBooking b = find(id);
        Authentication auth = auth();
        if (hasRole(auth, "CUSTOMER") && !auth.getName().equals(b.getCustomerUsername())) throw forbidden("This isn't your booking.");
        return eventRepository.findByBookingBookingIDOrderByCreatedAtAsc(id);
    }

    // Technicians the manager can pick for a job, with roster/leave/clash flags, and bay availability.
    public Map<String, Object> assignmentOptions(Long id) {
        requireManager();
        ServiceBooking b = find(id);
        LocalDateTime start = b.getPreferredDate(), end = b.getScheduledEnd();
        List<ServiceBooking> clashes = overlapping(start, end, id);

        List<Map<String, Object>> techs = new ArrayList<>();
        for (UserAccount u : userAccountRepository.findByRoleIgnoreCase("TECHNICIAN")) {
            if (!u.isAccountEnabled()) continue;
            Optional<StaffShift> shift = rosteredShift(u.getUsername(), start);
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("username", u.getUsername());
            t.put("fullName", u.getFullName());
            t.put("shift", shift.map(StaffShift::getShiftType).orElse(null));
            t.put("rosteredBay", shift.map(StaffShift::getAssignment).orElse(null));
            t.put("onLeave", onLeave(u.getUsername(), start.toLocalDate()));
            t.put("busyWith", clashes.stream().filter(c -> u.getUsername().equals(c.getAssignedTechnicianUsername())).map(ServiceBookingService::ref).findFirst().orElse(null));
            t.put("available", shift.isPresent() && !(Boolean) t.get("onLeave") && t.get("busyWith") == null);
            techs.add(t);
        }
        techs.sort(Comparator.comparing((Map<String, Object> t) -> !(Boolean) t.get("available")).thenComparing(t -> (String) t.get("fullName")));

        List<Map<String, Object>> bayOptions = bays.stream().map(bay -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bay", bay);
            m.put("busyWith", clashes.stream().filter(c -> bay.equals(c.getAssignedServiceBay())).map(ServiceBookingService::ref).findFirst().orElse(null));
            return m;
        }).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("technicians", techs);
        out.put("bays", bayOptions);
        return out;
    }

    // --- Workflow -------------------------------------------------------------------

    @Transactional
    public ServiceBooking assign(Long id, AssignRequest req) {
        requireManager();
        ServiceBooking b = find(id);
        // A job already under way can be allocated only if it never was (jobs from
        // before allocation was recorded); it stays in its current status.
        boolean unallocatedInProgress = b.getAssignedBy() == null
                && Set.of(ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED).contains(b.getStatus());
        if (!unallocatedInProgress && !Set.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED).contains(b.getStatus())) {
            throw bad("Only pending or confirmed bookings can be (re)assigned.");
        }
        if (unallocatedInProgress) return allocateInProgress(b, req);
        UserAccount tech = validateAssignment(b, req.technicianUsername(), req.bay());
        String from = b.getStatus();
        boolean reassigned = ServiceBooking.CONFIRMED.equals(from);

        b.setAssignedTechnicianUsername(tech.getUsername());
        b.setTechnicianName(tech.getFullName());
        b.setAssignedServiceBay(normaliseBay(req.bay()));
        b.setAssignedBy(auth().getName());
        b.setAssignedAt(LocalDateTime.now());
        if (!isBlank(req.managerNotes())) b.setManagerNotes(trim(req.managerNotes(), 1000));
        b.setStatus(ServiceBooking.CONFIRMED);
        ServiceBooking saved = serviceBookingRepository.save(b);

        record(saved, reassigned ? "REASSIGNED" : "CONFIRMED", from, ServiceBooking.CONFIRMED, tech.getFullName() + " · " + saved.getAssignedServiceBay());
        auditLogService.logAction("JOB_ASSIGNED", ref(saved) + " assigned to " + tech.getFullName() + " in " + saved.getAssignedServiceBay());
        if (!reassigned) {
            notifyCustomer(saved, "Your appointment is confirmed",
                    "Your service appointment is confirmed. Please bring your vehicle to the workshop at the time below.", null);
        }
        return saved;
    }

    // Allocation for a job that was already in progress without one: no roster or
    // slot check (its appointment time is in the past), just a real technician and bay.
    private ServiceBooking allocateInProgress(ServiceBooking b, AssignRequest req) {
        if (isBlank(req.technicianUsername())) throw bad("Choose a technician.");
        UserAccount tech = userAccountRepository.findByUsername(req.technicianUsername().trim())
                .filter(u -> "TECHNICIAN".equals(u.getRole()) && u.isAccountEnabled())
                .orElseThrow(() -> bad("That person isn't an active technician."));
        b.setAssignedTechnicianUsername(tech.getUsername());
        b.setTechnicianName(tech.getFullName());
        b.setAssignedServiceBay(normaliseBay(req.bay()));
        b.setAssignedBy(auth().getName());
        b.setAssignedAt(LocalDateTime.now());
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "REASSIGNED", b.getStatus(), b.getStatus(), tech.getFullName() + " · " + saved.getAssignedServiceBay());
        auditLogService.logAction("JOB_ASSIGNED", ref(saved) + " (already in progress) allocated to " + tech.getFullName() + " in " + saved.getAssignedServiceBay());
        return saved;
    }

    // Confirmed jobs of a technician that start in [from, to) but are no longer covered
    // by the roster (approved leave, shift deleted or moved): they go back to the
    // manager's "to assign" list instead of staying with someone who isn't working then.
    // Called by RosterService after the roster change is saved; returns the job refs.
    @Transactional
    public List<String> releaseUncoveredJobs(String technicianUsername, LocalDateTime from, LocalDateTime to, String why) {
        List<String> released = new ArrayList<>();
        if (technicianUsername == null) return released;
        for (ServiceBooking b : serviceBookingRepository.findActiveNear(List.of(ServiceBooking.CONFIRMED), from, to)) {
            if (!technicianUsername.equals(b.getAssignedTechnicianUsername())) continue;
            LocalDateTime start = b.getPreferredDate();
            if (!onLeave(technicianUsername, start.toLocalDate()) && rosteredShift(technicianUsername, start).isPresent()) continue;

            String techName = b.getTechnicianName();
            clearAllocation(b);
            b.setStatus(ServiceBooking.PENDING);
            ServiceBooking saved = serviceBookingRepository.save(b);
            record(saved, "UNASSIGNED", ServiceBooking.CONFIRMED, ServiceBooking.PENDING, techName + " is no longer rostered then: " + why);
            auditLogService.logAction("JOB_UNASSIGNED", ref(saved) + " returned to the assignment queue (" + techName + ": " + why + ")");
            released.add(ref(saved));
        }
        return released;
    }

    // Technician, bay and who allocated them: all cleared together when a job goes back to the queue.
    private static void clearAllocation(ServiceBooking b) {
        b.setAssignedTechnicianUsername(null);
        b.setTechnicianName(null);
        b.setAssignedServiceBay(null);
        b.setAssignedBy(null);
        b.setAssignedAt(null);
    }

    // Work on a job needs the manager's allocation on record, whoever is asking.
    private void requireAllocated(ServiceBooking b) {
        if (b.getAssignedBy() == null || b.getAssignedTechnicianUsername() == null) {
            throw bad("The service center manager hasn't allocated a technician and bay to " + ref(b) + " yet.");
        }
    }

    @Transactional
    public ServiceBooking start(Long id) {
        ServiceBooking b = find(id);
        requireTechOrManager(b);
        if (!ServiceBooking.CONFIRMED.equals(b.getStatus())) {
            throw bad(ServiceBooking.PENDING.equals(b.getStatus()) ? "Assign a technician and bay before starting the job." : "Only confirmed jobs can be started.");
        }
        requireAllocated(b);
        if (b.getPreferredDate().toLocalDate().isAfter(LocalDate.now())) throw bad("This job is booked for " + b.getPreferredDate().format(WHEN) + " — it can't be started early.");

        b.setStatus(ServiceBooking.IN_PROGRESS);
        b.setStartedAt(LocalDateTime.now());
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "STARTED", ServiceBooking.CONFIRMED, ServiceBooking.IN_PROGRESS, null);
        auditLogService.logAction("JOB_STARTED", auth().getName() + " started " + ref(saved) + " on " + saved.getVehicleRegNo());
        notifyCustomer(saved, "Work has started on your vehicle", "Our technician has started work on your vehicle.", null);
        return saved;
    }

    @Transactional
    public ServiceBooking delay(Long id, String reason) {
        ServiceBooking b = find(id);
        requireTechOrManager(b);
        if (!ServiceBooking.IN_PROGRESS.equals(b.getStatus())) throw bad("Only jobs in progress can be marked delayed.");
        String why = trim(reason, 500);
        if (why == null || why.length() < 5) throw bad("Please tell the customer why the job is delayed.");

        b.setStatus(ServiceBooking.DELAYED);
        b.setDelayReason(why);
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "DELAYED", ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED, why);
        auditLogService.logAction("JOB_DELAYED", ref(saved) + ": " + why);
        notifyCustomer(saved, "Your service is delayed", "We're sorry — work on your vehicle is taking longer than planned.", why);
        return saved;
    }

    @Transactional
    public ServiceBooking resume(Long id) {
        ServiceBooking b = find(id);
        requireTechOrManager(b);
        if (!ServiceBooking.DELAYED.equals(b.getStatus())) throw bad("Only delayed jobs can be resumed.");
        b.setStatus(ServiceBooking.IN_PROGRESS);
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "RESUMED", ServiceBooking.DELAYED, ServiceBooking.IN_PROGRESS, null);
        return saved;
    }

    @Transactional
    public ServiceBooking completeService(Long bookingId, Map<Long, Integer> partsUsed, String technicianNotes, Double laborCharge) {
        ServiceBooking booking = find(bookingId);
        requireTechOrManager(booking);
        if (!Set.of(ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED).contains(booking.getStatus())) {
            throw bad("Only jobs in progress can be completed.");
        }
        requireAllocated(booking);
        if (laborCharge != null && (laborCharge < 0 || laborCharge > 1_000_000)) throw bad("Labour charge must be between 0 and Rs. 1,000,000.");
        // A technician may add labour but not charge less than the package price the
        // customer was quoted; only a manager can discount it.
        boolean manager = hasAnyRole(auth(), MANAGERS);
        double quoted = booking.getQuotedPrice() != null ? booking.getQuotedPrice() : 0.0;
        if (!manager && laborCharge != null && laborCharge < quoted) {
            throw bad("Labour can't be less than the quoted Rs. " + String.format("%,.2f", quoted) + ". Ask the service center manager to approve a lower charge.");
        }
        String from = booking.getStatus();

        double baseCost = 0.0;
        StringBuilder summaryBuilder = new StringBuilder();
        String techName = auth().getName();

        // 1. Calculate Raw Parts Cost
        if (partsUsed != null && !partsUsed.isEmpty()) {
            for (Map.Entry<Long, Integer> entry : partsUsed.entrySet()) {
                Long partId = entry.getKey();
                int qty = entry.getValue();
                if (qty <= 0) throw bad("Part quantities must be positive.");

                SparePart usedPart = sparePartService.deductStock(partId, qty, StockMovement.JOB_USAGE, ref(booking));
                double lineCost = usedPart.getUnitPrice().doubleValue() * qty;
                baseCost += lineCost;

                summaryBuilder.append(qty).append("x ").append(usedPart.getName())
                        .append(" (@ Rs.").append(usedPart.getUnitPrice()).append(")\n");

                auditLogService.logAction("INVENTORY_DEDUCTED", "Workshop used " + qty + "x [" + usedPart.getPartCode() + "] " + usedPart.getName() + " for " + ref(booking) + ". Pulled by: " + techName);
            }
        }

        // 2. Labour: the package price unless the technician enters a different charge.
        double labour = laborCharge != null ? laborCharge : (booking.getQuotedPrice() != null ? booking.getQuotedPrice() : 0.0);
        baseCost += labour;
        booking.setLaborCharge(labour);
        if (labour > 0) summaryBuilder.append("\nService / Labour (").append(booking.getServicePackage()).append("): Rs.").append(String.format("%.2f", labour)).append("\n");

        // A job with nothing to bill would be marked paid straight away, so a technician
        // can't close one; a manager can (goodwill / warranty work) and it is logged.
        if (baseCost <= 0) {
            if (!manager) throw bad("This job has no labour or parts to bill. Ask the service center manager to close it as a no-charge job.");
            auditLogService.logAction("JOB_NO_CHARGE", ref(booking) + " (" + booking.getVehicleRegNo() + ") completed with no charge by " + techName);
        }

        // 3. ENTERPRISE PRICING ENGINE (TAX & DISCOUNT CALCULATION)
        List<PricingRule> activeRules = pricingRuleRepository.findByIsActiveTrue();
        double totalDiscountPercent = 0.0;
        double totalTaxPercent = 0.0;

        for (PricingRule rule : activeRules) {
            if ("DISCOUNT".equalsIgnoreCase(rule.getRuleType())) {
                totalDiscountPercent += rule.getPercentage();
            } else if ("TAX".equalsIgnoreCase(rule.getRuleType())) {
                totalTaxPercent += rule.getPercentage();
            }
        }

        double discountAmount = baseCost * (totalDiscountPercent / 100.0);
        double taxableAmount = baseCost - discountAmount;
        double taxAmount = taxableAmount * (totalTaxPercent / 100.0);
        double finalNetTotal = taxableAmount + taxAmount;

        // 4. WRITE STRICT ACCOUNTING COLUMNS TO DATABASE
        booking.setSubTotal(baseCost);
        booking.setDiscountAmount(discountAmount);
        booking.setTaxAmount(taxAmount);
        booking.setNetTotal(finalNetTotal);
        booking.setTotalPartsCost(finalNetTotal); // Kept for backward compatibility with frontend charts

        // 5. Generate Readable Itemized Receipt
        summaryBuilder.append("\n--- FINANCIAL BREAKDOWN ---\n");
        summaryBuilder.append("Subtotal: Rs.").append(String.format("%.2f", baseCost)).append("\n");
        if (totalDiscountPercent > 0) {
            summaryBuilder.append("Discount (").append(totalDiscountPercent).append("%): -Rs.").append(String.format("%.2f", discountAmount)).append("\n");
        }
        if (totalTaxPercent > 0) {
            summaryBuilder.append("Tax (").append(totalTaxPercent).append("%): +Rs.").append(String.format("%.2f", taxAmount)).append("\n");
        }
        summaryBuilder.append("Net Billed Amount: Rs.").append(String.format("%.2f", finalNetTotal)).append("\n");

        booking.setPartsUsedSummary(summaryBuilder.toString());
        booking.setTechnicianNotes(trim(technicianNotes, 5000));
        booking.setStatus(ServiceBooking.COMPLETED);
        booking.setCompletedAt(LocalDateTime.now());

        ServiceBooking completed = serviceBookingRepository.save(booking);
        record(completed, "COMPLETED", from, ServiceBooking.COMPLETED, "Net total Rs." + String.format("%.2f", finalNetTotal));
        auditLogService.logAction("JOB_COMPLETED", "Completed " + ref(completed) + " for " + booking.getVehicleRegNo() + ". Net Total: Rs." + String.format("%.2f", finalNetTotal));
        // The bill: payment (and marking the job PAID, loyalty points) happens in InvoiceService.
        invoiceService.ensureInvoiceForBooking(completed);
        notifyCustomer(completed, "Your vehicle is ready for pickup",
                "Good news — the work on your vehicle is complete and it's ready to collect. You can pay at the counter or online from My Garage.",
                completed.getTechnicianNotes());
        return completed;
    }

    // Customers: their own pending/confirmed booking, up to the cut-off.
    // Front desk: pending/confirmed. Managers: anything not finished (reason required).
    @Transactional
    public ServiceBooking cancel(Long id, String reason) {
        Authentication auth = auth();
        ServiceBooking b = find(id);
        String why = trim(reason, 500);
        boolean manager = hasAnyRole(auth, MANAGERS);

        if (hasRole(auth, "CUSTOMER")) {
            requireOwnChangeable(b);
        } else if (manager) {
            if (!b.isActive()) throw bad("This job can no longer be cancelled.");
            if (why == null || why.length() < 3) throw bad("Please give a reason for cancelling.");
        } else if (hasAnyRole(auth, FRONT_DESK)) {
            if (!Set.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED).contains(b.getStatus())) throw bad("Only upcoming bookings can be cancelled from the front desk.");
        } else {
            throw forbidden("You can't cancel bookings.");
        }

        String from = b.getStatus();
        b.setStatus(ServiceBooking.CANCELLED);
        b.setCancelReason(why);
        b.setCancelledBy(auth.getName());
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "CANCELLED", from, ServiceBooking.CANCELLED, why);
        auditLogService.logAction("JOB_CANCELLED", auth.getName() + " cancelled " + ref(saved) + " (" + saved.getVehicleRegNo() + ")" + (why != null ? ": " + why : ""));
        notifyCustomer(saved, "Your booking has been cancelled",
                hasRole(auth, "CUSTOMER") ? "As requested, your service booking has been cancelled." : "Your service booking has been cancelled by the workshop.", why);
        return saved;
    }

    // Moving a booking frees its technician and bay; the workshop re-confirms it.
    @Transactional
    public ServiceBooking reschedule(Long id, String newTime) {
        Authentication auth = auth();
        ServiceBooking b = find(id);
        boolean customer = hasRole(auth, "CUSTOMER");
        if (customer) requireOwnChangeable(b);
        else if (!hasAnyRole(auth, MANAGERS) && !hasAnyRole(auth, FRONT_DESK)) throw forbidden("You can't reschedule bookings.");
        if (!Set.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED).contains(b.getStatus())) throw bad("Only upcoming bookings can be rescheduled.");

        LocalDateTime when = parseWhen(newTime);
        if (customer) requireBookableSlot(when, b.getEffectiveDurationMinutes(), b.getBookingID());
        else if (when.isBefore(LocalDateTime.now())) throw bad("Choose a future time.");
        if (when.equals(b.getPreferredDate())) throw bad("That's the current appointment time.");

        String from = b.getStatus();
        LocalDateTime old = b.getPreferredDate();
        b.setPreferredDate(when);
        clearAllocation(b);
        b.setStatus(ServiceBooking.PENDING);
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "RESCHEDULED", from, ServiceBooking.PENDING, "From " + old.format(WHEN) + " to " + when.format(WHEN));
        auditLogService.logAction("JOB_RESCHEDULED", auth.getName() + " moved " + ref(saved) + " to " + when.format(WHEN));
        notifyCustomer(saved, "Your booking has been rescheduled",
                "Your appointment has moved to the new time below. The workshop will re-confirm your technician shortly.", null);
        return saved;
    }

    @Transactional
    public ServiceBooking requeue(Long id) {
        requireManager();
        ServiceBooking b = find(id);
        if (!ServiceBooking.CANCELLED.equals(b.getStatus())) throw bad("Only cancelled jobs can be re-queued.");
        if (b.getPreferredDate().isBefore(LocalDateTime.now())) b.setPreferredDate(LocalDateTime.now().withSecond(0).withNano(0));
        b.setStatus(ServiceBooking.PENDING);
        b.setCancelReason(null);
        b.setCancelledBy(null);
        clearAllocation(b);
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "REQUEUED", ServiceBooking.CANCELLED, ServiceBooking.PENDING, null);
        return saved;
    }

    // Final step: the vehicle leaves the workshop. Only once the bill is fully paid,
    // so a job can't be closed off with money still owed.
    @Transactional
    public ServiceBooking handOver(Long id) {
        Authentication auth = auth();
        if (!hasAnyRole(auth, MANAGERS) && !hasAnyRole(auth, FRONT_DESK)) throw forbidden("Only the service center manager or front desk can hand a vehicle over.");
        ServiceBooking b = find(id);
        if (ServiceBooking.COMPLETED.equals(b.getStatus())) throw bad(ref(b) + " hasn't been paid yet — the bill must be settled before the vehicle is released.");
        if (!ServiceBooking.PAID.equals(b.getStatus())) throw bad("Only completed, paid jobs can be handed over.");
        if (b.getHandedOverAt() != null) throw bad(ref(b) + " was already handed over.");

        b.setHandedOverAt(LocalDateTime.now());
        b.setHandedOverBy(auth.getName());
        ServiceBooking saved = serviceBookingRepository.save(b);
        record(saved, "HANDED_OVER", ServiceBooking.PAID, ServiceBooking.PAID, null);
        auditLogService.logAction("VEHICLE_HANDED_OVER", ref(saved) + " (" + saved.getVehicleRegNo() + ") released to the customer by " + auth.getName());
        return saved;
    }

    @Transactional
    public void deleteBooking(Long bookingId) {
        requireManager();
        ServiceBooking booking = find(bookingId);
        if (!ServiceBooking.CANCELLED.equals(booking.getStatus())) throw bad("Only cancelled bookings can be deleted.");
        eventRepository.deleteByBookingId(bookingId);
        serviceBookingRepository.delete(booking);
        auditLogService.logAction("JOB_DELETED", "Deleted cancelled " + ref(booking) + " for vehicle: " + booking.getVehicleRegNo());
    }

    // Bring older jobs in line with the stricter flow (runs after the invoice backfill):
    //  - an open job counts as allocated only if a manager's confirmation is on its
    //    timeline; anything else must be allocated by the manager before work continues;
    //  - jobs paid before hand-over was tracked are treated as already released.
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(2)
    @Transactional
    public void backfillAllocationsAndHandovers() {
        int linked = 0, released = 0;
        for (ServiceBooking b : serviceBookingRepository.findByStatusIn(List.of(ServiceBooking.CONFIRMED, ServiceBooking.IN_PROGRESS, ServiceBooking.DELAYED))) {
            if (b.getAssignedBy() != null) continue;
            Optional<BookingEvent> confirmation = eventRepository.findByBookingBookingIDOrderByCreatedAtAsc(b.getBookingID()).stream()
                    .filter(e -> Set.of("CONFIRMED", "REASSIGNED").contains(e.getAction()))
                    .reduce((first, second) -> second);
            if (confirmation.isPresent() && b.getAssignedTechnicianUsername() != null) {
                b.setAssignedBy(confirmation.get().getPerformedBy());
                b.setAssignedAt(confirmation.get().getCreatedAt());
                serviceBookingRepository.save(b);
                linked++;
            }
        }
        for (ServiceBooking b : serviceBookingRepository.findByStatusIn(List.of(ServiceBooking.PAID))) {
            if (b.getCompletedAt() != null) continue;
            // An old job whose bill was re-opened and then really paid is not "already
            // released": it waits for a hand-over like any other paid job.
            boolean billReopened = eventRepository.findByBookingBookingIDOrderByCreatedAtAsc(b.getBookingID()).stream()
                    .anyMatch(e -> "PAYMENT_REOPENED".equals(e.getAction()));
            if (billReopened) {
                if (b.getHandedOverBy() != null && b.getHandedOverBy().startsWith("SYSTEM")) {
                    b.setHandedOverAt(null);
                    b.setHandedOverBy(null);
                    serviceBookingRepository.save(b);
                }
            } else if (b.getHandedOverAt() == null) {
                b.setHandedOverAt(b.getPreferredDate());
                b.setHandedOverBy("SYSTEM (before hand-over tracking)");
                serviceBookingRepository.save(b);
                released++;
            }
        }
        if (linked + released > 0) System.out.println("Booking backfill: " + linked + " open jobs linked to their manager allocation, " + released + " old paid jobs marked as handed over.");
    }

    // --- helpers -------------------------------------------------------------------------

    // The technician must be rostered for the job's start time, not on leave, and
    // free; the bay must exist and be free for the job's whole window.
    private UserAccount validateAssignment(ServiceBooking b, String technicianUsername, String rawBay) {
        if (isBlank(technicianUsername)) throw bad("Choose a technician.");
        UserAccount tech = userAccountRepository.findByUsername(technicianUsername.trim())
                .filter(u -> "TECHNICIAN".equals(u.getRole()) && u.isAccountEnabled())
                .orElseThrow(() -> bad("That person isn't an active technician."));
        String bay = normaliseBay(rawBay);
        LocalDateTime start = b.getPreferredDate(), end = b.getScheduledEnd();

        if (onLeave(tech.getUsername(), start.toLocalDate())) throw bad(tech.getFullName() + " is on approved leave that day.");
        if (rosteredShift(tech.getUsername(), start).isEmpty()) {
            throw bad(tech.getFullName() + " isn't rostered for " + start.format(WHEN) + ". Add a shift on the roster first.");
        }
        for (ServiceBooking other : overlapping(start, end, b.getBookingID())) {
            if (tech.getUsername().equals(other.getAssignedTechnicianUsername())) {
                throw bad(tech.getFullName() + " is already on " + ref(other) + " at that time.");
            }
            if (bay.equals(other.getAssignedServiceBay())) {
                throw bad(bay + " is already booked for " + ref(other) + " at that time.");
            }
        }
        return tech;
    }

    // The technician's roster shift that covers the given moment.
    private Optional<StaffShift> rosteredShift(String username, LocalDateTime at) {
        List<StaffShift> candidates = new ArrayList<>(shiftRepository.findByStaffUsernameAndShiftDate(username, at.toLocalDate()));
        // An afternoon shift starting the previous day runs until midnight only, so same-day is enough;
        // a NIGHT shift is dated the day it starts (00:00).
        return candidates.stream()
                .filter(s -> !Set.of(StaffShift.CANCELLED, StaffShift.ABSENT).contains(s.getStatus()))
                .filter(s -> s.getScheduledStart() != null && !at.isBefore(s.getScheduledStart()) && at.isBefore(s.getScheduledEnd()))
                .findFirst();
    }

    private boolean onLeave(String username, LocalDate date) {
        return !leaveRepository.findOverlappingFor(username, Set.of(StaffLeave.APPROVED), date, date).isEmpty();
    }

    // Active bookings overlapping [start, end), optionally ignoring one booking.
    private List<ServiceBooking> overlapping(LocalDateTime start, LocalDateTime end, Long excludeId) {
        return serviceBookingRepository.findActiveNear(ACTIVE, start.minusHours(LONGEST_JOB_HOURS), end).stream()
                .filter(o -> !o.getBookingID().equals(excludeId))
                .filter(o -> o.getPreferredDate().isBefore(end) && o.getScheduledEnd().isAfter(start))
                .toList();
    }

    // Customer bookings must sit on the slot grid, within opening hours, ahead of
    // the minimum lead time, and where a bay is still free.
    private void requireBookableSlot(LocalDateTime when, int durationMinutes, Long excludeId) {
        if (when.isBefore(LocalDateTime.now().plusMinutes(minLeadMinutes))) throw bad("Please choose a time at least " + minLeadMinutes + " minutes from now.");
        if (when.toLocalDate().isAfter(LocalDate.now().plusDays(maxDaysAhead))) throw bad("Bookings open " + maxDaysAhead + " days ahead.");
        LocalDateTime open = when.toLocalDate().atTime(openHour, 0);
        if (when.isBefore(open) || when.plusMinutes(durationMinutes).isAfter(when.toLocalDate().atTime(closeHour, 0))) {
            throw bad("The workshop is open " + openHour + ":00–" + closeHour + ":00 and this service must finish by closing.");
        }
        if (Duration.between(open, when).toMinutes() % slotMinutes != 0) throw bad("Please choose one of the listed time slots.");
        if (overlapping(when, when.plusMinutes(durationMinutes), excludeId).size() >= bays.size()) {
            throw bad("That time slot is fully booked — please choose another.");
        }
    }

    private void requireOwnChangeable(ServiceBooking b) {
        if (!auth().getName().equals(b.getCustomerUsername())) throw forbidden("This isn't your booking.");
        if (!Set.of(ServiceBooking.PENDING, ServiceBooking.CONFIRMED).contains(b.getStatus())) throw bad("This booking can no longer be changed.");
        if (LocalDateTime.now().isAfter(b.getPreferredDate().minusHours(changeCutoffHours))) {
            throw bad("Bookings can be changed up to " + changeCutoffHours + " hours before the appointment. Please call the workshop.");
        }
    }

    private void requireManager() {
        if (!hasAnyRole(auth(), MANAGERS)) throw forbidden("Only the service center manager can do this.");
    }

    // The assigned technician, or a manager.
    private void requireTechOrManager(ServiceBooking b) {
        Authentication auth = auth();
        if (hasAnyRole(auth, MANAGERS)) return;
        if (hasRole(auth, "TECHNICIAN") && auth.getName().equals(b.getAssignedTechnicianUsername())) return;
        throw forbidden("This job is assigned to another technician.");
    }

    private void record(ServiceBooking b, String action, String from, String to, String note) {
        BookingEvent e = new BookingEvent();
        e.setBooking(b);
        e.setAction(action);
        e.setFromStatus(from);
        e.setToStatus(to);
        e.setNote(note);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        e.setPerformedBy(auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName()) ? auth.getName() : "SYSTEM_AUTO");
        eventRepository.save(e);
    }

    private void notifyCustomer(ServiceBooking b, String headline, String message, String note) {
        Optional<CustomerProfile> profile = b.getCustomerUsername() != null
                ? customerProfileService.findForUser(b.getCustomerUsername())
                : Optional.empty();
        if (profile.isEmpty()) profile = customerProfileRepository.findFirstByVehicleRegNoIgnoreCase(b.getVehicleRegNo());
        String email = profile.map(CustomerProfile::getEmail)
                .or(() -> b.getCustomerUsername() == null ? Optional.empty()
                        : userAccountRepository.findByUsername(b.getCustomerUsername()).map(UserAccount::getEmail))
                .orElse(null);
        if (email == null) return;
        String name = profile.map(CustomerProfile::getName).orElse("Customer");

        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"Job", ref(b)});
        rows.add(new String[]{"Vehicle", b.getVehicleRegNo()});
        rows.add(new String[]{"Service", b.getServicePackage()});
        rows.add(new String[]{"Appointment", b.getPreferredDate().format(WHEN)});
        rows.add(new String[]{"Status", b.getStatus().replace('_', ' ')});
        if (b.getAssignedServiceBay() != null) rows.add(new String[]{"Bay", b.getAssignedServiceBay()});
        if (ServiceBooking.COMPLETED.equals(b.getStatus()) && b.getNetTotal() != null) {
            rows.add(new String[]{"Amount due", "Rs. " + String.format("%,.2f", b.getNetTotal())});
        }
        EmailTemplates.Email mail = EmailTemplates.bookingUpdate(name, ref(b), headline, message, rows.toArray(new String[0][]), note);
        emailService.sendHtmlEmail(email, mail.subject(), mail.html(), mail.text());
    }

    private ServiceBooking find(Long id) {
        return serviceBookingRepository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found."));
    }

    private String normaliseBay(String raw) {
        if (isBlank(raw)) throw bad("Choose a service bay.");
        return bays.stream().filter(b -> b.equalsIgnoreCase(raw.trim())).findFirst()
                .orElseThrow(() -> bad("Unknown service bay: " + raw));
    }

    private static String normaliseVehicle(String raw) {
        String v = raw == null ? "" : raw.trim().toUpperCase().replaceAll("\\s+", " ");
        if (v.length() < 3 || v.length() > 20) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid vehicle registration number.");
        return v;
    }

    private static LocalDateTime parseWhen(String value) {
        try {
            return LocalDateTime.parse(value.trim()).withSecond(0).withNano(0);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid date and time.");
        }
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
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

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    private static ResponseStatusException forbidden(String msg) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, msg);
    }
}
