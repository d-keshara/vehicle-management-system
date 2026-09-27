package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.PumpAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PumpAssignmentRepository extends JpaRepository<PumpAssignment, Long> {
    List<PumpAssignment> findByStatus(String status);
    List<PumpAssignment> findByPumpNumberAndStatus(Integer pumpNumber, String status);
    List<PumpAssignment> findByAttendantUsernameAndStatus(String attendantUsername, String status);
}