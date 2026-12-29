#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# EventFlow - LocalStack AWS Infrastructure Bootstrap (Idempotent)
# Executed automatically by LocalStack ready.d hook on container startup.
# Provisions:
#   - DynamoDB tables (core domain + reliability pattern tables) + GSIs + TTL
#   - SNS Standard topic (eventflow-order-events)
#   - SQS DLQs (14-day retention) + Main Queues (maxReceiveCount = 3)
#   - SQS access policies allowing SNS -> SQS delivery
#   - SNS -> SQS filtered subscriptions (RawMessageDelivery = true)
#   - Seed inventory items for storefront & concurrency testing
# ==============================================================================

REGION="${AWS_DEFAULT_REGION:-us-east-1}"
ENDPOINT="http://localhost:4566"
MAX_RECEIVE_COUNT="${SQS_MAX_RECEIVE_COUNT:-3}"
TOPIC_NAME="eventflow-order-events"
SEED_FILE="/opt/eventflow/seed-inventory.json"
MARKER_FILE="/tmp/eventflow-init-complete"

rm -f "${MARKER_FILE}"

awslocal_cmd() {
  aws --endpoint-url="${ENDPOINT}" --region="${REGION}" "$@"
}

echo "[init-aws] Starting EventFlow AWS bootstrap in region=${REGION}..."

# ------------------------------------------------------------------------------
# Helper: Create DynamoDB table if it does not already exist
# ------------------------------------------------------------------------------
ensure_table() {
  local table_name="$1"
  shift
  if awslocal_cmd dynamodb describe-table --table-name "${table_name}" >/dev/null 2>&1; then
    echo "[init-aws] DynamoDB table already exists: ${table_name}"
  else
    echo "[init-aws] Creating DynamoDB table: ${table_name}"
    awslocal_cmd dynamodb create-table --table-name "${table_name}" "$@" >/dev/null
    awslocal_cmd dynamodb wait table-exists --table-name "${table_name}"
  fi
}

# ------------------------------------------------------------------------------
# 1. DynamoDB Tables
# ------------------------------------------------------------------------------

# 1a. OrdersTable
#     PK: orderId (S)
#     GSI StatusCreatedAtIndex: status (S) + createdAt (S) -> filter orders by status
#     GSI OrdersByTimeIndex: entityType (S) + createdAt (S) -> newest-first listing without Scan
ensure_table "OrdersTable" \
  --attribute-definitions \
    AttributeName=orderId,AttributeType=S \
    AttributeName=status,AttributeType=S \
    AttributeName=createdAt,AttributeType=S \
    AttributeName=entityType,AttributeType=S \
  --key-schema \
    AttributeName=orderId,KeyType=HASH \
  --global-secondary-indexes '[
    {
      "IndexName": "StatusCreatedAtIndex",
      "KeySchema": [
        {"AttributeName": "status", "KeyType": "HASH"},
        {"AttributeName": "createdAt", "KeyType": "RANGE"}
      ],
      "Projection": {"ProjectionType": "ALL"}
    },
    {
      "IndexName": "OrdersByTimeIndex",
      "KeySchema": [
        {"AttributeName": "entityType", "KeyType": "HASH"},
        {"AttributeName": "createdAt", "KeyType": "RANGE"}
      ],
      "Projection": {"ProjectionType": "ALL"}
    }
  ]' \
  --billing-mode PAY_PER_REQUEST

# 1b. InventoryTable
#     PK: sku (S)
#     Atomic reservation uses ConditionExpression: availableQty >= :qty
ensure_table "InventoryTable" \
  --attribute-definitions \
    AttributeName=sku,AttributeType=S \
  --key-schema \
    AttributeName=sku,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

# 1c. IdempotencyTable
#     PK: idempotencyKey (S)
#     TTL attribute: expiresAt (Epoch seconds, Number)
#     NOTE: DynamoDB TTL deletion is asynchronous (best-effort up to ~48h in AWS),
#     so application code MUST also check expiresAt > nowEpochSeconds explicitly.
ensure_table "IdempotencyTable" \
  --attribute-definitions \
    AttributeName=idempotencyKey,AttributeType=S \
  --key-schema \
    AttributeName=idempotencyKey,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

echo "[init-aws] Ensuring TTL is enabled on IdempotencyTable.expiresAt..."
awslocal_cmd dynamodb update-time-to-live \
  --table-name "IdempotencyTable" \
  --time-to-live-specification "Enabled=true,AttributeName=expiresAt" >/dev/null || true

