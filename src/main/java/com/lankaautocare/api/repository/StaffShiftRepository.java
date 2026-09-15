package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.StaffShift;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface StaffShiftRepository extends JpaRepository<StaffShift, Long> {

    // Find everyone working on a specific date
    List<StaffShift> findByShiftDate(LocalDate shiftDate);

    // Find all scheduled shifts for a specific employee
    List<StaffShift> findByStaffName(String staffName);
}