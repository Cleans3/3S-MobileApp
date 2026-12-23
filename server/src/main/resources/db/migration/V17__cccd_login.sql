-- CCCD chip login (server/API.md "CCCD login"): single-use Active Authentication nonces, and sessions opened that way.
-- Nothing read from a chip is stored.
create table cccd_challenge (
    id         uuid primary key,
    nonce      varchar(12) not null unique,
    expires_at timestamptz not null,
    used_at    timestamptz
);

alter table refresh_token drop constraint refresh_token_method_check;
alter table refresh_token add constraint refresh_token_method_check check (method in ('PWD', 'CARD', 'CARD_PIN', 'CCCD'));
