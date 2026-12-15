-- A session (refresh token family) gets an absolute end: the time of its login is kept through every rotation.
alter table refresh_token add column family_started_at timestamptz;
update refresh_token t set family_started_at = (select min(f.issued_at) from refresh_token f where f.family_id = t.family_id);
alter table refresh_token alter column family_started_at set not null;
