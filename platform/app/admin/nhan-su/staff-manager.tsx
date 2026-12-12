'use client';

import { type SyntheticEvent, useEffect, useState } from 'react';
import {
  CheckCircle2,
  History,
  LoaderCircle,
  Lock,
  ShieldCheck,
  Unlock,
  UserPlus,
} from 'lucide-react';

import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { CommerceApiError, commerceRequest } from '@/lib/commerce-api-client';

type StaffMember = {
  id: string;
  email: string;
  fullName: string;
  phone: string | null;
  status: string;
  disabledReason: string | null;
  lastLoginAt: string | null;
  createdAt: string;
  primaryRole: 'staff' | 'manager' | 'admin';
  roles: string[];
  effectivePermissions: string[];
};

type PermissionItem = {
  code: string;
  description: string;
};

type AuditEntry = {
  id: string;
  actorEmail: string;
  actorName: string;
  action: string;
  entityType: string;
  entityId: string | null;
  afterJson: string | null;
  createdAt: string;
};

export function StaffManager({ isAdmin }: { isAdmin: boolean }) {
  const [tab, setTab] = useState<'staff' | 'audit'>('staff');
  const [loading, setLoading] = useState(true);
  const [items, setItems] = useState<StaffMember[]>([]);
  const [catalog, setCatalog] = useState<PermissionItem[]>([]);
  const [audits, setAudits] = useState<AuditEntry[]>([]);
  const [search, setSearch] = useState('');
  const [roleFilter, setRoleFilter] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  // Invite form
  const [inviteOpen, setInviteOpen] = useState(false);
  const [inviteEmail, setInviteEmail] = useState('');
  const [inviteName, setInviteName] = useState('');
  const [invitePhone, setInvitePhone] = useState('');
  const [inviteRole, setInviteRole] = useState<'staff' | 'manager' | 'admin'>('staff');
  const [invitePerms, setInvitePerms] = useState<string[]>([]);
  const [invitePassword, setInvitePassword] = useState('');
  const [submitting, setSubmitting] = useState(false);

  // Edit role modal
  const [editing, setEditing] = useState<StaffMember | null>(null);
  const [editRole, setEditRole] = useState<'staff' | 'manager' | 'admin'>('staff');
  const [editPerms, setEditPerms] = useState<string[]>([]);
  const [editReason, setEditReason] = useState('');

  async function loadStaff() {
    setLoading(true);
    setError('');
    try {
      const qs = new URLSearchParams();
      if (search.trim()) qs.set('search', search.trim());
      if (roleFilter) qs.set('role', roleFilter);
      const data = await commerceRequest<{
        items: StaffMember[];
        permissionCatalog: PermissionItem[];
      }>(`/admin/staff?${qs.toString()}`);
      setItems(data.items);
      setCatalog(data.permissionCatalog ?? []);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể tải danh sách nhân viên.',
      );
    } finally {
      setLoading(false);
    }
  }

  async function loadAudit() {
    try {
      const data = await commerceRequest<{ items: AuditEntry[] }>(
        '/admin/audit-logs?entityType=staff&size=50',
      );
      setAudits(data.items);
    } catch {
      setAudits([]);
    }
  }

  useEffect(() => {
    let active = true;
    commerceRequest<{
      items: StaffMember[];
      permissionCatalog: PermissionItem[];
    }>('/admin/staff')
      .then((data) => {
        if (!active) return;
        setItems(data.items);
        setCatalog(data.permissionCatalog ?? []);
      })
      .catch((reason) => {
        if (!active) return;
        setError(
          reason instanceof CommerceApiError
            ? reason.message
            : 'Không thể tải danh sách nhân viên.',
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    commerceRequest<{ items: AuditEntry[] }>(
      '/admin/audit-logs?entityType=staff&size=50',
    )
      .then((data) => {
        if (active) setAudits(data.items);
      })
      .catch(() => {});

    return () => {
      active = false;
    };
  }, []);

  async function submitInvite(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setSubmitting(true);
    setError('');
    setNotice('');
    try {
      const res = await commerceRequest<{
        email: string;
        inviteSent?: boolean;
        developmentInviteToken?: string;
      }>('/admin/staff', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          email: inviteEmail.trim(),
          fullName: inviteName.trim(),
          phone: invitePhone.trim() || null,
          role: inviteRole,
          permissions: invitePerms,
          initialPassword: invitePassword.trim() || null,
        }),
      });
      setInviteOpen(false);
      setInviteEmail('');
      setInviteName('');
      setInvitePhone('');
      setInvitePerms([]);
      setInvitePassword('');
      setNotice(
        res.developmentInviteToken
          ? `Đã tạo/mời nhân viên ${res.email}. Token thiết lập local: ${res.developmentInviteToken}`
          : `Đã tạo tài khoản và gửi hướng dẫn kích hoạt cho ${res.email}.`,
      );
      await Promise.all([loadStaff(), loadAudit()]);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể tạo/mời nhân viên.',
      );
    } finally {
      setSubmitting(false);
    }
  }

  function openEdit(member: StaffMember) {
    setEditing(member);
    setEditRole(member.primaryRole);
    setEditPerms(member.effectivePermissions);
    setEditReason('');
  }

  async function submitEditRoles(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editing) return;
    setSubmitting(true);
    setError('');
    setNotice('');
    try {
      await commerceRequest(`/admin/staff/${encodeURIComponent(editing.id)}/roles`, {
        method: 'PATCH',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          role: editRole,
          permissions: editPerms,
          reason: editReason.trim() || 'Cập nhật phân quyền công việc',
        }),
      });
      setNotice(`Đã cập nhật vai trò & quyền cho ${editing.email}. Phiên đăng nhập cũ đã bị thu hồi.`);
      setEditing(null);
      await Promise.all([loadStaff(), loadAudit()]);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể cập nhật phân quyền.',
      );
    } finally {
      setSubmitting(false);
    }
  }

  async function toggleStatus(member: StaffMember, nextStatus: 'active' | 'locked' | 'disabled') {
    const reason = window.prompt(
      nextStatus === 'active'
        ? `Lý do mở khóa ${member.email}:`
        : `Nhập lý do ${nextStatus === 'locked' ? 'tạm khóa' : 'vô hiệu hóa (nghỉ việc)'} cho ${member.email}:`,
      nextStatus === 'active' ? 'Kích hoạt lại tài khoản' : 'Nghỉ việc / Thu hồi quyền truy cập',
    );
    if (reason === null) return;
    setError('');
    setNotice('');
    try {
      await commerceRequest(`/admin/staff/${encodeURIComponent(member.id)}/status`, {
        method: 'PATCH',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ status: nextStatus, reason }),
      });
      setNotice(`Đã cập nhật trạng thái ${member.email} sang "${nextStatus}".`);
      await Promise.all([loadStaff(), loadAudit()]);
    } catch (err) {
      setError(
        err instanceof CommerceApiError
          ? err.message
          : 'Không thể thay đổi trạng thái nhân viên.',
      );
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex gap-2">
          <Button
            variant={tab === 'staff' ? 'default' : 'outline'}
            className="rounded-full"
            onClick={() => setTab('staff')}
          >
            <ShieldCheck className="size-4" /> Danh sách nhân sự ({items.length})
          </Button>
          <Button
            variant={tab === 'audit' ? 'default' : 'outline'}
            className="rounded-full"
            onClick={() => {
              setTab('audit');
              void loadAudit();
            }}
          >
            <History className="size-4" /> Lịch sử phân quyền ({audits.length})
          </Button>
        </div>
        {isAdmin ? (
          <Button className="rounded-full" onClick={() => setInviteOpen((v) => !v)}>
            <UserPlus className="size-4" /> Tạo / Mời nhân viên
          </Button>
        ) : null}
      </div>

      {error ? (
        <div role="alert" className="rounded-2xl border border-destructive/30 bg-destructive/8 p-4 text-sm text-destructive">
          {error}
        </div>
      ) : null}
      {notice ? (
        <div className="flex items-start gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-900">
          <CheckCircle2 className="mt-0.5 size-4 shrink-0 text-emerald-700" />
          <span className="break-all">{notice}</span>
        </div>
      ) : null}

      {inviteOpen && isAdmin ? (
        <form onSubmit={submitInvite} className="rounded-2xl border border-border bg-card p-6 shadow-sm">
          <h2 className="font-heading text-2xl font-semibold">Mời nhân viên mới</h2>
          <p className="mt-1 text-sm text-muted-foreground">
            Nếu bỏ trống mật khẩu khởi tạo, hệ thống sẽ gửi liên kết thiết lập mật khẩu qua email.
          </p>
          <div className="mt-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <div>
              <Label>Email công việc *</Label>
              <Input type="email" required value={inviteEmail} onChange={(e) => setInviteEmail(e.target.value)} className="mt-1.5" />
            </div>
            <div>
              <Label>Họ và tên *</Label>
              <Input required minLength={2} value={inviteName} onChange={(e) => setInviteName(e.target.value)} className="mt-1.5" />
            </div>
            <div>
              <Label>Số điện thoại</Label>
              <Input value={invitePhone} onChange={(e) => setInvitePhone(e.target.value)} className="mt-1.5" />
            </div>
            <div>
              <Label>Vai trò chính *</Label>
              <select
                value={inviteRole}
                onChange={(e) => setInviteRole(e.target.value as 'staff' | 'manager' | 'admin')}
                className="mt-1.5 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
              >
                <option value="staff">Staff (Vận hành)</option>
                <option value="manager">Manager (Quản lý)</option>
                <option value="admin">Admin (Quản trị)</option>
              </select>
            </div>
            <div className="sm:col-span-2">
              <Label>Mật khẩu khởi tạo (tùy chọn, ≥ 8 ký tự)</Label>
              <Input
                type="password"
                minLength={8}
                value={invitePassword}
                onChange={(e) => setInvitePassword(e.target.value)}
                placeholder="Để trống để gửi email mời tự đặt mật khẩu"
                className="mt-1.5"
              />
            </div>
          </div>
          {catalog.length ? (
            <div className="mt-4">
              <Label className="text-xs uppercase tracking-wider text-muted-foreground">
                Quyền bổ sung theo công việc (Kho, Tiền, Khuyến mãi, Khách hàng…)
              </Label>
              <div className="mt-2 grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
                {catalog.map((perm) => (
                  <label key={perm.code} className="flex items-start gap-2 rounded-lg border border-border p-2.5 text-xs">
                    <input
                      type="checkbox"
                      aria-label={perm.code}
                      checked={invitePerms.includes(perm.code)}
                      onChange={(e) =>
                        setInvitePerms((prev) =>
                          e.target.checked
                            ? [...prev, perm.code]
                            : prev.filter((p) => p !== perm.code),
                        )
                      }
                      className="mt-0.5"
                    />
                    {perm.code} — {perm.description}
                  </label>
                ))}
              </div>
            </div>
          ) : null}
          <div className="mt-5 flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setInviteOpen(false)}>
              Hủy
            </Button>
            <Button type="submit" disabled={submitting} className="rounded-full">
              {submitting ? <LoaderCircle className="size-4 animate-spin" /> : null}
              Xác nhận tạo / mời
            </Button>
          </div>
        </form>
      ) : null}

      {editing ? (
        <form onSubmit={submitEditRoles} className="rounded-2xl border-2 border-primary/20 bg-card p-6 shadow-md">
          <h2 className="font-heading text-2xl font-semibold">
            Phân quyền cho {editing.fullName} ({editing.email})
          </h2>
          <div className="mt-4 grid gap-4 sm:grid-cols-2">
            <div>
              <Label>Vai trò chính</Label>
              <select
                value={editRole}
                onChange={(e) => setEditRole(e.target.value as 'staff' | 'manager' | 'admin')}
                className="mt-1.5 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
              >
                <option value="staff">Staff</option>
                <option value="manager">Manager</option>
                <option value="admin">Admin</option>
              </select>
            </div>
            <div>
              <Label>Lý do điều chỉnh</Label>
              <Input value={editReason} onChange={(e) => setEditReason(e.target.value)} className="mt-1.5" placeholder="VD: Bàn giao phụ trách kiểm kê & hoàn tiền" />
            </div>
          </div>
          <div className="mt-4 grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {catalog.map((perm) => (
              <label key={perm.code} className="flex items-start gap-2 rounded-lg border border-border p-2.5 text-xs">
                <input
                  type="checkbox"
                  aria-label={perm.code}
                  checked={editPerms.includes(perm.code)}
                  onChange={(e) =>
                    setEditPerms((prev) =>
                      e.target.checked
                        ? [...prev, perm.code]
                        : prev.filter((p) => p !== perm.code),
                    )
                  }
                  className="mt-0.5"
                />
                {perm.code} — {perm.description}
              </label>
            ))}
          </div>
          <div className="mt-5 flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setEditing(null)}>
              Đóng
            </Button>
            <Button type="submit" disabled={submitting} className="rounded-full">
              {submitting ? <LoaderCircle className="size-4 animate-spin" /> : null}
              Lưu phân quyền & thu hồi phiên cũ
            </Button>
          </div>
        </form>
      ) : null}

      {tab === 'staff' ? (
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="mb-5 flex flex-wrap gap-3">
            <Input
              placeholder="Tìm theo tên, email, SĐT…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              className="max-w-xs"
            />
            <select
              value={roleFilter}
              onChange={(e) => setRoleFilter(e.target.value)}
              className="h-10 rounded-md border border-input bg-background px-3 text-sm"
            >
              <option value="">Tất cả vai trò</option>
              <option value="admin">Admin</option>
              <option value="manager">Manager</option>
              <option value="staff">Staff</option>
            </select>
            <Button variant="outline" onClick={() => void loadStaff()}>
              Lọc
            </Button>
          </div>

          {loading ? (
            <div className="flex justify-center py-10">
              <LoaderCircle className="size-6 animate-spin text-accent" />
            </div>
          ) : (
            <div className="space-y-3">
              {items.map((member) => (
                <article
                  key={member.id}
                  className="flex flex-col justify-between gap-4 rounded-xl border border-border p-4 lg:flex-row lg:items-center"
                >
                  <div>
                    <div className="flex flex-wrap items-center gap-2">
                      <p className="font-semibold">{member.fullName}</p>
                      <Badge variant="secondary" className="uppercase">
                        {member.primaryRole}
                      </Badge>
                      <Badge variant={member.status === 'active' ? 'outline' : 'destructive'}>
                        {member.status === 'active'
                          ? 'Đang làm việc'
                          : member.status === 'locked'
                            ? 'Tạm khóa'
                            : 'Đã nghỉ / Khóa'}
                      </Badge>
                    </div>
                    <p className="mt-1 text-xs text-muted-foreground">
                      {member.email} {member.phone ? `· ${member.phone}` : ''}
                    </p>
                    {member.disabledReason ? (
                      <p className="mt-1 text-xs text-destructive">
                        Lý do khóa: {member.disabledReason}
                      </p>
                    ) : null}
                    <div className="mt-2 flex flex-wrap gap-1.5">
                      {member.effectivePermissions.slice(0, 6).map((perm) => (
                        <span
                          key={perm}
                          className="rounded bg-secondary px-2 py-0.5 font-mono text-[10px] text-muted-foreground"
                        >
                          {perm}
                        </span>
                      ))}
                      {member.effectivePermissions.length > 6 ? (
                        <span className="text-[11px] text-muted-foreground">
                          +{member.effectivePermissions.length - 6} quyền khác
                        </span>
                      ) : null}
                    </div>
                  </div>
                  {isAdmin ? (
                    <div className="flex flex-wrap gap-2">
                      <Button size="sm" variant="outline" onClick={() => openEdit(member)}>
                        Phân quyền
                      </Button>
                      {member.status === 'active' ? (
                        <>
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() => void toggleStatus(member, 'locked')}
                          >
                            <Lock className="size-3.5" /> Khóa
                          </Button>
                          <Button
                            size="sm"
                            variant="destructive"
                            onClick={() => void toggleStatus(member, 'disabled')}
                          >
                            Nghỉ việc
                          </Button>
                        </>
                      ) : (
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => void toggleStatus(member, 'active')}
                        >
                          <Unlock className="size-3.5" /> Mở khóa
                        </Button>
                      )}
                    </div>
                  ) : null}
                </article>
              ))}
            </div>
          )}
        </section>
      ) : (
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <h2 className="font-heading text-2xl font-semibold">Lịch sử thay đổi nhân sự</h2>
          <div className="mt-4 space-y-2.5">
            {audits.map((entry) => (
              <div key={entry.id} className="rounded-xl border border-border p-3.5 text-xs">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-mono font-semibold text-accent">{entry.action}</span>
                  <span className="text-muted-foreground">
                    {new Intl.DateTimeFormat('vi-VN', {
                      dateStyle: 'short',
                      timeStyle: 'short',
                    }).format(new Date(entry.createdAt))}
                  </span>
                </div>
                <p className="mt-1">
                  Thực hiện bởi <strong>{entry.actorName}</strong> ({entry.actorEmail}) · Đối tượng:{' '}
                  <span className="font-mono">{entry.entityId}</span>
                </p>
                {entry.afterJson ? (
                  <pre className="mt-2 overflow-x-auto rounded bg-secondary/70 p-2 font-mono text-[11px]">
                    {entry.afterJson}
                  </pre>
                ) : null}
              </div>
            ))}
            {!audits.length ? (
              <p className="text-sm text-muted-foreground">Chưa có lịch sử thay đổi nhân sự.</p>
            ) : null}
          </div>
        </section>
      )}
    </div>
  );
}
