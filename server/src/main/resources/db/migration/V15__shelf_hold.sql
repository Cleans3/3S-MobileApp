-- Shelf holds (SPEC.md §6.3): with two or more copies on the shelf a reservation holds one at once (READY, from_shelf).
-- A member may hold up to two copies of one title this way, so "one open reservation per member and title" now covers
-- queued reservations only; the shelf-hold limits are checked by the server under the member row lock.
alter table reservation add column from_shelf boolean not null default false;

drop index reservation_one_open_per_member_title;
create unique index reservation_one_queued_per_member_title on reservation (title_id, member_id)
    where status in ('WAITING', 'READY') and not from_shelf;

-- Counting a member's open shelf holds (the limit) and finding the ones past their pickup window.
create index reservation_member_shelf_hold_ix on reservation (member_id) where from_shelf and status = 'READY';
