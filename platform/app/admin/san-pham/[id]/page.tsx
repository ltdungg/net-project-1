import { PageHeader } from '@/components/admin/page-header';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import { ProductEditorClient } from './product-editor-client';

export const dynamic = 'force-dynamic';

export default async function AdminProductEditPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const [{ id }, actor] = await Promise.all([
    params,
    commerceServerRequest<{ roles: string[] }>('/auth/me'),
  ]);
  const canManage = actor.roles.some(
    (role) => role === 'manager' || role === 'admin',
  );
  return (
    <>
      <PageHeader
        eyebrow="Chi tiết sản phẩm"
        title="Chỉnh sửa & quản lý bán hàng"
        description="Cập nhật thông tin sản phẩm, vòng đời bán hàng, các phiên bản màu/kích thước và thư viện hình ảnh."
      />
      <ProductEditorClient productId={id} canManage={canManage} />
    </>
  );
}
