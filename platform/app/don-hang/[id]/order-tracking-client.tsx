'use client';

import { type SyntheticEvent, useCallback, useEffect, useState } from 'react';
import Link from 'next/link';
import {
  Ban,
  Check,
  CircleDollarSign,
  Clock3,
  LoaderCircle,
  PackageCheck,
  RotateCcw,
  Truck,
} from 'lucide-react';

import { useAuth } from '@/components/auth/auth-provider';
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
import { commerceRaw, commerceRequest } from '@/lib/commerce-api-client';
import { paymentStatusLabel } from '@/lib/payment-client';

type FulfillmentItem = {
  sku: string;
  productName: string;
  variantName: string;
  quantity: number;
  deliveredQuantity: number;
  returnedQuantity: number;
  itemStatus: string;
};

type CancelRequestView = {
  id: string;
  reason: string;
  status: string;
  decisionNote: string | null;
  createdAt: number | null;
};

type ReturnRequestView = {
  id: string;
  rmaNumber: string;
  type: string;
  reason: string;
  status: string;
  feePayer: string;
  returnShippingFeeCents: number;
  refundAmountCents: number;
  inspectionOutcome: string | null;
  inspectionNote: string | null;
  createdAt: number | null;
};

type RefundView = {
  id: string;
  refundNumber: string;
  reason: string;
  amountCents: number;
  status: string;
  failureMessage: string | null;
  createdAt: number | null;
};

type Order = {
  id: string;
  orderNumber: string;
  status: string;
  paymentStatus: string;
  fulfillmentStatus: string;
  subtotalCents: number;
  discountTotalCents: number;
  shippingTotalCents: number;
  grandTotalCents: number;
  items: {
    id: string;
    sku: string;
    productName: string;
    variantName: string;
    quantity: number;
    totalCents: number;
  }[];
  fulfillments: {
    id: string;
    shipmentNumber: string;
    status: string;
    shipmentType?: string;
    carrier: string | null;
    serviceCode: string | null;
    trackingNumber: string | null;
    codAmountCents?: number;
    feePayer?: string;
    redeliveryFeeCents?: number;
    returnFeeCents?: number;
    lastFailureReason?: string | null;
    estimatedDeliveryAt: number | null;
    shippedAt: number | null;
    deliveredAt: number | null;
    items?: FulfillmentItem[];
  }[];
  cancelRequests?: CancelRequestView[];
  returns?: ReturnRequestView[];
  refunds?: RefundView[];
};

type ReturnEligibility = {
  eligible: boolean;
  returnWindowDays: number;
  daysRemaining: number;
  reason: string;
  items: {
    orderItemId: string;
    sku: string;
    productName: string;
    variantName: string;
    unitNetCents: number;
    returnableQuantity: number;
    replacementOptions: {
      variantId: string;
      sku: string;
      color: string;
      size: string;
      priceCents: number;
      available: number;
    }[];
  }[];
};

const statusRank: Record<string, number> = {
  pending_payment: 0,
  confirmed: 1,
  processing: 2,
  ready_to_ship: 2,
  shipped: 3,
  delivered: 4,
};

const statusLabels: Record<string, string> = {
  pending_payment: 'Chờ thanh toán',
  pending: 'Chờ xử lý',
  confirmed: 'Đã xác nhận',
  processing: 'Đang chuẩn bị',
  ready_to_ship: 'Chờ bàn giao',
  shipped: 'Đang giao hàng',
  delivered: 'Đã giao',
  partially_delivered: 'Giao một phần',
  partially_returned: 'Hoàn trả một phần',
  failed: 'Giao chưa thành công',
  cancelled: 'Đã hủy',
  returned: 'Đã hoàn trả',
  auto_approved: 'Tự động duyệt',
  pending_review: 'Chờ nhân viên duyệt',
  approved: 'Đã duyệt',
  rejected: 'Từ chối',
  requested: 'Đã gửi yêu cầu',
  received: 'Kho đã nhận lại hàng',
  inspected: 'Đã kiểm định',
  completed: 'Hoàn tất',
  succeeded: 'Đã hoàn tiền thành công',
};

