package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.TechnicianSalary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface TechnicianSalaryRepository extends JpaRepository<TechnicianSalary, Long> {
    boolean existsByTechnicianEmailAndMonth(String technicianEmail, String month);

    // NEW: Fetch a user's personal salary history
    List<TechnicianSalary> findByTechnicianNameOrderBySalaryIdDesc(String technicianName);
}