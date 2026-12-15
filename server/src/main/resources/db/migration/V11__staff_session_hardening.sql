-- Staff must replace a password an admin set; card sessions can now prove the PIN (method CARD_PIN).
alter table staff add column must_change_password boolean not null default false;

alter table refresh_token drop constraint refresh_token_method_check;
alter table refresh_token add constraint refresh_token_method_check check (method in ('PWD', 'CARD', 'CARD_PIN'));
