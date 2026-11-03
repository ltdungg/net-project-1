import { commerceServerRequest } from '@/lib/commerce-api-server';
import type {
  InventoryDashboard,
  InventoryShortageRow,
} from '@/lib/inventory-contract';

export * from '@/lib/inventory-contract';

export async function getInventoryDashboard(): Promise<InventoryDashboard> {
  return commerceServerRequest<InventoryDashboard>('/admin/inventory');
}

export async function getInventoryShortages(): Promise<{
  items: InventoryShortageRow[];
  total: number;
}> {
  return commerceServerRequest<{
    items: InventoryShortageRow[];
    total: number;
  }>('/admin/inventory/shortages');
}
