-- Request log (server/API.md "Request log"): one row per /api request. Route templates only, never a path, query or body.
-- Rows are deleted after shelftap.request-log.retention (30 days) by the maintenance run.
create table request_log (
    id          bigint generated always as identity primary key,
    at          timestamptz not null,
    method      text        not null,
    route       text        not null,
    status      integer     not null,
    error_code  varchar(40),
    duration_ms integer     not null,
    actor_type  varchar(10),
    actor_id    uuid,
    device_id   varchar(36),
    device_name varchar(60),
    ip          varchar(45)
);
create index request_log_at_ix on request_log (at);
create index request_log_actor_ix on request_log (actor_id, id);
create index request_log_device_ix on request_log (device_id, id);

-- Barcode/ISBN lookup: a scanned ISBN has no hyphens.
create index title_isbn_digits_ix on title (replace(isbn, '-', ''));
