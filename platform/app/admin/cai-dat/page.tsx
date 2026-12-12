import { PageHeader } from '@/components/admin/page-header';
import { requireManagementRole } from '@/lib/admin-auth';
import { SettingsClient } from './settings-client';

export const dynamic = 'force-dynamic';

export default async function SettingsPage() {
  const user = await requireManagementRole();
  const isAdmin = user.roles.includes('admin');
  return (
    <>
      <PageHeader
        eyebrow="Cấu hình cửa hàng"
        title="Cài đặt & Chính sách bán hàng"
        description="Quản lý thông tin cửa hàng, kênh hỗ trợ, ngưỡng miễn phí giao hàng, khu vực vận chuyển và chính sách công bố."
      />
      <SettingsClient isAdmin={isAdmin} />
    </>
  );
}
