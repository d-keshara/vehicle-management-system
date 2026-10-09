package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ShiftBlock;
import com.lankaautocare.api.entity.StaffLeave;
import com.lankaautocare.api.entity.StaffShift;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.StaffLeaveRepository;
import com.lankaautocare.api.repository.StaffShiftRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Service
public class RosterService {

    // Roles that appear on the roster.
    public static final Set<String> SCHEDULABLE_ROLES = Set.of(
            "TECHNICIAN", "FUEL_ATTENDANT", "FUEL_STATION_SUPERVISOR", "SERVICE_CENTER_MANAGER",
            "ACCOUNTS_FINANCE_OFFICER", "INVENTORY_MANAGER", "CUSTOMER_RELATIONS_OFFICER");
    // The system administrator controls every shift (including the managers' own).
    private static final Set<String> FULL_MANAGERS = Set.of("SUPER_ADMIN", "SYSTEM_ADMIN");
    // Department managers roster their own team only: the service center manager
    // assigns technicians, the fuel supervisor assigns forecourt attendants.
    private static final Map<String, Set<String>> SCOPED_MANAGERS = Map.of(
            "SERVICE_CENTER_MANAGER", Set.of("TECHNICIAN"),
            "FUEL_STATION_SUPERVISOR", Set.of("FUEL_ATTENDANT"));
    // Read the whole roster without changing it: finance (payroll) and the owner.
    private static final Set<String> READ_ALL = Set.of("ACCOUNTS_FINANCE_OFFICER", "EXECUTIVE_OWNER");

