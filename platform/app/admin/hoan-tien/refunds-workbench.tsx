'use client';

import { useState } from 'react';
import Link from 'next/link';
import {
  AlertTriangle,
  CheckCircle2,
  LoaderCircle,
  RefreshCcw,
  Search,
  XCircle,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatVnd } from '@/lib/catalog-data';
import { commerceRaw } from '@/lib/commerce-api-client';

export type RefundRow = {
  id: string;
  refundNumber: string;
  orderId: string;
  orderNumber: string;
  email: string;
  orderPaymentStatus: string;
  provider: string | null;
  paymentMethod: string | null;
  paidAmountCents: number | null;
  refundedAmountCents: number | null;
  reason: string;
  amountCents: number;
  method: string;
  status: string;
  providerRefundId: string | null;
  failureMessage: string | null;
  requestedByName: string | null;
  approvedByName: string | null;
  processedByName: string | null;
  createdAt: number;
};

export type RefundSummary = {
  total: number;
  requested: number;
  approved: number;
  succeeded: number;
  failed: number;
  pendingAmountCents: number;
  succeededAmountCents: number;
};

export function RefundsWorkbench({
  initialItems,
  initialSummary,
}: {
  initialItems: RefundRow[];
  initialSummary: RefundSummary;
}) {
  const [items, setItems] = useState(initialItems);
  const [summary, setSummary] = useState(initialSummary);
  const [statusFilter, setStatusFilter] = useState('all');
  const [query, setQuery] = useState('');
  const [busyId, setBusyId] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    const res = await commerceRaw('/admin/refunds', { cache: 'no-store' });
    const json = (await res.json()) as {
      data?: { items: RefundRow[]; summary: RefundSummary };
    };
    if (res.ok && json.data) {
      setItems(json.data.items);
      setSummary(json.data.summary);
    }
  }

  async function runAction(
    id: string,
    action: 'approve' | 'process' | 'retry' | 'reject',
    body: Record<string, unknown>,
    successMsg: string,
  ) {
    setBusyId(id);
    setNotice(null);
    setError(null);
    try {
      const res = await commerceRaw(`/admin/refunds/${id}/${action}`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(body),
      });
      const json = (await res.json()) as { error?: { message?: string } };
      if (!res.ok) throw new Error(json.error?.message ?? 'Thao tác thất bại.');
      setNotice(successMsg);
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Lỗi thao tác.');
    } finally {
      setBusyId(null);
    }
  }

  const normQ = query.trim().toLowerCase();
  const visible = items.filter((r) => {
    const sOk = statusFilter === 'all' || r.status === statusFilter;
    const qOk =
      !normQ ||
      r.refundNumber.toLowerCase().includes(normQ) ||
      r.orderNumber.toLowerCase().includes(normQ) ||
      r.email.toLowerCase().includes(normQ);
    return sOk && qOk;
  });

  return (
    <>
      <PageHeader
        title="Quản lý hoàn tiền"
        description="Theo dõi rõ yêu cầu đang chờ duyệt, đang xử lý, hoàn tiền một phần, hoàn thất bại và đối soát hoàn thành công."
      />

      <section className="mb-5 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <div className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Đang chờ hoàn
          </p>
          <strong className="mt-2 block font-heading text-3xl text-amber-700">
            {formatVnd(summary.pendingAmountCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            {summary.requested + summary.approved} lệnh chờ xử lý
          </p>
        </div>
        <div className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Đã hoàn thành công
          </p>
          <strong className="mt-2 block font-heading text-3xl text-emerald-700">
            {formatVnd(summary.succeededAmountCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            {summary.succeeded} giao dịch hoàn tất
          </p>
        </div>
        <div className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Hoàn thất bại (cần thử lại)
          </p>
          <strong className="mt-2 block font-heading text-3xl text-destructive">
            {summary.failed}
          </strong>
        </div>
        <div className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Tổng yêu cầu hoàn tiền
          </p>
          <strong className="mt-2 block font-heading text-3xl">
            {summary.total}
          </strong>
        </div>
      </section>

      {notice ? (
        <div className="mb-4 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-900">
          {notice}
        </div>
      ) : null}
      {error ? (
        <div role="alert" className="mb-4 rounded-xl border border-destructive/20 bg-destructive/5 px-4 py-3 text-sm text-destructive">
          {error}
        </div>
      ) : null}

      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-2">
          {[
            ['all', 'Tất cả'],
            ['requested', 'Chờ duyệt'],
            ['approved', 'Đã duyệt'],
            ['failed', 'Thất bại'],
            ['succeeded', 'Thành công'],
            ['rejected', 'Từ chối'],
          ].map(([k, label]) => (
            <button
              key={k}
              type="button"
              onClick={() => setStatusFilter(k)}
              className={`rounded-full px-3.5 py-1.5 text-xs font-semibold ${
                statusFilter === k
                  ? 'bg-primary text-primary-foreground'
                  : 'border border-border bg-card text-muted-foreground'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
        <div className="relative w-72">
          <Search className="absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
          <Input
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Tìm mã hoàn tiền, mã đơn..."
            aria-label="Tìm lệnh hoàn tiền"
            className="h-9 pl-9"
          />
        </div>
      </div>

      <div className="space-y-3">
        {visible.map((rf) => (
          <article
            key={rf.id}
            className="flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-border/60 bg-card p-5 shadow-sm"
          >
            <div>
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-mono text-sm font-semibold">
                  {rf.refundNumber}
                </span>
                <StatusBadge status={rf.status} />
                {rf.providerRefundId ? (
                  <span className="font-mono text-xs text-muted-foreground">
                    Ref: {rf.providerRefundId}
                  </span>
                ) : null}
              </div>
              <p className="mt-1.5 text-sm">
                Đơn{' '}
                <Link
                  href={`/admin/don-hang/${rf.orderId}`}
                  className="font-mono font-semibold text-accent hover:underline"
                >
                  {rf.orderNumber}
                </Link>{' '}
                · {rf.email} · Hoàn{' '}
                <strong className="text-foreground">
                  {formatVnd(rf.amountCents)}
                </strong>{' '}
                {rf.paidAmountCents
                  ? `/ Đã thu ${formatVnd(rf.paidAmountCents)}`
                  : ''}
              </p>
              <p className="mt-1 text-xs text-muted-foreground">
                Lý do: {rf.reason} · Người duyệt: {rf.approvedByName ?? '—'}
              </p>
              {rf.failureMessage ? (
                <p className="mt-1 flex items-center gap-1.5 text-xs text-destructive">
                  <AlertTriangle className="size-3.5" /> {rf.failureMessage}
                </p>
              ) : null}
            </div>
            <div className="flex flex-wrap gap-2">
              {rf.status === 'requested' ? (
                <Button
                  size="sm"
                  variant="outline"
                  disabled={busyId === rf.id}
                  onClick={() =>
                    void runAction(
                      rf.id,
                      'approve',
                      {},
                      `Đã duyệt lệnh hoàn ${rf.refundNumber}.`,
                    )
                  }
                >
                  Duyệt
                </Button>
              ) : null}
              {['requested', 'approved'].includes(rf.status) ? (
                <>
                  <Button
                    size="sm"
                    disabled={busyId === rf.id}
                    onClick={() =>
                      void runAction(
                        rf.id,
                        'process',
                        { simulateFailure: false },
                        `Đã hoàn tiền thành công cho ${rf.refundNumber}.`,
                      )
                    }
                  >
                    {busyId === rf.id ? (
                      <LoaderCircle className="size-3.5 animate-spin" />
                    ) : (
                      <CheckCircle2 className="size-3.5" />
                    )}
                    Thực thi hoàn tiền
                  </Button>
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={busyId === rf.id}
                    onClick={() =>
                      void runAction(
                        rf.id,
                        'process',
                        {
                          simulateFailure: true,
                          failureMessage: 'Cổng thanh toán timeout khi thực thi hoàn',
                        },
                        `Đã ghi nhận trạng thái thất bại cho ${rf.refundNumber}.`,
                      )
                    }
                  >
                    Mô phỏng lỗi cổng
                  </Button>
                </>
              ) : null}
              {rf.status === 'failed' ? (
                <Button
                  size="sm"
                  disabled={busyId === rf.id}
                  onClick={() =>
                    void runAction(
                      rf.id,
                      'retry',
                      {},
                      `Đã thử lại và hoàn tiền thành công cho ${rf.refundNumber}.`,
                    )
                  }
                >
                  <RefreshCcw className="size-3.5" /> Thử lại hoàn tiền
                </Button>
              ) : null}
              {['requested', 'approved', 'failed'].includes(rf.status) ? (
                <Button
                  size="sm"
                  variant="ghost"
                  className="text-destructive hover:text-destructive"
                  disabled={busyId === rf.id}
                  onClick={() =>
                    void runAction(
                      rf.id,
                      'reject',
                      { note: 'Từ chối yêu cầu hoàn tiền sau khi đối chiếu' },
                      `Đã từ chối ${rf.refundNumber}.`,
                    )
                  }
                >
                  <XCircle className="size-3.5" /> Từ chối
                </Button>
              ) : null}
            </div>
          </article>
        ))}
        {!visible.length ? (
          <div className="rounded-2xl border border-dashed border-border p-12 text-center text-sm text-muted-foreground">
            Chưa có yêu cầu hoàn tiền nào.
          </div>
        ) : null}
      </div>
    </>
  );
}
