-- Phase 2: Product lifecycle (draft/active/discontinued/archived), per-product care/fit/size-guide metadata,
-- multi-color variants, multi-image gallery with color linking & primary flag, and verified buyer reviews (Reqs 1-4, 6).

alter table products drop constraint if exists products_status_check;

alter table products
  add column if not exists care_instructions text,
  add column if not exists fit_notes text,
  add column if not exists model_info varchar(255),
  add column if not exists measurements_json jsonb,
  add column if not exists size_guide_json jsonb,
  add column if not exists discontinued_at timestamptz,
  add column if not exists discontinued_reason varchar(500),
  add constraint products_status_check
    check (status in ('draft', 'active', 'discontinued', 'archived'));

alter table product_variants drop constraint if exists ck_product_variants_status;
alter table product_variants
  add constraint ck_product_variants_status
    check (status in ('active', 'inactive', 'discontinued', 'archived'));

create unique index if not exists ux_product_variants_product_color_size
  on product_variants (product_id, lower(color), lower(size));

alter table product_media
  add column if not exists color varchar(100),
  add column if not exists is_primary boolean not null default false;

-- Backfill one primary image per existing product
with ranked as (
  select id, row_number() over (partition by product_id order by sort_order asc, created_at asc, id asc) as rn
  from product_media
)
update product_media pm
set is_primary = (r.rn = 1)
from ranked r
where pm.id = r.id;

create unique index if not exists ux_product_media_primary
  on product_media (product_id)
  where is_primary;

