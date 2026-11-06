'use client';

import { type SyntheticEvent, useState } from 'react';
import Link from 'next/link';
import { useRouter, useSearchParams } from 'next/navigation';
import { ArrowRight, KeyRound, LoaderCircle, Search } from 'lucide-react';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { CommerceApiError, commerceRequest } from '@/lib/commerce-api-client';

export function GuestLookupClient() {
  const router = useRouter();
  const searchParams = useSearchParams();
  const [orderNumber, setOrderNumber] = useState(
    searchParams.get('orderNumber') ?? '',
  );
  const [contact, setContact] = useState('');
  const [code, setCode] = useState('');
  const [step, setStep] = useState<'request' | 'verify'>('request');
  const [maskedEmail, setMaskedEmail] = useState('');
  const [devOtp, setDevOtp] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  async function requestOtp(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setLoading(true);
    setError('');
    try {
      const res = await commerceRequest<{
        sent: boolean;
        orderNumber: string;
        maskedEmail: string;
        expiresInSeconds: number;
        developmentOtp?: string | null;
      }>('/orders/guest/lookup/request', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          orderNumber: orderNumber.trim(),
          contact: contact.trim(),
        }),
      });
      setMaskedEmail(res.maskedEmail);
      setDevOtp(res.developmentOtp ?? '');
      if (res.developmentOtp) setCode(res.developmentOtp);
      setStep('verify');
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không tìm thấy đơn hàng khớp với thông tin đã nhập.',
      );
    } finally {
      setLoading(false);
    }
  }

  async function verifyOtp(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setLoading(true);
    setError('');
    try {
      const res = await commerceRequest<{
        orderId: string;
        orderNumber: string;
        guestAccessToken: string;
      }>('/orders/guest/lookup/verify', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          orderNumber: orderNumber.trim(),
          contact: contact.trim(),
          code: code.trim(),
        }),
      });
      window.sessionStorage.setItem(
        `net:guest-order:${res.orderId}`,
        res.guestAccessToken,
      );
      router.push(`/don-hang/${encodeURIComponent(res.orderId)}`);
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Mã xác minh chưa đúng hoặc đã hết hạn.',
      );
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="mx-auto max-w-xl rounded-[2rem] border border-border bg-card p-8 shadow-sm sm:p-10">
      <span className="flex size-12 items-center justify-center rounded-full bg-secondary">
        {step === 'request' ? (
          <Search className="size-5 text-accent" />
        ) : (
          <KeyRound className="size-5 text-accent" />
        )}
      </span>
      <p className="mt-6 text-xs font-semibold uppercase tracking-[0.16em] text-accent">
        Tra cứu đơn khách
      </p>
      <h1 className="mt-2 font-heading text-4xl font-semibold">
        {step === 'request'
          ? 'Tìm lại quyền theo dõi đơn hàng'
          : 'Nhập mã xác minh'}
      </h1>
      <p className="mt-3 text-sm leading-7 text-muted-foreground">
        {step === 'request'
          ? 'Để bảo vệ thông tin cá nhân, chỉ biết mã đơn là chưa đủ. Hãy nhập đúng mã đơn cùng email hoặc số điện thoại đã dùng khi đặt hàng.'
          : `Chúng tôi đã gửi mã xác minh 6 chữ số tới email ${maskedEmail}. Mã có hiệu lực trong 15 phút; sau khi xác minh bạn có thể theo dõi giao hàng, đổi size, trả hàng và hoàn tiền trong 30 ngày.`}
      </p>

      {step === 'request' ? (
        <form onSubmit={requestOtp} className="mt-7 space-y-5">
          <div>
            <Label htmlFor="lookup-order-number">Mã đơn hàng *</Label>
            <Input
              id="lookup-order-number"
              required
              value={orderNumber}
              onChange={(e) => setOrderNumber(e.target.value)}
              placeholder="VD: NET-261212-AB12CD"
              className="mt-2 h-11 font-mono"
            />
          </div>
          <div>
            <Label htmlFor="lookup-contact">
              Email hoặc số điện thoại đặt đơn *
            </Label>
            <Input
              id="lookup-contact"
              required
              value={contact}
              onChange={(e) => setContact(e.target.value)}
              placeholder="khach@example.com hoặc 0901234567"
              className="mt-2 h-11"
            />
          </div>
          {error ? (
            <p
              role="alert"
              className="rounded-xl bg-destructive/8 p-3.5 text-sm text-destructive"
            >
              {error}
            </p>
          ) : null}
          <Button
            type="submit"
            disabled={loading}
            className="h-11 w-full rounded-full"
          >
            {loading ? <LoaderCircle className="size-4 animate-spin" /> : null}
            Gửi mã xác minh qua email
          </Button>
        </form>
      ) : (
        <form onSubmit={verifyOtp} className="mt-7 space-y-5">
          {devOtp ? (
            <div className="rounded-xl bg-amber-50 p-3.5 text-xs text-amber-900">
              Mã kiểm thử local: <strong className="font-mono">{devOtp}</strong>{' '}
              (cũng đã được gửi qua email/Mailpit).
            </div>
          ) : null}
          <div>
            <Label htmlFor="lookup-code">Mã xác minh 6 chữ số *</Label>
            <Input
              id="lookup-code"
              required
              inputMode="numeric"
              pattern="^[0-9]{6}$"
              maxLength={6}
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="000000"
              className="mt-2 h-12 text-center font-mono text-lg tracking-[0.4em]"
            />
          </div>
          {error ? (
            <p
              role="alert"
              className="rounded-xl bg-destructive/8 p-3.5 text-sm text-destructive"
            >
              {error}
            </p>
          ) : null}
          <div className="flex flex-col gap-3 sm:flex-row">
            <Button
              type="button"
              variant="outline"
              onClick={() => {
                setStep('request');
                setError('');
              }}
              className="h-11 rounded-full sm:flex-1"
            >
              Nhập lại thông tin
            </Button>
            <Button
              type="submit"
              disabled={loading}
              className="h-11 rounded-full sm:flex-1"
            >
              {loading ? <LoaderCircle className="size-4 animate-spin" /> : null}
              Mở trang đơn hàng <ArrowRight className="size-4" />
            </Button>
          </div>
        </form>
      )}

      <p className="mt-7 border-t border-border pt-5 text-center text-xs text-muted-foreground">
        Bạn đặt đơn bằng tài khoản thành viên?{' '}
        <Link href="/dang-nhap?returnTo=%2Ftai-khoan%2Fdon-hang" className="font-semibold text-accent">
          Đăng nhập để xem tất cả đơn hàng
        </Link>
      </p>
    </div>
  );
}
