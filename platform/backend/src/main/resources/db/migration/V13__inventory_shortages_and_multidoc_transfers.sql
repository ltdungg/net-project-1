-- Phase 4: Honest Stocktake Below Reserved, Shortage Workflow & Two-Step In-Transit Transfers (Reqs 16 & 17)

do $$
declare c record;
begin
  for c in
    select conname
    from pg_constraint
    where conrelid = 'inventory_items'::regclass
      and contype = 'c'
      and pg_get_constraintdef(oid) ilike '%reserved%'
  loop
    execute format('alter table inventory_items drop constraint %I', c.conname);
  end loop;
end $$;

alter table inventory_items
  add constraint ck_inventory_items_reserved_nonneg check (reserved >= 0),
  add column if not exists in_transit integer not null default 0 check (in_transit >= 0);

alter table inventory_operations drop constraint if exists ck_inventory_operations_status;

alter table inventory_operations
  add constraint ck_inventory_operations_status
    check (status in ('draft', 'in_transit', 'posted', 'received_with_discrepancy', 'cancelled')),
  add column if not exists dispatched_at timestamptz,
  add column if not exists received_at timestamptz,
  add column if not exists received_by varchar(64) references users(id) on delete set null;

alter table inventory_operation_items
  add column if not exists received_quantity integer,
  add column if not exists damaged_quantity integer not null default 0,
  add column if not exists lost_quantity integer not null default 0,
  add column if not exists discrepancy_reason text;

create table if not exists inventory_shortages (
  id varchar(64) primary key,
  inventory_item_id varchar(64) not null references inventory_items(id) on delete cascade,
  operation_id varchar(64) not null references inventory_operations(id) on delete cascade,
  expected_on_hand integer not null,
  counted_on_hand integer not null,
  reserved_at_count integer not null,
  shortage_qty integer not null check (shortage_qty > 0),
  status varchar(30) not null default 'open' check (status in ('open', 'resolved')),
  resolution_action varchar(60),
  resolution_note text,
  confirmed_by varchar(64) references users(id) on delete set null,
  resolved_by varchar(64) references users(id) on delete set null,
  resolved_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists idx_inventory_shortages_status_created on inventory_shortages(status, created_at desc);

create table if not exists inventory_shortage_orders (
  id varchar(64) primary key,
  shortage_id varchar(64) not null references inventory_shortages(id) on delete cascade,
  order_id varchar(64) not null references customer_orders(id) on delete cascade,
  fulfillment_id varchar(64) references fulfillments(id) on delete set null,
  reserved_qty integer not null,
  shortage_qty integer not null,
  resolution_status varchar(40) not null default 'pending',
  resolution_note text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique(shortage_id, order_id)
);
