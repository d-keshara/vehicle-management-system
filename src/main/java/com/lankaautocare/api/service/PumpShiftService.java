package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.PumpAssignment;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.PumpAssignmentRepository;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// Owns the whole pump-shift lifecycle: open (assign) -> close (count cash +
// read meter) -> Finance review. Kept in one place so the supervisor's manual
// close and the scheduler's auto-close can never drift apart in how they
// compute expected cash.
@Service
public class PumpShiftService {

    public static final String NEEDS_COUNT = "NEEDS_COUNT";
    public static final String PENDING_AUDIT = "PENDING_AUDIT";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    private static final String LEGACY_FORCE_CLOSED = "SYSTEM_FORCE_CLOSED";

    // Statuses where the supervisor still has to (re)enter cash and meter.
    private static final Set<String> COUNTABLE = Set.of(NEEDS_COUNT, LEGACY_FORCE_CLOSED, REJECTED);

    @Autowired
    private com.lankaautocare.api.repository.StaffLeaveRepository staffLeaveRepository;

    @Autowired
    private PumpAssignmentRepository pumpAssignmentRepository;

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private ShiftHandoverRepository shiftHandoverRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Value("${autocare.fuel.pump-count:4}")
    private int pumpCount;

    // Cash difference Finance may approve without writing an explanation.
    @Value("${autocare.fuel.cash-variance-tolerance:100}")
    private double cashVarianceTolerance;

    // Meter vs POS liters difference allowed without an explanation.
    @Value("${autocare.fuel.meter-variance-tolerance-liters:1.0}")
    private double meterVarianceTolerance;

    public List<Integer> getPumpNumbers() {
        return IntStream.rangeClosed(1, pumpCount).boxed().collect(Collectors.toList());
    }

    public List<ShiftHandover> getAllHandovers() {
        return shiftHandoverRepository.findAll();
    }

    // ------------------------------------------------------------------
    // OPEN A SHIFT
    // ------------------------------------------------------------------
    @Transactional
    public PumpAssignment assignPump(Integer pumpNumber, String attendantUsername, Double openingMeterReading) {
        if (pumpNumber == null || pumpNumber < 1 || pumpNumber > pumpCount)
            throw new RuntimeException("Pump number must be between 1 and " + pumpCount + ".");
        if (attendantUsername == null || attendantUsername.isBlank())
            throw new RuntimeException("Select an attendant.");
        if (openingMeterReading == null || openingMeterReading < 0)
            throw new RuntimeException("Enter the pump's opening meter reading.");

        UserAccount attendant = userAccountRepository.findByUsername(attendantUsername)
                .orElseThrow(() -> new RuntimeException("No user named " + attendantUsername + "."));
        if (!"FUEL_ATTENDANT".equalsIgnoreCase(attendant.getRole()))
            throw new RuntimeException(attendantUsername + " is not a fuel attendant.");
        if (!attendant.isAccountEnabled())
            throw new RuntimeException(attendant.getFullName() + "'s account is deactivated.");
        if (!staffLeaveRepository.findOverlappingFor(attendantUsername, java.util.Set.of(com.lankaautocare.api.entity.StaffLeave.APPROVED),
                java.time.LocalDate.now(), java.time.LocalDate.now()).isEmpty())
            throw new RuntimeException(attendant.getFullName() + " is on approved leave today.");

        // Never silently end someone else's shift: that used to drop their
        // sales and cash out of reconciliation entirely.
        List<PumpAssignment> pumpBusy = pumpAssignmentRepository.findActiveByPumpForUpdate(pumpNumber);
        if (!pumpBusy.isEmpty())
            throw new RuntimeException("Pump " + pumpNumber + " is still open for " + pumpBusy.get(0).getAttendantUsername()
                    + ". Close that shift before assigning someone else.");

        List<PumpAssignment> attendantBusy = pumpAssignmentRepository.findByAttendantUsernameAndStatus(attendantUsername, "ACTIVE");
        if (!attendantBusy.isEmpty())
            throw new RuntimeException(attendantUsername + " is already working Pump " + attendantBusy.get(0).getPumpNumber()
                    + ". Close that shift first.");

        // Totalizer meters only count up. A reading below the last close
        // means a typo (or a tampered meter) — refuse it.
        Double lastClosing = pumpAssignmentRepository
                .findFirstByPumpNumberAndClosingMeterReadingIsNotNullOrderByIdDesc(pumpNumber)
                .map(PumpAssignment::getClosingMeterReading)
                .orElse(null);
        if (lastClosing != null && openingMeterReading < lastClosing)
            throw new RuntimeException(String.format(
                    "Opening meter (%.2f) can't be lower than Pump %d's last closing reading (%.2f).",
                    openingMeterReading, pumpNumber, lastClosing));

        PumpAssignment assignment = new PumpAssignment();
        assignment.setPumpNumber(pumpNumber);
        assignment.setAttendantUsername(attendantUsername);
        assignment.setOpeningMeterReading(openingMeterReading);
        assignment.setStatus("ACTIVE");
        PumpAssignment saved = pumpAssignmentRepository.save(assignment);

        String supervisor = currentUsername();
        auditLogService.logAction("PUMP_ALLOCATED", String.format(
                "Supervisor %s assigned Attendant %s to Pump %d (opening meter %.2f).",
                supervisor, attendantUsername, pumpNumber, openingMeterReading));

        // Fuel dispensed between two shifts belongs to nobody — flag it.
        if (lastClosing != null && openingMeterReading - lastClosing > meterVarianceTolerance) {
            auditLogService.logAction("PUMP_METER_GAP", String.format(
                    "Pump %d meter moved %.2fL while no shift was open (last close %.2f, new open %.2f).",
                    pumpNumber, openingMeterReading - lastClosing, lastClosing, openingMeterReading));
        }
        return saved;
    }

