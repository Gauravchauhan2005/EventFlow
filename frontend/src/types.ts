export type OrderStatus = 'PENDING' | 'RESERVED' | 'PAID' | 'FAILED';

export interface OrderItem {
  sku: string;
  productName: string;
  quantity: number;
  unitPriceCents: number;
  lineTotalCents: number;
}

export interface Order {
  orderId: string;
  customerId: string;
  status: OrderStatus;
  items: OrderItem[];
  totalAmountCents: number;
  currency: string;
  idempotencyKey: string;
  correlationId: string;
  failureReason: string | null;
  paymentReference: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface OrderStats {
  totalOrders: number;
  pendingOrders: number;
  reservedOrders: number;
  paidOrders: number;
  failedOrders: number;
}

export interface InventoryItem {
  sku: string;
  productName: string;
  category: string;
  description: string;
  priceCents: number;
  currency: string;
  availableQty: number;
  reservedQty: number;
  version: number;
  updatedAt: string;
}

export interface InventoryReservation {
  orderId: string;
  status: string;
  items: { sku: string; quantity: number }[];
  correlationId: string;
  createdAt: string;
  releasedAt: string | null;
}

export interface PaymentRecord {
  id: string;
  orderId: string;
  transactionRef: string;
  customerId: string;
  amountCents: number;
  currency: string;
  status: string;
  attemptCount: number;
  gatewayReference: string | null;
  failureCode: string | null;
  failureReason: string | null;
  correlationId: string;
  createdAt: string;
}

export interface PaymentAttempt {
  id: string;
  attemptNumber: number;
  responseCode: string;
  responseMessage: string;
  latencyMs: number;
  outcome: string;
  createdAt: string;
}

export interface PaymentStats {
  totalPayments: number;
  succeededPayments: number;
  failedPayments: number;
  pendingPayments: number;
}

export interface OutboxStats {
  pending: number;
  published: number;
  failed: number;
}

export interface PaymentSimulationConfig {
  failureRate: number;
  timeoutRate: number;
  forcePoisonPill: boolean;
}

export interface DlqQueueStatus {
  queueKey: string;
  dlqName: string;
  mainQueueName: string;
  dlqMessageCount: number;
  mainQueueMessageCount: number;
}

export interface DlqMessageDetail {
  messageId: string;
  eventId: string;
  eventType: string;
  orderId: string;
  correlationId: string;
  receiveCount: string;
  body: string;
}

export interface ReplayResult {
  queueKey: string;
  attempted: number;
  replayed: number;
  failed: number;
  status: string;
  replayedAt: string;
}

export interface NotificationRecord {
  notificationId: string;
  orderId: string;
  customerId: string;
  eventType: string;
  channel: string;
  message: string;
  correlationId: string;
  sentAt: string;
}
