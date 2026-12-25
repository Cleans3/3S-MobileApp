-- A *_VIEW audit row repeated within five minutes is not written again (server/API.md); this finds the earlier one.
create index audit_log_view_ix on audit_log (actor_id, action, at);
