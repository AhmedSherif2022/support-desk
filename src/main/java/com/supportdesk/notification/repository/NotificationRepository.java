package com.supportdesk.notification.repository;

import com.supportdesk.notification.entity.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long>
{
    Page<Notification> findByRecipientIdOrderByIdDesc(Long recipientId, Pageable pageable);

    List<Notification> findTop4ByRecipientIdAndReadAtIsNullOrderByIdDesc(Long recipientId);

    long countByRecipientIdAndReadAtIsNull(Long recipientId);

    /** E9-S2: this person's newest notification, read or not; 0 when they have none. */
    @Query("select coalesce(max(n.id), 0) from Notification n where n.recipientId = :recipientId")
    long findLastId(Long recipientId);

    /** E9-S2: what a screen missed since the last notification it received, oldest first. */
    List<Notification> findByRecipientIdAndIdGreaterThanOrderById(Long recipientId, Long lastId);

    @Modifying(clearAutomatically = true)
    @Query("update Notification n set n.readAt = :now where n.recipientId = :recipientId and n.readAt is null")
    int markAllRead(Long recipientId, Instant now);
}
