'use client';

import { type SyntheticEvent, useState } from 'react';
import { useRouter } from 'next/navigation';
import {
  LoaderCircle,
  PauseCircle,
  Pencil,
  PlayCircle,
  Plus,
  StopCircle,
  TicketPercent,
} from 'lucide-react';

import { PageHeader } from '@/components/admin/page-header';
import { StatusBadge } from '@/components/admin/status-badge';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
  NativeSelect,
  NativeSelectOption,
} from '@/components/ui/native-select';
import { Textarea } from '@/components/ui/textarea';
import { formatVnd } from '@/lib/catalog-data';
import { commerceRaw } from '@/lib/commerce-api-client';

type PromotionView = {
  id: string;
  couponId: string | null;
  name: string;
  description: string | null;
  code: string;
  type: string;
  value: number;
  minSubtotalCents: number;
  maxDiscountCents: number | null;
  usageCount: number;
  usageLimit: number | null;
  usageLimitPerCustomer: number;
  startsAt: number;
  endsAt: number;
  endedEarlyAt: number | null;
  endedReason: string | null;
  status: string;
  couponStatus: string;
  typeLabel: string;
  usage: string;
  period: string;
  effectiveStatus: string;
  reservedCount: number;
  committedCount: number;
  releasedCount: number;
  totalDiscountCents: number;
  totalShippingDiscountCents: number;
};

function formString(form: FormData, name: string) {
  const value = form.get(name);
  return typeof value === 'string' ? value : '';
}

function toLocalDateTimeInput(epochMs: number) {
  const date = new Date(epochMs);
  const offsetMs = date.getTimezoneOffset() * 60_000;
  return new Date(date.getTime() - offsetMs).toISOString().slice(0, 16);
}

