# EventFlow — Distributed Order & Fulfillment Platform

An event-driven, fault-tolerant e-commerce order processing platform built with **Java 21, Spring Boot 3.4.5, Spring Cloud AWS, AWS SDK v2, DynamoDB, SNS, SQS, PostgreSQL 15, LocalStack, React 18, TypeScript, Vite, Tailwind CSS, Testcontainers, and k6**.

Everything runs **100% locally at zero AWS cost** via Docker Compose + LocalStack.

---

## Problem Statement

Naive e-commerce APIs process orders, inventory checks, and payments synchronously inside one database transaction or chain of blocking HTTP calls. Under traffic spikes or partial outages, they suffer from:
- **Duplicate orders & double charges** when clients retry timed-out requests
- **Overselling** when concurrent buyers race for limited flash-sale stock
- **Lost events / dual-write bugs** when a database commits but the message broker publish fails
- **Corrupted state** from duplicate or out-of-order async messages
- **Cascading failures** when downstream gateways time out without backoff or DLQ isolation

**EventFlow** solves these with a choreography-based **Saga**, atomic conditional writes, transactional inbox/outbox patterns, exponential backoff with jitter, Dead Letter Queues (DLQs) with safe replay, and end-to-end correlation tracing.

---

## Key Features

- **Idempotent Order Ingestion (`order-service`, `:8081`)**
  - Requires `Idempotency-Key` header; enforces atomic claim via DynamoDB conditional `PutItem`
  - SHA-256 canonical request hashing rejects same-key payload mismatches (`422 Unprocessable Entity`)
  - Concurrent duplicate requests return `409 Conflict`; completed keys replay exact stored JSON (`X-Idempotency-Replayed: true`)
  - Handles **asynchronous DynamoDB TTL lag** (`expiresAt <= :now` checked in code) and stuck `IN_PROGRESS` lease recovery (`30s`)
  - Server-side price lookup from `InventoryTable` (never trusts client-submitted prices)
  - Monotonic order state machine (`PENDING → RESERVED → PAID | FAILED`) prevents delayed events from reverting terminal states
- **Concurrency-Safe Inventory Reservation (`inventory-service`, `:8082`)**
  - Atomic multi-SKU reservation via DynamoDB **`TransactWriteItems`** (`availableQty >= :qty`) + `InventoryReservationsTable` guard — zero overselling, zero partial reservation
  - Idempotent compensating stock release on `PaymentFailed` (`RESERVED → RELEASED`) — duplicate failure events cannot double-release stock
  - Unified **DLQ inspection & safe delete-after-send replay API** (`/api/v1/dlq/**`) across all 4 DLQs (`maxReceiveCount = 3`)
- **ACID Payment Ledger & Transactional Outbox (`payment-service`, `:8083`)**
  - PostgreSQL 15 schema (`ddl-auto: validate`) with database-enforced `UNIQUE` constraints on `order_id`, `idempotency_key`, and `transaction_ref`, integer `amount_cents > 0`
  - Single ACID transaction persists `payments` + `payment_attempts` + `processed_events` (inbox) + `outbox_events` (outbox)
  - Outbox relay polls unpublished rows using a **partial index** and **`FOR UPDATE SKIP LOCKED`**
  - Simulated gateway with bounded **exponential backoff + jitter** for retryable errors (`TIMEOUT`, `503`) and fail-fast for permanent declines (`CARD_DECLINED`)
- **Terminal Notification Worker (`notification-service`, `:8084`)**
  - Consumes terminal outcomes (`PaymentSucceeded`, `PaymentFailed`, `InventoryReservationFailed`) with DynamoDB inbox deduplication
- **React Operations Dashboard (`frontend/`, `:5173`)**
  - Customer Storefront with live stock, cart, scenario presets (`normal`, `flaky`, `decline`, `timeout`), idempotency replay button, and live Saga tracker
  - Operations Dashboard with KPI cards, inventory restock, payment ledger/outbox stats, failure-injection sliders, and order trace drawer
  - DLQ Monitor with message peek, fault injection toggle, and one-click replay
  - Built-in 10/25/50-request concurrent Load Simulator

---

## System Architecture