    // ------------------------------------------------------------------
    // CLOSE A SHIFT (supervisor, with physical cash count + meter)
    // ------------------------------------------------------------------
    @Transactional
    public ShiftHandover closeShift(Integer pumpNumber, Double declaredCash, Double closingMeterReading) {
        if (declaredCash == null || declaredCash < 0)
            throw new RuntimeException("Enter the counted cash (0 or more).");
        if (closingMeterReading == null || closingMeterReading < 0)
            throw new RuntimeException("Enter the pump's closing meter reading.");

        List<PumpAssignment> active = pumpAssignmentRepository.findActiveByPumpForUpdate(pumpNumber);
        if (active.isEmpty())
            throw new RuntimeException("No active shift found on Pump " + pumpNumber + ".");
        PumpAssignment assignment = active.get(0);

        validateClosingMeter(assignment, closingMeterReading);

        assignment.setStatus("ENDED");
        assignment.setShiftEndedAt(LocalDateTime.now());
        assignment.setClosingMeterReading(closingMeterReading);
        pumpAssignmentRepository.save(assignment);

        ShiftHandover handover = new ShiftHandover();
        handover.setSupervisorUsername(currentUsername());
        fillFromAssignment(handover, assignment);
        applyCount(handover, declaredCash, closingMeterReading);
        handover.setStatus(PENDING_AUDIT);
        shiftHandoverRepository.save(handover);

        logVariance(handover, "closed");
        return handover;
    }

    // ------------------------------------------------------------------
    // AUTO-CLOSE (scheduler) — frees the pump but does NOT invent a cash
    // count. The handover waits in NEEDS_COUNT until a supervisor enters
    // the real cash and meter figures.
    // ------------------------------------------------------------------
    @Transactional
    public void autoCloseOverdueShifts(int maxShiftHours) {
        LocalDateTime cutoff = LocalDateTime.now().minusHours(maxShiftHours);
        List<PumpAssignment> overdue = pumpAssignmentRepository.findByStatusAndShiftStartedAtBefore("ACTIVE", cutoff);

        for (PumpAssignment candidate : overdue) {
            // Re-read under lock: the supervisor may be closing it right now.
            List<PumpAssignment> locked = pumpAssignmentRepository.findActiveByPumpForUpdate(candidate.getPumpNumber());
            if (locked.isEmpty() || !locked.get(0).getId().equals(candidate.getId())) continue;
            PumpAssignment assignment = locked.get(0);

            assignment.setStatus("ENDED");
            assignment.setShiftEndedAt(LocalDateTime.now());
            pumpAssignmentRepository.save(assignment);

            ShiftHandover handover = new ShiftHandover();
            handover.setSupervisorUsername("SYSTEM_AUTO_CLOSE");
            fillFromAssignment(handover, assignment);
            // Column is NOT NULL in existing databases; status NEEDS_COUNT is
            // what marks these figures as "not counted yet", not a real zero.
            handover.setDeclaredCash(Money.ZERO);
            handover.setVariance(Money.ZERO);
            handover.setStatus(NEEDS_COUNT);
            shiftHandoverRepository.save(handover);

            auditLogService.logAction("SHIFT_AUTO_CLOSED", String.format(
                    "Pump %d shift for %s was still open after %d hours and was auto-closed. Rs.%.2f in recorded sales awaits a supervisor cash count.",
                    assignment.getPumpNumber(), assignment.getAttendantUsername(), maxShiftHours, handover.getExpectedCash()));
        }
    }

