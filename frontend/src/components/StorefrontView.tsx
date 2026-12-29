import { useEffect, useState } from 'react';
import {
  CheckCircle2,
  Minus,
  Package,
  Plus,
  RefreshCw,
  Repeat,
  ShoppingCart,
  Trash2,
  X,
  Zap,
} from 'lucide-react';
import { createOrder, formatMoney, getOrder } from '../api';
import type { InventoryItem, Order } from '../types';
import { StatusBadge } from './StatusBadge';

interface Props {
  inventory: InventoryItem[];
  onOrderCreated: () => void;
}

const CUSTOMER_PRESETS = [
  { id: 'cust-1001', label: 'Normal (Approve)', hint: 'Standard happy path' },
  { id: 'cust-flaky', label: 'Flaky (Retry→OK)', hint: '503 on attempt 1, approves #2' },
  { id: 'cust-decline', label: 'Decline (Compensate)', hint: 'Permanent decline, releases stock' },
  { id: 'cust-timeout', label: 'Timeout (3×→Fail)', hint: 'Exhausts backoff, releases stock' },
];

export function StorefrontView({ inventory, onOrderCreated }: Props) {
  const [cart, setCart] = useState<Record<string, number>>({});
  const [selectedProduct, setSelectedProduct] = useState<InventoryItem | null>(null);
  const [customerId, setCustomerId] = useState('cust-1001');
  const [idempotencyKey, setIdempotencyKey] = useState(() => crypto.randomUUID());
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [lastOrder, setLastOrder] = useState<Order | null>(null);
  const [lastReplayed, setLastReplayed] = useState(false);
  const [lastLatencyMs, setLastLatencyMs] = useState<number | null>(null);

  // Poll last submitted order until it reaches a terminal state (PAID or FAILED)
  useEffect(() => {
    if (!lastOrder || lastOrder.status === 'PAID' || lastOrder.status === 'FAILED') return;
    const timer = setInterval(async () => {
      try {
        const updated = await getOrder(lastOrder.orderId);
        setLastOrder(updated);
        if (updated.status === 'PAID' || updated.status === 'FAILED') {
          onOrderCreated();
        }
      } catch {
        // Ignore transient poll errors while services start
      }
    }, 1000);
    return () => clearInterval(timer);
  }, [lastOrder, onOrderCreated]);

  const cartItems = Object.entries(cart)
    .filter(([, qty]) => qty > 0)
    .map(([sku, qty]) => {
      const product = inventory.find((p) => p.sku === sku);
      return product ? { product, qty } : null;
    })
    .filter((x): x is { product: InventoryItem; qty: number } => x !== null);

  const totalCents = cartItems.reduce((sum, { product, qty }) => sum + product.priceCents * qty, 0);

  const updateQty = (sku: string, delta: number) => {
    setCart((prev) => {
      const next = Math.max(0, (prev[sku] || 0) + delta);
      const copy = { ...prev };
      if (next === 0) delete copy[sku];
      else copy[sku] = next;
      return copy;
    });
  };

  const submitOrder = async (reuseKey: boolean) => {
    if (cartItems.length === 0) return;
    const key = reuseKey ? idempotencyKey : crypto.randomUUID();
    if (!reuseKey) setIdempotencyKey(key);
    setSubmitting(true);
    setError(null);
    try {
      const res = await createOrder(
        customerId,
        cartItems.map((c) => ({ sku: c.product.sku, quantity: c.qty })),
        key
      );
      setLastOrder(res.order);
      setLastReplayed(res.replayed);
      setLastLatencyMs(res.latencyMs);
      onOrderCreated();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to submit order');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="grid grid-cols-1 gap-6 xl:grid-cols-3">
      {/* Product Catalog */}
      <div className="xl:col-span-2 space-y-4">
        <div className="flex items-center justify-between">
          <div>
            <h2 className="text-lg font-semibold text-slate-900">Product Catalog</h2>
            <p className="text-sm text-slate-500">Live inventory from DynamoDB `InventoryTable` via Inventory Service (:8082)</p>
          </div>
          <span className="rounded-lg bg-slate-100 px-3 py-1 text-xs font-medium text-slate-600">
            {inventory.length} SKUs
          </span>
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {inventory.map((item) => {
            const isFlash = item.sku === 'SKU-FLASH-999';
            const inCart = cart[item.sku] || 0;
            const outOfStock = item.availableQty <= 0;
            return (
              <div
                key={item.sku}
                className={`group flex flex-col justify-between rounded-xl border bg-white p-5 shadow-sm transition hover:shadow-md ${
                  isFlash ? 'border-amber-300 ring-1 ring-amber-100' : 'border-slate-200'
                }`}
              >
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <span className="inline-flex items-center gap-1 rounded-md bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-600">
                      {isFlash && <Zap className="h-3 w-3 text-amber-500" />}
                      {item.category}
                    </span>
                    <span
                      className={`text-xs font-semibold tabular-nums ${
                        outOfStock
                          ? 'text-rose-600'
                          : item.availableQty <= 5
                            ? 'text-amber-600'
                            : 'text-emerald-600'
                      }`}
                    >
                      {outOfStock ? 'Out of stock' : `${item.availableQty} available`}
                    </span>
                  </div>
                  <button
                    onClick={() => setSelectedProduct(item)}
                    className="mt-3 text-left text-base font-semibold text-slate-900 hover:text-indigo-600"
                  >
                    {item.productName}
                  </button>
                  <p className="mt-1 line-clamp-2 text-xs text-slate-500">{item.description}</p>
                  <p className="mt-2 font-mono text-[11px] text-slate-400">{item.sku}</p>
                </div>

                <div className="mt-4 flex items-center justify-between border-t border-slate-100 pt-3">
                  <div>
                    <div className="text-lg font-bold tabular-nums text-slate-900">
                      {formatMoney(item.priceCents, item.currency)}
                    </div>
                    {item.reservedQty > 0 && (
                      <div className="text-[11px] text-sky-600 tabular-nums">{item.reservedQty} reserved</div>
                    )}
                  </div>
                  {inCart === 0 ? (
                    <button
                      onClick={() => updateQty(item.sku, 1)}
                      className="inline-flex items-center gap-1.5 rounded-lg bg-slate-900 px-3 py-2 text-xs font-semibold text-white transition hover:bg-indigo-600"
                    >
                      <Plus className="h-3.5 w-3.5" />
                      Add to Cart
                    </button>
                  ) : (
                    <div className="flex items-center gap-1 rounded-lg border border-slate-200 bg-slate-50 p-1">
                      <button
                        onClick={() => updateQty(item.sku, -1)}
                        className="rounded p-1 text-slate-600 hover:bg-white"
                      >
                        <Minus className="h-3.5 w-3.5" />
                      </button>
                      <span className="w-6 text-center text-xs font-semibold tabular-nums">{inCart}</span>
                      <button
                        onClick={() => updateQty(item.sku, 1)}
                        className="rounded p-1 text-slate-600 hover:bg-white"
                      >
                        <Plus className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {/* Checkout & Live Order Tracker */}
      <div className="space-y-4">
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="flex items-center justify-between border-b border-slate-100 pb-3">
            <h3 className="flex items-center gap-2 text-sm font-semibold text-slate-900">
              <ShoppingCart className="h-4 w-4 text-indigo-600" />
              Cart &amp; Checkout
            </h3>
            {cartItems.length > 0 && (
              <button
                onClick={() => setCart({})}
                className="text-xs font-medium text-slate-400 hover:text-rose-600"
              >
                Clear
              </button>
            )}
          </div>

          {cartItems.length === 0 ? (
            <div className="py-8 text-center text-sm text-slate-400">
              <Package className="mx-auto mb-2 h-8 w-8 opacity-40" />
              Add products to place an order
            </div>
          ) : (
            <div className="mt-3 space-y-2.5">
              {cartItems.map(({ product, qty }) => (
                <div key={product.sku} className="flex items-center justify-between text-sm">
                  <div className="min-w-0">
                    <div className="truncate font-medium text-slate-800">{product.productName}</div>
                    <div className="text-xs text-slate-400 tabular-nums">
                      {qty} × {formatMoney(product.priceCents)}
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="font-semibold tabular-nums text-slate-900">
                      {formatMoney(product.priceCents * qty)}
                    </span>
                    <button
                      onClick={() => updateQty(product.sku, -qty)}
                      className="text-slate-300 hover:text-rose-500"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </div>
              ))}
              <div className="flex items-center justify-between border-t border-slate-100 pt-3 text-base font-bold">
                <span>Total</span>
                <span className="tabular-nums">{formatMoney(totalCents)}</span>
              </div>
            </div>
          )}

          {/* Customer ID Scenario Selector */}
          <div className="mt-4 space-y-2">
            <label className="text-xs font-semibold uppercase tracking-wide text-slate-500">
              Customer Payment Scenario
            </label>
            <input
              value={customerId}
              onChange={(e) => setCustomerId(e.target.value)}
              className="w-full rounded-lg border border-slate-200 px-3 py-1.5 font-mono text-xs text-slate-800 focus:border-indigo-500 focus:outline-none"
            />
            <div className="flex flex-wrap gap-1.5">
              {CUSTOMER_PRESETS.map((p) => (
                <button
                  key={p.id}
                  title={p.hint}
                  onClick={() => setCustomerId(p.id)}
                  className={`rounded-md px-2 py-1 text-[11px] font-medium transition ${
                    customerId === p.id
                      ? 'bg-indigo-600 text-white'
                      : 'bg-slate-100 text-slate-600 hover:bg-slate-200'
                  }`}
                >
                  {p.label}
                </button>
              ))}
            </div>
          </div>

          {/* Idempotency Key */}
          <div className="mt-4 space-y-1">
            <div className="flex items-center justify-between">
              <label className="text-xs font-semibold uppercase tracking-wide text-slate-500">
                Idempotency-Key
              </label>
              <button
                onClick={() => setIdempotencyKey(crypto.randomUUID())}
                className="inline-flex items-center gap-1 text-[11px] font-medium text-indigo-600 hover:underline"
              >
                <RefreshCw className="h-3 w-3" /> New Key
              </button>
            </div>
            <div className="truncate rounded-md bg-slate-50 px-2.5 py-1.5 font-mono text-[11px] text-slate-600 border border-slate-200">
              {idempotencyKey}
            </div>
          </div>

          {error && (
            <div className="mt-3 rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
              {error}
            </div>
          )}

          <div className="mt-4 flex flex-col gap-2">
            <button
              disabled={cartItems.length === 0 || submitting}
              onClick={() => submitOrder(false)}
              className="w-full rounded-lg bg-indigo-600 px-4 py-2.5 text-sm font-semibold text-white shadow-sm transition hover:bg-indigo-700 disabled:cursor-not-allowed disabled:opacity-50"
            >
              {submitting ? 'Submitting…' : 'Place Order'}
            </button>
            <button
              disabled={cartItems.length === 0 || submitting || !lastOrder}
              onClick={() => submitOrder(true)}
              className="inline-flex w-full items-center justify-center gap-1.5 rounded-lg border border-slate-200 bg-white px-4 py-2 text-xs font-semibold text-slate-700 transition hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-40"
            >
              <Repeat className="h-3.5 w-3.5" />
              Replay Same Idempotency-Key
            </button>
          </div>
        </div>

        {/* Live Order Tracker */}
        {lastOrder && (
          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold uppercase tracking-wide text-slate-500">
                Live Saga Status
              </span>
              <StatusBadge status={lastOrder.status} />
            </div>
            <div className="mt-2 font-mono text-sm font-bold text-slate-900">{lastOrder.orderId}</div>

            {/* Step Progress */}
            <div className="mt-3 flex items-center gap-1.5 text-[11px] font-medium">
              {['PENDING', 'RESERVED', lastOrder.status === 'FAILED' ? 'FAILED' : 'PAID'].map((step, i) => {
                const active =
                  lastOrder.status === step ||
                  (step === 'PENDING' && lastOrder.status !== 'PENDING') ||
                  (step === 'RESERVED' && lastOrder.status === 'PAID');
                return (
                  <div
                    key={step}
                    className={`flex-1 rounded-md py-1 text-center ${
                      step === 'FAILED' && active
                        ? 'bg-rose-600 text-white'
                        : active
                          ? 'bg-emerald-600 text-white'
                          : 'bg-slate-100 text-slate-400'
                    }`}
                  >
                    {i + 1}. {step}
                  </div>
                );
              })}
            </div>

            <dl className="mt-3 space-y-1 text-xs text-slate-600">
              <div className="flex justify-between">
                <dt className="text-slate-400">Total</dt>
                <dd className="font-semibold tabular-nums">{formatMoney(lastOrder.totalAmountCents)}</dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-400">HTTP Latency</dt>
                <dd className="tabular-nums">{lastLatencyMs ?? '—'} ms</dd>
              </div>
              {lastOrder.paymentReference && (
                <div className="flex justify-between">
                  <dt className="text-slate-400">Payment Ref</dt>
                  <dd className="font-mono">{lastOrder.paymentReference}</dd>
                </div>
              )}
              {lastOrder.failureReason && (
                <div className="rounded bg-rose-50 px-2 py-1 text-rose-700">{lastOrder.failureReason}</div>
              )}
              {lastReplayed && (
                <div className="flex items-center gap-1.5 rounded bg-indigo-50 px-2 py-1 text-indigo-700">
                  <CheckCircle2 className="h-3.5 w-3.5" />
                  Replayed safely via Idempotency-Key (`X-Idempotency-Replayed: true`)
                </div>
              )}
            </dl>
          </div>
        )}
      </div>

      {/* Product Detail Modal */}
      {selectedProduct && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/40 p-4 backdrop-blur-sm">
          <div className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl">
            <div className="flex items-start justify-between">
              <div>
                <span className="rounded bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-600">
                  {selectedProduct.category}
                </span>
                <h3 className="mt-2 text-lg font-bold text-slate-900">{selectedProduct.productName}</h3>
                <p className="font-mono text-xs text-slate-400">{selectedProduct.sku}</p>
              </div>
              <button onClick={() => setSelectedProduct(null)} className="rounded-lg p-1 hover:bg-slate-100">
                <X className="h-5 w-5 text-slate-500" />
              </button>
            </div>
            <p className="mt-4 text-sm text-slate-600">{selectedProduct.description}</p>
            <div className="mt-4 grid grid-cols-3 gap-3 rounded-xl bg-slate-50 p-3 text-center">
              <div>
                <div className="text-[11px] text-slate-400">Price</div>
                <div className="font-bold tabular-nums">{formatMoney(selectedProduct.priceCents)}</div>
              </div>
              <div>
                <div className="text-[11px] text-slate-400">Available</div>
                <div className="font-bold text-emerald-600 tabular-nums">{selectedProduct.availableQty}</div>
              </div>
              <div>
                <div className="text-[11px] text-slate-400">Reserved</div>
                <div className="font-bold text-sky-600 tabular-nums">{selectedProduct.reservedQty}</div>
              </div>
            </div>
            <button
              onClick={() => {
                updateQty(selectedProduct.sku, 1);
                setSelectedProduct(null);
              }}
              className="mt-5 w-full rounded-lg bg-indigo-600 py-2.5 text-sm font-semibold text-white hover:bg-indigo-700"
            >
              Add to Cart
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
