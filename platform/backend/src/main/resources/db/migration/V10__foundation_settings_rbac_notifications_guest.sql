-- Phase 1 Foundation: Store Settings & Policies (Req 22), Shipping Zones (Req 14/22),
-- Staff RBAC Permissions & Token Versioning (Req 21), Email Notification Deliveries (Req 18),
-- and Guest Order Recovery OTPs & Access Tokens (Req 19).

create table store_settings (
  id varchar(64) primary key,
  store_name varchar(160) not null,
  support_email varchar(254) not null,
  hotline varchar(40) not null,
  support_hours varchar(100) not null,
  store_address varchar(500) not null,
  instagram_url varchar(500),
  facebook_url varchar(500),
  free_shipping_threshold_cents bigint not null default 799000 check (free_shipping_threshold_cents >= 0),
  standard_shipping_fee_cents bigint not null default 35000 check (standard_shipping_fee_cents >= 0),
  express_shipping_fee_cents bigint not null default 65000 check (express_shipping_fee_cents >= 0),
  standard_eta_min_days integer not null default 2 check (standard_eta_min_days >= 1),
  standard_eta_max_days integer not null default 5 check (standard_eta_max_days >= standard_eta_min_days),
  express_eta_min_days integer not null default 1 check (express_eta_min_days >= 1),
  express_eta_max_days integer not null default 2 check (express_eta_max_days >= express_eta_min_days),
  return_window_days integer not null default 30 check (return_window_days >= 1),
  return_policy_summary text not null,
  shipping_policy_summary text not null,
  privacy_policy_summary text not null,
  terms_policy_summary text not null,
  care_default_note text not null,
  cod_enabled boolean not null default true,
  max_delivery_attempts integer not null default 3 check (max_delivery_attempts between 1 and 10),
  redelivery_fee_cents bigint not null default 20000 check (redelivery_fee_cents >= 0),
  return_shipping_fee_cents bigint not null default 30000 check (return_shipping_fee_cents >= 0),
  version integer not null default 1 check (version > 0),
  updated_by varchar(64) references users(id) on delete set null,
  updated_at timestamptz not null default now()
);

insert into store_settings (
  id, store_name, support_email, hotline, support_hours, store_address,
  instagram_url, facebook_url, free_shipping_threshold_cents,
  standard_shipping_fee_cents, express_shipping_fee_cents,
  standard_eta_min_days, standard_eta_max_days, express_eta_min_days, express_eta_max_days,
  return_window_days, return_policy_summary, shipping_policy_summary,
  privacy_policy_summary, terms_policy_summary, care_default_note,
  cod_enabled, max_delivery_attempts, redelivery_fee_cents, return_shipping_fee_cents
) values (
  'default',
  'NÉT Fashion',
  'hello@netfashion.vn',
  '1900 636 468',
  '09:00–21:00',
  '42 Nguyễn Huệ, Quận 1, TP.HCM',
  'https://instagram.com/netfashion.vn',
  'https://facebook.com/netfashion.vn',
  799000,
  35000,
  65000,
  2,
  5,
  1,
  2,
  30,
  'Hỗ trợ đổi size và trả hàng trong 30 ngày kể từ ngày nhận hàng nếu sản phẩm còn nguyên tem mác, chưa qua sử dụng và chưa giặt ủi. Miễn phí phí vận chuyển đổi trả với lỗi sản xuất hoặc giao nhầm.',
  'Miễn phí giao hàng tiêu chuẩn cho đơn từ 799.000đ. Phí tiêu chuẩn và hỏa tốc được tính theo khu vực nhận hàng trước khi xác nhận đơn.',
  'Thông tin cá nhân và lịch sử đơn hàng chỉ được sử dụng cho mục đích xử lý đơn, giao vận, đổi trả và hỗ trợ khách hàng theo quy định bảo mật của NÉT Fashion.',
  'Khi đặt hàng, khách hàng đồng ý với chính sách giá, tồn kho xác nhận theo thời điểm đặt và điều khoản đổi trả được lưu kèm đơn hàng.',
  'Vui lòng xem hướng dẫn bảo quản cụ thể theo chất liệu trên từng trang sản phẩm.',
  true,
  3,
  20000,
  30000
);

create table store_setting_revisions (
  id varchar(64) primary key,
  setting_id varchar(64) not null references store_settings(id) on delete cascade,
  version integer not null,
  snapshot_json jsonb not null,
  changed_by varchar(64) references users(id) on delete set null,
  change_reason varchar(500),
  created_at timestamptz not null default now()
);
create index idx_store_setting_revisions_created on store_setting_revisions(setting_id, version desc);

