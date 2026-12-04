-- Server-side member wallet, annual membership fee date, append-only transaction ledger, and simulated QR top-ups.
-- The smart card itself never stores money (SPEC.md §8).

alter table member
    add column balance_vnd bigint not null default 0 check (balance_vnd >= 0);

alter table member
    add column fee_paid_until date;

update member
   set fee_paid_until = ((created_at at time zone 'UTC') + interval '1 year')::date
 where fee_paid_until is null;

alter table member
    alter column fee_paid_until set not null;

create table wallet_tx (
    id            uuid primary key,
    member_id     uuid not null references member(id),
    amount_vnd    bigint not null,
    kind          varchar(24) not null check (kind in ('TOPUP_QR', 'TOPUP_CASH', 'ANNUAL_FEE', 'FINE_PAYMENT')),
    ref_id        uuid,
    balance_after bigint not null check (balance_after >= 0),
    at            timestamptz not null
);

create index wallet_tx_member_at_ix on wallet_tx (member_id, at desc);

create function wallet_tx_no_change() returns trigger as $$
begin
    raise exception 'wallet_tx is append-only';
end;
$$ language plpgsql;

create trigger wallet_tx_append_only
    before update or delete on wallet_tx
    for each row execute function wallet_tx_no_change();

create table topup (
    id          uuid primary key,
    member_id   uuid not null references member(id),
    amount_vnd  bigint not null check (amount_vnd > 0),
    status      varchar(16) not null check (status in ('PENDING', 'PAID', 'EXPIRED')),
    created_at  timestamptz not null,
    expires_at  timestamptz not null,
    paid_at     timestamptz
);

create index topup_member_ix on topup (member_id, created_at desc);
