'use client';

import { useState } from 'react';
import Link from 'next/link';
import {
  CheckCircle2,
  CircleDollarSign,
  LoaderCircle,
  Truck,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Progress } from '@/components/ui/progress';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatVnd } from '@/lib/catalog-data';
import { commerceRaw } from '@/lib/commerce-api-client';

export type FinanceOverview = {
  summary: {
    totalPayments: number;
    successfulPayments: number;
    netCollectedCents: number;
    pendingOrAuthorizedCents: number;
  };
  paymentStatuses: { status: string; count: number; amountCents: number }[];
};

export type CodCollectionRow = {
  id: string;
  fulfillmentId: string;
  shipmentNumber: string;
  orderId: string;
  orderNumber: string;
  email: string;
  orderPaymentStatus: string;
  carrier: string;
  expectedCodCents: number;
  collectedCodCents: number;
  remittedCodCents: number;
  carrierFeeCents: number;
  varianceCents: number;
  status: string;
  batchNumber: string | null;
  collectedAt: number | null;
};

export type CodSummary = {
  pendingCollectionCents: number;
  collectedPendingRemittanceCents: number;
  remittedCents: number;
  carrierFeeCents: number;
  varianceCents: number;
};

export type CodBatchRow = {
  id: string;
  batchNumber: string;
  carrier: string;
  expectedTotalCents: number;
  collectedTotalCents: number;
  remittedTotalCents: number;
  carrierFeeCents: number;
  varianceCents: number;
  status: string;
  referenceNumber: string | null;
  createdByName: string | null;
  reconciledAt: number;
};

