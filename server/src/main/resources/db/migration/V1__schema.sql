create table couriers (
    id         uuid primary key,
    name       text        not null,
    status     text        not null check (status in ('OFFLINE', 'IDLE', 'OFFERED', 'BUSY')),
    created_at timestamptz not null default now()
);

-- Positions change every second and statuses rarely, so they live apart: a heartbeat never has to
-- wait for the row lock that a dispatch round holds on couriers.
create table courier_locations (
    courier_id uuid primary key references couriers (id),
    x          double precision not null,
    y          double precision not null,
    seen_at    timestamptz      not null default now()
) with (fillfactor = 70);

create table orders (
    id              uuid primary key,
    idempotency_key text             not null unique,
    pickup_x        double precision not null,
    pickup_y        double precision not null,
    dropoff_x       double precision not null,
    dropoff_y       double precision not null,
    status          text             not null
        check (status in ('WAITING', 'OFFERED', 'ASSIGNED', 'PICKED_UP', 'DELIVERED')),
    courier_id      uuid references couriers (id),
    created_at      timestamptz      not null default now(),
    assigned_at     timestamptz,
    picked_up_at    timestamptz,
    delivered_at    timestamptz
);
create index orders_waiting on orders (created_at) where status = 'WAITING';
create index orders_active on orders (created_at) where status <> 'DELIVERED';

create table offers (
    id         uuid primary key,
    order_id   uuid        not null references orders (id),
    courier_id uuid        not null references couriers (id),
    status     text        not null
        check (status in ('PENDING', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'ABANDONED', 'COMPLETED')),
    -- Set with clock_timestamp(), not now(). now() is when the transaction began, which for a dispatch round
    -- can be before the courier's previous job ended.
    created_at timestamptz not null default clock_timestamp(),
    expires_at timestamptz not null,
    closed_at  timestamptz
);
create index offers_by_order on offers (order_id);
create index offers_expiring on offers (expires_at) where status = 'PENDING';

-- The two rules that must hold whatever the application code does.
create unique index one_live_offer_per_courier on offers (courier_id) where status in ('PENDING', 'ACCEPTED');
create unique index one_live_offer_per_order on offers (order_id) where status in ('PENDING', 'ACCEPTED');

-- Events are written here in the same transaction as the change they describe, then relayed to Kafka.
create table outbox (
    id           bigint generated always as identity primary key,
    event_id     uuid        not null,
    order_id     uuid        not null,
    payload      text        not null,
    published_at timestamptz
);
create index outbox_unpublished on outbox (id) where published_at is null;
create index outbox_published on outbox (published_at) where published_at is not null;

-- Kafka may deliver an event twice. A consumer records each id with its own update, so the second is a no-op.
create table processed_events (
    event_id     uuid primary key,
    processed_at timestamptz not null default now()
);
create index processed_events_age on processed_events (processed_at);

create table minute_stats (
    minute          timestamptz primary key,
    placed          bigint not null default 0,
    assigned        bigint not null default 0,
    delivered       bigint not null default 0,
    assign_millis   bigint not null default 0,
    delivery_millis bigint not null default 0
);