-- Backfill product-specific care, fit, model, measurements & size guide per category/product
update products p
set
  care_instructions = case
    when p.id in ('prd-tote-doanh','prd-loafer-tram','prd-crossbody') then
      'Lau nhẹ bề mặt da bằng khăn mềm khô hoặc dung dịch dưỡng da chuyên dụng. Tránh ngâm nước và phơi nắng trực tiếp; bảo quản nơi khô thoáng kèm túi giữ dáng.'
    when p.id in ('prd-silk-blouse-vang','prd-silk-scarf-tho','prd-satin-dress-hoang-hon') then
      'Giặt tay nhẹ với nước lạnh và dầu gội trung tính, không vắt xoắn. Phơi trong bóng râm và ủi hơi ở nhiệt độ thấp.'
    when p.id in ('prd-linen-blouse','prd-wrap-dress','prd-resort-shirt','prd-linen-blazer-hien') then
      'Giặt máy chế độ nhẹ dưới 30°C cùng đồ sáng màu. Không sấy nóng để giữ sợi linen/Tencel tự nhiên; ủi hơi khi còn hơi ẩm.'
    else
      'Giặt máy chế độ nhẹ ở nhiệt độ thường, lộn trái khi giặt và phơi nơi thoáng mát để giữ phom dáng bền màu.'
  end,
  fit_notes = case
    when p.id in ('prd-tote-doanh','prd-crossbody','prd-silk-scarf-tho','prd-cap-rung') then
      'Kích thước tiêu chuẩn một cỡ (One size), phù hợp sử dụng hàng ngày.'
    when p.id = 'prd-loafer-tram' then
      'Phom giày chuẩn theo chiều dài bàn chân Việt (size 39–41). Nếu mu bàn chân dày, cân nhắc tăng 1 size.'
    when p.id in ('prd-wide-pants','prd-overshirt-am','prd-resort-shirt') then
      'Phom suông thoải mái, vai và ống thả tự nhiên. Chọn đúng size thường mặc.'
    else
      'Phom vừa vặn theo tỷ lệ cơ thể người Việt. Nếu thích mặc rộng hơn, có thể chọn tăng một size.'
  end,
  model_info = case
    when exists (
      select 1 from product_categories pc join categories c on c.id=pc.category_id
      where pc.product_id=p.id and c.slug='nam'
    ) then 'Người mẫu nam cao 1m78, nặng 71kg đang mặc size M'
    when exists (
      select 1 from product_categories pc join categories c on c.id=pc.category_id
      where pc.product_id=p.id and c.slug='phu-kien'
    ) then null
    else 'Người mẫu nữ cao 1m66, số đo 82–62–90 và đang mặc size M'
  end,
  size_guide_json = case
    when p.id = 'prd-loafer-tram' then
      '{"title":"Bảng size giày nam (EU)","columns":["Size","Chiều dài bàn chân (cm)","Độ rộng mũi (cm)"],"rows":[["39","24.5","9.2"],["40","25.2","9.5"],["41","26.0","9.8"]]}'::jsonb
    when p.id in ('prd-tote-doanh','prd-crossbody','prd-silk-scarf-tho','prd-cap-rung') then
      '{"title":"Thông số kích thước sản phẩm","columns":["Phiên bản","Chiều ngang / Đường kính","Ghi chú"],"rows":[["One size","Tiêu chuẩn theo mô tả","Dây/khóa điều chỉnh linh hoạt"]]}'::jsonb
    when exists (
      select 1 from product_categories pc join categories c on c.id=pc.category_id
      where pc.product_id=p.id and c.slug='nam'
    ) then
      '{"title":"Bảng size nam NÉT","columns":["Size","Chiều cao (cm)","Cân nặng (kg)","Vòng ngực / Eo (cm)"],"rows":[["S","165–172","56–64","92 / 74"],["M","172–178","64–73","98 / 79"],["L","178–184","73–82","104 / 84"]]}'::jsonb
    else
      '{"title":"Bảng size nữ NÉT","columns":["Size","Ngực (cm)","Eo (cm)","Hông (cm)"],"rows":[["S","80–84","62–66","86–90"],["M","85–89","67–71","91–95"],["L","90–95","72–77","96–101"]]}'::jsonb
  end,
  measurements_json = case
    when p.id in ('prd-tote-doanh','prd-crossbody') then
      '{"Rộng x Cao x Đáy":"36 × 28 × 11 cm","Trọng lượng":"680 g"}'::jsonb
    when p.id = 'prd-loafer-tram' then
      '{"Độ cao đế":"2.5 cm","Chất liệu lót":"Da bò thoáng khí"}'::jsonb
    else
      '{"Chiều dài tiêu chuẩn":"Theo size S / M / L","Co giãn":"Nhẹ tự nhiên"}'::jsonb
  end;

