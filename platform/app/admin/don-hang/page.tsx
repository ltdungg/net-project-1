import Link from 'next/link';
import { Download, Search } from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Button, buttonVariants } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatVnd } from '@/lib/catalog-data';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import { cn } from '@/lib/utils';

export const dynamic = 'force-dynamic';

type AdminOrderPageResponse = {
  items: {
    id: string;
    orderNumber: string;
    recipientName: string;
    email: string;
    phone: string;
    status: string;
    paymentStatus: string;
    fulfillmentStatus: string;
    grandTotalCents: number;
    createdAt: number;
  }[];
  total: number;
  filteredGrandTotalCents: number;
  summaryCounts: {
    all: number;
    processing: number;
    shipped: number;
    delivered: number;
    attention: number;
  };
  limit: number;
  offset: number;
  hasMore: boolean;
};

function scalar(value: string | string[] | undefined) {
  return Array.isArray(value) ? value[0] : value;
}

export default async function AdminOrdersPage({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const params = await searchParams;
  const q = scalar(params.q)?.trim() ?? '';
  const status = scalar(params.status)?.trim() ?? '';
  const paymentStatus = scalar(params.paymentStatus)?.trim() ?? '';
  const from = scalar(params.from)?.trim() ?? '';
  const to = scalar(params.to)?.trim() ?? '';
  const page = Math.max(1, Number(scalar(params.page) ?? 1) || 1);
  const limit = 25;
  const offset = (page - 1) * limit;

  const qs = new URLSearchParams();
  if (q) qs.set('q', q);
  if (status) qs.set('status', status);
  if (paymentStatus) qs.set('paymentStatus', paymentStatus);
  if (from) qs.set('from', from);
  if (to) qs.set('to', to);
  qs.set('limit', String(limit));
  qs.set('offset', String(offset));

  const data = await commerceServerRequest<AdminOrderPageResponse>(
    `/admin/orders?${qs}`,
  );

  const exportParams = new URLSearchParams();
  if (q) exportParams.set('q', q);
  if (status) exportParams.set('status', status);
  if (paymentStatus) exportParams.set('paymentStatus', paymentStatus);
  if (from) exportParams.set('from', from);
  if (to) exportParams.set('to', to);
  const exportHref = `/api/commerce/admin/orders/export${exportParams.toString() ? `?${exportParams}` : ''}`;

  const pageHref = (targetPage: number) => {
    const next = new URLSearchParams();
    if (q) next.set('q', q);
    if (status) next.set('status', status);
    if (paymentStatus) next.set('paymentStatus', paymentStatus);
    if (from) next.set('from', from);
    if (to) next.set('to', to);
    next.set('page', String(targetPage));
    return `/admin/don-hang?${next}`;
  };

  return (
    <>
      <PageHeader
        title="Đơn hàng"
        description="Tìm kiếm theo mã đơn, khách hàng, SĐT; lọc theo trạng thái và ngày đặt; xuất đúng phạm vi đang chọn."
        action={
          <Button
            nativeButton={false}
            variant="outline"
            render={<Link href={exportHref} />}
          >
            <Download /> Xuất CSV ({data.total} đơn)
          </Button>
        }
      />

      <div className="mb-5 grid gap-3 sm:grid-cols-4">
        {[
          ['Tất cả đơn', data.summaryCounts.all, ''],
          ['Cần xử lý', data.summaryCounts.processing, 'processing'],
          ['Đang giao', data.summaryCounts.shipped, 'shipped'],
          ['Chờ TT / Hủy / Hoàn', data.summaryCounts.attention, 'cancelled'],
        ].map(([label, value, filterVal]) => (
          <Link
            key={String(label)}
            href={
              filterVal
                ? `/admin/don-hang?status=${filterVal}`
                : '/admin/don-hang'
            }
            className={cn(
              'rounded-xl bg-card p-4 text-left shadow-sm transition hover:ring-1 hover:ring-primary/30',
              status === String(filterVal) && 'ring-2 ring-primary',
            )}
          >
            <span className="text-xs text-muted-foreground">
              {String(label)}
            </span>
            <strong className="mt-1 block font-heading text-3xl">
              {Number(value).toLocaleString('vi-VN')}
            </strong>
          </Link>
        ))}
      </div>

      <div className="rounded-2xl bg-card p-5 shadow-sm">
        <form className="mb-5 grid gap-3 lg:grid-cols-[minmax(220px,1fr)_170px_170px_150px_150px_auto]">
          <div className="relative">
            <Search className="absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
            <Input
              name="q"
              defaultValue={q}
              placeholder="Mã đơn, tên khách, email, SĐT…"
              aria-label="Tìm kiếm đơn hàng"
              className="h-10 pl-9"
            />
          </div>
          <select
            name="status"
            defaultValue={status}
            aria-label="Lọc trạng thái đơn"
            className="h-10 rounded-lg border border-border bg-background px-3 text-sm"
          >
            <option value="">Mọi trạng thái</option>
            <option value="pending_payment">Chờ thanh toán</option>
            <option value="confirmed">Đã xác nhận</option>
            <option value="processing">Đang xử lý</option>
            <option value="ready_to_ship">Chờ lấy hàng</option>
            <option value="shipped">Đang giao</option>
            <option value="delivered">Đã giao</option>
            <option value="cancelled">Đã hủy</option>
            <option value="returned">Hoàn trả</option>
          </select>
          <select
            name="paymentStatus"
            defaultValue={paymentStatus}
            aria-label="Lọc trạng thái thanh toán"
            className="h-10 rounded-lg border border-border bg-background px-3 text-sm"
          >
            <option value="">Mọi thanh toán</option>
            <option value="pending">Chờ thanh toán</option>
            <option value="cod_pending">COD chờ thu</option>
            <option value="cod_collected">COD đã thu hộ</option>
            <option value="paid">Đã thanh toán</option>
            <option value="refund_pending">Chờ hoàn tiền</option>
            <option value="partially_refunded">Hoàn một phần</option>
            <option value="refunded">Đã hoàn tiền</option>
            <option value="failed">Thất bại</option>
          </select>
          <Input
            name="from"
            type="date"
            defaultValue={from}
            aria-label="Từ ngày"
            className="h-10"
          />
          <Input
            name="to"
            type="date"
            defaultValue={to}
            aria-label="Đến ngày"
            className="h-10"
          />
          <div className="flex gap-2">
            <Button type="submit" className="h-10">
              Lọc đơn
            </Button>
            {q || status || paymentStatus || from || to ? (
              <Button
                nativeButton={false}
                type="button"
                variant="ghost"
                className="h-10"
                render={<Link href="/admin/don-hang" />}
              >
                Xóa
              </Button>
            ) : null}
          </div>
        </form>

        <div className="mb-3 flex flex-wrap items-center justify-between gap-2 text-xs text-muted-foreground">
          <span>
            Tổng kết quả khớp điều kiện:{' '}
            <strong className="text-foreground">
              {data.total.toLocaleString('vi-VN')} đơn
            </strong>{' '}
            · Tổng giá trị:{' '}
            <strong className="text-foreground">
              {formatVnd(data.filteredGrandTotalCents)}
            </strong>
          </span>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full min-w-[920px] text-left text-sm">
            <thead className="bg-secondary/70 text-xs text-muted-foreground">
              <tr>
                <th className="rounded-l-xl px-4 py-3 font-medium">Mã đơn</th>
                <th className="px-4 py-3 font-medium">Khách hàng</th>
                <th className="px-4 py-3 font-medium">Thời gian</th>
                <th className="px-4 py-3 font-medium">Thanh toán</th>
                <th className="px-4 py-3 font-medium">Đơn hàng</th>
                <th className="rounded-r-xl px-4 py-3 text-right font-medium">
                  Tổng
                </th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((order) => (
                <tr
                  key={order.id}
                  className="border-b border-border last:border-0"
                >
                  <td className="px-4 py-4 font-mono text-xs font-semibold">
                    <Link
                      href={`/admin/don-hang/${order.id}`}
                      className="text-accent underline-offset-4 hover:underline"
                    >
                      {order.orderNumber}
                    </Link>
                  </td>
                  <td className="px-4 py-4">
                    <p className="font-semibold">{order.recipientName}</p>
                    <p className="text-xs text-muted-foreground">
                      {order.email} · {order.phone}
                    </p>
                  </td>
                  <td className="px-4 py-4 text-muted-foreground">
                    {new Intl.DateTimeFormat('vi-VN', {
                      dateStyle: 'short',
                      timeStyle: 'short',
                    }).format(new Date(order.createdAt))}
                  </td>
                  <td className="px-4 py-4">
                    <StatusBadge status={order.paymentStatus} />
                  </td>
                  <td className="px-4 py-4">
                    <StatusBadge status={order.status} />
                  </td>
                  <td className="px-4 py-4 text-right font-semibold">
                    {formatVnd(order.grandTotalCents)}
                  </td>
                </tr>
              ))}
              {!data.items.length ? (
                <tr>
                  <td
                    colSpan={6}
                    className="py-12 text-center text-muted-foreground"
                  >
                    Không tìm thấy đơn hàng phù hợp bộ lọc.
                  </td>
                </tr>
              ) : null}
            </tbody>
          </table>
        </div>

        <div className="mt-4 flex items-center justify-between gap-3 text-sm">
          <p className="text-muted-foreground">
            Hiển thị {offset + (data.items.length ? 1 : 0)}–
            {offset + data.items.length} / {data.total} đơn hàng
          </p>
          <div className="flex gap-2">
            <Link
              href={page > 1 ? pageHref(page - 1) : '#'}
              aria-disabled={page <= 1}
              className={cn(
                buttonVariants({ variant: 'outline' }),
                page <= 1 && 'pointer-events-none opacity-50',
              )}
            >
              Trang trước
            </Link>
            <Link
              href={data.hasMore ? pageHref(page + 1) : '#'}
              aria-disabled={!data.hasMore}
              className={cn(
                buttonVariants({ variant: 'outline' }),
                !data.hasMore && 'pointer-events-none opacity-50',
              )}
            >
              Trang sau
            </Link>
          </div>
        </div>
      </div>
    </>
  );
}
