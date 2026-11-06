import type { Metadata } from 'next';
import Link from 'next/link';
import { notFound } from 'next/navigation';
import { ChevronRight } from 'lucide-react';

import { CatalogErrorBanner } from '@/components/storefront/catalog-error-banner';
import { Recommendations } from '@/components/storefront/recommendations';
import { SiteFooter } from '@/components/storefront/site-footer';
import { SiteHeader } from '@/components/storefront/site-header';
import { getCatalogProductResult } from '@/lib/catalog-repository';
import { ProductDetailClient } from './product-detail-client';
import { ProductReviewsSection } from './product-reviews-section';

export const dynamic = 'force-dynamic';

export async function generateMetadata({
  params,
}: {
  params: Promise<{ slug: string }>;
}): Promise<Metadata> {
  const { slug } = await params;
  const result = await getCatalogProductResult(slug);
  if (!result.ok) {
    return {
      title: result.notFound
        ? 'Không tìm thấy sản phẩm'
        : 'Tạm thời không tải được sản phẩm',
      openGraph: { images: [] },
      twitter: { images: [] },
    };
  }
  const product = result.data;
  return {
    title: product.name,
    description: product.subtitle,
    openGraph: {
      title: product.name,
      description: product.subtitle,
      images: [],
    },
    twitter: { title: product.name, description: product.subtitle, images: [] },
  };
}

export default async function ProductPage({
  params,
}: {
  params: Promise<{ slug: string }>;
}) {
  const { slug } = await params;
  const result = await getCatalogProductResult(slug);

  if (!result.ok) {
    if (result.notFound) notFound();
    return (
      <main className="min-h-screen bg-background">
        <SiteHeader />
        <div className="mx-auto max-w-[1040px] px-4 py-16 sm:px-8">
          <CatalogErrorBanner
            title="Không thể tải thông tin sản phẩm"
            message={`${result.error} Hệ thống không hiển thị dữ liệu mẫu để tránh sai lệch giá bán và tồn kho.`}
          />
        </div>
        <SiteFooter />
      </main>
    );
  }

  const product = result.data;

  return (
    <main className="min-h-screen bg-background">
      <SiteHeader />
      <div className="mx-auto max-w-[1440px] px-4 pt-6 sm:px-8 lg:px-12">
        <nav
          aria-label="Breadcrumb"
          className="flex items-center gap-1.5 text-xs text-muted-foreground"
        >
          <Link href="/" className="hover:text-foreground">
            Trang chủ
          </Link>
          <ChevronRight className="size-3" />
          <Link href="/san-pham" className="hover:text-foreground">
            Sản phẩm
          </Link>
          <ChevronRight className="size-3" />
          <span className="truncate text-foreground">{product.name}</span>
        </nav>
      </div>
      <ProductDetailClient product={product} />
      <ProductReviewsSection slug={product.slug} />
      <Recommendations currentSlug={product.slug} productId={product.id} />
      <SiteFooter />
    </main>
  );
}
