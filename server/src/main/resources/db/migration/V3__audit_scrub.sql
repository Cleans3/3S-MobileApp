-- audit_log stays append-only, with one exception: the who-and-where columns (actor_id, ip, device_id) of loan actions can be
-- cleared to NULL, and nothing else can change. That lets history-off and retention remove the member-to-book link
-- (Law 91/2025/QH15, data kept only as long as the purpose needs) without opening the log to edits or deletes.
create or replace function audit_log_immutable() returns trigger as $$
begin
    if tg_op = 'UPDATE'
       and old.action in ('LOAN_OUT', 'LOAN_RENEW', 'LOAN_RETURN')
       and new.id = old.id and new.at = old.at and new.actor_type = old.actor_type
       and new.action = old.action and new.target is not distinct from old.target
       and new.outcome = old.outcome and new.integrity is not distinct from old.integrity
       and new.actor_id is null and new.ip is null and new.device_id is null then
        return new;
    end if;
    raise exception 'audit_log is append-only';
end;
$$ language plpgsql;
