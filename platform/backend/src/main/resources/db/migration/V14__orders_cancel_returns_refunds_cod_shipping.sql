-- Phase 5: Cancel Requests (Req 9), 30-Day Returns & Size Exchange (Req 10), Refunds (Req 11),
-- Multi-Parcel Item Tracking (Req 12), COD Reconciliation (Req 13), Shipping Ops & Fee Responsibility (Req 14).

alter table customer_orders drop constraint if exists ck_customer_orders_status;
alter table customer_orders drop constraint if exists ck_customer_orders_payment_status;
alter table customer_orders drop constraint if exists ck_customer_orders_fulfillment_status;
alter table customer_orders
  add constraint ck_customer_orders_status
    check (status in (
      'pending_payment', 'confirmed', 'processing', 'ready_to_ship', 'packed', 'shipped',
      'delivered', 'partially_delivered', 'partially_returned', 'cancelled', 'returned', 'refunded'
    )) not valid,
  add constraint ck_customer_orders_payment_status
    check (payment_status in (
      'pending', 'cod_pending', 'cod_collected', 'authorized', 'paid', 'failed',
      'cancelled', 'refund_pending', 'partially_refunded', 'refunded'
    )) not valid,
  add constraint ck_customer_orders_fulfillment_status
    check (fulfillment_status in (
      'unfulfilled', 'reserved', 'partially_fulfilled', 'shipped', 'fulfilled',
      'partially_delivered', 'partially_returned', 'returned', 'cancelled'
    )) not valid;

alter table order_status_history drop constraint if exists ck_order_status_history_from_status;
alter table order_status_history drop constraint if exists ck_order_status_history_to_status;
alter table order_status_history
  add constraint ck_order_status_history_from_status
    check (
      from_status is null or from_status in (
        'pending_payment', 'confirmed', 'processing', 'ready_to_ship', 'packed', 'shipped',
        'delivered', 'partially_delivered', 'partially_returned', 'cancelled', 'returned', 'refunded'
      )
    ) not valid,
  add constraint ck_order_status_history_to_status
    check (to_status in (
      'pending_payment', 'confirmed', 'processing', 'ready_to_ship', 'packed', 'shipped',
      'delivered', 'partially_delivered', 'partially_returned', 'cancelled', 'returned', 'refunded'
    )) not valid;

alter table payments drop constraint if exists ck_payments_status;
alter table payments
  add constraint ck_payments_status
    check (status in (
      'pending', 'authorized', 'succeeded', 'paid', 'failed', 'cancelled',
      'refund_pending', 'partially_refunded', 'refunded'
    )) not valid;

alter table payments
  add column if not exists refunded_amount_cents bigint not null default 0 check (refunded_amount_cents >= 0);

alter table fulfillments
  add column if not exists handed_over_at timestamptz,
  add column if not exists next_redelivery_at timestamptz,
  add column if not exists return_to_sender_at timestamptz,
  add column if not exists overdue_flagged_at timestamptz,
  add column if not exists fee_payer varchar(20) not null default 'store'
    check (fee_payer in ('store', 'customer', 'carrier')),
  add column if not exists redelivery_fee_cents bigint not null default 0 check (redelivery_fee_cents >= 0),
  add column if not exists return_fee_cents bigint not null default 0 check (return_fee_cents >= 0),
  add column if not exists cod_amount_cents bigint not null default 0 check (cod_amount_cents >= 0),
  add column if not exists shipment_type varchar(20) not null default 'outbound'
    check (shipment_type in ('outbound', 'exchange', 'split_reallocated'));

alter table fulfillment_items
  add column if not exists delivered_quantity integer not null default 0 check (delivered_quantity >= 0),
  add column if not exists returned_quantity integer not null default 0 check (returned_quantity >= 0),
  add column if not exists item_status varchar(30) not null default 'pending'
    check (item_status in ('pending', 'shipped', 'delivered', 'returned', 'cancelled'));

