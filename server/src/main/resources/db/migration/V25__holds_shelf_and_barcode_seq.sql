-- Holds shelf staging, one READY reservation per held copy, and sequence for auto-generated copy barcodes.
alter table copy add column holds_shelf_at timestamptz;

-- Database backstop: a copy may never be held by two READY reservations at once.
-- Existing rows are kept; this enforces uniqueness going forward.
drop index reservation_held_copy_ix;
create unique index reservation_held_copy_ix on reservation (held_copy_id) where status = 'READY';

-- Sequence for optional barcode generation (ST-000001, ST-000002, ...).
-- AppDbRole grants usage, select on all sequences in public after migrate.
create sequence copy_barcode_seq start with 1;
