'use client';

import { useState } from 'react';
import Link from 'next/link';
import {
  CheckCircle2,
  ClipboardCheck,
  LoaderCircle,
  PackageCheck,
  Search,
  XCircle,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
  NativeSelect,
  NativeSelectOption,
} from '@/components/ui/native-select';
import { Textarea } from '@/components/ui/textarea';
import { formatVnd } from '@/lib/catalog-data';
import { commerceRaw } from '@/lib/commerce-api-client';

export type ReturnItemLine = {
  id: string;
  orderItemId: string;
  sku: string;
  productName: string;
  variantName: string;
  quantity: number;
  exchangeVariantId: string | null;
  exchangeSku: string | null;
  exchangeVariantLabel: string | null;
  unitNetCents: number;
  lineRefundCents: number;
  inspectionCondition: string;
  restocked: boolean;
  note: string | null;
};

export type ReturnRequestRow = {
  id: string;
  rmaNumber: string;
  orderId: string;
  orderNumber: string;
  email: string;
  type: string;
  reason: string;
  customerNote: string | null;
  status: string;
  feePayer: string;
  returnShippingFeeCents: number;
  refundAmountCents: number;
  inspectionOutcome: string | null;
  inspectionNote: string | null;
  exchangeFulfillmentId: string | null;
  refundId: string | null;
  createdAt: number;
  items: ReturnItemLine[];
};