create table if not exists order_cancel_requests (
  id varchar(64) primary key,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  requested_by_user_id varchar(64) references users(id) on delete set null,
  requester_email varchar(254) not null,
  reason varchar(500) not null,
  status varchar(30) not null default 'pending_review'
    check (status in ('pending_review', 'approved', 'rejected', 'auto_approved')),
  decision_note text,
  decided_by varchar(64) references users(id) on delete set null,
  decided_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists idx_cancel_requests_order on order_cancel_requests(order_id, created_at desc);
create index if not exists idx_cancel_requests_status on order_cancel_requests(status, created_at desc);

create table if not exists refunds (
  id varchar(64) primary key,
  refund_number varchar(100) not null unique,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  payment_id varchar(64) references payments(id) on delete set null,
  return_request_id varchar(64),
  fulfillment_id varchar(64) references fulfillments(id) on delete set null,
  reason varchar(500) not null,
  amount_cents bigint not null check (amount_cents > 0),
  method varchar(40) not null default 'original_method',
  status varchar(30) not null default 'requested'
    check (status in ('requested', 'approved', 'processing', 'succeeded', 'failed', 'rejected')),
  provider_refund_id varchar(160),
  failure_code varchar(100),
  failure_message varchar(500),
  requested_by varchar(64) references users(id) on delete set null,
  approved_by varchar(64) references users(id) on delete set null,
  processed_by varchar(64) references users(id) on delete set null,
  approved_at timestamptz,
  processed_at timestamptz,
  failed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists idx_refunds_order on refunds(order_id, created_at desc);
create index if not exists idx_refunds_status on refunds(status, created_at desc);

create table if not exists return_requests (
  id varchar(64) primary key,
  rma_number varchar(100) not null unique,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  user_id varchar(64) references users(id) on delete set null,
  email varchar(254) not null,
  type varchar(30) not null check (type in ('exchange', 'return_refund')),
  reason varchar(500) not null,
  customer_note text,
  status varchar(30) not null default 'requested'
    check (status in ('requested', 'approved', 'rejected', 'received', 'inspected', 'completed', 'cancelled')),
  inspection_outcome varchar(40),
  inspection_note text,
  fee_payer varchar(20) not null default 'store' check (fee_payer in ('store', 'customer', 'carrier')),
  return_shipping_fee_cents bigint not null default 0 check (return_shipping_fee_cents >= 0),
  refund_amount_cents bigint not null default 0 check (refund_amount_cents >= 0),
  exchange_fulfillment_id varchar(64) references fulfillments(id) on delete set null,
  refund_id varchar(64) references refunds(id) on delete set null,
  approved_by varchar(64) references users(id) on delete set null,
  received_by varchar(64) references users(id) on delete set null,
  inspected_by varchar(64) references users(id) on delete set null,
  completed_by varchar(64) references users(id) on delete set null,
  approved_at timestamptz,
  received_at timestamptz,
  inspected_at timestamptz,
  completed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists idx_return_requests_order on return_requests(order_id, created_at desc);
create index if not exists idx_return_requests_status on return_requests(status, created_at desc);

create table if not exists return_request_items (
  id varchar(64) primary key,
  return_request_id varchar(64) not null references return_requests(id) on delete cascade,
  order_item_id varchar(64) not null references order_items(id) on delete cascade,
  variant_id varchar(64) references product_variants(id) on delete set null,
  quantity integer not null check (quantity > 0),
  exchange_variant_id varchar(64) references product_variants(id) on delete set null,
  unit_net_cents bigint not null default 0 check (unit_net_cents >= 0),
  line_refund_cents bigint not null default 0 check (line_refund_cents >= 0),
  inspection_condition varchar(40) not null default 'pending'
    check (inspection_condition in ('pending', 'passed_resellable', 'damaged_unsellable')),
  restocked boolean not null default false,
  restock_warehouse_id varchar(64) references warehouses(id) on delete set null,
  note text,
  created_at timestamptz not null default now()
);
create index if not exists idx_return_request_items_req on return_request_items(return_request_id);

create table if not exists cod_reconciliation_batches (
  id varchar(64) primary key,
  batch_number varchar(100) not null unique,
  carrier varchar(80) not null,
  period_from date,
  period_to date,
  expected_total_cents bigint not null default 0,
  collected_total_cents bigint not null default 0,
  remitted_total_cents bigint not null default 0,
  carrier_fee_cents bigint not null default 0,
  variance_cents bigint not null default 0,
  status varchar(40) not null default 'reconciled'
    check (status in ('reconciled', 'reconciled_with_variance')),
  reference_number varchar(150),
  notes text,
  created_by varchar(64) references users(id) on delete set null,
  reconciled_at timestamptz not null default now(),
  created_at timestamptz not null default now()
);
create index if not exists idx_cod_batches_carrier on cod_reconciliation_batches(carrier, reconciled_at desc);

create table if not exists cod_collections (
  id varchar(64) primary key,
  fulfillment_id varchar(64) not null unique references fulfillments(id) on delete cascade,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  carrier varchar(80) not null default 'NÉT Express',
  expected_cod_cents bigint not null default 0 check (expected_cod_cents >= 0),
  collected_cod_cents bigint not null default 0 check (collected_cod_cents >= 0),
  remitted_cod_cents bigint not null default 0 check (remitted_cod_cents >= 0),
  carrier_fee_cents bigint not null default 0 check (carrier_fee_cents >= 0),
  variance_cents bigint not null default 0,
  status varchar(40) not null default 'pending_collection'
    check (status in ('pending_collection', 'collected_by_carrier', 'reconciled', 'disputed', 'cancelled')),
  batch_id varchar(64) references cod_reconciliation_batches(id) on delete set null,
  collected_at timestamptz,
  reconciled_at timestamptz,
  notes text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists idx_cod_collections_status on cod_collections(status, created_at desc);
create index if not exists idx_cod_collections_order on cod_collections(order_id);

-- Backfill fulfillment_items terminal quantities & cod_amount_cents for historical orders
update fulfillment_items fi
set delivered_quantity = case when f.status = 'delivered' then fi.quantity else 0 end,
    returned_quantity = case when f.status = 'returned' then fi.quantity else 0 end,
    item_status = case
      when f.status in ('shipped', 'delivered', 'returned', 'cancelled') then f.status
      else 'pending'
    end
from fulfillments f
where f.id = fi.fulfillment_id;

with parcel_vals as (
  select f.id as fulfillment_id,
         o.id as order_id,
         o.grand_total_cents,
         o.payment_status,
         row_number() over (partition by o.id order by f.created_at, f.id) as rn,
         count(*) over (partition by o.id) as cnt
  from fulfillments f
  join customer_orders o on o.id = f.order_id
  where exists (select 1 from payments p where p.order_id = o.id and p.method = 'cod')
)
update fulfillments f
set cod_amount_cents = case
  when pv.rn = 1 then pv.grand_total_cents
  else 0
end
from parcel_vals pv
where f.id = pv.fulfillment_id
  and f.cod_amount_cents = 0;

insert into cod_collections(id, fulfillment_id, order_id, carrier, expected_cod_cents, collected_cod_cents, remitted_cod_cents, status, collected_at, reconciled_at)
select
  'codcol-' || f.id,
  f.id,
  f.order_id,
  coalesce(f.carrier, 'NÉT Express'),
  f.cod_amount_cents,
  case when f.status = 'delivered' then f.cod_amount_cents else 0 end,
  case when o.payment_status = 'paid' and f.status = 'delivered' then f.cod_amount_cents else 0 end,
  case
    when f.status = 'cancelled' or f.status = 'returned' then 'cancelled'
    when o.payment_status = 'paid' and f.status = 'delivered' then 'reconciled'
    when f.status = 'delivered' then 'collected_by_carrier'
    else 'pending_collection'
  end,
  case when f.status = 'delivered' then coalesce(f.delivered_at, f.updated_at, now()) else null end,
  case when o.payment_status = 'paid' and f.status = 'delivered' then coalesce(f.delivered_at, f.updated_at, now()) else null end
from fulfillments f
join customer_orders o on o.id = f.order_id
where exists (select 1 from payments p where p.order_id = o.id and p.method = 'cod')
on conflict (fulfillment_id) do nothing;
