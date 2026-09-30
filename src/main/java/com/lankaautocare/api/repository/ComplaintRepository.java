package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.Complaint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ComplaintRepository extends JpaRepository<Complaint, Long> {
    // Custom query to let staff quickly find all unresolved tickets
    List<Complaint> findByStatusNot(String status);

    List<Complaint> findByAssignedStaffOrderByDateReportedDesc(String assignedStaff);

    List<Complaint> findByCustomerCustomerIDOrderByDateReportedDesc(Long customerId);

    List<Complaint> findByDateReportedAfter(LocalDateTime since);

    long countByResolvedAtAfter(LocalDateTime since);
}
