import { InventoryWorkbench } from '@/app/admin/ton-kho/inventory-workbench';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import {
  getInventoryDashboard,
  getInventoryShortages,
} from '@/lib/inventory-data';

export const dynamic = 'force-dynamic';

export default async function InventoryPage() {
  const [data, shortagesPayload, actor] = await Promise.all([
    getInventoryDashboard(),
    getInventoryShortages().catch(() => ({ items: [], total: 0 })),
    commerceServerRequest<{ roles: string[] }>('/auth/me').catch(
      (): { roles: string[] } => ({ roles: [] }),
    ),
  ]);
  return (
    <InventoryWorkbench
      initialData={data}
      initialShortages={shortagesPayload.items}
      canAdjust={
        actor.roles.includes('manager') || actor.roles.includes('admin')
      }
    />
  );
}
