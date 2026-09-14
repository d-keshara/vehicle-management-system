package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.service.CustomerProfileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/customers")
@CrossOrigin(origins = "*")
public class CustomerProfileController {

    @Autowired
    private CustomerProfileService customerProfileService;

    // 1. CREATE: Register customer and vehicle
    @PostMapping
    public ResponseEntity<CustomerProfile> registerCustomer(@RequestBody CustomerProfile customer) {
        CustomerProfile savedCustomer = customerProfileService.registerCustomer(customer);
        return ResponseEntity.ok(savedCustomer);
    }

    // 2. READ: Get all customers
    @GetMapping
    public ResponseEntity<List<CustomerProfile>> getAllCustomers() {
        return ResponseEntity.ok(customerProfileService.getAllCustomers());
    }
}