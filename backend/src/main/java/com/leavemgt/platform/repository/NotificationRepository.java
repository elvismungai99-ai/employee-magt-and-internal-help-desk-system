package com.leavemgt.platform.repository;

import com.leavemgt.platform.entity.Notification;
import com.leavemgt.platform.entity.NotificationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findByStatus(NotificationStatus status);

    List<Notification> findByEventId(UUID eventId);

    List<Notification> findByRecipientIdOrderByCreatedAtDesc(UUID recipientId);

    @Query("SELECT n FROM Notification n LEFT JOIN FETCH n.event WHERE n.recipient.id = :recipientId ORDER BY n.createdAt DESC")
    List<Notification> findRecentWithEventByRecipientId(@Param("recipientId") UUID recipientId, org.springframework.data.domain.Pageable pageable);

    @Modifying
    @Query("UPDATE Notification n SET n.readAt = :now WHERE n.recipient.id = :recipientId AND n.readAt IS NULL")
    int markAllReadByRecipientId(@Param("recipientId") UUID recipientId, @Param("now") OffsetDateTime now);
}
