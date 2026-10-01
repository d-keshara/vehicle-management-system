package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.DayClose;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface DayCloseRepository extends JpaRepository<DayClose, Long> {

    Optional<DayClose> findByBusinessDate(LocalDate businessDate);

    List<DayClose> findByBusinessDateBetweenOrderByBusinessDateDesc(LocalDate from, LocalDate to);
}
