package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FundsOpening;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface FundsOpeningRepository extends JpaRepository<FundsOpening, Long> {

    Optional<FundsOpening> findTopByOrderByOpeningIdDesc();
}
