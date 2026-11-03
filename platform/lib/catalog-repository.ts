import {
  type CatalogProduct,
  normalizeAssetUrl,
  normalizeProduct,
} from '@/lib/catalog-data';
import { commerceServerRequest } from '@/lib/commerce-api-server';

export { normalizeAssetUrl, normalizeProduct };

export type CatalogLoadResult<T> =
  | { ok: true; data: T }
  | { ok: false; error: string; notFound?: boolean };

export type StorefrontFacets = {
  categories: { slug: string; name: string; count: number }[];
  sizes: { value: string; count: number }[];
  colors: { name: string; hex: string; count: number }[];
  priceRange: { minCents: number; maxCents: number };
};

export type StorefrontSearchResponse = {
  items: CatalogProduct[];
  total: number;
  page: number;
  pageSize: number;
  facets: StorefrontFacets;
};

export async function listCatalogProductsResult(options?: {
  includeDrafts?: boolean;
}): Promise<CatalogLoadResult<CatalogProduct[]>> {
  try {
    const endpoint = options?.includeDrafts
      ? '/admin/products?limit=100'
      : '/products';
    const result = await commerceServerRequest<{
      items: CatalogProduct[];
      total: number;
    }>(endpoint);
    return { ok: true, data: result.items.map(normalizeProduct) };
  } catch (error) {
    return {
      ok: false,
      error:
        error instanceof Error && error.message
          ? error.message
          : 'Không thể tải danh mục sản phẩm từ máy chủ.',
    };
  }
}

export async function searchCatalogProductsResult(params: {
  q?: string;
  category?: string;
  size?: string;
  color?: string;
  minPrice?: number;
  maxPrice?: number;
  saleOnly?: boolean;
  newOnly?: boolean;
  featured?: boolean;
  inStockOnly?: boolean;
  sort?: string;
  page?: number;
  pageSize?: number;
}): Promise<CatalogLoadResult<StorefrontSearchResponse>> {
  try {
    const qs = new URLSearchParams();
    if (params.q) qs.set('q', params.q);
    if (params.category) qs.set('category', params.category);
    if (params.size) qs.set('size', params.size);
    if (params.color) qs.set('color', params.color);
    if (params.minPrice !== undefined) qs.set('minPrice', String(params.minPrice));
    if (params.maxPrice !== undefined) qs.set('maxPrice', String(params.maxPrice));
    if (params.saleOnly) qs.set('saleOnly', 'true');
    if (params.newOnly) qs.set('newOnly', 'true');
    if (params.featured) qs.set('featured', 'true');
    if (params.inStockOnly) qs.set('inStockOnly', 'true');
    if (params.sort) qs.set('sort', params.sort);
    if (params.page) qs.set('page', String(params.page));
    if (params.pageSize) qs.set('pageSize', String(params.pageSize));

    const result = await commerceServerRequest<StorefrontSearchResponse>(
      `/products?${qs.toString()}`,
    );
    return {
      ok: true,
      data: {
        ...result,
        items: result.items.map(normalizeProduct),
      },
    };
  } catch (error) {
    return {
      ok: false,
      error:
        error instanceof Error && error.message
          ? error.message
          : 'Tạm thời không tải được danh mục sản phẩm thực tế.',
    };
  }
}

export async function getCatalogProductResult(
  slug: string,
): Promise<CatalogLoadResult<CatalogProduct>> {
  try {
    const product = await commerceServerRequest<CatalogProduct>(
      `/products/${encodeURIComponent(slug)}`,
    );
    return { ok: true, data: normalizeProduct(product) };
  } catch (error) {
    const message = error instanceof Error ? error.message : '';
    const notFound = message.includes('Không tìm thấy sản phẩm');
    return {
      ok: false,
      notFound,
      error:
        message || 'Tạm thời không tải được thông tin bán hàng của sản phẩm.',
    };
  }
}
