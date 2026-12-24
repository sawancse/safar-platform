package com.safar.services.repository;

import com.safar.services.entity.BookingReminder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

public interface BookingReminderRepository extends JpaRepository<BookingReminder, UUID> {

    /** 1 = this reminder is ours to send, 0 = it was sent before. */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO chefs.booking_reminders (booking_id, kind, for_date) VALUES (:bookingId, :kind, :forDate)
        ON CONFLICT (booking_id, kind, for_date) DO NOTHING
        """, nativeQuery = true)
    int claim(@Param("bookingId") UUID bookingId, @Param("kind") String kind, @Param("forDate") LocalDate forDate);
}
