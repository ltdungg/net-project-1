'use client';

import { useState } from 'react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { CheckCircle2, LoaderCircle, RefreshCw, XCircle } from 'lucide-react';

import { StatusBadge } from '@/components/admin/status-badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { formatVnd } from '@/lib/catalog-data';
import { commerceRaw } from '@/lib/commerce-api-client';

export type AdminCancelRequestView = {
  id: string;
  requesterEmail: string;
  reason: string;
  status: string;
  decisionNote: string | null;
  decidedByName: string | null;
  createdAt: number | null;
};

export type AdminReturnView = {
  id: string;
  rmaNumber: string;
  type: string;
  reason: string;
  status: string;
  feePayer: string;
  refundAmountCents: number;
  inspectionOutcome: string | null;
};

export type AdminRefundView = {
  id: string;
  refundNumber: string;
  reason: string;
  amountCents: number;
  status: string;
  failureMessage: string | null;
};

export type AdminCodCollectionView = {
  id: string;
  shipmentNumber: string;
  carrier: string;
  expectedCodCents: number;
  collectedCodCents: number;
  remittedCodCents: number;
  carrierFeeCents: number;
  varianceCents: number;
  status: string;
};

export function OrderOperationsPanel({
  orderId,
  paymentStatus,
  grandTotalCents,
  cancelRequests,
  returns,
  refunds,
  codCollections,
}: {
  orderId: string;
  paymentStatus: string;
  grandTotalCents: number;
  cancelRequests: AdminCancelRequestView[];
  returns: AdminReturnView[];
  refunds: AdminRefundView[];
  codCollections: AdminCodCollectionView[];
}) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refundAmount, setRefundAmount] = useState(grandTotalCents);
  const [refundReason, setRefundReason] = useState('');

  const canCreateRefund = [
    'paid',
    'partially_refunded',
    'refund_pending',
  ].includes(paymentStatus);

  async function decideCancel(id: string, approve: boolean) {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const res = await commerceRaw(`/admin/cancel-requests/${id}/decision`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          approve,
          decisionNote: approve
            ? 'Nhân viên duyệt hủy và dừng xuất kho'
            : 'Kiện hàng đã giao vận chuyển nên không thể hủy trực tiếp',
        }),
      });
      const json = (await res.json()) as { error?: { message?: string } };
      if (!res.ok) throw new Error(json.error?.message ?? 'Thao tác thất bại.');
      setMessage(approve ? 'Đã duyệt hủy đơn.' : 'Đã từ chối yêu cầu hủy.');
      router.refresh();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Lỗi xử lý.');
    } finally {
      setBusy(false);
    }
  }

  async function createRefund() {
    if (!refundReason.trim() || refundAmount <= 0) {
      setError('Vui lòng nhập số tiền hoàn và lý do hợp lệ.');
      return;
    }
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const res = await commerceRaw('/admin/refunds', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          orderId,
          amountCents: refundAmount,
          reason: refundReason.trim(),
        }),
      });
      const json = (await res.json()) as { error?: { message?: string } };
      if (!res.ok) throw new Error(json.error?.message ?? 'Không thể tạo hoàn tiền.');
      setRefundReason('');
      setMessage('Đã tạo lệnh hoàn tiền mới (có thể duyệt & thực thi tại mục Hoàn tiền).');
      router.refresh();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Lỗi tạo lệnh hoàn tiền.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="space-y-5">
      {message ? (
        <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-900">
          {message}
        </div>
      ) : null}
      {error ? (
        <div role="alert" className="rounded-xl border border-destructive/20 bg-destructive/5 px-4 py-3 text-sm text-destructive">
          {error}
        </div>
      ) : null}

      {cancelRequests.length ? (
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <h2 className="font-heading text-2xl font-semibold">
            Yêu cầu hủy đơn từ khách
          </h2>
          <div className="mt-4 space-y-3">
            {cancelRequests.map((cr) => (
              <div
                key={cr.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border p-4 text-sm"
              >
                <div>
                  <div className="flex items-center gap-2">
                    <StatusBadge status={cr.status} />
                    <span className="text-xs text-muted-foreground">
                      {cr.requesterEmail}
                    </span>
                  </div>
                  <p className="mt-2 font-medium">{cr.reason}</p>
                  {cr.decisionNote ? (
                    <p className="mt-1 text-xs text-muted-foreground">
                      {cr.decisionNote}
                    </p>
                  ) : null}
                </div>
                {cr.status === 'pending_review' ? (
                  <div className="flex gap-2">
                    <Button
                      size="sm"
                      disabled={busy}
                      onClick={() => void decideCancel(cr.id, true)}
                    >
                      <CheckCircle2 className="size-3.5" /> Chấp nhận hủy
                    </Button>
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={busy}
                      onClick={() => void decideCancel(cr.id, false)}
                    >
                      <XCircle className="size-3.5" /> Từ chối
                    </Button>
                  </div>
                ) : null}
              </div>
            ))}
          </div>
        </section>
      ) : null}

      <section className="grid gap-5 md:grid-cols-2">
        <div className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="flex items-center justify-between">
            <h2 className="font-heading text-2xl font-semibold">
              Đổi trả 30 ngày ({returns.length})
            </h2>
            <Link
              href="/admin/doi-tra"
              className="text-xs font-semibold text-accent hover:underline"
            >
              Mở hàng đợi đổi trả
            </Link>
          </div>
          <div className="mt-4 space-y-2 text-sm">
            {returns.map((ret) => (
              <div key={ret.id} className="rounded-xl border border-border p-3">
                <div className="flex items-center justify-between">
                  <span className="font-mono text-xs font-semibold">
                    {ret.rmaNumber}
                  </span>
                  <StatusBadge status={ret.status} />
                </div>
                <p className="mt-1 text-xs text-muted-foreground">
                  {ret.type === 'exchange' ? 'Đổi size/mẫu' : 'Trả hoàn tiền'} ·{' '}
                  {ret.reason}
                </p>
              </div>
            ))}
            {!returns.length ? (
              <p className="text-xs text-muted-foreground">
                Chưa có yêu cầu đổi trả nào cho đơn này.
              </p>
            ) : null}
          </div>
        </div>

        <div className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="flex items-center justify-between">
            <h2 className="font-heading text-2xl font-semibold">
              Hoàn tiền ({refunds.length})
            </h2>
            <Link
              href="/admin/hoan-tien"
              className="text-xs font-semibold text-accent hover:underline"
            >
              Mở trung tâm hoàn tiền
            </Link>
          </div>
          <div className="mt-4 space-y-2 text-sm">
            {refunds.map((rf) => (
              <div key={rf.id} className="rounded-xl border border-border p-3">
                <div className="flex items-center justify-between">
                  <span className="font-mono text-xs font-semibold">
                    {rf.refundNumber}
                  </span>
                  <StatusBadge status={rf.status} />
                </div>
                <p className="mt-1 font-semibold">
                  {formatVnd(rf.amountCents)}
                </p>
                <p className="mt-1 text-xs text-muted-foreground">
                  {rf.reason}
                </p>
              </div>
            ))}
            {!refunds.length ? (
              <p className="text-xs text-muted-foreground">
                Chưa có lệnh hoàn tiền nào.
              </p>
            ) : null}
          </div>

          {canCreateRefund ? (
            <div className="mt-4 space-y-2 border-t border-border pt-4">
              <p className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                Tạo yêu cầu hoàn tiền thủ công (toàn phần / một phần)
              </p>
              <div className="grid gap-2 sm:grid-cols-2">
                <div>
                  <Label htmlFor="rf-amt" className="text-xs">
                    Số tiền hoàn (đ)
                  </Label>
                  <Input
                    id="rf-amt"
                    type="number"
                    min={1000}
                    step={1000}
                    value={refundAmount}
                    onChange={(e) => setRefundAmount(Number(e.target.value))}
                    className="mt-1 h-9"
                  />
                </div>
                <div>
                  <Label htmlFor="rf-rsn" className="text-xs">
                    Lý do hoàn tiền
                  </Label>
                  <Input
                    id="rf-rsn"
                    value={refundReason}
                    onChange={(e) => setRefundReason(e.target.value)}
                    placeholder="Hoàn 1 sản phẩm / hủy đơn"
                    className="mt-1 h-9"
                  />
                </div>
              </div>
              <Button
                type="button"
                size="sm"
                variant="outline"
                disabled={busy}
                onClick={() => void createRefund()}
              >
                {busy ? (
                  <LoaderCircle className="size-3.5 animate-spin" />
                ) : (
                  <RefreshCw className="size-3.5" />
                )}
                Lập yêu cầu hoàn tiền
              </Button>
            </div>
          ) : null}
        </div>
      </section>

      {codCollections.length ? (
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="flex items-center justify-between">
            <h2 className="font-heading text-2xl font-semibold">
              Theo dõi thu hộ &amp; đối soát COD theo kiện
            </h2>
            <Link
              href="/admin/tai-chinh"
              className="text-xs font-semibold text-accent hover:underline"
            >
              Đối soát lô COD
            </Link>
          </div>
          <div className="mt-4 grid gap-3 md:grid-cols-2">
            {codCollections.map((c) => (
              <div
                key={c.id}
                className="rounded-xl border border-border p-3 text-xs"
              >
                <div className="flex items-center justify-between">
                  <span className="font-mono font-semibold">
                    {c.shipmentNumber} · {c.carrier}
                  </span>
                  <StatusBadge status={c.status} />
                </div>
                <p className="mt-2 text-muted-foreground">
                  Phải thu: <strong>{formatVnd(c.expectedCodCents)}</strong> · Đã
                  thu hộ: <strong>{formatVnd(c.collectedCodCents)}</strong> · Đã
                  chuyển cửa hàng: <strong>{formatVnd(c.remittedCodCents)}</strong>
                </p>
              </div>
            ))}
          </div>
        </section>
      ) : null}
    </div>
  );
}
