package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.SparePart;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SparePartRepository extends JpaRepository<SparePart, Long> {

    Optional<SparePart> findFirstByPartCodeIgnoreCase(String partCode);
}
