package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.PumpAssignment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PumpAssignmentRepository extends JpaRepository<PumpAssignment, Long> {
    List<PumpAssignment> findByStatus(String status);
    List<PumpAssignment> findByPumpNumberAndStatus(Integer pumpNumber, String status);
    List<PumpAssignment> findByAttendantUsernameAndStatus(String attendantUsername, String status);

    List<PumpAssignment> findByStatusAndShiftStartedAtBefore(String status, LocalDateTime cutoff);

    // Closing a shift takes an exclusive lock on it; recording or voiding a
    // sale takes a shared one. A sale therefore can't land in a shift in the
    // middle of being closed (and silently miss the reconciliation).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM PumpAssignment a WHERE a.pumpNumber = :pumpNumber AND a.status = 'ACTIVE'")
    List<PumpAssignment> findActiveByPumpForUpdate(@Param("pumpNumber") Integer pumpNumber);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT a FROM PumpAssignment a WHERE a.pumpNumber = :pumpNumber AND a.status = 'ACTIVE'")
    List<PumpAssignment> findActiveByPumpForShare(@Param("pumpNumber") Integer pumpNumber);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT a FROM PumpAssignment a WHERE a.attendantUsername = :username AND a.status = 'ACTIVE'")
    List<PumpAssignment> findActiveByAttendantForShare(@Param("username") String username);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT a FROM PumpAssignment a WHERE a.id = :id")
    Optional<PumpAssignment> findByIdForShare(@Param("id") Long id);

    // Latest known meter reading for a pump — the floor for the next opening reading.
    Optional<PumpAssignment> findFirstByPumpNumberAndClosingMeterReadingIsNotNullOrderByIdDesc(Integer pumpNumber);

    // The shift that followed this one on the same pump (if any) — its
    // opening reading is the ceiling for a late closing reading.
    Optional<PumpAssignment> findFirstByPumpNumberAndIdGreaterThanOrderByIdAsc(Integer pumpNumber, Long id);
}
