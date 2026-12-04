package com.safar.payment.repository;

import com.safar.payment.entity.Payment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByRazorpayOrderId(String razorpayOrderId);
    Optional<Payment> findByRazorpayPaymentId(String razorpayPaymentId);
    Optional<Payment> findFirstByBookingIdOrderByCreatedAtDesc(UUID bookingId);

    /** Captured payments (signed webhook or verified confirm) for these bookings. */
    java.util.List<Payment> findByBookingIdInAndStatusAndRazorpayPaymentIdIsNotNull(
            java.util.Collection<UUID> bookingIds, com.safar.payment.entity.enums.PaymentStatus status);
}
