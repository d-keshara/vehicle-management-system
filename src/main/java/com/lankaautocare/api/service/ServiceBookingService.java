package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.repository.ServiceBookingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class ServiceBookingService {

    @Autowired
    private ServiceBookingRepository serviceBookingRepository;

    @Autowired
    private SparePartService sparePartService;

    // CREATE: Submit a new booking request
    public ServiceBooking createBooking(ServiceBooking booking) {
        return serviceBookingRepository.save(booking);
    }

    // READ: Get all bookings
    public List<ServiceBooking> getAllBookings() {
        return serviceBookingRepository.findAll();
    }

    // SPRINT 2: Complete booking and trigger inventory deduction
    public ServiceBooking completeService(Long bookingId, Map<Long, Integer> partsUsed) {
        // 1. Find the booking
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        // 2. Deduct all used parts from inventory
        if (partsUsed != null && !partsUsed.isEmpty()) {
            for (Map.Entry<Long, Integer> entry : partsUsed.entrySet()) {
                sparePartService.deductStock(entry.getKey(), entry.getValue());
            }
        }

        // 3. Update booking status
        booking.setStatus("COMPLETED");
        return serviceBookingRepository.save(booking);
    }
}