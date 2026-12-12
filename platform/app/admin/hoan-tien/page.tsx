import {
  RefundsWorkbench,
  type RefundRow,
  type RefundSummary,
} from '@/app/admin/hoan-tien/refunds-workbench';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import { requireManagementRole } from '@/lib/admin-auth';

export const dynamic = 'force-dynamic';

export default async function RefundsPage() {
  await requireManagementRole();
  const data = await commerceServerRequest<{
    items: RefundRow[];
    summary: RefundSummary;
  }>('/admin/refunds');
  return (
    <RefundsWorkbench
      initialItems={data.items}
      initialSummary={data.summary}
    />
  );
}