create table shipping_zones (
  id varchar(64) primary key,
  code varchar(60) not null unique,
  name varchar(160) not null,
  provinces_json jsonb not null default '[]'::jsonb,
  serviceable boolean not null default true,
  cod_supported boolean not null default true,
  standard_fee_cents bigint not null default 35000 check (standard_fee_cents >= 0),
  express_fee_cents bigint not null default 65000 check (express_fee_cents >= 0),
  express_supported boolean not null default false,
  eta_min_days integer not null default 2 check (eta_min_days >= 1),
  eta_max_days integer not null default 5 check (eta_max_days >= eta_min_days),
  remote_surcharge_cents bigint not null default 0 check (remote_surcharge_cents >= 0),
  status varchar(24) not null default 'active' check (status in ('active','inactive')),
  sort_order integer not null default 0,
  updated_at timestamptz not null default now()
);

insert into shipping_zones (
  id, code, name, provinces_json, serviceable, cod_supported,
  standard_fee_cents, express_fee_cents, express_supported, eta_min_days, eta_max_days, remote_surcharge_cents, sort_order
) values
  (
    'zone-inner',
    'INNER_METRO',
    'Nội thành TP.HCM & Hà Nội',
    '["TP.HCM","Thành phố Hồ Chí Minh","Hồ Chí Minh","HCM","Hà Nội","TP. Hà Nội","Ha Noi","Ho Chi Minh"]'::jsonb,
    true, true, 25000, 45000, true, 1, 2, 0, 1
  ),
  (
    'zone-major',
    'MAJOR_PROVINCES',
    'Tỉnh / Thành phố lớn',
    '["Đà Nẵng","Hải Phòng","Cần Thơ","Bình Dương","Đồng Nai","Khánh Hòa","Huế","Thừa Thiên Huế","Vũng Tàu","Bà Rịa - Vũng Tàu","Bắc Ninh","Long An"]'::jsonb,
    true, true, 35000, 65000, true, 2, 4, 0, 2
  ),
  (
    'zone-remote',
    'REMOTE_PROVINCES',
    'Khu vực tỉnh xa & miền núi',
    '["Hà Giang","Cao Bằng","Lào Cai","Điện Biên","Lai Châu","Sơn La","Cà Mau","Kiên Giang","Phú Quốc","Kon Tum","Gia Lai"]'::jsonb,
    true, true, 45000, 0, false, 4, 6, 15000, 3
  ),
  (
    'zone-unserviceable',
    'RESTRICTED_ISLANDS',
    'Khu vực hải đảo ngoài phạm vi vận chuyển',
    '["Hoàng Sa","Trường Sa","Đảo Bạch Long Vĩ","Cồn Cỏ"]'::jsonb,
    false, false, 0, 0, false, 5, 7, 0, 4
  ),
  (
    'zone-standard',
    'NATIONWIDE_STANDARD',
    'Các tỉnh thành còn lại toàn quốc',
    '[]'::jsonb,
    true, true, 35000, 65000, false, 2, 5, 0, 99
  );

alter table customer_orders
  add column if not exists policy_snapshot_json jsonb;

update customer_orders
set policy_snapshot_json = jsonb_build_object(
  'storeName', 'NÉT Fashion',
  'returnWindowDays', 30,
  'freeShippingThresholdCents', 799000,
  'standardShippingFeeCents', 35000,
  'returnPolicySummary', 'Hỗ trợ đổi size và trả hàng trong 30 ngày kể từ ngày nhận hàng nếu sản phẩm còn nguyên tem mác, chưa qua sử dụng và chưa giặt ủi.',
  'shippingPolicySummary', 'Miễn phí giao hàng tiêu chuẩn cho đơn từ 799.000đ.'
)
where policy_snapshot_json is null;

-- Staff RBAC & token revocation (Req 21)
alter table users
  add column if not exists token_version integer not null default 1 check (token_version > 0),
  add column if not exists invited_by varchar(64) references users(id) on delete set null,
  add column if not exists disabled_reason varchar(500);

create table role_permissions (
  role_code varchar(32) not null references roles(code) on delete cascade,
  permission_code varchar(64) not null,
  description varchar(255) not null,
  primary key (role_code, permission_code)
);