```mermaid
flowchart LR
    Client["React Storefront & Ops Dashboard (:5173)"] -->|"POST /api/v1/orders + Idempotency-Key"| OrderSvc["Order Service (:8081)"]
    OrderSvc -->|"PutItem / Conditional Write"| OrdersDB[("DynamoDB: OrdersTable, IdempotencyTable")]
    OrderSvc -->|"Publish OrderCreated"| SNS(("SNS: eventflow-order-events"))

    SNS -->|"Filter: OrderCreated, PaymentFailed"| InvQ["SQS: inventory-order-events-queue"]
    InvQ -.->|"maxReceiveCount=3"| InvDLQ["DLQ: inventory-order-events-dlq"]
    InvQ --> InvSvc["Inventory Service (:8082)"]
    InvSvc -->|"TransactWriteItems"| InvDB[("DynamoDB: InventoryTable, Reservations, Inbox")]
    InvSvc -->|"Publish InventoryReserved / Failed"| SNS

    SNS -->|"Filter: InventoryReserved ONLY"| PayQ["SQS: payment-inventory-events-queue"]
    PayQ -.->|"maxReceiveCount=3"| PayDLQ["DLQ: payment-inventory-events-dlq"]
    PayQ --> PaySvc["Payment Service (:8083)"]
    PaySvc -->|"ACID Tx: Ledger + Inbox + Outbox"| PG[("PostgreSQL 15 (:5433)")]
    PaySvc -->|"Outbox Relay (SKIP LOCKED)"| SNS

    SNS -->|"Filter: Inv* + Pay* events"| OrderQ["SQS: order-status-events-queue"]
    OrderQ -.->|"maxReceiveCount=3"| OrderDLQ["DLQ: order-status-events-dlq"]
    OrderQ --> OrderSvc

    SNS -->|"Filter: Terminal events"| NotifQ["SQS: notification-terminal-events-queue"]
    NotifQ -.->|"maxReceiveCount=3"| NotifDLQ["DLQ: notification-terminal-events-dlq"]
    NotifQ --> NotifSvc["Notification Service (:8084)"]
```

### Event Flow Matrix (Choreography Saga)

| Event | Producer | Filtered Consumers | Action / Invariant |
|---|---|---|---|
| `OrderCreated` | `order-service` | `inventory-service` | Reserves all SKUs atomically (`TransactWriteItems`). Payment **never** receives `OrderCreated`. |
| `InventoryReserved` | `inventory-service` | `payment-service`, `order-service` | Order → `RESERVED`; Payment writes ledger + charges gateway. |
| `InventoryReservationFailed` | `inventory-service` | `order-service`, `notification-service` | Order → `FAILED`; customer notified. |
| `PaymentSucceeded` | `payment-service` (Outbox) | `order-service`, `notification-service` | Order → `PAID`; customer notified. |
| `PaymentFailed` | `payment-service` (Outbox) | `inventory-service`, `order-service`, `notification-service` | Inventory executes compensating release (at most once); Order → `FAILED`; customer notified. |

---

## Technology Stack

- **Backend:** Java 21, Spring Boot 3.4.5, Spring Cloud AWS 3.3.0, AWS SDK v2 (`2.29.52`), Spring Data JPA, Maven 3.9.9, Micrometer/Prometheus
- **Frontend:** React 18, TypeScript, Vite 6, Tailwind CSS 3, Lucide React
- **Storage:** DynamoDB (LocalStack 3.8.1), PostgreSQL 15 (`postgres:15-alpine`)
- **Messaging:** Amazon SNS Standard + SQS Standard with Filter Policies (`RawMessageDelivery = true`) + DLQs
- **Testing & Load:** JUnit 5, Mockito, MockMvc, Testcontainers (`1.21.3`), Grafana k6 (`v0.55.2`)

---

## Database Design

### DynamoDB Tables (`infra/localstack/init-aws.sh`)
| Table | Keys / GSIs | TTL | Purpose |
|---|---|---|---|
| `OrdersTable` | PK: `orderId` • GSI `StatusCreatedAtIndex` (`status`, `createdAt`) • GSI `OrdersByTimeIndex` (`entityType`, `createdAt`) | — | Order state & newest-first queries without `Scan` |
| `InventoryTable` | PK: `sku` | — | Integer `priceCents`, `availableQty`, `reservedQty`, `version` |
| `IdempotencyTable` | PK: `idempotencyKey` | `expiresAt` | Atomic claim, `requestHash`, cached response JSON, lease timeout |
| `InventoryReservationsTable` | PK: `orderId` | — | Per-order `RESERVED` / `RELEASED` guard against double-reserve & double-release |
| `ProcessedEventsTable` | PK: `consumerEventKey` (`consumer#eventId`) | `expiresAt` | Transactional Inbox for DynamoDB consumers |

