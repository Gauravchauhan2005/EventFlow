import { useState } from 'react';
import { AlertTriangle, Eye, RefreshCw, RotateCcw, ShieldAlert } from 'lucide-react';
import { formatTime, peekDlqMessages, replayDlq, setInventorySimulation } from '../api';
import type { DlqMessageDetail, DlqQueueStatus, ReplayResult } from '../types';
import { StatusBadge } from './StatusBadge';

interface Props {
  dlqStatuses: DlqQueueStatus[];
  invForceFail: boolean;
  onRefresh: () => void;
}

export function DlqView({ dlqStatuses, invForceFail, onRefresh }: Props) {
  const [selectedQueue, setSelectedQueue] = useState<string>('inventory');
  const [messages, setMessages] = useState<DlqMessageDetail[]>([]);
  const [loadingMsgs, setLoadingMsgs] = useState(false);
  const [replaying, setReplaying] = useState<string | null>(null);
  const [lastReplay, setLastReplay] = useState<ReplayResult | null>(null);

  const handlePeek = async (queueKey: string) => {
    setSelectedQueue(queueKey);
    setLoadingMsgs(true);
    try {
      const data = await peekDlqMessages(queueKey, 10);
      setMessages(data);
    } finally {
      setLoadingMsgs(false);
    }
  };

  const handleReplay = async (queueKey: string) => {
    setReplaying(queueKey);
    try {
      const result = await replayDlq(queueKey, 50);
      setLastReplay(result);
      await handlePeek(queueKey);
      onRefresh();
    } finally {
      setReplaying(null);
    }
  };

  const toggleInvFail = async () => {
    await setInventorySimulation(!invForceFail);
    onRefresh();
  };

  return (
    <div className="space-y-6">
      {/* Failure Simulation Banner */}
      <div className="flex flex-col gap-3 rounded-xl border border-amber-200 bg-amber-50 p-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex items-start gap-3">
          <ShieldAlert className="mt-0.5 h-5 w-5 text-amber-600" />
          <div>
            <div className="text-sm font-semibold text-amber-900">
              DLQ Fault-Injection Control (maxReceiveCount = 3)
            </div>
            <p className="text-xs text-amber-800">
              Enable transient failure on Inventory Service, submit an order, watch SQS redeliver 3× into the DLQ,
              then disable and click <strong>Retry Failed Orders</strong> to safely replay.
            </p>
          </div>
        </div>
        <button
          onClick={toggleInvFail}
          className={`shrink-0 rounded-lg px-4 py-2 text-xs font-semibold transition ${
            invForceFail
              ? 'bg-rose-600 text-white hover:bg-rose-700'
              : 'bg-amber-600 text-white hover:bg-amber-700'
          }`}
        >
          {invForceFail ? 'Stop Inventory Failure' : 'Simulate Inventory Failure'}
        </button>
      </div>

      {/* Queue Cards */}
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-4">
        {dlqStatuses.map((q) => {
          const hasFailed = q.dlqMessageCount > 0;
          return (
            <div
              key={q.queueKey}
              className={`rounded-xl border bg-white p-5 shadow-sm transition ${
                hasFailed ? 'border-rose-300 ring-1 ring-rose-100' : 'border-slate-200'
              }`}
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-semibold uppercase tracking-wide text-slate-500">
                  {q.queueKey}
                </span>
                {hasFailed && <AlertTriangle className="h-4 w-4 text-rose-500" />}
              </div>
              <div className={`mt-2 text-3xl font-bold tabular-nums ${hasFailed ? 'text-rose-600' : 'text-slate-900'}`}>
                {q.dlqMessageCount}
              </div>
              <div className="mt-1 truncate font-mono text-[10px] text-slate-400">{q.dlqName}</div>
              <div className="mt-1 text-[11px] text-slate-500">
                Main queue pending: <span className="font-semibold tabular-nums">{q.mainQueueMessageCount}</span>
              </div>
              <div className="mt-4 flex gap-2">
                <button
                  onClick={() => handlePeek(q.queueKey)}
                  className="inline-flex flex-1 items-center justify-center gap-1 rounded-lg border border-slate-200 px-2 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                >
                  <Eye className="h-3.5 w-3.5" /> Inspect
                </button>
                <button
                  disabled={replaying === q.queueKey}
                  onClick={() => handleReplay(q.queueKey)}
                  className="inline-flex flex-1 items-center justify-center gap-1 rounded-lg bg-indigo-600 px-2 py-1.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-50"
                >
                  <RotateCcw className="h-3.5 w-3.5" />
                  {replaying === q.queueKey ? 'Replaying…' : 'Replay'}
                </button>
              </div>
            </div>
          );
        })}
      </div>

      {/* Replay Result Banner */}
      {lastReplay && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-indigo-200 bg-indigo-50 px-4 py-3 text-xs text-indigo-900">
          <div className="flex items-center gap-2">
            <StatusBadge status={lastReplay.status} />
            <span>
              Queue <strong>{lastReplay.queueKey}</strong>: attempted {lastReplay.attempted}, replayed{' '}
              <strong>{lastReplay.replayed}</strong>, failed {lastReplay.failed}
            </span>
          </div>
          <span className="font-mono text-indigo-600">{formatTime(lastReplay.replayedAt)}</span>
        </div>
      )}

      {/* Message Details */}
      <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
        <div className="mb-3 flex items-center justify-between">
          <h3 className="text-sm font-semibold text-slate-900">
            Failed Message Details — <span className="font-mono text-indigo-600">{selectedQueue}-dlq</span>
          </h3>
          <button
            onClick={() => handlePeek(selectedQueue)}
            className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loadingMsgs ? 'animate-spin' : ''}`} /> Refresh
          </button>
        </div>

        {messages.length === 0 ? (
          <div className="py-10 text-center text-sm text-slate-400">
            No failed messages visible in <span className="font-mono">{selectedQueue}</span> DLQ.
          </div>
        ) : (
          <div className="space-y-3">
            {messages.map((m) => (
              <div key={m.messageId} className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs">
                <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-mono text-[11px] text-slate-600">
                  <span><strong>eventType:</strong> {m.eventType || 'n/a'}</span>
                  <span><strong>orderId:</strong> {m.orderId || 'n/a'}</span>
                  <span><strong>eventId:</strong> {m.eventId || 'n/a'}</span>
                  <span><strong>receives:</strong> {m.receiveCount}</span>
                </div>
                <pre className="mt-2 max-h-32 overflow-x-auto rounded bg-slate-900 p-2.5 font-mono text-[11px] text-slate-100">
                  {m.body}
                </pre>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
