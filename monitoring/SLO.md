# Service-level objectives

These objectives describe the local and EC2 Docker Compose deployment. The
Prometheus rules are in `monitoring/rules/order-processing.yml`; the SLO
dashboard is provisioned from `monitoring/grafana/dashboards/slos.json`.

| SLI | Objective | Measurement |
| --- | ---: | --- |
| Order creation availability | At least 99.5% over 30 days | Non-5xx responses for `POST /api/orders` through the API gateway. |
| Order creation latency | At least 95% within 500 ms over 30 days | Gateway request histogram for order-service `POST` requests; the 500 ms bucket is treated as within target. |
| Outbox freshness | At least 99% over 30 days | Matured outbox events sent to Kafka no later than 30 seconds after `created_at`. |

The order API indicators use the Spring Cloud Gateway
`spring_cloud_gateway_requests` timer, filtered by `routeId="order-service"`
and `httpMethod="POST"`. The gateway histogram has a 500 ms service-level
bucket. Prometheus retains 35 days so the 30-day request windows remain
available.

Outbox counts are read from the persisted outbox timestamps. Events younger
than 30 seconds are excluded until they have had time to meet or miss the
freshness objective. Failed events and events published after 30 seconds count
as misses. If no matured events exist, the ratio is absent rather than shown as
a passing SLO.

## Burn-rate notifications

The API SLOs have multi-window alerts. Page-level notifications require the
short and long windows to exceed 14.4x burn; ticket-level notifications require
both windows to exceed 6x burn. Here, “page” means a high-priority Slack/email
notification only: this project has no 24/7 paging integration.

| SLI | Error budget | Page-level windows | Ticket-level windows |
| --- | ---: | --- | --- |
| Availability | 0.5% | 5m and 1h, both above 7.2% errors | 30m and 6h, both above 3% errors |
| Latency | 5% | 5m and 1h, both above 72% over 500 ms | 30m and 6h, both above 30% over 500 ms |

The outbox freshness SLO also has a ticket alert when the rolling 30-day ratio
falls below 99%. Separate outbox alerts detect a rising failed-event count and
an oldest pending/processing event older than two minutes.

## Load generation

Create a catalog product and ensure it has enough inventory first. The k6
scenario creates a new order per iteration and therefore consumes one stock
unit per request. From the repository root, set a product ID and run:

```bash
PRODUCT_ID=<product-id> docker compose --profile loadtest run --rm k6
```

By default this sends one order per second for one minute and fails its
thresholds if the server-error rate reaches 0.5% or p95 exceeds 500 ms. Tune
`K6_RATE_PER_SECOND` and `K6_DURATION` for a controlled run. Avoid running it
against a shared or production environment without approval and sufficient
inventory.

## Notification setup

Alertmanager is included in Compose. Choose a tracked example, copy it to
`monitoring/alertmanager/alertmanager.local.yml`, and set
`ALERTMANAGER_CONFIG_FILE=./monitoring/alertmanager/alertmanager.local.yml` in
the root `.env` file. The Slack example contains a placeholder webhook; replace
it with an incoming webhook. The email example has placeholder SMTP and
recipient settings; replace them with your relay and mailbox. For authenticated
SMTP, set `SMTP_PASSWORD_FILE` in `.env` to a protected host file containing
the password. Never commit webhook URLs, SMTP credentials, or the local config.
