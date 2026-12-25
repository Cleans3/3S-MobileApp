-- One member kind (server/API.md): STUDENT and STAFF are add-ons that discount the annual fee. They replace the exclusive
-- member_type, which the API now derives. Every existing member keeps their fee: STUDENT and STAFF become the add-on, PUBLIC none.
alter table member add column discount_student boolean not null default false;
alter table member add column discount_staff boolean not null default false;
update member set discount_student = (member_type = 'STUDENT'), discount_staff = (member_type = 'STAFF');
alter table member drop column member_type;
