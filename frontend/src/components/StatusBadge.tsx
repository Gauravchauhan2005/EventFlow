import type { OrderStatus } from '../types';

const STATUS_STYLES: Record<string, string> = {
  PENDING: 'bg-amber-50 text-amber-700 ring-amber-200',
  RESERVED: 'bg-sky-50 text-sky-700 ring-sky-200',
  PAID: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  SUCCEEDED: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  COMPLETED: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  FAILED: 'bg-rose-50 text-rose-700 ring-rose-200',
  FAILED_PERMANENT: 'bg-rose-50 text-rose-700 ring-rose-200',
  RELEASED: 'bg-violet-50 text-violet-700 ring-violet-200',
  TIMEOUT: 'bg-orange-50 text-orange-700 ring-orange-200',
  RETRYABLE_ERROR: 'bg-amber-50 text-amber-700 ring-amber-200',
  PERMANENT_ERROR: 'bg-rose-50 text-rose-700 ring-rose-200',
  NO_MESSAGES: 'bg-slate-100 text-slate-600 ring-slate-200',
};

export function StatusBadge({ status }: { status: OrderStatus | string }) {
  const cls = STATUS_STYLES[status] || 'bg-slate-100 text-slate-700 ring-slate-200';
  return (
    <span className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-semibold ring-1 ring-inset ${cls}`}>
      <span className="h-1.5 w-1.5 rounded-full bg-current opacity-80" />
      {status}
    </span>
  );
}
