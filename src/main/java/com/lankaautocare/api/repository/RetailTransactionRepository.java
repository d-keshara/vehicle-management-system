package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.RetailTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RetailTransactionRepository extends JpaRepository<RetailTransaction, Long> {
}