package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.TankDipReading;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TankDipReadingRepository extends JpaRepository<TankDipReading, Long> {
    List<TankDipReading> findTop100ByOrderByIdDesc();

    Optional<TankDipReading> findFirstByTankIdOrderByIdDesc(Long tankId);
}
