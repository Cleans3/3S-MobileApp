-- audit_log stays append-only. What can change is the who-and-where of a row, and only to NULL:
--  * rows about borrowing and reserving (the member's reading), at any time: history-off and retention clear them;
--  * every other row, once it is older than 30 days: the retention job clears actor_id, ip, device_id and a member-id target.
-- The event itself (time, action, outcome, integrity flags) never changes. DELETE stays blocked.
create or replace function audit_log_immutable() returns trigger as $$
begin
    if tg_op = 'UPDATE'
       and new.id = old.id and new.at = old.at and new.actor_type = old.actor_type
       and new.action = old.action and new.outcome = old.outcome and new.integrity is not distinct from old.integrity
       and new.actor_id is null and new.ip is null and new.device_id is null
       and (new.target is not distinct from old.target or (new.target is null and old.at < now() - interval '30 days'))
       and (old.action in ('LOAN_OUT', 'LOAN_RENEW', 'LOAN_RETURN', 'RESERVE', 'RESERVE_CANCEL') or old.at < now() - interval '30 days') then
        return new;
    end if;
    raise exception 'audit_log is append-only';
end;
$$ language plpgsql;
