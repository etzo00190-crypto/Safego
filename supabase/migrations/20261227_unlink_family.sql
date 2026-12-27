-- Allow an authenticated account to remove every family link in which it participates.
-- SECURITY DEFINER is required because ordinary app users cannot directly delete family links.
create or replace function public.safego_unlink_family()
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_deleted integer;
begin
    delete from public.safego_family_links
    where child_user_id = (select auth.uid())
       or parent_user_id = (select auth.uid());

    get diagnostics v_deleted = row_count;
    return v_deleted > 0;
end;
$$;

revoke all on function public.safego_unlink_family() from public;
revoke all on function public.safego_unlink_family() from anon;
grant execute on function public.safego_unlink_family() to authenticated;
