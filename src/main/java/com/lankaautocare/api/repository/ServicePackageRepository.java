package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.ServicePackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ServicePackageRepository extends JpaRepository<ServicePackage, Long> {

    List<ServicePackage> findByActiveTrueOrderByPriceAsc();

    List<ServicePackage> findAllByOrderByActiveDescNameAsc();

    Optional<ServicePackage> findFirstByNameIgnoreCase(String name);
}
