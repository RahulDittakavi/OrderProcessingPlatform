# Order Processing Platform

A local microservices application for managing a product catalog, tracking
inventory, and placing orders. The services communicate through service
discovery and an API gateway; order events are published to Kafka.

## What is in the project

### Order Desk

A browser-based dashboard served by the API gateway at `http://localhost:9000/`.
It lets you:

- View the product catalog, SKU codes, prices, and available stock.
- Add products to the catalog and receive stock for each SKU.
- Place orders and see recent order statuses and totals.
- Refresh the dashboard data.

### Services

| Component | Default port | Responsibilities |
| --- | ---: | --- |
| API Gateway | 9000 | Serves the Order Desk and routes `/api/products/**`, `/api/inventory/**`, and `/api/orders/**` to discovered services. |
| Discovery Server | 8761 | Eureka registry used by the gateway and services. |
| Product Service | 8080 | Creates, lists, reads, updates, and deletes products stored in PostgreSQL. |
| Order Service | 8081 | Creates and lists orders; verifies product details, reserves inventory, and writes order events to an outbox. |
| Inventory Service | 8082 | Manages stock and atomically reserves inventory in PostgreSQL. |

## Architecture

### Runtime

```mermaid
flowchart TB
  user["Browser<br/>SSM port-forward"]

  subgraph host["EC2 t3.medium · Docker Compose"]
    gw["API gateway :9000<br/>Order Desk"]
    eureka["Eureka :8761"]
    prod["Product :8080"]
    ord["Order :8081"]
    inv["Inventory :8082"]
    kafka["Kafka<br/>order-placed-topic"]
    pg[("PostgreSQL 16<br/>productdb · orderdb · inventorydb")]
    prom["Prometheus :9090"]
    graf["Grafana :3000"]
  end

  user --> gw
  gw -->|/api/products| prod
  gw -->|/api/orders| ord
  gw -->|/api/inventory| inv
  gw -.-> eureka

  ord -->|REST via Eureka| prod
  ord -->|reserve stock| inv
  ord -->|outbox events| kafka

  prod --> pg
  ord --> pg
  inv --> pg

  prom --> gw
  prom --> prod
  prom --> ord
  prom --> inv
  prom --> eureka
  graf --> prom
```

### Delivery pipeline and infrastructure

```mermaid
flowchart TB
  dev["Developer<br/>push or pull request"]

  subgraph gha["GitHub Actions"]
    ci["CI<br/>Maven verify ×5 · Go checks · image build"]
    cd["CD · AWS PoC<br/>build 5 service images"]
  end

  subgraph aws["AWS ap-southeast-2 · Terraform"]
    ecr[("Amazon ECR<br/>order-platform")]
    ec2["EC2 t3.medium<br/>deploy.sh pulls, starts, health-checks<br/>and rolls back"]
    sched["EventBridge Scheduler<br/>nightly stop · 00:30 IST"]
  end

  ops["Developer laptop<br/>SSM tunnel"]

  dev --> ci
  ci -->|green on main| cd
  cd -->|push SHA-tagged images| ecr
  cd -->|SSM Run Command| ec2
  ecr -->|pull image| ec2
  sched -->|StopInstances| ec2
  ops -.->|SSM port-forward| ec2
```

### Design notes

- **No inbound ports:** The EC2 security group has no ingress rules. Deployments
  use SSM Run Command, and developers access the services through SSM
  port-forwarding with [`ssm-tunnel.sh`](aws-deploy-pack/scripts/aws/ssm-tunnel.sh).
- **Service-to-service calls:** The Order Service calls Product and Inventory
  directly through Eureka-discovered, load-balanced clients rather than through
  the gateway.
- **Transactional outbox:** Order confirmation and its outbox event are saved
  in one transaction. A scheduled publisher sends events to Kafka with
  at-least-once delivery.
- **End-to-end idempotency:** Orders and inventory reservations use
  idempotency keys so retries and replays do not double-reserve stock.
- **Immutable deploys and rollback:** Images are tagged with the commit SHA.
  `deploy.sh` waits for container health checks and redeploys the last known
  good tag if the new deployment fails.
- **Cost guardrails:** EventBridge stops the instance nightly. CD can also stop
  the instance after a deployment.
- **Deploy credentials:** CD uses a least-privilege IAM user scoped to one ECR
  repository, one EC2 instance, and one SSM document. OIDC was designed but is
  blocked by an organization SCP in this account.

### Main API endpoints

