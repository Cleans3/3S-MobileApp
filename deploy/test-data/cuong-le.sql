-- Test data for member cuong.le@shelftap.test (Lê Hoàng Cường) on a dev-profile stack: one row for every loan, fine and
-- reservation edge case the server has, so each refusal and each success can be shown on this one account.
-- Re-runnable: it removes the rows of its previous run (fixed ids), closes whatever else the account has open, and writes
-- the state again, dated from now(). What each row is for, and the demo steps in order: README.md next to this file.
\set ON_ERROR_STOP on
begin;

create temp table v on commit drop as select id as member_id, balance_vnd from member where email = 'cuong.le@shelftap.test';
do $$ begin
    if (select count(*) from v) <> 1 then raise exception 'member cuong.le@shelftap.test not found (dev profile seed)'; end if;
end $$;

-- Every row this script owns. Loans L*, fines F*, reservations R*/S*/W*, other members' loans O*.
create temp table k on commit drop as
    select md5('shelftap-test:cuong-le:' || name)::uuid as id, name
    from unnest(array['L1', 'L2', 'L3', 'L4', 'L5', 'L6', 'L7', 'L8', 'L9', 'L10', 'F1', 'F2', 'F3',
                      'R1', 'S1', 'S2', 'S3', 'S4', 'S5', 'S6', 'W1', 'W2', 'O1', 'O2']) name;

-- 1. The previous run, including fines the server assessed when a test loan was returned at the desk.
delete from fine where id in (select id from k) or loan_id in (select id from k);
delete from idempotency_key where loan_id in (select id from k);
delete from ticket where loan_id in (select id from k); -- reservation tickets go with their reservation
delete from loan where id in (select id from k);
delete from reservation where id in (select id from k);

-- 2. Whatever else the account has open (loans and holds made while testing): closed, so only the rows below are open.
--    A loan is closed as returned on time (no fine), an unpaid fine as paid at the desk, a reservation as cancelled.
update loan set returned_at = now() where member_id = (select member_id from v) and returned_at is null;
update fine set paid_at = now() where member_id = (select member_id from v) and paid_at is null;
update reservation set status = 'CANCELLED', held_copy_id = null
where member_id = (select member_id from v) and status in ('WAITING', 'READY');

-- Identity not verified yet, annual fee (STUDENT 50 000 VND) due since yesterday, active, history on.
update member set discount_student = true, discount_staff = false, identity_verified = false, status = 'ACTIVE', history_enabled = true,
                  fee_paid_until = (now() at time zone 'Asia/Ho_Chi_Minh')::date - 1
where id = (select member_id from v);

-- 3. The plan. strict: the copy must be free (not on loan, not held), else the script stops. Not strict (another member's
--    loan that only keeps every copy of a title out): skipped when the copy is already taken.
create temp table pl on commit drop as
select k.id, s.*, m.id as member_id, c.id as copy_id, c.title_id from (values
    -- name,  member,                     barcode,                 out_at,                                    due_at,                                   returned_at,                renewals, strict
    ('L1',  'cuong.le@shelftap.test', 'DEMO-9780134757599-2', now() - interval '19 days 1 hour', now() - interval '5 days 1 hour', null::timestamptz, 0, true),  -- Refactoring, 6 days overdue
    ('L5',  'cuong.le@shelftap.test', 'DEMO-9780345472328-2', now() - interval '14 days 1 hour', now() - interval '1 hour',        null, 0, true),             -- Mindset, 1 hour overdue = 1 day
    ('L2',  'cuong.le@shelftap.test', 'DEMO-9780156012195-1', now() - interval '12 days',        now() + interval '2 days',        null, 0, true),             -- The Little Prince, renewable
    ('L6',  'cuong.le@shelftap.test', 'DEMO-9780547928227-1', now() - interval '10 days',        now() + interval '18 days',       null, 1, true),             -- The Hobbit, renewal used
    ('L7',  'cuong.le@shelftap.test', 'DEMO-9780735211292-2', now() - interval '2 days',         now() + interval '12 days',       null, 0, true),             -- Atomic Habits, Dung waits
    ('L8',  'cuong.le@shelftap.test', 'DEMO-9786041132016-1', now() - interval '8 days',         now() + interval '6 days',        null, 0, true),             -- Cảm ơn người lớn, Bình waits
    ('L9',  'cuong.le@shelftap.test', 'SHELF-0012',           now() - interval '5 days',         now() + interval '9 days',        null, 0, true),             -- Clean Code, plain
    ('L3',  'cuong.le@shelftap.test', 'DEMO-9780062315007-1', now() - interval '31 days',        now() - interval '17 days',       now() - interval '2 days', 0, false), -- The Alchemist, 15 days late
    ('L4',  'cuong.le@shelftap.test', 'DEMO-9780345539434-1', now() - interval '22 days',        now() - interval '8 days',        now() - interval '4 days', 0, false), -- Cosmos, 4 days late
    ('O1',  'duc.vo@shelftap.test',   'SHELF-0008',           now() - interval '3 days',         now() + interval '11 days',       null, 0, false),            -- Tắt đèn, its only copy
    ('O2',  'duc.vo@shelftap.test',   'DEMO-9786041132016-2', now() - interval '5 days',         now() + interval '9 days',        null, 0, false))            -- Cảm ơn người lớn, the other copy
    as s(name, email, barcode, out_at, due_at, returned_at, renewals, strict)
