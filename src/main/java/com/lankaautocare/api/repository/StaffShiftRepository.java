package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.StaffShift;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

@Repository
public interface StaffShiftRepository extends JpaRepository<StaffShift, Long> {

    // Find everyone working on a specific date
    List<StaffShift> findByShiftDate(LocalDate shiftDate);

    // Find all scheduled shifts for a specific employee
    List<StaffShift> findByStaffName(String staffName);

    List<StaffShift> findByStaffUsernameOrderByShiftDateDesc(String staffUsername);

    List<StaffShift> findByShiftDateBetweenOrderByShiftDateAsc(LocalDate from, LocalDate to);

    List<StaffShift> findByStaffUsernameAndShiftDateBetweenOrderByShiftDateAsc(String staffUsername, LocalDate from, LocalDate to);

    List<StaffShift> findByStaffUsernameAndShiftDate(String staffUsername, LocalDate shiftDate);

    List<StaffShift> findByShiftDateAndShiftType(LocalDate shiftDate, String shiftType);

    List<StaffShift> findByStatusIn(Collection<String> statuses);

    List<StaffShift> findByStaffUsernameIsNull();
}
