# EventFlow Architecture & Phase 1 Design Decisions

## 1. High-Level System Architecture

```mermaid
flowchart LR
    Client["React Storefront & Ops Dashboard"] -->|"POST /api/v1/orders + Idempotency-Key"| OrderSvc["Order Service (:8081)"]
    OrderSvc -->|"PutItem / Conditional Write"| OrdersDB[("DynamoDB: OrdersTable & IdempotencyTable")]
    OrderSvc -->|"Publish OrderCreated"| SNS(("SNS: eventflow-order-events"))

    SNS -->|"Filter: OrderCreated, PaymentFailed"| InvQ["SQS: inventory-order-events-queue"]
    InvQ -.->|"maxReceiveCount=3"| InvDLQ["DLQ: inventory-order-events-dlq"]
    InvQ --> InvSvc["Inventory Service (:8082)"]
    InvSvc -->|"Conditional Update (no oversell)"| InvDB[("DynamoDB: InventoryTable & Reservations & Inbox")]
    InvSvc -->|"Publish InventoryReserved / Failed"| SNS

    SNS -->|"Filter: InventoryReserved ONLY"| PayQ["SQS: payment-inventory-events-queue"]
    PayQ -.->|"maxReceiveCount=3"| PayDLQ["DLQ: payment-inventory-events-dlq"]
    PayQ --> PaySvc["Payment Service (:8083)"]
    PaySvc -->|"ACID Tx: Ledger + Inbox + Outbox"| PG[("PostgreSQL 15: Payments Ledger")]
    PaySvc -->|"Outbox Relay: PaymentSucceeded / Failed"| SNS

    SNS -->|"Filter: Inv* + Pay* events"| OrderQ["SQS: order-status-events-queue"]
    OrderQ -.->|"maxReceiveCount=3"| OrderDLQ["DLQ: order-status-events-dlq"]
    OrderQ --> OrderSvc

    SNS -->|"Filter: Terminal events"| NotifQ["SQS: notification-terminal-events-queue"]
    NotifQ -.->|"maxReceiveCount=3"| NotifDLQ["DLQ: notification-terminal-events-dlq"]
    NotifQ --> NotifSvc["Notification Service (:8084)"]
```

## 2. Choreography-Based Saga Flow

| Event | Producer | Filtered Consumers | State Transition / Action |
|---|---|---|---|
| `OrderCreated` | Order Service | Inventory Service | Atomically reserves stock; emits `InventoryReserved` or `InventoryReservationFailed`. |
| `InventoryReserved` | Inventory Service | Payment Service, Order Service | Order -> `RESERVED`; Payment creates ledger entry and charges gateway. |
| `InventoryReservationFailed` | Inventory Service | Order Service, Notification Service | Order -> `FAILED`; customer notified of out-of-stock. |
| `PaymentSucceeded` | Payment Service (via Outbox) | Order Service, Notification Service | Order -> `PAID`; customer notified of confirmation. |
| `PaymentFailed` | Payment Service (via Outbox) | Inventory Service, Order Service, Notification Service | Inventory runs compensating release (once); Order -> `FAILED`; customer notified. |

**Invariant:** `Payment Service` only subscribes to `InventoryReserved`. It can never receive `OrderCreated`, preventing premature charging before stock reservation.

## 3. Database Choice Rationale (Polyglot Persistence)

| Store | Data Owned | Why Selected |
|---|---|---|
| **DynamoDB** | `OrdersTable`, `InventoryTable`, `IdempotencyTable`, `InventoryReservationsTable`, `ProcessedEventsTable` | Single-digit ms key-value access, conditional expressions for lock-free atomic stock decrement and idempotency keys, native TTL, serverless pay-per-request scaling. |
| **PostgreSQL 15** | `payments`, `payment_attempts`, `processed_events`, `outbox_events` | Strict ACID transactions across payment row + audit attempt + inbox deduplication + outbox event intent; rich unique/check constraints; financial auditability. |

## 4. Key Reliability Design Notes

- **At-least-once delivery:** SNS Standard + SQS Standard do **not** guarantee exactly-once delivery or strict global ordering. Every consumer is designed to be **idempotent** using an Inbox (`ProcessedEventsTable` / `processed_events`), and order status updates enforce a monotonic state machine so delayed events can never revert terminal states (`PAID`, `FAILED`).
- **DynamoDB TTL caveat:** TTL expiration deletes items asynchronously (up to ~48h lag in AWS). `Order Service` therefore verifies `expiresAt > nowEpochSeconds` in application logic in addition to TTL cleanup.
- **Transactional Outbox in Payment Service:** Payment Service writes the payment outcome, the `processed_events` row, and the `outbox_events` row inside one PostgreSQL transaction, eliminating the dual-write gap between Postgres and SNS.
- **Windows line-ending safeguard:** `.gitattributes` enforces LF endings for `*.sh`, `*.sql`, `*.yml`, and `*.json` so LocalStack's `ready.d` hook never fails on CRLF.