    // ------------------------------------------------------------------
    // ENTER / RE-ENTER A COUNT (auto-closed or Finance-rejected handovers)
    // ------------------------------------------------------------------
    @Transactional
    public ShiftHandover submitCount(Long handoverId, Double declaredCash, Double closingMeterReading) {
        if (declaredCash == null || declaredCash < 0)
            throw new RuntimeException("Enter the counted cash (0 or more).");
        if (closingMeterReading == null || closingMeterReading < 0)
            throw new RuntimeException("Enter the pump's closing meter reading.");

        ShiftHandover handover = shiftHandoverRepository.findById(handoverId)
                .orElseThrow(() -> new RuntimeException("Handover report not found."));
        if (!COUNTABLE.contains(handover.getStatus()))
            throw new RuntimeException("This handover is " + handover.getStatus() + " and can't be recounted.");

        if (handover.getAssignmentId() != null) {
            PumpAssignment assignment = pumpAssignmentRepository.findById(handover.getAssignmentId())
                    .orElseThrow(() -> new RuntimeException("The shift behind this handover no longer exists."));
            validateClosingMeter(assignment, closingMeterReading);

            // A later shift on the same pump already started from some
            // reading; this shift can't have ended above it.
            pumpAssignmentRepository.findFirstByPumpNumberAndIdGreaterThanOrderByIdAsc(assignment.getPumpNumber(), assignment.getId())
                    .map(PumpAssignment::getOpeningMeterReading)
                    .ifPresent(nextOpening -> {
                        if (closingMeterReading > nextOpening)
                            throw new RuntimeException(String.format(
                                    "Closing meter (%.2f) can't be above the next shift's opening reading (%.2f).",
                                    closingMeterReading, nextOpening));
                    });

            assignment.setClosingMeterReading(closingMeterReading);
            pumpAssignmentRepository.save(assignment);
        }

        handover.setSupervisorUsername(currentUsername());
        applyCount(handover, declaredCash, closingMeterReading);
        handover.setStatus(PENDING_AUDIT);
        handover.setReviewedBy(null);
        handover.setReviewedAt(null);
        shiftHandoverRepository.save(handover);

        logVariance(handover, "counted");
        return handover;
    }

    // ------------------------------------------------------------------
    // FINANCE REVIEW
    // ------------------------------------------------------------------
    @Transactional
    public ShiftHandover approveHandover(Long id, String note) {
        ShiftHandover handover = requirePendingAudit(id);

        boolean cashOff = Money.nz(handover.getVariance()).abs().compareTo(BigDecimal.valueOf(cashVarianceTolerance)) > 0;
        boolean meterOff = handover.getLiterVariance() != null && Math.abs(handover.getLiterVariance()) > meterVarianceTolerance;
        if ((cashOff || meterOff) && (note == null || note.trim().length() < 5))
            throw new RuntimeException("This shift is outside tolerance (cash ±Rs." + cashVarianceTolerance
                    + ", meter ±" + meterVarianceTolerance + "L). Add a note explaining why it's being approved.");

        return review(handover, APPROVED, note, "HANDOVER_APPROVED");
    }

