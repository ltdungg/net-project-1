import type { Metadata } from 'next';
import Link from 'next/link';
import {
  ChevronRight,
  PackageSearch,
  Search,
  SlidersHorizontal,
  Sparkles,
  X,
} from 'lucide-react';

import { CatalogErrorBanner } from '@/components/storefront/catalog-error-banner';
import { ProductCard } from '@/components/storefront/product-card';
import { SiteFooter } from '@/components/storefront/site-footer';
import { SiteHeader } from '@/components/storefront/site-header';
import { Button } from '@/components/ui/button';
import {
  searchCatalogProductsResult,
  type StorefrontFacets,
} from '@/lib/catalog-repository';

export const dynamic = 'force-dynamic';

export const metadata: Metadata = {
  title: 'Sản phẩm',
  description: 'Khám phá thời trang nữ, nam và phụ kiện mới nhất từ NÉT.',
};

type FilterState = {
  category: string;
  price: string;
  size: string;
  color: string;
  query: string;
  saleOnly: boolean;
  newOnly: boolean;
  inStockOnly: boolean;
  sort: string;
  page: number;
};

function buildFilterUrl(
  filters: FilterState,
  overrides: Partial<FilterState> = {},
) {
  const next = { ...filters, ...overrides };
  const qs = new URLSearchParams();
  if (next.query) qs.set('q', next.query);
  if (next.category) qs.set('danh-muc', next.category);
  if (next.price) qs.set('gia', next.price);
  if (next.size) qs.set('size', next.size);
  if (next.color) qs.set('mau', next.color);
  if (next.saleOnly) qs.set('khuyen-mai', 'true');
  if (next.newOnly) qs.set('moi', 'true');
  if (next.inStockOnly) qs.set('con-hang', 'true');
  if (next.sort && next.sort !== 'noi-bat') qs.set('sap-xep', next.sort);
  if (next.page > 1) qs.set('trang', String(next.page));
  const query = qs.toString();
  return query ? `/san-pham?${query}` : '/san-pham';
}

