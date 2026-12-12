'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import {
  BarChart3,
  Bell,
  Boxes,
  ChevronDown,
  CircleDollarSign,
  CircleHelp,
  LayoutDashboard,
  Menu,
  Megaphone,
  MessageSquareWarning,
  Package,
  RefreshCcw,
  RotateCcw,
  ScrollText,
  Search,
  Settings,
  ShoppingCart,
  Sparkles,
  Store,
  Truck,
  Users,
  X,
} from 'lucide-react';

import { Avatar, AvatarFallback } from '@/components/ui/avatar';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { formatVnd } from '@/lib/catalog-data';
import { commerceRaw } from '@/lib/commerce-api-client';

type NavSummary = {
  pendingOrders: number;
  pendingCancelRequests: number;
  lowStockAndShortages: number;
  openReturns: number;
  pendingRefunds: number;
  pendingCodCollections: number;
};

type QuickSearchResults = {
  orders: { id: string; orderNumber: string; email: string; status: string; grandTotalCents: number }[];
  products: { id: string; name: string; slug: string; status: string }[];
  customers: { id: string; email: string; fullName: string; segment: string }[];
};

const navigation = [
  { href: '/admin', label: 'Tổng quan', icon: LayoutDashboard, management: true },
  { href: '/admin/ai', label: 'Trợ lý cửa hàng', icon: Sparkles },
  { href: '/admin/san-pham', label: 'Sản phẩm', icon: Package },
  { href: '/admin/danh-gia', label: 'Đánh giá', icon: MessageSquareWarning },
  {
    href: '/admin/don-hang',
    label: 'Đơn hàng',
    icon: ShoppingCart,
    badgeKey: 'pendingOrders' as const,
  },
  { href: '/admin/van-chuyen', label: 'Vận chuyển', icon: Truck },
  {
    href: '/admin/doi-tra',
    label: 'Đổi trả',
    icon: RotateCcw,
    badgeKey: 'openReturns' as const,
  },
  {
    href: '/admin/hoan-tien',
    label: 'Hoàn tiền',
    icon: RefreshCcw,
    management: true,
    badgeKey: 'pendingRefunds' as const,
  },
  {
    href: '/admin/ton-kho',
    label: 'Tồn kho',
    icon: Boxes,
    badgeKey: 'lowStockAndShortages' as const,
  },
  { href: '/admin/khach-hang', label: 'Khách hàng', icon: Users },
  { href: '/admin/khuyen-mai', label: 'Khuyến mãi', icon: Megaphone, management: true },
  { href: '/admin/bao-cao', label: 'Báo cáo', icon: BarChart3, management: true },
  { href: '/admin/tai-chinh', label: 'Tài chính', icon: CircleDollarSign, management: true },
  { href: '/admin/nhan-su', label: 'Nhân sự', icon: Users, management: true },
  { href: '/admin/cai-dat', label: 'Cài đặt', icon: Settings, management: true },
  { href: '/admin/nhat-ky', label: 'Nhật ký backend', icon: ScrollText, adminOnly: true },
];

function SidebarContent({
  role,
  summary,
  onNavigate,
}: {
  role: string;
  summary: NavSummary | null;
  onNavigate?: () => void;
}) {
  const pathname = usePathname();
  const canManage = role === 'manager' || role === 'admin';
  return (
    <>
      <div className="flex h-20 items-center gap-3 border-b border-white/10 px-6">
        <span className="font-heading text-3xl font-semibold tracking-[-0.06em]">
          NÉT<span className="text-accent">.</span>
        </span>
        <Badge className="bg-white/10 text-white">Admin</Badge>
      </div>
      <div className="px-4 pt-5">
        <p className="px-3 text-[10px] font-semibold uppercase tracking-[0.16em] text-primary-foreground/35">
          Trung tâm vận hành
        </p>
      </div>
      <nav
        className="flex-1 space-y-1 overflow-y-auto p-4 pt-3"
        aria-label="Quản trị"
      >
        {navigation
          .filter(
            (item) =>
              (!item.management || canManage) &&
              (!item.adminOnly || role === 'admin'),
          )
          .map((item) => {
            const active =
              item.href === '/admin'
                ? pathname === '/admin'
                : pathname.startsWith(item.href);
            const liveCount =
              item.badgeKey && summary ? summary[item.badgeKey] : 0;
            return (
              <Link
                key={item.href}
                href={item.href}
                onClick={onNavigate}
                className={`flex items-center gap-3 rounded-xl px-3 py-2.5 text-sm font-medium transition-colors ${active ? 'bg-white/12 text-white shadow-sm' : 'text-primary-foreground/62 hover:bg-white/8 hover:text-white'}`}
              >
                <item.icon className={`size-4 ${active ? 'text-accent' : ''}`} />
                <span className="flex-1">{item.label}</span>
                {liveCount > 0 ? (
                  <span
                    className={`rounded-full px-2 py-0.5 text-[10px] font-bold ${active ? 'bg-accent text-accent-foreground' : 'bg-white/12'}`}
                  >
                    {liveCount}
                  </span>
                ) : null}
              </Link>
            );
          })}
      </nav>
      <div className="border-t border-white/10 p-4">
        <Link
          href="/"
          onClick={onNavigate}
          className="flex items-center gap-3 rounded-xl px-3 py-2.5 text-sm text-primary-foreground/70 hover:bg-white/8 hover:text-white"
        >
          <Store className="size-4 text-accent" />
          <span className="flex-1">Xem cửa hàng</span>
          <span aria-hidden="true">↗</span>
        </Link>
      </div>
    </>
  );
}

