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

    List<ServiceBooking> findByStatusIn(List<String> statuses);

    List<ServiceBooking> findByCustomerUsernameOrVehicleRegNoIgnoreCaseOrderByPreferredDateDesc(String customerUsername, String vehicleRegNo);

    List<ServiceBooking> findByCustomerUsernameOrderByPreferredDateDesc(String customerUsername);

    List<ServiceBooking> findByAssignedTechnicianUsernameOrderByPreferredDateAsc(String technicianUsername);

    List<ServiceBooking> findByVehicleRegNoIgnoreCaseAndStatusInOrderByPreferredDateDesc(String vehicleRegNo, Collection<String> statuses);

    @Query("SELECT b FROM ServiceBooking b WHERE b.status IN :statuses AND b.preferredDate < :to AND b.preferredDate >= :earliestStart")
    List<ServiceBooking> findActiveNear(Collection<String> statuses, LocalDateTime earliestStart, LocalDateTime to);
}
