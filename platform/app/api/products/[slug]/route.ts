import { fail, ok } from '@/lib/api-response';
import { getCatalogProductResult } from '@/lib/catalog-repository';

export async function GET(
  _request: Request,
  context: { params: Promise<{ slug: string }> },
) {
  const { slug } = await context.params;
  const result = await getCatalogProductResult(slug);
  if (!result.ok) {
    return fail(
      result.notFound ? 'PRODUCT_NOT_FOUND' : 'CATALOG_UNAVAILABLE',
      result.error,
      result.notFound ? 404 : 503,
    );
  }
  return ok(result.data);
}
