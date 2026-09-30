package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.RetailTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface RetailTransactionRepository extends JpaRepository<RetailTransaction, Long> {
    List<RetailTransaction> findByTransactionDateBetween(LocalDateTime start, LocalDateTime end);
}