function FilterPanel({
  filters,
  facets,
}: {
  filters: FilterState;
  facets: StorefrontFacets;
}) {
  const totalCount = facets.categories.reduce((acc, c) => acc + c.count, 0);
  return (
    <form action="/san-pham" className="space-y-7">
      {filters.query ? (
        <input type="hidden" name="q" value={filters.query} />
      ) : null}
      <fieldset>
        <legend className="text-sm font-semibold">Danh mục</legend>
        <div className="mt-3 space-y-2.5">
          <label className="flex cursor-pointer items-center gap-3 text-sm">
            <input
              type="radio"
              name="danh-muc"
              value=""
              defaultChecked={filters.category === ''}
              className="size-4 accent-primary"
            />
            <span className="flex-1">Tất cả</span>
            <span className="text-xs text-muted-foreground">{totalCount}</span>
          </label>
          {facets.categories.map((cat) => (
            <label
              key={cat.slug}
              className="flex cursor-pointer items-center gap-3 text-sm"
            >
              <input
                type="radio"
                name="danh-muc"
                value={cat.slug}
                defaultChecked={
                  filters.category === cat.slug || filters.category === cat.name
                }
                className="size-4 accent-primary"
              />
              <span className="flex-1">{cat.name}</span>
              <span className="text-xs text-muted-foreground">{cat.count}</span>
            </label>
          ))}
        </div>
      </fieldset>

      <fieldset className="border-t border-border pt-6">
        <legend className="text-sm font-semibold">Khoảng giá</legend>
        <div className="mt-3 space-y-2.5">
          {[
            ['Tất cả mức giá', ''],
            ['Dưới 800.000đ', 'duoi-800'],
            ['800.000đ – 1.200.000đ', '800-1200'],
            ['Trên 1.200.000đ', 'tren-1200'],
          ].map(([label, value]) => (
            <label
              key={label}
              className="flex cursor-pointer items-center gap-3 text-sm"
            >
              <input
                type="radio"
                name="gia"
                value={value}
                defaultChecked={filters.price === value}
                className="size-4 accent-primary"
              />
              {label}
            </label>
          ))}
        </div>
      </fieldset>

      <fieldset className="border-t border-border pt-6">
        <legend className="text-sm font-semibold">Kích thước còn hàng</legend>
        <div className="mt-3 grid grid-cols-3 gap-2">
          <label className="col-span-3">
            <input
              type="radio"
              name="size"
              value=""
              defaultChecked={filters.size === ''}
              className="peer sr-only"
            />
            <span className="flex h-9 cursor-pointer items-center justify-center rounded-xl border border-border text-xs font-medium peer-checked:border-primary peer-checked:bg-primary peer-checked:text-primary-foreground">
              Tất cả kích thước
            </span>
          </label>
          {facets.sizes.map((sz) => (
            <label key={sz.value}>
              <input
                type="radio"
                name="size"
                value={sz.value}
                aria-label={`Size ${sz.value}`}
                defaultChecked={filters.size === sz.value}
                className="peer sr-only"
              />
              <span className="flex h-10 cursor-pointer items-center justify-center gap-1 rounded-xl border border-border px-2 text-xs font-semibold peer-checked:border-primary peer-checked:bg-primary peer-checked:text-primary-foreground">
                {sz.value === 'One size' ? 'One' : sz.value} ({sz.count})
              </span>
            </label>
          ))}
        </div>
      </fieldset>

      {facets.colors.length ? (
        <fieldset className="border-t border-border pt-6">
          <legend className="text-sm font-semibold">Màu sắc</legend>
          <div className="mt-3 flex flex-wrap gap-2">
            <label>
              <input
                type="radio"
                name="mau"
                value=""
                defaultChecked={filters.color === ''}
                className="peer sr-only"
              />
              <span className="inline-flex cursor-pointer items-center rounded-full border border-border px-3 py-1.5 text-xs peer-checked:border-primary peer-checked:bg-primary peer-checked:text-primary-foreground">
                Tất cả
              </span>
            </label>
            {facets.colors.map((clr) => (
              <label key={clr.name}>
                <input
                  type="radio"
                  name="mau"
                  value={clr.name}
                  defaultChecked={
                    filters.color.toLowerCase() === clr.name.toLowerCase()
                  }
                  className="peer sr-only"
                />
                <span className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-border px-2.5 py-1.5 text-xs peer-checked:border-primary peer-checked:bg-primary peer-checked:text-primary-foreground">
                  <span
                    className="size-3 rounded-full border border-black/15"
                    style={{ backgroundColor: clr.hex }}
                  />
                  {clr.name}
                </span>
              </label>
            ))}
          </div>
        </fieldset>
      ) : null}

      <fieldset className="space-y-3 border-t border-border pt-6">
        <legend className="sr-only">Thuộc tính</legend>
        <label className="flex cursor-pointer items-center justify-between text-sm">
          <span>Hàng mới (30 ngày qua)</span>
          <input
            type="checkbox"
            name="moi"
            value="true"
            defaultChecked={filters.newOnly}
            className="size-4 accent-primary"
          />
        </label>
        <label className="flex cursor-pointer items-center justify-between text-sm">
          <span>Đang có ưu đãi</span>
          <input
            type="checkbox"
            name="khuyen-mai"
            value="true"
            defaultChecked={filters.saleOnly}
            className="size-4 accent-primary"
          />
        </label>
        <label className="flex cursor-pointer items-center justify-between text-sm">
          <span>Chỉ hiện còn hàng</span>
          <input
            type="checkbox"
            name="con-hang"
            value="true"
            defaultChecked={filters.inStockOnly}
            className="size-4 accent-primary"
          />
        </label>
      </fieldset>
      <input type="hidden" name="sap-xep" value={filters.sort} />
      <div className="grid grid-cols-2 gap-2">
        <Button type="submit" className="rounded-full">
          Áp dụng
        </Button>
        <Button
          nativeButton={false}
          variant="outline"
          className="rounded-full"
          render={<Link href="/san-pham" />}
        >
          Đặt lại
        </Button>
      </div>
    </form>
  );
}

