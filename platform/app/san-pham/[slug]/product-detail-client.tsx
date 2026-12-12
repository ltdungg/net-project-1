'use client';

import { useEffect, useMemo, useState } from 'react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import {
  Check,
  Minus,
  Plus,
  RotateCcw,
  Ruler,
  ShieldCheck,
  ShoppingBag,
  Star,
  Truck,
} from 'lucide-react';

import {
  Accordion,
  AccordionContent,
  AccordionItem,
  AccordionTrigger,
} from '@/components/ui/accordion';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { FavoriteButton } from '@/components/storefront/favorite-button';
import { ProductImage } from '@/components/storefront/product-image';
import {
  type CatalogMedia,
  type CatalogProduct,
  type CatalogVariant,
  formatVnd,
} from '@/lib/catalog-data';
import { commerceRaw, commerceRequest } from '@/lib/commerce-api-client';
import {
  DEFAULT_STORE_SETTINGS,
  type PublicStoreSettings,
} from '@/lib/store-settings';

function pickInitialVariant(variants: CatalogVariant[]) {
  return variants.find((v) => v.available > 0) ?? variants[0];
}

export function ProductDetailClient({ product }: { product: CatalogProduct }) {
  const router = useRouter();
  const variants = useMemo(() => product.variants ?? [], [product.variants]);
  const initial = pickInitialVariant(variants);

  const [selectedVariantId, setSelectedVariantId] = useState(
    initial?.id ?? '',
  );
  const [quantity, setQuantity] = useState(1);
  const [cartState, setCartState] = useState<'idle' | 'loading' | 'error'>(
    'idle',
  );
  const [cartError, setCartError] = useState('');
  const [activeMediaIndex, setActiveMediaIndex] = useState(0);
  const [settings, setSettings] = useState<PublicStoreSettings>(
    DEFAULT_STORE_SETTINGS,
  );

  useEffect(() => {
    commerceRequest<PublicStoreSettings>('/settings/public')
      .then((data) => {
        if (data?.storeName) setSettings(data);
      })
      .catch(() => {});
  }, []);

  const selectedVariant = useMemo(
    () => variants.find((v) => v.id === selectedVariantId) ?? variants[0],
    [variants, selectedVariantId],
  );

  const uniqueColors = useMemo(() => {
    const map = new Map<
      string,
      { color: string; colorHex: string; hasStock: boolean }
    >();
    for (const v of variants) {
      const key = v.color.toLowerCase();
      const prev = map.get(key);
      if (!prev) {
        map.set(key, {
          color: v.color,
          colorHex: v.colorHex,
          hasStock: v.available > 0,
        });
      } else if (v.available > 0) {
        prev.hasStock = true;
      }
    }
    return Array.from(map.values());
  }, [variants]);

  const variantsForSelectedColor = useMemo(() => {
    if (!selectedVariant) return variants;
    return variants.filter(
      (v) => v.color.toLowerCase() === selectedVariant.color.toLowerCase(),
    );
  }, [variants, selectedVariant]);

  const galleryItems: CatalogMedia[] = useMemo(() => {
    const rawMedia = product.media?.length
      ? product.media
      : [
          {
            id: 'default-media',
            url: product.atlasImage ?? '/product-atlas.png',
            altText: product.imageAlt,
            sortOrder: 0,
            isPrimary: true,
            isAtlasSprite: product.isAtlasSprite,
          },
        ];

    if (!selectedVariant) return rawMedia;
    const colorMatches = rawMedia.filter(
      (m) =>
        m.variantId === selectedVariant.id ||
        (m.color &&
          m.color.toLowerCase() === selectedVariant.color.toLowerCase()),
    );
    if (!colorMatches.length) return rawMedia;
    const rest = rawMedia.filter((m) => !colorMatches.includes(m));
    return [...colorMatches, ...rest];
  }, [product, selectedVariant]);

  const activeMedia =
    galleryItems[Math.min(activeMediaIndex, galleryItems.length - 1)] ??
    galleryItems[0];

  function selectVariant(next: CatalogVariant) {
    setSelectedVariantId(next.id);
    setCartError('');
    setCartState('idle');
    setQuantity((prev) => {
      if (next.available <= 0) return 1;
      return Math.min(Math.max(1, prev), Math.min(10, next.available));
    });
  }

  function selectColor(colorName: string) {
    const matching = variants.filter(
      (v) => v.color.toLowerCase() === colorName.toLowerCase(),
    );
    if (!matching.length) return;
    const sameSize = selectedVariant
      ? matching.find(
          (v) =>
            v.size.toLowerCase() === selectedVariant.size.toLowerCase() &&
            v.available > 0,
        )
      : undefined;
    const next =
      sameSize ??
      matching.find((v) => v.available > 0) ??
      matching[0]!;
    selectVariant(next);
    setActiveMediaIndex(0);
  }

  const maxBuyable = selectedVariant
    ? Math.min(10, Math.max(0, selectedVariant.available))
    : 0;

  async function addToCart(destination: '/gio-hang' | '/thanh-toan') {
    if (!selectedVariant || maxBuyable < 1) return;
    const qtyToSend = Math.min(Math.max(1, quantity), maxBuyable);
    setCartState('loading');
    setCartError('');
    try {
      const response = await commerceRaw('/cart', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          variantId: selectedVariant.id,
          quantity: qtyToSend,
        }),
      });
      if (!response.ok) {
        const body = (await response.json().catch(() => null)) as {
          error?: { message?: string };
        } | null;
        throw new Error(
          body?.error?.message ?? 'Không thể thêm sản phẩm vào giỏ hàng.',
        );
      }
      window.dispatchEvent(new Event('net:cart-changed'));
      router.push(destination);
      router.refresh();
    } catch (reason) {
      setCartState('error');
      setCartError(
        reason instanceof Error
          ? reason.message
          : 'Chưa thể thêm vào giỏ. Vui lòng thử lại.',
      );
    }
  }

  const hasDiscount =
    selectedVariant?.compareAtPriceCents != null &&
    selectedVariant.compareAtPriceCents > selectedVariant.priceCents;

  return (
    <div className="mx-auto grid max-w-[1440px] gap-10 px-4 py-7 sm:px-8 lg:grid-cols-[1.15fr_.85fr] lg:gap-16 lg:px-12 lg:pb-16 lg:pt-8">
      <section className="space-y-4">
        <div className="relative overflow-hidden rounded-[1.6rem] bg-secondary">
          <ProductImage
            position={
              activeMedia?.isAtlasSprite ? product.atlasPosition : 'center'
            }
            alt={activeMedia?.altText ?? product.imageAlt}
            src={activeMedia?.url ?? product.atlasImage}
            backgroundSize={
              activeMedia?.isAtlasSprite ? product.atlasSize : 'cover'
            }
            isAtlasSprite={activeMedia?.isAtlasSprite}
            className="aspect-[4/5] w-full"
          />
          {galleryItems.length > 1 ? (
            <span className="absolute bottom-4 left-4 rounded-full bg-white/85 px-3 py-1.5 text-[11px] font-semibold backdrop-blur">
              Ảnh {Math.min(activeMediaIndex + 1, galleryItems.length)} /{' '}
              {galleryItems.length}
            </span>
          ) : null}
        </div>

        {galleryItems.length > 1 ? (
          <div className="grid grid-cols-4 gap-3 sm:grid-cols-5">
            {galleryItems.map((media, idx) => (
              <button
                key={media.id}
                type="button"
                onClick={() => setActiveMediaIndex(idx)}
                className={`overflow-hidden rounded-xl border-2 transition ${idx === activeMediaIndex ? 'border-primary ring-2 ring-primary/20' : 'border-transparent opacity-75 hover:opacity-100'}`}
                aria-label={`Xem ảnh ${idx + 1}: ${media.altText}`}
              >
                <ProductImage
                  position={media.isAtlasSprite ? product.atlasPosition : 'center'}
                  alt={media.altText}
                  src={media.url}
                  backgroundSize={media.isAtlasSprite ? product.atlasSize : 'cover'}
                  isAtlasSprite={media.isAtlasSprite}
                  className="aspect-square w-full"
                />
              </button>
            ))}
          </div>
        ) : null}

        <div className="grid gap-4 sm:grid-cols-2">
          <div className="rounded-[1.4rem] bg-secondary/70 p-6">
            <p className="text-xs font-semibold uppercase tracking-[0.16em] text-primary/60">
              Chất liệu & Bảo quản
            </p>
            <p className="mt-2 font-heading text-2xl font-semibold text-primary">
              {product.material || 'Đang cập nhật'}
            </p>
            <p className="mt-3 text-sm leading-6 text-muted-foreground">
              {product.careInstructions || settings.careDefaultNote}
            </p>
          </div>
          <div className="rounded-[1.4rem] bg-primary p-6 text-primary-foreground">
            <p className="flex items-center gap-2 text-xs font-semibold uppercase tracking-[0.16em] text-primary-foreground/60">
              <Ruler className="size-3.5 text-accent" /> Phom dáng & Số đo
            </p>
            <p className="mt-2 text-sm leading-6">
              {product.fitNotes ||
                'Vui lòng tham khảo bảng kích thước bên dưới để chọn size phù hợp.'}
            </p>
            {product.modelInfo ? (
              <p className="mt-2 text-xs text-primary-foreground/75">
                {product.modelInfo}
              </p>
            ) : null}
            <Link
              href="/huong-dan-chon-size"
              className="mt-4 inline-block text-xs font-semibold text-accent underline underline-offset-4"
            >
              Mở hướng dẫn chọn size chi tiết
            </Link>
          </div>
        </div>
      </section>

      <section className="lg:sticky lg:top-28 lg:h-fit">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Badge variant="secondary">{product.category}</Badge>
            {product.isNew ? (
              <Badge className="bg-primary text-primary-foreground">Mới</Badge>
            ) : null}
            {product.featured ? (
              <Badge className="bg-accent text-accent-foreground">
                Được yêu thích
              </Badge>
            ) : null}
          </div>
          <FavoriteButton productId={product.id} label={product.name} />
        </div>

        <h1 className="mt-5 font-heading text-4xl font-semibold tracking-[-0.045em] sm:text-5xl">
          {product.name}
        </h1>
        {product.subtitle ? (
          <p className="mt-2 text-muted-foreground">{product.subtitle}</p>
        ) : null}

        <div className="mt-5 flex flex-wrap items-center gap-3">
          {selectedVariant ? (
            <>
              <span className="text-2xl font-semibold">
                {formatVnd(selectedVariant.priceCents)}
              </span>
              {hasDiscount && selectedVariant.compareAtPriceCents ? (
                <>
                  <span className="text-sm text-muted-foreground line-through">
                    {formatVnd(selectedVariant.compareAtPriceCents)}
                  </span>
                  <Badge className="bg-accent text-accent-foreground">
                    -
                    {Math.round(
                      (1 -
                        selectedVariant.priceCents /
                          selectedVariant.compareAtPriceCents) *
                        100,
                    )}
                    %
                  </Badge>
                </>
              ) : null}
            </>
          ) : (
            <span className="text-sm font-medium text-destructive">
              Sản phẩm hiện chưa có phiên bản mở bán
            </span>
          )}
        </div>

        <div className="mt-3 flex flex-wrap items-center gap-2 text-sm">
          {product.reviewCount > 0 && product.rating != null ? (
            <>
              <Star className="size-4 fill-accent text-accent" />
              <strong>{product.rating}</strong>
              <a
                href="#danh-gia"
                className="text-muted-foreground underline underline-offset-4"
              >
                ({product.reviewCount} đánh giá)
              </a>
            </>
          ) : (
            <a
              href="#danh-gia"
              className="text-xs text-muted-foreground underline underline-offset-4"
            >
              Chưa có đánh giá
            </a>
          )}
          {selectedVariant ? (
            <>
              <span className="text-border">|</span>
              <span className="font-mono text-xs text-muted-foreground">
                SKU {selectedVariant.sku}
              </span>
            </>
          ) : null}
        </div>

        <p className="mt-6 border-y border-border py-5 leading-7 text-foreground/80">
          {product.description}
        </p>

        {selectedVariant ? (
          <>
            <div className="mt-6 flex items-end justify-between gap-4">
              <div>
                <p className="mb-2.5 text-sm font-semibold">
                  Màu sắc:{' '}
                  <span className="font-normal text-muted-foreground">
                    {selectedVariant.color}
                  </span>
                </p>
                <div className="flex flex-wrap gap-2.5">
                  {uniqueColors.map((item) => {
                    const active =
                      item.color.toLowerCase() ===
                      selectedVariant.color.toLowerCase();
                    return (
                      <button
                        key={item.color}
                        type="button"
                        onClick={() => selectColor(item.color)}
                        title={`${item.color}${item.hasStock ? '' : ' (Hết hàng)'}`}
                        aria-label={`Chọn màu ${item.color}`}
                        aria-pressed={active}
                        className={`flex items-center gap-2 rounded-full border px-3 py-1.5 text-xs font-medium transition ${active ? 'border-primary bg-primary/5 ring-2 ring-primary/20' : 'border-border hover:border-primary/40'} ${!item.hasStock ? 'opacity-50' : ''}`}
                      >
                        <span
                          className="size-4 rounded-full border border-black/15"
                          style={{ backgroundColor: item.colorHex }}
                        />
                        <span>{item.color}</span>
                      </button>
                    );
                  })}
                </div>
              </div>
              {selectedVariant.available > 0 ? (
                <span className="flex shrink-0 items-center gap-1.5 text-xs font-medium text-emerald-700">
                  <Check className="size-3.5" /> Còn {selectedVariant.available}{' '}
                  sản phẩm
                </span>
              ) : (
                <span className="shrink-0 text-xs font-medium text-destructive">
                  Tạm hết hàng
                </span>
              )}
            </div>

            <div className="mt-6">
              <div className="flex items-center justify-between">
                <span className="text-sm font-semibold">
                  Kích thước ({selectedVariant.color})
                </span>
                <Link
                  href="/huong-dan-chon-size"
                  className="text-sm text-accent underline underline-offset-4"
                >
                  Hướng dẫn size
                </Link>
              </div>
              <div className="mt-3 grid grid-cols-4 gap-2">
                {variantsForSelectedColor.map((variant) => {
                  const selected = variant.id === selectedVariant.id;
                  return (
                    <button
                      key={variant.id}
                      type="button"
                      onClick={() => selectVariant(variant)}
                      className={`relative h-11 rounded-xl border text-sm font-semibold transition-colors ${selected ? 'border-primary bg-primary text-primary-foreground' : 'border-border bg-background hover:border-primary/50'} ${variant.available < 1 ? 'opacity-45' : ''}`}
                    >
                      {variant.size}
                      {variant.available < 1 ? (
                        <span className="absolute inset-x-2 top-1/2 h-px rotate-[-18deg] bg-current" />
                      ) : null}
                    </button>
                  );
                })}
              </div>
              <p className="mt-2 text-xs text-muted-foreground">
                {selectedVariant.available > 0
                  ? `Đang chọn ${selectedVariant.color} · Size ${selectedVariant.size} · Còn ${selectedVariant.available} sản phẩm có thể bán`
                  : `Tổ hợp ${selectedVariant.color} / Size ${selectedVariant.size} hiện đã hết hàng`}
              </p>
            </div>

            <div className="mt-6 flex gap-3">
              <div className="flex h-12 items-center rounded-full border border-border bg-background px-1">
                <button
                  type="button"
                  className="flex size-10 items-center justify-center disabled:opacity-40"
                  onClick={() => setQuantity((v) => Math.max(1, v - 1))}
                  disabled={quantity <= 1 || maxBuyable < 1}
                  aria-label="Giảm số lượng"
                >
                  <Minus className="size-4" />
                </button>
                <span className="w-8 text-center text-sm font-semibold">
                  {maxBuyable < 1 ? 0 : quantity}
                </span>
                <button
                  type="button"
                  className="flex size-10 items-center justify-center disabled:opacity-40"
                  onClick={() =>
                    setQuantity((v) => Math.min(maxBuyable, v + 1))
                  }
                  disabled={quantity >= maxBuyable || maxBuyable < 1}
                  aria-label="Tăng số lượng"
                >
                  <Plus className="size-4" />
                </button>
              </div>
              <Button
                type="button"
                onClick={() => void addToCart('/gio-hang')}
                disabled={cartState === 'loading' || maxBuyable < 1}
                className="h-12 flex-1 rounded-full text-base"
              >
                <ShoppingBag />{' '}
                {cartState === 'loading' ? 'Đang thêm…' : 'Thêm vào giỏ'}
              </Button>
            </div>
            <Button
              type="button"
              onClick={() => void addToCart('/thanh-toan')}
              disabled={cartState === 'loading' || maxBuyable < 1}
              variant="outline"
              className="mt-3 h-12 w-full rounded-full text-base"
            >
              Mua ngay
            </Button>
            {cartError ? (
              <p
                role="alert"
                className="mt-3 rounded-xl bg-destructive/8 p-3 text-sm text-destructive"
              >
                {cartError}
              </p>
            ) : null}
          </>
        ) : null}

        <div className="mt-7 grid gap-3 rounded-2xl bg-secondary/70 p-5 text-sm sm:grid-cols-3 lg:grid-cols-1 xl:grid-cols-3">
          <div className="flex items-center gap-2">
            <Truck className="size-4 text-accent" />
            <span>
              Giao {settings.standardEtaMinDays}–{settings.standardEtaMaxDays}{' '}
              ngày
            </span>
          </div>
          <div className="flex items-center gap-2">
            <RotateCcw className="size-4 text-accent" />
            <span>Đổi size {settings.returnWindowDays} ngày</span>
          </div>
          <div className="flex items-center gap-2">
            <ShieldCheck className="size-4 text-accent" />
            <span>Thanh toán bảo mật</span>
          </div>
        </div>

        <Accordion className="mt-6">
          <AccordionItem value="material">
            <AccordionTrigger>Chất liệu & hướng dẫn bảo quản</AccordionTrigger>
            <AccordionContent className="space-y-2">
              {product.material ? (
                <p>
                  <strong>Chất liệu:</strong> {product.material}
                </p>
              ) : null}
              <p>{product.careInstructions || settings.careDefaultNote}</p>
            </AccordionContent>
          </AccordionItem>
          <AccordionItem value="shipping">
            <AccordionTrigger>Giao hàng & đổi trả</AccordionTrigger>
            <AccordionContent className="space-y-2">
              <p>{settings.shippingPolicySummary}</p>
              <p>{settings.returnPolicySummary}</p>
              <p className="text-xs text-muted-foreground">
                Miễn phí tiêu chuẩn từ{' '}
                {formatVnd(settings.freeShippingThresholdCents)} · Hỗ trợ{' '}
                {settings.hotline}.
              </p>
            </AccordionContent>
          </AccordionItem>
          <AccordionItem value="fit">
            <AccordionTrigger>Thông số & tư vấn kích thước</AccordionTrigger>
            <AccordionContent className="space-y-3">
              {product.fitNotes ? <p>{product.fitNotes}</p> : null}
              {product.modelInfo ? (
                <p className="text-xs text-muted-foreground">
                  {product.modelInfo}
                </p>
              ) : null}
              {product.measurements ? (
                <dl className="grid grid-cols-2 gap-2 rounded-xl bg-secondary/50 p-3 text-xs">
                  {Object.entries(product.measurements).map(([k, v]) => (
                    <div key={k}>
                      <dt className="text-muted-foreground">{k}</dt>
                      <dd className="font-semibold">{v}</dd>
                    </div>
                  ))}
                </dl>
              ) : null}
              {product.sizeGuide?.rows?.length ? (
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-border text-muted-foreground">
                        {(product.sizeGuide.columns ?? []).map((col) => (
                          <th key={col} className="py-1.5 pr-3">
                            {col}
                          </th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {product.sizeGuide.rows.map((row, idx) => (
                        <tr
                          key={idx}
                          className="border-b border-border/50 last:border-0"
                        >
                          {row.map((cell, cidx) => (
                            <td key={cidx} className="py-1.5 pr-3">
                              {cell}
                            </td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              ) : null}
            </AccordionContent>
          </AccordionItem>
        </Accordion>
      </section>
    </div>
  );
}