export function AdminShell({
  children,
  email,
  role,
}: {
  children: React.ReactNode;
  email: string;
  role: string;
}) {
  const [menuOpen, setMenuOpen] = useState(false);
  const [summary, setSummary] = useState<NavSummary | null>(null);
  const [searchTerm, setSearchTerm] = useState('');
  const [searchResults, setSearchResults] = useState<QuickSearchResults | null>(
    null,
  );

  useEffect(() => {
    let active = true;
    commerceRaw('/admin/nav-summary', { cache: 'no-store' })
      .then(async (res) => {
        const json = (await res.json()) as { data?: NavSummary };
        if (active && res.ok && json.data) setSummary(json.data);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    const q = searchTerm.trim();
    if (q.length < 2) return;
    const timer = setTimeout(() => {
      commerceRaw(`/admin/quick-search?q=${encodeURIComponent(q)}`, {
        cache: 'no-store',
      })
        .then(async (res) => {
          const json = (await res.json()) as { data?: QuickSearchResults };
          if (res.ok && json.data) setSearchResults(json.data);
        })
        .catch(() => {});
    }, 220);
    return () => clearTimeout(timer);
  }, [searchTerm]);

  const showResults = searchTerm.trim().length >= 2 && searchResults !== null;
  const notificationCount = summary
    ? summary.pendingCancelRequests + summary.pendingRefunds + summary.openReturns
    : 0;

  return (
    <div className="min-h-screen bg-[#f3f5f2] text-foreground">
      <aside className="fixed inset-y-0 left-0 z-40 hidden w-64 border-r border-white/8 bg-primary text-primary-foreground lg:flex lg:flex-col">
        <SidebarContent role={role} summary={summary} />
      </aside>

      {menuOpen ? (
        <div className="fixed inset-0 z-50 lg:hidden">
          <button
            className="absolute inset-0 bg-primary/45 backdrop-blur-sm"
            onClick={() => setMenuOpen(false)}
            aria-label="Đóng menu quản trị"
          />
          <aside className="relative flex h-full w-[min(86vw,320px)] flex-col bg-primary text-primary-foreground shadow-2xl">
            <Button
              variant="ghost"
              size="icon"
              className="absolute right-3 top-5 z-10 text-white hover:bg-white/10"
              onClick={() => setMenuOpen(false)}
              aria-label="Đóng menu"
            >
              <X />
            </Button>
            <SidebarContent
              role={role}
              summary={summary}
              onNavigate={() => setMenuOpen(false)}
            />
          </aside>
        </div>
      ) : null}

      <div className="lg:pl-64">
        <header className="sticky top-0 z-30 flex h-20 items-center gap-4 border-b border-border bg-background/92 px-4 backdrop-blur-xl sm:px-8">
          <Button
            variant="ghost"
            size="icon"
            className="lg:hidden"
            onClick={() => setMenuOpen(true)}
            aria-label="Mở menu quản trị"
          >
            <Menu />
          </Button>
          <div className="hidden min-w-0 flex-1 items-center sm:flex">
            <div className="relative w-full max-w-md">
              <Search className="absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
              <input
                type="search"
                value={searchTerm}
                onChange={(e) => {
                  const next = e.target.value;
                  setSearchTerm(next);
                  if (next.trim().length < 2) setSearchResults(null);
                }}
                placeholder="Tìm nhanh mã đơn, SKU, khách hàng…"
                aria-label="Tìm kiếm trong trang quản trị"
                className="h-10 w-full rounded-full border border-border bg-[#f3f5f2] pl-10 pr-8 text-sm outline-none focus:border-primary/40 focus:ring-2 focus:ring-primary/10"
              />
              {showResults ? (
                <div className="absolute left-0 right-0 top-12 z-50 max-h-96 overflow-y-auto rounded-2xl border border-border bg-card p-3 text-xs shadow-xl">
                  <div className="flex items-center justify-between border-b border-border pb-2">
                    <span className="font-semibold text-muted-foreground">
                      Kết quả tìm kiếm
                    </span>
                    <button
                      type="button"
                      onClick={() => {
                        setSearchTerm('');
                        setSearchResults(null);
                      }}
                      className="text-muted-foreground hover:text-foreground"
                    >
                      Đóng
                    </button>
                  </div>
                  {searchResults.orders.length ? (
                    <div className="mt-2">
                      <p className="px-2 py-1 font-semibold uppercase tracking-wide text-muted-foreground">
                        Đơn hàng
                      </p>
                      {searchResults.orders.map((o) => (
                        <Link
                          key={o.id}
                          href={`/admin/don-hang/${o.id}`}
                          onClick={() => setSearchTerm('')}
                          className="flex items-center justify-between rounded-lg px-2 py-1.5 hover:bg-secondary"
                        >
                          <span className="font-mono font-semibold">
                            {o.orderNumber} · {o.email}
                          </span>
                          <span>{formatVnd(o.grandTotalCents)}</span>
                        </Link>
                      ))}
                    </div>
                  ) : null}
                  {searchResults.products.length ? (
                    <div className="mt-2">
                      <p className="px-2 py-1 font-semibold uppercase tracking-wide text-muted-foreground">
                        Sản phẩm
                      </p>
                      {searchResults.products.map((p) => (
                        <Link
                          key={p.id}
                          href={`/admin/san-pham/${p.id}`}
                          onClick={() => setSearchTerm('')}
                          className="flex items-center justify-between rounded-lg px-2 py-1.5 hover:bg-secondary"
                        >
                          <span className="font-medium">{p.name}</span>
                          <span className="text-muted-foreground">{p.status}</span>
                        </Link>
                      ))}
                    </div>
                  ) : null}
                  {searchResults.customers.length ? (
                    <div className="mt-2">
                      <p className="px-2 py-1 font-semibold uppercase tracking-wide text-muted-foreground">
                        Khách hàng
                      </p>
                      {searchResults.customers.map((c) => (
                        <Link
                          key={c.id}
                          href={`/admin/khach-hang?search=${encodeURIComponent(c.email)}`}
                          onClick={() => setSearchTerm('')}
                          className="flex items-center justify-between rounded-lg px-2 py-1.5 hover:bg-secondary"
                        >
                          <span>
                            {c.fullName} · {c.email}
                          </span>
                          <span className="text-muted-foreground">{c.segment}</span>
                        </Link>
                      ))}
                    </div>
                  ) : null}
                  {!searchResults.orders.length &&
                  !searchResults.products.length &&
                  !searchResults.customers.length ? (
                    <p className="py-4 text-center text-muted-foreground">
                      Không tìm thấy kết quả phù hợp.
                    </p>
                  ) : null}
                </div>
              ) : null}
            </div>
          </div>
          <div className="ml-auto flex items-center gap-1 sm:gap-2">
            <Button
              nativeButton={false}
              variant="ghost"
              size="icon"
              aria-label="Hỗ trợ & cài đặt"
              render={<Link href="/admin/cai-dat" />}
            >
              <CircleHelp />
            </Button>
            <Button
              nativeButton={false}
              variant="ghost"
              size="icon"
              className="relative"
              aria-label="Thông báo nghiệp vụ"
              render={<Link href="/admin/doi-tra" />}
            >
              <Bell />
              {notificationCount > 0 ? (
                <span className="absolute right-2 top-2 size-2 rounded-full border-2 border-background bg-accent" />
              ) : null}
            </Button>
            <div className="mx-1 hidden h-8 w-px bg-border sm:block" />
            <div className="hidden text-right sm:block">
              <p className="max-w-44 truncate text-sm font-semibold">{email}</p>
              <p className="text-[11px] capitalize text-muted-foreground">
                {role} · Đang hoạt động
              </p>
            </div>
            <Avatar className="size-9">
              <AvatarFallback className="bg-primary text-xs text-primary-foreground">
                {email.slice(0, 2).toUpperCase()}
              </AvatarFallback>
            </Avatar>
            <ChevronDown className="hidden size-4 text-muted-foreground sm:block" />
          </div>
        </header>
        <main className="px-4 py-7 sm:px-8 lg:px-10 lg:py-9">{children}</main>
      </div>
    </div>
  );
}
