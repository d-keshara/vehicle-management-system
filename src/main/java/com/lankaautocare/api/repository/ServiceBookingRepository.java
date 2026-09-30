package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.ServiceBooking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface ServiceBookingRepository extends JpaRepository<ServiceBooking, Long> {

    // Custom query to pull active jobs for the live dashboard
    List<ServiceBooking> findByStatusIn(List<String> statuses);

    // CRM service history: bookings made from the customer's web account, plus
    // walk-in job cards opened by staff for the customer's vehicle.
    List<ServiceBooking> findByCustomerUsernameOrVehicleRegNoIgnoreCaseOrderByPreferredDateDesc(String customerUsername, String vehicleRegNo);

    List<ServiceBooking> findByCustomerUsernameOrderByPreferredDateDesc(String customerUsername);

    List<ServiceBooking> findByAssignedTechnicianUsernameOrderByPreferredDateAsc(String technicianUsername);

    List<ServiceBooking> findByVehicleRegNoIgnoreCaseAndStatusInOrderByPreferredDateDesc(String vehicleRegNo, Collection<String> statuses);

    // Active bookings that could overlap a window: starting before its end and
    // no earlier than the longest job could have started (filtered precisely in code).
    @Query("SELECT b FROM ServiceBooking b WHERE b.status IN :statuses AND b.preferredDate < :to AND b.preferredDate >= :earliestStart")
    List<ServiceBooking> findActiveNear(Collection<String> statuses, LocalDateTime earliestStart, LocalDateTime to);
}
