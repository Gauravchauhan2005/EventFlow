# Phase 2: Order Ingestion Service (`order-service`)

Port: `8081`  
Base Path: `/api/v1/orders`  
Health & Metrics: `/actuator/health`, `/actuator/metrics`, `/actuator/prometheus`

## API Endpoints & JSON Examples

### 1. Create Order — `POST /api/v1/orders`

Required Headers:
- `Content-Type: application/json`
- `Idempotency-Key: <unique-client-key>` (non-blank, max 128 chars)

Optional Header:
- `X-Correlation-Id: <uuid>` (auto-generated if omitted; echoed in response)

Request Body:
```json
{
  "customerId": "cust-1001",
  "items": [
    { "sku": "SKU-KB-002", "quantity": 2 },
    { "sku": "SKU-MOUSE-003", "quantity": 1 }
  ]
}
```

Response — `201 Created` (`Location: /api/v1/orders/ORD-A1B2C3D4`):
```json
{
  "orderId": "ORD-A1B2C3D4",
  "customerId": "cust-1001",
  "status": "PENDING",
  "items": [
    {
      "sku": "SKU-KB-002",
      "productName": "TactileMech 75 Keyboard",
      "quantity": 2,
      "unitPriceCents": 14900,
      "lineTotalCents": 29800
    },
    {
      "sku": "SKU-MOUSE-003",
      "productName": "ErgoFlow Wireless Mouse",
      "quantity": 1,
      "unitPriceCents": 7900,
      "lineTotalCents": 7900
    }
  ],
  "totalAmountCents": 37700,
  "currency": "USD",
  "idempotencyKey": "idem-2026-0001",
  "correlationId": "f6f1a904-1a2b-4c3d-9e8f-0123456789ab",
  "failureReason": null,
  "paymentReference": null,
  "createdAt": "2026-12-29T13:45:00.123Z",
  "updatedAt": "2026-12-29T13:45:00.123Z",
  "version": 1
}
```

Replay Response (same `Idempotency-Key` + identical payload):
- Status: `201 Created` (original stored code)
- Header: `X-Idempotency-Replayed: true`
- Body: Exact original order JSON (no duplicate order written, no duplicate `OrderCreated` event published)

Error Responses:
- `400 Bad Request` (`MISSING_IDEMPOTENCY_KEY`, `VALIDATION_FAILED`, `INVALID_SKU`)
- `409 Conflict` (`IDEMPOTENCY_REQUEST_IN_PROGRESS`) — concurrent call still executing
- `422 Unprocessable Entity` (`IDEMPOTENCY_KEY_PAYLOAD_MISMATCH`) — same key reused with a different payload

### 2. Get Order by ID — `GET /api/v1/orders/{orderId}`

Returns `200 OK` with `OrderResponse` JSON, or `404 Not Found` (`ORDER_NOT_FOUND`).

### 3. List Orders — `GET /api/v1/orders?status=PENDING&limit=50`

- Without `status`: queries `OrdersByTimeIndex` (`entityType = "ORDER"`) sorted newest-first — avoids full-table `Scan`.
- With `status`: queries `StatusCreatedAtIndex` (`PENDING` | `RESERVED` | `PAID` | `FAILED`) sorted newest-first.

### 4. Order Stats — `GET /api/v1/orders/stats`

```json
{
  "totalOrders": 12,
  "pendingOrders": 2,
  "reservedOrders": 1,
  "paidOrders": 7,
  "failedOrders": 2
}
```
