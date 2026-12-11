package com.safar.notification.repository;

import com.safar.notification.entity.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    Page<Notification> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    long countByUserIdAndReadFalse(UUID userId);

    @Modifying
    @Query("UPDATE Notification n SET n.read = true WHERE n.userId = :userId AND n.read = false")
    int markAllAsRead(UUID userId);

    /** Drops older unread notifications of one type for one thing (e.g. a chat conversation). */
    @Modifying
    @Query("DELETE FROM Notification n WHERE n.userId = :userId AND n.type = :type "
            + "AND n.referenceId = :referenceId AND n.read = false")
    int deleteUnread(UUID userId, String type, String referenceId);

    long countByUserIdAndTypeAndReferenceIdAndReadFalse(UUID userId, String type, String referenceId);
}