join k on k.name = s.name left join member m on m.email = s.email left join copy c on c.barcode = s.barcode;

create temp table pr on commit drop as
select k.id, s.*, m.id as member_id, c.id as copy_id, c.title_id from (values
    -- name, member,                     barcode (the held copy; for WAITING any copy of the title), status, from_shelf, placed
    ('R1', 'cuong.le@shelftap.test',  'DEMO-9780062316110-2', 'READY',   false, now() - interval '5 days'),  -- Sapiens, queued hold ready for pickup
    ('S1', 'an.nguyen@shelftap.test', 'DEMO-9780156012195-2', 'READY',   true,  now() - interval '1 hour'),  -- The Little Prince, An's shelf hold (last free copy)
    ('S2', 'an.nguyen@shelftap.test', 'DEMO-9780060850524-1', 'READY',   true,  now() - interval '1 hour'),  -- Brave New World, An's shelf hold (other copies free)
    ('S3', 'cuong.le@shelftap.test',  'DEMO-9780134494166-2', 'READY',   true,  now() - interval '2 hours'), -- Clean Architecture
    ('S4', 'cuong.le@shelftap.test',  'DEMO-9780596009205-1', 'READY',   true,  now() - interval '2 hours'), -- Head First Java
    ('S5', 'cuong.le@shelftap.test',  'DEMO-9781617292231-1', 'READY',   true,  now() - interval '2 hours'), -- Grokking Algorithms
    ('S6', 'cuong.le@shelftap.test',  'DEMO-9781594631931-1', 'READY',   true,  now() - interval '2 hours'), -- The Kite Runner
    ('W1', 'dung.pham@shelftap.test', 'DEMO-9780735211292-1', 'WAITING', false, now() - interval '1 day'),   -- Atomic Habits
    ('W2', 'binh.tran@shelftap.test', 'DEMO-9786041132016-1', 'WAITING', false, now() - interval '2 days'))  -- Cảm ơn người lớn
    as s(name, email, barcode, status, from_shelf, placed_at)
join k on k.name = s.name left join member m on m.email = s.email left join copy c on c.barcode = s.barcode;

do $$ declare bad text; begin
    select string_agg(distinct coalesce(x.email, '') || ' ' || x.barcode, ', ') into bad from (
        select email, barcode, member_id, copy_id from pl union all select email, barcode, member_id, copy_id from pr) x
    where x.member_id is null or x.copy_id is null;
    if bad is not null then raise exception 'member or copy missing from the dev seed: %', bad; end if;

    -- A copy this script lends to Cường or holds must be free: not on another loan, not held for another reservation.
    select string_agg(c.barcode, ', ') into bad from copy c
    where c.id in (select copy_id from pl where strict union select copy_id from pr where status = 'READY')
      and (c.status <> 'LENDABLE'
           or exists (select 1 from loan l where l.copy_id = c.id and l.returned_at is null)
           or exists (select 1 from reservation r where r.held_copy_id = c.id and r.status = 'READY'));
    if bad is not null then raise exception 'test copies are taken by another member or not lendable: %', bad; end if;
end $$;

-- 4. Loans. Not-strict open loans only when the copy is free.
insert into loan (id, copy_id, member_id, out_at, due_at, returned_at, renewals)
select id, copy_id, member_id, out_at, due_at, returned_at, renewals from pl
where strict or returned_at is not null
   or not exists (select 1 from loan l where l.copy_id = pl.copy_id and l.returned_at is null);

