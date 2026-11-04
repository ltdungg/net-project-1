'use client';

import { type SyntheticEvent, useEffect, useState } from 'react';
import {
  CheckCircle2,
  History,
  KeyRound,
  LoaderCircle,
  MapPinned,
  Save,
  Store,
} from 'lucide-react';

import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { formatVnd } from '@/lib/catalog-data';
import { CommerceApiError, commerceRequest } from '@/lib/commerce-api-client';
import type { PublicStoreSettings, ShippingZone } from '@/lib/store-settings';

type Revision = {
  id: string;
  version: number;
  changeReason: string;
  changedBy: string;
  createdAt: string;
};

type AdminSettingsPayload = {
  settings: PublicStoreSettings;
  shippingZones: ShippingZone[];
  revisions: Revision[];
};

export function SettingsClient({ isAdmin }: { isAdmin: boolean }) {
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [form, setForm] = useState<PublicStoreSettings | null>(null);
  const [changeReason, setChangeReason] = useState('');
  const [zones, setZones] = useState<ShippingZone[]>([]);
  const [revisions, setRevisions] = useState<Revision[]>([]);
  const [savingZoneId, setSavingZoneId] = useState<string | null>(null);
  const [paymentStatus, setPaymentStatus] = useState<{
    sepayEnabled?: boolean;
    mockEnabled?: boolean;
  } | null>(null);

  const load = async () => {
    setLoading(true);
    setError('');
    try {
      const [payload, payCfg] = await Promise.all([
        commerceRequest<AdminSettingsPayload>('/admin/settings'),
        commerceRequest<{ sepayEnabled?: boolean; mockEnabled?: boolean }>(
          '/payments/config',
        ).catch(() => null),
      ]);
      setForm(payload.settings);
      setZones(payload.shippingZones);
      setRevisions(payload.revisions);
      setPaymentStatus(payCfg);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể tải cài đặt cửa hàng.',
      );
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    let active = true;
    Promise.all([
      commerceRequest<AdminSettingsPayload>('/admin/settings'),
      commerceRequest<{ sepayEnabled?: boolean; mockEnabled?: boolean }>(
        '/payments/config',
      ).catch(() => null),
    ])
      .then(([payload, payCfg]) => {
        if (!active) return;
        setForm(payload.settings);
        setZones(payload.shippingZones);
        setRevisions(payload.revisions);
        setPaymentStatus(payCfg);
      })
      .catch((reason) => {
        if (!active) return;
        setError(
          reason instanceof CommerceApiError
            ? reason.message
            : 'Không thể tải cài đặt cửa hàng.',
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  async function saveSettings(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!form) return;
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const updated = await commerceRequest<AdminSettingsPayload>(
        '/admin/settings',
        {
          method: 'PUT',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            ...form,
            expectedVersion: form.version,
            changeReason: changeReason.trim() || 'Cập nhật cấu hình cửa hàng',
          }),
        },
      );
      setForm(updated.settings);
      setZones(updated.shippingZones);
      setRevisions(updated.revisions);
      setChangeReason('');
      setNotice(
        `Đã lưu cài đặt phiên bản v${updated.settings.version}. Chính sách mới áp dụng cho giỏ hàng, thanh toán và trợ lý AI; các đơn đã xác nhận vẫn giữ nguyên điều khoản cũ.`,
      );
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể lưu cài đặt cửa hàng.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function saveZone(zone: ShippingZone) {
    setSavingZoneId(zone.id);
    setError('');
    setNotice('');
    try {
      const updated = await commerceRequest<ShippingZone>(
        `/admin/settings/zones/${encodeURIComponent(zone.id)}`,
        {
          method: 'PUT',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            name: zone.name,
            provinces: zone.provinces,
            serviceable: zone.serviceable,
            codSupported: zone.codSupported,
            standardFeeCents: zone.standardFeeCents,
            expressFeeCents: zone.expressFeeCents,
            expressSupported: zone.expressSupported,
            etaMinDays: zone.etaMinDays,
            etaMaxDays: zone.etaMaxDays,
            remoteSurchargeCents: zone.remoteSurchargeCents,
            status: zone.status,
          }),
        },
      );
      setZones((prev) => prev.map((z) => (z.id === updated.id ? updated : z)));
      setNotice(`Đã cập nhật khu vực vận chuyển "${updated.name}".`);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể lưu khu vực vận chuyển.',
      );
    } finally {
      setSavingZoneId(null);
    }
  }

  if (loading) {
    return (
      <div className="flex min-h-64 items-center justify-center rounded-2xl bg-card p-10">
        <LoaderCircle className="size-6 animate-spin text-accent" />
      </div>
    );
  }

  if (!form) {
    return (
      <div className="rounded-2xl border border-destructive/30 bg-destructive/5 p-6 text-sm text-destructive">
        {error || 'Không có dữ liệu cài đặt.'}
        <Button variant="outline" className="ml-4 rounded-full" onClick={() => void load()}>
          Thử lại
        </Button>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      {error ? (
        <div role="alert" className="rounded-2xl border border-destructive/30 bg-destructive/8 p-4 text-sm text-destructive">
          {error}
        </div>
      ) : null}
      {notice ? (
        <div className="flex items-start gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-900">
          <CheckCircle2 className="mt-0.5 size-4 shrink-0 text-emerald-700" />
          <span>{notice}</span>
        </div>
      ) : null}

      <form onSubmit={saveSettings} className="grid gap-6 xl:grid-cols-2">
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="flex items-center justify-between">
            <h2 className="flex items-center gap-2 font-heading text-2xl font-semibold">
              <Store className="size-5 text-accent" /> Thông tin cửa hàng & hỗ trợ
            </h2>
            <Badge variant="secondary">Phiên bản v{form.version}</Badge>
          </div>
          <div className="mt-5 grid gap-4 sm:grid-cols-2">
            <div className="sm:col-span-2">
              <Label>Tên cửa hàng</Label>
              <Input
                className="mt-1.5"
                value={form.storeName}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, storeName: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Email hỗ trợ</Label>
              <Input
                type="email"
                className="mt-1.5"
                value={form.supportEmail}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, supportEmail: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Hotline</Label>
              <Input
                className="mt-1.5"
                value={form.hotline}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, hotline: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Giờ làm việc</Label>
              <Input
                className="mt-1.5"
                value={form.supportHours}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, supportHours: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Địa chỉ cửa hàng</Label>
              <Input
                className="mt-1.5"
                value={form.storeAddress}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, storeAddress: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Instagram URL</Label>
              <Input
                className="mt-1.5"
                value={form.instagramUrl ?? ''}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, instagramUrl: e.target.value })}
              />
            </div>
            <div>
              <Label>Facebook URL</Label>
              <Input
                className="mt-1.5"
                value={form.facebookUrl ?? ''}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, facebookUrl: e.target.value })}
              />
            </div>
          </div>
        </section>

        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <h2 className="flex items-center gap-2 font-heading text-2xl font-semibold">
            <KeyRound className="size-5 text-accent" /> Giao vận, đổi trả & COD
          </h2>
          <div className="mt-5 grid gap-4 sm:grid-cols-2">
            <div>
              <Label>Ngưỡng miễn phí giao hàng (VND)</Label>
              <Input
                type="number"
                min={0}
                className="mt-1.5"
                value={form.freeShippingThresholdCents}
                disabled={!isAdmin}
                onChange={(e) =>
                  setForm({
                    ...form,
                    freeShippingThresholdCents: Number(e.target.value) || 0,
                  })
                }
              />
            </div>
            <div>
              <Label>Thời hạn đổi size / trả hàng (ngày)</Label>
              <Input
                type="number"
                min={1}
                max={365}
                className="mt-1.5"
                value={form.returnWindowDays}
                disabled={!isAdmin}
                onChange={(e) =>
                  setForm({ ...form, returnWindowDays: Number(e.target.value) || 30 })
                }
              />
            </div>
            <div>
              <Label>Phí giao tiêu chuẩn mặc định (VND)</Label>
              <Input
                type="number"
                min={0}
                className="mt-1.5"
                value={form.standardShippingFeeCents}
                disabled={!isAdmin}
                onChange={(e) =>
                  setForm({
                    ...form,
                    standardShippingFeeCents: Number(e.target.value) || 0,
                  })
                }
              />
            </div>
            <div>
              <Label>Phí giao hỏa tốc mặc định (VND)</Label>
              <Input
                type="number"
                min={0}
                className="mt-1.5"
                value={form.expressShippingFeeCents}
                disabled={!isAdmin}
                onChange={(e) =>
                  setForm({
                    ...form,
                    expressShippingFeeCents: Number(e.target.value) || 0,
                  })
                }
              />
            </div>
            <div>
              <Label>Số lần giao lại tối đa</Label>
              <Input
                type="number"
                min={1}
                max={10}
                className="mt-1.5"
                value={form.maxDeliveryAttempts}
                disabled={!isAdmin}
                onChange={(e) =>
                  setForm({ ...form, maxDeliveryAttempts: Number(e.target.value) || 3 })
                }
              />
            </div>
            <div>
              <Label>Phí giao lại / hoàn hàng mặc định (VND)</Label>
              <div className="mt-1.5 grid grid-cols-2 gap-2">
                <Input
                  type="number"
                  min={0}
                  title="Phí giao lại"
                  value={form.redeliveryFeeCents}
                  disabled={!isAdmin}
                  onChange={(e) =>
                    setForm({ ...form, redeliveryFeeCents: Number(e.target.value) || 0 })
                  }
                />
                <Input
                  type="number"
                  min={0}
                  title="Phí hoàn hàng"
                  value={form.returnShippingFeeCents}
                  disabled={!isAdmin}
                  onChange={(e) =>
                    setForm({ ...form, returnShippingFeeCents: Number(e.target.value) || 0 })
                  }
                />
              </div>
            </div>
            <label className="flex items-center gap-2.5 text-sm font-medium sm:col-span-2">
              <input
                type="checkbox"
                checked={form.codEnabled}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, codEnabled: e.target.checked })}
                className="size-4 accent-primary"
              />
              Cho phép thanh toán thu hộ (COD) trên toàn cửa hàng
            </label>
          </div>
        </section>

        <section className="rounded-2xl bg-card p-6 shadow-sm xl:col-span-2">
          <h2 className="font-heading text-2xl font-semibold">
            Chính sách công bố trên storefront & trợ lý AI
          </h2>
          <div className="mt-5 grid gap-4 md:grid-cols-2">
            <div>
              <Label>Tóm tắt chính sách đổi size & trả hàng</Label>
              <Textarea
                rows={3}
                className="mt-1.5"
                value={form.returnPolicySummary}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, returnPolicySummary: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Tóm tắt chính sách giao hàng</Label>
              <Textarea
                rows={3}
                className="mt-1.5"
                value={form.shippingPolicySummary}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, shippingPolicySummary: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Chính sách bảo mật</Label>
              <Textarea
                rows={3}
                className="mt-1.5"
                value={form.privacyPolicySummary}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, privacyPolicySummary: e.target.value })}
                required
              />
            </div>
            <div>
              <Label>Điều khoản mua hàng</Label>
              <Textarea
                rows={3}
                className="mt-1.5"
                value={form.termsPolicySummary}
                disabled={!isAdmin}
                onChange={(e) => setForm({ ...form, termsPolicySummary: e.target.value })}
                required
              />
            </div>
          </div>
          <div className="mt-5 flex flex-col gap-3 border-t border-border pt-5 sm:flex-row sm:items-center sm:justify-between">
            <Input
              placeholder="Ghi chú lý do thay đổi (VD: Điều chỉnh ngưỡng miễn phí giao hàng)…"
              value={changeReason}
              disabled={!isAdmin}
              onChange={(e) => setChangeReason(e.target.value)}
              className="max-w-lg"
            />
            {isAdmin ? (
              <Button type="submit" disabled={saving} className="rounded-full px-6">
                {saving ? <LoaderCircle className="animate-spin" /> : <Save className="size-4" />}
                Lưu cài đặt & phát hành
              </Button>
            ) : (
              <Badge variant="outline">Chỉ Admin mới có quyền chỉnh sửa cài đặt</Badge>
            )}
          </div>
        </section>
      </form>

      <section className="rounded-2xl bg-card p-6 shadow-sm">
        <h2 className="flex items-center gap-2 font-heading text-2xl font-semibold">
          <MapPinned className="size-5 text-accent" /> Khu vực vận chuyển & biểu phí
        </h2>
        <p className="mt-1 text-sm text-muted-foreground">
          Cấu hình phạm vi phục vụ, hỗ trợ COD, phí giao tiêu chuẩn/hỏa tốc và thời gian dự kiến theo vùng.
        </p>
        <div className="mt-5 space-y-3">
          {zones.map((zone) => (
            <div
              key={zone.id}
              className="grid gap-3 rounded-xl border border-border p-4 lg:grid-cols-[1.5fr_repeat(4,1fr)_auto] lg:items-center"
            >
              <div>
                <div className="flex items-center gap-2">
                  <p className="font-semibold">{zone.name}</p>
                  <Badge variant={zone.serviceable ? 'secondary' : 'destructive'}>
                    {zone.serviceable ? 'Phục vụ' : 'Ngừng phục vụ'}
                  </Badge>
                </div>
                <p className="mt-1 text-xs text-muted-foreground">
                  {zone.provinces.length
                    ? zone.provinces.join(', ')
                    : 'Mặc định cho các tỉnh thành còn lại'}
                </p>
              </div>
              <div>
                <Label className="text-xs">Phí chuẩn (VND)</Label>
                <Input
                  type="number"
                  min={0}
                  className="mt-1 h-9"
                  disabled={!isAdmin}
                  value={zone.standardFeeCents}
                  onChange={(e) =>
                    setZones((prev) =>
                      prev.map((z) =>
                        z.id === zone.id
                          ? { ...z, standardFeeCents: Number(e.target.value) || 0 }
                          : z,
                      ),
                    )
                  }
                />
              </div>
              <div>
                <Label className="text-xs">Phụ phí vùng xa</Label>
                <Input
                  type="number"
                  min={0}
                  className="mt-1 h-9"
                  disabled={!isAdmin}
                  value={zone.remoteSurchargeCents}
                  onChange={(e) =>
                    setZones((prev) =>
                      prev.map((z) =>
                        z.id === zone.id
                          ? { ...z, remoteSurchargeCents: Number(e.target.value) || 0 }
                          : z,
                      ),
                    )
                  }
                />
              </div>
              <div className="space-y-1.5 text-xs">
                <label className="flex items-center gap-2">
                  <input
                    type="checkbox"
                    checked={zone.serviceable}
                    disabled={!isAdmin}
                    onChange={(e) =>
                      setZones((prev) =>
                        prev.map((z) =>
                          z.id === zone.id ? { ...z, serviceable: e.target.checked } : z,
                        ),
                      )
                    }
                  />
                  Hỗ trợ giao
                </label>
                <label className="flex items-center gap-2">
                  <input
                    type="checkbox"
                    checked={zone.codSupported}
                    disabled={!isAdmin}
                    onChange={(e) =>
                      setZones((prev) =>
                        prev.map((z) =>
                          z.id === zone.id ? { ...z, codSupported: e.target.checked } : z,
                        ),
                      )
                    }
                  />
                  Hỗ trợ COD
                </label>
              </div>
              <div className="text-xs text-muted-foreground">
                <p>ETA: {zone.etaMinDays}–{zone.etaMaxDays} ngày</p>
                <p>Hỏa tốc: {zone.expressSupported ? formatVnd(zone.expressFeeCents) : 'Không'}</p>
              </div>
              {isAdmin ? (
                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  disabled={savingZoneId === zone.id}
                  onClick={() => void saveZone(zone)}
                >
                  {savingZoneId === zone.id ? <LoaderCircle className="size-4 animate-spin" /> : 'Lưu vùng'}
                </Button>
              ) : null}
            </div>
          ))}
        </div>
      </section>

      <div className="grid gap-6 xl:grid-cols-2">
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <h2 className="flex items-center gap-2 font-heading text-xl font-semibold">
            <KeyRound className="size-5 text-accent" /> Trạng thái tích hợp thực tế
          </h2>
          <div className="mt-4 grid gap-3 sm:grid-cols-3">
            <div className="rounded-xl border border-border p-4">
              <p className="text-xs text-muted-foreground">Thanh toán</p>
              <p className="mt-1 font-semibold">
                {paymentStatus?.sepayEnabled ? 'SePay Sandbox + COD' : 'MockPay + COD'}
              </p>
              <Badge className="mt-2 bg-emerald-50 text-emerald-700" variant="secondary">
                Đang hoạt động
              </Badge>
            </div>
            <div className="rounded-xl border border-border p-4">
              <p className="text-xs text-muted-foreground">Vận chuyển</p>
              <p className="mt-1 font-semibold">Shipping Zones + Manual</p>
              <Badge className="mt-2 bg-emerald-50 text-emerald-700" variant="secondary">
                Đã cấu hình
              </Badge>
            </div>
            <div className="rounded-xl border border-border p-4">
              <p className="text-xs text-muted-foreground">Email giao dịch</p>
              <p className="mt-1 font-semibold">SMTP / Outbox</p>
              <Badge className="mt-2 bg-emerald-50 text-emerald-700" variant="secondary">
                Đang ghi log & gửi
              </Badge>
            </div>
          </div>
        </section>

        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <h2 className="flex items-center gap-2 font-heading text-xl font-semibold">
            <History className="size-5 text-accent" /> Lịch sử thay đổi chính sách
          </h2>
          <div className="mt-4 space-y-2.5">
            {revisions.slice(0, 6).map((rev) => (
              <div
                key={rev.id}
                className="flex items-center justify-between rounded-xl border border-border px-3.5 py-2.5 text-xs"
              >
                <div>
                  <span className="font-mono font-semibold">v{rev.version}</span>{' '}
                  · {rev.changeReason}
                  <p className="text-muted-foreground">Bởi {rev.changedBy}</p>
                </div>
                <span className="text-muted-foreground">
                  {new Intl.DateTimeFormat('vi-VN', {
                    dateStyle: 'short',
                    timeStyle: 'short',
                  }).format(new Date(rev.createdAt))}
                </span>
              </div>
            ))}
            {!revisions.length ? (
              <p className="text-sm text-muted-foreground">Chưa có bản chỉnh sửa nào.</p>
            ) : null}
          </div>
        </section>
      </div>
    </div>
  );
}
