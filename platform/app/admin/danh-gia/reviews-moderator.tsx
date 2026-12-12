'use client';

import { useEffect, useState } from 'react';
import { LoaderCircle, Star } from 'lucide-react';

import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { CommerceApiError, commerceRequest } from '@/lib/commerce-api-client';

type AdminReview = {
  id: string;
  productName: string;
  productSlug: string;
  orderNumber: string;
  authorName: string;
  rating: number;
  title: string | null;
  content: string;
  status: string;
  moderationReason: string | null;
  createdAt: string;
};

export function ReviewsModerator() {
  const [items, setItems] = useState<AdminReview[]>([]);
  const [status, setStatus] = useState('');
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  async function load() {
    setLoading(true);
    setError('');
    try {
      const qs = new URLSearchParams();
      if (status) qs.set('status', status);
      if (search.trim()) qs.set('search', search.trim());
      const res = await commerceRequest<{ items: AdminReview[] }>(
        `/admin/reviews?${qs.toString()}`,
      );
      setItems(res.items);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể tải danh sách đánh giá.',
      );
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    let active = true;
    const qs = new URLSearchParams();
    if (status) qs.set('status', status);
    commerceRequest<{ items: AdminReview[] }>(`/admin/reviews?${qs.toString()}`)
      .then((res) => {
        if (active) setItems(res.items);
      })
      .catch((reason) => {
        if (active) {
          setError(
            reason instanceof CommerceApiError
              ? reason.message
              : 'Không thể tải danh sách đánh giá.',
          );
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [status]);

  async function moderate(
    id: string,
    nextStatus: 'published' | 'hidden' | 'flagged' | 'rejected',
  ) {
    let reason = '';
    if (nextStatus !== 'published') {
      const val = window.prompt(
        'Nhập lý do kiểm duyệt nội dung vi phạm:',
        'Nội dung không phù hợp / vi phạm quy tắc cộng đồng',
      );
      if (val === null) return;
      reason = val.trim();
      if (!reason) return;
    }
    try {
      await commerceRequest(`/admin/reviews/${encodeURIComponent(id)}/moderate`, {
        method: 'PATCH',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ status: nextStatus, reason: reason || null }),
      });
      await load();
    } catch (err) {
      setError(
        err instanceof CommerceApiError
          ? err.message
          : 'Không thể cập nhật trạng thái đánh giá.',
      );
    }
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap gap-2">
        {[
          ['', 'Tất cả'],
          ['published', 'Đang hiển thị'],
          ['flagged', 'Bị gắn cờ'],
          ['hidden', 'Đã ẩn'],
          ['rejected', 'Đã từ chối'],
        ].map(([val, label]) => (
          <Button
            key={label}
            type="button"
            size="sm"
            variant={status === val ? 'default' : 'outline'}
            className="rounded-full"
            onClick={() => {
              setLoading(true);
              setStatus(val);
            }}
          >
            {label}
          </Button>
        ))}
      </div>

      <div className="rounded-2xl bg-card p-6 shadow-sm">
        <div className="mb-4 flex gap-3">
          <Input
            placeholder="Tìm theo sản phẩm, người đánh giá hoặc nội dung…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="max-w-sm"
          />
          <Button type="button" variant="outline" onClick={() => void load()}>
            Tìm kiếm
          </Button>
        </div>
        {error ? (
          <p role="alert" className="mb-4 text-sm text-destructive">
            {error}
          </p>
        ) : null}
        {loading ? (
          <LoaderCircle className="mx-auto my-10 size-6 animate-spin text-accent" />
        ) : items.length ? (
          <div className="space-y-3">
            {items.map((r) => (
              <article
                key={r.id}
                className="flex flex-col justify-between gap-4 rounded-xl border border-border p-4 lg:flex-row lg:items-center"
              >
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge variant={r.status === 'published' ? 'secondary' : 'destructive'}>
                      {r.status}
                    </Badge>
                    <span className="font-semibold">{r.productName}</span>
                    <span className="font-mono text-xs text-muted-foreground">
                      ({r.orderNumber})
                    </span>
                    <span className="inline-flex items-center gap-0.5 text-xs font-semibold text-accent">
                      <Star className="size-3.5 fill-current" /> {r.rating}
                    </span>
                  </div>
                  {r.title ? <p className="text-sm font-medium">{r.title}</p> : null}
                  <p className="text-sm text-muted-foreground">“{r.content}”</p>
                  <p className="text-xs text-muted-foreground">
                    Bởi {r.authorName} ·{' '}
                    {new Intl.DateTimeFormat('vi-VN', {
                      dateStyle: 'short',
                      timeStyle: 'short',
                    }).format(new Date(r.createdAt))}
                  </p>
                  {r.moderationReason ? (
                    <p className="text-xs text-destructive">
                      Lý do xử lý: {r.moderationReason}
                    </p>
                  ) : null}
                </div>
                <div className="flex flex-wrap gap-2">
                  {r.status !== 'published' ? (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => void moderate(r.id, 'published')}
                    >
                      Hiển thị lại
                    </Button>
                  ) : null}
                  {r.status === 'published' ? (
                    <>
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => void moderate(r.id, 'hidden')}
                      >
                        Ẩn
                      </Button>
                      <Button
                        size="sm"
                        variant="destructive"
                        onClick={() => void moderate(r.id, 'rejected')}
                      >
                        Từ chối vi phạm
                      </Button>
                    </>
                  ) : null}
                </div>
              </article>
            ))}
          </div>
        ) : (
          <p className="py-10 text-center text-sm text-muted-foreground">
            Chưa có đánh giá nào khớp bộ lọc.
          </p>
        )}
      </div>
    </div>
  );
}
