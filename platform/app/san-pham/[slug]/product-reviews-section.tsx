'use client';

import { type SyntheticEvent, useEffect, useState } from 'react';
import { CheckCircle2, LoaderCircle, MessageSquare, Star } from 'lucide-react';

import { useAuth } from '@/components/auth/auth-provider';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { CommerceApiError, commerceRequest } from '@/lib/commerce-api-client';

type ReviewItem = {
  id: string;
  authorName: string;
  rating: number;
  fitFeedback: string | null;
  title: string | null;
  content: string;
  verifiedPurchase: boolean;
  variantName: string | null;
  createdAt: string;
};

type ReviewSummary = {
  reviewCount: number;
  averageRating: number | null;
  distribution: Record<string, number>;
  fitSummary: {
    total: number;
    runsSmallPct: number;
    trueToSizePct: number;
    runsLargePct: number;
  } | null;
};

type EligibleItem = {
  orderItemId: string;
  orderNumber: string;
  variantName: string;
};

const fitLabel: Record<string, string> = {
  runs_small: 'Hơi ôm',
  true_to_size: 'Vừa chuẩn size',
  runs_large: 'Hơi rộng',
};

export function ProductReviewsSection({ slug }: { slug: string }) {
  const { user } = useAuth();
  const [summary, setSummary] = useState<ReviewSummary | null>(null);
  const [items, setItems] = useState<ReviewItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [ratingFilter, setRatingFilter] = useState<number | null>(null);

  const [eligibleItems, setEligibleItems] = useState<EligibleItem[]>([]);
  const [orderItemId, setOrderItemId] = useState('');
  const [rating, setRating] = useState(5);
  const [fitFeedback, setFitFeedback] = useState('true_to_size');
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [notice, setNotice] = useState('');
  const [error, setError] = useState('');

  useEffect(() => {
    let active = true;
    const qs = ratingFilter ? `?rating=${ratingFilter}` : '';
    commerceRequest<{ summary: ReviewSummary; items: ReviewItem[] }>(
      `/products/${encodeURIComponent(slug)}/reviews${qs}`,
    )
      .then((res) => {
        if (!active) return;
        setSummary(res.summary);
        setItems(res.items);
      })
      .catch(() => {})
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [slug, ratingFilter]);

  useEffect(() => {
    if (!user) return;
    let active = true;
    commerceRequest<{ eligible: boolean; items: EligibleItem[] }>(
      `/products/${encodeURIComponent(slug)}/review-eligibility`,
    )
      .then((res) => {
        if (!active) return;
        setEligibleItems(res.items ?? []);
        if (res.items?.length) setOrderItemId(res.items[0]!.orderItemId);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [slug, user]);

  async function reloadAll() {
    const [reviewsRes, eligRes] = await Promise.all([
      commerceRequest<{ summary: ReviewSummary; items: ReviewItem[] }>(
        `/products/${encodeURIComponent(slug)}/reviews`,
      ),
      user
        ? commerceRequest<{ eligible: boolean; items: EligibleItem[] }>(
            `/products/${encodeURIComponent(slug)}/review-eligibility`,
          ).catch(() => ({ eligible: false, items: [] }))
        : Promise.resolve({ eligible: false, items: [] }),
    ]);
    setSummary(reviewsRes.summary);
    setItems(reviewsRes.items);
    setEligibleItems(eligRes.items ?? []);
    if (eligRes.items?.length) setOrderItemId(eligRes.items[0]!.orderItemId);
  }

  async function submitReview(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!orderItemId) return;
    setSubmitting(true);
    setError('');
    setNotice('');
    try {
      await commerceRequest(`/products/${encodeURIComponent(slug)}/reviews`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          orderItemId,
          rating,
          fitFeedback,
          title: title.trim() || null,
          content: content.trim(),
        }),
      });
      setTitle('');
      setContent('');
      setNotice('Cảm ơn bạn! Đánh giá đã được ghi nhận và công khai.');
      await reloadAll();
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể gửi đánh giá lúc này.',
      );
    } finally {
      setSubmitting(false);
    }
  }

  const totalReviews = summary?.reviewCount ?? 0;

  return (
    <section
      id="danh-gia"
      className="scroll-mt-28 border-y border-border bg-[#f1e9dd]"
    >
      <div className="mx-auto grid max-w-[1440px] gap-10 px-4 py-16 sm:px-8 lg:grid-cols-[.75fr_1.25fr] lg:px-12">
        <div>
          <p className="text-xs font-semibold uppercase tracking-[0.18em] text-accent">
            Đánh giá từ khách đã nhận hàng
          </p>
          <h2 className="mt-3 font-heading text-4xl font-semibold">
            Phản hồi thực tế
          </h2>

          {loading ? (
            <div className="mt-6 flex items-center gap-2 text-sm text-muted-foreground">
              <LoaderCircle className="size-4 animate-spin" /> Đang tải đánh giá…
            </div>
          ) : totalReviews > 0 && summary?.averageRating != null ? (
            <>
              <div className="mt-7 flex items-end gap-3">
                <strong className="font-heading text-6xl">
                  {summary.averageRating}
                </strong>
                <div className="pb-2">
                  <div className="flex gap-0.5 text-accent">
                    {Array.from({ length: 5 }).map((_, i) => (
                      <Star
                        key={i}
                        className={`size-4 ${i < Math.round(summary.averageRating ?? 0) ? 'fill-current' : 'text-border'}`}
                      />
                    ))}
                  </div>
                  <p className="mt-1 text-xs text-muted-foreground">
                    Từ {totalReviews} đánh giá đã xác minh mua hàng
                  </p>
                </div>
              </div>
              <div className="mt-6 space-y-2">
                {[5, 4, 3, 2, 1].map((star) => {
                  const cnt = summary.distribution[String(star)] ?? 0;
                  const pct = totalReviews ? Math.round((cnt * 100) / totalReviews) : 0;
                  return (
                    <button
                      key={star}
                      type="button"
                      onClick={() =>
                        setRatingFilter((prev) => (prev === star ? null : star))
                      }
                      className={`flex w-full items-center gap-3 rounded-lg px-2 py-1 text-xs transition ${ratingFilter === star ? 'bg-primary/10 font-semibold' : 'hover:bg-primary/5'}`}
                    >
                      <span className="w-10 text-left">{star} sao</span>
                      <div className="h-1.5 flex-1 overflow-hidden rounded-full bg-primary/10">
                        <div
                          className="h-full rounded-full bg-primary"
                          style={{ width: `${pct}%` }}
                        />
                      </div>
                      <span className="w-10 text-right">{cnt}</span>
                    </button>
                  );
                })}
              </div>
              {summary.fitSummary ? (
                <div className="mt-6 rounded-xl bg-card/80 p-4 text-xs">
                  <p className="font-semibold">Cảm nhận phom dáng ({summary.fitSummary.total} lượt)</p>
                  <div className="mt-2 grid grid-cols-3 gap-2 text-center">
                    <div className="rounded-lg bg-secondary/70 p-2">
                      <p className="font-semibold">{summary.fitSummary.runsSmallPct}%</p>
                      <p className="text-muted-foreground">Hơi ôm</p>
                    </div>
                    <div className="rounded-lg bg-secondary/70 p-2">
                      <p className="font-semibold">{summary.fitSummary.trueToSizePct}%</p>
                      <p className="text-muted-foreground">Chuẩn size</p>
                    </div>
                    <div className="rounded-lg bg-secondary/70 p-2">
                      <p className="font-semibold">{summary.fitSummary.runsLargePct}%</p>
                      <p className="text-muted-foreground">Hơi rộng</p>
                    </div>
                  </div>
                </div>
              ) : null}
            </>
          ) : (
            <div className="mt-6 rounded-2xl bg-card/80 p-5 text-sm text-muted-foreground">
              Chưa có đánh giá nào cho sản phẩm này. Điểm đánh giá sẽ chỉ được tính khi có phản hồi từ khách hàng đã nhận hàng.
            </div>
          )}
        </div>

        <div className="space-y-6">
          {user && eligibleItems.length > 0 ? (
            <form
              onSubmit={submitReview}
              className="rounded-2xl border border-border bg-card p-6 shadow-sm"
            >
              <h3 className="flex items-center gap-2 font-heading text-2xl font-semibold">
                <MessageSquare className="size-5 text-accent" /> Viết đánh giá sản phẩm bạn đã mua
              </h3>
              <div className="mt-4 grid gap-4 sm:grid-cols-2">
                <div>
                  <Label>Sản phẩm trong đơn đã nhận</Label>
                  <select
                    value={orderItemId}
                    onChange={(e) => setOrderItemId(e.target.value)}
                    className="mt-1.5 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                  >
                    {eligibleItems.map((item) => (
                      <option key={item.orderItemId} value={item.orderItemId}>
                        {item.orderNumber} · {item.variantName}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <Label>Đánh giá sao</Label>
                  <div className="mt-1.5 flex h-10 items-center gap-1.5">
                    {[1, 2, 3, 4, 5].map((s) => (
                      <button
                        key={s}
                        type="button"
                        onClick={() => setRating(s)}
                        aria-label={`Chọn ${s} sao`}
                        className="p-1"
                      >
                        <Star
                          className={`size-6 ${s <= rating ? 'fill-accent text-accent' : 'text-border'}`}
                        />
                      </button>
                    ))}
                  </div>
                </div>
                <div>
                  <Label>Cảm nhận phom dáng</Label>
                  <select
                    value={fitFeedback}
                    onChange={(e) => setFitFeedback(e.target.value)}
                    className="mt-1.5 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                  >
                    <option value="true_to_size">Vừa chuẩn size</option>
                    <option value="runs_small">Hơi ôm</option>
                    <option value="runs_large">Hơi rộng</option>
                  </select>
                </div>
                <div>
                  <Label>Tiêu đề ngắn (không bắt buộc)</Label>
                  <Input
                    value={title}
                    onChange={(e) => setTitle(e.target.value)}
                    placeholder="VD: Chất vải thoáng, đứng phom"
                    className="mt-1.5"
                  />
                </div>
                <div className="sm:col-span-2">
                  <Label>Nhận xét chi tiết *</Label>
                  <Textarea
                    required
                    minLength={5}
                    rows={3}
                    value={content}
                    onChange={(e) => setContent(e.target.value)}
                    placeholder="Chia sẻ trải nghiệm thực tế về chất liệu, màu sắc và kích thước…"
                    className="mt-1.5"
                  />
                </div>
              </div>
              {error ? (
                <p role="alert" className="mt-3 text-sm text-destructive">
                  {error}
                </p>
              ) : null}
              {notice ? (
                <p className="mt-3 flex items-center gap-1.5 text-sm text-emerald-700">
                  <CheckCircle2 className="size-4" /> {notice}
                </p>
              ) : null}
              <Button
                type="submit"
                disabled={submitting}
                className="mt-4 rounded-full"
              >
                {submitting ? (
                  <LoaderCircle className="size-4 animate-spin" />
                ) : null}
                Gửi đánh giá
              </Button>
            </form>
          ) : null}

          {items.length ? (
            <div className="grid gap-4 sm:grid-cols-2">
              {items.map((review) => (
                <article key={review.id} className="rounded-2xl bg-card p-6">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex gap-0.5 text-accent">
                      {Array.from({ length: 5 }).map((_, i) => (
                        <Star
                          key={i}
                          className={`size-3.5 ${i < review.rating ? 'fill-current' : 'text-border'}`}
                        />
                      ))}
                    </div>
                    {review.fitFeedback ? (
                      <Badge variant="secondary" className="text-[10px]">
                        {fitLabel[review.fitFeedback] ?? review.fitFeedback}
                      </Badge>
                    ) : null}
                  </div>
                  {review.title ? (
                    <p className="mt-3 font-semibold">{review.title}</p>
                  ) : null}
                  <p className="mt-2 text-sm leading-7">“{review.content}”</p>
                  <div className="mt-5 border-t border-border pt-3 text-xs">
                    <p className="font-semibold text-foreground">
                      {review.authorName}
                    </p>
                    <p className="mt-1 text-muted-foreground">
                      {review.verifiedPurchase ? 'Đã mua hàng' : 'Khách hàng'}
                      {review.variantName ? ` · ${review.variantName}` : ''} ·{' '}
                      {new Intl.DateTimeFormat('vi-VN', {
                        dateStyle: 'medium',
                      }).format(new Date(review.createdAt))}
                    </p>
                  </div>
                </article>
              ))}
            </div>
          ) : (
            <div className="rounded-2xl border border-dashed border-border bg-card/60 p-8 text-center text-sm text-muted-foreground">
              {ratingFilter
                ? `Không có đánh giá ${ratingFilter} sao.`
                : 'Chưa có nhận xét nào được đăng cho sản phẩm này.'}
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