    private static final Set<String> ACTIVE_STATUSES = Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED, StaffShift.CHECKED_IN, StaffShift.COMPLETED);
    private static final Set<String> BLOCKING_LEAVE = Set.of(StaffLeave.APPROVED);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM");

    @Autowired private StaffShiftRepository shiftRepository;
    @Autowired private StaffLeaveRepository leaveRepository;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private AuditLogService auditLogService;
    @Autowired private EmailService emailService;
    // Jobs follow the roster: a technician taken off a shift (leave, delete, move) gives their jobs back.
    @Autowired private ServiceBookingService serviceBookingService;

    @Value("${autocare.roster.bays:Bay 1 - Hydraulic Lift,Bay 2 - Alignment & Suspension,Bay 3 - Electrical Diagnostics,Bay 4 - Quick Express Lube}")
    private List<String> bays;
    @Value("${autocare.fuel.pump-count:4}") private int pumpCount;
    @Value("${autocare.roster.late-grace-minutes:10}") private int lateGraceMinutes;
    @Value("${autocare.roster.clock-in-early-minutes:30}") private int clockInEarlyMinutes;
    @Value("${autocare.roster.no-show-hours:2}") private int noShowHours;
    @Value("${autocare.roster.auto-clock-out-hours:4}") private int autoClockOutHours;
    @Value("${autocare.roster.max-days-ahead:90}") private int maxDaysAhead;
    @Value("${autocare.roster.max-leave-days:30}") private int maxLeaveDays;
    // Minimum people per role in every shift block, for the coverage-gap check.
    @Value("#{${autocare.roster.min-coverage:{TECHNICIAN:1,FUEL_ATTENDANT:1}}}")
    private Map<String, Integer> minCoverage;

    public record ShiftRequest(String staffUsername, String shiftDate, String shiftType, String assignment, String notes) {}
    public record AttendanceCorrection(String clockInAt, String clockOutAt, String reason) {}
    public record LeaveRequest(String fromDate, String toDate, String reason) {}

    // --- Reference data ------------------------------------------------------------

    public Map<String, Object> resources() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bays", bays);
        out.put("pumps", IntStream.rangeClosed(1, pumpCount).mapToObj(n -> "Pump " + n).toList());
        out.put("blocks", Arrays.stream(ShiftBlock.values()).map(b -> Map.of(
                "key", b.name(), "start", b.getStart().toString(), "end", b.getStart().plusHours(ShiftBlock.HOURS).toString())).toList());
        out.put("minCoverage", minCoverage);
        out.put("lateGraceMinutes", lateGraceMinutes);
        out.put("clockInEarlyMinutes", clockInEarlyMinutes);
        return out;
    }

    // Staff the caller may schedule (for the planner's rows and pickers).
    public List<Map<String, Object>> directory() {
        Set<String> roles = manageableRoles(auth());
        if (roles.isEmpty()) throw forbidden("You can't manage the roster.");
        return userAccountRepository.findAll().stream()
                .filter(u -> roles.contains(u.getRole()) && u.isAccountEnabled())
                .sorted(Comparator.comparing(UserAccount::getRole).thenComparing(UserAccount::getFullName, String.CASE_INSENSITIVE_ORDER))
                .map(u -> Map.<String, Object>of("username", u.getUsername(), "fullName", u.getFullName(), "role", u.getRole()))
                .toList();
    }

    // --- Reading shifts ----------------------------------------------------------------

    public List<StaffShift> list(LocalDate from, LocalDate to) {
        Set<String> visible = visibleRoles(auth());
        return shiftRepository.findByShiftDateBetweenOrderByShiftDateAsc(from, to).stream()
                .filter(s -> visible == null || visible.contains(s.getRole()))
                .toList();
    }

    public List<StaffShift> myShifts(LocalDate from, LocalDate to) {
        return shiftRepository.findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(auth().getName(), from, to);
    }

    // Legacy lookup used by dashboards and payroll: accepts a username or a display name.
    public List<StaffShift> byStaff(String nameOrUsername) {
        Authentication auth = auth();
        Optional<UserAccount> target = findStaff(nameOrUsername);
        String username = target.map(UserAccount::getUsername).orElse(nameOrUsername);
        boolean own = username.equalsIgnoreCase(auth.getName());
        Set<String> visible = visibleRoles(auth);
        boolean canRead = own || visible == null || (target.isPresent() && visible.contains(target.get().getRole()));
        if (!canRead) throw forbidden("You can only view your own shifts.");

        List<StaffShift> shifts = new ArrayList<>(shiftRepository.findByStaffUsernameOrderByShiftDateDesc(username));
        // Pre-backfill rows that only carry the display name.
        shiftRepository.findByStaffName(nameOrUsername).stream()
                .filter(s -> s.getStaffUsername() == null)
                .forEach(shifts::add);
        return shifts;
    }

    // Live board for today: who's on duty, late, not arrived, absent, on leave.
    public Map<String, Object> today() {
        requireReader();
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> rows = list(today, today).stream().map(s -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("shift", s);
            row.put("liveState", liveState(s, now));
            return row;
        }).toList();

        Map<String, Long> counts = rows.stream()
                .collect(Collectors.groupingBy(r -> (String) r.get("liveState"), TreeMap::new, Collectors.counting()));

        Set<String> visible = visibleRoles(auth());
        List<StaffLeave> onLeave = leaveRepository.findOverlapping(BLOCKING_LEAVE, today, today).stream()
                .filter(l -> visible == null || visible.contains(l.getRole())).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", today.toString());
        out.put("currentBlock", currentBlock(now).name());
        out.put("shifts", rows);
        out.put("counts", counts);
        out.put("onLeave", onLeave);
        return out;
    }

    // Week planner: shifts, approved leave, coverage gaps and planned hours.
    public Map<String, Object> week(LocalDate anyDay) {
        requireReader();
        LocalDate start = anyDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate end = start.plusDays(6);
        List<StaffShift> shifts = list(start, end);
        Set<String> visible = visibleRoles(auth());

        List<Map<String, Object>> gaps = new ArrayList<>();
        for (int d = 0; d < 7; d++) {
            LocalDate day = start.plusDays(d);
            for (ShiftBlock block : ShiftBlock.values()) {
                for (Map.Entry<String, Integer> need : minCoverage.entrySet()) {
                    if (visible != null && !visible.contains(need.getKey())) continue;
                    long have = shifts.stream().filter(s -> s.getShiftDate().equals(day) && block.name().equals(s.getShiftType())
                            && need.getKey().equals(s.getRole()) && ACTIVE_STATUSES.contains(s.getStatus())).count();
                    if (have < need.getValue()) {
                        gaps.add(Map.of("date", day.toString(), "block", block.name(), "role", need.getKey(),
                                "have", have, "need", need.getValue()));
                    }
                }
            }
        }

        Map<String, Long> plannedHours = shifts.stream()
                .filter(s -> ACTIVE_STATUSES.contains(s.getStatus()) && s.getStaffUsername() != null)
                .collect(Collectors.groupingBy(StaffShift::getStaffUsername, Collectors.counting()));
        plannedHours.replaceAll((u, n) -> n * ShiftBlock.HOURS);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("weekStart", start.toString());
        out.put("weekEnd", end.toString());
        out.put("shifts", shifts);
        out.put("leave", leaveRepository.findOverlapping(BLOCKING_LEAVE, start, end).stream()
                .filter(l -> visible == null || visible.contains(l.getRole())).toList());
        out.put("coverageGaps", gaps);
        out.put("plannedHours", plannedHours);
        return out;
    }

    // Actual attendance for payroll: worked hours come from clock-in/out, not
    // from "number of shifts x 8" (which paid no-shows).
    public Map<String, Object> hours(String username, YearMonth month) {
        Authentication auth = auth();
        UserAccount target = userAccountRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("No staff member named " + username + "."));
        Set<String> visible = visibleRoles(auth);
        if (!username.equals(auth.getName()) && !(visible == null || visible.contains(target.getRole()))) {
            throw forbidden("You can't view this person's hours.");
        }

        List<StaffShift> shifts = shiftRepository.findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(
                username, month.atDay(1), month.atEndOfMonth());
        List<StaffShift> completed = shifts.stream().filter(s -> StaffShift.COMPLETED.equals(s.getStatus())).toList();
        double worked = completed.stream().mapToDouble(s -> s.getWorkedHours() == null ? 0 : s.getWorkedHours()).sum();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("username", username);
        out.put("fullName", target.getFullName());
        out.put("month", month.toString());
        out.put("rosteredShifts", shifts.stream().filter(s -> !StaffShift.CANCELLED.equals(s.getStatus())).count());
        out.put("completedShifts", completed.size());
        out.put("absentShifts", shifts.stream().filter(s -> StaffShift.ABSENT.equals(s.getStatus())).count());
        // Every late clock-in, including a shift still in progress (matches the attendance log).
        out.put("lateShifts", shifts.stream().filter(s -> s.getClockInAt() != null && s.isLate()).count());
        out.put("autoClosedShifts", completed.stream().filter(s -> Boolean.TRUE.equals(s.getAutoClosed())).count());
        out.put("openShifts", shifts.stream().filter(s -> Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED, StaffShift.CHECKED_IN).contains(s.getStatus())).count());
        out.put("workedHours", Math.round(worked * 10) / 10.0);
        return out;
    }

    // --- Scheduling ---------------------------------------------------------------------

    @Transactional
    public StaffShift create(ShiftRequest req) {
        Authentication auth = auth();
        LocalDate date = parseDate(req.shiftDate(), "Shift date");
        ShiftBlock block = ShiftBlock.parse(req.shiftType());
        UserAccount person = schedulablePerson(auth, req.staffUsername());
        if (date.isBefore(LocalDate.now())) throw new IllegalArgumentException("Can't schedule a shift in the past.");
        // Today's NIGHT block (00:00-08:00) at 10:00 has already ended; it would only be marked absent.
        if (!block.endOn(date).isAfter(LocalDateTime.now())) throw new IllegalArgumentException("That shift has already ended - choose a later shift or date.");

        String assignment = validateSlot(person, date, block, req.assignment(), null);

        StaffShift shift = new StaffShift();
        shift.setStaffUsername(person.getUsername());
        shift.setStaffName(person.getFullName());
        shift.setRole(person.getRole());
        shift.setShiftDate(date);
        shift.setShiftType(block.name());
        shift.setAssignment(assignment);
        shift.setNotes(trimToNull(req.notes(), 500));
        shift.setStatus(StaffShift.SCHEDULED);
        shift.setCreatedBy(auth.getName());
        shift.setRosteredAt(LocalDateTime.now());
        StaffShift saved = shiftRepository.save(shift);

        auditLogService.logAction("SHIFT_ASSIGNED", describe(saved));
        return saved;
    }

    @Transactional
    public StaffShift update(Long id, ShiftRequest req) {
        Authentication auth = auth();
        StaffShift shift = find(id);
        requireCanManage(auth, shift.getRole());
        if (!Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED).contains(shift.getStatus())) {
            throw new IllegalArgumentException("Only upcoming shifts can be edited. Use attendance correction for worked shifts.");
        }

        UserAccount person = req.staffUsername() == null ? schedulablePerson(auth, shift.getStaffUsername())
                : schedulablePerson(auth, req.staffUsername());
        LocalDate date = req.shiftDate() == null ? shift.getShiftDate() : parseDate(req.shiftDate(), "Shift date");
        ShiftBlock block = req.shiftType() == null ? shift.getBlock() : ShiftBlock.parse(req.shiftType());
        if (!date.equals(shift.getShiftDate()) && date.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("Can't move a shift into the past.");
        }

        if (!date.equals(shift.getShiftDate()) || block != shift.getBlock()) {
            if (!block.endOn(date).isAfter(LocalDateTime.now())) throw new IllegalArgumentException("That shift has already ended - choose a later shift or date.");
        }

        String before = describe(shift);
        String oldUsername = shift.getStaffUsername();
        LocalDateTime oldStart = shift.getScheduledStart(), oldEnd = shift.getScheduledEnd();
        String assignment = validateSlot(person, date, block, req.assignment(), id);
        boolean personChanged = !person.getUsername().equals(shift.getStaffUsername());

        shift.setStaffUsername(person.getUsername());
        shift.setStaffName(person.getFullName());
        shift.setRole(person.getRole());
        shift.setShiftDate(date);
        shift.setShiftType(block.name());
        shift.setAssignment(assignment);
        if (req.notes() != null) shift.setNotes(trimToNull(req.notes(), 500));
        // A new person or time slot starts counting from now, not from the original booking.
        if (personChanged || !block.startOn(date).equals(oldStart)) shift.setRosteredAt(LocalDateTime.now());
        // A changed shift has to be acknowledged again.
        shift.setStatus(StaffShift.SCHEDULED);
        StaffShift saved = shiftRepository.save(shift);

        auditLogService.logAction("SHIFT_UPDATED", before + " -> " + describe(saved) + (personChanged ? " (reassigned)" : ""));
        if (oldStart != null) serviceBookingService.releaseUncoveredJobs(oldUsername, oldStart, oldEnd, "shift changed");
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        StaffShift shift = find(id);
        requireCanManage(auth(), shift.getRole());
        if (!Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED, StaffShift.CANCELLED).contains(shift.getStatus())) {
            throw new IllegalArgumentException("Shifts with attendance records can't be deleted (they feed payroll).");
        }
        shiftRepository.delete(shift);
        auditLogService.logAction("SHIFT_DELETED", describe(shift));
        if (shift.getScheduledStart() != null) {
            serviceBookingService.releaseUncoveredJobs(shift.getStaffUsername(), shift.getScheduledStart(), shift.getScheduledEnd(), "shift deleted");
        }
    }

    // Copies every active shift of one week into another, skipping anything that
    // would clash (already booked, on leave, bay/pump taken, in the past).
    @Transactional
    public Map<String, Object> copyWeek(LocalDate fromAnyDay, LocalDate toAnyDay) {
        Authentication auth = auth();
        if (manageableRoles(auth).isEmpty()) throw forbidden("You can't manage the roster.");
        LocalDate fromStart = fromAnyDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate toStart = toAnyDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if (fromStart.equals(toStart)) throw new IllegalArgumentException("Choose a different target week.");

        int created = 0;
        List<String> skipped = new ArrayList<>();
        for (StaffShift src : list(fromStart, fromStart.plusDays(6))) {
            if (!ACTIVE_STATUSES.contains(src.getStatus()) || src.getStaffUsername() == null) continue;
            if (!manageableRoles(auth).contains(src.getRole())) continue;
            LocalDate target = toStart.plusDays(ChronoUnit.DAYS.between(fromStart, src.getShiftDate()));
            try {
                create(new ShiftRequest(src.getStaffUsername(), target.toString(), src.getShiftType(), src.getAssignment(), null));
                created++;
            } catch (IllegalArgumentException | ResponseStatusException e) {
                String why = e instanceof ResponseStatusException rse ? rse.getReason() : e.getMessage();
                skipped.add(src.getStaffName() + " " + target.format(DAY) + " " + src.getShiftType() + ": " + why);
            }
        }
        auditLogService.logAction("ROSTER_COPIED", "Copied week of " + fromStart + " to " + toStart + ": " + created + " shifts, " + skipped.size() + " skipped");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", created);
        out.put("skipped", skipped.size());
        out.put("skippedDetails", skipped.stream().limit(20).toList());
        return out;
    }

    // --- Attendance -----------------------------------------------------------------------

    @Transactional
    public StaffShift acknowledge(Long id) {
        StaffShift shift = ownShift(id);
        if (!StaffShift.SCHEDULED.equals(shift.getStatus())) throw new IllegalArgumentException("This shift doesn't need acknowledging.");
        shift.setStatus(StaffShift.CONFIRMED);
        return shiftRepository.save(shift);
    }

    @Transactional
    public StaffShift clockIn(Long id) {
        StaffShift shift = ownShift(id);
        if (!Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED).contains(shift.getStatus())) {
            throw new IllegalArgumentException("You can't clock in to a shift that is " + shift.getStatus().toLowerCase().replace('_', ' ') + ".");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime opens = shift.getScheduledStart().minusMinutes(clockInEarlyMinutes);
        if (now.isBefore(opens)) {
            throw new IllegalArgumentException("Clock-in opens at " + opens.toLocalTime() + " (" + clockInEarlyMinutes + " minutes before your shift).");
        }
        if (!now.isBefore(shift.getScheduledEnd())) throw new IllegalArgumentException("This shift has already ended. Ask your manager to correct your attendance.");

        long minutesAfterStart = Duration.between(shift.getExpectedStart(), now).toMinutes();
        shift.setClockInAt(now);
        shift.setLateMinutes(minutesAfterStart > lateGraceMinutes ? (int) minutesAfterStart : 0);
        shift.setStatus(StaffShift.CHECKED_IN);
        StaffShift saved = shiftRepository.save(shift);
        auditLogService.logAction("CLOCK_IN", shift.getStaffName() + " clocked in" + (saved.isLate() ? " " + saved.getLateMinutes() + " min late" : "") + " (" + describe(saved) + ")");
        return saved;
    }

    @Transactional
    public StaffShift clockOut(Long id) {
        StaffShift shift = ownShift(id);
        if (!StaffShift.CHECKED_IN.equals(shift.getStatus())) throw new IllegalArgumentException("You're not clocked in to this shift.");
        shift.setClockOutAt(LocalDateTime.now());
        shift.setAutoClosed(false);
        shift.setStatus(StaffShift.COMPLETED);
        StaffShift saved = shiftRepository.save(shift);
        auditLogService.logAction("CLOCK_OUT", shift.getStaffName() + " clocked out after " + saved.getWorkedHours() + " h (" + describe(saved) + ")");
        return saved;
    }

    @Transactional
    public StaffShift markAbsent(Long id, String reason) {
        StaffShift shift = find(id);
        requireCanManage(auth(), shift.getRole());
        if (!Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED).contains(shift.getStatus())) {
            throw new IllegalArgumentException("Only shifts nobody clocked in to can be marked absent.");
        }
        if (LocalDateTime.now().isBefore(shift.getScheduledStart())) {
            throw new IllegalArgumentException("This shift hasn't started yet — delete or reassign it instead.");
        }
        shift.setStatus(StaffShift.ABSENT);
        shift.setNotes(appendNote(shift.getNotes(), "Marked absent by " + auth().getName() + (isBlank(reason) ? "" : ": " + reason.trim())));
        StaffShift saved = shiftRepository.save(shift);
        auditLogService.logAction("SHIFT_ABSENT", describe(saved) + (isBlank(reason) ? "" : " — " + reason.trim()));
        return saved;
    }

    // Manager fixes the clock times (forgot to clock in/out, wrong times). Result is COMPLETED.
    @Transactional
    public StaffShift correctAttendance(Long id, AttendanceCorrection req) {
        StaffShift shift = find(id);
        requireCanManage(auth(), shift.getRole());
        if (StaffShift.CANCELLED.equals(shift.getStatus())) throw new IllegalArgumentException("This shift was cancelled.");
        if (isBlank(req.reason()) || req.reason().trim().length() < 5) throw new IllegalArgumentException("Please give a reason for the correction.");

        LocalDateTime in = parseDateTime(req.clockInAt(), "Clock-in time");
        LocalDateTime out = parseDateTime(req.clockOutAt(), "Clock-out time");
        if (!out.isAfter(in)) throw new IllegalArgumentException("Clock-out must be after clock-in.");
        if (Duration.between(in, out).toHours() > 16) throw new IllegalArgumentException("A single shift can't exceed 16 hours.");
        if (in.isBefore(shift.getScheduledStart().minusHours(4)) || out.isAfter(shift.getScheduledEnd().plusHours(8))) {
            throw new IllegalArgumentException("Times must be close to the scheduled shift (" + shift.getScheduledStart().toLocalTime() + "–" + shift.getScheduledEnd().toLocalTime() + ").");
        }
        if (out.isAfter(LocalDateTime.now())) throw new IllegalArgumentException("Clock-out can't be in the future.");

        String before = shift.getStatus() + " " + shift.getClockInAt() + "–" + shift.getClockOutAt();
        long minutesAfterStart = Duration.between(shift.getExpectedStart(), in).toMinutes();
        shift.setClockInAt(in);
        shift.setClockOutAt(out);
        shift.setLateMinutes(minutesAfterStart > lateGraceMinutes ? (int) minutesAfterStart : 0);
        shift.setAutoClosed(false);
        shift.setStatus(StaffShift.COMPLETED);
        shift.setNotes(appendNote(shift.getNotes(), "Attendance corrected by " + auth().getName() + ": " + req.reason().trim()));
        StaffShift saved = shiftRepository.save(shift);
        auditLogService.logAction("ATTENDANCE_CORRECTED", describe(saved) + " from [" + before + "] to [" + in + "–" + out + "]: " + req.reason().trim());
        return saved;
    }

    // Every 15 minutes: no-shows become ABSENT, forgotten clock-outs are closed at
    // the scheduled end time and flagged for the manager.
    @Scheduled(cron = "0 */15 * * * *")
    @Transactional
    public void autoCloseAttendance() {
        LocalDateTime now = LocalDateTime.now();
        for (StaffShift s : shiftRepository.findByStatusIn(List.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED, StaffShift.CHECKED_IN))) {
            // Skip rows the startup backfill hasn't processed yet (createdBy null),
            // in case this job fires before the application-ready event.
            if (s.getScheduledStart() == null || s.getCreatedBy() == null) continue;
            if (StaffShift.CHECKED_IN.equals(s.getStatus())) {
                if (now.isAfter(s.getScheduledEnd().plusHours(autoClockOutHours))) {
                    s.setClockOutAt(s.getScheduledEnd());
                    s.setAutoClosed(true);
                    s.setStatus(StaffShift.COMPLETED);
                    s.setNotes(appendNote(s.getNotes(), "Auto clocked out at scheduled end — no clock-out recorded."));
                    shiftRepository.save(s);
                    auditLogService.logAction("CLOCK_OUT_AUTO", describe(s));
                }
            } else if (now.isAfter(s.getExpectedStart().plusHours(noShowHours))) {
                s.setStatus(StaffShift.ABSENT);
                s.setNotes(appendNote(s.getNotes(), "Auto-marked absent: no clock-in within " + noShowHours + "h of the start."));
                shiftRepository.save(s);
                auditLogService.logAction("SHIFT_ABSENT_AUTO", describe(s));
            }
        }
    }

    // --- Leave & availability ---------------------------------------------------------------

    @Transactional
    public StaffLeave requestLeave(LeaveRequest req) {
        String username = auth().getName();
        UserAccount me = userAccountRepository.findByUsername(username)
                .filter(u -> SCHEDULABLE_ROLES.contains(u.getRole()))
                .orElseThrow(() -> forbidden("Only rostered staff can request leave."));
        LocalDate from = parseDate(req.fromDate(), "Start date");
        LocalDate to = parseDate(req.toDate(), "End date");
        if (from.isBefore(LocalDate.now())) throw new IllegalArgumentException("Leave can't start in the past.");
        if (to.isBefore(from)) throw new IllegalArgumentException("End date must be on or after the start date.");
        if (ChronoUnit.DAYS.between(from, to) + 1 > maxLeaveDays) throw new IllegalArgumentException("A single request can't exceed " + maxLeaveDays + " days.");
        String reason = trimToNull(req.reason(), 300);
        if (reason == null || reason.length() < 5) throw new IllegalArgumentException("Please give a reason.");
        if (!leaveRepository.findOverlappingFor(username, Set.of(StaffLeave.PENDING, StaffLeave.APPROVED), from, to).isEmpty()) {
            throw new IllegalArgumentException("You already have leave requested for some of these days.");
        }

        StaffLeave leave = new StaffLeave();
        leave.setStaffUsername(username);
        leave.setStaffName(me.getFullName());
        leave.setRole(me.getRole());
        leave.setFromDate(from);
        leave.setToDate(to);
        leave.setReason(reason);
        StaffLeave saved = leaveRepository.save(leave);
        auditLogService.logAction("LEAVE_REQUESTED", me.getFullName() + " requested leave " + from + " to " + to);
        return saved;
    }

    public List<StaffLeave> myLeave() {
        return leaveRepository.findByStaffUsernameOrderByFromDateDesc(auth().getName());
    }

    public List<StaffLeave> leaveForReview() {
        Set<String> roles = manageableRoles(auth());
        if (roles.isEmpty()) throw forbidden("You can't review leave.");
        return leaveRepository.findAllByOrderByCreatedAtDesc().stream().filter(l -> roles.contains(l.getRole())).toList();
    }

    // Approving cancels any upcoming shifts the person has during the leave.
    @Transactional
    public Map<String, Object> approveLeave(Long id, String note) {
        StaffLeave leave = pendingLeave(id);
        leave.setStatus(StaffLeave.APPROVED);
        stampReview(leave, note);
        leaveRepository.save(leave);

        int cancelled = 0;
        for (StaffShift s : shiftRepository.findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(leave.getStaffUsername(), leave.getFromDate(), leave.getToDate())) {
            if (Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED).contains(s.getStatus())) {
                s.setStatus(StaffShift.CANCELLED);
                s.setNotes(appendNote(s.getNotes(), "Cancelled: approved leave #" + leave.getLeaveId()));
                shiftRepository.save(s);
                cancelled++;
            }
        }
        List<String> jobsReleased = serviceBookingService.releaseUncoveredJobs(leave.getStaffUsername(),
                leave.getFromDate().atStartOfDay(), leave.getToDate().plusDays(1).atStartOfDay(), "approved leave #" + leave.getLeaveId());
        auditLogService.logAction("LEAVE_APPROVED", leave.getStaffName() + " " + leave.getFromDate() + " to " + leave.getToDate() + "; " + cancelled + " shifts cancelled"
                + (jobsReleased.isEmpty() ? "" : "; jobs back to assign: " + String.join(", ", jobsReleased)));
        notifyLeave(leave, cancelled);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("leave", leave);
        out.put("shiftsCancelled", cancelled);
        out.put("jobsReleased", jobsReleased);
        return out;
    }

    @Transactional
    public StaffLeave rejectLeave(Long id, String note) {
        if (isBlank(note) || note.trim().length() < 3) throw new IllegalArgumentException("Please give a reason for rejecting.");
        StaffLeave leave = pendingLeave(id);
        leave.setStatus(StaffLeave.REJECTED);
        stampReview(leave, note);
        StaffLeave saved = leaveRepository.save(leave);
        auditLogService.logAction("LEAVE_REJECTED", leave.getStaffName() + " " + leave.getFromDate() + " to " + leave.getToDate());
        notifyLeave(saved, 0);
        return saved;
    }

    @Transactional
    public StaffLeave cancelLeave(Long id) {
        StaffLeave leave = leaveRepository.findById(id).orElseThrow(() -> notFound("Leave request not found."));
        if (!leave.getStaffUsername().equals(auth().getName())) throw forbidden("You can only cancel your own requests.");
        if (!StaffLeave.PENDING.equals(leave.getStatus())) throw new IllegalArgumentException("Only pending requests can be cancelled.");
        leave.setStatus(StaffLeave.CANCELLED);
        return leaveRepository.save(leave);
    }

    // --- Startup backfill ------------------------------------------------------------------------

    // Shifts created before staffUsername existed only stored a display name
    // (full name or username); link them to the account so payroll can find them.
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void backfillLegacyShifts() {
        List<StaffShift> unlinked = shiftRepository.findByStaffUsernameIsNull();
        int linked = 0;
        for (StaffShift s : unlinked) {
            Optional<UserAccount> user = findStaff(s.getStaffName());
            if (user.isPresent()) {
                s.setStaffUsername(user.get().getUsername());
                shiftRepository.save(s);
                linked++;
            }
        }

        // Shifts created before attendance tracking (createdBy is null) have no
        // clock times. Past ones are recorded as worked as scheduled — the old
        // payroll assumption — instead of being auto-marked ABSENT; upcoming ones
        // simply join the normal clock-in flow.
        LocalDateTime now = LocalDateTime.now();
        int assumedWorked = 0;
        for (StaffShift s : shiftRepository.findAll()) {
            if (s.getCreatedBy() != null) continue;
            s.setCreatedBy(LEGACY_MARKER);
            boolean past = s.getScheduledEnd() != null && s.getScheduledEnd().isBefore(now);
            if (past && s.getClockInAt() == null
                    && Set.of(StaffShift.SCHEDULED, StaffShift.CONFIRMED, StaffShift.COMPLETED).contains(s.getStatus())) {
                s.setClockInAt(s.getScheduledStart());
                s.setClockOutAt(s.getScheduledEnd());
                s.setLateMinutes(0);
                s.setStatus(StaffShift.COMPLETED);
                s.setNotes(appendNote(s.getNotes(), "Recorded before attendance tracking — assumed worked as scheduled."));
                assumedWorked++;
            }
            shiftRepository.save(s);
        }
        if (linked > 0 || assumedWorked > 0) {
            System.out.println("Roster backfill: linked " + linked + " of " + unlinked.size() + " shifts to staff accounts; "
                    + assumedWorked + " pre-attendance shifts recorded as worked as scheduled.");
        }
    }

    private static final String LEGACY_MARKER = "LEGACY_IMPORT";

    // --- helpers ----------------------------------------------------------------------------------

    // Checks a person/date/block/assignment combination and returns the normalised assignment.
    private String validateSlot(UserAccount person, LocalDate date, ShiftBlock block, String rawAssignment, Long excludeId) {
        if (date.isAfter(LocalDate.now().plusDays(maxDaysAhead))) {
            throw new IllegalArgumentException("Shifts can be planned up to " + maxDaysAhead + " days ahead.");
        }
        for (StaffShift other : shiftRepository.findByStaffUsernameAndShiftDate(person.getUsername(), date)) {
            if (!other.getShiftId().equals(excludeId) && !Set.of(StaffShift.CANCELLED).contains(other.getStatus())) {
                throw new IllegalArgumentException(person.getFullName() + " already has a " + other.getShiftType() + " shift on " + date.format(DAY) + ".");
            }
        }
        if (!leaveRepository.findOverlappingFor(person.getUsername(), BLOCKING_LEAVE, date, date).isEmpty()) {
            throw new IllegalArgumentException(person.getFullName() + " is on approved leave on " + date.format(DAY) + ".");
        }

        String assignment = normaliseAssignment(person.getRole(), rawAssignment);
        if (assignment != null) {
            for (StaffShift other : shiftRepository.findByShiftDateAndShiftType(date, block.name())) {
                if (!other.getShiftId().equals(excludeId) && assignment.equals(other.getAssignment())
                        && ACTIVE_STATUSES.contains(other.getStatus())) {
                    throw new IllegalArgumentException(assignment + " is already allocated to " + other.getStaffName() + " for that shift.");
                }
            }
        }
        return assignment;
    }

    private String normaliseAssignment(String role, String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return null;
        if ("TECHNICIAN".equals(role)) {
            return bays.stream().filter(b -> b.equalsIgnoreCase(value)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown service bay: " + value));
        }
        if ("FUEL_ATTENDANT".equals(role)) {
            String digits = value.replaceAll("\\D", "");
            int pump;
            try { pump = Integer.parseInt(digits); } catch (NumberFormatException e) { pump = -1; }
            if (pump < 1 || pump > pumpCount) throw new IllegalArgumentException("Pump must be between 1 and " + pumpCount + ".");
            return "Pump " + pump;
        }
        return null; // other roles aren't allocated to a bay or pump
    }

    private String liveState(StaffShift s, LocalDateTime now) {
        switch (s.getStatus()) {
            case StaffShift.CANCELLED: return "CANCELLED";
            case StaffShift.ABSENT: return "ABSENT";
            case StaffShift.COMPLETED: return "FINISHED";
            case StaffShift.CHECKED_IN: return s.isLate() ? "ON_DUTY_LATE" : "ON_DUTY";
            default:
                if (s.getScheduledStart() == null || now.isBefore(s.getScheduledStart())) return "UPCOMING";
                return now.isAfter(s.getExpectedStart().plusMinutes(lateGraceMinutes)) ? "NOT_ARRIVED" : "DUE_NOW";
        }
    }

    private static ShiftBlock currentBlock(LocalDateTime now) {
        int hour = now.getHour();
        return hour < 8 ? ShiftBlock.NIGHT : hour < 16 ? ShiftBlock.MORNING : ShiftBlock.AFTERNOON;
    }

    private UserAccount schedulablePerson(Authentication auth, String username) {
        if (isBlank(username)) throw new IllegalArgumentException("Select a staff member.");
        UserAccount person = userAccountRepository.findByUsername(username.trim())
                .orElseThrow(() -> new IllegalArgumentException("No staff member named " + username + "."));
        if (!SCHEDULABLE_ROLES.contains(person.getRole())) throw new IllegalArgumentException(person.getFullName() + " isn't a rostered role.");
        if (!person.isAccountEnabled()) throw new IllegalArgumentException(person.getFullName() + "'s account is deactivated.");
        requireCanManage(auth, person.getRole());
        return person;
    }

    private Optional<UserAccount> findStaff(String nameOrUsername) {
        if (nameOrUsername == null) return Optional.empty();
        Optional<UserAccount> byUsername = userAccountRepository.findByUsername(nameOrUsername);
        if (byUsername.isPresent()) return byUsername;
        return userAccountRepository.findAll().stream()
                .filter(u -> nameOrUsername.equalsIgnoreCase(u.getFullName()) && SCHEDULABLE_ROLES.contains(u.getRole()))
                .findFirst();
    }

    private Set<String> manageableRoles(Authentication auth) {
        if (hasAnyRole(auth, FULL_MANAGERS)) return SCHEDULABLE_ROLES;
        Set<String> roles = new HashSet<>();
        auth.getAuthorities().forEach(a -> roles.addAll(SCOPED_MANAGERS.getOrDefault(a.getAuthority(), Set.of())));
        return roles;
    }

    // null = every role.
    private Set<String> visibleRoles(Authentication auth) {
        if (hasAnyRole(auth, FULL_MANAGERS) || hasAnyRole(auth, READ_ALL)) return null;
        return manageableRoles(auth);
    }

    private void requireReader() {
        Set<String> visible = visibleRoles(auth());
        if (visible != null && visible.isEmpty()) throw forbidden("You can't view the full roster.");
    }

    private void requireCanManage(Authentication auth, String role) {
        if (!manageableRoles(auth).contains(role)) throw forbidden("You can't manage shifts for this role.");
    }

    private StaffShift ownShift(Long id) {
        StaffShift shift = find(id);
        if (!auth().getName().equals(shift.getStaffUsername())) throw forbidden("This isn't your shift.");
        return shift;
    }

    private StaffShift find(Long id) {
        return shiftRepository.findById(id).orElseThrow(() -> notFound("Shift not found."));
    }

    private StaffLeave pendingLeave(Long id) {
        StaffLeave leave = leaveRepository.findById(id).orElseThrow(() -> notFound("Leave request not found."));
        requireCanManage(auth(), leave.getRole());
        if (leave.getStaffUsername().equals(auth().getName())) throw forbidden("You can't review your own leave.");
        if (!StaffLeave.PENDING.equals(leave.getStatus())) throw new IllegalArgumentException("This request has already been " + leave.getStatus().toLowerCase() + ".");
        return leave;
    }

    private void stampReview(StaffLeave leave, String note) {
        leave.setReviewedBy(auth().getName());
        leave.setReviewedAt(LocalDateTime.now());
        leave.setReviewNote(trimToNull(note, 300));
    }

    private void notifyLeave(StaffLeave leave, int cancelledShifts) {
        userAccountRepository.findByUsername(leave.getStaffUsername()).ifPresent(u -> emailService.sendPlainEmail(u.getEmail(),
                "Your leave request (" + leave.getFromDate() + " to " + leave.getToDate() + ") was " + leave.getStatus().toLowerCase(),
                "Dear " + u.getFullName() + ",\n\n"
                        + "Your leave request from " + leave.getFromDate() + " to " + leave.getToDate() + " has been "
                        + leave.getStatus().toLowerCase() + " by " + leave.getReviewedBy() + ".\n"
                        + (leave.getReviewNote() != null ? "Note: " + leave.getReviewNote() + "\n" : "")
                        + (cancelledShifts > 0 ? cancelledShifts + " of your scheduled shifts in that period were cancelled.\n" : "")
                        + "\nLanka Auto Care"));
    }

    private static String describe(StaffShift s) {
        return s.getStaffName() + " · " + s.getShiftDate() + " " + s.getShiftType() + (s.getAssignment() != null ? " · " + s.getAssignment() : "");
    }

    private static LocalDate parseDate(String value, String field) {
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException(field + " must be a date (YYYY-MM-DD).");
        }
    }

    private static LocalDateTime parseDateTime(String value, String field) {
        try {
            return LocalDateTime.parse(value.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException(field + " must be a date and time.");
        }
    }

    private static String appendNote(String existing, String note) {
        String combined = existing == null || existing.isBlank() ? note : existing + "\n" + note;
        return combined.length() > 500 ? combined.substring(combined.length() - 500) : combined;
    }

    private static String trimToNull(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static boolean hasAnyRole(Authentication auth, Set<String> roles) {
        return auth.getAuthorities().stream().anyMatch(a -> roles.contains(a.getAuthority()));
    }

    private static Authentication auth() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private static ResponseStatusException forbidden(String msg) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, msg);
    }

    private static ResponseStatusException notFound(String msg) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, msg);
    }
}