Requests below can be sent through the gateway at `http://localhost:9000`.

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/api/products` | Create a product. |
| `GET` | `/api/products` | List products. |
| `GET` | `/api/products/{id}` | Get one product. |
| `PUT` | `/api/products/{id}` | Update a product. |
| `DELETE` | `/api/products/{id}` | Delete a product. |
| `GET` | `/api/inventory?skuCode={sku}` | Check stock for one or more SKU codes. Repeat `skuCode` to check multiple items. |
| `GET` | `/api/inventory/{skuCode}` | Get stock for a SKU. |
| `POST` | `/api/inventory/{skuCode}/stock` | Add stock for a SKU; send `{"quantity": 10}`. |
| `PUT` | `/api/inventory/reduce-stock?skuCode={sku}&quantity={n}` | Reserve stock; provide an `Idempotency-Key` header. |
| `GET` | `/api/orders` | List orders. |
| `POST` | `/api/orders` | Place an order; provide an `Idempotency-Key` header. |

Order creation is idempotent: repeating a request with the same key and order
details returns the existing order instead of reserving stock again. Reusing
the key with a different product or quantity returns `409 Conflict`.
Inventory reservations also use an idempotency key to prevent a duplicate
reservation. Both order and inventory idempotency keys must be non-blank and
at most 128 characters.

Adding a catalog product does not create inventory. Use **Add stock** on its
catalog row to receive units before placing an order; the order form shows
available quantity and prevents selecting out-of-stock products.

The Order Service saves confirmed orders and their outbox events atomically in
PostgreSQL. A scheduled publisher claims pending outbox rows with
`FOR UPDATE SKIP LOCKED` and retries delivery to the Kafka topic
`order-placed-topic`. Delivery is at least once, so consumers should be
idempotent.

## Technology and local infrastructure

- Java 21 and Spring Boot microservices.
- Spring Cloud Gateway, Eureka, and LoadBalancer.
- PostgreSQL for products, orders/outbox data, and inventory (separate databases).
- Apache Kafka for order events.
- Prometheus, Alertmanager, and Grafana for application metrics, SLO alerts,
  notifications, and dashboards.
- Docker Compose for PostgreSQL, Kafka, the application services, and monitoring.
- Static HTML, CSS, and JavaScript for the Order Desk.

## Run locally

Prerequisites: Docker with the Compose plugin. `curl` is only required for the
optional health-check CLI. Java 21 and PostgreSQL are not required on the host;
the application images and database run in containers.

The SLO rules and Grafana dashboard are maintained in the separate
[`opp-sre`](https://github.com/RahulDittakavi/opp-sre) repository. Clone it
next to this repository for the default Compose path (`../opp-sre`), or set
`OPP_SRE_REPO_DIR` to its location.

The local Compose configuration defaults to the `orderapp` database user and
password. For a different local password, export `DB_PASSWORD` before starting
the stack:

```bash
export DB_PASSWORD='your-local-orderapp-password'
```

Start the infrastructure and services:

```bash
./start-all.sh
```

The script builds the five Java service images and starts the complete stack:
PostgreSQL, Kafka, Eureka, the application services, Prometheus, Alertmanager,
and Grafana.
Compose waits for the database, broker, and application health checks before
reporting success; if startup fails, the script prints container status and
recent logs. Open `http://localhost:9000/` to use the Order Desk.

The databases are created automatically on the first startup. PostgreSQL data
is kept in a named Compose volume when the stack is stopped; `stop-all.sh` does
not delete it. The services can also be started directly with
`docker compose up --build --wait`.
PostgreSQL is published on host port `5433` by default so it can coexist with a
local PostgreSQL server on `5432`; set `POSTGRES_HOST_PORT` to change the host
port. The Compose database starts with a fresh volume and does not import data
from an existing host PostgreSQL instance; that host database is left untouched.

