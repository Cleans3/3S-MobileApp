-- The loan policy the admin can change (SPEC.md 6.2). No row: the configured defaults apply.
create table loan_policy (
    id               int primary key check (id = 1),
    days             int not null check (days between 1 and 365),
    max_loans        int not null check (max_loans between 1 and 50),
    max_renewals     int not null check (max_renewals between 0 and 10),
    fine_per_day_vnd int not null check (fine_per_day_vnd between 0 and 1000000),
    updated_at       timestamptz not null
);
