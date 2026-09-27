package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.PumpAssignment;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.PumpAssignmentRepository;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class ShiftSchedulerService {

    @Autowired
    private PumpAssignmentRepository pumpAssignmentRepository;

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private ShiftHandoverRepository shiftHandoverRepository;

    @Autowired
    private AuditLogService auditLogService;

    /**
     * Executes automatically every night at 11:59 PM (23:59:00).
     */
    @Scheduled(cron = "0 59 23 * * ?")
    @Transactional
    public void autoCloseOrphanedShifts() {

        List<PumpAssignment> activeAssignments = pumpAssignmentRepository.findByStatus("ACTIVE");

        if (activeAssignments.isEmpty()) {
            auditLogService.logAction("SYSTEM_MAINTENANCE", "Midnight shift sweep completed. No orphaned shifts found.");
            return;
        }

        for (PumpAssignment assignment : activeAssignments) {

            List<FuelSale> shiftSales = fuelSaleRepository.findAll().stream()
                    .filter(s -> assignment.getAttendantUsername().equals(s.getAttendantName()))
                    .filter(s -> s.getSaleDate() != null && s.getSaleDate().isAfter(assignment.getShiftStartedAt()))
                    .toList();

            double expectedCash = shiftSales.stream().mapToDouble(FuelSale::getTotalCost).sum();

            double declaredCash = 0.0;
            double variance = declaredCash - expectedCash;

            assignment.setStatus("ENDED");
            pumpAssignmentRepository.save(assignment);

            ShiftHandover handover = new ShiftHandover();
            handover.setPumpNumber(assignment.getPumpNumber());
            handover.setAttendantUsername(assignment.getAttendantUsername());
            handover.setSupervisorUsername("SYSTEM_AUTO_SWEEP");
            handover.setShiftStartedAt(assignment.getShiftStartedAt());
            handover.setShiftEndedAt(LocalDateTime.now());
            handover.setExpectedCash(expectedCash);
            handover.setDeclaredCash(declaredCash);
            handover.setVariance(variance);
            handover.setStatus("SYSTEM_FORCE_CLOSED");

            shiftHandoverRepository.save(handover);

            String logMsg = String.format("SYSTEM FORCE CLOSE: Pump %d was abandoned by %s. Shift forcibly closed with Rs.%.2f expected cash missing.",
                    assignment.getPumpNumber(), assignment.getAttendantUsername(), expectedCash);
            auditLogService.logAction("CRITICAL_SHIFT_ABANDONED", logMsg);
        }
    }
}
