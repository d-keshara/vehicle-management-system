package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelSale;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface FuelSaleRepository extends JpaRepository<FuelSale, Long> {
}