### PostgreSQL 15 (`infra/postgres/init/01-schema.sql`)
- `payments` — `UNIQUE (order_id)`, `UNIQUE (idempotency_key)`, `UNIQUE (transaction_ref)`, `CHECK (amount_cents > 0)`
- `payment_attempts` — Immutable audit log per gateway attempt (`SUCCEEDED`, `TIMEOUT`, `RETRYABLE_ERROR`, `PERMANENT_ERROR`)
- `processed_events` — Composite PK `(consumer_name, event_id)` written in the same ACID tx as the payment
- `outbox_events` — Partial index `idx_outbox_pending_relay WHERE status = 'PENDING'` for constant-time polling

---

## API Reference

| Service | Method & Path | Description |
|---|---|---|
| Order (`:8081`) | `POST /api/v1/orders` | Create order (requires `Idempotency-Key` header) |
| Order (`:8081`) | `GET /api/v1/orders/{orderId}` | Fetch order by ID |
| Order (`:8081`) | `GET /api/v1/orders?status=&limit=50` | List orders (GSI-backed) |
| Order (`:8081`) | `GET /api/v1/orders/stats` | Order counts by status |
| Inventory (`:8082`) | `GET /api/v1/inventory` | List all SKUs and stock counts |
| Inventory (`:8082`) | `POST /api/v1/inventory/{sku}/restock` | Add stock (`{"quantity": 10}`) |
| Inventory (`:8082`) | `GET /api/v1/inventory/reservations/{orderId}` | Inspect Saga reservation status |
| Inventory (`:8082`) | `GET/POST /api/v1/inventory/admin/simulation` | Toggle transient failure for DLQ testing |
| Inventory (`:8082`) | `GET /api/v1/dlq/status` | Message counts for all 4 DLQs & main queues |
| Inventory (`:8082`) | `GET /api/v1/dlq/{queueKey}/messages` | Peek failed DLQ messages without deleting |
| Inventory (`:8082`) | `POST /api/v1/dlq/{queueKey}/replay` | Safe delete-after-send DLQ replay |
| Payment (`:8083`) | `GET /api/v1/payments` | Recent payment ledger rows |
| Payment (`:8083`) | `GET /api/v1/payments/order/{orderId}` | Payment + full attempt history |
| Payment (`:8083`) | `GET /api/v1/payments/stats` | Payment status counts |
| Payment (`:8083`) | `GET /api/v1/payments/outbox/stats` | Outbox pending/published/failed counts |
| Payment (`:8083`) | `GET/POST /api/v1/payments/simulation` | Update `failureRate`, `timeoutRate`, `forcePoisonPill` |
| Notification (`:8084`) | `GET /api/v1/notifications` | Recent simulated customer notifications |

---

## Local Setup & Verification

### Option 1: One-Command Full Docker Deployment (Recommended — All 7 Containers)
```powershell
cd d:\projects\EventFlow
docker compose --profile full up -d --build --wait
```
Open **`http://localhost:3001`** (Nginx + React production build with built-in `/api/v1/*` reverse proxy) with all 4 Spring Boot microservices (`:8081–:8084`), LocalStack (`:4566`), and PostgreSQL 15 (`:5433`) running in Docker.

### Option 2: Free 24/7 Cloud VM Deployment (Single Public URL)
Deploy on **Oracle Cloud Always Free** (4 OCPU ARM + 24 GB RAM, \$0/month), AWS EC2, or any Ubuntu/Debian VPS with port `80` open in your security group:
```bash
curl -fsSL https://raw.githubusercontent.com/Gauravchauhan2005/EventFlow/main/deploy/cloud-vm-setup.sh | bash
```
Nginx serves the React UI on port `80` and reverse-proxies `/api/v1/*` internally to all 4 microservices (`localstack` and `postgres` stay bound to `127.0.0.1`).

### Option 3: Local Dev Mode (Infra in Docker + Hot-Reload Apps)

