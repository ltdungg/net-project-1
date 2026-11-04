import { ReturnsWorkbench, type ReturnRequestRow } from '@/app/admin/doi-tra/returns-workbench';
import { commerceServerRequest } from '@/lib/commerce-api-server';

export const dynamic = 'force-dynamic';

export default async function ReturnsPage() {
  const [returnsData, inventory] = await Promise.all([
    commerceServerRequest<{ items: ReturnRequestRow[]; total: number }>('/admin/returns'),
    commerceServerRequest<{ warehouses: { id: string; code: string; name: string }[] }>('/admin/inventory').catch(() => ({
      warehouses: [],
    })),
  ]);
  return (
    <ReturnsWorkbench
      initialItems={returnsData.items}
      warehouses={inventory.warehouses}
    />
  );
}
