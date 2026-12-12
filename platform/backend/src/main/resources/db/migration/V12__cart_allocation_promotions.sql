-- Phase 3: Account Cart & Price Snapshot (Req 7), Multi-Warehouse Split Allocation (Req 8),
-- Promotion Lifecycle, Quota Release & Item Discount Allocation (Req 15 / 20).

alter table cart_items
  add column if not exists added_unit_price_cents bigint;

update cart_items
set added_unit_price_cents = unit_price_cents
where added_unit_price_cents is null;

-- Keep at most one active cart per user_id
with ranked_user_carts as (
  select id, row_number() over (partition by user_id order by updated_at desc, created_at desc, id desc) as rn
  from carts
  where user_id is not null
)
delete from carts
where id in (select id from ranked_user_carts where rn > 1);

create unique index if not exists ux_carts_active_user
  on carts (user_id)
  where user_id is not null;

-- Allow multiple shipments per warehouse/order (for split-warehouse & replacement shipments)
drop index if exists ux_fulfillments_order_warehouse;
create index if not exists idx_fulfillments_order_warehouse
  on fulfillments (order_id, warehouse_id);

-- Promotion lifecycle states & early termination audit
alter table promotions drop constraint if exists ck_promotions_status;
alter table promotions
  add column if not exists ended_early_at timestamptz,
  add column if not exists ended_reason varchar(500),
  add column if not exists updated_by varchar(64) references users(id) on delete set null,
  add constraint ck_promotions_status
    check (status in ('draft', 'active', 'paused', 'ended', 'inactive', 'expired', 'archived'));

alter table order_promotions
  add column if not exists status varchar(30) not null default 'committed'
    check (status in ('reserved', 'committed', 'released')),
  add column if not exists released_at timestamptz,
  add column if not exists shipping_discount_cents bigint not null default 0 check (shipping_discount_cents >= 0);

create index if not exists idx_order_promotions_coupon_status on order_promotions (coupon_id, status);
create index if not exists idx_order_promotions_promo_status on order_promotions (promotion_id, status);

-- Mark already-cancelled historical order_promotions as released
update order_promotions op
set status = 'released',
    released_at = coalesce(o.cancelled_at, o.updated_at, now())
from customer_orders o
where op.order_id = o.id
  and o.status = 'cancelled'
  and op.status <> 'released';

-- Proportionally backfill order_items.discount_cents for existing orders with order-level discounts
-- so Product Net Sales == Order Net Merchandise Revenue across historical & new orders.
with eligible_orders as (
  select o.id as order_id, o.subtotal_cents, o.discount_total_cents
  from customer_orders o
  where o.discount_total_cents > 0
    and o.subtotal_cents > 0
    and not exists (
      select 1 from order_items oi where oi.order_id = o.id and oi.discount_cents > 0
    )
), ranked_items as (
  select
    oi.id,
    oi.order_id,
    (oi.unit_price_cents * oi.quantity) as line_gross,
    eo.subtotal_cents,
    eo.discount_total_cents,
    floor((oi.unit_price_cents * oi.quantity)::numeric * eo.discount_total_cents / eo.subtotal_cents)::bigint as base_disc,
    row_number() over (partition by oi.order_id order by oi.created_at, oi.id) as rn,
    count(*) over (partition by oi.order_id) as item_cnt
  from order_items oi
  join eligible_orders eo on eo.order_id = oi.order_id
), sum_base as (
  select order_id, sum(base_disc) as total_base_disc
  from ranked_items
  group by order_id
), final_alloc as (
  select
    ri.id,
    least(
      ri.line_gross,
      case
        when ri.rn = ri.item_cnt then ri.base_disc + (ri.discount_total_cents - sb.total_base_disc)
        else ri.base_disc
      end
    ) as alloc_disc,
    ri.line_gross
  from ranked_items ri
  join sum_base sb on sb.order_id = ri.order_id
)
update order_items oi
set discount_cents = fa.alloc_disc,
    total_cents = fa.line_gross - fa.alloc_disc
from final_alloc fa
where oi.id = fa.id;
