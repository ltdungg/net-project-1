import Link from 'next/link';
import { Plus } from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { Button } from '@/components/ui/button';
import { commerceServerRequest } from '@/lib/commerce-api-server';
import { AdminProductsClient } from './admin-products-client';

export const dynamic = 'force-dynamic';

export default async function AdminProductsPage() {
  const actor = await commerceServerRequest<{ roles: string[] }>('/auth/me');
  const canManage = actor.roles.some(
    (role) => role === 'manager' || role === 'admin',
  );
  return (
    <>
      <PageHeader
        title="Sản phẩm"
        description="Quản lý vòng đời (nháp, đang bán, ngừng bán, lưu trữ), phiên bản màu/size, bảng giá và hình ảnh."
        action={
          canManage ? (
            <Button
              nativeButton={false}
              className="rounded-full"
              render={<Link href="/admin/san-pham/moi" />}
            >
              <Plus /> Thêm sản phẩm
            </Button>
          ) : null
        }
      />
      <AdminProductsClient canManage={canManage} />
    </>
  );
}
