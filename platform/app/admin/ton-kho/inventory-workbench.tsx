'use client';

import { type SyntheticEvent, useMemo, useState } from 'react';
import Link from 'next/link';
import {
  AlertTriangle,
  ArrowDownUp,
  Boxes,
  CheckCircle2,
  ClipboardCheck,
  Clock3,
  Download,
  LoaderCircle,
  PackageCheck,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
  Trash2,
  Truck,
  Warehouse,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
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
import { Progress } from '@/components/ui/progress';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Textarea } from '@/components/ui/textarea';
import { commerceRaw } from '@/lib/commerce-api-client';
import {
  inventoryTypeLabel,
  type InventoryDashboard,
  type InventoryOperationDetail,
  type InventoryShortageRow,
} from '@/lib/inventory-contract';

type SingleOperationType = 'stocktake' | 'adjustment';

type MultiLineDraft = {
  key: string;
  variantId: string;
  quantity: number;
  unitCostThousand: number;
};

type ReceiveDraftLine = {
  operationItemId: string;
  sku: string;
  productName: string;
  color: string;
  size: string;
  dispatchedQty: number;
  receivedQuantity: number;
  damagedQuantity: number;
  lostQuantity: number;
  discrepancyReason: string;
};

function formString(form: FormData, name: string) {
  const value = form.get(name);
  return typeof value === 'string' ? value : '';
}

function formatNumber(value: number) {
  return new Intl.NumberFormat('vi-VN').format(value);
}

function formatDate(value: number | null) {
  if (!value) return '—';
  return new Intl.DateTimeFormat('vi-VN', {
    dateStyle: 'short',
    timeStyle: 'short',
  }).format(new Date(value));
}

function movementLabel(type: string) {
  const labels: Record<string, string> = {
    receipt: 'Nhập kho',
    transfer_in: 'Nhập chuyển kho',
    transfer_out: 'Xuất chuyển kho',
    transfer_damage: 'Hỏng vận chuyển',
    transfer_loss: 'Thất lạc vận chuyển',
    reallocate_out: 'Chuyển giữ chỗ đi',
    reallocate_in: 'Nhận giữ chỗ về',
    stocktake: 'Kiểm kê',
    manual_adjustment: 'Điều chỉnh',
    reservation: 'Giữ tồn',
    release: 'Nhả tồn',
    sale: 'Xuất bán',
  };
  return labels[type] ?? type;
}

