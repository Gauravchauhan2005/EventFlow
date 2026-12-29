import { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  AlertOctagon,
  Gauge,
  RefreshCw,
  ShoppingBag,
  Zap,
} from 'lucide-react';
import {
  getDlqStatus,
  getInventorySimulation,
  getOrderStats,
  getOutboxStats,
  getPaymentSimulation,
  getPaymentStats,
  listInventory,
  listNotifications,
  listOrders,
} from './api';
import { DlqView } from './components/DlqView';
import { LoadSimView } from './components/LoadSimView';
import { OperationsView } from './components/OperationsView';
import { StorefrontView } from './components/StorefrontView';
import type {
  DlqQueueStatus,
  InventoryItem,
  NotificationRecord,
  Order,
  OrderStats,
  OutboxStats,
  PaymentSimulationConfig,
  PaymentStats,
} from './types';

type Tab = 'storefront' | 'operations' | 'dlq' | 'load';

const EMPTY_ORDER_STATS: OrderStats = {
  totalOrders: 0,
  pendingOrders: 0,
  reservedOrders: 0,
  paidOrders: 0,
  failedOrders: 0,
};

const EMPTY_PAYMENT_STATS: PaymentStats = {
  totalPayments: 0,
  succeededPayments: 0,
  failedPayments: 0,
  pendingPayments: 0,
};

const EMPTY_OUTBOX: OutboxStats = { pending: 0, published: 0, failed: 0 };

const EMPTY_PAY_SIM: PaymentSimulationConfig = {
  failureRate: 0,
  timeoutRate: 0,
  forcePoisonPill: false,
};

