-- SAFEGO: return an explicit parent-side location state for the linked child.
-- A linked parent receives either the latest shared coordinates or a safe diagnostic state.
drop function if exists public.safego_get_family_locations();

create function public.safego_get_family_locations()
returns table (
    child_user_id uuid,
    location_status text,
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
        link.child_user_id,
        case
            when coalesce(sharing.enabled, false) = false then 'sharing_disabled'
            when loc.child_user_id is null then 'no_location'
            when loc.sharing_enabled = false then 'location_not_shared'
            else 'available'
        end as location_status,
        case when sharing.enabled = true and loc.sharing_enabled = true then loc.latitude end,
        case when sharing.enabled = true and loc.sharing_enabled = true then loc.longitude end,
        case when sharing.enabled = true and loc.sharing_enabled = true then loc.accuracy_m end,
        case when sharing.enabled = true and loc.sharing_enabled = true then loc.updated_at end
    from public.safego_family_links as link
    left join public.safego_sharing_controls as sharing
      on sharing.user_id = link.child_user_id
    left join public.safego_locations as loc
      on loc.child_user_id = link.child_user_id
    where link.parent_user_id = (select auth.uid())
    order by loc.updated_at desc nulls last
    limit 1;
$$;

revoke all on function public.safego_get_family_locations() from public, anon;
grant execute on function public.safego_get_family_locations() to authenticated;
