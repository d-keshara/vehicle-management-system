package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.ServiceBooking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface ServiceBookingRepository extends JpaRepository<ServiceBooking, Long> {

    // Custom query to pull active jobs for the live dashboard
    List<ServiceBooking> findByStatusIn(List<String> statuses);

    // CRM service history: bookings made from the customer's web account, plus
    // walk-in job cards opened by staff for the customer's vehicle.
    List<ServiceBooking> findByCustomerUsernameOrVehicleRegNoIgnoreCaseOrderByPreferredDateDesc(String customerUsername, String vehicleRegNo);
}