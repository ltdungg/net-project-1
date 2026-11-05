import type { Metadata } from 'next';

import { SiteFooter } from '@/components/storefront/site-footer';
import { SiteHeader } from '@/components/storefront/site-header';

export const metadata: Metadata = { title: 'Hướng dẫn chọn size' };

export default function SizeGuidePage() {
  return (
    <main className="min-h-screen bg-background">
      <SiteHeader />
      <section className="mx-auto max-w-5xl px-4 py-14 sm:px-8">
        <p className="text-xs font-semibold uppercase tracking-[0.16em] text-accent">
          Fit confidence
        </p>
        <h1 className="mt-2 font-heading text-5xl font-semibold">
          Hướng dẫn chọn kích thước theo từng nhóm sản phẩm
        </h1>
        <p className="mt-4 max-w-2xl leading-7 text-muted-foreground">
          Mỗi sản phẩm có bảng thông số và ghi chú phom dáng riêng trên trang
          chi tiết. Dưới đây là bảng tham khảo tiêu chuẩn cho đồ nữ, đồ nam,
          giày dép và phụ kiện.
        </p>

        <div className="mt-10 grid gap-4 sm:grid-cols-3">
          {[
            ['1', 'Đo cơ thể', 'Ngực, eo, mông hoặc chiều dài bàn chân.'],
            ['2', 'So bảng tương ứng', 'Chọn đúng bảng Nữ, Nam hoặc Giày.'],
            ['3', 'Đọc fit note riêng', 'Kiểm tra ghi chú phom trên trang sản phẩm.'],
          ].map(([number, title, copy]) => (
            <div key={number} className="rounded-2xl bg-secondary/70 p-5">
              <span className="font-heading text-4xl text-accent">{number}</span>
              <h2 className="mt-4 font-semibold">{title}</h2>
              <p className="mt-2 text-sm text-muted-foreground">{copy}</p>
            </div>
          ))}
        </div>

        <div className="mt-10 space-y-8">
          <div className="overflow-x-auto rounded-2xl border border-border bg-card p-5">
            <h2 className="mb-4 font-heading text-2xl font-semibold">
              Bảng size trang phục nữ
            </h2>
            <table className="w-full min-w-[620px] text-center text-sm">
              <thead>
                <tr className="bg-secondary">
                  <th className="rounded-l-xl px-4 py-3 text-left">Size nữ</th>
                  <th className="px-4 py-3">Ngực</th>
                  <th className="px-4 py-3">Eo</th>
                  <th className="px-4 py-3">Mông</th>
                  <th className="rounded-r-xl px-4 py-3">Chiều cao</th>
                </tr>
              </thead>
              <tbody>
                {[
                  ['S', '80–84', '62–66', '88–92', '150–160'],
                  ['M', '85–89', '67–71', '93–97', '155–165'],
                  ['L', '90–95', '72–77', '98–103', '160–170'],
                ].map((row) => (
                  <tr
                    key={row[0]}
                    className="border-b border-border last:border-0"
                  >
                    {row.map((cell, index) => (
                      <td
                        key={cell}
                        className={`px-4 py-4 ${index === 0 ? 'text-left font-semibold' : ''}`}
                      >
                        {cell}
                        {index === 0 ? '' : ' cm'}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="overflow-x-auto rounded-2xl border border-border bg-card p-5">
            <h2 className="mb-4 font-heading text-2xl font-semibold">
              Bảng size trang phục nam
            </h2>
            <table className="w-full min-w-[620px] text-center text-sm">
              <thead>
                <tr className="bg-secondary">
                  <th className="rounded-l-xl px-4 py-3 text-left">Size nam</th>
                  <th className="px-4 py-3">Ngực</th>
                  <th className="px-4 py-3">Eo</th>
                  <th className="px-4 py-3">Chiều cao</th>
                  <th className="rounded-r-xl px-4 py-3">Cân nặng</th>
                </tr>
              </thead>
              <tbody>
                {[
                  ['S', '90–94 cm', '72–76 cm', '165–172 cm', '56–64 kg'],
                  ['M', '95–100 cm', '77–81 cm', '172–178 cm', '64–73 kg'],
                  ['L', '101–106 cm', '82–87 cm', '178–184 cm', '73–82 kg'],
                ].map((row) => (
                  <tr
                    key={row[0]}
                    className="border-b border-border last:border-0"
                  >
                    {row.map((cell, index) => (
                      <td
                        key={cell}
                        className={`px-4 py-4 ${index === 0 ? 'text-left font-semibold' : ''}`}
                      >
                        {cell}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="grid gap-6 md:grid-cols-2">
            <div className="overflow-x-auto rounded-2xl border border-border bg-card p-5">
              <h2 className="mb-4 font-heading text-2xl font-semibold">
                Bảng size giày (EU)
              </h2>
              <table className="w-full text-center text-sm">
                <thead>
                  <tr className="bg-secondary">
                    <th className="rounded-l-xl px-4 py-3 text-left">Size</th>
                    <th className="px-4 py-3">Chiều dài bàn chân</th>
                    <th className="rounded-r-xl px-4 py-3">Độ rộng mũi</th>
                  </tr>
                </thead>
                <tbody>
                  {[
                    ['39', '24.5 cm', '9.2 cm'],
                    ['40', '25.2 cm', '9.5 cm'],
                    ['41', '26.0 cm', '9.8 cm'],
                  ].map((row) => (
                    <tr
                      key={row[0]}
                      className="border-b border-border last:border-0"
                    >
                      <td className="px-4 py-3 text-left font-semibold">
                        {row[0]}
                      </td>
                      <td className="px-4 py-3">{row[1]}</td>
                      <td className="px-4 py-3">{row[2]}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="rounded-2xl border border-border bg-card p-5">
              <h2 className="mb-3 font-heading text-2xl font-semibold">
                Phụ kiện & Túi (One size)
              </h2>
              <p className="text-sm leading-7 text-muted-foreground">
                Các sản phẩm túi, khăn lụa và mũ sử dụng cỡ tiêu chuẩn One size
                với dây hoặc khóa điều chỉnh linh hoạt. Kích thước dài × rộng ×
                đáy cụ thể được ghi tại mục Thông số trên từng trang sản phẩm.
              </p>
            </div>
          </div>
        </div>
      </section>
      <SiteFooter />
    </main>
  );
}