export function InventoryWorkbench({
  initialData,
  initialShortages,
  canAdjust,
}: {
  initialData: InventoryDashboard;
  initialShortages: InventoryShortageRow[];
  canAdjust: boolean;
}) {
  const [data, setData] = useState(initialData);
  const [shortages, setShortages] = useState(initialShortages);
  const [query, setQuery] = useState('');
  const [warehouseId, setWarehouseId] = useState('all');
  const [stockState, setStockState] = useState('all');

  const [singleOp, setSingleOp] = useState<SingleOperationType | null>(null);
  const [selectedItemId, setSelectedItemId] = useState(
    initialData.items[0]?.id ?? '',
  );

  // Multi-item receipt modal state
  const [receiptOpen, setReceiptOpen] = useState(false);
  const [receiptWarehouseId, setReceiptWarehouseId] = useState(
    initialData.warehouses[0]?.id ?? '',
  );
  const [receiptLines, setReceiptLines] = useState<MultiLineDraft[]>([
    {
      key: 'line-1',
      variantId: initialData.variants[0]?.id ?? '',
      quantity: 10,
      unitCostThousand: 0,
    },
  ]);

  // Multi-item 2-step transfer modal state
  const [transferOpen, setTransferOpen] = useState(false);
  const [transferSourceWh, setTransferSourceWh] = useState(
    initialData.warehouses[0]?.id ?? '',
  );
  const [transferDestWh, setTransferDestWh] = useState(
    initialData.warehouses[1]?.id ?? '',
  );
  const [transferLines, setTransferLines] = useState<MultiLineDraft[]>([]);

  // Receive transfer modal state
  const [receiveTarget, setReceiveTarget] =
    useState<InventoryOperationDetail | null>(null);
  const [receiveLines, setReceiveLines] = useState<ReceiveDraftLine[]>([]);
  const [receiveNotes, setReceiveNotes] = useState('');

  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<{
    tone: 'success' | 'error';
    title: string;
    message: string;
  } | null>(null);

  const filteredItems = useMemo(() => {
    const normalized = query.trim().toLocaleLowerCase('vi');
    return data.items.filter((item) => {
      if (warehouseId !== 'all' && item.warehouseId !== warehouseId) {
        return false;
      }
      if (
        normalized &&
        !`${item.sku} ${item.product} ${item.color} ${item.size}`
          .toLocaleLowerCase('vi')
          .includes(normalized)
      ) {
        return false;
      }
      if (stockState === 'shortage' && item.onHand >= item.reserved) {
        return false;
      }
      if (stockState === 'out' && item.available > 0) return false;
      if (stockState === 'low' && item.available > item.reorderPoint) {
        return false;
      }
      if (stockState === 'healthy' && item.available <= item.reorderPoint) {
        return false;
      }
      return true;
    });
  }, [data.items, query, stockState, warehouseId]);

  const sourceTransferCandidates = useMemo(
    () =>
      data.items.filter(
        (item) => item.warehouseId === transferSourceWh && item.available > 0,
      ),
    [data.items, transferSourceWh],
  );

  const selectedItem = data.items.find((item) => item.id === selectedItemId);

  async function reloadAll(toast?: { title: string; message: string }) {
    const [invRes, shRes] = await Promise.all([
      commerceRaw('/admin/inventory', { cache: 'no-store' }),
      commerceRaw('/admin/inventory/shortages', { cache: 'no-store' }),
    ]);
    const invPayload = (await invRes.json()) as {
      data?: InventoryDashboard;
      error?: { message?: string } | null;
    };
    if (!invRes.ok || !invPayload.data) {
      throw new Error(
        invPayload.error?.message ?? 'Không thể tải dữ liệu tồn kho.',
      );
    }
    setData(invPayload.data);
    if (shRes.ok) {
      const shPayload = (await shRes.json()) as {
        data?: { items: InventoryShortageRow[] };
      };
      if (shPayload.data?.items) setShortages(shPayload.data.items);
    }
    if (toast) {
      setNotice({ tone: 'success', ...toast });
    }
  }

  async function refresh() {
    setBusy(true);
    try {
      await reloadAll({
        title: 'Đã đồng bộ',
        message: 'Số liệu tồn kho, phiếu đi đường và cảnh báo thiếu hàng đã được cập nhật.',
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Chưa thể đồng bộ',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function releaseExpiredReservations() {
    setBusy(true);
    try {
      const response = await commerceRaw(
        '/admin/inventory/reservations/release-expired',
        { method: 'POST' },
      );
      const payload = (await response.json()) as {
        data?: { released?: number; ordersCancelled?: number };
        error?: { message?: string } | null;
      };
      if (!response.ok) {
        throw new Error(
          payload.error?.message ?? 'Chưa thể nhả giữ tồn quá hạn.',
        );
      }
      await reloadAll({
        title: 'Đã xử lý giữ tồn quá hạn',
        message: `Đã nhả ${payload.data?.released ?? 0} giữ chỗ và hủy ${payload.data?.ordersCancelled ?? 0} đơn quá hạn.`,
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Chưa thể xử lý giữ tồn',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  function openSingleOp(type: SingleOperationType, itemId: string) {
    setSelectedItemId(itemId);
    setNotice(null);
    setSingleOp(type);
  }

  function openTransferModal(presetItemId?: string) {
    setNotice(null);
    const item = presetItemId
      ? data.items.find((i) => i.id === presetItemId)
      : data.items.find((i) => i.available > 0) ?? data.items[0];
    const srcWh = item?.warehouseId ?? data.warehouses[0]?.id ?? '';
    const dstWh =
      data.warehouses.find((w) => w.id !== srcWh)?.id ?? srcWh;
    setTransferSourceWh(srcWh);
    setTransferDestWh(dstWh);
    setTransferLines(
      item
        ? [
            {
              key: `trf-${Date.now()}`,
              variantId: item.variantId,
              quantity: Math.min(1, Math.max(1, item.available)),
              unitCostThousand: 0,
            },
          ]
        : [],
    );
    setTransferOpen(true);
  }

  async function submitSingleOp(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!singleOp) return;
    const form = new FormData(event.currentTarget);
    const itemId = formString(form, 'inventoryItemId');
    const quantity = Number(form.get('quantity'));
    const body =
      singleOp === 'stocktake'
        ? {
            inventoryItemId: itemId,
            actualQuantity: quantity,
            referenceNumber: formString(form, 'referenceNumber'),
            reason: formString(form, 'reason'),
            notes: formString(form, 'notes'),
            idempotencyKey: crypto.randomUUID(),
          }
        : {
            inventoryItemId: itemId,
            quantityDelta: quantity,
            referenceNumber: formString(form, 'referenceNumber'),
            reason: formString(form, 'reason'),
            notes: formString(form, 'notes'),
            idempotencyKey: crypto.randomUUID(),
          };
    const endpoint =
      singleOp === 'stocktake'
        ? '/admin/inventory/counts'
        : '/admin/inventory/adjust';

    setBusy(true);
    try {
      const response = await commerceRaw(endpoint, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(body),
      });
      const payload = (await response.json()) as {
        data?: { operationNumber?: string; shortageDetected?: boolean };
        error?: { message?: string } | null;
      };
      if (!response.ok) {
        throw new Error(
          payload.error?.message ?? 'Không thể ghi nhận phiếu kiểm kê/điều chỉnh.',
        );
      }
      setSingleOp(null);
      await reloadAll({
        title: payload.data?.shortageDetected
          ? 'Đã ghi nhận thiếu hàng thực tế!'
          : 'Đã ghi nhận phiếu kho',
        message: payload.data?.shortageDetected
          ? `${payload.data.operationNumber}: Số thực tế thấp hơn lượng đang giữ. Vui lòng xử lý các đơn bị ảnh hưởng ở tab Thiếu hàng.`
          : `${payload.data?.operationNumber ?? 'Phiếu'} đã được lưu.`,
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Thao tác thất bại',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function submitMultiReceipt(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const validLines = receiptLines.filter((l) => l.variantId && l.quantity > 0);
    if (!validLines.length) {
      setNotice({
        tone: 'error',
        title: 'Thiếu mặt hàng',
        message: 'Phiếu nhập cần ít nhất 1 biến thể với số lượng > 0.',
      });
      return;
    }
    const form = new FormData(event.currentTarget);
    setBusy(true);
    try {
      const response = await commerceRaw('/admin/inventory/receipts', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          warehouseId: receiptWarehouseId,
          referenceNumber: formString(form, 'referenceNumber'),
          reason: formString(form, 'reason'),
          notes: formString(form, 'notes'),
          idempotencyKey: crypto.randomUUID(),
          items: validLines.map((l) => ({
            variantId: l.variantId,
            quantity: Number(l.quantity),
            unitCostCents: Math.round(Number(l.unitCostThousand || 0) * 1000),
          })),
        }),
      });
      const payload = (await response.json()) as {
        data?: { operationNumber?: string };
        error?: { message?: string } | null;
      };
      if (!response.ok) {
        throw new Error(payload.error?.message ?? 'Không thể tạo phiếu nhập.');
      }
      setReceiptOpen(false);
      await reloadAll({
        title: 'Đã nhập kho thành công',
        message: `Phiếu ${payload.data?.operationNumber ?? ''} (${validLines.length} dòng hàng) đã cộng tồn.`,
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Nhập kho thất bại',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function submitMultiTransfer(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const validLines = transferLines.filter((l) => l.variantId && l.quantity > 0);
    if (!validLines.length) {
      setNotice({
        tone: 'error',
        title: 'Thiếu mặt hàng',
        message: 'Phiếu điều chuyển cần ít nhất 1 biến thể với số lượng > 0.',
      });
      return;
    }
    const form = new FormData(event.currentTarget);
    setBusy(true);
    try {
      const response = await commerceRaw('/admin/inventory/transfers', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          sourceWarehouseId: transferSourceWh,
          destinationWarehouseId: transferDestWh,
          referenceNumber: formString(form, 'referenceNumber'),
          reason: formString(form, 'reason'),
          notes: formString(form, 'notes'),
          idempotencyKey: crypto.randomUUID(),
          items: validLines.map((l) => ({
            variantId: l.variantId,
            quantity: Number(l.quantity),
          })),
        }),
      });
      const payload = (await response.json()) as {
        data?: { operationNumber?: string };
        error?: { message?: string } | null;
      };
      if (!response.ok) {
        throw new Error(
          payload.error?.message ?? 'Không thể xuất phiếu điều chuyển.',
        );
      }
      setTransferOpen(false);
      await reloadAll({
        title: 'Đã xuất phiếu điều chuyển (Đang trên đường)',
        message: `${payload.data?.operationNumber ?? ''} đã trừ kho nguồn và ghi nhận hàng đang chuyển tới kho đích.`,
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Xuất điều chuyển thất bại',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function openReceiveTransfer(operationId: string) {
    setBusy(true);
    try {
      const response = await commerceRaw(
        `/admin/inventory/operations/${operationId}`,
        { cache: 'no-store' },
      );
      const payload = (await response.json()) as {
        data?: InventoryOperationDetail;
        error?: { message?: string } | null;
      };
      if (!response.ok || !payload.data) {
        throw new Error(
          payload.error?.message ?? 'Không thể tải chi tiết phiếu chuyển.',
        );
      }
      setReceiveTarget(payload.data);
      setReceiveNotes('');
      setReceiveLines(
        payload.data.items.map((item) => ({
          operationItemId: item.id,
          sku: item.sku,
          productName: item.productName,
          color: item.color,
          size: item.size,
          dispatchedQty: item.quantity,
          receivedQuantity: item.quantity,
          damagedQuantity: 0,
          lostQuantity: 0,
          discrepancyReason: '',
        })),
      );
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Không tải được phiếu chuyển',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function submitReceiveTransfer(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!receiveTarget) return;
    setBusy(true);
    try {
      const response = await commerceRaw(
        `/admin/inventory/transfers/${receiveTarget.id}/receive`,
        {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            notes: receiveNotes,
            items: receiveLines.map((l) => ({
              operationItemId: l.operationItemId,
              receivedQuantity: Number(l.receivedQuantity),
              damagedQuantity: Number(l.damagedQuantity),
              lostQuantity: Number(l.lostQuantity),
              discrepancyReason: l.discrepancyReason || undefined,
            })),
          }),
        },
      );
      const payload = (await response.json()) as {
        data?: { operationNumber?: string; status?: string };
        error?: { message?: string } | null;
      };
      if (!response.ok) {
        throw new Error(
          payload.error?.message ?? 'Không thể xác nhận nhận hàng.',
        );
      }
      setReceiveTarget(null);
      await reloadAll({
        title: 'Đã xác nhận tiếp nhận tại kho đích',
        message: `Phiếu ${payload.data?.operationNumber ?? ''} hoàn tất (${payload.data?.status ?? 'received'}).`,
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Xác nhận tiếp nhận thất bại',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  async function resolveShortageOrder(
    shortageId: string,
    orderId: string | null,
    action: 'reallocate_warehouse' | 'notify_customer_delay' | 'cancel_and_notify' | 'close_resolved',
    note: string,
  ) {
    setBusy(true);
    try {
      const response = await commerceRaw(
        `/admin/inventory/shortages/${shortageId}/resolve`,
        {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ orderId, action, note }),
        },
      );
      const payload = (await response.json()) as {
        error?: { message?: string } | null;
      };
      if (!response.ok) {
        throw new Error(
          payload.error?.message ?? 'Không thể xử lý thiếu hàng cho đơn này.',
        );
      }
      await reloadAll({
        title: 'Đã cập nhật xử lý thiếu hàng',
        message: 'Hành động xử lý và thông báo liên quan đã được ghi nhận.',
      });
    } catch (error) {
      setNotice({
        tone: 'error',
        title: 'Xử lý thiếu hàng thất bại',
        message: error instanceof Error ? error.message : 'Vui lòng thử lại.',
      });
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <PageHeader
        title="Tồn kho đa kho"
        description="On-hand, giữ cho đơn, hàng đang vận chuyển giữa kho, thiếu hàng kiểm kê và nhập/chuyển nhiều dòng."
        action={
          <div className="flex flex-wrap gap-2">
            <Button
              nativeButton={false}
              variant="outline"
              render={<Link href="/api/commerce/admin/inventory/export" />}
            >
              <Download /> Xuất CSV
            </Button>
            <Button
              variant="outline"
              onClick={() => void refresh()}
              disabled={busy}
            >
              <RefreshCw className={busy ? 'animate-spin' : ''} /> Làm mới
            </Button>
            <Button
              variant="outline"
              onClick={() => void releaseExpiredReservations()}
              disabled={busy}
            >
              <Clock3 /> Nhả giữ quá hạn
            </Button>
            <Button variant="outline" onClick={() => openTransferModal()}>
              <Truck /> Chuyển kho (2 bước)
            </Button>
            <Button onClick={() => setReceiptOpen(true)}>
              <PackageCheck /> Nhập kho nhiều dòng
            </Button>
          </div>
        }
      />

      {notice ? (
        <Alert
          variant={notice.tone === 'error' ? 'destructive' : 'default'}
          className="mb-5 bg-card"
        >
          {notice.tone === 'success' ? <ShieldCheck /> : <AlertTriangle />}
          <AlertTitle>{notice.title}</AlertTitle>
          <AlertDescription>{notice.message}</AlertDescription>
        </Alert>
      ) : null}

      <section className="grid gap-4 sm:grid-cols-2 xl:grid-cols-6">
        {[
          {
            Icon: Warehouse,
            label: 'Kho hoạt động',
            value: data.summary.warehouseCount,
            tone: 'text-accent',
          },
          {
            Icon: Boxes,
            label: 'Tồn khả dụng',
            value: data.summary.totalAvailable,
            tone: 'text-primary',
          },
          {
            Icon: ShieldCheck,
            label: 'ATP sau safety',
            value: data.summary.totalAtp,
            tone: 'text-emerald-700',
          },
          {
            Icon: Truck,
            label: 'Đang chuyển giữa kho',
            value: data.summary.totalInTransit ?? 0,
            tone: 'text-indigo-700',
          },
          {
            Icon: AlertTriangle,
            label: 'Thiếu hàng chưa xử lý',
            value: data.summary.openShortagesCount ?? 0,
            tone:
              (data.summary.openShortagesCount ?? 0) > 0
                ? 'text-destructive'
                : 'text-amber-700',
          },
          {
            Icon: PackageCheck,
            label: 'Đang giữ cho đơn',
            value: data.summary.totalReserved,
            tone: 'text-sky-700',
          },
        ].map(({ Icon, label, value, tone }) => (
          <div
            key={label}
            className="rounded-2xl border border-border/60 bg-card p-5 shadow-sm"
          >
            <Icon className={`size-5 ${tone}`} />
            <p className="mt-4 text-xs font-medium uppercase tracking-[0.12em] text-muted-foreground">
              {label}
            </p>
            <strong className="mt-1 block font-heading text-3xl">
              {formatNumber(Number(value))}
            </strong>
          </div>
        ))}
      </section>

      <section className="mt-5 rounded-2xl border border-border/60 bg-card p-5 shadow-sm">
        <Tabs defaultValue="stock">
          <TabsList>
            <TabsTrigger value="stock">
              <Boxes /> Tồn kho ({data.items.length})
            </TabsTrigger>
            <TabsTrigger value="operations">
              <ClipboardCheck /> Chứng từ nhập / chuyển (
              {data.summary.inTransitTransfersCount ?? 0} đang đi)
            </TabsTrigger>
            <TabsTrigger value="shortages">
              <AlertTriangle /> Thiếu hàng kiểm kê (
              {shortages.filter((s) => s.status === 'open').length})
            </TabsTrigger>
            <TabsTrigger value="movements">
              <ArrowDownUp /> Sổ cái biến động
            </TabsTrigger>
          </TabsList>

          {/* STOCK TABLE */}
          <TabsContent value="stock" className="pt-4">
            <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
              <div className="relative min-w-0 flex-1 lg:max-w-md">
                <Search className="absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
                <Input
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                  placeholder="Tìm SKU, sản phẩm, màu hoặc kích cỡ…"
                  className="h-10 pl-9"
                  aria-label="Tìm trong tồn kho"
                />
              </div>
              <div className="flex flex-wrap gap-2">
                <NativeSelect
                  value={warehouseId}
                  onChange={(event) => setWarehouseId(event.target.value)}
                  className="min-w-44"
                  aria-label="Lọc theo kho"
                >
                  <NativeSelectOption value="all">
                    Tất cả kho
                  </NativeSelectOption>
                  {data.warehouses.map((warehouse) => (
                    <NativeSelectOption key={warehouse.id} value={warehouse.id}>
                      {warehouse.code} · {warehouse.name}
                    </NativeSelectOption>
                  ))}
                </NativeSelect>
                <NativeSelect
                  value={stockState}
                  onChange={(event) => setStockState(event.target.value)}
                  className="min-w-44"
                  aria-label="Lọc theo trạng thái tồn"
                >
                  <NativeSelectOption value="all">
                    Mọi trạng thái
                  </NativeSelectOption>
                  <NativeSelectOption value="shortage">
                    Thiếu so với giữ chỗ
                  </NativeSelectOption>
                  <NativeSelectOption value="low">Cần bổ sung</NativeSelectOption>
                  <NativeSelectOption value="out">Hết hàng</NativeSelectOption>
                  <NativeSelectOption value="healthy">An toàn</NativeSelectOption>
                </NativeSelect>
              </div>
            </div>

            <div className="mt-4 overflow-x-auto">
              <table className="w-full min-w-[1140px] text-left text-sm">
                <thead className="bg-secondary/70 text-xs text-muted-foreground">
                  <tr>
                    <th className="rounded-l-xl px-4 py-3">SKU / Sản phẩm</th>
                    <th className="px-4 py-3">Kho</th>
                    <th className="px-4 py-3 text-right">On hand</th>
                    <th className="px-4 py-3 text-right">Reserved</th>
                    <th className="px-4 py-3 text-right">Đi đường</th>
                    <th className="px-4 py-3 text-right">Safety</th>
                    <th className="px-4 py-3 text-right">ATP</th>
                    <th className="px-4 py-3">Mức tồn</th>
                    <th className="rounded-r-xl px-4 py-3 text-right">
                      Thao tác
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {filteredItems.map((item) => {
                    const deficit = item.onHand < item.reserved;
                    const low = item.available <= item.reorderPoint;
                    const out = item.available <= 0;
                    return (
                      <tr
                        key={item.id}
                        className="border-b border-border last:border-0"
                      >
                        <td className="px-4 py-4">
                          <p className="font-semibold">{item.product}</p>
                          <p className="mt-1 font-mono text-xs text-muted-foreground">
                            {item.sku} · {item.color} / {item.size}
                          </p>
                        </td>
                        <td className="px-4 py-4">
                          <Badge variant="outline">{item.warehouseCode}</Badge>
                        </td>
                        <td
                          className={`px-4 py-4 text-right font-medium ${deficit ? 'text-destructive' : ''}`}
                        >
                          {item.onHand}
                        </td>
                        <td className="px-4 py-4 text-right">
                          {item.reserved}
                        </td>
                        <td className="px-4 py-4 text-right text-indigo-700">
                          {item.inTransit}
                        </td>
                        <td className="px-4 py-4 text-right">
                          {item.safetyStock}
                        </td>
                        <td
                          className={`px-4 py-4 text-right font-semibold ${low ? 'text-amber-700' : ''}`}
                        >
                          {item.atp}
                        </td>
                        <td className="w-48 px-4 py-4">
                          <div className="flex items-center gap-2">
                            <Progress
                              value={Math.min(
                                100,
                                Math.max(
                                  0,
                                  (item.available /
                                    Math.max(item.reorderPoint * 3, 1)) *
                                    100,
                                ),
                              )}
                            />
                            <Badge
                              variant={
                                deficit || out
                                  ? 'destructive'
                                  : low
                                    ? 'secondary'
                                    : 'outline'
                              }
                            >
                              {deficit
                                ? `Thiếu ${item.reserved - item.onHand}`
                                : out
                                  ? 'Hết hàng'
                                  : low
                                    ? 'Sắp hết'
                                    : 'An toàn'}
                            </Badge>
                          </div>
                          <span className="mt-1 block text-[10px] text-muted-foreground">
                            Reorder: {item.reorderPoint} · v{item.version}
                          </span>
                        </td>
                        <td className="px-4 py-4">
                          <div className="flex justify-end gap-1">
                            <Button
                              size="sm"
                              variant="ghost"
                              onClick={() => openTransferModal(item.id)}
                            >
                              Chuyển
                            </Button>
                            <Button
                              size="sm"
                              variant="ghost"
                              onClick={() => openSingleOp('stocktake', item.id)}
                            >
                              Kiểm kê
                            </Button>
                            {canAdjust ? (
                              <Button
                                size="sm"
                                variant="ghost"
                                onClick={() =>
                                  openSingleOp('adjustment', item.id)
                                }
                              >
                                Điều chỉnh
                              </Button>
                            ) : null}
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                  {!filteredItems.length ? (
                    <tr>
                      <td
                        colSpan={9}
                        className="px-4 py-12 text-center text-muted-foreground"
                      >
                        Không có SKU phù hợp với bộ lọc hiện tại.
                      </td>
                    </tr>
                  ) : null}
                </tbody>
              </table>
            </div>
            <p className="mt-4 text-xs text-muted-foreground">
              Hiển thị {filteredItems.length}/{data.items.length} dòng tồn. ATP
              = max(0, on-hand − reserved − safety stock).
            </p>
          </TabsContent>

          {/* OPERATIONS */}
          <TabsContent value="operations" className="pt-4">
            <div className="overflow-x-auto">
              <table className="w-full min-w-[920px] text-left text-sm">
                <thead className="text-xs text-muted-foreground">
                  <tr className="border-b border-border">
                    <th className="px-3 py-3">Mã phiếu</th>
                    <th className="px-3 py-3">Nghiệp vụ</th>
                    <th className="px-3 py-3">Trạng thái</th>
                    <th className="px-3 py-3">Luồng kho</th>
                    <th className="px-3 py-3">Lý do</th>
                    <th className="px-3 py-3 text-right">Số dòng / SL</th>
                    <th className="px-3 py-3">Thời gian</th>
                    <th className="px-3 py-3 text-right">Thao tác</th>
                  </tr>
                </thead>
                <tbody>
                  {data.operations.map((op) => (
                    <tr
                      key={op.id}
                      className="border-b border-border last:border-0"
                    >
                      <td className="px-3 py-3 font-mono text-xs font-semibold">
                        {op.operationNumber}
                      </td>
                      <td className="px-3 py-3">
                        <Badge variant="secondary">
                          {inventoryTypeLabel(op.type)}
                        </Badge>
                      </td>
                      <td className="px-3 py-3">
                        <StatusBadge status={op.status} />
                      </td>
                      <td className="px-3 py-3 text-muted-foreground">
                        {op.sourceWarehouse ?? 'Nhà cung cấp'} →{' '}
                        {op.destinationWarehouse ?? 'Nội bộ'}
                      </td>
                      <td className="max-w-64 truncate px-3 py-3">
                        {op.reason}
                      </td>
                      <td className="px-3 py-3 text-right">
                        {op.itemCount} dòng ({formatNumber(op.totalQuantity)})
                      </td>
                      <td className="px-3 py-3 text-muted-foreground">
                        {formatDate(
                          op.receivedAt ?? op.postedAt ?? op.dispatchedAt ?? op.createdAt,
                        )}
                      </td>
                      <td className="px-3 py-3 text-right">
                        {op.type === 'transfer' && op.status === 'in_transit' ? (
                          <Button
                            size="sm"
                            variant="outline"
                            disabled={busy}
                            onClick={() => void openReceiveTransfer(op.id)}
                          >
                            <CheckCircle2 className="size-3.5" /> Xác nhận nhận
                            hàng
                          </Button>
                        ) : (
                          <span className="text-xs text-muted-foreground">
                            —
                          </span>
                        )}
                      </td>
                    </tr>
                  ))}
                  {!data.operations.length ? (
                    <tr>
                      <td
                        colSpan={8}
                        className="py-10 text-center text-muted-foreground"
                      >
                        Chưa có chứng từ kho.
                      </td>
                    </tr>
                  ) : null}
                </tbody>
              </table>
            </div>
          </TabsContent>

          {/* SHORTAGES */}
          <TabsContent value="shortages" className="pt-4">
            {!shortages.length ? (
              <div className="py-10 text-center text-sm text-muted-foreground">
                Chưa phát hiện phiếu thiếu hàng nào từ kiểm kê.
              </div>
            ) : (
              <div className="space-y-4">
                {shortages.map((sh) => (
                  <article
                    key={sh.id}
                    className="rounded-2xl border border-border bg-background p-4"
                  >
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div>
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-mono text-xs font-semibold">
                            {sh.operationNumber}
                          </span>
                          <Badge variant="outline">{sh.warehouseCode}</Badge>
                          <StatusBadge status={sh.status} />
                        </div>
                        <h3 className="mt-2 font-semibold">
                          {sh.productName} ({sh.sku} · {sh.color} / {sh.size})
                        </h3>
                        <p className="mt-1 text-xs text-muted-foreground">
                          Sổ sách trước kiểm: {sh.expectedOnHand} · Thực đếm:{' '}
                          <strong className="text-foreground">
                            {sh.countedOnHand}
                          </strong>{' '}
                          · Đang giữ cho đơn: {sh.reservedAtCount} ·{' '}
                          <strong className="text-destructive">
                            Thiếu: {sh.shortageQty}
                          </strong>{' '}
                          · Xác nhận bởi: {sh.confirmedByName ?? '—'}
                        </p>
                      </div>
                      {sh.status === 'open' ? (
                        <Button
                          size="sm"
                          variant="outline"
                          disabled={busy}
                          onClick={() =>
                            void resolveShortageOrder(
                              sh.id,
                              null,
                              'close_resolved',
                              'Đã rà soát và chốt phương án xử lý thiếu hàng',
                            )
                          }
                        >
                          Đánh dấu đã xử lý
                        </Button>
                      ) : null}
                    </div>

                    {sh.affectedOrders.length ? (
                      <div className="mt-3 space-y-2 border-t border-border pt-3">
                        <p className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                          Đơn hàng bị ảnh hưởng ({sh.affectedOrders.length})
                        </p>
                        {sh.affectedOrders.map((ord) => (
                          <div
                            key={ord.id}
                            className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-card px-3 py-2 text-xs"
                          >
                            <div>
                              <Link
                                href={`/admin/don-hang/${ord.orderId}`}
                                className="font-mono font-semibold text-accent hover:underline"
                              >
                                {ord.orderNumber}
                              </Link>{' '}
                              · {ord.email} · giữ {ord.reservedQty} (thiếu{' '}
                              {ord.shortageQty}) · Trạng thái xử lý:{' '}
                              <strong>{ord.resolutionStatus}</strong>
                            </div>
                            {ord.resolutionStatus === 'pending' &&
                            sh.status === 'open' ? (
                              <div className="flex flex-wrap gap-1.5">
                                <Button
                                  size="sm"
                                  variant="outline"
                                  disabled={busy}
                                  onClick={() =>
                                    void resolveShortageOrder(
                                      sh.id,
                                      ord.orderId,
                                      'reallocate_warehouse',
                                      'Điều chuyển giữ chỗ sang kho khác đủ tồn',
                                    )
                                  }
                                >
                                  Chuyển kho thay thế
                                </Button>
                                <Button
                                  size="sm"
                                  variant="outline"
                                  disabled={busy}
                                  onClick={() =>
                                    void resolveShortageOrder(
                                      sh.id,
                                      ord.orderId,
                                      'notify_customer_delay',
                                      'Chờ nhập bổ sung thêm 1-2 ngày, đã gửi email thông báo khách',
                                    )
                                  }
                                >
                                  Báo khách chờ hàng
                                </Button>
                                <Button
                                  size="sm"
                                  variant="destructive"
                                  disabled={busy}
                                  onClick={() =>
                                    void resolveShortageOrder(
                                      sh.id,
                                      ord.orderId,
                                      'cancel_and_notify',
                                      'Hủy đơn do kiểm kê thực tế thiếu hàng và thông báo hoàn tiền',
                                    )
                                  }
                                >
                                  Hủy đơn &amp; thông báo
                                </Button>
                              </div>
                            ) : null}
                          </div>
                        ))}
                      </div>
                    ) : null}
                  </article>
                ))}
              </div>
            )}
          </TabsContent>

          {/* MOVEMENTS */}
          <TabsContent value="movements" className="pt-4">
            <div className="overflow-x-auto">
              <table className="w-full min-w-[820px] text-left text-sm">
                <thead className="text-xs text-muted-foreground">
                  <tr className="border-b border-border">
                    <th className="px-3 py-3">SKU</th>
                    <th className="px-3 py-3">Kho</th>
                    <th className="px-3 py-3">Loại</th>
                    <th className="px-3 py-3">Diễn giải</th>
                    <th className="px-3 py-3 text-right">Biến động</th>
                    <th className="px-3 py-3 text-right">Sau GD</th>
                    <th className="px-3 py-3">Thời gian</th>
                  </tr>
                </thead>
                <tbody>
                  {data.movements.map((movement) => (
                    <tr
                      key={movement.id}
                      className="border-b border-border last:border-0"
                    >
                      <td className="px-3 py-3">
                        <p className="font-mono text-xs font-semibold">
                          {movement.sku}
                        </p>
                        <p className="mt-1 text-xs text-muted-foreground">
                          {movement.product}
                        </p>
                      </td>
                      <td className="px-3 py-3">{movement.warehouseCode}</td>
                      <td className="px-3 py-3">
                        {movementLabel(movement.type)}
                      </td>
                      <td className="max-w-72 truncate px-3 py-3 text-xs text-muted-foreground">
                        {movement.reason}
                      </td>
                      <td
                        className={`px-3 py-3 text-right font-semibold ${
                          movement.quantityDelta > 0
                            ? 'text-emerald-700'
                            : movement.quantityDelta < 0
                              ? 'text-rose-700'
                              : ''
                        }`}
                      >
                        {movement.quantityDelta > 0 ? '+' : ''}
                        {movement.quantityDelta}
                      </td>
                      <td className="px-3 py-3 text-right">
                        {movement.balanceAfter}
                      </td>
                      <td className="px-3 py-3 text-muted-foreground">
                        {formatDate(movement.createdAt)}
                      </td>
                    </tr>
                  ))}
                  {!data.movements.length ? (
                    <tr>
                      <td
                        colSpan={7}
                        className="py-10 text-center text-muted-foreground"
                      >
                        Chưa có biến động tồn kho.
                      </td>
                    </tr>
                  ) : null}
                </tbody>
              </table>
            </div>
          </TabsContent>
        </Tabs>
      </section>

      {/* SINGLE-ITEM STOCKTAKE / ADJUST DIALOG */}
      <Dialog
        open={Boolean(singleOp)}
        onOpenChange={(open) => !open && setSingleOp(null)}
      >
        <DialogContent className="sm:max-w-xl">
          {singleOp ? (
            <form onSubmit={submitSingleOp}>
              <DialogHeader>
                <DialogTitle className="font-heading text-2xl">
                  {singleOp === 'stocktake'
                    ? 'Kiểm kê thực tế tại kho'
                    : 'Điều chỉnh tồn kho'}
                </DialogTitle>
                <DialogDescription>
                  {singleOp === 'stocktake'
                    ? 'Ghi nhận trung thực số đếm thực tế. Nếu nhỏ hơn lượng đang giữ cho đơn hàng, hệ thống tự động mở phiếu thiếu hàng để xử lý.'
                    : 'Điều chỉnh trực tiếp chỉ dành cho quản lý với lý do bắt buộc.'}
                </DialogDescription>
              </DialogHeader>
              <div className="grid gap-4 py-4">
                <div>
                  <Label htmlFor="inventoryItemId">SKU và kho</Label>
                  <NativeSelect
                    id="inventoryItemId"
                    name="inventoryItemId"
                    value={selectedItemId}
                    onChange={(event) => setSelectedItemId(event.target.value)}
                    className="mt-2 w-full"
                    required
                  >
                    {data.items.map((item) => (
                      <NativeSelectOption key={item.id} value={item.id}>
                        {item.sku} · {item.product} · {item.warehouseCode} (on-hand{' '}
                        {item.onHand}, giữ {item.reserved})
                      </NativeSelectOption>
                    ))}
                  </NativeSelect>
                </div>
                <div className="grid gap-4 sm:grid-cols-2">
                  <div>
                    <Label htmlFor="quantity">
                      {singleOp === 'stocktake'
                        ? 'Số đếm thực tế'
                        : 'Chênh lệch (+/-)'}
                    </Label>
                    <Input
                      id="quantity"
                      name="quantity"
                      type="number"
                      required
                      step="1"
                      min={singleOp === 'adjustment' ? undefined : 0}
                      defaultValue={
                        singleOp === 'stocktake' ? selectedItem?.onHand : 0
                      }
                      className="mt-2 h-10"
                    />
                  </div>
                  <div>
                    <Label htmlFor="referenceNumber">Biên bản tham chiếu</Label>
                    <Input
                      id="referenceNumber"
                      name="referenceNumber"
                      placeholder="BBKK-2026-01"
                      className="mt-2 h-10"
                    />
                  </div>
                </div>
                <div>
                  <Label htmlFor="reason">Lý do nghiệp vụ</Label>
                  <Input
                    id="reason"
                    name="reason"
                    required
                    minLength={3}
                    placeholder="Kiểm kê định kỳ / phát hiện mất hỏng"
                    className="mt-2 h-10"
                  />
                </div>
                <div>
                  <Label htmlFor="notes">Ghi chú</Label>
                  <Textarea id="notes" name="notes" className="mt-2" />
                </div>
              </div>
              <DialogFooter>
                <Button
                  type="button"
                  variant="outline"
                  onClick={() => setSingleOp(null)}
                >
                  Hủy
                </Button>
                <Button type="submit" disabled={busy}>
                  {busy ? (
                    <LoaderCircle className="animate-spin" />
                  ) : (
                    <ShieldCheck />
                  )}
                  Xác nhận ghi nhận
                </Button>
              </DialogFooter>
            </form>
          ) : null}
        </DialogContent>
      </Dialog>

      {/* MULTI-ITEM RECEIPT DIALOG */}
      <Dialog open={receiptOpen} onOpenChange={setReceiptOpen}>
        <DialogContent className="sm:max-w-3xl">
          <form onSubmit={submitMultiReceipt}>
            <DialogHeader>
              <DialogTitle className="font-heading text-2xl">
                Lập phiếu nhập kho nhiều mặt hàng
              </DialogTitle>
              <DialogDescription>
                Nhập cùng lúc nhiều biến thể vào kho đích; tự động khởi tạo mã
                hàng tại kho nếu chưa từng lưu trước đó.
              </DialogDescription>
            </DialogHeader>
            <div className="space-y-4 py-4">
              <div className="grid gap-4 sm:grid-cols-2">
                <div>
                  <Label htmlFor="rcv-wh">Kho nhận</Label>
                  <NativeSelect
                    id="rcv-wh"
                    value={receiptWarehouseId}
                    onChange={(e) => setReceiptWarehouseId(e.target.value)}
                    className="mt-2 w-full"
                  >
                    {data.warehouses.map((wh) => (
                      <NativeSelectOption key={wh.id} value={wh.id}>
                        {wh.code} · {wh.name}
                      </NativeSelectOption>
                    ))}
                  </NativeSelect>
                </div>
                <div>
                  <Label htmlFor="rcv-ref">Mã PO / Chứng từ gốc</Label>
                  <Input
                    id="rcv-ref"
                    name="referenceNumber"
                    placeholder="PO-2026-001"
                    className="mt-2 h-10"
                  />
                </div>
              </div>

              <div className="space-y-2 rounded-xl border border-border p-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                    Danh sách mặt hàng ({receiptLines.length})
                  </span>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      setReceiptLines((prev) => [
                        ...prev,
                        {
                          key: `line-${Date.now()}-${prev.length}`,
                          variantId: data.variants[0]?.id ?? '',
                          quantity: 5,
                          unitCostThousand: 0,
                        },
                      ])
                    }
                  >
                    <Plus className="size-3.5" /> Thêm dòng
                  </Button>
                </div>
                {receiptLines.map((line, index) => (
                  <div
                    key={line.key}
                    className="grid gap-2 sm:grid-cols-[1fr_90px_110px_36px]"
                  >
                    <NativeSelect
                      aria-label={`Biến thể dòng ${index + 1}`}
                      value={line.variantId}
                      onChange={(e) =>
                        setReceiptLines((prev) =>
                          prev.map((row) =>
                            row.key === line.key
                              ? { ...row, variantId: e.target.value }
                              : row,
                          ),
                        )
                      }
                    >
                      {data.variants.map((v) => (
                        <NativeSelectOption key={v.id} value={v.id}>
                          {v.sku} · {v.product} ({v.color}/{v.size})
                        </NativeSelectOption>
                      ))}
                    </NativeSelect>
                    <Input
                      type="number"
                      min={1}
                      aria-label={`Số lượng dòng ${index + 1}`}
                      value={line.quantity}
                      onChange={(e) =>
                        setReceiptLines((prev) =>
                          prev.map((row) =>
                            row.key === line.key
                              ? { ...row, quantity: Number(e.target.value) }
                              : row,
                          ),
                        )
                      }
                    />
                    <Input
                      type="number"
                      min={0}
                      placeholder="Giá vốn (k)"
                      aria-label={`Giá vốn dòng ${index + 1}`}
                      value={line.unitCostThousand}
                      onChange={(e) =>
                        setReceiptLines((prev) =>
                          prev.map((row) =>
                            row.key === line.key
                              ? {
                                  ...row,
                                  unitCostThousand: Number(e.target.value),
                                }
                              : row,
                          ),
                        )
                      }
                    />
                    <Button
                      type="button"
                      size="icon"
                      variant="ghost"
                      disabled={receiptLines.length <= 1}
                      aria-label="Xóa dòng"
                      onClick={() =>
                        setReceiptLines((prev) =>
                          prev.filter((r) => r.key !== line.key),
                        )
                      }
                    >
                      <Trash2 className="size-4 text-destructive" />
                    </Button>
                  </div>
                ))}
              </div>

              <div>
                <Label htmlFor="rcv-reason">Lý do nhập hàng</Label>
                <Input
                  id="rcv-reason"
                  name="reason"
                  required
                  minLength={3}
                  defaultValue="Nhập lô hàng mới từ xưởng sản xuất"
                  className="mt-2 h-10"
                />
              </div>
              <div>
                <Label htmlFor="rcv-notes">Ghi chú</Label>
                <Textarea id="rcv-notes" name="notes" className="mt-2" />
              </div>
            </div>
            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setReceiptOpen(false)}
              >
                Hủy
              </Button>
              <Button type="submit" disabled={busy}>
                {busy ? (
                  <LoaderCircle className="animate-spin" />
                ) : (
                  <PackageCheck />
                )}
                Ghi nhận phiếu nhập
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* TWO-STEP MULTI-ITEM TRANSFER DIALOG */}
      <Dialog open={transferOpen} onOpenChange={setTransferOpen}>
        <DialogContent className="sm:max-w-3xl">
          <form onSubmit={submitMultiTransfer}>
            <DialogHeader>
              <DialogTitle className="font-heading text-2xl">
                Lập phiếu điều chuyển kho (Xuất hàng đang đi)
              </DialogTitle>
              <DialogDescription>
                Trừ ngay tồn kho nguồn và ghi nhận trạng thái hàng đang trên
                đường. Kho đích chỉ được cộng on-hand sau khi xác nhận thực
                nhận.
              </DialogDescription>
            </DialogHeader>
            <div className="space-y-4 py-4">
              <div className="grid gap-4 sm:grid-cols-3">
                <div>
                  <Label htmlFor="trf-src">Kho nguồn</Label>
                  <NativeSelect
                    id="trf-src"
                    value={transferSourceWh}
                    onChange={(e) => {
                      const nextSrc = e.target.value;
                      setTransferSourceWh(nextSrc);
                      if (transferDestWh === nextSrc) {
                        const alt = data.warehouses.find(
                          (w) => w.id !== nextSrc,
                        );
                        if (alt) setTransferDestWh(alt.id);
                      }
                      const firstCandidate = data.items.find(
                        (i) => i.warehouseId === nextSrc && i.available > 0,
                      );
                      setTransferLines(
                        firstCandidate
                          ? [
                              {
                                key: `trf-${Date.now()}`,
                                variantId: firstCandidate.variantId,
                                quantity: 1,
                                unitCostThousand: 0,
                              },
                            ]
                          : [],
                      );
                    }}
                    className="mt-2 w-full"
                  >
                    {data.warehouses.map((wh) => (
                      <NativeSelectOption key={wh.id} value={wh.id}>
                        {wh.code} · {wh.name}
                      </NativeSelectOption>
                    ))}
                  </NativeSelect>
                </div>
                <div>
                  <Label htmlFor="trf-dst">Kho đích</Label>
                  <NativeSelect
                    id="trf-dst"
                    value={transferDestWh}
                    onChange={(e) => setTransferDestWh(e.target.value)}
                    className="mt-2 w-full"
                  >
                    {data.warehouses
                      .filter((w) => w.id !== transferSourceWh)
                      .map((wh) => (
                        <NativeSelectOption key={wh.id} value={wh.id}>
                          {wh.code} · {wh.name}
                        </NativeSelectOption>
                      ))}
                  </NativeSelect>
                </div>
                <div>
                  <Label htmlFor="trf-ref">Mã tham chiếu</Label>
                  <Input
                    id="trf-ref"
                    name="referenceNumber"
                    placeholder="DC-2026-01"
                    className="mt-2 h-10"
                  />
                </div>
              </div>

              <div className="space-y-2 rounded-xl border border-border p-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                    Mặt hàng điều chuyển ({transferLines.length})
                  </span>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    disabled={!sourceTransferCandidates.length}
                    onClick={() =>
                      setTransferLines((prev) => [
                        ...prev,
                        {
                          key: `trf-${Date.now()}-${prev.length}`,
                          variantId:
                            sourceTransferCandidates[0]?.variantId ?? '',
                          quantity: 1,
                          unitCostThousand: 0,
                        },
                      ])
                    }
                  >
                    <Plus className="size-3.5" /> Thêm dòng
                  </Button>
                </div>
                {!sourceTransferCandidates.length ? (
                  <p className="text-xs text-amber-700">
                    Kho nguồn hiện không có biến thể nào còn tồn khả dụng để
                    chuyển.
                  </p>
                ) : null}
                {transferLines.map((line, idx) => (
                  <div
                    key={line.key}
                    className="grid gap-2 sm:grid-cols-[1fr_100px_36px]"
                  >
                    <NativeSelect
                      aria-label={`Biến thể chuyển dòng ${idx + 1}`}
                      value={line.variantId}
                      onChange={(e) =>
                        setTransferLines((prev) =>
                          prev.map((row) =>
                            row.key === line.key
                              ? { ...row, variantId: e.target.value }
                              : row,
                          ),
                        )
                      }
                    >
                      {sourceTransferCandidates.map((item) => (
                        <NativeSelectOption
                          key={item.variantId}
                          value={item.variantId}
                        >
                          {item.sku} · {item.product} (khả dụng {item.available})
                        </NativeSelectOption>
                      ))}
                    </NativeSelect>
                    <Input
                      type="number"
                      min={1}
                      aria-label={`Số lượng chuyển dòng ${idx + 1}`}
                      value={line.quantity}
                      onChange={(e) =>
                        setTransferLines((prev) =>
                          prev.map((row) =>
                            row.key === line.key
                              ? { ...row, quantity: Number(e.target.value) }
                              : row,
                          ),
                        )
                      }
                    />
                    <Button
                      type="button"
                      size="icon"
                      variant="ghost"
                      disabled={transferLines.length <= 1}
                      aria-label="Xóa dòng"
                      onClick={() =>
                        setTransferLines((prev) =>
                          prev.filter((r) => r.key !== line.key),
                        )
                      }
                    >
                      <Trash2 className="size-4 text-destructive" />
                    </Button>
                  </div>
                ))}
              </div>

              <div>
                <Label htmlFor="trf-reason">Lý do điều chuyển</Label>
                <Input
                  id="trf-reason"
                  name="reason"
                  required
                  minLength={3}
                  defaultValue="Điều phối tồn kho liên vùng"
                  className="mt-2 h-10"
                />
              </div>
              <div>
                <Label htmlFor="trf-notes">Ghi chú vận chuyển</Label>
                <Textarea id="trf-notes" name="notes" className="mt-2" />
              </div>
            </div>
            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setTransferOpen(false)}
              >
                Hủy
              </Button>
              <Button
                type="submit"
                disabled={busy || !transferLines.length}
              >
                {busy ? (
                  <LoaderCircle className="animate-spin" />
                ) : (
                  <Truck />
                )}
                Xuất kho (Đang chuyển)
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* RECEIVE TRANSFER AT DESTINATION DIALOG */}
      <Dialog
        open={Boolean(receiveTarget)}
        onOpenChange={(open) => !open && setReceiveTarget(null)}
      >
        <DialogContent className="sm:max-w-3xl">
          {receiveTarget ? (
            <form onSubmit={submitReceiveTransfer}>
              <DialogHeader>
                <DialogTitle className="font-heading text-2xl">
                  Tiếp nhận hàng chuyển kho · {receiveTarget.operationNumber}
                </DialogTitle>
                <DialogDescription>
                  Từ {receiveTarget.sourceWarehouseName} →{' '}
                  {receiveTarget.destinationWarehouseName}. Tổng (Thực nhận +
                  Hỏng + Mất) mỗi dòng phải bằng số lượng xuất.
                </DialogDescription>
              </DialogHeader>
              <div className="space-y-3 py-4">
                {receiveLines.map((line, index) => (
                  <div
                    key={line.operationItemId}
                    className="space-y-2 rounded-xl border border-border p-3 text-sm"
                  >
                    <div className="flex items-center justify-between">
                      <span className="font-semibold">
                        {line.sku} · {line.productName} ({line.color}/
                        {line.size})
                      </span>
                      <Badge variant="outline">
                        Đã xuất: {line.dispatchedQty}
                      </Badge>
                    </div>
                    <div className="grid gap-3 sm:grid-cols-3">
                      <div>
                        <Label htmlFor={`rec-${index}`}>Thực nhận tốt</Label>
                        <Input
                          id={`rec-${index}`}
                          type="number"
                          min={0}
                          max={line.dispatchedQty}
                          value={line.receivedQuantity}
                          onChange={(e) =>
                            setReceiveLines((prev) =>
                              prev.map((row) =>
                                row.operationItemId === line.operationItemId
                                  ? {
                                      ...row,
                                      receivedQuantity: Number(e.target.value),
                                    }
                                  : row,
                              ),
                            )
                          }
                          className="mt-1 h-9"
                        />
                      </div>
                      <div>
                        <Label htmlFor={`dmg-${index}`}>Hỏng khi VC</Label>
                        <Input
                          id={`dmg-${index}`}
                          type="number"
                          min={0}
                          max={line.dispatchedQty}
                          value={line.damagedQuantity}
                          onChange={(e) =>
                            setReceiveLines((prev) =>
                              prev.map((row) =>
                                row.operationItemId === line.operationItemId
                                  ? {
                                      ...row,
                                      damagedQuantity: Number(e.target.value),
                                    }
                                  : row,
                              ),
                            )
                          }
                          className="mt-1 h-9"
                        />
                      </div>
                      <div>
                        <Label htmlFor={`lost-${index}`}>Thất lạc</Label>
                        <Input
                          id={`lost-${index}`}
                          type="number"
                          min={0}
                          max={line.dispatchedQty}
                          value={line.lostQuantity}
                          onChange={(e) =>
                            setReceiveLines((prev) =>
                              prev.map((row) =>
                                row.operationItemId === line.operationItemId
                                  ? {
                                      ...row,
                                      lostQuantity: Number(e.target.value),
                                    }
                                  : row,
                              ),
                            )
                          }
                          className="mt-1 h-9"
                        />
                      </div>
                    </div>
                    {line.damagedQuantity > 0 || line.lostQuantity > 0 ? (
                      <Input
                        placeholder="Ghi rõ biên bản/nguyên nhân chênh lệch khi vận chuyển..."
                        value={line.discrepancyReason}
                        onChange={(e) =>
                          setReceiveLines((prev) =>
                            prev.map((row) =>
                              row.operationItemId === line.operationItemId
                                ? { ...row, discrepancyReason: e.target.value }
                                : row,
                            ),
                          )
                        }
                        required
                        className="h-9"
                      />
                    ) : null}
                  </div>
                ))}
                <div>
                  <Label htmlFor="rec-notes">Ghi chú tiếp nhận tại kho</Label>
                  <Textarea
                    id="rec-notes"
                    value={receiveNotes}
                    onChange={(e) => setReceiveNotes(e.target.value)}
                    className="mt-2"
                  />
                </div>
              </div>
              <DialogFooter>
                <Button
                  type="button"
                  variant="outline"
                  onClick={() => setReceiveTarget(null)}
                >
                  Hủy
                </Button>
                <Button type="submit" disabled={busy}>
                  {busy ? (
                    <LoaderCircle className="animate-spin" />
                  ) : (
                    <CheckCircle2 />
                  )}
                  Xác nhận hoàn tất nhận hàng
                </Button>
              </DialogFooter>
            </form>
          ) : null}
        </DialogContent>
      </Dialog>
    </>
  );
}