-- Add secondary color variants to 6 core products so color + size combinations are real & testable
with extra_variants(id, product_id, sku, size, color, color_hex, price_cents, compare_at_price_cents) as (
  values
    ('ALM-trang-s', 'prd-linen-blouse', 'NET-ALM-TRG-S', 'S', 'Trắng ngà', '#f3efe6', 820000, 920000),
    ('ALM-trang-m', 'prd-linen-blouse', 'NET-ALM-TRG-M', 'M', 'Trắng ngà', '#f3efe6', 820000, 920000),
    ('ALM-trang-l', 'prd-linen-blouse', 'NET-ALM-TRG-L', 'L', 'Trắng ngà', '#f3efe6', 820000, 920000),
    ('DMA-den-s', 'prd-wrap-dress', 'NET-DMA-DEN-S', 'S', 'Đen tuyền', '#1e201f', 1350000, null),
    ('DMA-den-m', 'prd-wrap-dress', 'NET-DMA-DEN-M', 'M', 'Đen tuyền', '#1e201f', 1350000, null),
    ('DMA-den-l', 'prd-wrap-dress', 'NET-DMA-DEN-L', 'L', 'Đen tuyền', '#1e201f', 1350000, null),
    ('QTT-reu-s', 'prd-wide-pants', 'NET-QTT-REU-S', 'S', 'Xanh rêu', '#566146', 920000, null),
    ('QTT-reu-m', 'prd-wide-pants', 'NET-QTT-REU-M', 'M', 'Xanh rêu', '#566146', 920000, null),
    ('SMT-trang-s', 'prd-resort-shirt', 'NET-SMT-TRG-S', 'S', 'Trắng cát', '#eae3d2', 710000, null),
    ('SMT-trang-m', 'prd-resort-shirt', 'NET-SMT-TRG-M', 'M', 'Trắng cát', '#eae3d2', 710000, null),
    ('QCV-navy-m', 'prd-chinos', 'NET-QCV-NVY-M', 'M', 'Xanh navy', '#1f2d42', 880000, null),
    ('QCV-navy-l', 'prd-chinos', 'NET-QCV-NVY-L', 'L', 'Xanh navy', '#1f2d42', 880000, null),
    ('LDT-den-39', 'prd-loafer-tram', 'NET-LDT-DEN-39', '39', 'Đen mờ', '#202020', 1650000, null),
    ('LDT-den-40', 'prd-loafer-tram', 'NET-LDT-DEN-40', '40', 'Đen mờ', '#202020', 1650000, null),
    ('LDT-den-41', 'prd-loafer-tram', 'NET-LDT-DEN-41', '41', 'Đen mờ', '#202020', 1650000, null)
)
insert into product_variants(id, product_id, sku, size, color, color_hex, price_cents, compare_at_price_cents, status)
select id, product_id, sku, size, color, color_hex, price_cents, compare_at_price_cents, 'active'
from extra_variants
on conflict do nothing;

insert into inventory_items(id, warehouse_id, variant_id, on_hand, reserved, safety_stock, reorder_point, version)
select 'inv-hcm-' || pv.id, 'wh-hcm', pv.id, 10, 0, 2, 4, 1
from product_variants pv
where pv.id in (
  'ALM-trang-s','ALM-trang-m','ALM-trang-l',
  'DMA-den-s','DMA-den-m','DMA-den-l',
  'QTT-reu-s','QTT-reu-m',
  'SMT-trang-s','SMT-trang-m',
  'QCV-navy-m','QCV-navy-l',
  'LDT-den-39','LDT-den-40','LDT-den-41'
)
on conflict do nothing;

insert into inventory_items(id, warehouse_id, variant_id, on_hand, reserved, safety_stock, reorder_point, version)
select 'inv-hn-' || pv.id, 'wh-hn', pv.id, 5, 0, 1, 2, 1
from product_variants pv
where pv.id in (
  'ALM-trang-s','ALM-trang-m','ALM-trang-l',
  'DMA-den-s','DMA-den-m','DMA-den-l',
  'QTT-reu-s','QTT-reu-m',
  'SMT-trang-s','SMT-trang-m',
  'QCV-navy-m','QCV-navy-l',
  'LDT-den-39','LDT-den-40','LDT-den-41'
)
on conflict do nothing;

-- Verified buyer product reviews (Req 3)
create table product_reviews (
  id varchar(64) primary key,
  product_id varchar(64) not null references products(id) on delete cascade,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  order_item_id varchar(64) not null references order_items(id) on delete cascade,
  variant_id varchar(64) references product_variants(id) on delete set null,
  user_id varchar(64) not null references users(id) on delete cascade,
  author_name varchar(120) not null,
  rating integer not null check (rating between 1 and 5),
  fit_feedback varchar(30) check (fit_feedback in ('runs_small', 'true_to_size', 'runs_large')),
  title varchar(160),
  content text not null,
  verified_purchase boolean not null default true,
  status varchar(30) not null default 'published' check (status in ('published', 'hidden', 'flagged', 'rejected')),
  moderation_reason varchar(500),
  moderated_by varchar(64) references users(id) on delete set null,
  moderated_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create unique index ux_product_reviews_order_item_user on product_reviews (order_item_id, user_id);
create index idx_product_reviews_product_status on product_reviews (product_id, status, created_at desc);
