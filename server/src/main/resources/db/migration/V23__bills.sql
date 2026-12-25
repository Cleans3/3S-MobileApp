-- Pay what you owe (server/API.md): a top-up can be a settlement of the bills, and a balance can be paid back in cash.
alter table topup add column settle boolean not null default false;
alter table wallet_tx drop constraint wallet_tx_kind_check;
alter table wallet_tx add constraint wallet_tx_kind_check
    check (kind in ('TOPUP_QR', 'TOPUP_CASH', 'ANNUAL_FEE', 'FINE_PAYMENT', 'REFUND_CASH'));
