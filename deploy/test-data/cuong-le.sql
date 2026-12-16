-- Test data for member cuong.le@shelftap.test (Lê Hoàng Cường) on a dev-profile stack: one row for every function to try.
-- Re-runnable: it removes the rows of its previous run (fixed ids) and writes them again, dated from now().
-- What each row is for, and the test steps: README.md next to this file.
\set ON_ERROR_STOP on
begin;

create temp table v on commit drop as select id as member_id from member where email = 'cuong.le@shelftap.test';
do $$ begin
    if (select count(*) from v) <> 1 then raise exception 'member cuong.le@shelftap.test not found (dev profile seed)'; end if;
end $$;

create temp table k on commit drop as
    select md5('shelftap-test:cuong-le:' || name)::uuid as id, name from unnest(array['L1', 'L2', 'L3', 'L4', 'F1', 'F2', 'R1']) name;

-- 1. The previous run, including fines the server assessed when a test loan was returned at the desk.
delete from fine where id in (select id from k) or loan_id in (select id from k);
delete from idempotency_key where loan_id in (select id from k);
delete from loan where id in (select id from k);
delete from reservation where id in (select id from k);

-- 2. Loans. L1 overdue (return at the desk: fine 6 000; renewal refused). L2 due in 2 days (renew; due reminder at 07:30 tomorrow).
--    L3, L4 returned late, each with an unpaid fine (15 000 and 4 000 VND).
insert into loan (id, copy_id, member_id, out_at, due_at, returned_at, renewals)
select k.id, c.id, v.member_id, now() - make_interval(days => s.out_d), now() + make_interval(days => s.due_d),
       case when s.ret_d is null then null else now() - make_interval(days => s.ret_d) end, 0
from (values ('L1', 'DEMO-9780134757599-2', 20, -6, null),   -- Refactoring
             ('L2', 'DEMO-9780156012195-1', 12, 2, null),    -- The Little Prince
             ('L3', 'DEMO-9780062315007-1', 31, -17, 2),     -- The Alchemist, 15 days late
             ('L4', 'DEMO-9780345539434-1', 22, -8, 4))      -- Cosmos, 4 days late
     as s(name, barcode, out_d, due_d, ret_d)
join k on k.name = s.name join copy c on c.barcode = s.barcode cross join v;

-- 3. Unpaid fines: F1 to pay from the wallet in the app, F2 at the desk (staff web, Fines).
insert into fine (id, loan_id, member_id, amount_vnd, assessed_at, paid_at)
select k.id, l.id, l.member_id, s.amount, l.returned_at, null
from (values ('F1', 'L3', 15000), ('F2', 'L4', 4000)) as s(name, loan, amount)
join k on k.name = s.name join k kl on kl.name = s.loan join loan l on l.id = kl.id;

-- 4. Reservations. R1 waits behind two members for a title with every copy out (cancel it in the app).
insert into reservation (id, title_id, member_id, placed_at, status)
select k.id, t.id, v.member_id, now() - interval '1 hour', 'WAITING'
from title t cross join v join k on k.name = 'R1'
where t.title = 'Tôi thấy hoa vàng trên cỏ xanh'
  and not exists (select 1 from reservation r where r.title_id = t.id and r.member_id = v.member_id and r.status in ('WAITING', 'READY'));
-- A copy held for the member (READY) stays on the holds shelf 3 days: restart the clock so it has not lapsed.
update reservation set ready_at = now() where member_id = (select member_id from v) and status = 'READY';

commit;

-- What the member has now.
select t.title, c.barcode, c.tag_id, l.due_at::date as due, l.renewals,
       case when l.due_at < now() then 'OVERDUE' else '' end as state
from loan l join copy c on c.id = l.copy_id join title t on t.id = c.title_id
where l.member_id = (select id from member where email = 'cuong.le@shelftap.test') and l.returned_at is null order by l.due_at;
select f.amount_vnd, t.title from fine f join loan l on l.id = f.loan_id join copy c on c.id = l.copy_id join title t on t.id = c.title_id
where f.member_id = (select id from member where email = 'cuong.le@shelftap.test') and f.paid_at is null;
select r.status, t.title, c.barcode as held_copy, c.tag_id as held_tag from reservation r join title t on t.id = r.title_id left join copy c on c.id = r.held_copy_id
where r.member_id = (select id from member where email = 'cuong.le@shelftap.test') and r.status in ('WAITING', 'READY');
select balance_vnd, fee_paid_until from member where email = 'cuong.le@shelftap.test';