export function FinanceWorkbench({
  finance,
  initialCollections,
  initialCodSummary,
  initialBatches,
}: {
  finance: FinanceOverview;
  initialCollections: CodCollectionRow[];
  initialCodSummary: CodSummary;
  initialBatches: CodBatchRow[];
}) {
  const [collections, setCollections] = useState(initialCollections);
  const [codSummary, setCodSummary] = useState(initialCodSummary);
  const [batches, setBatches] = useState(initialBatches);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [remittedAmount, setRemittedAmount] = useState(0);
  const [carrierFee, setCarrierFee] = useState(0);
  const [referenceNumber, setReferenceNumber] = useState('');
  const [notes, setNotes] = useState('');
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const matchRate = Number(finance.summary.totalPayments)
    ? (Number(finance.summary.successfulPayments) /
        Number(finance.summary.totalPayments)) *
      100
    : 100;

  const collectedPending = collections.filter(
    (c) => c.status === 'collected_by_carrier',
  );
  const selectedCollectedSum = collections
    .filter((c) => selectedIds.includes(c.id))
    .reduce((sum, c) => sum + c.collectedCodCents, 0);

  function toggleSelection(id: string) {
    const next = selectedIds.includes(id)
      ? selectedIds.filter((x) => x !== id)
      : [...selectedIds, id];
    setSelectedIds(next);
    const totalSel = collections
      .filter((c) => next.includes(c.id))
      .reduce((sum, c) => sum + c.collectedCodCents, 0);
    setRemittedAmount(Math.max(0, totalSel - carrierFee));
  }

  async function reloadCod() {
    const [cRes, bRes] = await Promise.all([
      commerceRaw('/admin/cod/collections', { cache: 'no-store' }),
      commerceRaw('/admin/cod/batches', { cache: 'no-store' }),
    ]);
    if (cRes.ok) {
      const cJson = (await cRes.json()) as {
        data?: { items: CodCollectionRow[]; summary: CodSummary };
      };
      if (cJson.data) {
        setCollections(cJson.data.items);
        setCodSummary(cJson.data.summary);
      }
    }
    if (bRes.ok) {
      const bJson = (await bRes.json()) as { data?: { items: CodBatchRow[] } };
      if (bJson.data) setBatches(bJson.data.items);
    }
  }

  async function createBatch() {
    if (!selectedIds.length) {
      setError('Vui lòng chọn ít nhất 1 kiện COD đã thu hộ để đối soát.');
      return;
    }
    setBusy(true);
    setNotice(null);
    setError(null);
    try {
      const res = await commerceRaw('/admin/cod/batches', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          collectionIds: selectedIds,
          remittedAmountCents: remittedAmount,
          carrierFeeCents: carrierFee,
          referenceNumber: referenceNumber || undefined,
          notes: notes || undefined,
        }),
      });
      const json = (await res.json()) as {
        data?: { batchNumber?: string; varianceCents?: number };
        error?: { message?: string };
      };
      if (!res.ok) throw new Error(json.error?.message ?? 'Đối soát thất bại.');
      setSelectedIds([]);
      setReferenceNumber('');
      setNotes('');
      setNotice(
        `Đã chốt lô đối soát ${json.data?.batchNumber ?? ''} (chênh lệch ${formatVnd(json.data?.varianceCents ?? 0)}).`,
      );
      await reloadCod();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Lỗi đối soát.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <PageHeader
        title="Tài chính &amp; Đối soát COD"
        description="Phân tách tiền đã thu trực tuyến, ĐVVC đã thu hộ COD, tiền ĐVVC đã chuyển về cửa hàng, phí trừ và chênh lệch."
      />

      <section className="mb-5 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <CircleDollarSign className="size-5 text-accent" />
          <p className="mt-3 text-xs uppercase tracking-wider text-muted-foreground">
            Đã thu về cửa hàng (TT + COD đã về)
          </p>
          <strong className="mt-1 block font-heading text-3xl">
            {formatVnd(Number(finance.summary.netCollectedCents))}
          </strong>
        </div>
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <Truck className="size-5 text-amber-600" />
          <p className="mt-3 text-xs uppercase tracking-wider text-muted-foreground">
            ĐVVC đã thu hộ · Chờ chuyển
          </p>
          <strong className="mt-1 block font-heading text-3xl text-amber-700">
            {formatVnd(codSummary.collectedPendingRemittanceCents)}
          </strong>
        </div>
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            COD đã đối soát về ví cửa hàng
          </p>
          <strong className="mt-4 block font-heading text-3xl text-emerald-700">
            {formatVnd(codSummary.remittedCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            Phí ĐVVC: {formatVnd(codSummary.carrierFeeCents)} · Chênh lệch:{' '}
            {formatVnd(codSummary.varianceCents)}
          </p>
        </div>
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <CheckCircle2 className="size-5 text-emerald-600" />
          <p className="mt-3 text-xs uppercase tracking-wider text-muted-foreground">
            Tỷ lệ khớp thanh toán
          </p>
          <strong className="mt-1 block font-heading text-3xl">
            {matchRate.toFixed(1)}%
          </strong>
        </div>
      </section>

      <Tabs defaultValue="cod">
        <TabsList>
          <TabsTrigger value="cod">
            Đối soát COD ({collectedPending.length} chờ chuyển)
          </TabsTrigger>
          <TabsTrigger value="batches">
            Lịch sử đợt đối soát ({batches.length})
          </TabsTrigger>
          <TabsTrigger value="channels">Tổng hợp theo kênh</TabsTrigger>
        </TabsList>

        <TabsContent value="cod" className="pt-4 space-y-5">
          {notice ? (
            <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-900">
              {notice}
            </div>
          ) : null}
          {error ? (
            <div role="alert" className="rounded-xl border border-destructive/20 bg-destructive/5 px-4 py-3 text-sm text-destructive">
              {error}
            </div>
          ) : null}

          <div className="grid gap-5 lg:grid-cols-[1.3fr_0.9fr]">
            <section className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
              <h2 className="font-heading text-xl font-semibold">
                Danh sách kiện COD
              </h2>
              <div className="mt-4 space-y-2 text-xs">
                {collections.map((c) => {
                  const checkable = c.status === 'collected_by_carrier';
                  const checked = selectedIds.includes(c.id);
                  return (
                    <div
                      key={c.id}
                      className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border p-3"
                    >
                      <div className="flex items-start gap-3">
                        <input
                          type="checkbox"
                          disabled={!checkable}
                          checked={checked}
                          onChange={() => toggleSelection(c.id)}
                          aria-label={`Chọn đối soát ${c.shipmentNumber}`}
                          className="mt-1 size-4"
                        />
                        <div>
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="font-mono font-semibold">
                              {c.shipmentNumber}
                            </span>
                            <Link
                              href={`/admin/don-hang/${c.orderId}`}
                              className="font-mono text-accent hover:underline"
                            >
                              {c.orderNumber}
                            </Link>
                            <StatusBadge status={c.status} />
                          </div>
                          <p className="mt-1 text-muted-foreground">
                            {c.carrier} · {c.email}
                            {c.batchNumber ? ` · Lô ${c.batchNumber}` : ''}
                          </p>
                        </div>
                      </div>
                      <div className="text-right">
                        <p className="font-semibold">
                          Thu hộ: {formatVnd(c.collectedCodCents || c.expectedCodCents)}
                        </p>
                        {c.status === 'reconciled' ? (
                          <p className="text-emerald-700">
                            Đã chuyển: {formatVnd(c.remittedCodCents)} (phí{' '}
                            {formatVnd(c.carrierFeeCents)})
                          </p>
                        ) : null}
                      </div>
                    </div>
                  );
                })}
                {!collections.length ? (
                  <p className="py-8 text-center text-muted-foreground">
                    Chưa có kiện thu hộ COD nào.
                  </p>
                ) : null}
              </div>
            </section>

            <section className="h-fit rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
              <h2 className="font-heading text-xl font-semibold">
                Lập đợt đối soát tiền về
              </h2>
              <p className="mt-1 text-xs text-muted-foreground">
                Chọn các kiện ở trạng thái &ldquo;collected_by_carrier&rdquo; và nhập số
                tiền thực nhận từ ĐVVC.
              </p>
              <div className="mt-4 space-y-3 text-sm">
                <div className="rounded-xl bg-secondary/60 p-3">
                  <div className="flex justify-between text-xs">
                    <span>Số kiện đã chọn</span>
                    <strong>{selectedIds.length} kiện</strong>
                  </div>
                  <div className="mt-1 flex justify-between">
                    <span>Tổng ĐVVC đã thu hộ</span>
                    <strong>{formatVnd(selectedCollectedSum)}</strong>
                  </div>
                </div>
                <div>
                  <Label htmlFor="cod-remit">Số tiền ĐVVC đã chuyển về (đ)</Label>
                  <Input
                    id="cod-remit"
                    type="number"
                    min={0}
                    step={1000}
                    value={remittedAmount}
                    onChange={(e) => setRemittedAmount(Number(e.target.value))}
                    className="mt-1 h-9"
                  />
                </div>
                <div>
                  <Label htmlFor="cod-fee">Phí thu hộ / vận chuyển bị khấu trừ (đ)</Label>
                  <Input
                    id="cod-fee"
                    type="number"
                    min={0}
                    step={1000}
                    value={carrierFee}
                    onChange={(e) => setCarrierFee(Number(e.target.value))}
                    className="mt-1 h-9"
                  />
                </div>
                <div className="flex justify-between text-xs">
                  <span>Chênh lệch đối soát (Thu hộ - Chuyển - Phí):</span>
                  <strong
                    className={
                      selectedCollectedSum - remittedAmount - carrierFee !== 0
                        ? 'text-destructive'
                        : 'text-emerald-700'
                    }
                  >
                    {formatVnd(
                      selectedCollectedSum - remittedAmount - carrierFee,
                    )}
                  </strong>
                </div>
                <div>
                  <Label htmlFor="cod-ref">Mã sao kê / Ủy nhiệm chi</Label>
                  <Input
                    id="cod-ref"
                    value={referenceNumber}
                    onChange={(e) => setReferenceNumber(e.target.value)}
                    placeholder="UNC-GHN-2026"
                    className="mt-1 h-9"
                  />
                </div>
                <div>
                  <Label htmlFor="cod-notes">Ghi chú đối soát</Label>
                  <Input
                    id="cod-notes"
                    value={notes}
                    onChange={(e) => setNotes(e.target.value)}
                    placeholder="Lý do chênh lệch (nếu có)"
                    className="mt-1 h-9"
                  />
                </div>
                <Button
                  type="button"
                  disabled={busy || !selectedIds.length}
                  onClick={() => void createBatch()}
                  className="w-full"
                >
                  {busy ? (
                    <LoaderCircle className="size-4 animate-spin" />
                  ) : null}
                  Xác nhận đối soát &amp; ghi nhận tiền về
                </Button>
              </div>
            </section>
          </div>
        </TabsContent>

        <TabsContent value="batches" className="pt-4">
          <div className="space-y-3 rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
            {batches.map((b) => (
              <div
                key={b.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border p-3 text-sm"
              >
                <div>
                  <span className="font-mono text-xs font-semibold">
                    {b.batchNumber}
                  </span>{' '}
                  · {b.carrier} · <StatusBadge status={b.status} />
                  <p className="mt-1 text-xs text-muted-foreground">
                    Ref: {b.referenceNumber ?? '—'} · Người chốt:{' '}
                    {b.createdByName ?? 'Hệ thống'}
                  </p>
                </div>
                <div className="text-right text-xs">
                  <p>
                    Thu hộ: <strong>{formatVnd(b.collectedTotalCents)}</strong> ·
                    Chuyển: <strong>{formatVnd(b.remittedTotalCents)}</strong>
                  </p>
                  <p className="text-muted-foreground">
                    Phí ĐVVC: {formatVnd(b.carrierFeeCents)} · Chênh lệch:{' '}
                    {formatVnd(b.varianceCents)}
                  </p>
                </div>
              </div>
            ))}
            {!batches.length ? (
              <p className="py-8 text-center text-sm text-muted-foreground">
                Chưa có đợt đối soát COD nào.
              </p>
            ) : null}
          </div>
        </TabsContent>

        <TabsContent value="channels" className="pt-4">
          <section className="rounded-2xl bg-card p-6 shadow-sm">
            <h2 className="font-heading text-2xl font-semibold">
              Tình trạng theo kênh thanh toán
            </h2>
            <div className="mt-6 space-y-6">
              {finance.paymentStatuses.map((channel) => {
                const successRate =
                  channel.status === 'succeeded'
                    ? 100
                    : channel.status === 'failed'
                      ? 0
                      : 50;
                return (
                  <div key={channel.status}>
                    <div className="flex justify-between text-sm">
                      <span className="font-semibold">{channel.status}</span>
                      <span>
                        {formatVnd(Number(channel.amountCents))} · {channel.count}{' '}
                        GD
                      </span>
                    </div>
                    <Progress value={successRate} className="mt-2" />
                  </div>
                );
              })}
              {!finance.paymentStatuses.length ? (
                <p className="text-sm text-muted-foreground">
                  Chưa có giao dịch để đối soát.
                </p>
              ) : null}
            </div>
          </section>
        </TabsContent>
      </Tabs>
    </>
  );
}
