import type { Metadata } from 'next';
import Link from 'next/link';

import { SiteFooter } from '@/components/storefront/site-footer';
import { SiteHeader } from '@/components/storefront/site-header';
import { formatVnd } from '@/lib/catalog-data';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import { DEFAULT_STORE_SETTINGS, type PublicStoreSettings } from '@/lib/store-settings';

export const dynamic = 'force-dynamic';
export const metadata: Metadata = { title: 'Chính sách cửa hàng' };

export default async function PolicyPage() {
  const settings = await commerceServerRequest<PublicStoreSettings>('/settings/public').catch(
    () => DEFAULT_STORE_SETTINGS,
  );

  return (
    <main className="min-h-screen bg-background">
      <SiteHeader />
      <section className="mx-auto max-w-[1040px] px-4 py-12 sm:px-8">
        <p className="text-xs font-semibold uppercase tracking-[0.18em] text-accent">
          Chính sách đang công bố
        </p>
        <h1 className="mt-2 font-heading text-5xl font-semibold">
          {settings.storeName} · Giao hàng, Đổi trả & Bảo mật
        </h1>
        <p className="mt-3 text-sm text-muted-foreground">
          Các điều khoản đang áp dụng cho đơn hàng mới (phiên bản v{settings.version}). Các đơn hàng đã xác nhận luôn giữ nguyên chính sách tại thời điểm đặt hàng.
        </p>

        <div className="mt-10 space-y-6">
          <article id="giao-hang" className="rounded-2xl border border-border bg-card p-6">
            <h2 className="font-heading text-3xl font-semibold">Chính sách giao hàng</h2>
            <p className="mt-3 text-sm leading-7 text-muted-foreground">
              {settings.shippingPolicySummary}
            </p>
            <div className="mt-4 grid gap-3 sm:grid-cols-3 text-xs">
              <div className="rounded-xl bg-secondary/60 p-3.5">
                <p className="text-muted-foreground">Miễn phí giao chuẩn từ</p>
                <p className="mt-1 font-semibold">{formatVnd(settings.freeShippingThresholdCents)}</p>
              </div>
              <div className="rounded-xl bg-secondary/60 p-3.5">
                <p className="text-muted-foreground">Giao tiêu chuẩn</p>
                <p className="mt-1 font-semibold">
                  {formatVnd(settings.standardShippingFeeCents)} · {settings.standardEtaMinDays}–{settings.standardEtaMaxDays} ngày
                </p>
              </div>
              <div className="rounded-xl bg-secondary/60 p-3.5">
                <p className="text-muted-foreground">Giao hỏa tốc</p>
                <p className="mt-1 font-semibold">
                  {formatVnd(settings.expressShippingFeeCents)} · {settings.expressEtaMinDays}–{settings.expressEtaMaxDays} ngày
                </p>
              </div>
            </div>
          </article>

          <article id="doi-tra" className="rounded-2xl border border-border bg-card p-6">
            <h2 className="font-heading text-3xl font-semibold">
              Đổi size & Trả hàng ({settings.returnWindowDays} ngày)
            </h2>
            <p className="mt-3 text-sm leading-7 text-muted-foreground">
              {settings.returnPolicySummary}
            </p>
            <p className="mt-3 text-xs text-muted-foreground">
              Phí hoàn hàng tham khảo khi đổi ý: {formatVnd(settings.returnShippingFeeCents)} (miễn phí với lỗi sản xuất hoặc giao nhầm).
            </p>
          </article>

          <article id="dieu-khoan" className="rounded-2xl border border-border bg-card p-6">
            <h2 className="font-heading text-3xl font-semibold">Điều khoản mua hàng</h2>
            <p className="mt-3 text-sm leading-7 text-muted-foreground">
              {settings.termsPolicySummary}
            </p>
          </article>

          <article id="bao-mat" className="rounded-2xl border border-border bg-card p-6">
            <h2 className="font-heading text-3xl font-semibold">Bảo mật thông tin & Cookie</h2>
            <p className="mt-3 text-sm leading-7 text-muted-foreground">
              {settings.privacyPolicySummary}
            </p>
            <p className="mt-3 text-xs text-muted-foreground">
              Kênh hỗ trợ chính thức: {settings.hotline} ({settings.supportHours}) · {settings.supportEmail} · {settings.storeAddress}.
            </p>
          </article>
        </div>

        <div className="mt-8 flex flex-wrap gap-3">
          <Link href="/tra-cuu-don-hang" className="rounded-full bg-primary px-6 py-3 text-sm font-medium text-primary-foreground">
            Tra cứu đơn hàng
          </Link>
          <Link href="/san-pham" className="rounded-full border border-border px-6 py-3 text-sm font-medium">
            Quay lại mua sắm
          </Link>
        </div>
      </section>
      <SiteFooter />
    </main>
  );
}
