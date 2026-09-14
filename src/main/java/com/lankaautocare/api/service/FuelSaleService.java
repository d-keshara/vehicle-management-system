package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.repository.FuelSaleRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class FuelSaleService {

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    // Record a new fuel transaction
    public FuelSale recordSale(FuelSale fuelSale) {
        return fuelSaleRepository.save(fuelSale);
    }

    // Fetch all fuel transactions
    public List<FuelSale> getAllSales() {
        return fuelSaleRepository.findAll();
    }
}