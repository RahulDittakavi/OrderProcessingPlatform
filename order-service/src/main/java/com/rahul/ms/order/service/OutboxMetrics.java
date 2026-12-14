package com.rahul.ms.order.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Component;

import com.rahul.ms.order.entity.OutboxEventStatus;
import com.rahul.ms.order.repository.OrderEventOutboxRepository;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

@Component
public class OutboxMetrics {

    public OutboxMetrics(OrderEventOutboxRepository outboxRepository, MeterRegistry meterRegistry) {
        Gauge.builder("order_outbox_failed_events", outboxRepository,
                        repository -> repository.countByStatus(OutboxEventStatus.FAILED))
                .description("Number of order outbox events that have exhausted their retries")
                .register(meterRegistry);
        Gauge.builder("order_outbox_pending_oldest_age_seconds", outboxRepository,
                        repository -> repository.findOldestPendingCreatedAt(
                                        List.of(OutboxEventStatus.PENDING, OutboxEventStatus.PROCESSING))
                                .map(createdAt -> Math.max(0, Duration.between(createdAt, Instant.now()).toMillis())
                                        / 1000.0)
                                .orElse(0.0))
                .description("Age of the oldest pending or processing order outbox event")
                .register(meterRegistry);
        Gauge.builder("order_outbox_events_eligible_30d", outboxRepository,
                        repository -> countEligibleEvents(repository, false))
                .description("Matured order outbox events created in the last 30 days")
                .register(meterRegistry);
        Gauge.builder("order_outbox_events_published_within_30s_30d", outboxRepository,
                        repository -> countEligibleEvents(repository, true))
                .description("Matured order outbox events published within 30 seconds in the last 30 days")
                .register(meterRegistry);
    }

    private long countEligibleEvents(OrderEventOutboxRepository repository, boolean publishedWithinSlo) {
        Instant now = Instant.now();
        Instant windowStart = now.minus(Duration.ofDays(30));
        Instant maturedBefore = now.minusSeconds(30);
        if (publishedWithinSlo) {
            return repository.countPublishedWithin30SecondsBetween(windowStart, maturedBefore);
        }
        return repository.countMaturedEventsCreatedBetween(windowStart, maturedBefore);
    }
}
