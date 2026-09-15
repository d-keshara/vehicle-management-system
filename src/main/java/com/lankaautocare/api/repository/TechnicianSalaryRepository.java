package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.TechnicianSalary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface TechnicianSalaryRepository extends JpaRepository<TechnicianSalary, Long> {
}