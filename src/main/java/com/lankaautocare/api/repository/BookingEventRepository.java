package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.BookingEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface BookingEventRepository extends JpaRepository<BookingEvent, Long> {

    List<BookingEvent> findByBookingBookingIDOrderByCreatedAtAsc(Long bookingId);

    @Modifying
    @Query("DELETE FROM BookingEvent e WHERE e.booking.bookingID = :bookingId")
    void deleteByBookingId(Long bookingId);
}
