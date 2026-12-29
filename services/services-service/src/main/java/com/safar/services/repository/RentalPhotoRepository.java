package com.safar.services.repository;

import com.safar.services.entity.RentalPhoto;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RentalPhotoRepository extends JpaRepository<RentalPhoto, UUID> {
    List<RentalPhoto> findByEventBookingIdOrderByCreatedAt(UUID eventBookingId);
}
