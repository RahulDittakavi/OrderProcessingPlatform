package com.rahul.ms.order.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.rahul.ms.order.entity.OrderEventOutbox;
import com.rahul.ms.order.entity.OutboxEventStatus;

public interface OrderEventOutboxRepository extends JpaRepository<OrderEventOutbox, UUID> {

    @Query(value = """
            SELECT *
            FROM outbox_events
            WHERE (status = 'PENDING'
                   AND (next_attempt_at IS NULL OR next_attempt_at <= CURRENT_TIMESTAMP))
               OR (status = 'PROCESSING' AND next_attempt_at <= CURRENT_TIMESTAMP)
            ORDER BY created_at ASC
            LIMIT 100
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OrderEventOutbox> lockNextAvailableEvents();

    long countByStatus(OutboxEventStatus status);

    @Query("""
            SELECT COUNT(event)
            FROM OrderEventOutbox event
            WHERE event.createdAt >= :windowStart
              AND event.createdAt < :maturedBefore
            """)
    long countMaturedEventsCreatedBetween(
            @Param("windowStart") Instant windowStart,
            @Param("maturedBefore") Instant maturedBefore);

    @Query(value = """
            SELECT COUNT(*)
            FROM outbox_events
            WHERE created_at >= :windowStart
              AND created_at < :maturedBefore
              AND status = 'SENT'
              AND sent_at <= created_at + INTERVAL '30 seconds'
            """, nativeQuery = true)
    long countPublishedWithin30SecondsBetween(
            @Param("windowStart") Instant windowStart,
            @Param("maturedBefore") Instant maturedBefore);

    @Query("""
            SELECT MIN(event.createdAt)
            FROM OrderEventOutbox event
            WHERE event.status IN :statuses
            """)
    Optional<Instant> findOldestPendingCreatedAt(@Param("statuses") List<OutboxEventStatus> statuses);
}
