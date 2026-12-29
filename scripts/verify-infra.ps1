# EventFlow - Phase 1 Infrastructure Verification Script (Windows PowerShell)
$ErrorActionPreference = "Stop"

Write-Host "=== 1. Docker Containers Status ===" -ForegroundColor Cyan
docker compose ps

Write-Host "`n=== 2. LocalStack Health ===" -ForegroundColor Cyan
Invoke-RestMethod -Uri "http://localhost:4566/_localstack/health" | ConvertTo-Json -Depth 4

Write-Host "`n=== 3. DynamoDB Tables ===" -ForegroundColor Cyan
docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 dynamodb list-tables

Write-Host "`n=== 4. IdempotencyTable TTL Status ===" -ForegroundColor Cyan
docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 dynamodb describe-time-to-live --table-name IdempotencyTable

Write-Host "`n=== 5. Seeded Inventory Items ===" -ForegroundColor Cyan
docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 dynamodb scan --table-name InventoryTable --projection-expression "sku, productName, availableQty, reservedQty, priceCents"

Write-Host "`n=== 6. SNS Topics ===" -ForegroundColor Cyan
docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 sns list-topics

Write-Host "`n=== 7. SQS Queues & DLQs ===" -ForegroundColor Cyan
docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 sqs list-queues

Write-Host "`n=== 8. SNS Subscriptions & Filter Policies ===" -ForegroundColor Cyan
$topicArn = (docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 sns list-topics --query "Topics[?ends_with(TopicArn, 'eventflow-order-events')].TopicArn | [0]" --output text).Trim()
$subs = docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 sns list-subscriptions-by-topic --topic-arn $topicArn --query "Subscriptions[].SubscriptionArn" --output text
foreach ($sub in ($subs -split "\s+")) {
    if ($sub) {
        Write-Host "Subscription: $sub" -ForegroundColor Yellow
        docker exec eventflow-localstack aws --endpoint-url=http://localhost:4566 --region=us-east-1 sns get-subscription-attributes --subscription-arn $sub --query "Attributes.{Endpoint:Endpoint,Raw:RawMessageDelivery,FilterPolicy:FilterPolicy}"
    }
}

Write-Host "`n=== 9. PostgreSQL Tables & Constraints ===" -ForegroundColor Cyan
docker exec eventflow-postgres psql -U eventflow -d eventflow_payments -c "\dt" -c "\di"

Write-Host "`nPhase 1 infrastructure verification finished." -ForegroundColor Green
