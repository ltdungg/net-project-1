import { PageHeader } from '@/components/admin/page-header';
import { ReviewsModerator } from './reviews-moderator';

export const dynamic = 'force-dynamic';

export default function AdminReviewsPage() {
  return (
    <>
      <PageHeader
        eyebrow="Phản hồi khách hàng"
        title="Kiểm duyệt đánh giá sản phẩm"
        description="Theo dõi đánh giá từ khách đã nhận hàng và xử lý nội dung vi phạm. Điểm đánh giá hiển thị được tính trực tiếp từ các đánh giá hợp lệ."
      />
      <ReviewsModerator />
    </>
  );
}