# 1d. InventoryReservationsTable (reliability table for idempotent Saga compensation)
#     PK: orderId (S)
#     Ensures PaymentFailed compensating release executes at most once per order.
ensure_table "InventoryReservationsTable" \
  --attribute-definitions \
    AttributeName=orderId,AttributeType=S \
  --key-schema \
    AttributeName=orderId,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

# 1e. ProcessedEventsTable (Transactional Inbox pattern for DynamoDB consumers)
#     PK: consumerEventKey (S) formatted as "<consumerName>#<eventId>"
#     TTL attribute: expiresAt (Epoch seconds, Number)
ensure_table "ProcessedEventsTable" \
  --attribute-definitions \
    AttributeName=consumerEventKey,AttributeType=S \
  --key-schema \
    AttributeName=consumerEventKey,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

echo "[init-aws] Ensuring TTL is enabled on ProcessedEventsTable.expiresAt..."
awslocal_cmd dynamodb update-time-to-live \
  --table-name "ProcessedEventsTable" \
  --time-to-live-specification "Enabled=true,AttributeName=expiresAt" >/dev/null || true

# ------------------------------------------------------------------------------
# 2. Seed Initial Inventory (Idempotent: attribute_not_exists(sku))
# ------------------------------------------------------------------------------
if [ -f "${SEED_FILE}" ]; then
  echo "[init-aws] Seeding InventoryTable from ${SEED_FILE}..."
  NOW_UTC="$(date -u +"%Y-%m-%dT%H:%M:%SZ")"
  python3 - "${SEED_FILE}" "${NOW_UTC}" "${ENDPOINT}" "${REGION}" <<'PYEOF'
import json
import subprocess
import sys

seed_file, now_utc, endpoint, region = sys.argv[1:5]
with open(seed_file, "r", encoding="utf-8") as f:
    items = json.load(f)

for p in items:
    item = {
        "sku": {"S": p["sku"]},
        "productName": {"S": p["productName"]},
        "category": {"S": p["category"]},
        "description": {"S": p["description"]},
        "priceCents": {"N": str(p["priceCents"])},
        "currency": {"S": p["currency"]},
        "availableQty": {"N": str(p["availableQty"])},
        "reservedQty": {"N": str(p["reservedQty"])},
        "version": {"N": "1"},
        "updatedAt": {"S": now_utc},
    }
    cmd = [
        "aws",
        "--endpoint-url", endpoint,
        "--region", region,
        "dynamodb", "put-item",
        "--table-name", "InventoryTable",
        "--item", json.dumps(item),
        "--condition-expression", "attribute_not_exists(sku)",
    ]
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode == 0:
        print(f"[init-aws] Seeded {p['sku']} (availableQty={p['availableQty']})")
    elif "ConditionalCheckFailedException" in res.stderr:
        print(f"[init-aws] Skipped existing {p['sku']}")
    else:
        print(f"[init-aws] ERROR seeding {p['sku']}: {res.stderr}", file=sys.stderr)
        sys.exit(1)
PYEOF
else
  echo "[init-aws] WARNING: Seed file ${SEED_FILE} not found; skipping inventory seed."
fi

# ------------------------------------------------------------------------------
# 3. SNS Standard Topic (at-least-once delivery by design)
# ------------------------------------------------------------------------------
TOPIC_ARN="$(awslocal_cmd sns create-topic --name "${TOPIC_NAME}" --query 'TopicArn' --output text)"
echo "[init-aws] SNS topic ready: ${TOPIC_ARN}"

