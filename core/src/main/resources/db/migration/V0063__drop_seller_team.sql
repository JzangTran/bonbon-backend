-- The seller team (main account, members, roles, shop assignments) is gone: shops are run from their own seller account.
-- This deletes the team data: it is not kept anywhere else.
drop table if exists identity.team_refresh_tokens;
drop table if exists identity.shop_assignments;
drop table if exists identity.team_members;
drop table if exists identity.seller_roles;
drop table if exists identity.main_account_shop_links;
drop table if exists identity.main_accounts;

-- Audit columns that recorded the removed actor types now name the shop account, so every stored value is still a known ActorType.
do $$
declare c record;
begin
    for c in
        select table_schema, table_name, column_name
        from information_schema.columns
        where table_schema not in ('pg_catalog', 'information_schema')
          and data_type in ('text', 'character varying')
          and (column_name like '%\_by\_type' or column_name in ('actor_type', 'acted_by_type'))
    loop
        execute format('update %I.%I set %I = ''SHOP_ACCOUNT'' where %I in (''MAIN_ACCOUNT'', ''MEMBER'')',
                       c.table_schema, c.table_name, c.column_name, c.column_name);
    end loop;
end $$;
