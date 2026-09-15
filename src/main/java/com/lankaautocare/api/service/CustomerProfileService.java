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

    // Register a new customer with validation
    public CustomerProfile registerCustomer(CustomerProfile customer) {
        if (customerProfileRepository.existsByEmail(customer.getEmail())) {
            throw new RuntimeException("Error: A customer with this email already exists.");
        }
        return customerProfileRepository.save(customer);
    }

    public List<CustomerProfile> getAllCustomers() {
        return customerProfileRepository.findAll();
    }
}