### 1. Start Infrastructure (LocalStack + PostgreSQL 15)
```powershell
cd d:\projects\EventFlow
docker compose up -d --wait
powershell -ExecutionPolicy Bypass -File .\scripts\verify-infra.ps1
```
*(Compose stack name is `eventflow-dev`; LocalStack runs on `127.0.0.1:4566` and PostgreSQL 15 on `127.0.0.1:5433` — override via `LOCALSTACK_PORT` / `POSTGRES_PORT` if needed.)*

### 2. Start Backend Services
```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1
```

### 3. Start React Dashboard
```powershell
cd d:\projects\EventFlow\frontend
npm.cmd install
npm.cmd run dev
```
Open `http://localhost:5173`.

---

## Automated Testing (Verified Results)

Run tests per service:
```powershell
cd d:\projects\EventFlow\services\order-service     ; mvn -B test
cd d:\projects\EventFlow\services\inventory-service ; mvn -B test
cd d:\projects\EventFlow\services\payment-service   ; mvn -B test
```

Verified passing suites (**24/24 automated tests passing**, `0` failures, `0` errors):
- **`order-service` (`15/15`):** `OrderStatusTest` (3), `OrderControllerTest` (3 MockMvc), `OrderServiceTest` (7 Mockito), `OrderServiceIntegrationTest` (2 Testcontainers LocalStack — 10-thread duplicate `Idempotency-Key` race creates **exactly 1 order**, expired key reuse prior to async TTL deletion).
- **`inventory-service` (`4/4`):** `InventoryConcurrencyIntegrationTest` (Testcontainers LocalStack — **50 concurrent threads competing for 5 units of `SKU-FLASH-999` → strictly `5` reserved, `45` insufficient stock, final `availableQty = 0`, `reservedQty = 5`**; duplicate `OrderCreated` guard; duplicate `PaymentFailed` double-release guard; safe DLQ replay).
- **`payment-service` (`5/5`):** `PaymentServiceIntegrationTest` (Testcontainers PostgreSQL 15 + LocalStack — Hibernate `ddl-auto: validate` against `01-schema.sql`, ACID outbox relay to SNS, duplicate `InventoryReserved` inbox deduplication, permanent decline fails in `1` attempt, flaky gateway retries with exponential backoff and succeeds on attempt `2`, persistent timeout exhausts `3` retries).
- **`notification-service`:** compiled & packaged cleanly; verified end-to-end against live SNS→SQS.

### Live End-to-End Saga Verification (All 4 Services Running)
```text
SKU-KB-002 available before: 40
E2E Normal  (ORD-343C1416): status=PAID   payRef=TXN-ORD-343C1416
E2E Flaky   (ORD-FA34FDEC): status=PAID   attempts=2
E2E Decline (ORD-B4074B8B): status=FAILED reservation=RELEASED reason=Card issuer permanently declined transaction TXN-ORD-B4074B8B
SKU-KB-002 available after: 38 (expected 38)
Notifications recorded: 3
Outbox stats: pending=0 published=3 failed=0
```

---

## k6 Load Testing Results (Measured Locally)

> **Environment:** Single developer Windows machine, Docker Desktop LocalStack `3.8.1` (Python emulator), single `order-service` JVM (`:8081`), `k6 v0.55.2`. Commands: `k6 run -e VUS=<N> -e DURATION=10s load-tests/orders-load.js`.

| Scenario | Total Requests | Throughput (RPS) | Error Rate | Avg Latency | p95 Latency | p99 Latency |
|---|---:|---:|---:|---:|---:|---:|
| **50 VUs × 10s** | 232 | **19.23 req/s** | **0.00%** | 2,394.77 ms | 3,076.36 ms | 3,455.12 ms |
| **100 VUs × 10s** | 280 | **21.17 req/s** | **0.00%** | 4,260.20 ms | 5,980.72 ms | 6,691.03 ms |
| **500 VUs × 10s** | 6,506 | 328.36 req/s | **97.60%** | 885.46 ms (156 OK) | 9,910.29 ms | 10,000.43 ms |