export function OrderTrackingClient({ orderId }: { orderId: string }) {
  const { user, loading: authLoading } = useAuth();
  const [order, setOrder] = useState<Order | null>(null);
  const [loading, setLoading] = useState(true);
  const [guestToken, setGuestToken] = useState<string | null>(null);

  const [cancelOpen, setCancelOpen] = useState(false);
  const [cancelReason, setCancelReason] = useState('');
  const [returnOpen, setReturnOpen] = useState(false);
  const [eligibility, setEligibility] = useState<ReturnEligibility | null>(null);
  const [returnType, setReturnType] = useState<'exchange' | 'return_refund'>('exchange');
  const [returnReason, setReturnReason] = useState('');
  const [returnNote, setReturnNote] = useState('');
  const [selectedQty, setSelectedQty] = useState<Record<string, number>>({});
  const [exchangeVariants, setExchangeVariants] = useState<Record<string, string>>({});

  const [busy, setBusy] = useState(false);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const reloadOrder = useCallback(async () => {
    const token = window.sessionStorage.getItem(`net:guest-order:${orderId}`);
    if (token) {
      setGuestToken(token);
      try {
        const result = await commerceRequest<Order>(
          `/orders/${encodeURIComponent(orderId)}/guest`,
          { headers: { 'x-guest-order-token': token } },
        );
        setOrder(result);
        return;
      } catch {
        if (!user) throw new Error('guest_token_invalid');
      }
    }
    if (user) {
      const result = await commerceRequest<Order>(
        `/orders/${encodeURIComponent(orderId)}`,
      );
      setOrder(result);
    }
  }, [orderId, user]);

  useEffect(() => {
    if (authLoading) return;
    let active = true;
    void Promise.resolve().then(async () => {
      if (!active) return;
      const token = window.sessionStorage.getItem(`net:guest-order:${orderId}`);
      if (!token && !user) {
        setLoading(false);
        return;
      }
      setLoading(true);
      try {
        if (token) {
          setGuestToken(token);
          try {
            const result = await commerceRequest<Order>(
              `/orders/${encodeURIComponent(orderId)}/guest`,
              { headers: { 'x-guest-order-token': token } },
            );
            if (active) {
              setOrder(result);
              return;
            }
          } catch {
            if (!user) throw new Error('guest_token_invalid');
          }
        }
        if (user) {
          const result = await commerceRequest<Order>(
            `/orders/${encodeURIComponent(orderId)}`,
          );
          if (active) setOrder(result);
        }
      } catch {
        if (active) setOrder(null);
      } finally {
        if (active) setLoading(false);
      }
    });
    return () => {
      active = false;
    };
  }, [authLoading, orderId, user]);

  async function openReturnModal() {
    setActionError(null);
    setBusy(true);
    try {
      const headers = guestToken ? { 'x-guest-order-token': guestToken } : undefined;
      const elig = await commerceRequest<ReturnEligibility>(
        `/orders/${encodeURIComponent(orderId)}/return-eligibility`,
        { headers },
      );
      setEligibility(elig);
      const initQty: Record<string, number> = {};
      const initEx: Record<string, string> = {};
      elig.items.forEach((item) => {
        if (item.returnableQuantity > 0) {
          initQty[item.orderItemId] = 1;
          if (item.replacementOptions[0]) {
            initEx[item.orderItemId] = item.replacementOptions[0].variantId;
          }
        }
      });
      setSelectedQty(initQty);
      setExchangeVariants(initEx);
      setReturnOpen(true);
    } catch {
      setActionError('Không thể kiểm tra điều kiện đổi trả lúc này.');
    } finally {
      setBusy(false);
    }
  }

  async function submitCancelRequest(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setActionError(null);
    setActionMessage(null);
    try {
      const headers: Record<string, string> = {
        'content-type': 'application/json',
      };
      if (guestToken) headers['x-guest-order-token'] = guestToken;
      const response = await commerceRaw(
        `/orders/${encodeURIComponent(orderId)}/cancel-requests`,
        {
          method: 'POST',
          headers,
          body: JSON.stringify({ reason: cancelReason }),
        },
      );
      const payload = (await response.json()) as {
        data?: { message?: string };
        error?: { message?: string };
      };
      if (!response.ok) {
        throw new Error(payload.error?.message ?? 'Không thể gửi yêu cầu hủy đơn.');
      }
      setCancelOpen(false);
      setCancelReason('');
      setActionMessage(payload.data?.message ?? 'Đã gửi yêu cầu hủy đơn.');
      await reloadOrder();
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Lỗi gửi yêu cầu hủy.');
    } finally {
      setBusy(false);
    }
  }

  async function submitReturnRequest(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!eligibility) return;
    const chosenItems = eligibility.items
      .filter((i) => (selectedQty[i.orderItemId] ?? 0) > 0)
      .map((i) => ({
        orderItemId: i.orderItemId,
        quantity: selectedQty[i.orderItemId]!,
        exchangeVariantId:
          returnType === 'exchange' ? exchangeVariants[i.orderItemId] : undefined,
      }));
    if (!chosenItems.length) {
      setActionError('Vui lòng chọn ít nhất 1 sản phẩm và số lượng cần đổi trả.');
      return;
    }

    setBusy(true);
    setActionError(null);
    setActionMessage(null);
    try {
      const headers: Record<string, string> = {
        'content-type': 'application/json',
      };
      if (guestToken) headers['x-guest-order-token'] = guestToken;
      const response = await commerceRaw(
        `/orders/${encodeURIComponent(orderId)}/returns`,
        {
          method: 'POST',
          headers,
          body: JSON.stringify({
            type: returnType,
            reason: returnReason,
            customerNote: returnNote || undefined,
            items: chosenItems,
          }),
        },
      );
      const payload = (await response.json()) as {
        data?: { rmaNumber?: string };
        error?: { message?: string };
      };
      if (!response.ok) {
        throw new Error(payload.error?.message ?? 'Không thể tạo yêu cầu đổi trả.');
      }
      setReturnOpen(false);
      setReturnReason('');
      setReturnNote('');
      setActionMessage(
        `Đã tiếp nhận yêu cầu ${payload.data?.rmaNumber ?? ''}. Chúng tôi sẽ phản hồi kết quả kiểm duyệt qua email.`,
      );
      await reloadOrder();
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Lỗi gửi yêu cầu đổi trả.');
    } finally {
      setBusy(false);
    }
  }

  if (authLoading || loading)
    return (
      <div className="flex min-h-80 items-center justify-center">
        <LoaderCircle className="size-7 animate-spin text-accent" />
      </div>
    );
  if (!order) {
    return (
      <section className="mx-auto max-w-xl py-12 text-center">
        <Clock3 className="mx-auto size-12 text-muted-foreground" />
        <h1 className="mt-5 font-heading text-4xl font-semibold">
          Không thể mở đơn hàng
        </h1>
        <p className="mt-3 text-muted-foreground">
          Phiên tra cứu cũ đã hết hạn hoặc bạn đang mở trên trình duyệt khác.
          Bạn có thể xác minh qua email/SĐT đặt đơn hoặc đăng nhập bằng tài khoản
          đã mua.
        </p>
        <div className="mt-7 flex flex-wrap justify-center gap-3">
          <Button
            nativeButton={false}
            className="rounded-full"
            render={<Link href="/tra-cuu-don-hang" />}
          >
            Xác minh &amp; lấy lại quyền tra cứu
          </Button>
          <Button
            nativeButton={false}
            variant="outline"
            className="rounded-full"
            render={
              <Link
                href={`/dang-nhap?returnTo=${encodeURIComponent(`/don-hang/${orderId}`)}`}
              />
            }
          >
            Đăng nhập tài khoản
          </Button>
        </div>
      </section>
    );
  }

  const rank = statusRank[order.status] ?? 0;
  const stopped = ['cancelled', 'returned'].includes(order.status);
  const canRequestCancel =
    ['pending_payment', 'confirmed', 'processing', 'ready_to_ship'].includes(
      order.status,
    ) && !(order.cancelRequests ?? []).some((c) => c.status === 'pending_review');
  const hasDeliveredShipment =
    order.status === 'delivered' ||
    order.fulfillments.some((f) => f.status === 'delivered');

  const steps = [
    ['Đặt hàng', 'Đơn đã được ghi nhận', Check],
    ['Xác nhận', 'Kho đã tiếp nhận yêu cầu', CircleDollarSign],
    ['Chuẩn bị', 'Sản phẩm được kiểm tra và đóng gói', PackageCheck],
    ['Giao hàng', 'Đơn đang trên đường đến bạn', Truck],
    ['Hoàn tất', 'Đơn đã được giao thành công', Check],
  ] as const;

  return (
    <div>
      <div className="flex flex-col justify-between gap-5 sm:flex-row sm:items-end">
        <div>
          <p className="text-xs font-semibold uppercase tracking-[0.16em] text-accent">
            Theo dõi đơn
          </p>
          <h1 className="mt-2 font-heading text-5xl font-semibold">
            {statusLabels[order.status] ?? order.status}
          </h1>
          <p className="mt-3 text-muted-foreground">
            Mã đơn:{' '}
            <span className="font-mono font-semibold text-foreground">
              {order.orderNumber}
            </span>
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Badge variant={stopped ? 'destructive' : 'secondary'}>
            Thanh toán: {paymentStatusLabel(order.paymentStatus)}
          </Badge>
          {order.fulfillmentStatus ? (
            <Badge variant="outline">
              Giao nhận: {statusLabels[order.fulfillmentStatus] ?? order.fulfillmentStatus}
            </Badge>
          ) : null}
        </div>
      </div>

      <div className="mt-5 flex flex-wrap gap-3">
        {order.status === 'pending_payment' &&
          ['pending', 'failed'].includes(order.paymentStatus) && (
            <Button
              nativeButton={false}
              className="rounded-full"
              render={<Link href={`/thanh-toan/${order.id}`} />}
            >
              Tiếp tục thanh toán
            </Button>
          )}
        {canRequestCancel ? (
          <Button
            type="button"
            variant="outline"
            className="rounded-full"
            onClick={() => {
              setActionError(null);
              setCancelOpen(true);
            }}
          >
            <Ban className="size-4" /> Yêu cầu hủy đơn
          </Button>
        ) : null}
        {hasDeliveredShipment ? (
          <Button
            type="button"
            variant="outline"
            disabled={busy}
            className="rounded-full"
            onClick={() => void openReturnModal()}
          >
            <RotateCcw className="size-4" /> Đổi size / Trả hàng (30 ngày)
          </Button>
        ) : null}
      </div>

      {actionMessage ? (
        <div className="mt-4 rounded-2xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-900">
          {actionMessage}
        </div>
      ) : null}
      {actionError ? (
        <div
          role="alert"
          className="mt-4 rounded-2xl border border-destructive/20 bg-destructive/5 p-4 text-sm text-destructive"
        >
          {actionError}
        </div>
      ) : null}

      <section className="mt-8 rounded-[2rem] border border-border bg-card p-6 shadow-sm sm:p-8">
        {stopped ? (
          <div className="rounded-xl bg-destructive/8 p-5 text-sm text-destructive">
            Đơn hàng đã{' '}
            {order.status === 'cancelled' ? 'được hủy' : 'hoàn trả'}.
          </div>
        ) : (
          <div className="grid gap-0 md:grid-cols-5">
            {steps.map(([title, copy, Icon], index) => {
              const complete = index <= rank;
              return (
                <div key={title} className="relative flex gap-4 md:block">
                  {index < steps.length - 1 ? (
                    <span
                      className={`absolute left-5 top-10 h-[calc(100%-1rem)] w-px md:left-1/2 md:top-5 md:h-px md:w-full ${index < rank ? 'bg-primary' : 'bg-border'}`}
                    />
                  ) : null}
                  <span
                    className={`relative z-10 flex size-10 shrink-0 items-center justify-center rounded-full md:mx-auto ${complete ? 'bg-primary text-primary-foreground' : 'bg-secondary text-muted-foreground'}`}
                  >
                    <Icon className="size-4" />
                  </span>
                  <div className="pb-8 pt-1 md:px-2 md:pb-0 md:pt-4 md:text-center">
                    <h2 className="text-sm font-semibold">{title}</h2>
                    <p className="mt-1 text-xs leading-5 text-muted-foreground">
                      {copy}
                    </p>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </section>

      <section className="mt-6 rounded-2xl border border-border bg-card p-6">
        <div className="flex items-center justify-between gap-4">
          <div>
            <p className="text-xs font-semibold uppercase tracking-[0.14em] text-accent">
              Hành trình giao hàng
            </p>
            <h2 className="mt-1 font-heading text-3xl font-semibold">
              {order.fulfillments.length > 1
                ? `${order.fulfillments.length} kiện hàng`
                : 'Thông tin vận chuyển'}
            </h2>
          </div>
          <Truck className="size-6 text-accent" />
        </div>
        <div className="mt-5 grid gap-4 md:grid-cols-2">
          {order.fulfillments.map((shipment) => (
            <article
              key={shipment.id}
              className="rounded-xl border border-border bg-secondary/40 p-4"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="font-mono text-xs font-semibold">
                  {shipment.shipmentNumber}
                  {shipment.shipmentType === 'exchange' ? ' (Đổi size)' : ''}
                </p>
                <Badge variant="outline">
                  {statusLabels[shipment.status] ?? shipment.status}
                </Badge>
              </div>
              <p className="mt-2 font-semibold">
                {shipment.carrier || 'Đang chọn đơn vị vận chuyển'}
              </p>
              <p className="mt-1 font-mono text-xs text-muted-foreground">
                {shipment.trackingNumber || 'Mã vận đơn sẽ được cập nhật sau'}
              </p>
              {shipment.codAmountCents ? (
                <p className="mt-1 text-xs text-muted-foreground">
                  Thu hộ COD kiện này: {formatVnd(shipment.codAmountCents)}
                </p>
              ) : null}
              {shipment.lastFailureReason ? (
                <p className="mt-2 rounded-lg bg-amber-50 px-2.5 py-1.5 text-xs text-amber-900">
                  Lưu ý giao hàng: {shipment.lastFailureReason}
                </p>
              ) : null}
              {shipment.items?.length ? (
                <ul className="mt-3 space-y-1 border-t border-border pt-2.5 text-xs text-muted-foreground">
                  {shipment.items.map((fi) => (
                    <li key={`${shipment.id}-${fi.sku}`} className="flex justify-between gap-2">
                      <span>
                        {fi.productName} ({fi.variantName})
                      </span>
                      <span className="font-medium text-foreground">
                        SL {fi.quantity}
                        {fi.deliveredQuantity > 0
                          ? ` · đã giao ${fi.deliveredQuantity}`
                          : fi.returnedQuantity > 0
                            ? ` · hoàn ${fi.returnedQuantity}`
                            : ''}
                      </span>
                    </li>
                  ))}
                </ul>
              ) : null}
              <p className="mt-3 text-xs text-muted-foreground">
                {shipment.estimatedDeliveryAt
                  ? `Dự kiến ${new Intl.DateTimeFormat('vi-VN', { dateStyle: 'long' }).format(new Date(shipment.estimatedDeliveryAt))}`
                  : 'Chưa có ngày giao dự kiến'}
              </p>
            </article>
          ))}
        </div>
      </section>

      {(order.cancelRequests?.length ||
        order.returns?.length ||
        order.refunds?.length) ? (
        <section className="mt-6 grid gap-4 md:grid-cols-3">
          {order.cancelRequests?.length ? (
            <div className="rounded-2xl border border-border bg-card p-5">
              <h2 className="font-heading text-xl font-semibold">
                Yêu cầu hủy đơn
              </h2>
              <div className="mt-3 space-y-2 text-xs">
                {order.cancelRequests.map((cr) => (
                  <div key={cr.id} className="rounded-xl bg-secondary/50 p-3">
                    <div className="flex justify-between font-semibold">
                      <span>{statusLabels[cr.status] ?? cr.status}</span>
                    </div>
                    <p className="mt-1 text-muted-foreground">
                      Lý do: {cr.reason}
                    </p>
                    {cr.decisionNote ? (
                      <p className="mt-1 text-foreground">
                        Phản hồi: {cr.decisionNote}
                      </p>
                    ) : null}
                  </div>
                ))}
              </div>
            </div>
          ) : null}
          {order.returns?.length ? (
            <div className="rounded-2xl border border-border bg-card p-5">
              <h2 className="font-heading text-xl font-semibold">
                Yêu cầu đổi trả 30 ngày
              </h2>
              <div className="mt-3 space-y-2 text-xs">
                {order.returns.map((ret) => (
                  <div key={ret.id} className="rounded-xl bg-secondary/50 p-3">
                    <div className="flex justify-between font-semibold">
                      <span className="font-mono">{ret.rmaNumber}</span>
                      <span>{statusLabels[ret.status] ?? ret.status}</span>
                    </div>
                    <p className="mt-1 text-muted-foreground">
                      {ret.type === 'exchange'
                        ? 'Đổi kích thước / mẫu'
                        : 'Trả hàng hoàn tiền'}{' '}
                      · {ret.reason}
                    </p>
                    {ret.refundAmountCents > 0 ? (
                      <p className="mt-1 font-medium text-emerald-700">
                        Dự kiến hoàn: {formatVnd(ret.refundAmountCents)}
                      </p>
                    ) : null}
                    {ret.inspectionNote ? (
                      <p className="mt-1 text-foreground">
                        Kiểm định: {ret.inspectionNote}
                      </p>
                    ) : null}
                  </div>
                ))}
              </div>
            </div>
          ) : null}
          {order.refunds?.length ? (
            <div className="rounded-2xl border border-border bg-card p-5">
              <h2 className="font-heading text-xl font-semibold">
                Tiến độ hoàn tiền
              </h2>
              <div className="mt-3 space-y-2 text-xs">
                {order.refunds.map((rf) => (
                  <div key={rf.id} className="rounded-xl bg-secondary/50 p-3">
                    <div className="flex justify-between font-semibold">
                      <span className="font-mono">{rf.refundNumber}</span>
                      <span>{statusLabels[rf.status] ?? rf.status}</span>
                    </div>
                    <p className="mt-1 font-semibold text-foreground">
                      {formatVnd(rf.amountCents)}
                    </p>
                    <p className="mt-1 text-muted-foreground">{rf.reason}</p>
                    {rf.failureMessage ? (
                      <p className="mt-1 text-destructive">
                        {rf.failureMessage}
                      </p>
                    ) : null}
                  </div>
                ))}
              </div>
            </div>
          ) : null}
        </section>
      ) : null}

      <section className="mt-6 grid gap-6 lg:grid-cols-[1fr_320px]">
        <div className="rounded-2xl border border-border bg-card p-6">
          <h2 className="font-heading text-3xl font-semibold">Sản phẩm</h2>
          <div className="mt-5 divide-y divide-border">
            {order.items.map((item) => (
              <div
                key={item.id}
                className="flex justify-between gap-5 py-4 first:pt-0 last:pb-0"
              >
                <div>
                  <p className="font-semibold">{item.productName}</p>
                  <p className="mt-1 text-xs text-muted-foreground">
                    {item.sku} · {item.variantName} · SL {item.quantity}
                  </p>
                </div>
                <strong>{formatVnd(item.totalCents)}</strong>
              </div>
            ))}
          </div>
        </div>
        <aside className="rounded-2xl bg-secondary/70 p-6">
          <h2 className="font-heading text-2xl font-semibold">
            Tổng thanh toán
          </h2>
          <dl className="mt-5 space-y-3 text-sm">
            <div className="flex justify-between">
              <dt>Tạm tính</dt>
              <dd>{formatVnd(order.subtotalCents)}</dd>
            </div>
            <div className="flex justify-between text-emerald-700">
              <dt>Ưu đãi</dt>
              <dd>-{formatVnd(order.discountTotalCents)}</dd>
            </div>
            <div className="flex justify-between">
              <dt>Giao hàng</dt>
              <dd>
                {order.shippingTotalCents
                  ? formatVnd(order.shippingTotalCents)
                  : 'Miễn phí'}
              </dd>
            </div>
            <div className="flex justify-between border-t border-border pt-4 text-base font-semibold">
              <dt>Tổng cộng</dt>
              <dd>{formatVnd(order.grandTotalCents)}</dd>
            </div>
          </dl>
        </aside>
      </section>

      {/* CANCEL REQUEST DIALOG */}
      <Dialog open={cancelOpen} onOpenChange={setCancelOpen}>
        <DialogContent className="sm:max-w-md">
          <form onSubmit={submitCancelRequest}>
            <DialogHeader>
              <DialogTitle className="font-heading text-2xl">
                Yêu cầu hủy đơn hàng
              </DialogTitle>
              <DialogDescription>
                Nếu đơn chưa được đóng gói tại kho, hệ thống sẽ hủy ngay và hoàn
                tồn/hoàn tiền tự động.
              </DialogDescription>
            </DialogHeader>
            <div className="py-4">
              <Label htmlFor="cancel-reason">Lý do hủy đơn</Label>
              <Textarea
                id="cancel-reason"
                required
                minLength={3}
                value={cancelReason}
                onChange={(e) => setCancelReason(e.target.value)}
                placeholder="Ví dụ: Đổi ý mua size khác hoặc thay đổi địa chỉ nhận"
                className="mt-2"
              />
            </div>
            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setCancelOpen(false)}
              >
                Đóng
              </Button>
              <Button type="submit" variant="destructive" disabled={busy}>
                {busy ? <LoaderCircle className="animate-spin" /> : null} Gửi
                yêu cầu hủy
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* RETURN / EXCHANGE DIALOG */}
      <Dialog open={returnOpen} onOpenChange={setReturnOpen}>
        <DialogContent className="sm:max-w-2xl">
          <form onSubmit={submitReturnRequest}>
            <DialogHeader>
              <DialogTitle className="font-heading text-2xl">
                Yêu cầu đổi size / trả hàng (30 ngày)
              </DialogTitle>
              <DialogDescription>
                {eligibility
                  ? `${eligibility.reason} (Còn ${eligibility.daysRemaining}/${eligibility.returnWindowDays} ngày).`
                  : ''}
              </DialogDescription>
            </DialogHeader>
            {eligibility ? (
              <div className="space-y-4 py-4">
                <div className="grid gap-4 sm:grid-cols-2">
                  <div>
                    <Label htmlFor="ret-type">Hình thức yêu cầu</Label>
                    <NativeSelect
                      id="ret-type"
                      value={returnType}
                      onChange={(e) =>
                        setReturnType(
                          e.target.value as 'exchange' | 'return_refund',
                        )
                      }
                      className="mt-2 w-full"
                    >
                      <NativeSelectOption value="exchange">
                        Đổi size / đổi màu miễn phí
                      </NativeSelectOption>
                      <NativeSelectOption value="return_refund">
                        Trả hàng hoàn tiền
                      </NativeSelectOption>
                    </NativeSelect>
                  </div>
                  <div>
                    <Label htmlFor="ret-reason">Lý do đổi trả</Label>
                    <Input
                      id="ret-reason"
                      required
                      minLength={3}
                      value={returnReason}
                      onChange={(e) => setReturnReason(e.target.value)}
                      placeholder="Ví dụ: Chật vai cần đổi lên size L"
                      className="mt-2 h-10"
                    />
                  </div>
                </div>

                <div className="max-h-64 space-y-2 overflow-y-auto rounded-xl border border-border p-3">
                  {eligibility.items.map((item) => (
                    <div
                      key={item.orderItemId}
                      className="space-y-2 rounded-lg border border-border bg-background p-3 text-xs"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div>
                          <p className="font-semibold text-foreground">
                            {item.productName} ({item.variantName})
                          </p>
                          <p className="text-muted-foreground">
                            Có thể đổi trả: {item.returnableQuantity} · Giá trị{' '}
                            {formatVnd(item.unitNetCents)}/sp
                          </p>
                        </div>
                        <Input
                          type="number"
                          aria-label={`Số lượng đổi trả ${item.sku}`}
                          min={0}
                          max={item.returnableQuantity}
                          disabled={item.returnableQuantity === 0}
                          value={selectedQty[item.orderItemId] ?? 0}
                          onChange={(e) =>
                            setSelectedQty((prev) => ({
                              ...prev,
                              [item.orderItemId]: Number(e.target.value),
                            }))
                          }
                          className="h-8 w-20"
                        />
                      </div>
                      {returnType === 'exchange' &&
                      (selectedQty[item.orderItemId] ?? 0) > 0 ? (
                        <div>
                          <Label
                            htmlFor={`ex-${item.orderItemId}`}
                            className="text-[11px]"
                          >
                            Chọn size/màu muốn đổi sang
                          </Label>
                          <NativeSelect
                            id={`ex-${item.orderItemId}`}
                            value={exchangeVariants[item.orderItemId] ?? ''}
                            onChange={(e) =>
                              setExchangeVariants((prev) => ({
                                ...prev,
                                [item.orderItemId]: e.target.value,
                              }))
                            }
                            className="mt-1 w-full"
                          >
                            {item.replacementOptions.map((opt) => (
                              <NativeSelectOption
                                key={opt.variantId}
                                value={opt.variantId}
                              >
                                {opt.color} / Size {opt.size} · còn{' '}
                                {opt.available} sp
                              </NativeSelectOption>
                            ))}
                          </NativeSelect>
                        </div>
                      ) : null}
                    </div>
                  ))}
                </div>

                <div>
                  <Label htmlFor="ret-note">Ghi chú thêm (tùy chọn)</Label>
                  <Textarea
                    id="ret-note"
                    value={returnNote}
                    onChange={(e) => setReturnNote(e.target.value)}
                    placeholder="Thời gian shipper lấy hàng thuận tiện hoặc mô tả tình trạng..."
                    className="mt-2"
                  />
                </div>
              </div>
            ) : null}
            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setReturnOpen(false)}
              >
                Đóng
              </Button>
              <Button
                type="submit"
                disabled={busy || !eligibility?.eligible}
              >
                {busy ? <LoaderCircle className="animate-spin" /> : null} Gửi
                yêu cầu đổi trả
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  );
}
