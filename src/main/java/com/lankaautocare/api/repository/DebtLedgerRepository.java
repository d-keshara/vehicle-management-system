package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.DebtLedger;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DebtLedgerRepository extends JpaRepository<DebtLedger, Long> {

    // Spring Boot automatically gives you basic CRUD methods here!

}