export function ReturnsWorkbench({
  initialItems,
  warehouses,
}: {
  initialItems: ReturnRequestRow[];
  warehouses: { id: string; code: string; name: string }[];
}) {
  const [items, setItems] = useState(initialItems);
  const [statusFilter, setStatusFilter] = useState('all');
  const [query, setQuery] = useState('');
  const [busyId, setBusyId] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  // Inspection dialog state
  const [inspectTarget, setInspectTarget] = useState<ReturnRequestRow | null>(null);
  const [inspectLines, setInspectLines] = useState<
    Record<string, { condition: string; warehouseId: string; note: string }>
  >({});
  const [inspectNote, setInspectNote] = useState('');
  const [inspectFeePayer, setInspectFeePayer] = useState('store');
  const [inspectFeeCents, setInspectFeeCents] = useState(0);

  async function reload() {
    const res = await commerceRaw('/admin/returns', { cache: 'no-store' });
    const json = (await res.json()) as { data?: { items: ReturnRequestRow[] } };
    if (res.ok && json.data?.items) setItems(json.data.items);
  }

  async function postAction(
    id: string,
    action: string,
    body: Record<string, unknown>,
    successMsg: string,
  ) {
    setBusyId(id);
    setError(null);
    setNotice(null);
    try {
      const res = await commerceRaw(`/admin/returns/${id}/${action}`, {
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

  function openInspect(row: ReturnRequestRow) {
    const defaultWh = warehouses[0]?.id ?? '';
    const map: Record<string, { condition: string; warehouseId: string; note: string }> = {};
    row.items.forEach((line) => {
      map[line.id] = {
        condition: line.inspectionCondition === 'damaged_unsellable' ? 'damaged_unsellable' : 'passed_resellable',
        warehouseId: defaultWh,
        note: line.note ?? '',
      };
    });
    setInspectLines(map);
    setInspectFeePayer(row.feePayer || 'store');
    setInspectFeeCents(row.returnShippingFeeCents || 0);
    setInspectNote('');
    setInspectTarget(row);
  }

  async function submitInspect() {
    if (!inspectTarget) return;
    await postAction(
      inspectTarget.id,
      'inspect',
      {
        feePayer: inspectFeePayer,
        returnShippingFeeCents: inspectFeeCents,
        inspectionNote: inspectNote,
        items: inspectTarget.items.map((l) => ({
          itemId: l.id,
          condition: inspectLines[l.id]?.condition ?? 'passed_resellable',
          restockWarehouseId: inspectLines[l.id]?.warehouseId || undefined,
          note: inspectLines[l.id]?.note || undefined,
        })),
      },
      `Đã hoàn tất kiểm định chất lượng hàng hoàn cho ${inspectTarget.rmaNumber}.`,
    );
    setInspectTarget(null);
  }

  const normalizedQ = query.trim().toLowerCase();
  const visible = items.filter((r) => {
    const sMatch = statusFilter === 'all' || r.status === statusFilter;
    const qMatch =
      !normalizedQ ||
      r.rmaNumber.toLowerCase().includes(normalizedQ) ||
      r.orderNumber.toLowerCase().includes(normalizedQ) ||
      r.email.toLowerCase().includes(normalizedQ);
    return sMatch && qMatch;
  });

  return (
    <>
      <PageHeader
        title="Đổi trả &amp; Kiểm định 30 ngày"
        description="Tiếp nhận yêu cầu đổi size/trả hàng theo dòng, nhận lại hàng, kiểm định chất lượng trước khi nhập lại kho hoặc hoàn tiền."
      />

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

      <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-2">
          {[
            ['all', 'Tất cả'],
            ['requested', 'Chờ duyệt'],
            ['approved', 'Đã duyệt'],
            ['received', 'Đã nhận hàng'],
            ['inspected', 'Đã kiểm định'],
            ['completed', 'Hoàn tất'],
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
            placeholder="Tìm RMA, mã đơn, email..."
            aria-label="Tìm yêu cầu đổi trả"
            className="h-9 pl-9"
          />
        </div>
      </div>

      <div className="space-y-4">
        {visible.map((row) => (
          <article
            key={row.id}
            className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm"
          >
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono text-sm font-semibold">
                    {row.rmaNumber}
                  </span>
                  <Badge variant="outline">
                    {row.type === 'exchange' ? 'Đổi size/mẫu' : 'Trả hoàn tiền'}
                  </Badge>
                  <StatusBadge status={row.status} />
                </div>
                <p className="mt-2 text-sm">
                  Đơn{' '}
                  <Link
                    href={`/admin/don-hang/${row.orderId}`}
                    className="font-mono font-semibold text-accent hover:underline"
                  >
                    {row.orderNumber}
                  </Link>{' '}
                  · {row.email}
                </p>
                <p className="mt-1 text-xs text-muted-foreground">
                  Lý do: {row.reason} · Người chịu phí VC hoàn:{' '}
                  <strong>{row.feePayer}</strong> (
                  {formatVnd(row.returnShippingFeeCents)})
                  {row.type === 'return_refund'
                    ? ` · Dự kiến hoàn: ${formatVnd(row.refundAmountCents)}`
                    : ''}
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                {row.status === 'requested' ? (
                  <>
                    <Button
                      size="sm"
                      disabled={busyId === row.id}
                      onClick={() =>
                        void postAction(
                          row.id,
                          'approve',
                          {},
                          `Đã duyệt yêu cầu ${row.rmaNumber}.`,
                        )
                      }
                    >
                      <CheckCircle2 className="size-3.5" /> Duyệt yêu cầu
                    </Button>
                    <Button
                      size="sm"
                      variant="destructive"
                      disabled={busyId === row.id}
                      onClick={() =>
                        void postAction(
                          row.id,
                          'reject',
                          { reason: 'Không đạt điều kiện đổi trả của cửa hàng' },
                          `Đã từ chối ${row.rmaNumber}.`,
                        )
                      }
                    >
                      <XCircle className="size-3.5" /> Từ chối
                    </Button>
                  </>
                ) : null}
                {row.status === 'approved' ? (
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={busyId === row.id}
                    onClick={() =>
                      void postAction(
                        row.id,
                        'receive',
                        { note: 'Kho đã tiếp nhận kiện hàng hoàn trả' },
                        `Đã xác nhận kho nhận hàng hoàn cho ${row.rmaNumber}.`,
                      )
                    }
                  >
                    <PackageCheck className="size-3.5" /> Xác nhận nhận lại hàng
                  </Button>
                ) : null}
                {['approved', 'received'].includes(row.status) ? (
                  <Button
                    size="sm"
                    disabled={busyId === row.id}
                    onClick={() => openInspect(row)}
                  >
                    <ClipboardCheck className="size-3.5" /> Kiểm định chất lượng
                  </Button>
                ) : null}
                {row.status === 'inspected' ? (
                  <Button
                    size="sm"
                    disabled={busyId === row.id}
                    onClick={() =>
                      void postAction(
                        row.id,
                        'complete',
                        {},
                        row.type === 'exchange'
                          ? `Đã hoàn tất đổi size và tạo phiếu giao thay thế cho ${row.rmaNumber}.`
                          : `Đã hoàn tất trả hàng và tạo yêu cầu hoàn tiền cho ${row.rmaNumber}.`,
                      )
                    }
                  >
                    {busyId === row.id ? (
                      <LoaderCircle className="size-3.5 animate-spin" />
                    ) : (
                      <CheckCircle2 className="size-3.5" />
                    )}
                    {row.type === 'exchange'
                      ? 'Hoàn tất & tạo đơn giao đổi'
                      : 'Hoàn tất & tạo lệnh hoàn tiền'}
                  </Button>
                ) : null}
              </div>
            </div>

            <div className="mt-4 divide-y divide-border rounded-xl border border-border bg-background px-4 py-2 text-xs">
              {row.items.map((line) => (
                <div
                  key={line.id}
                  className="flex flex-wrap items-center justify-between gap-2 py-2"
                >
                  <div>
                    <span className="font-semibold">
                      {line.productName} ({line.sku} · {line.variantName})
                    </span>{' '}
                    × {line.quantity}
                    {line.exchangeSku ? (
                      <span className="ml-2 text-accent">
                        → Đổi sang {line.exchangeSku} ({line.exchangeVariantLabel})
                      </span>
                    ) : null}
                  </div>
                  <div className="flex items-center gap-2">
                    <Badge variant="outline">{line.inspectionCondition}</Badge>
                    {line.restocked ? (
                      <Badge className="bg-emerald-50 text-emerald-700">
                        Đã nhập lại kho bán
                      </Badge>
                    ) : null}
                  </div>
                </div>
              ))}
            </div>
          </article>
        ))}
        {!visible.length ? (
          <div className="rounded-2xl border border-dashed border-border p-12 text-center text-sm text-muted-foreground">
            Chưa có yêu cầu đổi trả nào phù hợp bộ lọc.
          </div>
        ) : null}
      </div>

      {/* INSPECTION DIALOG */}
      <Dialog
        open={Boolean(inspectTarget)}
        onOpenChange={(next) => !next && setInspectTarget(null)}
      >
        <DialogContent className="sm:max-w-2xl">
          {inspectTarget ? (
            <>
              <DialogHeader>
                <DialogTitle className="font-heading text-2xl">
                  Kiểm định hàng hoàn · {inspectTarget.rmaNumber}
                </DialogTitle>
                <DialogDescription>
                  Hàng đạt chất lượng mới được tự động cộng lại vào tồn kho
                  bán. Hàng hư hỏng/lỗi sẽ giữ ngoài kho bán.
                </DialogDescription>
              </DialogHeader>
              <div className="space-y-4 py-3">
                {inspectTarget.items.map((line) => (
                  <div
                    key={line.id}
                    className="space-y-2 rounded-xl border border-border p-3 text-xs"
                  >
                    <p className="font-semibold text-sm">
                      {line.productName} ({line.sku}) · SL {line.quantity}
                    </p>
                    <div className="grid gap-3 sm:grid-cols-2">
                      <div>
                        <Label htmlFor={`cond-${line.id}`}>
                          Kết quả kiểm định
                        </Label>
                        <NativeSelect
                          id={`cond-${line.id}`}
                          value={inspectLines[line.id]?.condition ?? 'passed_resellable'}
                          onChange={(e) =>
                            setInspectLines((prev) => ({
                              ...prev,
                              [line.id]: {
                                ...prev[line.id]!,
                                condition: e.target.value,
                              },
                            }))
                          }
                          className="mt-1 w-full"
                        >
                          <NativeSelectOption value="passed_resellable">
                            Đạt chất lượng · Nhập lại kho bán
                          </NativeSelectOption>
                          <NativeSelectOption value="damaged_unsellable">
                            Hỏng / Lỗi · Không bán lại
                          </NativeSelectOption>
                        </NativeSelect>
                      </div>
                      {inspectLines[line.id]?.condition !== 'damaged_unsellable' ? (
                        <div>
                          <Label htmlFor={`wh-${line.id}`}>Kho nhập lại</Label>
                          <NativeSelect
                            id={`wh-${line.id}`}
                            value={inspectLines[line.id]?.warehouseId ?? ''}
                            onChange={(e) =>
                              setInspectLines((prev) => ({
                                ...prev,
                                [line.id]: {
                                  ...prev[line.id]!,
                                  warehouseId: e.target.value,
                                },
                              }))
                            }
                            className="mt-1 w-full"
                          >
                            {warehouses.map((w) => (
                              <NativeSelectOption key={w.id} value={w.id}>
                                {w.code} · {w.name}
                              </NativeSelectOption>
                            ))}
                          </NativeSelect>
                        </div>
                      ) : null}
                    </div>
                  </div>
                ))}
                <div className="grid gap-3 sm:grid-cols-2">
                  <div>
                    <Label htmlFor="ins-payer">Bên chịu phí VC hoàn</Label>
                    <NativeSelect
                      id="ins-payer"
                      value={inspectFeePayer}
                      onChange={(e) => setInspectFeePayer(e.target.value)}
                      className="mt-1 w-full"
                    >
                      <NativeSelectOption value="store">
                        Cửa hàng chịu phí (0đ khấu trừ)
                      </NativeSelectOption>
                      <NativeSelectOption value="customer">
                        Khách hàng chịu phí hoàn
                      </NativeSelectOption>
                      <NativeSelectOption value="carrier">
                        Đối tác vận chuyển
                      </NativeSelectOption>
                    </NativeSelect>
                  </div>
                  <div>
                    <Label htmlFor="ins-fee">Phí vận chuyển hoàn (đ)</Label>
                    <Input
                      id="ins-fee"
                      type="number"
                      min={0}
                      step={1000}
                      value={inspectFeeCents}
                      onChange={(e) =>
                        setInspectFeeCents(Number(e.target.value))
                      }
                      className="mt-1 h-9"
                    />
                  </div>
                </div>
                <div>
                  <Label htmlFor="ins-note">Biên bản kiểm định</Label>
                  <Textarea
                    id="ins-note"
                    value={inspectNote}
                    onChange={(e) => setInspectNote(e.target.value)}
                    placeholder="Còn nguyên tem mác, không vết bẩn..."
                    className="mt-1"
                  />
                </div>
              </div>
              <DialogFooter>
                <Button
                  type="button"
                  variant="outline"
                  onClick={() => setInspectTarget(null)}
                >
                  Đóng
                </Button>
                <Button type="button" onClick={() => void submitInspect()}>
                  Xác nhận kiểm định
                </Button>
              </DialogFooter>
            </>
          ) : null}
        </DialogContent>
      </Dialog>
    </>
  );
}
