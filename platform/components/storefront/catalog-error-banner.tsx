'use client';

import { useRouter } from 'next/navigation';
import { AlertTriangle, RefreshCw } from 'lucide-react';

import { Button } from '@/components/ui/button';

export function CatalogErrorBanner({
  title = 'Tạm thời không tải được dữ liệu bán hàng',
  message = 'Hệ thống chưa xác nhận được giá bán và tồn kho thực tế từ máy chủ. Vui lòng thử lại sau ít giây.',
  onRetry,
}: {
  title?: string;
  message?: string;
  onRetry?: () => void;
}) {
  const router = useRouter();
  return (
    <div
      role="alert"
      className="rounded-[2rem] border border-amber-300 bg-amber-50/80 p-8 text-center text-amber-950 shadow-sm"
    >
      <AlertTriangle className="mx-auto size-10 text-amber-700" />
      <h2 className="mt-4 font-heading text-3xl font-semibold">{title}</h2>
      <p className="mx-auto mt-2 max-w-lg text-sm leading-6 text-amber-900/80">
        {message}
      </p>
      <Button
        type="button"
        variant="outline"
        className="mt-6 rounded-full border-amber-400 bg-white hover:bg-amber-100"
        onClick={() => (onRetry ? onRetry() : router.refresh())}
      >
        <RefreshCw className="size-4" /> Thử lại
      </Button>
    </div>
  );
}
