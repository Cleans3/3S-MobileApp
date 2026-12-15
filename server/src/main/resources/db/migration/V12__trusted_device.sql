-- A phone the member signed in on with the password. A plain card tap (mode CARD, possession only) logs in only on such a phone,
-- so a found card is no use on the finder's own phone (SEC-119). trusted_at is the last password login from the device; the trust
-- lapses after shelftap.auth.trusted-device-age without one. Ending a device's session, signing out everywhere and a password
-- change remove the trust; erasing the account removes it with the member row.
create table trusted_device (
    member_id  uuid        not null references member (id) on delete cascade,
    device_id  uuid        not null,
    trusted_at timestamptz not null,
    primary key (member_id, device_id)
);

-- Phones with a live password session from the last 90 days are trusted from the start, so members already signed in keep their
-- card tap after this release (the time is that session's password login).
insert into trusted_device (member_id, device_id, trusted_at)
select subject_id, device_id, max(family_started_at)
from refresh_token
where subject_type = 'MEMBER' and method = 'PWD' and revoked_at is null and used_at is null
  and expires_at > now() and family_started_at > now() - interval '90 days'
  and subject_id in (select id from member)
group by subject_id, device_id;
