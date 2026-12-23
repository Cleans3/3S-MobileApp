-- Book tags may be 7-byte ISO 14443-A (14 uppercase hex) or 8-byte ISO 15693 (16 uppercase hex).
-- varchar(16) already fits both; only the check constraint changes.
alter table copy drop constraint copy_tag_id_check;
alter table copy add constraint copy_tag_id_check check (tag_id ~ '^([0-9A-F]{14}|[0-9A-F]{16})$');
