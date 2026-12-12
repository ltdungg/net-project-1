import { NextRequest } from 'next/server';

import { fail, ok } from '@/lib/api-response';
import { searchCatalogProductsResult } from '@/lib/catalog-repository';

export async function GET(request: NextRequest) {
  const result = await searchCatalogProductsResult({
    q: request.nextUrl.searchParams.get('q')?.trim() || undefined,
    category: request.nextUrl.searchParams.get('category')?.trim() || undefined,
    featured: request.nextUrl.searchParams.get('featured') === 'true',
  });
  if (!result.ok) {
    return fail('CATALOG_UNAVAILABLE', result.error, 503);
  }
  return ok(result.data);
}
