package com.rahul.ms.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.rahul.ms.order.entity.Order;
import com.rahul.ms.order.entity.OrderStatus;
import com.rahul.ms.order.repository.OrderEventOutboxRepository;
import com.rahul.ms.order.repository.OrderRepository;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.hibernate.ddl-auto=validate",
        "order.events.publisher.initial-delay=60000"
})
class OrderPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderEventOutboxRepository outboxRepository;

    @Test
    void appliesMigrationsAndPersistsOrdersWithThePostgresSchema() {
        Integer appliedMigrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('1', '2', '3', '4', '5', '6') AND success",
                Integer.class);
        Integer skuColumnCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_name = 'orders' AND column_name = 'product_sku_code'
                """,
                Integer.class);
        Integer createdAtColumnCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_name = 'orders' AND column_name = 'created_at'
                """,
                Integer.class);
        assertEquals(6, appliedMigrations);
        assertEquals(1, skuColumnCount);
        assertEquals(1, createdAtColumnCount);

        Order savedOrder = orderRepository.saveAndFlush(Order.builder()
                .idempotencyKey("postgres-integration-test")
                .orderNumber("postgres-integration-order")
                .productId("product-123")
                .productSkuCode("sku-456")
                .quantity(2)
                .price(new BigDecimal("99.98"))
                .status(OrderStatus.PENDING)
                .build());

        Order reloadedOrder = orderRepository.findById(savedOrder.getId()).orElseThrow();
        assertNotNull(reloadedOrder.getId());
        assertEquals("sku-456", reloadedOrder.getProductSkuCode());
        assertEquals(new BigDecimal("99.98"), reloadedOrder.getPrice());
        assertNotNull(reloadedOrder.getCreatedAt());
        assertEquals(1, orderRepository.findTop100ByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(
                OrderStatus.PENDING, Instant.now().plusSeconds(1)).size());
    }

    @Test
    void countsOnlyMaturedEventsPublishedWithinThirtySeconds() {
        Instant now = Instant.now();
        Instant windowStart = now.minusSeconds(3600);
        Instant maturedBefore = now.minusSeconds(30);
        insertOutboxEvent("SENT", now.minusSeconds(60), now.minusSeconds(40));
        insertOutboxEvent("SENT", now.minusSeconds(60), now.minusSeconds(20));
        insertOutboxEvent("PENDING", now.minusSeconds(60), null);
        insertOutboxEvent("PENDING", now.minusSeconds(10), null);

        assertEquals(3, outboxRepository.countMaturedEventsCreatedBetween(windowStart, maturedBefore));
        assertEquals(1, outboxRepository.countPublishedWithin30SecondsBetween(windowStart, maturedBefore));
    }

    private void insertOutboxEvent(String status, Instant createdAt, Instant sentAt) {
        jdbcTemplate.update("""
                INSERT INTO outbox_events (
                    id, aggregate_id, event_type, payload, status, retry_count, created_at, sent_at
                ) VALUES (?, ?, 'OrderPlaced', '{}'::jsonb, ?, 0, ?, ?)
                """,
                UUID.randomUUID(),
                UUID.randomUUID().toString(),
                status,
                java.sql.Timestamp.from(createdAt),
                sentAt == null ? null : java.sql.Timestamp.from(sentAt));
    }
}