export default async function ProductsPage({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const params = await searchParams;
  const getParam = (key: string) =>
    typeof params[key] === 'string' ? params[key] : '';
  const pageParsed = Number(getParam('trang'));
  const filters: FilterState = {
    category: getParam('danh-muc'),
    price: getParam('gia'),
    size: getParam('size'),
    color: getParam('mau'),
    query: getParam('q').trim(),
    saleOnly: getParam('khuyen-mai') === 'true',
    newOnly: getParam('moi') === 'true',
    inStockOnly: getParam('con-hang') === 'true',
    sort: getParam('sap-xep') || 'noi-bat',
    page: Number.isFinite(pageParsed) && pageParsed > 0 ? pageParsed : 1,
  };

  let minPrice: number | undefined;
  let maxPrice: number | undefined;
  if (filters.price === 'duoi-800') maxPrice = 799_999;
  else if (filters.price === '800-1200') {
    minPrice = 800_000;
    maxPrice = 1_200_000;
  } else if (filters.price === 'tren-1200') {
    minPrice = 1_200_001;
  }

  const sortMap: Record<string, string> = {
    'moi-nhat': 'newest',
    'noi-bat': 'featured',
    'gia-tang': 'price_asc',
    'gia-giam': 'price_desc',
    'danh-gia': 'rating_desc',
  };

  const pageSize = 12;
  const result = await searchCatalogProductsResult({
    q: filters.query || undefined,
    category: filters.category || undefined,
    size: filters.size || undefined,
    color: filters.color || undefined,
    minPrice,
    maxPrice,
    saleOnly: filters.saleOnly,
    newOnly: filters.newOnly,
    inStockOnly: filters.inStockOnly,
    sort: sortMap[filters.sort] ?? 'featured',
    page: filters.page,
    pageSize,
  });

  if (!result.ok) {
    return (
      <main className="min-h-screen bg-background">
        <SiteHeader />
        <div className="mx-auto max-w-[1040px] px-4 py-16 sm:px-8">
          <CatalogErrorBanner
            title="Tạm thời không tải được danh mục sản phẩm"
            message={`${result.error} Hệ thống không hiển thị danh mục mẫu để đảm bảo chính xác giá bán và tồn kho.`}
          />
        </div>
        <SiteFooter />
      </main>
    );
  }

  const { items: products, total, facets } = result.data;
  const totalPages = Math.max(1, Math.ceil(total / pageSize));
  const selectedCategory = facets.categories.find(
    (c) => c.slug === filters.category || c.name === filters.category,
  );

  const activeLabels = [
    selectedCategory?.name,
    filters.query ? `“${filters.query}”` : '',
    filters.price === 'duoi-800'
      ? 'Dưới 800K'
      : filters.price === '800-1200'
        ? '800K–1,2 triệu'
        : filters.price === 'tren-1200'
          ? 'Trên 1,2 triệu'
          : '',
    filters.size ? `Size ${filters.size}` : '',
    filters.color ? `Màu ${filters.color}` : '',
    filters.newOnly ? 'Hàng mới' : '',
    filters.saleOnly ? 'Đang ưu đãi' : '',
    filters.inStockOnly ? 'Còn hàng' : '',
  ].filter(Boolean);

  const title = filters.query
    ? `Kết quả cho “${filters.query}”`
    : (selectedCategory?.name ??
      (filters.saleOnly
        ? 'Ưu đãi'
        : filters.newOnly
          ? 'Hàng mới'
          : 'Tất cả sản phẩm'));

  return (
    <main className="min-h-screen bg-background">
      <SiteHeader />
      <section className="border-b border-border bg-[#f1e9dd]">
        <div className="mx-auto max-w-[1440px] px-4 py-12 sm:px-8 lg:px-12 lg:py-16">
          <div className="flex items-center gap-1.5 text-xs text-muted-foreground">
            <Link href="/" className="hover:text-foreground">
              Trang chủ
            </Link>
            <ChevronRight className="size-3" />
            <span>Sản phẩm</span>
          </div>
          <div className="mt-5 flex flex-col justify-between gap-6 lg:flex-row lg:items-end">
            <div>
              <p className="text-xs font-semibold uppercase tracking-[0.18em] text-accent">
                Bộ sưu tập hiện tại
              </p>
              <h1 className="mt-2 font-heading text-5xl font-semibold tracking-[-0.045em] sm:text-6xl">
                {title}
              </h1>
              <p className="mt-3 max-w-2xl text-sm leading-6 text-muted-foreground sm:text-base">
                Thiết kế tối giản, chất liệu rõ ràng và tồn kho cập nhật theo
                thời gian thực. Bộ lọc chỉ trả về sản phẩm có phiên bản đáp ứng
                đồng thời các điều kiện bạn chọn.
              </p>
            </div>
            <form
              action="/san-pham"
              className="flex h-12 w-full max-w-md items-center rounded-full border border-border bg-card px-4 shadow-sm"
            >
              <Search className="size-4 text-muted-foreground" />
              <label htmlFor="catalog-search" className="sr-only">
                Tìm trong danh mục
              </label>
              <input
                id="catalog-search"
                name="q"
                defaultValue={filters.query}
                placeholder="Tìm theo tên, màu, chất liệu hoặc SKU"
                className="min-w-0 flex-1 bg-transparent px-3 text-sm outline-none"
              />
              {filters.category ? (
                <input type="hidden" name="danh-muc" value={filters.category} />
              ) : null}
              <button
                type="submit"
                className="text-xs font-semibold text-accent"
              >
                Tìm
              </button>
            </form>
          </div>
        </div>
      </section>

      <div className="mx-auto max-w-[1440px] px-4 py-8 sm:px-8 lg:px-12">
        <div className="flex flex-wrap items-center gap-2 border-b border-border pb-5">
          <Link
            href={buildFilterUrl(filters, { category: '', page: 1 })}
            className={`rounded-full px-4 py-2 text-sm font-medium transition-colors ${!filters.category ? 'bg-primary text-primary-foreground' : 'bg-secondary hover:bg-secondary/70'}`}
          >
            Tất cả
          </Link>
          {facets.categories.map((cat) => (
            <Link
              key={cat.slug}
              href={buildFilterUrl(filters, { category: cat.slug, page: 1 })}
              className={`rounded-full px-4 py-2 text-sm font-medium transition-colors ${filters.category === cat.slug || filters.category === cat.name ? 'bg-primary text-primary-foreground' : 'bg-secondary hover:bg-secondary/70'}`}
            >
              {cat.name} ({cat.count})
            </Link>
          ))}
          <Link
            href={buildFilterUrl(filters, {
              newOnly: !filters.newOnly,
              page: 1,
            })}
            className={`flex items-center gap-1.5 rounded-full px-4 py-2 text-sm font-medium transition-colors ${filters.newOnly ? 'bg-accent text-accent-foreground' : 'bg-accent/10 text-accent'}`}
          >
            <Sparkles className="size-3.5" /> Hàng mới
          </Link>
        </div>

        <details className="mt-5 rounded-2xl border border-border bg-card p-4 lg:hidden">
          <summary className="flex cursor-pointer list-none items-center justify-between font-semibold">
            <span className="flex items-center gap-2">
              <SlidersHorizontal className="size-4" /> Bộ lọc chi tiết
            </span>
            <span className="rounded-full bg-secondary px-2.5 py-1 text-xs">
              {activeLabels.length}
            </span>
          </summary>
          <div className="mt-6 border-t border-border pt-5">
            <FilterPanel filters={filters} facets={facets} />
          </div>
        </details>

        <div className="mt-7 grid gap-8 lg:grid-cols-[240px_1fr] xl:grid-cols-[260px_1fr]">
          <aside className="hidden lg:block">
            <div className="sticky top-28 rounded-2xl border border-border bg-card p-5">
              <div className="mb-6 flex items-center justify-between">
                <h2 className="flex items-center gap-2 font-semibold">
                  <SlidersHorizontal className="size-4" /> Bộ lọc
                </h2>
                {activeLabels.length ? (
                  <Link
                    href="/san-pham"
                    className="flex items-center gap-1 text-xs text-accent"
                  >
                    Xóa <X className="size-3" />
                  </Link>
                ) : null}
              </div>
              <FilterPanel filters={filters} facets={facets} />
            </div>
          </aside>

          <section>
            <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
              <div>
                <p className="text-sm">
                  <strong>{total}</strong>{' '}
                  <span className="text-muted-foreground">
                    sản phẩm phù hợp
                  </span>
                </p>
                {activeLabels.length ? (
                  <div className="mt-2 flex flex-wrap gap-1.5">
                    {activeLabels.map((label) => (
                      <span
                        key={label}
                        className="rounded-full bg-secondary px-2.5 py-1 text-[11px]"
                      >
                        {label}
                      </span>
                    ))}
                  </div>
                ) : null}
              </div>
              <form
                action="/san-pham"
                className="flex items-center gap-2 text-sm"
              >
                {filters.category ? (
                  <input
                    type="hidden"
                    name="danh-muc"
                    value={filters.category}
                  />
                ) : null}
                {filters.query ? (
                  <input type="hidden" name="q" value={filters.query} />
                ) : null}
                {filters.price ? (
                  <input type="hidden" name="gia" value={filters.price} />
                ) : null}
                {filters.size ? (
                  <input type="hidden" name="size" value={filters.size} />
                ) : null}
                {filters.color ? (
                  <input type="hidden" name="mau" value={filters.color} />
                ) : null}
                {filters.saleOnly ? (
                  <input type="hidden" name="khuyen-mai" value="true" />
                ) : null}
                {filters.newOnly ? (
                  <input type="hidden" name="moi" value="true" />
                ) : null}
                {filters.inStockOnly ? (
                  <input type="hidden" name="con-hang" value="true" />
                ) : null}
                <label htmlFor="sort" className="text-muted-foreground">
                  Sắp xếp
                </label>
                <select
                  id="sort"
                  name="sap-xep"
                  defaultValue={filters.sort}
                  className="h-10 rounded-full border border-border bg-card px-3 outline-none"
                >
                  <option value="noi-bat">Nổi bật</option>
                  <option value="moi-nhat">Mới nhất</option>
                  <option value="danh-gia">Đánh giá cao</option>
                  <option value="gia-tang">Giá tăng dần</option>
                  <option value="gia-giam">Giá giảm dần</option>
                </select>
                <Button
                  type="submit"
                  size="sm"
                  variant="outline"
                  className="rounded-full"
                >
                  Áp dụng
                </Button>
              </form>
            </div>

            {products.length ? (
              <>
                <div className="mt-7 grid grid-cols-2 gap-x-4 gap-y-10 md:grid-cols-3 xl:gap-x-6">
                  {products.map((product) => (
                    <ProductCard key={product.id} product={product} />
                  ))}
                </div>
                {totalPages > 1 ? (
                  <div className="mt-10 flex items-center justify-center gap-2">
                    {Array.from({ length: totalPages }).map((_, idx) => {
                      const p = idx + 1;
                      return (
                        <Link
                          key={p}
                          href={buildFilterUrl(filters, { page: p })}
                          className={`flex size-10 items-center justify-center rounded-full border text-sm font-semibold ${p === filters.page ? 'border-primary bg-primary text-primary-foreground' : 'border-border bg-card hover:bg-secondary'}`}
                        >
                          {p}
                        </Link>
                      );
                    })}
                  </div>
                ) : null}
              </>
            ) : (
              <div className="mt-7 rounded-[2rem] border border-dashed border-border bg-card px-6 py-20 text-center">
                <PackageSearch className="mx-auto size-10 text-muted-foreground" />
                <h2 className="mt-5 font-heading text-3xl font-semibold">
                  Chưa tìm thấy thiết kế phù hợp
                </h2>
                <p className="mt-2 text-sm text-muted-foreground">
                  Không có phiên bản nào đáp ứng đồng thời các tiêu chí bạn vừa chọn.
                </p>
                <Button
                  nativeButton={false}
                  className="mt-6 rounded-full"
                  render={<Link href="/san-pham" />}
                >
                  Xem toàn bộ sản phẩm
                </Button>
              </div>
            )}
          </section>
        </div>
      </div>
      <SiteFooter />
    </main>
  );
}
