-- A retried self-checkout (the answer was lost) must not turn into "already on loan". The key is per member and kept 48 hours.
create table idempotency_key (
    member_id  uuid        not null references member (id) on delete cascade,
    key        varchar(64) not null,
    tag_id     varchar(16) not null,
    loan_id    uuid        not null references loan (id),
    created_at timestamptz not null,
    primary key (member_id, key)
);
create index idempotency_key_created_ix on idempotency_key (created_at);
