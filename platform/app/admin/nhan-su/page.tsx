import { PageHeader } from '@/components/admin/page-header';
import { requireManagementRole } from '@/lib/admin-auth';
import { StaffManager } from './staff-manager';

export const dynamic = 'force-dynamic';

export default async function StaffPage() {
  const user = await requireManagementRole();
  return (
    <>
      <PageHeader
        eyebrow="Nhân sự & Phân quyền"
        title="Quản trị nhân viên"
        description="Tạo hoặc mời nhân viên, giao quyền theo công việc (kho, tài chính, khuyến mãi, khách hàng), khóa tài khoản khi nghỉ việc và xem lịch sử thay đổi."
      />
      <StaffManager isAdmin={user.roles.includes('admin')} />
    </>
  );
}
