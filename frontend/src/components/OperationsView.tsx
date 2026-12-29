import { useState } from 'react';
import {
  Activity,
  Bell,
  Boxes,
  CheckCircle2,
  Clock,
  CreditCard,
  Plus,
  X,
  XCircle,
} from 'lucide-react';
import {
  formatMoney,
  formatTime,
  getPaymentByOrder,
  getReservation,
  restockSku,
  setPaymentSimulation,
} from '../api';
import type {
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
} from '../types';
import { StatusBadge } from './StatusBadge';

interface Props {
  orderStats: OrderStats;
  orders: Order[];
  inventory: InventoryItem[];
  paymentStats: PaymentStats;
  outboxStats: OutboxStats;
  paymentSim: PaymentSimulationConfig;
  notifications: NotificationRecord[];
  onRefresh: () => void;
}

export function OperationsView({
  orderStats,
  orders,
  inventory,
  paymentStats,
  outboxStats,
  paymentSim,
  notifications,
  onRefresh,
}: Props) {
  const [inspectOrder, setInspectOrder] = useState<Order | null>(null);
  const [inspectPayment, setInspectPayment] = useState<{
    payment: PaymentRecord;
    attempts: PaymentAttempt[];
  } | null>(null);
  const [inspectRes, setInspectRes] = useState<InventoryReservation | null>(null);
  const [restocking, setRestocking] = useState<string | null>(null);

  const openInspector = async (order: Order) => {
    setInspectOrder(order);
    setInspectPayment(null);
    setInspectRes(null);
    const [pay, res] = await Promise.all([
      getPaymentByOrder(order.orderId).catch(() => null),
      getReservation(order.orderId).catch(() => null),
    ]);
    setInspectPayment(pay);
    setInspectRes(res);
  };

  const handleRestock = async (sku: string) => {
    setRestocking(sku);
    try {
      await restockSku(sku, 10);
      onRefresh();
    } finally {
      setRestocking(null);
    }
  };

  const togglePoison = async () => {
    await setPaymentSimulation({ ...paymentSim, forcePoisonPill: !paymentSim.forcePoisonPill });
    onRefresh();
  };

  const updateRate = async (field: 'failureRate' | 'timeoutRate', value: number) => {
    await setPaymentSimulation({ ...paymentSim, [field]: value });
    onRefresh();
  };

  const kpis = [
    { label: 'Total Orders', value: orderStats.totalOrders, icon: Activity, tone: 'text-slate-900 bg-slate-100' },
    { label: 'Pending / Reserved', value: orderStats.pendingOrders + orderStats.reservedOrders, icon: Clock, tone: 'text-amber-700 bg-amber-50' },
    { label: 'Paid Orders', value: orderStats.paidOrders, icon: CheckCircle2, tone: 'text-emerald-700 bg-emerald-50' },
    { label: 'Failed Orders', value: orderStats.failedOrders, icon: XCircle, tone: 'text-rose-700 bg-rose-50' },
  ];

  return (
    <div className="space-y-6">
      {/* KPI Cards */}
      <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
        {kpis.map(({ label, value, icon: Icon, tone }) => (
          <div key={label} className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-slate-500">{label}</span>
              <span className={`rounded-lg p-1.5 ${tone}`}>
                <Icon className="h-4 w-4" />
              </span>
            </div>
            <div className="mt-2 text-3xl font-bold tabular-nums text-slate-900">{value}</div>
          </div>
        ))}
      </div>

      {/* Payment Ledger & Outbox + Inventory Health */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        {/* Payment & Outbox Panel */}
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm space-y-4">
          <div className="flex items-center justify-between">
            <h3 className="flex items-center gap-2 text-sm font-semibold text-slate-900">
              <CreditCard className="h-4 w-4 text-indigo-600" />
              Payment Ledger &amp; Outbox
            </h3>
            <span className="font-mono text-[10px] text-slate-400">PG15 :5433</span>
          </div>

          <div className="grid grid-cols-3 gap-2 text-center">
            <div className="rounded-lg bg-emerald-50 p-2.5">
              <div className="text-lg font-bold text-emerald-700 tabular-nums">{paymentStats.succeededPayments}</div>
              <div className="text-[11px] text-emerald-600">Succeeded</div>
            </div>
            <div className="rounded-lg bg-rose-50 p-2.5">
              <div className="text-lg font-bold text-rose-700 tabular-nums">{paymentStats.failedPayments}</div>
              <div className="text-[11px] text-rose-600">Failed</div>
            </div>
            <div className="rounded-lg bg-indigo-50 p-2.5">
              <div className="text-lg font-bold text-indigo-700 tabular-nums">{outboxStats.published}</div>
              <div className="text-[11px] text-indigo-600">Outbox Sent</div>
            </div>
          </div>

          <div className="flex items-center justify-between rounded-lg bg-slate-50 px-3 py-2 text-xs">
            <span className="text-slate-500">Outbox Pending / Failed</span>
            <span className="font-mono font-semibold tabular-nums text-slate-800">
              {outboxStats.pending} / {outboxStats.failed}
            </span>
          </div>

          <div className="space-y-3 border-t border-slate-100 pt-3">
            <div className="text-[11px] font-semibold uppercase tracking-wide text-slate-400">
              Failure Simulation
            </div>
            <label className="block text-xs">
              <div className="flex justify-between text-slate-600">
                <span>Decline Rate</span>
                <span className="font-mono tabular-nums">{Math.round(paymentSim.failureRate * 100)}%</span>
              </div>
              <input
                type="range"
                min={0}
                max={1}
                step={0.1}
                value={paymentSim.failureRate}
                onChange={(e) => updateRate('failureRate', Number(e.target.value))}
                className="mt-1 w-full accent-rose-600"
              />
            </label>
            <label className="block text-xs">
              <div className="flex justify-between text-slate-600">
                <span>Timeout Rate</span>
                <span className="font-mono tabular-nums">{Math.round(paymentSim.timeoutRate * 100)}%</span>
              </div>
              <input
                type="range"
                min={0}
                max={1}
                step={0.1}
                value={paymentSim.timeoutRate}
                onChange={(e) => updateRate('timeoutRate', Number(e.target.value))}
                className="mt-1 w-full accent-amber-500"
              />
            </label>
            <button
              onClick={togglePoison}
              className={`w-full rounded-lg px-3 py-2 text-xs font-semibold transition ${
                paymentSim.forcePoisonPill
                  ? 'bg-rose-600 text-white hover:bg-rose-700'
                  : 'border border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
              }`}
            >
              {paymentSim.forcePoisonPill
                ? 'Poison Pill ACTIVE (Click to Disable)'
                : 'Simulate Payment DLQ Poison Pill'}
            </button>
          </div>
        </div>

        {/* Inventory Table */}
        <div className="lg:col-span-2 rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <div className="mb-3 flex items-center justify-between">
            <h3 className="flex items-center gap-2 text-sm font-semibold text-slate-900">
              <Boxes className="h-4 w-4 text-indigo-600" />
              Inventory Status (DynamoDB Conditional Stock)
            </h3>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-slate-100 text-[11px] uppercase tracking-wide text-slate-400">
                  <th className="pb-2">SKU</th>
                  <th className="pb-2">Product</th>
                  <th className="pb-2 text-right">Available</th>
                  <th className="pb-2 text-right">Reserved</th>
                  <th className="pb-2 text-right">Version</th>
                  <th className="pb-2 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {inventory.map((item) => (
                  <tr key={item.sku} className="hover:bg-slate-50">
                    <td className="py-2.5 font-mono text-[11px] text-slate-600">{item.sku}</td>
                    <td className="py-2.5 font-medium text-slate-800">{item.productName}</td>
                    <td
                      className={`py-2.5 text-right font-bold tabular-nums ${
                        item.availableQty === 0
                          ? 'text-rose-600'
                          : item.availableQty <= 5
                            ? 'text-amber-600'
                            : 'text-emerald-600'
                      }`}
                    >
                      {item.availableQty}
                    </td>
                    <td className="py-2.5 text-right font-semibold tabular-nums text-sky-600">
                      {item.reservedQty}
                    </td>
                    <td className="py-2.5 text-right font-mono text-slate-400">v{item.version}</td>
                    <td className="py-2.5 text-right">
                      <button
                        disabled={restocking === item.sku}
                        onClick={() => handleRestock(item.sku)}
                        className="inline-flex items-center gap-1 rounded border border-slate-200 bg-white px-2 py-1 text-[11px] font-medium text-slate-700 hover:bg-slate-50"
                      >
                        <Plus className="h-3 w-3" /> 10
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </div>

      {/* Recent Orders & Notifications */}
      <div className="grid grid-cols-1 gap-6 xl:grid-cols-3">
        <div className="xl:col-span-2 rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <h3 className="mb-3 text-sm font-semibold text-slate-900">Recent Order Activity</h3>
          {orders.length === 0 ? (
            <div className="py-10 text-center text-sm text-slate-400">
              No orders yet. Place one in the Storefront or run the 50-request Load Simulation.
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-100 text-[11px] uppercase tracking-wide text-slate-400">
                    <th className="pb-2">Order ID</th>
                    <th className="pb-2">Customer</th>
                    <th className="pb-2">Status</th>
                    <th className="pb-2 text-right">Amount</th>
                    <th className="pb-2">Payment Ref / Reason</th>
                    <th className="pb-2 text-right">Time</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {orders.slice(0, 20).map((o) => (
                    <tr
                      key={o.orderId}
                      onClick={() => openInspector(o)}
                      className="cursor-pointer transition hover:bg-indigo-50/40"
                    >
                      <td className="py-2.5 font-mono font-semibold text-indigo-700">{o.orderId}</td>
                      <td className="py-2.5 font-mono text-slate-600">{o.customerId}</td>
                      <td className="py-2.5">
                        <StatusBadge status={o.status} />
                      </td>
                      <td className="py-2.5 text-right font-semibold tabular-nums">
                        {formatMoney(o.totalAmountCents, o.currency)}
                      </td>
                      <td className="max-w-[200px] truncate py-2.5 font-mono text-[11px] text-slate-500">
                        {o.paymentReference || o.failureReason || '—'}
                      </td>
                      <td className="py-2.5 text-right font-mono text-slate-400">
                        {formatTime(o.createdAt)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* Notifications Feed */}
        <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
          <h3 className="mb-3 flex items-center gap-2 text-sm font-semibold text-slate-900">
            <Bell className="h-4 w-4 text-indigo-600" />
            Terminal Notifications (:8084)
          </h3>
          {notifications.length === 0 ? (
            <div className="py-10 text-center text-xs text-slate-400">
              No terminal notifications recorded yet.
            </div>
          ) : (
            <div className="max-h-96 space-y-2.5 overflow-y-auto pr-1">
              {notifications.slice(0, 15).map((n) => (
                <div key={n.notificationId} className="rounded-lg border border-slate-100 bg-slate-50 p-3 text-xs">
                  <div className="flex items-center justify-between">
                    <span className="font-mono font-semibold text-slate-700">{n.orderId}</span>
                    <span className="font-mono text-[10px] text-slate-400">{formatTime(n.sentAt)}</span>
                  </div>
                  <p className="mt-1 text-slate-600">{n.message}</p>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>

      {/* Order Trace Drawer */}
      {inspectOrder && (
        <div className="fixed inset-0 z-50 flex justify-end bg-slate-900/30 backdrop-blur-sm">
          <div className="flex h-full w-full max-w-lg flex-col bg-white shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-200 p-5">
              <div>
                <div className="font-mono text-base font-bold text-slate-900">{inspectOrder.orderId}</div>
                <div className="font-mono text-[11px] text-slate-400">corr={inspectOrder.correlationId}</div>
              </div>
              <button onClick={() => setInspectOrder(null)} className="rounded-lg p-1.5 hover:bg-slate-100">
                <X className="h-5 w-5 text-slate-500" />
              </button>
            </div>
            <div className="flex-1 space-y-5 overflow-y-auto p-5 text-sm">
              <div className="flex items-center justify-between">
                <StatusBadge status={inspectOrder.status} />
                <span className="text-lg font-bold tabular-nums">{formatMoney(inspectOrder.totalAmountCents)}</span>
              </div>

              <div>
                <h4 className="mb-2 text-xs font-semibold uppercase tracking-wide text-slate-400">
                  Inventory Reservation
                </h4>
                {inspectRes ? (
                  <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs space-y-1">
                    <div className="flex justify-between">
                      <span>Status</span>
                      <StatusBadge status={inspectRes.status} />
                    </div>
                    {inspectRes.releasedAt && (
                      <div className="text-violet-700">Compensated at {formatTime(inspectRes.releasedAt)}</div>
                    )}
                  </div>
                ) : (
                  <div className="text-xs text-slate-400">No reservation record (insufficient stock or still pending).</div>
                )}
              </div>

              <div>
                <h4 className="mb-2 text-xs font-semibold uppercase tracking-wide text-slate-400">
                  Payment Ledger &amp; Attempts
                </h4>
                {inspectPayment ? (
                  <div className="space-y-2">
                    <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs space-y-1">
                      <div className="flex justify-between">
                        <span className="font-mono">{inspectPayment.payment.transactionRef}</span>
                        <StatusBadge status={inspectPayment.payment.status} />
                      </div>
                      <div className="text-slate-500">
                        Attempts: {inspectPayment.payment.attemptCount}
                        {inspectPayment.payment.gatewayReference && ` • ${inspectPayment.payment.gatewayReference}`}
                      </div>
                    </div>
                    {inspectPayment.attempts.map((a) => (
                      <div key={a.id} className="flex items-center justify-between rounded border border-slate-100 px-3 py-2 text-xs">
                        <div>
                          <span className="font-semibold">Attempt #{a.attemptNumber}</span>
                          <span className="ml-2 text-slate-500">{a.responseCode}</span>
                        </div>
                        <div className="flex items-center gap-2">
                          <span className="font-mono text-slate-400">{a.latencyMs}ms</span>
                          <StatusBadge status={a.outcome} />
                        </div>
                      </div>
                    ))}
                  </div>
                ) : (
                  <div className="text-xs text-slate-400">No payment record yet.</div>
                )}
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
