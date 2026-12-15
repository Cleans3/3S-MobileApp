-- A copy can be shelved before its tag is encoded (catalog admin creates the copy, the tag id is written later). The unique
-- constraint and the 16-hex check stay: Postgres treats several NULLs as distinct, so untagged copies do not collide.
alter table copy alter column tag_id drop not null;
