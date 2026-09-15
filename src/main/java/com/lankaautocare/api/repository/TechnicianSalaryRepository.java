package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.TechnicianSalary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface TechnicianSalaryRepository extends JpaRepository<TechnicianSalary, Long> {

    // Checks if a salary was already processed for this technician in this specific month
    boolean existsByTechnicianEmailAndMonth(String technicianEmail, String month);
}