package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.StaffLeave;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

@Repository
public interface StaffLeaveRepository extends JpaRepository<StaffLeave, Long> {

    List<StaffLeave> findByStaffUsernameOrderByFromDateDesc(String staffUsername);

    List<StaffLeave> findAllByOrderByCreatedAtDesc();

    // Leave of the given statuses that overlaps [from, to].
    @Query("SELECT l FROM StaffLeave l WHERE l.status IN :statuses AND l.fromDate <= :to AND l.toDate >= :from")
    List<StaffLeave> findOverlapping(Collection<String> statuses, LocalDate from, LocalDate to);

    @Query("SELECT l FROM StaffLeave l WHERE l.staffUsername = :username AND l.status IN :statuses AND l.fromDate <= :to AND l.toDate >= :from")
    List<StaffLeave> findOverlappingFor(String username, Collection<String> statuses, LocalDate from, LocalDate to);
}