# ------------------------------------------------------------------------------
# 4. SQS DLQs + Main Queues + Access Policies + Filtered SNS Subscriptions
# ------------------------------------------------------------------------------
create_queue_with_dlq_and_subscription() {
  local queue_name="$1"
  local dlq_name="$2"
  local filter_policy="$3"

  # 4a. Create Dead Letter Queue (14-day retention = 1209600s)
  local dlq_url
  dlq_url="$(awslocal_cmd sqs create-queue \
    --queue-name "${dlq_name}" \
    --attributes '{"MessageRetentionPeriod":"1209600","ReceiveMessageWaitTimeSeconds":"20"}' \
    --query 'QueueUrl' --output text)"

  local dlq_arn
  dlq_arn="$(awslocal_cmd sqs get-queue-attributes \
    --queue-url "${dlq_url}" \
    --attribute-names QueueArn \
    --query 'Attributes.QueueArn' --output text)"

  # 4b. Create Main Queue with RedrivePolicy pointing to DLQ (maxReceiveCount = 3)
  local redrive_policy
  redrive_policy="{\"deadLetterTargetArn\":\"${dlq_arn}\",\"maxReceiveCount\":\"${MAX_RECEIVE_COUNT}\"}"

  local queue_url
  queue_url="$(awslocal_cmd sqs create-queue \
    --queue-name "${queue_name}" \
    --attributes "{\"VisibilityTimeout\":\"30\",\"MessageRetentionPeriod\":\"345600\",\"ReceiveMessageWaitTimeSeconds\":\"20\",\"RedrivePolicy\":$(python3 -c 'import json,sys; print(json.dumps(sys.argv[1]))' "${redrive_policy}")}" \
    --query 'QueueUrl' --output text)"

  local queue_arn
  queue_arn="$(awslocal_cmd sqs get-queue-attributes \
    --queue-url "${queue_url}" \
    --attribute-names QueueArn \
    --query 'Attributes.QueueArn' --output text)"

  # 4c. Attach Queue Policy allowing SNS topic to send messages (required in real AWS)
  local policy_doc
  policy_doc="$(python3 - "${queue_arn}" "${TOPIC_ARN}" <<'PYEOF'
import json, sys
queue_arn, topic_arn = sys.argv[1], sys.argv[2]
doc = {
    "Version": "2012-10-17",
    "Statement": [
        {
            "Sid": "AllowSNSPublish",
            "Effect": "Allow",
            "Principal": {"Service": "sns.amazonaws.com"},
            "Action": "sqs:SendMessage",
            "Resource": queue_arn,
            "Condition": {"ArnEquals": {"aws:SourceArn": topic_arn}},
        }
    ],
}
print(json.dumps({"Policy": json.dumps(doc)}))
PYEOF
)"
  awslocal_cmd sqs set-queue-attributes \
    --queue-url "${queue_url}" \
    --attributes "${policy_doc}" >/dev/null

  # 4d. Subscribe Queue to SNS Topic with FilterPolicy + RawMessageDelivery
  local existing_sub_arn
  existing_sub_arn="$(awslocal_cmd sns list-subscriptions-by-topic \
    --topic-arn "${TOPIC_ARN}" \
    --query "Subscriptions[?Endpoint=='${queue_arn}'].SubscriptionArn | [0]" \
    --output text)"

  local sub_arn
  if [ -n "${existing_sub_arn}" ] && [ "${existing_sub_arn}" != "None" ]; then
    sub_arn="${existing_sub_arn}"
    echo "[init-aws] SNS subscription already exists for ${queue_name}"
  else
    sub_arn="$(awslocal_cmd sns subscribe \
      --topic-arn "${TOPIC_ARN}" \
      --protocol sqs \
      --notification-endpoint "${queue_arn}" \
      --query 'SubscriptionArn' --output text)"
    echo "[init-aws] Subscribed ${queue_name} -> ${TOPIC_NAME}"
  fi

  awslocal_cmd sns set-subscription-attributes \
    --subscription-arn "${sub_arn}" \
    --attribute-name RawMessageDelivery \
    --attribute-value "true" >/dev/null

  awslocal_cmd sns set-subscription-attributes \
    --subscription-arn "${sub_arn}" \
    --attribute-name FilterPolicy \
    --attribute-value "${filter_policy}" >/dev/null

  echo "[init-aws] Queue ready: ${queue_name} (DLQ=${dlq_name}, maxReceiveCount=${MAX_RECEIVE_COUNT}, filter=${filter_policy})"
}

# Inventory Service: consumes OrderCreated (reserve) and PaymentFailed (compensating release)
create_queue_with_dlq_and_subscription \
  "inventory-order-events-queue" \
  "inventory-order-events-dlq" \
  '{"eventType":["OrderCreated","PaymentFailed"]}'

# Payment Service: consumes ONLY InventoryReserved (strictly prevents payment before reservation)
create_queue_with_dlq_and_subscription \
  "payment-inventory-events-queue" \
  "payment-inventory-events-dlq" \
  '{"eventType":["InventoryReserved"]}'

# Order Service (status projection updater): consumes downstream lifecycle events
create_queue_with_dlq_and_subscription \
  "order-status-events-queue" \
  "order-status-events-dlq" \
  '{"eventType":["InventoryReserved","InventoryReservationFailed","PaymentSucceeded","PaymentFailed"]}'

# Notification Service: consumes terminal outcomes only
create_queue_with_dlq_and_subscription \
  "notification-terminal-events-queue" \
  "notification-terminal-events-dlq" \
  '{"eventType":["PaymentSucceeded","PaymentFailed","InventoryReservationFailed"]}'

touch "${MARKER_FILE}"
echo "[init-aws] EventFlow AWS bootstrap COMPLETE."
