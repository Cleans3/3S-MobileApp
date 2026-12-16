-- Self-registration, member password change with email codes, staff email.

-- A member who registers in the app has no ID data until the desk verifies them: date of birth, cccd and phone become optional
-- and identity_verified says whether the desk did it. Every row that exists now was created at the desk, so it is verified.
alter table member alter column date_of_birth drop not null;
alter table member alter column phone drop not null;
alter table member alter column cccd_enc drop not null;
alter table member alter column cccd_idx drop not null;
alter table member add column identity_verified boolean not null default true;
-- null = never changed by the member: may change now. The 10-day rule counts from this.
alter table member add column password_changed_at timestamptz;

alter table staff add column email varchar(254);
create unique index staff_email_uq on staff (lower(email)) where email is not null;

-- One live 6-digit code per (purpose, email); only an HMAC of it is stored. Email is lower-cased.
create table email_code (
    purpose    varchar(20)  not null check (purpose in ('REGISTER', 'PASSWORD_CHANGE', 'RECOVERY')),
    email      varchar(254) not null,
    code_hash  varchar(64)  not null,
    expires_at timestamptz  not null,
    attempts   integer      not null default 0,
    created_at timestamptz  not null,
    primary key (purpose, email)
);

-- Send log for the throttle: one send per 60 s and five per hour per (purpose, email). Rows older than an hour are removed on the next send.
create table email_code_send (
    purpose varchar(20)  not null,
    email   varchar(254) not null,
    at      timestamptz  not null
);
create index email_code_send_ix on email_code_send (purpose, email, at);

-- Single-use links, stored as SHA-256 only: the registration token (after the email code) and the recovery token of the
-- "Not you?" mail. One live registration token per email, one live recovery token per member.
create table account_token (
    token_hash varchar(64)  primary key,
    kind       varchar(20)  not null check (kind in ('REGISTRATION', 'RECOVERY')),
    email      varchar(254) not null,
    member_id  uuid references member (id) on delete cascade,
    expires_at timestamptz  not null
);
create unique index account_token_registration_uq on account_token (email) where kind = 'REGISTRATION';
create unique index account_token_recovery_uq on account_token (member_id) where kind = 'RECOVERY';
