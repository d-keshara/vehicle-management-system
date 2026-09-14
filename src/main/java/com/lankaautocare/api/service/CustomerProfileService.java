package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CustomerProfileService {

    @Autowired
    private CustomerProfileRepository customerProfileRepository;

    // Register a new customer and vehicle
    public CustomerProfile registerCustomer(CustomerProfile customer) {
        return customerProfileRepository.save(customer);
    }

    // Fetch all registered customers
    public List<CustomerProfile> getAllCustomers() {
        return customerProfileRepository.findAll();
    }
}