Prometheus is available at `http://localhost:9090`, and Grafana is available
at `http://localhost:3000` (default local login: `admin` / `admin`). The
pre-provisioned **Order Processing Platform** dashboard is in the **Platform**
folder. Set `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD` before starting
Compose to override the local Grafana credentials. Prometheus scrapes
`/actuator/prometheus` from the gateway, discovery server, and all three
application services over the Compose network. Service ports remain published
on the host for local API access and the health-check CLI.
Alertmanager is available at `http://localhost:9093`; see the
[`opp-sre` SLO guide](https://github.com/RahulDittakavi/opp-sre/blob/main/SLO.md)
to configure notifications, review the 30-day objectives, and run the k6 order
load test. The SLO dashboard and alert rules are loaded from `opp-sre`;
Prometheus scrape configuration, Grafana provisioning, and Compose wiring
remain in this repository. See the [SRE runbooks](https://github.com/RahulDittakavi/opp-sre/blob/main/runbooks.md)
and [drill record](https://github.com/RahulDittakavi/opp-sre/blob/main/drills/2026-12-16-order-service-outage.md).
For real local Slack delivery, the ignored local Alertmanager configs use
`global.slack_api_url_file: /run/secrets/slack_webhook_url`. Enter the rotated
URL into the ignored file without echoing it:

```bash
read -r -s -p "New Slack webhook URL: " slack_webhook
printf '%s' "$slack_webhook" > monitoring/alertmanager/slack_webhook_url
unset slack_webhook
chmod 600 monitoring/alertmanager/slack_webhook_url
setfacl -m u:65534:r monitoring/alertmanager/slack_webhook_url
export SLACK_WEBHOOK_URL_FILE=./monitoring/alertmanager/slack_webhook_url
export ALERTMANAGER_CONFIG_FILE=./monitoring/alertmanager/alertmanager.local.yml
```

Compose mounts that file read-only. Keep the variable set when starting the
stack; use `alertmanager.shadow.yml` for the agent shadow profile.

The optional `docker-compose.triage-shadow.yaml` profile connects the standalone
`sre-triage-agent` to Alertmanager without replacing Slack delivery. It requires
an ignored Alertmanager config derived from the local Slack config, with the
agent webhook added to the same receiver, and a local
`sre-triage-agent/.agent_token` file. See the agent repository's README for
setup; firing alerts are still delivered to Slack.

Stop this project's services and containers with:

```bash
./stop-all.sh
```

View service logs with `docker compose logs -f <service-name>` (for example,
`docker compose logs -f order-service`).

## Access AWS-hosted services

The AWS deployment does not expose application ports to the public internet.
Use AWS Systems Manager (SSM) port forwarding to open a local tunnel instead;
this avoids relying on a fixed client IP or the EC2 public IP.

Prerequisites: AWS CLI credentials for the account and region, the Session
Manager plugin, and permission to start an SSM session to the EC2 instance
using the `AWS-StartPortForwardingSession` document. Start the EC2 instance
first if the nightly stop schedule has stopped it. From the repository root,
run one tunnel command per service in a separate terminal:

```bash
./aws-deploy-pack/scripts/aws/ssm-tunnel.sh order-desk
./aws-deploy-pack/scripts/aws/ssm-tunnel.sh grafana
./aws-deploy-pack/scripts/aws/ssm-tunnel.sh prometheus
./aws-deploy-pack/scripts/aws/ssm-tunnel.sh eureka
```

Open the corresponding local URLs while each tunnel is running:
`http://localhost:9000/` (Order Desk), `http://localhost:3000/` (Grafana),
`http://localhost:9090/` (Prometheus), and `http://localhost:8761/` (Eureka).
Press Ctrl+C in a tunnel's terminal to close that connection. The helper reads
the instance ID and region from environment variables. Get them from the
Terraform state in your separate `opp-infra` checkout:

```bash
export INSTANCE_ID="$(terraform -chdir=/path/to/opp-infra/terraform output -raw instance_id)"
export AWS_REGION="$(terraform -chdir=/path/to/opp-infra/terraform output -raw aws_region)"
./aws-deploy-pack/scripts/aws/ssm-tunnel.sh order-desk
```

If the state is in AWS CloudShell, run the output commands there and set
`INSTANCE_ID` and `AWS_REGION` in the environment where you start the tunnel.

### Optional public URL for the Order Desk

The Terraform deployment can create an internet-facing Application Load
Balancer (ALB) that forwards HTTP traffic to the API gateway on port 9000. This
publishes the Order Desk and its `/api/...` routes; it does not expose the
individual services, Eureka, or monitoring tools.

To enable it, set `enable_alb = true` in
`opp-infra/terraform/terraform.tfvars` and apply the Terraform configuration
from the `opp-infra` checkout. Get the public hostname with:

```bash
terraform -chdir=/path/to/opp-infra/terraform output -raw alb_dns_name
```

Open `http://<alb_dns_name>/`. This is HTTP only; a custom domain and HTTPS
certificate are not configured. The ALB continues to incur hourly and public
IPv4 charges even when the EC2 instance is stopped. To remove it after a demo,
set `enable_alb = false` and apply Terraform again. The default is disabled.

### Health-check CLI

The Go CLI checks the health endpoints of all five application services and
checks connectivity to PostgreSQL, Kafka, Prometheus, and Grafana. Run it from
the repository root:

```bash
cd tools/platform-check
go run . -timeout 3s
```

Each check has its own timeout. The command exits with status `1` if any
component is down, so it can also be used in scripts. Run its unit tests with
`go test ./...` from `tools/platform-check`. If PostgreSQL uses a non-default
host port, pass it with `-postgres-address localhost:<port>`.

## Configuration

Defaults are intended for local development. Common environment variable
overrides include:

| Variable | Used for |
| --- | --- |
| `DB_USER`, `DB_PASSWORD` | Compose PostgreSQL credentials; default to `orderapp` for local development. |
| `POSTGRES_HOST_PORT` | Host port mapped to PostgreSQL's container port 5432; defaults to `5433`. |
| `ORDER_DB_URL` | Order Service PostgreSQL URL; Compose sets it to `jdbc:postgresql://postgres:5432/orderdb`. |
| `INVENTORY_DB_URL` | Inventory Service PostgreSQL URL; Compose sets it to `jdbc:postgresql://postgres:5432/inventorydb`. |
| `PRODUCT_DB_URL` | Product Service PostgreSQL URL; Compose sets it to `jdbc:postgresql://postgres:5432/productdb`. |
| `EUREKA_URL` | Eureka registry URL; Compose points services to `discovery-server`. |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka broker address used by Order Service; Compose uses `kafka:29092`. |
| `KAFKA_ADVERTISED_HOST` | Host advertised by Kafka to clients connecting from outside Compose; defaults to `localhost`. |
| `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD` | Local Grafana login; defaults to `admin` / `admin`. |
| `OPP_SRE_REPO_DIR` | Path to the local `opp-sre` checkout; defaults to the sibling directory `../opp-sre`. |
| `ALERTMANAGER_CONFIG_FILE` | Path to an untracked local Alertmanager config; defaults to the Slack example with a placeholder webhook. |
| `SLACK_WEBHOOK_URL_FILE` | Host path to the untracked Slack webhook URL file; mount target is `/run/secrets/slack_webhook_url`. |
| `SMTP_PASSWORD_FILE` | Optional host path to an SMTP password file mounted into Alertmanager at `/run/secrets/smtp_password`. |
| `PRODUCT_ID`, `K6_RATE_PER_SECOND`, `K6_DURATION` | k6 load-test product and request rate/duration; load generation is opt-in. |
| `FLYWAY_BASELINE_ON_MIGRATE` | Set to `true` only when upgrading an existing inventory database that has schema objects but no Flyway history. |

Defaults are for local development only. Set non-default credentials for shared
environments, and do not commit a `.env` file or production credentials.

All three persistence services apply versioned Flyway migrations on startup and
check the resulting schema with Hibernate (`ddl-auto=validate`). Existing data
from removed stores is not automatically imported; the repository contains no
product seed/sample records that need recreating.

## Documentation and API exploration

The Order Service exposes OpenAPI documentation at
`http://localhost:8081/swagger-ui.html`. The backend learning notes are in
[`docs/BACKEND-LEARNING.md`](docs/BACKEND-LEARNING.md).

Import [`postman/OrderProcessingPlatform.postman_collection.json`](postman/OrderProcessingPlatform.postman_collection.json)
into Postman to try the APIs through the gateway. The collection defaults to
`http://localhost:9000`; start the local stack with `./start-all.sh` first.
Create a product with the seeded `iphone_15` inventory SKU before placing an
order. The create request stores the returned product ID for the later requests.
The delete-product request removes the product from the catalog.

## Continuous integration and database tests

The GitHub Actions workflow at `.github/workflows/ci.yml` builds and verifies
all five services, runs formatting, vet, and race-enabled tests for the Go
health-check CLI, checks startup-script syntax, validates Compose, and builds
the application container images on pushes to `main`, pull requests, and
manual runs. CI also validates Prometheus rules, both Alertmanager receiver
examples, and the k6 script. The order-service test suite includes a
Testcontainers integration test that starts PostgreSQL, applies the real Flyway
migrations, validates the Hibernate schema, and checks order persistence.
Running that test locally requires Docker:

```bash
cd order-service
./mvnw -Dapi.version=1.40 -Dtest=OrderPostgresIntegrationTest test
```

The complete CI verification can also be run locally by running
`./mvnw verify` inside each service directory. For `order-service`, use
`./mvnw -Dapi.version=1.40 verify` when your Docker engine requires API 1.40 or
newer.