export function PromotionCenter({
  promotions,
}: {
  promotions: PromotionView[];
}) {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState<PromotionView | null>(null);
  const [endingTarget, setEndingTarget] = useState<PromotionView | null>(null);
  const [endReason, setEndReason] = useState('');
  const [statusFilter, setStatusFilter] = useState<string>('all');
  const [query, setQuery] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [statusError, setStatusError] = useState('');

  async function submitCreate(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError('');
    const form = new FormData(event.currentTarget);
    const response = await commerceRaw('/admin/promotions', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        name: form.get('name'),
        description: form.get('description'),
        code: formString(form, 'code').toUpperCase(),
        type: form.get('type'),
        value: Number(form.get('value')),
        minSubtotalCents: Number(form.get('minSubtotalCents')),
        maxDiscountCents: form.get('maxDiscountCents')
          ? Number(form.get('maxDiscountCents'))
          : undefined,
        usageLimit: form.get('usageLimit')
          ? Number(form.get('usageLimit'))
          : undefined,
        usageLimitPerCustomer: form.get('usageLimitPerCustomer')
          ? Number(form.get('usageLimitPerCustomer'))
          : 1,
        status: formString(form, 'status') || 'active',
        startsAt: new Date(formString(form, 'startsAt')).getTime(),
        endsAt: new Date(formString(form, 'endsAt')).getTime(),
      }),
    });
    const payload = (await response.json()) as {
      error?: { message?: string } | null;
    };
    if (!response.ok) {
      setError(payload.error?.message ?? 'Chưa thể tạo khuyến mãi.');
      setBusy(false);
      return;
    }
    setOpen(false);
    setBusy(false);
    router.refresh();
  }

  async function submitEdit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editing) return;
    setBusy(true);
    setError('');
    const form = new FormData(event.currentTarget);
    const response = await commerceRaw(`/admin/promotions/${editing.id}`, {
      method: 'PATCH',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        name: form.get('name'),
        description: form.get('description'),
        value: Number(form.get('value')),
        minSubtotalCents: Number(form.get('minSubtotalCents')),
        maxDiscountCents: form.get('maxDiscountCents')
          ? Number(form.get('maxDiscountCents'))
          : null,
        usageLimit: form.get('usageLimit')
          ? Number(form.get('usageLimit'))
          : null,
        usageLimitPerCustomer: form.get('usageLimitPerCustomer')
          ? Number(form.get('usageLimitPerCustomer'))
          : 1,
        startsAt: new Date(formString(form, 'startsAt')).getTime(),
        endsAt: new Date(formString(form, 'endsAt')).getTime(),
      }),
    });
    const payload = (await response.json()) as {
      error?: { message?: string } | null;
    };
    if (!response.ok) {
      setError(payload.error?.message ?? 'Chưa thể cập nhật khuyến mãi.');
      setBusy(false);
      return;
    }
    setEditing(null);
    setBusy(false);
    router.refresh();
  }

  async function changeLifecycle(
    promotion: PromotionView,
    action: 'activate' | 'pause' | 'end' | 'archive',
    reason?: string,
  ) {
    setBusy(true);
    setStatusError('');
    const response = await commerceRaw(
      `/admin/promotions/${promotion.id}/status`,
      {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ action, reason }),
      },
    );
    const payload = (await response.json()) as {
      error?: { message?: string } | null;
    };
    setBusy(false);
    if (!response.ok) {
      setStatusError(
        payload.error?.message ?? 'Không thể cập nhật trạng thái khuyến mãi.',
      );
      return;
    }
    setEndingTarget(null);
    setEndReason('');
    router.refresh();
  }

  const [defaultStartMs] = useState(() => Date.now());
  const defaultEndMs = defaultStartMs + 30 * 24 * 60 * 60 * 1000;

  const normalizedQuery = query.trim().toLowerCase();
  const visible = promotions.filter((p) => {
    const matchesStatus =
      statusFilter === 'all' || p.effectiveStatus === statusFilter;
    const matchesSearch =
      !normalizedQuery ||
      p.name.toLowerCase().includes(normalizedQuery) ||
      p.code.toLowerCase().includes(normalizedQuery);
    return matchesStatus && matchesSearch;
  });

  return (
    <>
      <PageHeader
        title="Khuyến mãi"
        description="Quản lý vòng đời chương trình, giới hạn mỗi khách, lượt đang giữ và mức giảm thực tế."
        action={
          <Button
            onClick={() => {
              setError('');
              setOpen(true);
            }}
            className="rounded-full"
          >
            <Plus /> Tạo chương trình
          </Button>
        }
      />

      <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-2">
          {[
            ['all', 'Tất cả'],
            ['active', 'Đang chạy'],
            ['scheduled', 'Đã lên lịch'],
            ['draft', 'Bản nháp'],
            ['paused', 'Tạm dừng'],
            ['ended', 'Kết thúc sớm'],
          ].map(([key, label]) => (
            <button
              key={key}
              type="button"
              onClick={() => setStatusFilter(key)}
              className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                statusFilter === key
                  ? 'bg-primary text-primary-foreground'
                  : 'border border-border bg-card text-muted-foreground hover:text-foreground'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
        <Input
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Tìm theo tên hoặc mã..."
          aria-label="Tìm khuyến mãi"
          className="h-9 max-w-xs"
        />
      </div>

      {statusError ? (
        <div
          role="alert"
          className="mb-4 rounded-xl border border-destructive/20 bg-destructive/5 px-4 py-3 text-sm text-destructive"
        >
          {statusError}
        </div>
      ) : null}

      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
        {visible.map((promotion) => (
          <article
            key={promotion.id}
            className="flex flex-col justify-between rounded-2xl border border-border/60 bg-card p-5 shadow-sm"
          >
            <div>
              <div className="flex items-start justify-between">
                <span className="flex size-10 items-center justify-center rounded-xl bg-accent/10 text-accent">
                  <TicketPercent />
                </span>
                <StatusBadge status={promotion.effectiveStatus} />
              </div>
              <h2 className="mt-4 font-heading text-2xl font-semibold">
                {promotion.name}
              </h2>
              <p className="mt-1 font-mono text-xs text-muted-foreground">
                {promotion.code}
              </p>
              {promotion.description ? (
                <p className="mt-2 line-clamp-2 text-xs text-muted-foreground">
                  {promotion.description}
                </p>
              ) : null}

              <dl className="mt-4 space-y-2.5 border-t border-border pt-4 text-sm">
                <div className="flex justify-between">
                  <dt className="text-muted-foreground">Ưu đãi</dt>
                  <dd className="font-semibold">{promotion.typeLabel}</dd>
                </div>
                <div className="flex justify-between">
                  <dt className="text-muted-foreground">Lượt sử dụng</dt>
                  <dd>
                    {promotion.usage} (tối đa {promotion.usageLimitPerCustomer}
                    /khách)
                  </dd>
                </div>
                <div className="flex justify-between text-xs">
                  <dt className="text-muted-foreground">Phân rã lượt</dt>
                  <dd>
                    Giữ {promotion.reservedCount} · Xác nhận{' '}
                    {promotion.committedCount} · Hoàn {promotion.releasedCount}
                  </dd>
                </div>
                <div className="flex justify-between text-xs">
                  <dt className="text-muted-foreground">Mức giảm thực tế</dt>
                  <dd className="font-medium">
                    {formatVnd(promotion.totalDiscountCents)}
                    {promotion.totalShippingDiscountCents > 0
                      ? ` (+ship ${formatVnd(promotion.totalShippingDiscountCents)})`
                      : ''}
                  </dd>
                </div>
                <div className="flex justify-between gap-4">
                  <dt className="text-muted-foreground">Thời gian</dt>
                  <dd className="text-right text-xs">{promotion.period}</dd>
                </div>
                {promotion.endedReason ? (
                  <div className="rounded-lg bg-red-50 px-2.5 py-1.5 text-xs text-red-700">
                    Kết thúc sớm: {promotion.endedReason}
                  </div>
                ) : null}
              </dl>
            </div>

            <div className="mt-4 flex flex-wrap gap-2 border-t border-border pt-3">
              <Button
                type="button"
                size="sm"
                variant="outline"
                disabled={busy}
                onClick={() => {
                  setError('');
                  setEditing(promotion);
                }}
              >
                <Pencil className="size-3.5" /> Sửa
              </Button>
              {['draft', 'paused'].includes(promotion.status) ? (
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  disabled={busy}
                  onClick={() => void changeLifecycle(promotion, 'activate')}
                >
                  <PlayCircle className="size-3.5" /> Kích hoạt
                </Button>
              ) : null}
              {promotion.status === 'active' ? (
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  disabled={busy}
                  onClick={() => void changeLifecycle(promotion, 'pause')}
                >
                  <PauseCircle className="size-3.5" /> Tạm dừng
                </Button>
              ) : null}
              {!['ended', 'archived'].includes(promotion.status) ? (
                <Button
                  type="button"
                  size="sm"
                  variant="ghost"
                  className="text-destructive hover:text-destructive"
                  disabled={busy}
                  onClick={() => {
                    setEndReason('');
                    setEndingTarget(promotion);
                  }}
                >
                  <StopCircle className="size-3.5" /> Kết thúc sớm
                </Button>
              ) : null}
            </div>
          </article>
        ))}
      </div>

      {/* Create Dialog */}
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="sm:max-w-2xl">
          <form onSubmit={submitCreate}>
            <DialogHeader>
              <DialogTitle className="font-heading text-2xl">
                Tạo chương trình khuyến mãi
              </DialogTitle>
              <DialogDescription>
                Voucher được kiểm tra ở backend theo thời gian, giá trị đơn và
                giới hạn sử dụng.
              </DialogDescription>
            </DialogHeader>
            <div className="grid gap-4 py-5 sm:grid-cols-2">
              <div>
                <Label htmlFor="name">Tên chương trình</Label>
                <Input id="name" name="name" required className="mt-2" />
              </div>
              <div>
                <Label htmlFor="code">Mã voucher</Label>
                <Input
                  id="code"
                  name="code"
                  required
                  pattern="[A-Za-z0-9_-]{3,40}"
                  className="mt-2 uppercase"
                />
              </div>
              <div className="sm:col-span-2">
                <Label htmlFor="description">Mô tả</Label>
                <Textarea
                  id="description"
                  name="description"
                  className="mt-2"
                />
              </div>
              <div>
                <Label htmlFor="type">Loại ưu đãi</Label>
                <NativeSelect id="type" name="type" className="mt-2 w-full">
                  <NativeSelectOption value="percentage">
                    Phần trăm
                  </NativeSelectOption>
                  <NativeSelectOption value="fixed">
                    Số tiền cố định
                  </NativeSelectOption>
                  <NativeSelectOption value="free_shipping">
                    Miễn phí vận chuyển
                  </NativeSelectOption>
                </NativeSelect>
              </div>
              <div>
                <Label htmlFor="status">Trạng thái ban đầu</Label>
                <NativeSelect id="status" name="status" className="mt-2 w-full">
                  <NativeSelectOption value="active">
                    Kích hoạt ngay
                  </NativeSelectOption>
                  <NativeSelectOption value="draft">
                    Lưu bản nháp
                  </NativeSelectOption>
                </NativeSelect>
              </div>
              <div>
                <Label htmlFor="value">Giá trị</Label>
                <Input
                  id="value"
                  name="value"
                  type="number"
                  min="0"
                  required
                  defaultValue="10"
                  className="mt-2"
                />
              </div>
              <div>
                <Label htmlFor="minSubtotalCents">Giá trị đơn tối thiểu</Label>
                <Input
                  id="minSubtotalCents"
                  name="minSubtotalCents"
                  type="number"
                  min="0"
                  step="1000"
                  required
                  defaultValue="0"
                  className="mt-2"
                />
              </div>
              <div>
                <Label htmlFor="maxDiscountCents">Giảm tối đa</Label>
                <Input
                  id="maxDiscountCents"
                  name="maxDiscountCents"
                  type="number"
                  min="0"
                  step="1000"
                  className="mt-2"
                />
              </div>
              <div>
                <Label htmlFor="usageLimit">Tổng lượt dùng</Label>
                <Input
                  id="usageLimit"
                  name="usageLimit"
                  type="number"
                  min="1"
                  className="mt-2"
                />
              </div>
              <div>
                <Label htmlFor="usageLimitPerCustomer">
                  Giới hạn mỗi khách
                </Label>
                <Input
                  id="usageLimitPerCustomer"
                  name="usageLimitPerCustomer"
                  type="number"
                  min="1"
                  defaultValue="1"
                  required
                  className="mt-2"
                />
              </div>
              <div />
              <div>
                <Label htmlFor="startsAt">Bắt đầu</Label>
                <Input
                  id="startsAt"
                  name="startsAt"
                  type="datetime-local"
                  required
                  defaultValue={toLocalDateTimeInput(defaultStartMs)}
                  className="mt-2"
                />
              </div>
              <div>
                <Label htmlFor="endsAt">Kết thúc</Label>
                <Input
                  id="endsAt"
                  name="endsAt"
                  type="datetime-local"
                  required
                  defaultValue={toLocalDateTimeInput(defaultEndMs)}
                  className="mt-2"
                />
              </div>
            </div>
            {error ? (
              <p role="alert" className="mb-4 text-sm text-destructive">
                {error}
              </p>
            ) : null}
            <DialogFooter>
              <Button
                type="button"
                variant="outline"
                onClick={() => setOpen(false)}
              >
                Hủy
              </Button>
              <Button type="submit" disabled={busy}>
                {busy ? <LoaderCircle className="animate-spin" /> : <Plus />}{' '}
                Tạo voucher
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* Edit Dialog */}
      <Dialog
        open={Boolean(editing)}
        onOpenChange={(next) => !next && setEditing(null)}
      >
        <DialogContent className="sm:max-w-2xl">
          {editing ? (
            <form key={editing.id} onSubmit={submitEdit}>
              <DialogHeader>
                <DialogTitle className="font-heading text-2xl">
                  Chỉnh sửa chương trình ({editing.code})
                </DialogTitle>
                <DialogDescription>
                  Cập nhật điều kiện áp dụng, giới hạn lượt và thời gian hiệu
                  lực.
                </DialogDescription>
              </DialogHeader>
              <div className="grid gap-4 py-5 sm:grid-cols-2">
                <div className="sm:col-span-2">
                  <Label htmlFor="edit-name">Tên chương trình</Label>
                  <Input
                    id="edit-name"
                    name="name"
                    required
                    defaultValue={editing.name}
                    className="mt-2"
                  />
                </div>
                <div className="sm:col-span-2">
                  <Label htmlFor="edit-description">Mô tả</Label>
                  <Textarea
                    id="edit-description"
                    name="description"
                    defaultValue={editing.description ?? ''}
                    className="mt-2"
                  />
                </div>
                <div>
                  <Label htmlFor="edit-value">Giá trị ({editing.type})</Label>
                  <Input
                    id="edit-value"
                    name="value"
                    type="number"
                    min="0"
                    required
                    defaultValue={editing.value}
                    className="mt-2"
                  />
                </div>
                <div>
                  <Label htmlFor="edit-minSubtotalCents">
                    Đơn tối thiểu (đ)
                  </Label>
                  <Input
                    id="edit-minSubtotalCents"
                    name="minSubtotalCents"
                    type="number"
                    min="0"
                    step="1000"
                    required
                    defaultValue={editing.minSubtotalCents}
                    className="mt-2"
                  />
                </div>
                <div>
                  <Label htmlFor="edit-maxDiscountCents">Giảm tối đa (đ)</Label>
                  <Input
                    id="edit-maxDiscountCents"
                    name="maxDiscountCents"
                    type="number"
                    min="0"
                    step="1000"
                    defaultValue={editing.maxDiscountCents ?? ''}
                    className="mt-2"
                  />
                </div>
                <div>
                  <Label htmlFor="edit-usageLimit">Tổng lượt dùng</Label>
                  <Input
                    id="edit-usageLimit"
                    name="usageLimit"
                    type="number"
                    min="1"
                    defaultValue={editing.usageLimit ?? ''}
                    className="mt-2"
                  />
                </div>
                <div>
                  <Label htmlFor="edit-usageLimitPerCustomer">
                    Giới hạn mỗi khách
                  </Label>
                  <Input
                    id="edit-usageLimitPerCustomer"
                    name="usageLimitPerCustomer"
                    type="number"
                    min="1"
                    required
                    defaultValue={editing.usageLimitPerCustomer}
                    className="mt-2"
                  />
                </div>
                <div />
                <div>
                  <Label htmlFor="edit-startsAt">Bắt đầu</Label>
                  <Input
                    id="edit-startsAt"
                    name="startsAt"
                    type="datetime-local"
                    required
                    defaultValue={toLocalDateTimeInput(editing.startsAt)}
                    className="mt-2"
                  />
                </div>
                <div>
                  <Label htmlFor="edit-endsAt">Kết thúc</Label>
                  <Input
                    id="edit-endsAt"
                    name="endsAt"
                    type="datetime-local"
                    required
                    defaultValue={toLocalDateTimeInput(editing.endsAt)}
                    className="mt-2"
                  />
                </div>
              </div>
              {error ? (
                <p role="alert" className="mb-4 text-sm text-destructive">
                  {error}
                </p>
              ) : null}
              <DialogFooter>
                <Button
                  type="button"
                  variant="outline"
                  onClick={() => setEditing(null)}
                >
                  Hủy
                </Button>
                <Button type="submit" disabled={busy}>
                  {busy ? <LoaderCircle className="animate-spin" /> : null} Lưu
                  thay đổi
                </Button>
              </DialogFooter>
            </form>
          ) : null}
        </DialogContent>
      </Dialog>

      {/* End Early Dialog */}
      <Dialog
        open={Boolean(endingTarget)}
        onOpenChange={(next) => !next && setEndingTarget(null)}
      >
        <DialogContent className="sm:max-w-md">
          {endingTarget ? (
            <>
              <DialogHeader>
                <DialogTitle className="font-heading text-xl">
                  Kết thúc sớm {endingTarget.code}?
                </DialogTitle>
                <DialogDescription>
                  Các đơn mới sẽ không thể áp dụng mã này. Các đơn đã giữ hoặc
                  xác nhận trước đó vẫn giữ nguyên snapshot giảm giá.
                </DialogDescription>
              </DialogHeader>
              <div className="py-3">
                <Label htmlFor="end-reason">Lý do kết thúc sớm</Label>
                <Input
                  id="end-reason"
                  value={endReason}
                  onChange={(e) => setEndReason(e.target.value)}
                  placeholder="Ví dụ: Đã đạt ngân sách chiến dịch"
                  className="mt-2"
                />
              </div>
              <DialogFooter>
                <Button
                  type="button"
                  variant="outline"
                  onClick={() => setEndingTarget(null)}
                >
                  Đóng
                </Button>
                <Button
                  type="button"
                  variant="destructive"
                  disabled={busy}
                  onClick={() =>
                    void changeLifecycle(
                      endingTarget,
                      'end',
                      endReason || 'Kết thúc sớm bởi quản trị viên',
                    )
                  }
                >
                  Xác nhận kết thúc
                </Button>
              </DialogFooter>
            </>
          ) : null}
        </DialogContent>
      </Dialog>
    </>
  );
}
