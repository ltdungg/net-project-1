'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import {
  ChevronLeft,
  ChevronRight,
  Download,
  LoaderCircle,
  Pencil,
  Search,
} from 'lucide-react';

import { CatalogErrorBanner } from '@/components/storefront/catalog-error-banner';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { type CatalogProduct, formatVnd } from '@/lib/catalog-data';
import { commerceRequest } from '@/lib/commerce-api-client';

type PagedProducts = {
  items: CatalogProduct[];
  total: number;
  limit: number;
  offset: number;
  hasMore: boolean;
  statusCounts: Record<string, number>;
};

const statusBadgeMap: Record<
  string,
  { label: string; className: string }
> = {
  draft: { label: 'Bản nháp', className: 'bg-slate-100 text-slate-700' },
  active: { label: 'Đang bán', className: 'bg-emerald-50 text-emerald-700' },
  discontinued: {
    label: 'Ngừng kinh doanh',
    className: 'bg-amber-50 text-amber-800',
  },
  archived: { label: 'Lưu trữ', className: 'bg-rose-50 text-rose-700' },
};

export function AdminProductsClient({ canManage }: { canManage: boolean }) {
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState('');
  const [category, setCategory] = useState('');
  const [page, setPage] = useState(1);
  const pageSize = 25;

  const [data, setData] = useState<PagedProducts | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;
    const qs = new URLSearchParams({
      limit: String(pageSize),
      offset: String((page - 1) * pageSize),
    });
    if (search.trim()) qs.set('search', search.trim());
    if (status) qs.set('status', status);
    if (category) qs.set('category', category);

    commerceRequest<PagedProducts>(`/admin/products?${qs.toString()}`)
      .then((res) => {
        if (!active) return;
        setData(res);
        setError('');
      })
      .catch((reason) => {
        if (!active) return;
        setError(
          reason instanceof Error
            ? reason.message
            : 'Không thể tải danh sách sản phẩm quản trị.',
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [page, search, status, category, reloadKey]);

  function exportCsv() {
    const qs = new URLSearchParams();
    if (search.trim()) qs.set('search', search.trim());
    if (status) qs.set('status', status);
    if (category) qs.set('category', category);
    window.location.href = `/api/commerce/admin/products/export?${qs.toString()}`;
  }

  const total = data?.total ?? 0;
  const totalPages = Math.max(1, Math.ceil(total / pageSize));
  const counts = data?.statusCounts ?? {};

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap gap-2">
        {[
          ['', `Tất cả (${counts.all ?? 0})`],
          ['active', `Đang bán (${counts.active ?? 0})`],
          ['draft', `Bản nháp (${counts.draft ?? 0})`],
          ['discontinued', `Ngừng bán (${counts.discontinued ?? 0})`],
          ['archived', `Lưu trữ (${counts.archived ?? 0})`],
        ].map(([val, label]) => (
          <Button
            key={label}
            type="button"
            variant={status === val ? 'default' : 'outline'}
            size="sm"
            className="rounded-full"
            onClick={() => {
              setLoading(true);
              setStatus(val);
              setPage(1);
            }}
          >
            {label}
          </Button>
        ))}
      </div>

      <div className="rounded-2xl bg-card p-5 shadow-sm">
        <div className="mb-5 flex flex-col justify-between gap-3 sm:flex-row">
          <div className="flex flex-1 flex-wrap gap-2">
            <div className="relative max-w-md flex-1">
              <Search className="absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
              <Input
                value={search}
                onChange={(e) => {
                  setLoading(true);
                  setSearch(e.target.value);
                  setPage(1);
                }}
                placeholder="Tìm tên, SKU, màu hoặc slug…"
                className="pl-9"
              />
            </div>
            <select
              aria-label="Lọc theo danh mục"
              value={category}
              onChange={(e) => {
                setLoading(true);
                setCategory(e.target.value);
                setPage(1);
              }}
              className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            >
              <option value="">Tất cả danh mục</option>
              <option value="nu">Nữ</option>
              <option value="nam">Nam</option>
              <option value="phu-kien">Phụ kiện</option>
            </select>
          </div>
          <Button type="button" variant="outline" onClick={exportCsv}>
            <Download className="size-4" /> Xuất CSV ({total})
          </Button>
        </div>

        {error ? (
          <CatalogErrorBanner
            message={error}
            onRetry={() => {
              setLoading(true);
              setReloadKey((k) => k + 1);
            }}
          />
        ) : loading && !data ? (
          <div className="flex justify-center py-14">
            <LoaderCircle className="size-6 animate-spin text-accent" />
          </div>
        ) : (
          <>
            <div className="overflow-x-auto">
              <table className="w-full min-w-[920px] text-left text-sm">
                <thead className="bg-secondary/70 text-xs text-muted-foreground">
                  <tr>
                    <th className="rounded-l-xl px-4 py-3 font-medium">
                      Sản phẩm
                    </th>
                    <th className="px-4 py-3 font-medium">Danh mục</th>
                    <th className="px-4 py-3 font-medium">Phiên bản & ATP</th>
                    <th className="px-4 py-3 font-medium">Khoảng giá</th>
                    <th className="px-4 py-3 font-medium">Trạng thái</th>
                    <th className="rounded-r-xl px-4 py-3 text-right font-medium">
                      Thao tác
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {(data?.items ?? []).map((product) => {
                    const variants = product.variants ?? [];
                    const prices = variants.map((v) => v.priceCents);
                    const minP = prices.length ? Math.min(...prices) : 0;
                    const maxP = prices.length ? Math.max(...prices) : 0;
                    const totalAtp = variants.reduce(
                      (sum, v) => sum + v.available,
                      0,
                    );
                    const st =
                      statusBadgeMap[product.status ?? 'draft'] ??
                      statusBadgeMap.draft!;
                    return (
                      <tr
                        key={product.id}
                        className="border-b border-border last:border-0"
                      >
                        <td className="px-4 py-4">
                          <Link
                            href={`/admin/san-pham/${product.id}`}
                            className="font-semibold hover:text-accent"
                          >
                            {product.name}
                          </Link>
                          <p className="mt-1 text-xs text-muted-foreground">
                            /{product.slug} · {product.media?.length ?? 0} ảnh
                          </p>
                        </td>
                        <td className="px-4 py-4">{product.category}</td>
                        <td className="px-4 py-4">
                          <p className="font-medium">{variants.length} SKU</p>
                          <p className="text-xs text-muted-foreground">
                            Khả dụng bán: {totalAtp}
                          </p>
                        </td>
                        <td className="px-4 py-4 font-semibold">
                          {minP === maxP
                            ? formatVnd(minP)
                            : `${formatVnd(minP)} – ${formatVnd(maxP)}`}
                        </td>
                        <td className="px-4 py-4">
                          <Badge className={st.className} variant="secondary">
                            {st.label}
                          </Badge>
                        </td>
                        <td className="px-4 py-4 text-right">
                          <Button
                            nativeButton={false}
                            size="sm"
                            variant="outline"
                            render={
                              <Link href={`/admin/san-pham/${product.id}`} />
                            }
                          >
                            <Pencil className="size-3.5" />{' '}
                            {canManage ? 'Quản lý' : 'Xem'}
                          </Button>
                        </td>
                      </tr>
                    );
                  })}
                  {!(data?.items ?? []).length ? (
                    <tr>
                      <td
                        colSpan={6}
                        className="px-4 py-12 text-center text-muted-foreground"
                      >
                        Không có sản phẩm nào khớp bộ lọc.
                      </td>
                    </tr>
                  ) : null}
                </tbody>
              </table>
            </div>

            <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-border pt-4 text-xs text-muted-foreground">
              <span>
                Hiển thị {(data?.items ?? []).length} / Tổng {total} sản phẩm ·
                Trang {page} / {totalPages}
              </span>
              <div className="flex gap-2">
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  disabled={page <= 1}
                  onClick={() => {
                    setLoading(true);
                    setPage((p) => Math.max(1, p - 1));
                  }}
                >
                  <ChevronLeft className="size-4" /> Trước
                </Button>
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  disabled={!data?.hasMore}
                  onClick={() => {
                    setLoading(true);
                    setPage((p) => p + 1);
                  }}
                >
                  Tiếp <ChevronRight className="size-4" />
                </Button>
              </div>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
