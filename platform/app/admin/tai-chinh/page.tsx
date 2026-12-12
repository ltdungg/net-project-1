import {
  FinanceWorkbench,
  type CodBatchRow,
  type CodCollectionRow,
  type CodSummary,
  type FinanceOverview,
} from '@/app/admin/tai-chinh/finance-workbench';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import { requireManagementRole } from '@/lib/admin-auth';

export const dynamic = 'force-dynamic';

export default async function FinancePage() {
  await requireManagementRole();
  const [finance, collectionsRes, batchesRes] = await Promise.all([
    commerceServerRequest<FinanceOverview>('/admin/finance'),
    commerceServerRequest<{ items: CodCollectionRow[]; summary: CodSummary }>(
      '/admin/cod/collections',
    ).catch(() => ({
      items: [],
      summary: {
        pendingCollectionCents: 0,
        collectedPendingRemittanceCents: 0,
        remittedCents: 0,
        carrierFeeCents: 0,
        varianceCents: 0,
      },
    })),
    commerceServerRequest<{ items: CodBatchRow[] }>('/admin/cod/batches').catch(
      () => ({ items: [] }),
    ),
  ]);
  return (
    <FinanceWorkbench
      finance={finance}
      initialCollections={collectionsRes.items}
      initialCodSummary={collectionsRes.summary}
      initialBatches={batchesRes.items}
    />
  );
}
