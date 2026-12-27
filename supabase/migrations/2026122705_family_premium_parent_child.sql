-- SAFEGO Family Premium: one parent subscription also covers its paired child account.
-- The child still signs in with its own free SAFEGO account; only the parent purchases Premium.
-- Run this migration in the Supabase SQL Editor.

drop function if exists public.safego_get_my_entitlement();

create function public.safego_get_my_entitlement()
returns table (
    premium_family_location boolean,
    subscription_status text,
    period_ends_at timestamptz,
    premium_shared_from_parent boolean
)
language sql
stable
security definer
set search_path = ''
as $$
    with candidates as (
        select
            e.premium_family_location,
            e.subscription_status,
            e.billing_provider,
            e.period_ends_at,
            false as shared_from_parent,
            0 as source_priority
        from public.safego_user_entitlements as e
        where e.user_id = (select auth.uid())

        union all

        select
            e.premium_family_location,
            e.subscription_status,
            e.billing_provider,
            e.period_ends_at,
            true as shared_from_parent,
            1 as source_priority
        from public.safego_family_links as l
        join public.safego_user_entitlements as e
          on e.user_id = l.parent_user_id
        where l.child_user_id = (select auth.uid())
    ),
    evaluated as (
        select
            coalesce(c.premium_family_location, false)
                and (
                    c.billing_provider is distinct from 'google_play'
                    or c.period_ends_at is null
                    or c.period_ends_at > now()
                ) as is_active,
            case
                when c.billing_provider = 'google_play'
                     and c.period_ends_at is not null
                     and c.period_ends_at <= now()
                    then 'expired'
                else coalesce(c.subscription_status, 'inactive')
            end as effective_status,
            c.period_ends_at,
            c.shared_from_parent,
            c.source_priority
        from candidates as c
    )
    select
        coalesce(v.is_active, false),
        coalesce(v.effective_status, 'inactive'),
        v.period_ends_at,
        coalesce(v.shared_from_parent, false)
    from (select 1) as seed
    left join lateral (
        select *
        from evaluated
        order by is_active desc, source_priority asc
        limit 1
    ) as v on true;
$$;

revoke all on function public.safego_get_my_entitlement() from public, anon;
grant execute on function public.safego_get_my_entitlement() to authenticated;
