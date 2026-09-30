package com.lankaautocare.api.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class ShiftSchedulerService {

    @Autowired
    private PumpShiftService pumpShiftService;

    // Longest a single pump shift may run before it's considered abandoned.
    // Roster blocks are 8 hours, so 12 leaves room for a late handover.
    @Value("${autocare.fuel.max-shift-hours:12}")
    private int maxShiftHours;

    /**
     * Runs at the top of every hour. Previously this ran once at 23:59 and
     * force-closed every open shift — which cut the 00:00-08:00 night shift in
     * half and recorded its whole takings as "missing" cash. Now only shifts
     * that have genuinely overrun are closed, and they're parked in
     * NEEDS_COUNT for a supervisor to enter the real cash and meter figures
     * instead of assuming zero.
     */
    @Scheduled(cron = "0 0 * * * *")
    public void autoCloseOverdueShifts() {
        pumpShiftService.autoCloseOverdueShifts(maxShiftHours);
    }
}
