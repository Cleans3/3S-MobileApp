-- Borrowing tickets (server/API.md "Tickets"). A ticket belongs to the reservation or the loan that carries it, never both, and
-- its status is derived from that row. No member column: erasing or anonymising the loan or reservation does the ticket too.
create table ticket (
    id             uuid primary key default gen_random_uuid(),
    number         bigint generated always as identity unique,
    source         varchar(12) not null check (source in ('RESERVATION', 'DESK', 'SELF')),
    title_id       uuid        not null references title (id),
    reservation_id uuid unique references reservation (id) on delete cascade,
    loan_id        uuid unique references loan (id),
    created_at     timestamptz not null,
    check (num_nonnulls(reservation_id, loan_id) = 1)
);

-- Tickets for what is open now, numbered oldest first.
insert into ticket (source, title_id, reservation_id, loan_id, created_at)
select source, title_id, reservation_id, loan_id, created_at
from (select 'RESERVATION' as source, r.title_id, r.id as reservation_id, null::uuid as loan_id, r.placed_at as created_at
        from reservation r where r.status in ('WAITING', 'READY')
      union all
      select 'DESK', c.title_id, null, l.id, l.out_at
        from loan l join copy c on c.id = l.copy_id where l.returned_at is null) open_rows
order by created_at;
