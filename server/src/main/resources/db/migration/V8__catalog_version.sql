-- The app keeps a copy of the catalog for searching offline (GET /api/catalog). Its version is the number of titles plus the
-- latest updated_at, so adding, editing or removing a title changes it.
alter table title add column updated_at timestamptz not null default now();

create function title_touch() returns trigger language plpgsql as $$
begin
    new.updated_at = now();
    return new;
end
$$;

create trigger title_touch before update on title for each row execute function title_touch();

create index title_updated_ix on title (updated_at);
