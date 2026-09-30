package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.ComplaintEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ComplaintEventRepository extends JpaRepository<ComplaintEvent, Long> {

    List<ComplaintEvent> findByComplaintTicketIdOrderByCreatedAtAsc(Long ticketId);

    @Modifying
    @Query("DELETE FROM ComplaintEvent e WHERE e.complaint.ticketId = :ticketId")
    void deleteByTicketId(Long ticketId);
}
