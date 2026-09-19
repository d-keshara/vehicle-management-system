package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.entity.SparePart;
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

    public ServiceBooking createBooking(ServiceBooking booking) {
        return serviceBookingRepository.save(booking);
    }

    public List<ServiceBooking> getAllBookings() {
        return serviceBookingRepository.findAll();
    }

    // ENTERPRISE UPGRADE: Automated Cost Calculation & Summary Generation
    public ServiceBooking completeService(Long bookingId, Map<Long, Integer> partsUsed) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        double totalCost = 0.0;
        StringBuilder summaryBuilder = new StringBuilder();

        if (partsUsed != null && !partsUsed.isEmpty()) {
            for (Map.Entry<Long, Integer> entry : partsUsed.entrySet()) {
                Long partId = entry.getKey();
                int qty = entry.getValue();

                // Deduct stock and retrieve the part details instantly
                SparePart usedPart = sparePartService.deductStock(partId, qty);

                // FIX: Convert BigDecimal to double for calculation
                double lineCost = usedPart.getUnitPrice().doubleValue() * qty;
                totalCost += lineCost;

                summaryBuilder.append(qty)
                        .append("x ")
                        .append(usedPart.getName())
                        .append(" (@ Rs.")
                        .append(usedPart.getUnitPrice())
                        .append(")\n");
            }
        }

        booking.setTotalPartsCost(totalCost);
        // FIX: Replaced length() > 0 with !isEmpty() per IDE suggestion
        booking.setPartsUsedSummary(!summaryBuilder.isEmpty() ? summaryBuilder.toString() : "No parts used.");
        booking.setStatus("COMPLETED");

        return serviceBookingRepository.save(booking);
    }
    public ServiceBooking updateJobStatus(Long bookingId, String newStatus, Long technicianId) {
        ServiceBooking booking = serviceBookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found with ID: " + bookingId));

        booking.setStatus(newStatus.toUpperCase());

        if ("IN_PROGRESS".equalsIgnoreCase(newStatus) && technicianId != null) {
            booking.setAssignedTechnicianID(technicianId);
        }

        if ("PENDING".equalsIgnoreCase(newStatus)) {
            booking.setAssignedTechnicianID(null);
        }

        return serviceBookingRepository.save(booking);
    }

    public List<ServiceBooking> getActiveWorkshopJobs() {
        List<String> activeStates = Arrays.asList("IN_BAY", "INSPECTING", "WASHING");
        return serviceBookingRepository.findByStatusIn(activeStates);
    }

    public void deleteBooking(Long bookingId) {
        if (!serviceBookingRepository.existsById(bookingId)) {
            throw new RuntimeException("Error: Booking not found with ID: " + bookingId);
        }
        serviceBookingRepository.deleteById(bookingId);
    }
}