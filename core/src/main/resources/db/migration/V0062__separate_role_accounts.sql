-- One account per role (flows/authentication/link-accounts.md): the same email may hold a customer account and a seller account,
-- each with its own password, and the two are separate until their owner links them. A link only lets one switch to the other
-- without signing in again. An identity that held both roles is split here: the seller side moves to a new account with the same
-- email and password, and the two are linked so nothing changes for the person until they choose to unlink.

alter table identity.users add column account_type text;

update identity.users u set account_type = case
    when exists (select 1 from identity.user_roles r where r.user_id = u.id and r.role = 'ADMIN') then 'ADMIN'
    when exists (select 1 from identity.user_roles r where r.user_id = u.id and r.role = 'CUSTOMER') then 'CUSTOMER'
    when exists (select 1 from identity.user_roles r where r.user_id = u.id and r.role = 'SELLER') then 'SELLER'
    else 'DEVELOPER' end;

alter table identity.users alter column account_type set not null;
alter table identity.users add constraint users_account_type_check
    check (account_type in ('CUSTOMER', 'SELLER', 'ADMIN', 'DEVELOPER'));

drop index identity.users_email_lower_key;
create unique index users_email_type_key on identity.users (lower(email), account_type);

create table identity.account_links (
    customer_user_id uuid        primary key references identity.users (id) on delete cascade,
    seller_user_id   uuid        not null unique references identity.users (id) on delete cascade,
    linked_at        timestamptz not null default now()
);

-- the same Google account may sign in to both accounts of one email
alter table identity.user_auth_providers drop constraint user_auth_providers_provider_provider_id_key;
create index user_auth_providers_identity_idx on identity.user_auth_providers (provider, provider_id);

-- a phone signed in to both linked accounts keeps receiving the pushes of each
alter table communication.push_devices drop constraint push_devices_kind_token_key;
alter table communication.push_devices add constraint push_devices_kind_token_user_key unique (kind, token, user_id);

-- split every identity holding both CUSTOMER and SELLER
create temporary table account_split on commit drop as
select u.id as customer_id, gen_random_uuid() as seller_id
from identity.users u
where u.account_type = 'CUSTOMER'
  and exists (select 1 from identity.user_roles r where r.user_id = u.id and r.role = 'SELLER');

insert into identity.users (id, email, password_hash, name, phone, avatar_url, email_verified, tokens_valid_after, created_at,
                            updated_at, status, deletion_requested_at, deletion_scheduled_at, deleted_at, account_type)
select s.seller_id, u.email, u.password_hash, u.name, u.phone, u.avatar_url, u.email_verified, now(), u.created_at, now(),
       u.status, u.deletion_requested_at, u.deletion_scheduled_at, u.deleted_at, 'SELLER'
from account_split s join identity.users u on u.id = s.customer_id;

delete from identity.user_roles r using account_split s where r.user_id = s.customer_id and r.role = 'SELLER';
insert into identity.user_roles (user_id, role) select seller_id, 'SELLER' from account_split;

insert into identity.account_links (customer_user_id, seller_user_id) select customer_id, seller_id from account_split;

insert into identity.user_auth_providers (user_id, provider, provider_id, linked_at)
select s.seller_id, p.provider, p.provider_id, p.linked_at
from account_split s join identity.user_auth_providers p on p.user_id = s.customer_id;

insert into identity.consent_records (id, principal_type, principal_id, purpose, document_id, granted, at, channel, app_version, ip)
select gen_random_uuid(), c.principal_type, s.seller_id, c.purpose, c.document_id, c.granted, c.at, c.channel, c.app_version, c.ip
from account_split s join identity.consent_records c on c.principal_id = s.customer_id;

insert into communication.notification_preferences (user_id, category, channel, enabled, updated_at)
select s.seller_id, p.category, p.channel, p.enabled, p.updated_at
from account_split s join communication.notification_preferences p on p.user_id = s.customer_id;

insert into communication.notification_quiet_hours (user_id, start_time, end_time, time_zone, updated_at)
select s.seller_id, q.start_time, q.end_time, q.time_zone, q.updated_at
from account_split s join communication.notification_quiet_hours q on q.user_id = s.customer_id;

insert into communication.messaging_restrictions (user_id, restricted_until, reason, report_id, created_by, created_at)
select s.seller_id, r.restricted_until, r.reason, r.report_id, r.created_by, r.created_at
from account_split s join communication.messaging_restrictions r on r.user_id = s.customer_id;

-- what belongs to the selling side moves to the seller account
update marketplace.vendors v set owner_user_id = s.seller_id from account_split s where v.owner_user_id = s.customer_id;
update identity.main_accounts m set created_by_user_id = s.seller_id from account_split s where m.created_by_user_id = s.customer_id;
update identity.main_account_shop_links l set owner_user_id = s.seller_id from account_split s where l.owner_user_id = s.customer_id;
update communication.notifications n set recipient_id = s.seller_id
from account_split s where n.recipient_id = s.customer_id and n.audience = 'SHOP';
update communication.messages m set sender_id = s.seller_id
from account_split s where m.sender_id = s.customer_id and m.sender_type = 'SHOP';
update communication.conversation_blocks b set blocked_by_user_id = s.seller_id
from account_split s where b.blocked_by_user_id = s.customer_id and b.blocked_by_side = 'SHOP';
update support.support_ticket_messages m set author_id = s.seller_id
from account_split s, support.support_tickets t
where m.ticket_id = t.id and t.user_id = s.customer_id and t.audience = 'SHOP' and m.author_id = s.customer_id;
update support.support_tickets t set user_id = s.seller_id from account_split s where t.user_id = s.customer_id and t.audience = 'SHOP';
update support.content_reports r set reporter_user_id = s.seller_id
from account_split s where r.reporter_user_id = s.customer_id and r.reporter_side = 'SELLER';
update support.content_reports r set target_owner_user_id = s.seller_id
from account_split s where r.target_owner_user_id = s.customer_id and r.target_type in ('SHOP', 'REVIEW_RESPONSE');
update identity.data_subject_requests d set user_id = s.seller_id
from account_split s where d.user_id = s.customer_id and d.audience = 'SELLER';

-- sessions of the old identity carried the seller role; everyone signs in once more
update identity.users u set tokens_valid_after = now() from account_split s where u.id = s.customer_id;
delete from identity.refresh_tokens t using account_split s where t.user_id = s.customer_id;
