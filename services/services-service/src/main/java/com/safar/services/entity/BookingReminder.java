package com.safar.services.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/** A reminder that was sent for a service booking (V52). */
@Entity
@Table(name = "booking_reminders", schema = "chefs")
@Data
public class BookingReminder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "booking_id", nullable = false)
    private UUID bookingId;

    @Column(nullable = false, length = 24)
    private String kind;

    @Column(name = "for_date", nullable = false)
    private LocalDate forDate;

    @Column(name = "sent_at", nullable = false)
    private OffsetDateTime sentAt;
}