export default function App() {
  const [tab, setTab] = useState<Tab>('storefront');
  const [inventory, setInventory] = useState<InventoryItem[]>([]);
  const [orders, setOrders] = useState<Order[]>([]);
  const [orderStats, setOrderStats] = useState<OrderStats>(EMPTY_ORDER_STATS);
  const [paymentStats, setPaymentStats] = useState<PaymentStats>(EMPTY_PAYMENT_STATS);
  const [outboxStats, setOutboxStats] = useState<OutboxStats>(EMPTY_OUTBOX);
  const [paymentSim, setPaymentSim] = useState<PaymentSimulationConfig>(EMPTY_PAY_SIM);
  const [dlqStatuses, setDlqStatuses] = useState<DlqQueueStatus[]>([]);
  const [invForceFail, setInvForceFail] = useState(false);
  const [notifications, setNotifications] = useState<NotificationRecord[]>([]);
  const [serviceUp, setServiceUp] = useState({ order: false, inventory: false, payment: false, notif: false });
  const [refreshing, setRefreshing] = useState(false);

  const refreshAll = useCallback(async () => {
    setRefreshing(true);
    const [invRes, ordRes, statRes, payStatRes, outboxRes, paySimRes, dlqRes, invSimRes, notifRes] =
      await Promise.allSettled([
        listInventory(),
        listOrders(50),
        getOrderStats(),
        getPaymentStats(),
        getOutboxStats(),
        getPaymentSimulation(),
        getDlqStatus(),
        getInventorySimulation(),
        listNotifications(),
      ]);

    if (invRes.status === 'fulfilled') setInventory(invRes.value);
    if (ordRes.status === 'fulfilled') setOrders(ordRes.value.orders);
    if (statRes.status === 'fulfilled') setOrderStats(statRes.value);
    if (payStatRes.status === 'fulfilled') setPaymentStats(payStatRes.value);
    if (outboxRes.status === 'fulfilled') setOutboxStats(outboxRes.value);
    if (paySimRes.status === 'fulfilled') setPaymentSim(paySimRes.value);
    if (dlqRes.status === 'fulfilled') setDlqStatuses(dlqRes.value);
    if (invSimRes.status === 'fulfilled') setInvForceFail(invSimRes.value.forceTransientFailure);
    if (notifRes.status === 'fulfilled') setNotifications(notifRes.value);

    setServiceUp({
      order: statRes.status === 'fulfilled',
      inventory: invRes.status === 'fulfilled',
      payment: payStatRes.status === 'fulfilled',
      notif: notifRes.status === 'fulfilled',
    });
    setRefreshing(false);
  }, []);

  useEffect(() => {
    refreshAll();
    const timer = setInterval(refreshAll, 5000);
    return () => clearInterval(timer);
  }, [refreshAll]);

  const totalDlq = dlqStatuses.reduce((sum, q) => sum + q.dlqMessageCount, 0);

  const navItems: { id: Tab; label: string; icon: typeof ShoppingBag; badge?: number }[] = [
    { id: 'storefront', label: 'Storefront', icon: ShoppingBag },
    { id: 'operations', label: 'Operations', icon: Activity },
    { id: 'dlq', label: 'DLQ Monitor', icon: AlertOctagon, badge: totalDlq > 0 ? totalDlq : undefined },
    { id: 'load', label: 'Load Sim', icon: Gauge },
  ];

  return (
    <div className="min-h-screen bg-slate-50">
      {/* Top Navigation */}
      <header className="sticky top-0 z-30 border-b border-slate-800 bg-slate-900 text-white">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-3 px-4 py-3 sm:px-6">
          <div className="flex items-center gap-3">
            <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-indigo-500 shadow-inner">
              <Zap className="h-5 w-5 text-white" />
            </div>
            <div>
              <div className="text-sm font-bold tracking-tight">EventFlow</div>
              <div className="text-[11px] text-slate-400">Distributed Order &amp; Fulfillment Platform</div>
            </div>
          </div>

          <nav className="flex items-center gap-1 rounded-lg bg-slate-800/80 p-1">
            {navItems.map(({ id, label, icon: Icon, badge }) => (
              <button
                key={id}
                onClick={() => setTab(id)}
                className={`inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-semibold transition ${
                  tab === id ? 'bg-indigo-600 text-white shadow' : 'text-slate-300 hover:text-white'
                }`}
              >
                <Icon className="h-3.5 w-3.5" />
                {label}
                {badge !== undefined && (
                  <span className="rounded-full bg-rose-500 px-1.5 py-0.2 text-[10px] font-bold text-white">
                    {badge}
                  </span>
                )}
              </button>
            ))}
          </nav>

          <div className="flex items-center gap-3">
            <div className="hidden items-center gap-2 text-[11px] text-slate-300 md:flex">
              {([
                ['Order', serviceUp.order],
                ['Inv', serviceUp.inventory],
                ['Pay', serviceUp.payment],
                ['Ntf', serviceUp.notif],
              ] as const).map(([label, up]) => (
                <span key={label} className="inline-flex items-center gap-1">
                  <span className={`h-2 w-2 rounded-full ${up ? 'bg-emerald-400' : 'bg-slate-600'}`} />
                  {label}
                </span>
              ))}
            </div>
            <button
              onClick={refreshAll}
              className="rounded-lg bg-slate-800 p-2 text-slate-300 hover:bg-slate-700 hover:text-white"
              title="Refresh all services"
            >
              <RefreshCw className={`h-4 w-4 ${refreshing ? 'animate-spin' : ''}`} />
            </button>
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto max-w-7xl px-4 py-6 sm:px-6">
        {tab === 'storefront' && <StorefrontView inventory={inventory} onOrderCreated={refreshAll} />}
        {tab === 'operations' && (
          <OperationsView
            orderStats={orderStats}
            orders={orders}
            inventory={inventory}
            paymentStats={paymentStats}
            outboxStats={outboxStats}
            paymentSim={paymentSim}
            notifications={notifications}
            onRefresh={refreshAll}
          />
        )}
        {tab === 'dlq' && (
          <DlqView dlqStatuses={dlqStatuses} invForceFail={invForceFail} onRefresh={refreshAll} />
        )}
        {tab === 'load' && <LoadSimView inventory={inventory} onComplete={refreshAll} />}
      </main>
    </div>
  );
}
