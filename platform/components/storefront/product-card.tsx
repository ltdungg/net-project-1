import Link from 'next/link';
import { ArrowUpRight, Star } from 'lucide-react';

import type { CatalogProduct } from '@/lib/catalog-data';
import { formatVnd } from '@/lib/catalog-data';
import { FavoriteButton } from './favorite-button';
import { ProductImage } from './product-image';

export function ProductCard({ product }: { product: CatalogProduct }) {
  const variants = product.variants ?? [];
  const price = variants.length
    ? Math.min(...variants.map((v) => v.priceCents))
    : 0;
  const saleVariant = variants.find(
    (v) => v.compareAtPriceCents && v.compareAtPriceCents > v.priceCents,
  );
  const compareAtPrice = saleVariant?.compareAtPriceCents ?? null;
  const availableSizes = new Set(
    variants.filter((v) => v.available > 0).map((v) => v.size),
  );
  const uniqueColors = Array.from(
    new Map(variants.map((v) => [v.color.toLowerCase(), v])).values(),
  );

  return (
    <article className="group min-w-0">
      <div className="relative overflow-hidden rounded-[1.35rem] bg-secondary">
        <Link
          href={`/san-pham/${product.slug}`}
          aria-label={`Xem ${product.name}`}
        >
          <ProductImage
            position={product.atlasPosition}
            alt={product.imageAlt}
            src={product.atlasImage}
            backgroundSize={product.atlasSize}
            isAtlasSprite={product.isAtlasSprite}
            className="aspect-[4/5] w-full transition-transform duration-500 ease-out group-hover:scale-[1.025]"
          />
        </Link>
        <div className="absolute left-3 top-3 flex flex-wrap gap-1.5">
          {saleVariant && compareAtPrice ? (
            <span className="rounded-full bg-accent px-2.5 py-1 text-[10px] font-semibold uppercase tracking-wide text-accent-foreground">
              -{Math.round((1 - saleVariant.priceCents / compareAtPrice) * 100)}%
            </span>
          ) : product.isNew ? (
            <span className="rounded-full bg-primary px-2.5 py-1 text-[10px] font-semibold uppercase tracking-wide text-primary-foreground">
              Mới
            </span>
          ) : product.featured ? (
            <span className="rounded-full bg-primary px-2.5 py-1 text-[10px] font-semibold uppercase tracking-wide text-primary-foreground">
              Bán chạy
            </span>
          ) : null}
        </div>
        <FavoriteButton
          productId={product.id}
          label={product.name}
          className="absolute right-3 top-3"
        />
        <Link
          href={`/san-pham/${product.slug}`}
          className="absolute inset-x-3 bottom-3 flex translate-y-4 items-center justify-between rounded-full bg-primary px-4 py-2.5 text-xs font-semibold text-primary-foreground opacity-0 shadow-lg transition-all group-hover:translate-y-0 group-hover:opacity-100 focus:translate-y-0 focus:opacity-100"
        >
          Xem nhanh
          <ArrowUpRight className="size-4" />
        </Link>
      </div>
      <div className="px-1 pt-4">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <Link
              href={`/san-pham/${product.slug}`}
              className="font-heading text-lg font-semibold leading-tight tracking-[-0.025em] hover:text-accent sm:text-xl"
            >
              {product.name}
            </Link>
            <p className="mt-1 truncate text-xs text-muted-foreground sm:text-sm">
              {product.subtitle}
            </p>
          </div>
          {product.reviewCount > 0 && product.rating != null ? (
            <span className="flex shrink-0 items-center gap-1 text-xs font-semibold">
              <Star className="size-3 fill-accent text-accent" />{' '}
              {product.rating}
            </span>
          ) : (
            <span className="shrink-0 text-[11px] text-muted-foreground">
              Chưa có ĐG
            </span>
          )}
        </div>
        <div className="mt-3 flex flex-wrap items-center justify-between gap-2 text-sm">
          <div className="flex items-center gap-2">
            <span className="font-semibold">{formatVnd(price)}</span>
            {saleVariant && compareAtPrice ? (
              <span className="text-xs text-muted-foreground line-through">
                {formatVnd(compareAtPrice)}
              </span>
            ) : null}
          </div>
          <div
            className="flex items-center gap-1.5"
            aria-label="Màu và kích thước"
          >
            <div className="flex -space-x-1">
              {uniqueColors.slice(0, 3).map((v) => (
                <span
                  key={v.id}
                  title={v.color}
                  className="size-3.5 rounded-full border border-black/15"
                  style={{ backgroundColor: v.colorHex }}
                />
              ))}
            </div>
            <span className="text-[11px] text-muted-foreground">
              {availableSizes.size} size
            </span>
          </div>
        </div>
      </div>
    </article>
  );
}
