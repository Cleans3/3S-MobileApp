-- Loan tickets and deposits (SPEC.md 6.3). A loan is PENDING (asked at the kiosk) until a librarian hands the book over.
-- returned_at is set whenever a ticket is closed (RETURNED, CANCELLED or LOST), so "returned_at is null" still means "open".

alter table title add column deposit_vnd bigint not null default 50000 check (deposit_vnd >= 0);
alter table title add column price_vnd bigint not null default 150000 check (price_vnd >= 0);

alter table loan add column status varchar(10) not null default 'BORROWED'
    check (status in ('PENDING', 'BORROWED', 'RETURNED', 'CANCELLED', 'LOST'));
update loan set status = 'RETURNED' where returned_at is not null;
alter table loan add column deposit_vnd bigint not null default 0 check (deposit_vnd >= 0);
alter table loan add column expires_at timestamptz;

alter table wallet_tx drop constraint wallet_tx_kind_check;
alter table wallet_tx add constraint wallet_tx_kind_check
    check (kind in ('TOPUP_QR', 'TOPUP_CASH', 'ANNUAL_FEE', 'FINE_PAYMENT', 'DEPOSIT_HOLD', 'DEPOSIT_REFUND'));
