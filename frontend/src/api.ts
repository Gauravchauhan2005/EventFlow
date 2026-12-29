import type {
  DlqMessageDetail,
  DlqQueueStatus,
  InventoryItem,
  InventoryReservation,
  NotificationRecord,
  Order,
  OrderStats,
  OutboxStats,
  PaymentAttempt,
  PaymentRecord,
  PaymentSimulationConfig,
  PaymentStats,
  ReplayResult,
} from './types';

export const ORDER_API = import.meta.env.VITE_ORDER_API_URL ?? 'http://localhost:8081';
export const INVENTORY_API = import.meta.env.VITE_INVENTORY_API_URL ?? 'http://localhost:8082';
export const PAYMENT_API = import.meta.env.VITE_PAYMENT_API_URL ?? 'http://localhost:8083';
export const NOTIFICATION_API = import.meta.env.VITE_NOTIFICATION_API_URL ?? 'http://localhost:8084';

async function fetchJson<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, init);
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`${res.status} ${res.statusText}${text ? ` — ${text}` : ''}`);
  }
  return res.json() as Promise<T>;
}

export async function createOrder(
  customerId: string,
  items: { sku: string; quantity: number }[],
  idempotencyKey: string
): Promise<{ order: Order; status: number; replayed: boolean; latencyMs: number }> {
  const start = performance.now();
  const res = await fetch(`${ORDER_API}/api/v1/orders`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': idempotencyKey,
    },
    body: JSON.stringify({ customerId, items }),
  });
  const latencyMs = Math.round(performance.now() - start);
  const data = await res.json().catch(() => null);
  if (!res.ok) {
    throw Object.assign(new Error(data?.message || `HTTP ${res.status}`), {
      status: res.status,
      latencyMs,
      payload: data,
    });
  }
  return {
    order: data as Order,
    status: res.status,
    replayed: res.headers.get('X-Idempotency-Replayed') === 'true',
    latencyMs,
  };
}

export const getOrder = (orderId: string) =>
  fetchJson<Order>(`${ORDER_API}/api/v1/orders/${encodeURIComponent(orderId)}`);

export const listOrders = (limit = 50, status?: string) =>
  fetchJson<{ orders: Order[]; count: number }>(
    `${ORDER_API}/api/v1/orders?limit=${limit}${status ? `&status=${status}` : ''}`
  );

export const getOrderStats = () => fetchJson<OrderStats>(`${ORDER_API}/api/v1/orders/stats`);

export const listInventory = () => fetchJson<InventoryItem[]>(`${INVENTORY_API}/api/v1/inventory`);

export const restockSku = (sku: string, quantity: number) =>
  fetchJson<InventoryItem>(`${INVENTORY_API}/api/v1/inventory/${encodeURIComponent(sku)}/restock`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ quantity }),
  });

export const getReservation = async (orderId: string): Promise<InventoryReservation | null> => {
  const res = await fetch(`${INVENTORY_API}/api/v1/inventory/reservations/${encodeURIComponent(orderId)}`);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
};

export const getInventorySimulation = () =>
  fetchJson<{ forceTransientFailure: boolean }>(`${INVENTORY_API}/api/v1/inventory/admin/simulation`);

export const setInventorySimulation = (forceTransientFailure: boolean) =>
  fetchJson<{ forceTransientFailure: boolean }>(`${INVENTORY_API}/api/v1/inventory/admin/simulation`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ forceTransientFailure }),
  });

export const getDlqStatus = () => fetchJson<DlqQueueStatus[]>(`${INVENTORY_API}/api/v1/dlq/status`);

export const peekDlqMessages = (queueKey: string, limit = 10) =>
  fetchJson<DlqMessageDetail[]>(`${INVENTORY_API}/api/v1/dlq/${queueKey}/messages?limit=${limit}`);

export const replayDlq = (queueKey: string, maxMessages = 50) =>
  fetchJson<ReplayResult>(`${INVENTORY_API}/api/v1/dlq/${queueKey}/replay?maxMessages=${maxMessages}`, {
    method: 'POST',
  });

export const listPayments = () => fetchJson<PaymentRecord[]>(`${PAYMENT_API}/api/v1/payments`);

export const getPaymentByOrder = async (
  orderId: string
): Promise<{ payment: PaymentRecord; attempts: PaymentAttempt[] } | null> => {
  const res = await fetch(`${PAYMENT_API}/api/v1/payments/order/${encodeURIComponent(orderId)}`);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
};

export const getPaymentStats = () => fetchJson<PaymentStats>(`${PAYMENT_API}/api/v1/payments/stats`);

export const getOutboxStats = () => fetchJson<OutboxStats>(`${PAYMENT_API}/api/v1/payments/outbox/stats`);

export const getPaymentSimulation = () =>
  fetchJson<PaymentSimulationConfig>(`${PAYMENT_API}/api/v1/payments/simulation`);

export const setPaymentSimulation = (cfg: PaymentSimulationConfig) =>
  fetchJson<PaymentSimulationConfig>(`${PAYMENT_API}/api/v1/payments/simulation`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(cfg),
  });

export const listNotifications = () =>
  fetchJson<NotificationRecord[]>(`${NOTIFICATION_API}/api/v1/notifications`);

export const formatMoney = (cents: number, _currency = 'INR') =>
  new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(cents / 100);

export const formatTime = (iso: string) =>
  new Date(iso).toLocaleTimeString('en-US', { hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit' });
