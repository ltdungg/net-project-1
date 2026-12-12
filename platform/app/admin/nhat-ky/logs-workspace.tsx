'use client';

import { useEffect, useState } from 'react';
import { LoaderCircle, Mail, RefreshCw, ScrollText, Shield } from 'lucide-react';

import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { commerceRequest } from '@/lib/commerce-api-client';
import { BackendLogs } from './backend-logs';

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

type DeliveryEntry = {
  id: string;
  recipientEmail: string;
  templateCode: string;
  subject: string;
  status: string;
  errorMessage: string | null;
  attempts: number;
  sentAt: string | null;
  createdAt: string;
};

export function LogsWorkspace() {
  const [tab, setTab] = useState<'runtime' | 'audit' | 'notifications'>('runtime');
  const [audits, setAudits] = useState<AuditEntry[]>([]);
  const [deliveries, setDeliveries] = useState<DeliveryEntry[]>([]);
  const [deliveryCounts, setDeliveryCounts] = useState<{
    total: number;
    sent: number;
    failed: number;
    pending: number;
  } | null>(null);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(false);
  const [retryingId, setRetryingId] = useState<string | null>(null);

  async function loadAudit() {
    setLoading(true);
    try {
      const qs = new URLSearchParams({ size: '50' });
      if (search.trim()) qs.set('search', search.trim());
      const res = await commerceRequest<{ items: AuditEntry[] }>(`/admin/audit-logs?${qs}`);
      setAudits(res.items);
    } finally {
      setLoading(false);
    }
  }

  async function loadNotifications() {
    setLoading(true);
    try {
      const qs = new URLSearchParams({ limit: '50' });
      if (search.trim()) qs.set('search', search.trim());
      const res = await commerceRequest<{
        items: DeliveryEntry[];
        counts: { total: number; sent: number; failed: number; pending: number };
      }>(`/admin/notifications?${qs}`);
      setDeliveries(res.items);
      setDeliveryCounts(res.counts);
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    let active = true;
    if (tab === 'audit') {
      commerceRequest<{ items: AuditEntry[] }>('/admin/audit-logs?size=50')
        .then((res) => {
          if (active) setAudits(res.items);
        })
        .catch(() => {});
    } else if (tab === 'notifications') {
      commerceRequest<{
        items: DeliveryEntry[];
        counts: { total: number; sent: number; failed: number; pending: number };
      }>('/admin/notifications?limit=50')
        .then((res) => {
          if (!active) return;
          setDeliveries(res.items);
          setDeliveryCounts(res.counts);
        })
        .catch(() => {});
    }
    return () => {
      active = false;
    };
  }, [tab]);

  async function retryNotification(id: string) {
    setRetryingId(id);
    try {
      await commerceRequest(`/admin/notifications/${encodeURIComponent(id)}/retry`, {
        method: 'POST',
      });
      await loadNotifications();
    } finally {
      setRetryingId(null);
    }
  }

  async function dispatchOutbox() {
    setLoading(true);
    try {
      await commerceRequest('/admin/notifications/dispatch', { method: 'POST' });
      await loadNotifications();
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap gap-2">
        <Button
          variant={tab === 'runtime' ? 'default' : 'outline'}
          className="rounded-full"
          onClick={() => setTab('runtime')}
        >
          <ScrollText className="size-4" /> Log hệ thống
        </Button>
        <Button
          variant={tab === 'audit' ? 'default' : 'outline'}
          className="rounded-full"
          onClick={() => setTab('audit')}
        >
          <Shield className="size-4" /> Nhật ký kiểm toán (Audit)
        </Button>
        <Button
          variant={tab === 'notifications' ? 'default' : 'outline'}
          className="rounded-full"
          onClick={() => setTab('notifications')}
        >
          <Mail className="size-4" /> Gửi Email & Outbox
        </Button>
      </div>

      {tab === 'runtime' ? <BackendLogs /> : null}

      {tab === 'audit' ? (
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="mb-4 flex gap-3">
            <Input
              placeholder="Lọc theo hành động, mã đối tượng hoặc email…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              className="max-w-sm"
            />
            <Button variant="outline" onClick={() => void loadAudit()}>
              Tìm kiếm
            </Button>
          </div>
          {loading ? (
            <LoaderCircle className="mx-auto my-8 size-6 animate-spin text-accent" />
          ) : (
            <div className="space-y-2.5">
              {audits.map((a) => (
                <div key={a.id} className="rounded-xl border border-border p-3.5 text-xs">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-mono font-semibold text-accent">
                      {a.action} · {a.entityType}/{a.entityId}
                    </span>
                    <span className="text-muted-foreground">
                      {new Intl.DateTimeFormat('vi-VN', {
                        dateStyle: 'short',
                        timeStyle: 'medium',
                      }).format(new Date(a.createdAt))}
                    </span>
                  </div>
                  <p className="mt-1 text-muted-foreground">
                    Người thực hiện: {a.actorName} ({a.actorEmail})
                  </p>
                </div>
              ))}
            </div>
          )}
        </section>
      ) : null}

      {tab === 'notifications' ? (
        <section className="rounded-2xl bg-card p-6 shadow-sm">
          <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <Input
                placeholder="Email người nhận, tiêu đề hoặc mẫu…"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                className="w-64"
              />
              <Button variant="outline" onClick={() => void loadNotifications()}>
                Tìm
              </Button>
              {deliveryCounts ? (
                <div className="flex gap-2 text-xs">
                  <Badge variant="secondary">Tổng {deliveryCounts.total}</Badge>
                  <Badge className="bg-emerald-50 text-emerald-700" variant="secondary">
                    Đã gửi {deliveryCounts.sent}
                  </Badge>
                  {deliveryCounts.failed ? (
                    <Badge variant="destructive">Lỗi {deliveryCounts.failed}</Badge>
                  ) : null}
                </div>
              ) : null}
            </div>
            <Button variant="outline" size="sm" onClick={() => void dispatchOutbox()}>
              <RefreshCw className="size-3.5" /> Chạy Outbox ngay
            </Button>
          </div>
          {loading ? (
            <LoaderCircle className="mx-auto my-8 size-6 animate-spin text-accent" />
          ) : (
            <div className="space-y-2.5">
              {deliveries.map((d) => (
                <div
                  key={d.id}
                  className="flex flex-col justify-between gap-3 rounded-xl border border-border p-3.5 text-xs sm:flex-row sm:items-center"
                >
                  <div>
                    <div className="flex items-center gap-2">
                      <Badge variant={d.status === 'sent' ? 'secondary' : 'destructive'}>
                        {d.status}
                      </Badge>
                      <span className="font-mono text-muted-foreground">{d.templateCode}</span>
                    </div>
                    <p className="mt-1 font-semibold">{d.subject}</p>
                    <p className="text-muted-foreground">
                      Tới: {d.recipientEmail} · Lần thử: {d.attempts}
                    </p>
                    {d.errorMessage ? (
                      <p className="mt-1 text-destructive">{d.errorMessage}</p>
                    ) : null}
                  </div>
                  <Button
                    size="sm"
                    variant="outline"
                    disabled={retryingId === d.id}
                    onClick={() => void retryNotification(d.id)}
                  >
                    {retryingId === d.id ? (
                      <LoaderCircle className="size-3.5 animate-spin" />
                    ) : (
                      'Gửi lại'
                    )}
                  </Button>
                </div>
              ))}
              {!deliveries.length ? (
                <p className="text-sm text-muted-foreground">Chưa có thông báo email nào được ghi nhận.</p>
              ) : null}
            </div>
          )}
        </section>
      ) : null}
    </div>
  );
}