    @Transactional
    public ShiftHandover rejectHandover(Long id, String note) {
        if (note == null || note.trim().length() < 5)
            throw new RuntimeException("Give a reason for rejecting (at least 5 characters).");
        return review(requirePendingAudit(id), REJECTED, note, "HANDOVER_REJECTED");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private ShiftHandover requirePendingAudit(Long id) {
        ShiftHandover handover = shiftHandoverRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Handover report not found."));
        if (!PENDING_AUDIT.equals(handover.getStatus()))
            throw new RuntimeException("Only handovers pending audit can be reviewed (this one is " + handover.getStatus() + ").");
        return handover;
    }

    private ShiftHandover review(ShiftHandover handover, String status, String note, String auditAction) {
        String reviewer = currentUsername();
        handover.setStatus(status);
        handover.setReviewedBy(reviewer);
        handover.setReviewedAt(LocalDateTime.now());
        handover.setReviewNote(note == null || note.isBlank() ? null : note.trim());
        shiftHandoverRepository.save(handover);

        auditLogService.logAction(auditAction, String.format("Finance Officer %s %s shift handover ID %d (Pump %d, %s).%s",
                reviewer, status.toLowerCase(), handover.getId(), handover.getPumpNumber(), handover.getAttendantUsername(),
                handover.getReviewNote() == null ? "" : " Note: " + handover.getReviewNote()));
        return handover;
    }

    private void validateClosingMeter(PumpAssignment assignment, Double closingMeterReading) {
        Double opening = assignment.getOpeningMeterReading();
        if (opening != null && closingMeterReading < opening)
            throw new RuntimeException(String.format(
                    "Closing meter (%.2f) can't be lower than this shift's opening reading (%.2f).",
                    closingMeterReading, opening));
    }

    // Snapshot of the shift: who, when, and what the POS says was sold.
    private void fillFromAssignment(ShiftHandover handover, PumpAssignment assignment) {
        List<FuelSale> sales = fuelSaleRepository.findCountableSalesForShift(
                assignment.getId(), assignment.getAttendantUsername(), assignment.getShiftStartedAt());

        handover.setAssignmentId(assignment.getId());
        handover.setPumpNumber(assignment.getPumpNumber());
        handover.setAttendantUsername(assignment.getAttendantUsername());
        handover.setShiftStartedAt(assignment.getShiftStartedAt());
        handover.setShiftEndedAt(assignment.getShiftEndedAt());
        handover.setOpeningMeterReading(assignment.getOpeningMeterReading());
        // Only cash sales belong in the drawer; card/QR are settled by the bank.
        BigDecimal cash = Money.ZERO;
        BigDecimal nonCash = Money.ZERO;
        for (FuelSale s : sales) {
            if (s.isCash()) cash = cash.add(Money.nz(s.getTotalCost()));
            else nonCash = nonCash.add(Money.nz(s.getTotalCost()));
        }
        handover.setExpectedCash(cash);
        handover.setNonCashSales(nonCash);
        // Liters include every payment method: the meter measures all of them.
        handover.setRecordedLiters(round2(sales.stream().mapToDouble(s -> nz(s.getLitersPumped())).sum()));
    }

    private void applyCount(ShiftHandover handover, Double declaredCash, Double closingMeterReading) {
        BigDecimal declared = Money.of(declaredCash);
        handover.setDeclaredCash(declared);
        handover.setVariance(declared.subtract(Money.nz(handover.getExpectedCash())));
        handover.setClosingMeterReading(closingMeterReading);
        if (handover.getOpeningMeterReading() != null) {
            double meterLiters = round2(closingMeterReading - handover.getOpeningMeterReading());
            handover.setMeterLiters(meterLiters);
            handover.setLiterVariance(round2(meterLiters - nz(handover.getRecordedLiters())));
        }
    }

    private void logVariance(ShiftHandover h, String verb) {
        String meterPart = h.getLiterVariance() == null
                ? " Meter not reconciled (no opening reading)."
                : String.format(" Meter %.2fL vs POS %.2fL (diff %.2fL).", h.getMeterLiters(), h.getRecordedLiters(), h.getLiterVariance());
        String msg = String.format("User %s %s Pump %d shift for %s. Expected: Rs.%.2f, Declared: Rs.%.2f, Variance: Rs.%.2f.%s",
                currentUsername(), verb, h.getPumpNumber(), h.getAttendantUsername(),
                h.getExpectedCash(), h.getDeclaredCash(), h.getVariance(), meterPart);

        boolean balanced = h.getVariance().signum() == 0
                && (h.getLiterVariance() == null || Math.abs(h.getLiterVariance()) <= meterVarianceTolerance);
        auditLogService.logAction(balanced ? "SHIFT_BALANCED" : "SHIFT_VARIANCE", msg);
    }

    private static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (auth != null && auth.getName() != null) ? auth.getName() : "SYSTEM_AUTO";
    }

    private static double nz(Double d) {
        return d == null ? 0.0 : d;
    }

    private static double round2(double d) {
        return Math.round(d * 100.0) / 100.0;
    }
}
