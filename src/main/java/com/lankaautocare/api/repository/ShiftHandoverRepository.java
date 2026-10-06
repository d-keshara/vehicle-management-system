package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.ShiftHandover;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ShiftHandoverRepository extends JpaRepository<ShiftHandover, Long> {
    List<ShiftHandover> findByStatus(String status);

    List<ShiftHandover> findByShiftStartedAtAfter(LocalDateTime since);

    List<ShiftHandover> findByShiftStartedAtBetween(LocalDateTime start, LocalDateTime end);
}