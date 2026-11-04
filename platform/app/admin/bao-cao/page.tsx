import Link from 'next/link';
import {
  CheckCircle2,
  Download,
  Scale,
  TrendingUp,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { requireManagementRole } from '@/lib/admin-auth';
import { formatVnd } from '@/lib/catalog-data';
import { commerceServerRequest } from '@/lib/commerce-api-server';

export const dynamic = 'force-dynamic';

type ReconciliationResponse = {
  period: { from: string; to: string; days: number; timeZone: string };
  ordersCount: number;
  cancelledOrdersCount: number;
  grossMerchandiseCents: number;
  itemDiscountCents: number;
  netMerchandiseCents: number;
  shippingFeeCents: number;
  grossOrderTotalCents: number;
  promoDiscountCents: number;
  promoShippingDiscountCents: number;
  returnedMerchandiseCents: number;
  refundedSucceededCents: number;
  refundPendingCents: number;
  collectedOnlineCents: number;
  codCollectedPendingRemittanceCents: number;
  codRemittedCents: number;
  codCarrierFeeCents: number;
  codVarianceCents: number;
  netCashCollectedCents: number;
  uncollectedReceivableCents: number;
  reconciliation: {
    productNetSalesCents: number;
    orderNetMerchandiseCents: number;
    unexplainedVarianceCents: number;
  };
  recognitionPolicy: string;
  dailySeries: { date: string; orders: number; paidOrders: number; netRevenueCents: number }[];
  topProducts: { productId: string | null; productName: string; quantity: number; itemRevenueCents: number }[];
};

function scalar(value: string | string[] | undefined) {
  return Array.isArray(value) ? value[0] : value;
}

export default async function ReportsPage({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  await requireManagementRole();
  const params = await searchParams;
  const from = scalar(params.from)?.trim() ?? '';
  const to = scalar(params.to)?.trim() ?? '';

  const qs = new URLSearchParams();
  if (from) qs.set('from', from);
  if (to) qs.set('to', to);
  const querySuffix = qs.toString() ? `?${qs}` : '';

  const report = await commerceServerRequest<ReconciliationResponse>(
    `/admin/reports/reconciliation${querySuffix}`,
  );

  const exportUrl = `/api/commerce/admin/reports/export?from=${encodeURIComponent(report.period.from)}&to=${encodeURIComponent(report.period.to)}`;
  const maxDaily = Math.max(
    1,
    ...report.dailySeries.map((d) => Number(d.netRevenueCents)),
  );

  return (
    <>
      <PageHeader
        title="Báo cáo doanh thu &amp; Đối soát"
        description={`Kỳ ${report.period.from} → ${report.period.to} (${report.period.days} ngày · ${report.period.timeZone}).`}
        action={
          <Button
            nativeButton={false}
            variant="outline"
            render={<Link href={exportUrl} />}
          >
            <Download /> Xuất CSV đối soát
          </Button>
        }
      />

      <form className="mb-5 flex flex-wrap items-end gap-3 rounded-2xl bg-card p-4 shadow-sm">
        <div>
          <label htmlFor="rep-from" className="block text-xs font-medium text-muted-foreground">
            Từ ngày
          </label>
          <Input
            id="rep-from"
            name="from"
            type="date"
            defaultValue={report.period.from}
            className="mt-1 h-9 w-44"
          />
        </div>
        <div>
          <label htmlFor="rep-to" className="block text-xs font-medium text-muted-foreground">
            Đến ngày
          </label>
          <Input
            id="rep-to"
            name="to"
            type="date"
            defaultValue={report.period.to}
            className="mt-1 h-9 w-44"
          />
        </div>
        <Button type="submit" size="sm" className="h-9">
          Xem kỳ báo cáo
        </Button>
        <Button
          nativeButton={false}
          type="button"
          size="sm"
          variant="ghost"
          className="h-9"
          render={<Link href="/admin/bao-cao" />}
        >
          Mặc định 30 ngày
        </Button>
      </form>

      {/* Top KPIs */}
      <section className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Tiền hàng thuần (Sau giảm giá)
          </p>
          <strong className="mt-2 block font-heading text-3xl">
            {formatVnd(report.netMerchandiseCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            Gộp {formatVnd(report.grossMerchandiseCents)} − Giảm{' '}
            {formatVnd(report.itemDiscountCents)}
          </p>
        </div>
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Phí giao hàng &amp; Tổng đơn
          </p>
          <strong className="mt-2 block font-heading text-3xl">
            {formatVnd(report.grossOrderTotalCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            Phí giao {formatVnd(report.shippingFeeCents)} ·{' '}
            {report.ordersCount} đơn ({report.cancelledOrdersCount} hủy)
          </p>
        </div>
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <p className="text-xs uppercase tracking-wider text-muted-foreground">
            Tiền mặt thực thu ròng
          </p>
          <strong className="mt-2 block font-heading text-3xl text-emerald-700">
            {formatVnd(report.netCashCollectedCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            TT {formatVnd(report.collectedOnlineCents)} + COD về ví{' '}
            {formatVnd(report.codRemittedCents)} − Hoàn{' '}
            {formatVnd(report.refundedSucceededCents)}
          </p>
        </div>
        <div className="rounded-2xl bg-card p-5 shadow-sm">
          <div className="flex items-center justify-between">
            <p className="text-xs uppercase tracking-wider text-muted-foreground">
              Chênh lệch Sản phẩm ↔ Đơn
            </p>
            {report.reconciliation.unexplainedVarianceCents === 0 ? (
              <CheckCircle2 className="size-4 text-emerald-600" />
            ) : null}
          </div>
          <strong
            className={`mt-2 block font-heading text-3xl ${
              report.reconciliation.unexplainedVarianceCents === 0
                ? 'text-emerald-700'
                : 'text-destructive'
            }`}
          >
            {formatVnd(report.reconciliation.unexplainedVarianceCents)}
          </strong>
          <p className="mt-1 text-xs text-muted-foreground">
            COD chờ ĐVVC chuyển: {formatVnd(report.codCollectedPendingRemittanceCents)}
          </p>
        </div>
      </section>

      {/* Reconciliation Bridge + Recognition Policy */}
      <section className="mt-5 grid gap-5 xl:grid-cols-[1.15fr_0.85fr]">
        <div className="rounded-2xl bg-card p-6 shadow-sm">
          <h2 className="flex items-center gap-2 font-heading text-2xl font-semibold">
            <Scale className="size-5 text-accent" /> Bảng giải trình &amp; Đối soát kỳ
          </h2>
          <dl className="mt-4 divide-y divide-border text-sm">
            {[
              ['1. Tiền hàng gộp (đơn giá × số lượng, loại đơn hủy)', formatVnd(report.grossMerchandiseCents)],
              ['2. Giảm giá khuyến mãi phân bổ xuống sản phẩm', `-${formatVnd(report.itemDiscountCents)}`],
              ['3. Doanh số thuần sản phẩm (= 1 − 2)', formatVnd(report.reconciliation.productNetSalesCents)],
              ['4. Tiền hàng thuần tổng hợp theo đơn hàng', formatVnd(report.reconciliation.orderNetMerchandiseCents)],
              ['5. Phí giao hàng thu khách (tách riêng doanh thu hàng)', formatVnd(report.shippingFeeCents)],
              ['6. Tổng giá trị đơn phát sinh (= 4 + 5)', formatVnd(report.grossOrderTotalCents)],
              ['7. Hàng trả lại hoàn tiền đã chốt', `-${formatVnd(report.returnedMerchandiseCents)}`],
              ['8. Đã thu qua cổng trực tuyến (captured_at)', formatVnd(report.collectedOnlineCents)],
              ['9. COD ĐVVC đã thu hộ · Chờ chuyển về cửa hàng', formatVnd(report.codCollectedPendingRemittanceCents)],
              ['10. COD ĐVVC đã chuyển về ví cửa hàng (reconciled_at)', formatVnd(report.codRemittedCents)],
              ['11. Đã hoàn tiền thành công (processed_at)', `-${formatVnd(report.refundedSucceededCents)}`],
              ['12. Yêu cầu hoàn tiền đang chờ xử lý / lỗi', formatVnd(report.refundPendingCents)],
              ['13. Công nợ đơn chưa thu (chờ thanh toán / COD chưa giao)', formatVnd(report.uncollectedReceivableCents)],
            ].map(([label, val]) => (
              <div key={String(label)} className="flex justify-between gap-4 py-2.5">
                <dt className="text-muted-foreground">{label}</dt>
                <dd className="font-semibold text-foreground">{val}</dd>
              </div>
            ))}
          </dl>
          <p className="mt-4 rounded-xl bg-secondary/70 p-3 text-xs leading-5 text-muted-foreground">
            <strong>Quy tắc ghi nhận theo ngày:</strong> {report.recognitionPolicy}
          </p>
        </div>

        <div className="space-y-5">
          <div className="rounded-2xl bg-card p-6 shadow-sm">
            <h2 className="flex items-center gap-2 font-heading text-2xl font-semibold">
              <TrendingUp className="size-5 text-accent" /> Doanh thu thực thu theo ngày
            </h2>
            <div className="mt-6 flex h-52 items-end gap-1.5 border-b border-border">
              {report.dailySeries.map((day) => (
                <div
                  key={day.date}
                  title={`${day.date}: ${formatVnd(day.netRevenueCents)} (${day.orders} đơn)`}
                  className="flex-1 rounded-t bg-primary/75 transition hover:bg-accent"
                  style={{
                    height: `${Math.max(4, (day.netRevenueCents / maxDaily) * 100)}%`,
                  }}
                />
              ))}
            </div>
            <div className="mt-2 flex justify-between text-[11px] text-muted-foreground">
              <span>{report.period.from}</span>
              <span>{report.period.to}</span>
            </div>
          </div>

          <div className="rounded-2xl bg-card p-6 shadow-sm">
            <h2 className="font-heading text-2xl font-semibold">
              Top sản phẩm (Tiền hàng thuần sau giảm giá)
            </h2>
            <div className="mt-4 divide-y divide-border text-sm">
              {report.topProducts.map((p) => (
                <div key={p.productName} className="flex justify-between gap-3 py-2.5">
                  <div>
                    <p className="font-medium">{p.productName}</p>
                    <p className="text-xs text-muted-foreground">
                      Số lượng: {p.quantity}
                    </p>
                  </div>
                  <strong>{formatVnd(p.itemRevenueCents)}</strong>
                </div>
              ))}
              {!report.topProducts.length ? (
                <p className="py-6 text-center text-xs text-muted-foreground">
                  Chưa có đơn phát sinh trong khoảng thời gian đã chọn.
                </p>
              ) : null}
            </div>
          </div>
        </div>
      </section>
    </>
  );
}
