package com.rahul.ms.order.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.rahul.ms.order.entity.OutboxEventStatus;
import com.rahul.ms.order.repository.OrderEventOutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class OutboxMetricsTest {

    @Test
    void exposesOutboxFailureFreshnessAndPendingAgeGauges() {
        var outboxRepository = mock(OrderEventOutboxRepository.class);
        var meterRegistry = new SimpleMeterRegistry();
        when(outboxRepository.countByStatus(OutboxEventStatus.FAILED)).thenReturn(3L);
        when(outboxRepository.countMaturedEventsCreatedBetween(any(), any())).thenReturn(10L);
        when(outboxRepository.countPublishedWithin30SecondsBetween(any(), any())).thenReturn(9L);
        when(outboxRepository.findOldestPendingCreatedAt(
                List.of(OutboxEventStatus.PENDING, OutboxEventStatus.PROCESSING)))
                .thenReturn(Optional.of(Instant.now().minusSeconds(90)));

        new OutboxMetrics(outboxRepository, meterRegistry);

        assertEquals(3.0, meterRegistry.get("order_outbox_failed_events").gauge().value());
        assertEquals(10.0, meterRegistry.get("order_outbox_events_eligible_30d").gauge().value());
        assertEquals(9.0, meterRegistry.get("order_outbox_events_published_within_30s_30d").gauge().value());
        double pendingAge = meterRegistry.get("order_outbox_pending_oldest_age_seconds").gauge().value();
        assertTrue(pendingAge >= 90.0 && pendingAge < 100.0);
    }
}
