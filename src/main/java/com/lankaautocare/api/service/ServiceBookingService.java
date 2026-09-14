package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.repository.ServiceBookingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ServiceBookingService {

    @Autowired
    private ServiceBookingRepository serviceBookingRepository;

    // Create a new service appointment
    public ServiceBooking createBooking(ServiceBooking booking) {
        return serviceBookingRepository.save(booking);
    }

    // Fetch all bookings for the manager dashboard
    public List<ServiceBooking> getAllBookings() {
        return serviceBookingRepository.findAll();
    }
}