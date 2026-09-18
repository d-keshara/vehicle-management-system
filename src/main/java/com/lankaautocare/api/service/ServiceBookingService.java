package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.repository.ServiceBookingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Arrays;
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

    // SPRINT 2: Update live workshop status and assign technician
    public ServiceBooking updateJobStatus(Long bookingId, String newStatus, Long technicianId) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        booking.setStatus(newStatus.toUpperCase());

        // Lock the job to the technician who clicked Start
        if ("IN_PROGRESS".equalsIgnoreCase(newStatus) && technicianId != null) {
            booking.setAssignedTechnicianID(technicianId);
        }

        // Release the job if they click Undo
        if ("PENDING".equalsIgnoreCase(newStatus)) {
            booking.setAssignedTechnicianID(null);
        }

        return serviceBookingRepository.save(booking);
    }

    // SPRINT 2: Fetch only active jobs for the workshop floor dashboard
    public List<ServiceBooking> getActiveWorkshopJobs() {
        // Excludes PENDING and COMPLETED
        List<String> activeStates = Arrays.asList("IN_BAY", "INSPECTING", "WASHING");
        return serviceBookingRepository.findByStatusIn(activeStates);
    }
    // 4. DELETE: Cancel a pending service appointment
    public void deleteBooking(Long bookingId) {
        if (!serviceBookingRepository.existsById(bookingId)) {
            throw new RuntimeException("Error: Booking not found with ID: " + bookingId);
        }
        serviceBookingRepository.deleteById(bookingId);
    }
}