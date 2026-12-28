-- SAFEGO: let a linked parent read the child's explicitly shared location.
-- SECURITY DEFINER bypasses direct table RLS, while the function itself enforces
-- the authenticated parent-child link and the child's server-side sharing consent.

create or replace function public.safego_get_family_locations()
returns table (
    child_user_id uuid,
    latitude double precision,
    longitude double precision,
    accuracy_m double precision,
    updated_at timestamptz
)
language sql
stable
security definer
set search_path = ''
as $$
    select
        loc.child_user_id,
        loc.latitude,
        loc.longitude,
        loc.accuracy_m,
        loc.updated_at
    from public.safego_family_links as link
    join public.safego_locations as loc
      on loc.child_user_id = link.child_user_id
    join public.safego_sharing_controls as sharing
      on sharing.user_id = link.child_user_id
    where link.parent_user_id = (select auth.uid())
      and sharing.enabled = true
      and loc.sharing_enabled = true
    order by loc.updated_at desc
    limit 1;
$$;

revoke all on function public.safego_get_family_locations() from public, anon;
grant execute on function public.safego_get_family_locations() to authenticated;
