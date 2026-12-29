import { useState } from 'react';
import { Gauge, Play } from 'lucide-react';
import { createOrder } from '../api';
import type { InventoryItem } from '../types';

interface Props {
  inventory: InventoryItem[];
  onComplete: () => void;
}

interface SimSummary {
  mode: 'unique' | 'duplicate-key';
  total: number;
  succeeded: number;
  replayed: number;
  failed: number;
  totalDurationMs: number;
  avgMs: number;
  p95Ms: number;
  maxMs: number;
  rps: number;
  latencies: number[];
}

export function LoadSimView({ inventory, onComplete }: Props) {
  const [sku, setSku] = useState('SKU-FLASH-999');
  const [concurrency, setConcurrency] = useState(50);
  const [mode, setMode] = useState<'unique' | 'duplicate-key'>('unique');
  const [running, setRunning] = useState(false);
  const [summary, setSummary] = useState<SimSummary | null>(null);

  const runSimulation = async () => {
    setRunning(true);
    setSummary(null);
    const sharedKey = `load-dup-${crypto.randomUUID()}`;
    const startAll = performance.now();

    const tasks = Array.from({ length: concurrency }, (_, idx) => {
      const key = mode === 'duplicate-key' ? sharedKey : `load-${Date.now()}-${idx}-${crypto.randomUUID().slice(0, 6)}`;
      return createOrder(`cust-load-${idx}`, [{ sku, quantity: 1 }], key)
        .then((res) => ({ ok: true as const, replayed: res.replayed, latencyMs: res.latencyMs }))
        .catch((err: { latencyMs?: number }) => ({ ok: false as const, replayed: false, latencyMs: err.latencyMs ?? 0 }));
    });

    const results = await Promise.all(tasks);
    const totalDurationMs = Math.round(performance.now() - startAll);
    const latencies = results.map((r) => r.latencyMs).sort((a, b) => a - b);
    const avgMs = latencies.length ? Math.round(latencies.reduce((s, x) => s + x, 0) / latencies.length) : 0;
    const p95Ms = latencies.length ? latencies[Math.min(latencies.length - 1, Math.floor(latencies.length * 0.95))] : 0;
    const maxMs = latencies.length ? latencies[latencies.length - 1] : 0;
    const rps = totalDurationMs > 0 ? Number(((concurrency / totalDurationMs) * 1000).toFixed(1)) : 0;

    setSummary({
      mode,
      total: concurrency,
      succeeded: results.filter((r) => r.ok && !r.replayed).length,
      replayed: results.filter((r) => r.ok && r.replayed).length,
      failed: results.filter((r) => !r.ok).length,
      totalDurationMs,
      avgMs,
      p95Ms,
      maxMs,
      rps,
      latencies,
    });
    setRunning(false);
    onComplete();
  };

  return (
    <div className="space-y-6">
      <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2 className="flex items-center gap-2 text-lg font-semibold text-slate-900">
              <Gauge className="h-5 w-5 text-indigo-600" />
              Concurrent Load Simulator
            </h2>
            <p className="mt-1 text-sm text-slate-500">
              Fire {concurrency} simultaneous <code className="rounded bg-slate-100 px-1 font-mono text-xs">POST /api/v1/orders</code> requests
              directly from the browser to test idempotency and flash-sale oversell protection live.
            </p>
          </div>
          <button
            disabled={running}
            onClick={runSimulation}
            className="inline-flex shrink-0 items-center gap-2 rounded-lg bg-indigo-600 px-5 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-indigo-700 disabled:opacity-50"
          >
            <Play className="h-4 w-4" />
            {running ? `Sending ${concurrency}…` : `Fire ${concurrency} Requests`}
          </button>
        </div>

        <div className="mt-5 grid grid-cols-1 gap-4 md:grid-cols-3">
          <label className="text-xs">
            <span className="font-semibold uppercase tracking-wide text-slate-500">Target SKU</span>
            <select
              value={sku}
              onChange={(e) => setSku(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm"
            >
              {inventory.map((i) => (
                <option key={i.sku} value={i.sku}>
                  {i.sku} — {i.productName} ({i.availableQty} left)
                </option>
              ))}
            </select>
          </label>
          <label className="text-xs">
            <span className="font-semibold uppercase tracking-wide text-slate-500">Concurrency</span>
            <select
              value={concurrency}
              onChange={(e) => setConcurrency(Number(e.target.value))}
              className="mt-1 w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm"
            >
              <option value={10}>10 concurrent requests</option>
              <option value={25}>25 concurrent requests</option>
              <option value={50}>50 concurrent requests</option>
            </select>
          </label>
          <label className="text-xs">
            <span className="font-semibold uppercase tracking-wide text-slate-500">Test Mode</span>
            <select
              value={mode}
              onChange={(e) => setMode(e.target.value as 'unique' | 'duplicate-key')}
              className="mt-1 w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm"
            >
              <option value="unique">Unique Keys (Flash-Sale Oversell Test)</option>
              <option value="duplicate-key">Shared Idempotency-Key (Race Test)</option>
            </select>
          </label>
        </div>
      </div>

      {summary && (
        <div className="space-y-4">
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-6">
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <div className="text-[11px] text-slate-500">Created (201)</div>
              <div className="mt-1 text-2xl font-bold text-emerald-600 tabular-nums">{summary.succeeded}</div>
            </div>
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <div className="text-[11px] text-slate-500">Replayed</div>
              <div className="mt-1 text-2xl font-bold text-indigo-600 tabular-nums">{summary.replayed}</div>
            </div>
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <div className="text-[11px] text-slate-500">Rejected / Err</div>
              <div className="mt-1 text-2xl font-bold text-rose-600 tabular-nums">{summary.failed}</div>
            </div>
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <div className="text-[11px] text-slate-500">Avg Latency</div>
              <div className="mt-1 text-2xl font-bold text-slate-900 tabular-nums">{summary.avgMs}ms</div>
            </div>
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <div className="text-[11px] text-slate-500">p95 Latency</div>
              <div className="mt-1 text-2xl font-bold text-slate-900 tabular-nums">{summary.p95Ms}ms</div>
            </div>
            <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <div className="text-[11px] text-slate-500">Throughput</div>
              <div className="mt-1 text-2xl font-bold text-slate-900 tabular-nums">{summary.rps}/s</div>
            </div>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
            <div className="mb-3 flex items-center justify-between text-xs text-slate-500">
              <span className="font-semibold text-slate-700">Sorted Request Latency Distribution (ms)</span>
              <span>Total wall time: {summary.totalDurationMs}ms • Max: {summary.maxMs}ms</span>
            </div>
            <div className="flex h-36 items-end gap-0.5">
              {summary.latencies.map((ms, idx) => {
                const pct = summary.maxMs > 0 ? Math.max(4, (ms / summary.maxMs) * 100) : 4;
                return (
                  <div
                    key={idx}
                    title={`#${idx + 1}: ${ms}ms`}
                    className="flex-1 rounded-t bg-indigo-500/80 transition hover:bg-indigo-600"
                    style={{ height: `${pct}%` }}
                  />
                );
              })}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
