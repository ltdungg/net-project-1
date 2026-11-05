import { redirect } from 'next/navigation';
import { PageHeader } from '@/components/admin/page-header';
import { requireManagementRole } from '@/lib/admin-auth';
import { LogsWorkspace } from './logs-workspace';

export const dynamic = 'force-dynamic';

export default async function BackendLogsPage() {
  const user = await requireManagementRole();
  if (!user.roles.includes('admin')) redirect('/admin');
  return (
    <>
      <PageHeader
        eyebrow="Vận hành & Kiểm toán"
        title="Nhật ký hệ thống & Thông báo"
        description="Theo dõi log backend, lịch sử thay đổi kiểm toán (audit logs) và trạng thái gửi email giao dịch."
      />
      <LogsWorkspace />
    </>
  );
}