insert into role_permissions (role_code, permission_code, description) values
  ('staff', 'orders.manage', 'Xem và xử lý trạng thái đơn hàng, hủy đơn'),
  ('staff', 'fulfillment.manage', 'Điều phối vận chuyển, bàn giao và cập nhật kiện hàng'),
  ('staff', 'inventory.manage', 'Xem tồn kho, nhập hàng và xác nhận điều chuyển'),
  ('staff', 'customers.view', 'Xem hồ sơ và lịch sử mua hàng của khách'),
  ('staff', 'catalog.view', 'Xem danh sách sản phẩm trong quản trị'),
  ('staff', 'reviews.moderate', 'Kiểm duyệt đánh giá vi phạm'),
  ('manager', 'orders.manage', 'Xem và xử lý trạng thái đơn hàng, hủy đơn'),
  ('manager', 'fulfillment.manage', 'Điều phối vận chuyển, bàn giao và cập nhật kiện hàng'),
  ('manager', 'inventory.manage', 'Xem tồn kho, nhập hàng và điều chuyển kho'),
  ('manager', 'inventory.adjust', 'Kiểm kê, điều chỉnh tồn kho và xử lý thiếu hàng'),
  ('manager', 'catalog.manage', 'Quản lý sản phẩm, phiên bản, giá và hình ảnh'),
  ('manager', 'promotions.manage', 'Tạo, sửa, tạm dừng và kết thúc khuyến mãi'),
  ('manager', 'finance.view', 'Xem báo cáo doanh thu và sổ cái thanh toán'),
  ('manager', 'finance.refund', 'Duyệt và thực hiện hoàn tiền cho khách hàng'),
  ('manager', 'finance.reconcile', 'Đối soát tiền thu hộ COD theo đợt'),
  ('manager', 'customers.view', 'Xem hồ sơ khách hàng và phân khúc'),
  ('manager', 'reviews.moderate', 'Kiểm duyệt đánh giá sản phẩm'),
  ('manager', 'audit.view', 'Xem lịch sử thay đổi và nhật ký gửi thông báo'),
  ('admin', 'orders.manage', 'Toàn quyền quản lý đơn hàng'),
  ('admin', 'fulfillment.manage', 'Toàn quyền quản lý vận chuyển và đổi trả'),
  ('admin', 'inventory.manage', 'Toàn quyền nhập xuất và điều chuyển kho'),
  ('admin', 'inventory.adjust', 'Toàn quyền kiểm kê và xử lý thiếu hàng'),
  ('admin', 'catalog.manage', 'Toàn quyền quản lý sản phẩm và hình ảnh'),
  ('admin', 'promotions.manage', 'Toàn quyền quản lý khuyến mãi'),
  ('admin', 'finance.view', 'Toàn quyền xem báo cáo tài chính'),
  ('admin', 'finance.refund', 'Toàn quyền duyệt và xử lý hoàn tiền'),
  ('admin', 'finance.reconcile', 'Toàn quyền đối soát COD'),
  ('admin', 'customers.view', 'Xem khách hàng'),
  ('admin', 'customers.manage', 'Khóa hoặc kích hoạt tài khoản khách hàng'),
  ('admin', 'reviews.moderate', 'Toàn quyền kiểm duyệt đánh giá'),
  ('admin', 'settings.manage', 'Chỉnh sửa cài đặt cửa hàng và chính sách'),
  ('admin', 'staff.manage', 'Tạo, mời, phân quyền và khóa nhân viên'),
  ('admin', 'audit.view', 'Xem toàn bộ lịch sử kiểm toán và log hệ thống');

create table user_permissions (
  user_id varchar(64) not null references users(id) on delete cascade,
  permission_code varchar(64) not null,
  granted boolean not null default true,
  granted_by varchar(64) references users(id) on delete set null,
  updated_at timestamptz not null default now(),
  primary key (user_id, permission_code)
);

-- Transactional email & notification deliveries (Req 18)
create table notification_deliveries (
  id varchar(64) primary key,
  outbox_event_id varchar(64) references outbox_events(id) on delete set null,
  channel varchar(30) not null default 'email' check (channel in ('email','in_app')),
  recipient_email varchar(254) not null,
  template_code varchar(80) not null,
  subject varchar(255) not null,
  body_text text not null,
  body_html text,
  metadata_json jsonb not null default '{}'::jsonb,
  status varchar(30) not null default 'pending' check (status in ('pending','sent','failed')),
  provider_message_id varchar(200),
  error_message text,
  attempts integer not null default 0 check (attempts >= 0),
  next_retry_at timestamptz,
  sent_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index idx_notification_deliveries_status on notification_deliveries(status, created_at desc);
create index idx_notification_deliveries_recipient on notification_deliveries(lower(recipient_email), created_at desc);

-- Guest order lookup OTP & revocable long-lived access tokens (Req 19)
create table guest_order_access_tokens (
  id varchar(64) primary key,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  email varchar(254) not null,
  token_hash varchar(100) not null unique,
  expires_at timestamptz not null,
  revoked_at timestamptz,
  last_used_at timestamptz,
  created_at timestamptz not null default now()
);
create index idx_guest_order_access_tokens_order on guest_order_access_tokens(order_id, expires_at desc);

create table guest_lookup_otps (
  id varchar(64) primary key,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  order_number varchar(100) not null,
  email varchar(254) not null,
  phone varchar(20) not null,
  code_hash varchar(100) not null,
  expires_at timestamptz not null,
  consumed_at timestamptz,
  attempts integer not null default 0 check (attempts >= 0),
  created_at timestamptz not null default now()
);
create index idx_guest_lookup_otps_order on guest_lookup_otps(order_id, created_at desc);
