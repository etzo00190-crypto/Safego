-- SAFEGO: permanently delete the currently authenticated account.
-- Run this migration in the Supabase SQL Editor before using the in-app button.
-- The caller can only delete their own account; no user ID is accepted from the client.

create or replace function public.safego_delete_my_account()
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user_id uuid := (select auth.uid());
begin
    if v_user_id is null then
        raise exception 'Authentication required';
    end if;

    -- Remove family relationships and shared location data before deleting auth.users.
    delete from public.safego_family_links
    where child_user_id = v_user_id
       or parent_user_id = v_user_id;

    delete from public.safego_locations
    where child_user_id = v_user_id;

    -- Other user-owned records with ON DELETE CASCADE (including Premium entitlements)
    -- are removed by their foreign-key constraints.
    delete from auth.users
    where id = v_user_id;

    if not found then
        raise exception 'Account could not be deleted';
    end if;

    return true;
end;
$$;

revoke all on function public.safego_delete_my_account() from public;
revoke all on function public.safego_delete_my_account() from anon;
grant execute on function public.safego_delete_my_account() to authenticated;