### Bottleneck Diagnosis (Real Findings)
- **50–100 VUs (`0.00%` error rate):** Throughput plateaued around **~19–21 req/s** because every synchronous `POST /api/v1/orders` performs 4 sequential network round-trips (idempotency claim, catalog lookup, order write, SNS publish + idempotency complete) against **LocalStack's single-container Python DynamoDB/SNS emulator**.
- **500 VUs (`97.60%` error rate):** Exceeded both Tomcat's default `200`-thread pool and LocalStack's single-container concurrency capacity, causing `10s` client timeouts.
- **Note on `idempotency-race.js`:** Initial k6 script accidentally evaluated `Date.now()` in per-VU init scope (creating 6 millisecond-distinct keys, each producing **strictly 1 order** in DynamoDB — zero duplicates). Fixed to generate the shared key once in `setup()`.

---

## Engineering Trade-Offs & Known Limitations

- **SNS/SQS Standard vs. FIFO:** Chose Standard queues to honestly handle at-least-once delivery, duplicates, and reordering via inbox deduplication + monotonic state machines rather than relying on FIFO ordering limits.
- **Choreography vs. Orchestration:** SNS+SQS choreography decouples services well for a 3-stage pipeline; a 10+ step workflow would benefit from AWS Step Functions or Temporal.
- **Order Service Outbox:** `payment-service` implements a full PostgreSQL Transactional Outbox (`FOR UPDATE SKIP LOCKED`), whereas `order-service` writes `OrdersTable` then publishes to SNS (marking idempotency `FAILED` if publish throws). Full atomic outbox on DynamoDB would use DynamoDB Streams + relay worker.
- **Hot Partition Caveat:** `OrdersByTimeIndex` uses a single partition key `entityType = "ORDER"` for simplicity; at hyperscale it should be time-bucketed (e.g., `ORDER#2026-12-29#HH`) to avoid DynamoDB partition throttling.
- **Notification Persistence:** `notification-service` stores the last 200 simulated notifications in memory (bounded deque); production would persist to DynamoDB/SES.
- **LocalStack Throughput:** LocalStack simulates AWS APIs accurately functionally, not AWS cloud latency/throughput SLAs.

---

## Future Improvements

- Add DynamoDB Streams outbox relay for `order-service`
- Add OpenTelemetry distributed tracing with Jaeger/Grafana Tempo alongside MDC correlation IDs
- Persist customer notifications and add WebSocket/SSE live order updates instead of polling
- Add GitHub Actions CI running Maven Testcontainers suites and `vite build` on every PR
- Deploy via Terraform / AWS CDK to real DynamoDB, SNS, SQS, RDS PostgreSQL, and ECS Fargate

---

## Screenshots

### Storefront & Live Saga Progress Tracker
![EventFlow Storefront](docs/screenshots/01-storefront.png)

### Operations Dashboard, Inventory Table & Outbox Stats
![EventFlow Operations Dashboard](docs/screenshots/02-operations.png)

### DLQ Monitor & Replay Status
![EventFlow DLQ Monitor](docs/screenshots/03-dlq-monitor.png)

### 50-Request Concurrent Load Simulation
![EventFlow Load Simulation](docs/screenshots/04-load-sim.png)

---

## Resume-Ready Project Bullets (Verified Only)

- **EventFlow — Distributed Order & Fulfillment Platform** *(Java 21, Spring Boot 3, AWS SDK v2, DynamoDB, SNS/SQS, PostgreSQL 15, LocalStack, React, TypeScript, Testcontainers, k6)*
  - Architected a 4-service event-driven e-commerce platform using SNS topic filtering, SQS queues with DLQs (`maxReceiveCount = 3`), and a choreography-based Saga enforcing inventory reservation prior to payment charging.
  - Eliminated overselling and duplicate order creation using DynamoDB conditional `PutItem`/`TransactWriteItems` with SHA-256 request hashing, async-TTL-safe expiry checks, and lease recovery; verified **5/50** successful reservations (`0` oversold) under 50-thread Testcontainers contention and **1/10** created orders under duplicate `Idempotency-Key` races.
  - Engineered a PostgreSQL 15 ACID payment ledger (`UNIQUE` order/idempotency/transaction constraints) combining transactional inbox deduplication, a `FOR UPDATE SKIP LOCKED` transactional outbox relay, and exponential backoff with jitter across retryable vs. permanent gateway errors.
  - Built a React/TypeScript operations console with live Saga tracing, DLQ inspection/delete-after-send replay, fault injection, and a 50-request concurrency simulator; benchmarked order ingestion with k6 at **0.00% errors** up to 100 VUs (**21.17 req/s** against LocalStack) and documented single-node emulator saturation at 500 VUs.