-- A returned loan whose fine is just above the wallet balance, so paying it from the wallet is refused (INSUFFICIENT_BALANCE).
-- 1 000 VND per day late, so the days late follow from the balance.
insert into loan (id, copy_id, member_id, out_at, due_at, returned_at, renewals)
select k.id, c.id, v.member_id,
       now() - interval '1 day' - make_interval(days => d.n + 14), now() - interval '1 day' - make_interval(days => d.n),
       now() - interval '1 day', 0
from k cross join v cross join lateral (select greatest(v.balance_vnd / 1000 + 1, 20)::int as n) d
join copy c on c.barcode = 'DEMO-9780140449266-1' -- The Count of Monte Cristo
where k.name = 'L10';

-- 5. Unpaid fines: F1 to pay from the wallet, F2 at the desk, F3 more than the wallet holds.
insert into fine (id, loan_id, member_id, amount_vnd, assessed_at, paid_at)
select k.id, l.id, l.member_id, coalesce(s.amount, round(extract(epoch from l.returned_at - l.due_at) / 86400)::int * 1000),
       l.returned_at, null
from (values ('F1', 'L3', 15000), ('F2', 'L4', 4000), ('F3', 'L10', null)) as s(name, loan, amount)
join k on k.name = s.name join k kl on kl.name = s.loan join loan l on l.id = kl.id;

-- 6. Reservations. Queued ones by another member: skipped when that member already queues for the title.
insert into reservation (id, title_id, member_id, placed_at, ready_at, held_copy_id, status, from_shelf)
select id, title_id, member_id, placed_at,
       case when status = 'READY' then (case when from_shelf then placed_at else now() end) end,
       case when status = 'READY' then copy_id end, status, from_shelf
from pr
on conflict do nothing;

-- Their borrowing tickets (rows written here skip the server, which makes them itself).
insert into ticket (source, title_id, reservation_id, loan_id, created_at)
select 'RESERVATION', r.title_id, r.id, null::uuid, r.placed_at from reservation r
 where r.id in (select id from k) and r.status in ('WAITING', 'READY') and not exists (select 1 from ticket t where t.reservation_id = r.id)
union all
select 'DESK', c.title_id, null, l.id, l.out_at from loan l join copy c on c.id = l.copy_id
 where l.id in (select id from k) and l.returned_at is null and not exists (select 1 from ticket t where t.loan_id = l.id);

-- 7. What the demo uses, printed for the presenter.
select s.name, t.title, c.barcode, c.tag_id, s.what from (values
    ('L1',  'DEMO-9780134757599-2', 'overdue 6 days: OVERDUE_LOAN, renew refused, return = 6 000 fine'),
    ('L5',  'DEMO-9780345472328-2', 'overdue 1 hour = 1 day: return = 1 000 fine'),
    ('L2',  'DEMO-9780156012195-1', 'renew OK once (An''s shelf hold does not block it), then refused'),
    ('L6',  'DEMO-9780547928227-1', 'renew refused: renewal used'),
    ('L7',  'DEMO-9780735211292-2', 'renew refused: Dung waits'),
    ('L8',  'DEMO-9786041132016-1', 'return: copy held for Bình'),
    ('L9',  'SHELF-0012',           'check out again: ALREADY_BORROWED_BY_YOU; return: no fine'),
    ('O1',  'SHELF-0008',           'on loan to Đức: COPY_NOT_AVAILABLE; reserve: WAITING'),
    ('WD',  'SHELF-0011',           'withdrawn copy: COPY_NOT_AVAILABLE'),
    ('S1',  'DEMO-9780156012195-2', 'An''s shelf hold, no other copy free: RESERVED_BY_OTHER'),
    ('S2',  'DEMO-9780060850524-1', 'An''s shelf hold, other copies free: lent, hold moves (hold swap)'),
    ('R1',  'DEMO-9780062316110-2', 'held for Cường: pick up = FULFILLED'),
    ('OK',  'DEMO-9780316017930-1', 'plain borrow, due in 14 days'))
    as s(name, barcode, what)
join copy c on c.barcode = s.barcode join title t on t.id = c.title_id order by s.name;
select f.amount_vnd, t.title from fine f join loan l on l.id = f.loan_id join copy c on c.id = l.copy_id join title t on t.id = c.title_id
where f.member_id = (select member_id from v) and f.paid_at is null order by f.amount_vnd desc;
select discount_student, identity_verified, fee_paid_until, balance_vnd from member where id = (select member_id from v);

commit;
