import { Suspense } from 'react';
import type { Metadata } from 'next';

import { SiteFooter } from '@/components/storefront/site-footer';
import { SiteHeader } from '@/components/storefront/site-header';
import { GuestLookupClient } from './lookup-client';

export const metadata: Metadata = {
  title: 'Tra cứu đơn hàng',
};

export default function GuestLookupPage() {
  return (
    <main className="min-h-screen bg-background">
      <SiteHeader />
      <section className="mx-auto max-w-[1280px] px-4 py-12 sm:px-8 sm:py-16">
        <Suspense fallback={null}>
          <GuestLookupClient />
        </Suspense>
      </section>
      <SiteFooter />
    </main>
  );
}
