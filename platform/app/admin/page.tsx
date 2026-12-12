import Link from 'next/link';
import {
  AlertTriangle,
  ArrowRight,
  CalendarDays,
  CircleCheck,
  CircleDollarSign,
  PackageOpen,
  Plus,
  RotateCcw,
  ShoppingBag,
  Sparkles,
  TrendingUp,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { requireManagementRole } from '@/lib/admin-auth';
import { formatVnd } from '@/lib/catalog-data';
import { commerceServerRequest } from '@/lib/commerce-api-server';

export const dynamic = 'force-dynamic';

type ReconciliationOverview = {
  period: { from: string; to: string; days: number };
  ordersCount: number;
  netMerchandiseCents: number;
  shippingFeeCents: number;
  netCashCollectedCents: number;
  codCollectedPendingRemittanceCents: number;
  reconciliation: { unexplainedVarianceCents: number };
  dailySeries: { date: string; orders: number; netRevenueCents: number }[];
  topProducts: { productName: string; quantity: number; itemRevenueCents: number }[];
};

type NavSummary = {
  pendingOrders: number;
  pendingCancelRequests: number;
  lowStockAndShortages: number;
  openReturns: number;
  pendingRefunds: number;
  pendingCodCollections: number;
};

type OrderSummaryPage = {
  items: {
    id: string;
    orderNumber: string;
    recipientName: string;
    email: string;
    status: string;
    paymentStatus: string;
    grandTotalCents: number;
    createdAt: number;
  }[];
};

type InventoryData = {
  items: {
    id: string;
    sku: string;
    product: string;
    warehouseCode: string;
    color: string;
    size: string;
    onHand: number;
    reserved: number;
    reorderPoint: number;
    atp: number;
  }[];
};

export default async function AdminDashboard() {
  await requireManagementRole();
  const [report, navSummary, ordersRes, inventoryRes] = await Promise.all([
    commerceServerRequest<ReconciliationOverview>('/admin/reports/reconciliation'),
    commerceServerRequest<NavSummary>('/admin/nav-summary').catch(
      (): NavSummary => ({
        pendingOrders: 0,
        pendingCancelRequests: 0,
        lowStockAndShortages: 0,
        openReturns: 0,
        pendingRefunds: 0,
        pendingCodCollections: 0,
      }),
    ),
    commerceServerRequest<OrderSummaryPage>('/admin/orders?limit=6'),
    commerceServerRequest<InventoryData>('/admin/inventory').catch(
      (): InventoryData => ({ items: [] }),
    ),
  ]);

  const todayLabel = new Intl.DateTimeFormat('vi-VN', {
    weekday: 'long',
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    timeZone: 'Asia/Ho_Chi_Minh',
  }).format(new Date());

  const recentDaily = report.dailySeries.slice(-14);
  const maxDaily = Math.max(1, ...recentDaily.map((d) => Number(d.netRevenueCents)));
  const lowStockRows = inventoryRes.items
    .filter((row) => row.onHand - row.reserved <= row.reorderPoint)
    .slice(0, 4);

  const kpiCards = [
    {
      label: 'Tiền hàng thuần (30 ngày)',
      value: formatVnd(report.netMerchandiseCents),
      sub: `Phí giao ${formatVnd(report.shippingFeeCents)}`,
      Icon: TrendingUp,
    },
    {
      label: 'Thực thu ròng',
      value: formatVnd(report.netCashCollectedCents),
      sub: `COD chờ ĐVVC chuyển ${formatVnd(report.codCollectedPendingRemittanceCents)}`,
      Icon: CircleDollarSign,
    },
    {
      label: 'Đơn phát sinh trong kỳ',
      value: new Intl.NumberFormat('vi-VN').format(report.ordersCount),
      sub: `${navSummary.pendingOrders} đơn chờ xử lý`,
      Icon: ShoppingBag,
    },
    {
      label: 'Độ khớp sản phẩm ↔ đơn',
      value: formatVnd(report.reconciliation.unexplainedVarianceCents),
      sub: 'Khớp số liệu đối soát',
      Icon: CircleCheck,
    },
  ];

  const priorities = [
    {
      href: '/admin/don-hang?status=processing',
      Icon: PackageOpen,
      title: `${navSummary.pendingOrders} đơn cần xử lý / đóng gói`,
      sub: `${navSummary.pendingCancelRequests} yêu cầu hủy chờ duyệt`,
    },
    {
      href: '/admin/ton-kho',
      Icon: AlertTriangle,
      title: `${navSummary.lowStockAndShortages} cảnh báo tồn kho & thiếu kiểm kê`,
      sub: 'Theo dõi tồn an toàn và phiếu điều chuyển',
    },
    {
      href: '/admin/doi-tra',
      Icon: RotateCcw,
      title: `${navSummary.openReturns} yêu cầu đổi trả 30 ngày`,
      sub: `${navSummary.pendingRefunds} lệnh hoàn tiền chờ duyệt / xử lý`,
    },
    {
      href: '/admin/tai-chinh',
      Icon: CircleDollarSign,
      title: `${navSummary.pendingCodCollections} kiện COD ĐVVC đã thu chờ chuyển`,
      sub: 'Đối soát lô COD về ví cửa hàng',
    },
  ];

  return (
    <>
      <PageHeader
        eyebrow={todayLabel}
        title="Bảng điều hành cửa hàng"
        description={`Dữ liệu trực tiếp kỳ ${report.period.from} → ${report.period.to} (Asia/Ho_Chi_Minh).`}
        action={
          <div className="flex flex-wrap gap-2">
            <Button
              nativeButton={false}
              variant="outline"
              className="rounded-full bg-card"
              render={<Link href="/admin/bao-cao" />}
            >
              <CalendarDays /> {report.period.from} – {report.period.to}
            </Button>
            <Button
              nativeButton={false}
              className="rounded-full"
              render={<Link href="/admin/san-pham/moi" />}
            >
              <Plus /> Thêm sản phẩm
            </Button>
          </div>
        }
      />

      <Link
        href="/admin/ai"
        className="group mb-5 flex flex-col justify-between gap-5 overflow-hidden rounded-2xl bg-primary p-5 text-primary-foreground shadow-sm sm:flex-row sm:items-center sm:p-6"
      >
        <div className="flex items-start gap-4">
          <span className="flex size-11 shrink-0 items-center justify-center rounded-full bg-white/10 text-accent">
            <Sparkles className="size-5" />
          </span>
          <div>
            <p className="text-xs font-semibold uppercase tracking-[0.14em] text-accent">
              Trợ lý cửa hàng
            </p>
            <h2 className="mt-1 font-heading text-2xl font-semibold">
              Hỏi dữ liệu cửa hàng theo thời gian thực
            </h2>
            <p className="mt-1 text-xs text-primary-foreground/65 sm:text-sm">
              Tổng hợp đơn, tồn kho, doanh thu, khuyến mãi và chính sách cửa
              hàng hiện hành.
            </p>
          </div>
        </div>
        <span className="flex items-center gap-2 text-sm font-semibold">
          Mở trợ lý{' '}
          <ArrowRight className="size-4 transition-transform group-hover:translate-x-1" />
        </span>
      </Link>

      <section className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        {kpiCards.map(({ label, value, sub, Icon }) => (
          <Card key={label} className="border-0 bg-card shadow-sm">
            <CardHeader className="flex-row items-center justify-between space-y-0 pb-2">
              <CardTitle className="text-xs font-medium uppercase tracking-wider text-muted-foreground">
                {label}
              </CardTitle>
              <span className="flex size-8 items-center justify-center rounded-full bg-secondary text-primary">
                <Icon className="size-4" />
              </span>
            </CardHeader>
            <CardContent>
              <strong className="font-heading text-3xl font-semibold tracking-tight">
                {value}
              </strong>
              <p className="mt-2 text-xs text-muted-foreground">{sub}</p>
            </CardContent>
          </Card>
        ))}
      </section>

      <section className="mt-5 grid gap-5 xl:grid-cols-[1.4fr_.6fr]">
        <Card className="border-0 bg-card shadow-sm">
          <CardHeader className="flex-row items-center justify-between">
            <div>
              <CardTitle>Doanh thu thực thu theo ngày (14 ngày gần nhất)</CardTitle>
              <p className="mt-1 text-xs text-muted-foreground">
                Tính theo đơn đã thanh toán trên múi giờ Asia/Ho_Chi_Minh
              </p>
            </div>
            <Button
              nativeButton={false}
              variant="ghost"
              size="sm"
              render={<Link href="/admin/bao-cao" />}
            >
              Xem báo cáo <ArrowRight />
            </Button>
          </CardHeader>
          <CardContent>
            <div className="flex h-64 items-end gap-2 border-b border-border pt-6">
              {recentDaily.map((day) => (
                <div
                  key={day.date}
                  title={`${day.date}: ${formatVnd(day.netRevenueCents)}`}
                  className="group relative flex-1 rounded-t-md bg-primary/18 transition-colors hover:bg-accent"
                  style={{
                    height: `${Math.max(4, (day.netRevenueCents / maxDaily) * 100)}%`,
                  }}
                />
              ))}
            </div>
            <div className="mt-3 flex justify-between text-[11px] text-muted-foreground">
              <span>{recentDaily[0]?.date ?? ''}</span>
              <span>{recentDaily[recentDaily.length - 1]?.date ?? ''}</span>
            </div>
          </CardContent>
        </Card>

        <Card className="border-0 bg-primary text-primary-foreground shadow-sm">
          <CardHeader>
            <CardTitle className="text-primary-foreground">
              Việc cần xử lý (dữ liệu thực tế)
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-3">
            {priorities.map((p) => (
              <Link
                key={p.href + p.title}
                href={p.href}
                className="group flex gap-3 rounded-xl bg-white/8 p-3 transition-colors hover:bg-white/14"
              >
                <p.Icon className="mt-0.5 size-4 shrink-0 text-accent" />
                <div>
                  <p className="text-sm font-semibold">{p.title}</p>
                  <p className="mt-0.5 text-xs text-primary-foreground/65">
                    {p.sub}
                  </p>
                </div>
                <ArrowRight className="ml-auto size-4 self-center text-primary-foreground/40 transition-transform group-hover:translate-x-0.5" />
              </Link>
            ))}
          </CardContent>
        </Card>
      </section>

      <section className="mt-5 grid gap-5 xl:grid-cols-[1.3fr_.7fr]">
        <Card className="border-0 bg-card shadow-sm">
          <CardHeader className="flex-row items-center justify-between">
            <CardTitle>Đơn hàng gần nhất</CardTitle>
            <Button
              nativeButton={false}
              variant="ghost"
              size="sm"
              render={<Link href="/admin/don-hang" />}
            >
              Tất cả <ArrowRight />
            </Button>
          </CardHeader>
          <CardContent className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="text-xs text-muted-foreground">
                <tr>
                  <th className="pb-3 font-medium">Đơn</th>
                  <th className="pb-3 font-medium">Khách hàng</th>
                  <th className="pb-3 font-medium">Trạng thái</th>
                  <th className="pb-3 font-medium">Thanh toán</th>
                  <th className="pb-3 text-right font-medium">Tổng</th>
                </tr>
              </thead>
              <tbody>
                {ordersRes.items.map((order) => (
                  <tr key={order.id} className="border-t border-border">
                    <td className="py-3 font-mono text-xs font-semibold">
                      <Link
                        href={`/admin/don-hang/${order.id}`}
                        className="hover:underline"
                      >
                        {order.orderNumber}
                      </Link>
                    </td>
                    <td className="py-3">
                      <p className="font-medium">{order.recipientName}</p>
                      <p className="text-xs text-muted-foreground">
                        {new Intl.DateTimeFormat('vi-VN', {
                          dateStyle: 'short',
                          timeStyle: 'short',
                        }).format(new Date(order.createdAt))}
                      </p>
                    </td>
                    <td className="py-3">
                      <StatusBadge status={order.status} />
                    </td>
                    <td className="py-3">
                      <StatusBadge status={order.paymentStatus} />
                    </td>
                    <td className="py-3 text-right font-semibold">
                      {formatVnd(order.grandTotalCents)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </CardContent>
        </Card>

        <Card className="border-0 bg-card shadow-sm">
          <CardHeader>
            <CardTitle>Cảnh báo tồn kho</CardTitle>
          </CardHeader>
          <CardContent className="space-y-3">
            {lowStockRows.map((row) => (
              <div key={row.id} className="rounded-xl bg-amber-50 p-3">
                <div className="flex items-center justify-between gap-3">
                  <div>
                    <p className="text-sm font-semibold">{row.product}</p>
                    <p className="text-xs text-muted-foreground">
                      {row.sku} · {row.warehouseCode} · {row.color}/{row.size}
                    </p>
                  </div>
                  <span className="text-sm font-bold text-amber-800">
                    ATP {row.atp}
                  </span>
                </div>
              </div>
            ))}
            {!lowStockRows.length ? (
              <p className="py-6 text-center text-xs text-muted-foreground">
                Không có SKU nào dưới ngưỡng bổ sung.
              </p>
            ) : null}
            <Button
              nativeButton={false}
              variant="ghost"
              className="w-full rounded-full"
              render={<Link href="/admin/ton-kho" />}
            >
              Xem toàn bộ tồn kho <ArrowRight />
            </Button>
          </CardContent>
        </Card>
      </section>
    </>
  );
}
