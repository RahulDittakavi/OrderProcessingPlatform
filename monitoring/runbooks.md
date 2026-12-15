# Alert runbooks

Use the Prometheus expression browser and the provisioned SLO dashboard first.
All thresholds and recording rules are defined in
`monitoring/rules/order-processing.yml`.

## OrderCreateAvailabilityHighBurnPage

1. Check the `order_create` availability error-ratio recordings for 5m and 1h.
   Confirm the API gateway is scraping and inspect gateway/service health.
2. Inspect `api-gateway`, `order-service`, `product-service`, and
   `inventory-service` logs for the alert window. Check database, Kafka, and
   Eureka health before attributing the failures to order creation.
3. If a recent release correlates with the errors, stop further promotion and
   roll back using the existing AWS deploy procedure. Otherwise mitigate the
   failing dependency and verify a new order returns successfully.
4. Record the impact and follow up with a ticket/postmortem if the budget was
   materially consumed.

## OrderCreateAvailabilityHighBurnTicket

1. Compare the 30m and 6h error ratios and identify when the burn began.
2. Review gateway and order-service logs, HTTP status codes, and dependency
   health. Distinguish client errors from 5xx responses; only 5xx count against
   this SLI.
3. Create a work item for the responsible failure mode and verify the ratio
   recovers after the fix.

## OrderCreateLatencyHighBurnPage

1. Confirm the 5m and 1h fractions above 500 ms and compare them with the
   order-creation p95 panel.
2. Check CPU/heap pressure and request latency in the gateway and order
   service, then inspect PostgreSQL, Kafka, and downstream Product/Inventory
   calls for saturation or timeouts.
3. If latency began with a deployment, pause promotion and roll back. Otherwise
   mitigate the saturated dependency and verify p95 returns below target.

## OrderCreateLatencyHighBurnTicket

1. Compare the 30m and 6h over-500ms ratios and note the start time.
2. Use service logs and the platform dashboard to locate the slow hop. Review
   recent changes, JVM pressure, database query time, and downstream request
   failures.
3. Create a follow-up issue with the slow dependency and verify the latency
   ratio improves after mitigation.

## OrderOutboxFreshnessSloBreach

1. Check `order_outbox_events_eligible_30d`,
   `order_outbox_events_published_within_30s_30d`, and the 30-day freshness
   ratio. Confirm that there is enough event volume to interpret the ratio.
2. Inspect the oldest pending age, failed-event count, and order-service logs.
   Check Kafka broker health and database connectivity.
3. Resolve the publisher/broker issue, then verify new events are published
   within 30 seconds. Historical misses remain in the rolling 30-day cohort
   until they age out.

## OrderOutboxFailuresIncreasing

1. Check the current `order_outbox_failed_events` value and its 15-minute
   change. Inspect order-service logs for retry exhaustion and Kafka delivery
   failures.
2. Verify Kafka topic/broker health and database access. Identify whether the
   affected events are isolated or indicate a wider outage.
3. Fix the underlying cause before considering any event replay. Do not delete
   or manually edit outbox rows as a first response.

## OrderOutboxOldestPendingTooOld

1. Check `order_outbox_pending_oldest_age_seconds` and the SLO dashboard to see
   whether the queue is growing or one event is stuck.
2. Inspect order-service publisher logs, the outbox row status/retry count, and
   Kafka broker/topic health. Check for a stopped publisher or database lock.
3. Restore publishing, then confirm the oldest age falls and the outbox
   freshness ratio recovers. Avoid direct database edits unless following a
   reviewed recovery procedure.
