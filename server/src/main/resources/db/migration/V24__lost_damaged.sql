-- Lost and damaged books (server/API.md "Lost and damaged books").
alter table title add column replacement_price_vnd integer check (replacement_price_vnd between 1000 and 10000000);
-- The desk closed this loan as lost: the ticket's status LOST, and what "found again" may refund.
alter table loan add column lost boolean not null default false;

-- No member column and no free text: the member is the loan's, and goes with it.
create table loan_report (
    id          uuid primary key default gen_random_uuid(),
    loan_id     uuid        not null references loan (id),
    kind        varchar(8)  not null check (kind in ('LOST', 'DAMAGED')),
    source      varchar(8)  not null check (source in ('MEMBER', 'SYSTEM')),
    reported_at timestamptz not null,
    status      varchar(8)  not null check (status in ('OPEN', 'CLOSED')),
    closed_at   timestamptz,
    check ((status = 'CLOSED') = (closed_at is not null))
);
create index loan_report_loan_ix on loan_report (loan_id);
create unique index loan_report_one_open on loan_report (loan_id) where status = 'OPEN';

-- A charge for a book is a fine of its own kind, so it blocks lending and is billed and paid like the overdue fine.
alter table fine add column kind varchar(8) not null default 'OVERDUE' check (kind in ('OVERDUE', 'LOST', 'DAMAGED'));
create unique index fine_one_per_loan_kind on fine (loan_id, kind) where loan_id is not null;

-- A paid LOST charge goes back to the balance when the book turns up, once.
alter table wallet_tx drop constraint wallet_tx_kind_check;
alter table wallet_tx add constraint wallet_tx_kind_check
    check (kind in ('TOPUP_QR', 'TOPUP_CASH', 'ANNUAL_FEE', 'FINE_PAYMENT', 'REFUND_CASH', 'CHARGE_REFUND'));
create unique index wallet_tx_one_charge_refund on wallet_tx (ref_id) where kind = 'CHARGE_REFUND';

-- A member's report is reading data, like borrowing (V6): its who-and-where can be cleared at any time.
create or replace function audit_log_immutable() returns trigger as $$
begin
    if tg_op = 'UPDATE'
       and new.id = old.id and new.at = old.at and new.actor_type = old.actor_type
       and new.action = old.action and new.outcome = old.outcome and new.integrity is not distinct from old.integrity
       and new.actor_id is null and new.ip is null and new.device_id is null
       and (new.target is not distinct from old.target or (new.target is null and old.at < now() - interval '30 days'))
       and (old.action in ('LOAN_OUT', 'LOAN_RENEW', 'LOAN_RETURN', 'LOAN_REPORT', 'LOAN_REPORT_WITHDRAW', 'RESERVE', 'RESERVE_CANCEL')
            or old.at < now() - interval '30 days') then
        return new;
    end if;
    raise exception 'audit_log is append-only';
end;
$$ language plpgsql;
