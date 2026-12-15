-- A label for the session list (the phone model the app reports at login). Shown to the member, never used for a decision.
alter table refresh_token add column device_name varchar(60);
